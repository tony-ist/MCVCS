package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.blockAt;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.read;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.schematic;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;
import static tony.mcvcs.gametest.VcsTestSupport.teleport;

import java.io.IOException;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildPlacement;
import tony.mcvcs.build.BuildRegistry;
import tony.mcvcs.build.BuildStorage;
import tony.mcvcs.build.Orientation;
import tony.mcvcs.build.Schematic;
import tony.mcvcs.client.place.PlacePreviewBlocks;
import tony.mcvcs.client.place.PlacePreviewKeys;
import tony.mcvcs.client.place.PlacePreviewMotion;
import tony.mcvcs.client.preview.PlacePreview;
import tony.mcvcs.client.preview.PreviewManager;
import tony.mcvcs.diff.BuildDiff;

/**
 * The copy {@code /vcs place} shows can be turned and mirrored before it is placed: with sprint held, a notch of the
 * mouse wheel turns it a quarter about its middle, and a left click on one of its sides mirrors it across that side.
 * It is placed facing that way, every block turned with it, and it stays turned for good: saving from it saves the
 * build unturned, so the unturned copy loads that version the right way round, and a turned copy just placed has no
 * changes.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsPlaceTurnGameTest extends VcsGameTest {
	private static final String BUILD_NAME = "gametest-place-turn";
	private static final String TURNED = "turned";
	/** Stairs facing east in the build's bottom north-west corner, so a turned block shows it faced round with it. */
	private static final BlockState STAIRS = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST);
	/** Where a block is changed in the turned copy, in build space, to see where saving puts it. */
	private static final BlockPos CHANGED = new BlockPos(1, 0, 0);

	@Override
	protected void run(ClientGameTestContext context) {
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getConnection().waitForChunksRender();
			// Spectating, the player stays where they are put instead of falling onto the copy.
			runCommand(context, "gamemode spectator");

			// A 3x2x2 stone box with stairs in its bottom north-west corner and gold in its top south-east one.
			BlockPos start = playerPos(singleplayer);
			BlockPos min = start.offset(2, 1, 2);
			BlockPos max = min.offset(2, 1, 1);
			fillBox(singleplayer, min, max, Blocks.STONE.defaultBlockState(), max, Blocks.GOLD_BLOCK.defaultBlockState());
			setBlock(singleplayer, min, STAIRS);
			create(context, singleplayer, BUILD_NAME, min, max);

			// Shown below the player's feet, as every copy is, facing the way the build was saved.
			BlockPos feet = start.offset(0, 10, 20);
			teleport(singleplayer, feet);
			context.waitTicks(2);
			feet = playerPos(singleplayer);
			BuildBox shown = new BuildBox(feet.offset(0, -2, 0), feet.offset(2, -1, 1));
			fillBox(singleplayer, shown.min().offset(-3, 0, -3), shown.max().offset(3, 0, 3), Blocks.AIR.defaultBlockState(), shown.min(), Blocks.AIR.defaultBlockState());
			runCommand(context, "vcs place " + BUILD_NAME + " latest " + TURNED);
			assertShowing(context, shown, Orientation.NONE);
			context.waitFor(client -> PlacePreviewBlocks.drawn());

			// Watched from the north, level with it.
			BlockPos viewpoint = new BlockPos(shown.min().getX() + 1, shown.min().getY(), shown.min().getZ() - 6);
			teleport(singleplayer, viewpoint);
			context.waitTicks(2);
			lookAt(context, shown.min(), shown.max());

			// A notch up turns it clockwise about its middle: 3 by 2 becomes 2 by 3, the long side shrinking by one and
			// the short one growing by one, half each way. A notch down turns it back exactly where it was.
			Orientation clockwise = Orientation.of(Rotation.CLOCKWISE_90);
			BuildBox turned = new BuildBox(shown.min().offset(1, 0, -1), shown.min().offset(2, 1, 1));
			sprintScroll(context, 1.0);
			assertShowing(context, turned, clockwise);
			sprintScroll(context, -1.0);
			assertShowing(context, shown, Orientation.NONE);
			context.waitFor(client -> PlacePreviewBlocks.drawn());
			assertSettled(context);

			// It turns there rather than jumping: right after the notch it is still drawn facing the old way, a quarter
			// turn back, and a moment later the new way.
			context.getInput().holdKey(options -> options.keySprint);
			try {
				context.waitTicks(1);
				PlacePreviewMotion.Pose pose = context.computeOnClient(client -> {
					PlacePreviewKeys.scrolled(client, 1.0);
					return PlacePreviewMotion.pose(PreviewManager.place());
				});
				if (Math.abs(pose.yaw() - Math.PI / 2.0) > 0.01 || pose.mirrored()) {
					throw new AssertionError("Expected the copy drawn a quarter turn back right after turning, but it is drawn " + pose);
				}
				// Its blocks stay drawn while they are meshed the new way: the mesh it had is drawn turned meanwhile.
				if (!context.computeOnClient(client -> PlacePreviewBlocks.visible())) {
					throw new AssertionError("Expected the copy's blocks to stay drawn right after turning");
				}
			} finally {
				context.getInput().releaseKey(options -> options.keySprint);
			}
			assertShowing(context, turned, clockwise);
			context.waitFor(client -> PlacePreviewBlocks.drawn());
			assertSettled(context);
			context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
			context.waitTicks(5);
			screenshotLastFrame(context, "mcvcs-vcs-place-turned");

			// Holding sprint shows the axis it turns about, with the arrow round it, seen from above and to the side.
			teleport(singleplayer, viewpoint.offset(-3, 4, 0));
			context.waitTicks(2);
			lookAt(context, turned.min(), turned.max().above(3));
			context.getInput().holdKey(options -> options.keySprint);
			try {
				context.waitTicks(5);
				screenshotLastFrame(context, "mcvcs-vcs-place-turn-axis");
			} finally {
				context.getInput().releaseKey(options -> options.keySprint);
			}
			teleport(singleplayer, viewpoint);
			context.waitTicks(2);

			// Left-clicking its north side with sprint held mirrors it north to south; the box stays where it is.
			Orientation mirrored = clockwise.then(Orientation.of(Mirror.LEFT_RIGHT));
			// It flips over rather than jumping: right after the click it is still drawn the old way, stretched by -1
			// north to south, and a moment later the new way.
			lookAt(context, turned.min(), turned.max());
			context.getInput().holdKey(options -> options.keySprint);
			try {
				context.waitTicks(1);
				PlacePreviewMotion.Pose pose = context.computeOnClient(client -> {
					PlacePreviewKeys.clicked(client);
					return PlacePreviewMotion.pose(PreviewManager.place());
				});
				if (pose.stretchZ() > -0.99 || pose.stretchX() != 1.0 || pose.yaw() != 0.0) {
					throw new AssertionError("Expected the copy drawn flipped back north to south right after mirroring, but it is drawn " + pose);
				}
			} finally {
				context.getInput().releaseKey(options -> options.keySprint);
			}
			assertShowing(context, turned, mirrored);
			context.waitFor(client -> PlacePreviewBlocks.drawn());
			assertSettled(context);
			context.waitTicks(5);
			screenshotLastFrame(context, "mcvcs-vcs-place-mirrored");

			// Its top can't be mirrored across, which it says, and nothing changes.
			teleport(singleplayer, new BlockPos(turned.min().getX(), turned.max().getY() + 6, turned.min().getZ() + 1));
			context.waitTicks(2);
			lookAt(context, turned.min(), turned.max());
			sprintClick(context);
			context.waitTicks(2);
			String overlay = context.computeOnClient(VcsTestSupport::overlayMessage);
			if (!PlacePreviewKeys.MIRROR_SIDE.equals(overlay)) {
				throw new AssertionError("Expected the action bar to say '" + PlacePreviewKeys.MIRROR_SIDE + "' but it says '" + overlay + "'");
			}
			assertShowing(context, turned, mirrored);

			// Numpad 5 places it the way it faces now.
			context.waitTicks(5);
			context.getInput().pressKey(PlacePreviewKeys.CONFIRM);
			context.waitFor(client -> PreviewManager.place() == null);
			context.waitTicks(5);
			BuildPlacement placed = placement(singleplayer, TURNED);
			if (!placed.orientation().equals(mirrored) || !placed.box().equals(turned)) {
				throw new AssertionError("Expected '" + TURNED + "' at " + turned + " facing " + mirrored + " but it is at " + placed.box() + " facing " + placed.orientation());
			}
			assertTurnedCopy(singleplayer, min, placed);
			teleport(singleplayer, viewpoint.offset(-4, 3, 0));
			context.waitTicks(2);
			lookAt(context, turned.min(), turned.max());
			context.waitTicks(5);
			screenshotLastFrame(context, "mcvcs-vcs-place-turned-placed");

			// Just placed, it has nothing to save, which means the version is compared the way the copy faces.
			if (changes(singleplayer, TURNED) != 0) {
				throw new AssertionError("Expected no changes in the copy just placed but it has " + changes(singleplayer, TURNED));
			}

			// A block changed in the turned copy is saved where it belongs in the build, unturned, with the stairs
			// facing east again and the gold back in the top south-east corner.
			BlockPos changedAt = placed.origin().offset(placed.orientation().apply(CHANGED));
			setBlock(singleplayer, changedAt, Blocks.DIAMOND_BLOCK.defaultBlockState());
			runCommand(context, "vcs save");
			context.waitTicks(5);
			Schematic saved = read(schematic(BUILD_NAME, 2));
			BlockPos savedMin = saved.box().min();
			assertState(saved.blocks().stateAt(savedMin.offset(CHANGED)), Blocks.DIAMOND_BLOCK.defaultBlockState(), "v2 at " + CHANGED.toShortString());
			assertState(saved.blocks().stateAt(savedMin), STAIRS, "v2 at 0, 0, 0");
			assertState(saved.blocks().stateAt(savedMin.offset(2, 1, 1)), Blocks.GOLD_BLOCK.defaultBlockState(), "v2 at 2, 1, 1");
			if (changes(singleplayer, TURNED) != 0) {
				throw new AssertionError("Expected no changes in the copy just saved but it has " + changes(singleplayer, TURNED));
			}

			// The unturned copy loads it the right way round.
			runCommand(context, "vcs select " + BUILD_NAME + " " + Build.MAIN);
			context.waitTicks(2);
			runCommand(context, "vcs load 2");
			context.waitTicks(5);
			assertState(blockAt(singleplayer, min.offset(CHANGED)), Blocks.DIAMOND_BLOCK.defaultBlockState(), "main at " + CHANGED.toShortString());
			assertState(blockAt(singleplayer, min), STAIRS, "main at its corner");
		}
	}

	/** Every block of the copy is the one of the build at {@code buildMin}, turned and mirrored the way the copy faces. */
	private static void assertTurnedCopy(TestSingleplayerContext singleplayer, BlockPos buildMin, BuildPlacement placed) {
		String mismatch = singleplayer.getServer().computeOnServer(server -> {
			ServerLevel level = server.overworld();
			for (BlockPos pos : BlockPos.betweenClosed(buildMin, buildMin.offset(2, 1, 1))) {
				BlockPos inBuild = pos.subtract(buildMin);
				BlockPos inCopy = placed.origin().offset(placed.orientation().apply(inBuild));
				BlockState expected = placed.orientation().apply(level.getBlockState(pos));
				BlockState actual = level.getBlockState(inCopy);
				if (!actual.equals(expected)) {
					return "Expected " + expected + " at " + inCopy.toShortString() + " for " + inBuild.toShortString() + " but found " + actual;
				}
			}
			return null;
		});
		if (mismatch != null) {
			throw new AssertionError(mismatch);
		}
	}

	/** How many blocks of the copy called {@code name} differ from the version it holds. */
	private static int changes(TestSingleplayerContext singleplayer, String name) {
		return singleplayer.getServer().computeOnServer(server -> {
			BuildPlacement placement = BuildPlacement.of(BuildRegistry.find(server, BUILD_NAME).orElseThrow(), name).orElseThrow();
			try {
				BuildBox box = placement.box();
				return BuildDiff.between(
					BoxSnapshot.ofSchematic(box, BuildStorage.readSchematic(BUILD_NAME, placement.head()), box, placement.orientation()),
					BoxSnapshot.ofLevel(box, server.overworld())).size();
			} catch (IOException e) {
				throw new AssertionError("Failed to read v" + placement.head(), e);
			}
		});
	}

	private static BuildPlacement placement(TestSingleplayerContext singleplayer, String name) {
		return singleplayer.getServer().computeOnServer(server ->
			BuildPlacement.of(BuildRegistry.find(server, BUILD_NAME).orElseThrow(), name).orElseThrow(() -> new AssertionError("No copy called " + name)));
	}

	private static void assertState(BlockState actual, BlockState expected, String where) {
		if (!actual.equals(expected)) {
			throw new AssertionError("Expected " + expected + " in " + where + " but found " + actual);
		}
	}

	/** Turns the mouse wheel by {@code amount} notches with sprint held. */
	private static void sprintScroll(ClientGameTestContext context, double amount) {
		context.getInput().holdKey(options -> options.keySprint);
		try {
			context.getInput().scroll(amount);
		} finally {
			context.getInput().releaseKey(options -> options.keySprint);
		}
	}

	/** Waits a moment, then checks the copy is drawn the way it now faces, done turning or flipping. */
	private static void assertSettled(ClientGameTestContext context) {
		context.waitTicks(10);
		PlacePreviewMotion.Pose pose = context.computeOnClient(client -> PlacePreviewMotion.pose(PreviewManager.place()));
		if (pose.turning() || !pose.offset().equals(Vec3.ZERO)) {
			throw new AssertionError("Expected the copy to be done turning, but it is still drawn " + pose);
		}
	}

	/** Left-clicks with sprint held. */
	private static void sprintClick(ClientGameTestContext context) {
		context.getInput().holdKey(options -> options.keySprint);
		try {
			context.getInput().pressKey(options -> options.keyAttack);
		} finally {
			context.getInput().releaseKey(options -> options.keySprint);
		}
	}

	/** Waits until the client shows the copy at {@code box} facing {@code orientation}. */
	private static void assertShowing(ClientGameTestContext context, BuildBox box, Orientation orientation) {
		try {
			context.waitFor(client -> {
				PlacePreview preview = PreviewManager.place();
				return preview != null && preview.box().equals(box) && preview.orientation().equals(orientation);
			});
		} catch (RuntimeException | AssertionError e) {
			PlacePreview preview = context.computeOnClient(client -> PreviewManager.place());
			throw new AssertionError("Expected a copy shown at " + box + " facing " + orientation + " but got "
				+ (preview == null ? "none" : preview.box() + " facing " + preview.orientation()), e);
		}
	}
}
