package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.click;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.settings;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.teleport;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserKey;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.client.browser.Thumbnail;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.client.diff.ClientDiff;
import tony.mcvcs.client.diff.DiffHighlightRenderer;
import tony.mcvcs.client.diff.DiffManager;
import tony.mcvcs.client.place.PlacePreviewBlocks;
import tony.mcvcs.client.preview.ClientPreview;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * Previews and changes of a big, heavy build stay smooth: a 128x64x128 build of nearly half a million blocks, stone
 * bricks, glass and leaves scattered at random so most of their faces show, with a quarter of a million blocks changed
 * in its second version.
 * <p>
 * Each of the version preview, the changes highlight, the copy being placed and the builds overlay's preview is shown
 * and hidden while every frame is timed: the worst single frame, which the player sees as a stutter, and the average
 * frame while it is on screen, against the frame with nothing shown. The numbers go to the log and to
 * {@code mcvcs-big-build.txt} next to the screenshots.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBigBuildGameTest extends VcsGameTest {
	private static final String BUILD_NAME = "gametest-big";
	private static final int SIZE_X = 128;
	private static final int SIZE_Y = 64;
	private static final int SIZE_Z = 128;
	/** Longest any one frame may take while something is shown or hidden; more is a visible freeze. */
	private static final double MAX_WORST_FRAME_MS = 250.0;
	/** How much slower an average frame may get while something is on screen, over the frame with nothing shown. */
	private static final double MAX_EXTRA_FRAME_MS = 15.0;
	/** More builds put in the world for the overlay to list, each this big. */
	private static final int EXTRA_BUILDS = 8;
	private static final int EXTRA_SIZE_X = 64;
	private static final int EXTRA_SIZE_Y = 48;
	private static final int EXTRA_SIZE_Z = 64;
	/** Longest the overlay may take, from the key press, to show, list the builds and count the selected one's changes. */
	private static final double MAX_OPEN_SECONDS = 2.0;
	/** Longest anything may take to show, in ticks. */
	private static final int SHOW_TIMEOUT = 20 * 20;

	private static final Logger LOGGER = LoggerFactory.getLogger("mcvcs-test");

	private final List<String> report = new ArrayList<>();

	@Override
	protected void run(ClientGameTestContext context) {
		resetBuilds();
		int renderDistance = context.computeOnClient(client -> client.options.renderDistance().get());
		// The integrated server starts at 10: a client at another distance has its chunk cache resized after joining, and the renderer then loses track of chunks loaded before.
		context.runOnClient(client -> client.options.renderDistance().set(10));
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			context.waitTicks(20);
			ClientConfig.override(settings(0.0));
			runCommand(context, "gamemode spectator");

			BlockPos min = playerPos(singleplayer).offset(24, 0, -SIZE_Z / 2);
			BlockPos max = min.offset(SIZE_X - 1, SIZE_Y - 1, SIZE_Z - 1);
			long started = System.nanoTime();
			fill(singleplayer, min, false);
			create(context, singleplayer, BUILD_NAME, min, max);
			fill(singleplayer, min, true);
			note("Built and saved v1, then changed it, in %.1f s", seconds(started));

			// A vantage point the whole build is in sight from, and far enough to see it clear of fog.
			teleport(singleplayer, min.offset(-24, SIZE_Y + 24, -24));
			context.waitTicks(5);
			lookAt(context, min, max);
			context.waitTicks(2);
			awaitChunks(context, min, max);
			context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
			Frames idle = frames(context, 60);
			note("Nothing shown: %s", idle);

			versionPreview(context, singleplayer, idle);
			changes(context, idle);
			placePreview(context, min, idle);
			overlayPreview(context, idle);
			overlayManyBuilds(context, singleplayer, min, idle);
			// Lets the server finish with the big world before it closes, or closing can stall on it.
			context.waitTicks(40);
		} finally {
			context.runOnClient(client -> client.options.renderDistance().set(renderDistance));
			ClientConfig.load();
			writeReport();
		}
	}

	/**
	 * Waits, at most 15 seconds, until the client has every chunk under the build and has compiled what it sees; goes
	 * on either way, noting how many arrived, so a chunk that never comes shows in the report rather than hanging.
	 */
	private void awaitChunks(ClientGameTestContext context, BlockPos min, BlockPos max) {
		int minX = min.getX() >> 4, maxX = max.getX() >> 4, minZ = min.getZ() >> 4, maxZ = max.getZ() >> 4;
		int total = (maxX - minX + 1) * (maxZ - minZ + 1);
		Predicate<Minecraft> loaded = client -> {
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					if (!client.level.getChunkSource().hasChunk(x, z)) {
						return false;
					}
				}
			}
			return client.levelRenderer.hasRenderedAllSections();
		};
		for (int tick = 0; tick < 300 && !context.computeOnClient(loaded::test); tick++) {
			context.waitTick();
		}
		int have = context.computeOnClient(client -> {
			int count = 0;
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					count += client.level.getChunkSource().hasChunk(x, z) ? 1 : 0;
				}
			}
			return count;
		});
		note("Build's chunks on the client: %d/%d; %s", have, total, context.computeOnClient(client -> client.levelExtractor.sectionStatistics()));
	}

	/** {@code /vcs preview 1} puts v1 back in place of the changed blocks, drawn by the world's own chunks. */
	private void versionPreview(ClientGameTestContext context, TestSingleplayerContext singleplayer, Frames idle) {
		send(context, "vcs preview 1");
		Frames showing = until(context, "the version preview", client -> {
			ClientPreview preview = PreviewManager.active();
			return preview != null && preview.version() == 1;
		});
		note("Version preview arrived: %s", showing);
		check("Showing the version preview", showing);
		// Drawn by the world's chunks, which mesh it on their own threads once it is there.
		context.waitTicks(2);
		Frames meshing = until(context, "the version preview's chunks", client -> client.levelRenderer.hasRenderedAllSections());
		note("Version preview's chunks drawn: %s", meshing);
		check("Drawing the version preview's chunks", meshing);
		Frames shown = frames(context, 60);
		note("Version preview shown: %s", shown);
		checkShown("the version preview", idle, shown);
		screenshotLastFrame(context, "mcvcs-big-build-preview");

		send(context, "vcs preview off");
		Frames hiding = until(context, "the version preview gone", client -> PreviewManager.active() == null);
		context.waitTicks(2);
		Frames restoring = until(context, "the real blocks' chunks", client -> client.levelRenderer.hasRenderedAllSections());
		note("Version preview hidden: %s; real blocks drawn again: %s", hiding, restoring);
		check("Hiding the version preview", hiding);
		check("Drawing the real blocks again", restoring);
	}

	/** {@code /vcs changes} highlights what changed since v1, packed and uploaded once, then drawn every frame. */
	private void changes(ClientGameTestContext context, Frames idle) {
		send(context, "vcs changes 1");
		Frames showing = until(context, "the changes", client -> {
			ClientDiff diff = DiffManager.active();
			return diff != null && diff.version() == 1 && DiffHighlightRenderer.drawn();
		});
		int count = context.computeOnClient(client -> DiffManager.active().diff().changes().size());
		note("Changes shown (%d blocks): %s", count, showing);
		check("Showing the changes", showing);
		Frames shown = frames(context, 60);
		note("Changes shown: %s", shown);
		checkShown("the changes", idle, shown);
		screenshotLastFrame(context, "mcvcs-big-build-changes");

		// Drawn through walls, the whole shell shows at once: the most it can cost.
		context.runOnClient(client -> ClientConfig.override(onTop(ClientConfig.settings(), true)));
		context.waitTicks(2);
		Frames onTop = frames(context, 60);
		note("Changes shown through walls: %s", onTop);
		checkShown("the changes through walls", idle, onTop);
		screenshotLastFrame(context, "mcvcs-big-build-changes-on-top");
		context.runOnClient(client -> ClientConfig.override(onTop(ClientConfig.settings(), false)));

		send(context, "vcs changes off");
		Frames hiding = until(context, "the changes gone", client -> DiffManager.active() == null);
		note("Changes hidden: %s", hiding);
		check("Hiding the changes", hiding);
	}

	/** {@code settings} with the changes drawn through walls or not. */
	private static ClientConfig.Settings onTop(ClientConfig.Settings s, boolean onTop) {
		return new ClientConfig.Settings(s.rotationSpeed(), s.cellSize(), s.autoDownloadLimit(), s.showGroups(), s.showLabels(), s.showSelectionBox(),
			s.changesOpacity(), onTop, s.liveChanges(), s.addedColor(), s.removedColor(), s.changedColor());
	}

	/** {@code /vcs place} shows a see-through copy of the build, meshed off the render thread and drawn from the GPU. */
	private void placePreview(ClientGameTestContext context, BlockPos min, Frames idle) {
		send(context, "vcs place " + BUILD_NAME);
		Frames showing = until(context, "the copy being placed", client -> PlacePreviewBlocks.drawn());
		note("Copy being placed shown: %s", showing);
		check("Showing the copy being placed", showing);
		Frames shown = frames(context, 60);
		note("Copy being placed shown: %s", shown);
		checkShown("the copy being placed", idle, shown);
		screenshotLastFrame(context, "mcvcs-big-build-place");

		send(context, "vcs cancelPlace");
		Frames hiding = until(context, "the copy gone", client -> PreviewManager.place() == null);
		note("Copy being placed hidden: %s", hiding);
		check("Hiding the copy being placed", hiding);
		lookAt(context, min, min.offset(SIZE_X - 1, SIZE_Y - 1, SIZE_Z - 1));
	}

	/** The builds overlay downloads the build's preview on a click and turns it on the GPU. */
	private void overlayPreview(ClientGameTestContext context, Frames idle) {
		open(context);
		long started = System.nanoTime();
		click(context, BUILD_NAME);
		Frames showing = until(context, "the overlay's preview", client -> {
			Thumbnail thumbnail = summary(BUILD_NAME) == null ? null : BuildBrowser.thumbnail(summary(BUILD_NAME));
			if (thumbnail != null && thumbnail.state() == Thumbnail.State.FAILED) {
				throw new AssertionError("The overlay's preview of " + BUILD_NAME + " failed: " + thumbnail.failure());
			}
			return thumbnail != null && thumbnail.state() == Thumbnail.State.READY;
		});
		int scale = context.computeOnClient(client -> BuildBrowser.thumbnail(summary(BUILD_NAME)).scale());
		note("Overlay preview ready at 1:%d in %.1f s: %s", scale, seconds(started), showing);
		check("Showing the overlay's preview", showing);
		ClientConfig.override(settings(90.0));
		Frames turning = frames(context, 60);
		note("Overlay preview turning: %s", turning);
		checkShown("the overlay's preview", idle, turning);
		ClientConfig.override(settings(0.0));
		BrowserTestSupport.screenshot(context, "mcvcs-big-build-overlay");
		close(context);
	}

	/**
	 * With {@link #EXTRA_BUILDS} more builds in the world, each changed since it was saved, and the big build selected,
	 * the overlay opens at once and stays smooth while it learns of the builds, counts the big build's changes and
	 * downloads every preview; then again with the previews known and the changes shown.
	 */
	private void overlayManyBuilds(ClientGameTestContext context, TestSingleplayerContext singleplayer, BlockPos bigMin, Frames idle) {
		long started = System.nanoTime();
		for (int i = 0; i < EXTRA_BUILDS; i++) {
			BlockPos min = bigMin.offset(i % 4 * (EXTRA_SIZE_X + 2), 0, SIZE_Z + 8 + i / 4 * (EXTRA_SIZE_Z + 2));
			fillExtra(singleplayer, min, i, false);
			create(context, singleplayer, "gametest-extra-" + i, min, min.offset(EXTRA_SIZE_X - 1, EXTRA_SIZE_Y - 1, EXTRA_SIZE_Z - 1));
			fillExtra(singleplayer, min, i, true);
		}
		note("Built, saved and changed %d more builds of %dx%dx%d in %.1f s", EXTRA_BUILDS, EXTRA_SIZE_X, EXTRA_SIZE_Y, EXTRA_SIZE_Z, seconds(started));
		// The player's own download limit, so every extra build's preview comes by itself as the overlay opens.
		ClientConfig.override(ClientConfig.Settings.DEFAULT.withOverlay(0.0, ClientConfig.DEFAULT_CELL_SIZE, ClientConfig.DEFAULT_AUTO_DOWNLOAD_LIMIT));
		runCommand(context, "vcs select " + BUILD_NAME + " main");
		context.waitFor(client -> ClientPlacements.selected() != null && ClientPlacements.selected().build().equals(BUILD_NAME));
		context.waitTicks(5);

		openTimed(context, "first open", idle);
		BrowserTestSupport.screenshot(context, "mcvcs-big-build-overlay-many");
		close(context);

		send(context, "vcs changes 1");
		until(context, "the changes", client -> DiffManager.active() != null && DiffHighlightRenderer.drawn());
		openTimed(context, "open with changes shown", idle);
		close(context);
		send(context, "vcs changes off");
		until(context, "the changes gone", client -> DiffManager.active() == null);
	}

	/** Opens the overlay and times each thing it waits for, from the key press: the screen, the list, the change count, every preview. */
	private void openTimed(ClientGameTestContext context, String what, Frames idle) {
		long started = System.nanoTime();
		context.getInput().pressKey(BuildBrowserKey.KEY);
		Frames screen = until(context, "the overlay", client -> client.gui.screen() instanceof BuildBrowserScreen);
		double screenS = seconds(started);
		Frames list = until(context, "the list", client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED);
		double listS = seconds(started);
		Frames status = until(context, "the change count", client -> BuildBrowser.status() != null);
		double statusS = seconds(started);
		int changed = context.computeOnClient(client -> BuildBrowser.status().modified());
		Frames previews;
		try {
			previews = until(context, "every preview", client -> BuildBrowser.builds().stream().allMatch(build -> {
				Thumbnail thumbnail = BuildBrowser.thumbnail(build);
				if (thumbnail != null && thumbnail.state() == Thumbnail.State.FAILED) {
					throw new AssertionError("The overlay's preview of " + build.name() + " failed: " + thumbnail.failure());
				}
				return thumbnail != null && thumbnail.state() == Thumbnail.State.READY;
			}));
		} catch (AssertionError e) {
			String states = context.computeOnClient(client -> BuildBrowser.builds().stream().map(build -> {
				Thumbnail thumbnail = BuildBrowser.thumbnail(build);
				return build.name() + "=" + (thumbnail == null ? "not asked" : thumbnail.state());
			}).toList().toString());
			throw new AssertionError(e.getMessage() + " (" + what + "): " + states, e);
		}
		double previewsS = seconds(started);
		int builds = context.computeOnClient(client -> BuildBrowser.builds().size());
		note("Overlay %s: shown in %.2f s (%s); %d builds listed at %.2f s (%s); %d changes counted at %.2f s (%s); every preview at %.2f s (%s)",
			what, screenS, screen, builds, listS, list, changed, statusS, status, previewsS, previews);
		check("Opening the overlay", screen);
		check("Listing the builds", list);
		check("Counting the changes", status);
		check("Downloading the previews", previews);
		if (screenS > MAX_OPEN_SECONDS || listS > MAX_OPEN_SECONDS || statusS > MAX_OPEN_SECONDS) {
			throw new AssertionError("The overlay took too long to open (" + what + "): shown at " + screenS + " s, listed at " + listS
				+ " s, changes counted at " + statusS + " s");
		}
		Frames open = frames(context, 60);
		note("Overlay open (%s): %s", what, open);
		checkShown("the overlay with " + builds + " builds", idle, open);
	}

	/** Like {@link #fill} for extra build {@code index}, which v2 changes by swapping every block in its west third for diamond. */
	private static void fillExtra(TestSingleplayerContext singleplayer, BlockPos min, int index, boolean changed) {
		singleplayer.getServer().runOnServer(server -> {
			ServerLevel level = server.overworld();
			BlockState bricks = Blocks.STONE_BRICKS.defaultBlockState();
			BlockState glass = Blocks.GLASS.defaultBlockState();
			BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
			BlockState air = Blocks.AIR.defaultBlockState();
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			for (int x = 0; x < EXTRA_SIZE_X; x++) {
				for (int z = 0; z < EXTRA_SIZE_Z; z++) {
					for (int y = 0; y < EXTRA_SIZE_Y; y++) {
						int hash = hash(x + 1000 * index, y, z);
						BlockState state = hash % 100 >= 47 ? air : switch (hash / 100 % 5) {
							case 0 -> glass;
							case 1 -> leaves;
							default -> bricks;
						};
						if (changed && x < EXTRA_SIZE_X / 3 && !state.isAir()) {
							state = Blocks.DIAMOND_BLOCK.defaultBlockState();
						}
						level.setBlock(pos.set(min.getX() + x, min.getY() + y, min.getZ() + z), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
					}
				}
			}
		});
	}

	/**
	 * Fills the build's box, from {@code min}, the way v1 has it, or the way v2 does if {@code changed}: v2 swaps every
	 * block in the west third for diamond, digs out the north eighth and fills the air in the low south-east corner
	 * with planks. Blocks are set without updating their neighbours, which would only slow the filling down.
	 */
	private static void fill(TestSingleplayerContext singleplayer, BlockPos min, boolean changed) {
		singleplayer.getServer().runOnServer(server -> {
			ServerLevel level = server.overworld();
			BlockState bricks = Blocks.STONE_BRICKS.defaultBlockState();
			BlockState glass = Blocks.GLASS.defaultBlockState();
			// Persistent, or with no log near they decay at random during the test.
			BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
			BlockState air = Blocks.AIR.defaultBlockState();
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			for (int x = 0; x < SIZE_X; x++) {
				for (int z = 0; z < SIZE_Z; z++) {
					for (int y = 0; y < SIZE_Y; y++) {
						int hash = hash(x, y, z);
						BlockState state = hash % 100 >= 47 ? air : switch (hash / 100 % 5) {
							case 0 -> glass;
							case 1 -> leaves;
							default -> bricks;
						};
						if (changed) {
							if (z < SIZE_Z / 8) {
								state = air;
							} else if (x < SIZE_X / 3 && !state.isAir()) {
								state = Blocks.DIAMOND_BLOCK.defaultBlockState();
							} else if (x >= SIZE_X * 3 / 4 && y < SIZE_Y / 4 && state.isAir()) {
								state = Blocks.OAK_PLANKS.defaultBlockState();
							}
						}
						level.setBlock(pos.set(min.getX() + x, min.getY() + y, min.getZ() + z), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
					}
				}
			}
		});
	}

	/** A well-mixed, repeatable number for a block of the build. */
	private static int hash(int x, int y, int z) {
		int h = x * 73_856_093 ^ y * 19_349_663 ^ z * 83_492_791;
		h ^= h >>> 13;
		h *= 0x5bd1e995;
		h ^= h >>> 15;
		return h & Integer.MAX_VALUE;
	}

	/**
	 * What frames cost while something was being shown or was on screen: how many, and the average and worst of the
	 * time the render thread spent on each and of the time the GPU did, in milliseconds. The game runs at the server's
	 * pace in a test, so wall time alone would say 50 ms for every frame.
	 */
	private record Frames(int count, double cpuMs, double worstCpuMs, double gpuMs, double worstGpuMs) {
		@Override
		public String toString() {
			return String.format(Locale.ROOT, "%d frames, CPU %.1f ms average / %.1f ms worst, GPU %.1f ms average / %.1f ms worst",
				count, cpuMs, worstCpuMs, gpuMs, worstGpuMs);
		}
	}

	/** Times the next {@code count} frames. */
	private static Frames frames(ClientGameTestContext context, int count) {
		return until(context, "frames", client -> false, count);
	}

	/** Times every frame until {@code done} holds. */
	private static Frames until(ClientGameTestContext context, String what, Predicate<Minecraft> done) {
		return until(context, what, done, -1);
	}

	/**
	 * Times every frame until {@code done} holds, or {@code count} frames if that is not negative. The GPU is timed
	 * through the game's own timer, which only runs while its debug line is on; it is on only meanwhile.
	 */
	private static Frames until(ClientGameTestContext context, String what, Predicate<Minecraft> done, int count) {
		context.runOnClient(client -> client.debugEntries.setStatus(DebugScreenEntries.GPU_UTILIZATION, DebugScreenEntryStatus.ALWAYS_ON));
		try {
			double cpu = 0.0;
			double worstCpu = 0.0;
			double gpu = 0.0;
			double worstGpu = 0.0;
			int frames = 0;
			while (count < 0 ? !context.computeOnClient(done::test) : frames < count) {
				if (frames >= SHOW_TIMEOUT) {
					throw new AssertionError("Gave up waiting for " + what + " after " + frames + " frames");
				}
				context.waitTick();
				double[] took = context.computeOnClient(VcsBigBuildGameTest::lastFrame);
				cpu += took[0];
				worstCpu = Math.max(worstCpu, took[0]);
				gpu += took[1];
				worstGpu = Math.max(worstGpu, took[1]);
				frames++;
			}
			return frames == 0 ? new Frames(0, 0, 0, 0, 0) : new Frames(frames, cpu / frames, worstCpu, gpu / frames, worstGpu);
		} finally {
			context.runOnClient(client -> client.debugEntries.setStatus(DebugScreenEntries.GPU_UTILIZATION, DebugScreenEntryStatus.NEVER));
		}
	}

	/**
	 * The milliseconds the render thread and the GPU spent on the last frame. The game keeps the GPU's only as a share
	 * of the whole frame, wait included, which it does not let out.
	 */
	private static double[] lastFrame(Minecraft client) {
		double cpu = client.getFrameTimeNs() / 1e6;
		try {
			Field whole = Minecraft.class.getDeclaredField("savedCpuDuration");
			whole.setAccessible(true);
			return new double[] {cpu, client.getGpuUtilization() / 100.0 * whole.getLong(client) / 1e6};
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("Failed to read the GPU's frame time", e);
		}
	}

	/** Fails if any frame of {@code frames}, spent showing or hiding something, froze the game. */
	private static void check(String what, Frames frames) {
		if (frames.worstCpuMs() > MAX_WORST_FRAME_MS || frames.worstGpuMs() > MAX_WORST_FRAME_MS) {
			throw new AssertionError(what + " froze the game for a frame: " + frames);
		}
	}

	/** Fails if frames got much slower with {@code what} on screen, or any one of them froze the game. */
	private static void checkShown(String what, Frames idle, Frames shown) {
		check("Drawing " + what, shown);
		if (shown.cpuMs() > idle.cpuMs() + MAX_EXTRA_FRAME_MS || shown.gpuMs() > idle.gpuMs() + MAX_EXTRA_FRAME_MS) {
			throw new AssertionError("Drawing " + what + " slowed frames from " + idle + " to " + shown);
		}
	}

	/** Sends {@code command} as the player would type it, without waiting for anything. */
	private static void send(ClientGameTestContext context, String command) {
		context.runOnClient(client -> client.player.connection.sendCommand(command));
	}

	private void note(String format, Object... args) {
		String line = String.format(Locale.ROOT, format, args);
		LOGGER.info("[big build] {}", line);
		report.add(line);
	}

	private void writeReport() {
		Path file = FabricLoader.getInstance().getGameDir().resolve("screenshots").resolve("mcvcs-big-build.txt");
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, report);
		} catch (IOException e) {
			LOGGER.warn("Could not write {}", file, e);
		}
	}

	private static double seconds(long since) {
		return (System.nanoTime() - since) / 1e9;
	}
}
