package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.Stream;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildPlacement;
import tony.mcvcs.build.BuildRegistry;
import tony.mcvcs.build.BuildStorage;
import tony.mcvcs.build.PreviewGrid;
import tony.mcvcs.build.Schematic;
import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserKey;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.Thumbnail;
import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.diff.BuildDiff;
import tony.mcvcs.network.PlacementStatusPayload;

/**
 * How long the builds overlay takes to load in a world of big builds with many unsaved changes, and what the time goes
 * to. The builds are redstone machines: floors, plain blocks, and about one block in a hundred a comparator or a barrel
 * with something in it. Every number goes to the log and to {@code mcvcs-overlay-performance.txt} next to the
 * screenshots. Nothing fails for being slow, only for never finishing: the numbers are there to be compared.
 * <p>
 * Times from the key press are read once a tick, so they are good to about 50 ms. The numbers of the single steps are
 * exact.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsOverlayPerformanceGameTest extends VcsGameTest {
	/** One of the builds of the world, standing {@code dx}, {@code dz} from the player. */
	private record Plan(String name, int dx, int dz, int sizeX, int sizeY, int sizeZ) {
		BuildBox box(BlockPos player) {
			BlockPos min = new BlockPos(player.getX() + dx, -50, player.getZ() + dz);
			return new BuildBox(min, min.offset(sizeX - 1, sizeY - 1, sizeZ - 1));
		}

		String size() {
			return String.format(Locale.ROOT, "%.1fM", sizeX * sizeY * sizeZ / 1e6);
		}
	}

	private static final Plan MEDIUM = new Plan("perf-medium", 700, 0, 128, 128, 128);
	private static final Plan HUGE = new Plan("perf-huge", 400, 0, 252, 204, 247);
	/** How many builds just under the size whose preview loads by itself there are, on top of the other two. */
	private static final int SMALL_BUILDS = 6;
	/** Out of a hundred blocks, how many are changed since the build was saved. */
	private static final int CHANGED_PERCENT = 10;
	/** An older Minecraft and the number its saves carry; what it saved is upgraded by the game every time it is read. */
	private static final String OLDER_MINECRAFT = "26.1.2";
	private static final int OLDER_DATA_VERSION = 4790;
	/** How often each single step is timed; the middle one counts. */
	private static final int REPEATS = 3;
	private static final double TIMEOUT_SECONDS = 180.0;
	private static final String RENDER_THREAD = "Render thread";
	private static final String SERVER_THREAD = "Server thread";
	/** The threads the overlay's work is done on, by the name the report gives them. */
	private static final Map<String, String> THREADS = threads();

	private static final Logger LOGGER = LoggerFactory.getLogger("mcvcs-test");

	/** When the server last finished a tick, and the longest it has taken from one to the next since last asked. */
	private static volatile long lastTick;
	private static volatile long longestTick;
	private static boolean watchingTicks;

	private final List<String> report = new ArrayList<>();

	private static Map<String, String> threads() {
		Map<String, String> threads = new LinkedHashMap<>();
		threads.put(SERVER_THREAD, "server");
		threads.put("MCVCS change counter", "change counter");
		threads.put("MCVCS preview reader", "preview reader");
		threads.put("MCVCS preview mesher", "preview mesher");
		threads.put(RENDER_THREAD, "client");
		return threads;
	}

	@Override
	protected void run(ClientGameTestContext context) {
		resetBuilds();
		watchTicks();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			context.waitTicks(20);
			ClientConfig.override(ClientConfig.Settings.DEFAULT.withOverlay(0.0, ClientConfig.DEFAULT_CELL_SIZE, ClientConfig.DEFAULT_AUTO_DOWNLOAD_LIMIT));
			runCommand(context, "gamemode spectator");
			BlockPos player = playerPos(singleplayer);

			List<Plan> small = new ArrayList<>();
			for (int i = 0; i < SMALL_BUILDS; i++) {
				small.add(new Plan("perf-small-" + i, 900 + i % 3 * 112, i / 3 * 112, 100, 96, 100));
			}
			for (Plan plan : small) {
				build(context, singleplayer, plan, player);
				fill(singleplayer, plan.box(player), true);
			}
			build(context, singleplayer, MEDIUM, player);
			build(context, singleplayer, HUGE, player);

			title("Opening the overlay");
			note("%d builds of 1.0M blocks, one of %s, one of %s; %d%% of the blocks changed where it says so", SMALL_BUILDS, MEDIUM.size(), HUGE.size(), CHANGED_PERCENT);
			runCommand(context, "vcs deselect");
			context.waitFor(client -> ClientPlacements.selected() == null);
			open(context, singleplayer, "nothing selected, first time", false);
			open(context, singleplayer, "nothing selected, again", false);

			for (Plan plan : List.of(MEDIUM, HUGE)) {
				select(context, plan);
				open(context, singleplayer, plan.size() + " selected, no changes", true);
				fill(singleplayer, plan.box(player), true);
				open(context, singleplayer, plan.size() + " selected, changed", true);
				open(context, singleplayer, plan.size() + " selected, changed, again", true);
			}
			BrowserTestSupport.open(context);
			context.waitTicks(5);
			BrowserTestSupport.screenshot(context, "mcvcs-overlay-performance");
			close(context);

			steps(singleplayer, MEDIUM);
			steps(singleplayer, HUGE);
			previewSteps(context, small.getFirst());
			previewSteps(context, HUGE);
			clickPreview(context, HUGE);

			title("Opening the overlay far from the selected build");
			int chunks = unload(context, singleplayer, HUGE.box(player));
			open(context, singleplayer, HUGE.size() + " selected, changed, its " + chunks + " chunks not loaded", true);

			title("A build saved by Minecraft " + OLDER_MINECRAFT);
			select(context, MEDIUM);
			saveAsOlder(MEDIUM);
			open(context, singleplayer, MEDIUM.size() + " selected, changed, saved by an older Minecraft", true);
			Timed<Schematic> older = inBackground(context, () -> BuildStorage.readSchematic(MEDIUM.name(), 1));
			note("%-62s %6.0f ms", "Read the saved version from disk, upgrading it", older.ms());
			catchUp(context, singleplayer);
		} finally {
			ClientConfig.load();
			writeReport();
		}
	}

	/** Fills {@code plan}'s box, saves it as version 1 and keeps its chunks loaded, as they are around a player. */
	private void build(ClientGameTestContext context, TestSingleplayerContext singleplayer, Plan plan, BlockPos player) {
		BuildBox box = plan.box(player);
		force(singleplayer, box, true);
		fill(singleplayer, box, false);
		create(context, singleplayer, plan.name(), box.min(), box.max());
	}

	private static void select(ClientGameTestContext context, Plan plan) {
		runCommand(context, "vcs select " + plan.name() + " main");
		context.waitFor(client -> ClientPlacements.selected() != null && ClientPlacements.selected().build().equals(plan.name()));
		context.waitTicks(5);
	}

	/**
	 * Presses the overlay's key and notes when each thing it loads has arrived: the screen, the list, the number of
	 * changes if {@code selected}, and the previews that load by themselves. Then closes it.
	 */
	private void open(ClientGameTestContext context, TestSingleplayerContext singleplayer, String what, boolean selected) {
		catchUp(context, singleplayer);
		// The last answer stays until the overlay asks again.
		PlacementStatusPayload stale = context.computeOnClient(client -> BuildBrowser.status());
		boolean first = context.computeOnClient(client -> BuildBrowser.listState() == BuildBrowser.ListState.NONE);
		Map<String, Long> cpu = cpu();
		longestTick = 0;
		long started = System.nanoTime();
		context.getInput().pressKey(BuildBrowserKey.KEY);
		double screen = until(context, started, "the overlay", client -> client.gui.screen() instanceof BuildBrowserScreen);
		double list = until(context, started, "the list", client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED);
		double[] times = {-1, -1, -1};
		// The changes and the previews load side by side, so all are watched at once.
		double all = until(context, started, "the changes and the previews", client -> {
			mark(times, 0, started, !selected || BuildBrowser.status() != null && BuildBrowser.status() != stale);
			mark(times, 1, started, previews(Thumbnail.State.MESHING));
			mark(times, 2, started, previews(Thumbnail.State.READY));
			return times[0] >= 0 && times[2] >= 0;
		});
		int modified = context.computeOnClient(client -> selected ? BuildBrowser.status().modified() : 0);
		if (selected && modified < 0) {
			throw new AssertionError("The server could not count the changes (" + what + ")");
		}
		// Lets the server end the tick it answered in, which counts as frozen until then.
		context.waitTicks(2);
		note("%-62s everything loaded after %6.0f ms", what, all);
		note("    window %.0f ms, list %.0f ms, %s, previews downloaded %.0f ms, previews drawn %.0f ms", screen, list,
			selected ? String.format(Locale.ROOT, "%,d changes counted %.0f ms", modified, times[0]) : "no changes to count", times[1], times[2]);
		note("    longest server freeze %.0f ms; busy: %s", longestTick / 1e6, busy(cpu));
		if (first) {
			// A preview with too many faces is thrown away and drawn again coarser, see BuildBrowser#mesh.
			note("    %d of %d previews drawn more than once for being too detailed", context.computeOnClient(client -> BuildBrowser.builds().stream()
				.filter(BuildBrowser::downloadsByItself).filter(build -> BuildBrowser.thumbnail(build).scale() > PreviewGrid.scaleFor(build.extent())).count()), SMALL_BUILDS);
		}
		close(context);
	}

	private static void mark(double[] times, int index, long started, boolean done) {
		if (done && times[index] < 0) {
			times[index] = millis(started);
		}
	}

	/** Whether every preview that loads by itself has got to {@code state} or further. */
	private static boolean previews(Thumbnail.State state) {
		return BuildBrowser.builds().stream().filter(BuildBrowser::downloadsByItself).allMatch(build -> {
			Thumbnail thumbnail = BuildBrowser.thumbnail(build);
			if (thumbnail != null && thumbnail.state() == Thumbnail.State.FAILED) {
				throw new AssertionError("The preview of " + build.name() + " failed: " + thumbnail.failure());
			}
			return thumbnail != null && thumbnail.state().compareTo(state) >= 0;
		});
	}

	/** Times each step of counting {@code plan}'s changes, as the server does them, on its own thread. */
	private void steps(TestSingleplayerContext singleplayer, Plan plan) {
		title("Counting the changes of the " + plan.size() + " build, step by step");
		singleplayer.getServer().runOnServer(server -> {
			BuildPlacement placement = BuildRegistry.find(server, plan.name()).map(VcsTestSupport::main).orElseThrow();
			BuildBox box = placement.box();
			ServerLevel level = server.overworld();
			Timed<Schematic> saved = timed(() -> BuildStorage.readSchematic(plan.name(), placement.head()));
			Timed<BoxSnapshot> before = timed(() -> BoxSnapshot.ofSchematic(box, saved.result(), box, placement.orientation()));
			Timed<BoxSnapshot> now = timed(() -> BoxSnapshot.ofLevel(box, level));
			Timed<BuildDiff> diff = timed(() -> BuildDiff.between(before.result(), now.result()));
			Timed<Integer> states = timed(() -> lookUpBlocks(box, level));
			note("%-62s %6.0f ms", "Read the saved version from disk", saved.ms());
			note("%-62s %6.0f ms", "Lay it over the copy's box", before.ms());
			note("%-62s %6.0f ms", "Read the world (" + String.format(Locale.ROOT, "%,d", now.result().blockEntities().size()) + " comparators and barrels)", now.ms());
			note("%-62s %6.0f ms", "    of it, looking up the blocks alone", states.ms());
			note("%-62s %6.0f ms", "Compare (" + String.format(Locale.ROOT, "%,d", diff.result().size()) + " changes)", diff.ms());
			note("%-62s %6.0f ms", "Total", saved.ms() + before.ms() + now.ms() + diff.ms());
		});
	}

	/** Looks up every block of {@code box} the way {@link BoxSnapshot#ofLevel} does, leaving out the block entities. */
	private static int lookUpBlocks(BuildBox box, ServerLevel level) {
		BlockState[] blocks = new BlockState[Math.toIntExact(box.volume())];
		for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
			blocks[box.index(pos.getX(), pos.getY(), pos.getZ())] = level.getBlockState(pos);
		}
		return blocks.length;
	}

	/** Times what the server does for {@code plan}'s preview before sending it. */
	private void previewSteps(ClientGameTestContext context, Plan plan) {
		title("Preview of a " + plan.size() + " build, on the server");
		Timed<Schematic> saved = inBackground(context, () -> BuildStorage.readSchematic(plan.name(), 1));
		BuildBox extent = saved.result().box();
		Timed<BoxSnapshot> sampled = inBackground(context, () -> PreviewGrid.sample(saved.result(), extent, PreviewGrid.scaleFor(extent)));
		note("%-62s %6.0f ms", "Read the saved version from disk", saved.ms());
		note("%-62s %6.0f ms", "Shrink it to " + sampled.result().size() + " blocks", sampled.ms());
	}

	/** Makes version 1 of {@code plan}'s build look as if {@link #OLDER_MINECRAFT} had saved it. */
	private static void saveAsOlder(Plan plan) {
		Path file = VcsTestSupport.schematic(plan.name(), 1);
		try {
			CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
			root.getCompoundOrEmpty("Schematic").putInt("DataVersion", OLDER_DATA_VERSION);
			NbtIo.writeCompressed(root, file);
		} catch (IOException e) {
			throw new AssertionError("Failed to rewrite " + file, e);
		}
	}

	/** Loads the preview of {@code plan}'s build, too big to load by itself, as a click on it does. */
	private void clickPreview(ClientGameTestContext context, Plan plan) {
		BrowserTestSupport.open(context);
		Map<String, Long> cpu = cpu();
		long started = System.nanoTime();
		context.runOnClient(client -> BuildBrowser.download(summary(plan.name())));
		double downloaded = until(context, started, "the preview's blocks", client -> state(plan).compareTo(Thumbnail.State.MESHING) >= 0);
		double drawn = until(context, started, "the preview", client -> state(plan) == Thumbnail.State.READY);
		note("%-62s %6.0f ms", "Click to preview, downloaded", downloaded);
		note("%-62s %6.0f ms", "Click to preview, drawn", drawn);
		note("    busy: %s", busy(cpu));
		close(context);
	}

	private static Thumbnail.State state(Plan plan) {
		Thumbnail thumbnail = BuildBrowser.thumbnail(summary(plan.name()));
		if (thumbnail.state() == Thumbnail.State.FAILED) {
			throw new AssertionError("The preview of " + plan.name() + " failed: " + thumbnail.failure());
		}
		return thumbnail.state();
	}

	/** Lets the chunks of {@code box} unload and waits until they have, so they are as when the player is far away; returns how many. */
	private static int unload(ClientGameTestContext context, TestSingleplayerContext singleplayer, BuildBox box) {
		force(singleplayer, box, false);
		long started = System.nanoTime();
		while (singleplayer.getServer().computeOnServer(server -> loaded(server.overworld(), box)) > 0) {
			if (millis(started) > TIMEOUT_SECONDS * 1000) {
				throw new AssertionError("The chunks of " + box + " never unloaded");
			}
			catchUp(context, singleplayer);
		}
		return (int) chunks(box).count();
	}

	/**
	 * How many chunks of {@code box} are still in memory. One on its way out counts too: until it has been saved the
	 * game takes it back as it is instead of reading it from disk, and nothing public tells that it is still there.
	 */
	private static long loaded(ServerLevel level, BuildBox box) {
		try {
			Field field = ChunkMap.class.getDeclaredField("pendingUnloads");
			field.setAccessible(true);
			Long2ObjectMap<?> leaving = (Long2ObjectMap<?>) field.get(level.getChunkSource().chunkMap);
			return chunks(box).filter(chunk -> level.getChunkSource().hasChunk(chunk[0], chunk[1])
				|| leaving.containsKey(ChunkPos.pack(chunk[0], chunk[1]))).count();
		} catch (ReflectiveOperationException e) {
			throw new AssertionError("Failed to read which chunks are unloading", e);
		}
	}

	/** The chunks {@code box} touches, each as its x and z. */
	private static Stream<int[]> chunks(BuildBox box) {
		List<int[]> chunks = new ArrayList<>();
		for (int x = box.min().getX() >> 4; x <= box.max().getX() >> 4; x++) {
			for (int z = box.min().getZ() >> 4; z <= box.max().getZ() >> 4; z++) {
				chunks.add(new int[] {x, z});
			}
		}
		return chunks.stream();
	}

	private static void force(TestSingleplayerContext singleplayer, BuildBox box, boolean forced) {
		singleplayer.getServer().runOnServer(server -> chunks(box).forEach(chunk -> server.overworld().setChunkForced(chunk[0], chunk[1], forced)));
	}

	/**
	 * Fills {@code box} with a machine, or, if {@code changed}, swaps {@link #CHANGED_PERCENT} in a hundred of its plain
	 * blocks for others. Plain blocks are written straight into the chunks: lighting and drawing them would take far
	 * longer than what is measured here, and nobody looks at them.
	 */
	private static void fill(TestSingleplayerContext singleplayer, BuildBox box, boolean changed) {
		singleplayer.getServer().runOnServer(server -> {
			ServerLevel level = server.overworld();
			BlockState floor = Blocks.STONE_BRICKS.defaultBlockState();
			BlockState plain = Blocks.POLISHED_ANDESITE.defaultBlockState();
			BlockState redstone = Blocks.REDSTONE_BLOCK.defaultBlockState();
			BlockState air = Blocks.AIR.defaultBlockState();
			BlockState comparator = Blocks.COMPARATOR.defaultBlockState();
			BlockState barrel = Blocks.BARREL.defaultBlockState();
			BlockState swapped = Blocks.DIAMOND_BLOCK.defaultBlockState();
			int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
			chunks(box).forEach(at -> {
				LevelChunk chunk = level.getChunk(at[0], at[1]);
				BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
				for (int x = Math.max(box.min().getX(), at[0] << 4); x <= Math.min(box.max().getX(), (at[0] << 4) + 15); x++) {
					for (int z = Math.max(box.min().getZ(), at[1] << 4); z <= Math.min(box.max().getZ(), (at[1] << 4) + 15); z++) {
						for (int y = box.min().getY(); y <= box.max().getY(); y++) {
							int layer = (y - box.min().getY()) % 4;
							int hash = hash(x, y, z);
							int roll = hash % 1000;
							// On the floors stand comparators, above them barrels, as in a machine's memory.
							BlockState state = layer == 0 ? floor
								: layer == 1 && roll < 31 ? comparator
								: layer == 2 && roll < 10 ? barrel
								: roll < 250 ? plain
								: roll < 350 ? redstone
								: air;
							boolean entity = state == comparator || state == barrel;
							if (changed) {
								if (!entity && hash / 1000 % 100 < CHANGED_PERCENT) {
									chunk.getSection(chunk.getSectionIndex(y)).setBlockState(x & 15, y & 15, z & 15, swapped, false);
								}
							} else if (entity) {
								level.setBlock(pos.set(x, y, z), state, flags);
								if (level.getBlockEntity(pos) instanceof BarrelBlockEntity container) {
									container.setItem(0, new ItemStack(Items.REDSTONE, 1 + hash / 1000 % 64));
								}
							} else {
								chunk.getSection(chunk.getSectionIndex(y)).setBlockState(x & 15, y & 15, z & 15, state, false);
							}
						}
					}
				}
				chunk.markUnsaved();
			});
		});
	}

	/** A well-mixed, repeatable number for a block of the world. */
	private static int hash(int x, int y, int z) {
		int h = x * 73_856_093 ^ y * 19_349_663 ^ z * 83_492_791;
		h ^= h >>> 13;
		h *= 0x5bd1e995;
		h ^= h >>> 15;
		return h & Integer.MAX_VALUE;
	}

	/** Waits until {@code done} holds and returns how many milliseconds after {@code started} that was. */
	private static double until(ClientGameTestContext context, long started, String what, Predicate<Minecraft> done) {
		while (!context.computeOnClient(done::test)) {
			if (millis(started) > TIMEOUT_SECONDS * 1000) {
				throw new AssertionError("Gave up waiting for " + what + " after " + TIMEOUT_SECONDS + " s");
			}
			context.waitTick();
		}
		return millis(started);
	}

	/** A step's result and how long it took, in milliseconds. */
	private record Timed<T>(T result, double ms) {
	}

	private interface Step<T> {
		T run() throws IOException;
	}

	/** Runs {@code step} {@link #REPEATS} times and takes the middle time. */
	private static <T> Timed<T> timed(Step<T> step) {
		List<Timed<T>> runs = new ArrayList<>();
		for (int i = 0; i < REPEATS; i++) {
			long started = System.nanoTime();
			try {
				T result = step.run();
				runs.add(new Timed<>(result, millis(started)));
			} catch (IOException e) {
				throw new AssertionError("Failed to time a step", e);
			}
		}
		runs.sort(Comparator.comparingDouble(Timed::ms));
		return runs.get(REPEATS / 2);
	}

	/**
	 * Lets the server off the ticks it owes for the time it was frozen. A server that is behind skips the pause between
	 * ticks, which is when it unloads chunks and would hear that the world is closing: the one then never ends, and for
	 * the other the test framework waits forever.
	 */
	private static void catchUp(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runOnServer(server -> {
			try {
				Field next = MinecraftServer.class.getDeclaredField("nextTickTimeNanos");
				next.setAccessible(true);
				next.setLong(server, Util.getNanos());
			} catch (ReflectiveOperationException e) {
				throw new AssertionError("Failed to let the server catch up", e);
			}
		});
		context.waitTicks(20);
	}

	/** {@link #timed} on a thread of its own, so the game's window does not freeze meanwhile. */
	private static <T> Timed<T> inBackground(ClientGameTestContext context, Step<T> step) {
		CompletableFuture<Timed<T>> running = CompletableFuture.supplyAsync(() -> timed(step));
		while (!running.isDone()) {
			context.waitTick();
		}
		return running.join();
	}

	/** Notes, from now on, how long the server takes from one tick to the next. */
	private static void watchTicks() {
		if (watchingTicks) {
			return;
		}
		watchingTicks = true;
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			long now = System.nanoTime();
			longestTick = Math.max(longestTick, now - lastTick);
			lastTick = now;
		});
	}

	/** How long each of {@link #THREADS} has worked so far, in nanoseconds, by thread name. */
	private static Map<String, Long> cpu() {
		ThreadMXBean threads = ManagementFactory.getThreadMXBean();
		Map<String, Long> cpu = new LinkedHashMap<>();
		for (long id : threads.getAllThreadIds()) {
			var info = threads.getThreadInfo(id);
			if (info != null && THREADS.containsKey(info.getThreadName())) {
				cpu.merge(info.getThreadName(), Math.max(0, threads.getThreadCpuTime(id)), Long::sum);
			}
		}
		return cpu;
	}

	/** How long each thread has worked since {@code before}, as the report says it. */
	private static String busy(Map<String, Long> before) {
		Map<String, Long> after = cpu();
		List<String> parts = new ArrayList<>();
		THREADS.forEach((thread, name) -> parts.add(String.format(Locale.ROOT, "%s %.0f ms", name,
			(after.getOrDefault(thread, 0L) - before.getOrDefault(thread, 0L)) / 1e6)));
		return String.join(", ", parts);
	}

	private static double millis(long since) {
		return (System.nanoTime() - since) / 1e6;
	}

	private void title(String title) {
		note("== %s ==", title);
	}

	private void note(String format, Object... args) {
		String line = String.format(Locale.ROOT, format, args);
		LOGGER.info("[overlay performance] {}", line);
		report.add(line);
	}

	private void writeReport() {
		Path file = FabricLoader.getInstance().getGameDir().resolve("screenshots").resolve("mcvcs-overlay-performance.txt");
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, report);
		} catch (IOException e) {
			LOGGER.warn("Could not write {}", file, e);
		}
	}
}
