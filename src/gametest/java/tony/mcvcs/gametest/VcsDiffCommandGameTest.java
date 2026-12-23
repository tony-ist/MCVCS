package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.putItem;
import static tony.mcvcs.gametest.VcsTestSupport.read;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.schematic;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;
import static tony.mcvcs.gametest.VcsTestSupport.suggestions;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.client.diff.ClientDiff;
import tony.mcvcs.client.diff.DiffHighlightRenderer;
import tony.mcvcs.client.diff.DiffHighlights;
import tony.mcvcs.client.diff.DiffManager;
import tony.mcvcs.diff.BlockChange;
import tony.mcvcs.diff.BuildDiff;
import tony.mcvcs.diff.ChangeKind;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * {@code /vcs changes} finds every block that differs between a saved version and the world, by state or by the data of
 * its block entity, tells them apart by whether they were added, removed or changed, and has the client highlight
 * them until {@code /vcs changes off}.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsDiffCommandGameTest extends VcsGameTest {
	private static final String BUILD_NAME = "gametest-diff";

	@Override
	protected void run(ClientGameTestContext context) {
		// Before the world exists: the player is told their selection on join, so it must be gone by then.
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getConnection().waitForChunksRender();
			// The highlight as shown, not kept up to date: that is VcsLiveDiffGameTest's.
			context.runOnClient(client -> ClientConfig.override(ClientConfig.settings().withLiveChanges(false)));
			context.waitTicks(2);

			// v1: a 3x2x2 stone box in front of and to the right of the player, with a gold block in the top north-west
			// corner, the top north-east corner left empty and an empty barrel in the bottom north-west corner; all
			// three face the player.
			BlockPos min = playerPos(singleplayer).offset(2, 0, 2);
			BlockPos max = min.offset(2, 1, 1);
			BlockPos gold = new BlockPos(min.getX(), max.getY(), min.getZ());
			BlockPos hole = new BlockPos(max.getX(), max.getY(), min.getZ());
			BlockPos middle = new BlockPos(min.getX() + 1, max.getY(), min.getZ());
			BlockPos barrel = new BlockPos(min.getX(), min.getY(), min.getZ());
			BuildBox box = new BuildBox(min, max);

			fillBox(singleplayer, min, max, Blocks.STONE.defaultBlockState(), gold, Blocks.GOLD_BLOCK.defaultBlockState());
			setBlock(singleplayer, hole, Blocks.AIR.defaultBlockState());
			setBlock(singleplayer, barrel, Blocks.BARREL.defaultBlockState());
			create(context, singleplayer, BUILD_NAME, min, max);
			read(schematic(BUILD_NAME, 1));

			// Tab completion offers every version of the selected build alongside "off".
			assertSuggestions(singleplayer, "vcs changes ", List.of("-h", "1", "off"));

			// Nothing has changed since v1, so nothing is highlighted.
			runCommand(context, "vcs changes");
			assertNoDiff(context);

			// One block of each kind: the hole filled in, the gold block dug out, and a stone block swapped for diamond.
			// Plus a change that leaves the block itself alone: a diamond put into the barrel.
			setBlock(singleplayer, hole, Blocks.DIAMOND_BLOCK.defaultBlockState());
			setBlock(singleplayer, gold, Blocks.AIR.defaultBlockState());
			setBlock(singleplayer, middle, Blocks.DIAMOND_BLOCK.defaultBlockState());
			putItem(singleplayer, barrel, 0, new ItemStack(Items.DIAMOND));

			// Nothing to diff beyond the latest version; the earlier result stands.
			runCommand(context, "vcs changes 2");
			assertNoDiff(context);

			// With no version given the world is compared against the latest version, v1 for now.
			runCommand(context, "vcs changes");
			ClientDiff diff = waitForDiff(context, 1);
			assertDiff(diff, BUILD_NAME + "/" + Build.MAIN, 1, box);
			assertChanges(diff.diff(), Map.of(
				hole, new Expected(ChangeKind.ADDED, Blocks.AIR, Blocks.DIAMOND_BLOCK, false),
				gold, new Expected(ChangeKind.REMOVED, Blocks.GOLD_BLOCK, Blocks.AIR, false),
				middle, new Expected(ChangeKind.CHANGED, Blocks.STONE, Blocks.DIAMOND_BLOCK, false),
				barrel, new Expected(ChangeKind.CHANGED, Blocks.BARREL, Blocks.BARREL, true)
			));
			// The changed blocks touch but differ in kind (the two changed ones only diagonally), so each is a cube of
			// its own: 6 faces and 12 edges.
			assertShell(diff.shell(), Map.of(ChangeKind.CHANGED, 12, ChangeKind.REMOVED, 6, ChangeKind.ADDED, 6),
				Map.of(ChangeKind.CHANGED, 24, ChangeKind.REMOVED, 12, ChangeKind.ADDED, 12));

			lookAt(context, min, max);
			screenshotLastFrame(context, "mcvcs-vcs-diff");

			// v2 is the world as it is now, so diffing against it finds nothing and drops the highlights: the barrel's
			// contents read back from the schematic the same as from the world. Diffing against v1 explicitly finds
			// the same four blocks again.
			runCommand(context, "vcs save");
			read(schematic(BUILD_NAME, 2));
			assertSuggestions(singleplayer, "vcs changes ", List.of("-h", "1", "2", "off"));

			runCommand(context, "vcs changes");
			assertNoDiff(context);
			runCommand(context, "vcs changes 1");
			diff = waitForDiff(context, 1);
			assertDiff(diff, BUILD_NAME + "/" + Build.MAIN, 1, box);
			if (diff.diff().size() != 4) {
				throw new AssertionError("Expected 4 changes against v1 but got " + diff.diff().changes());
			}

			// Taking the diamond out again makes the barrel match v1 but not v2.
			putItem(singleplayer, barrel, 0, ItemStack.EMPTY);
			runCommand(context, "vcs changes");
			diff = waitForDiff(context, 2);
			assertChanges(diff.diff(), Map.of(barrel, new Expected(ChangeKind.CHANGED, Blocks.BARREL, Blocks.BARREL, true)));

			runCommand(context, "vcs changes off");
			assertNoDiff(context);
			screenshotLastFrame(context, "mcvcs-vcs-diff-off");

			// Neighbouring blocks changed the same way merge into one box; unchanged blocks between them keep them apart.
			assertMerging(box);

			screenshotShell(context, singleplayer);
		} finally {
			context.runOnClient(client -> ClientConfig.load());
		}
	}

	/**
	 * A bigger build to look at: a front wall swapped for diamond, framed by an L of added planks, and a 2x2x2 hole dug
	 * into the side. Each region shows as one tinted surface outlined only where it turns a corner.
	 */
	private static void screenshotShell(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		BlockPos min = playerPos(singleplayer).offset(-9, 0, 4);
		BlockPos max = min.offset(6, 3, 4);
		fill(singleplayer, min, max, Blocks.STONE.defaultBlockState());
		// The front's east two columns and top row start out empty, to be filled in later.
		fill(singleplayer, min.offset(5, 0, 0), min.offset(6, 3, 0), Blocks.AIR.defaultBlockState());
		fill(singleplayer, min.offset(0, 3, 0), min.offset(4, 3, 0), Blocks.AIR.defaultBlockState());
		create(context, singleplayer, BUILD_NAME + "-shell", min, max);

		fill(singleplayer, min, min.offset(4, 2, 0), Blocks.DIAMOND_BLOCK.defaultBlockState());
		fill(singleplayer, min.offset(5, 0, 0), min.offset(6, 3, 0), Blocks.OAK_PLANKS.defaultBlockState());
		fill(singleplayer, min.offset(0, 3, 0), min.offset(4, 3, 0), Blocks.OAK_PLANKS.defaultBlockState());
		fill(singleplayer, min.offset(5, 1, 2), min.offset(6, 2, 3), Blocks.AIR.defaultBlockState());

		runCommand(context, "vcs changes");
		context.waitFor(client -> {
			ClientDiff diff = DiffManager.active();
			return diff != null && diff.name().startsWith(BUILD_NAME + "-shell") && DiffHighlightRenderer.drawn();
		});
		lookAt(context, min, max);
		context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		screenshotLastFrame(context, "mcvcs-vcs-diff-shell");

		// A stone wall outside the build, just in front of its west half: the changes behind it are hidden, unless the
		// settings show them through the blocks in front of them.
		fill(singleplayer, min.offset(0, 0, -1), min.offset(3, 3, -1), Blocks.STONE.defaultBlockState());
		context.waitTicks(5);
		screenshotLastFrame(context, "mcvcs-vcs-diff-shell-behind-wall");
		context.runOnClient(client -> ClientConfig.override(ClientConfig.settings().withChangesOnTop(true)));
		try {
			context.waitTicks(2);
			screenshotLastFrame(context, "mcvcs-vcs-diff-shell-on-top");
		} finally {
			context.runOnClient(client -> ClientConfig.load());
		}
	}

	private static void fill(TestSingleplayerContext singleplayer, BlockPos from, BlockPos to, BlockState state) {
		singleplayer.getServer().runOnServer(server -> {
			for (BlockPos pos : BlockPos.betweenClosed(from, to)) {
				server.overworld().setBlockAndUpdate(pos, state);
			}
		});
	}

	private record Expected(ChangeKind kind, Block from, Block to, boolean dataChanged) {
	}

	private static ClientDiff waitForDiff(ClientGameTestContext context, int version) {
		context.waitFor(client -> {
			ClientDiff diff = DiffManager.active();
			return diff != null && diff.version() == version && DiffHighlightRenderer.drawn();
		});
		return context.computeOnClient(client -> DiffManager.active());
	}

	private static void assertSuggestions(TestSingleplayerContext singleplayer, String command, List<String> expected) {
		List<String> actual = suggestions(singleplayer, command);
		if (!new HashSet<>(actual).equals(new HashSet<>(expected))) {
			throw new AssertionError("Expected /" + command + " to suggest " + expected + " but got " + actual);
		}
	}

	private static void assertNoDiff(ClientGameTestContext context) {
		context.waitTicks(5);
		ClientDiff diff = context.computeOnClient(client -> DiffManager.active());
		if (diff != null) {
			throw new AssertionError("Expected no diff but '" + diff.name() + "' v" + diff.version() + " is highlighted with " + diff.diff().changes());
		}
	}

	private static void assertDiff(ClientDiff diff, String label, int version, BuildBox box) {
		if (!diff.name().equals(label) || diff.version() != version) {
			throw new AssertionError("Expected diff of '" + label + "' v" + version + " but got '" + diff.name() + "' v" + diff.version());
		}
		if (!diff.dimension().equals(Level.OVERWORLD)) {
			throw new AssertionError("Expected diff in the overworld but got " + diff.dimension());
		}
		if (!diff.diff().box().equals(box)) {
			throw new AssertionError("Expected diff box " + box + " but got " + diff.diff().box());
		}
	}

	/** The diff holds exactly {@code expected}: one change per position, each of the given kind and states. */
	private static void assertChanges(BuildDiff diff, Map<BlockPos, Expected> expected) {
		if (diff.size() != expected.size()) {
			throw new AssertionError("Expected " + expected.size() + " changes at " + expected.keySet() + " but got " + diff.changes());
		}
		for (BlockChange change : diff.changes()) {
			Expected want = expected.get(change.pos());
			if (want == null) {
				throw new AssertionError("Unexpected change at " + change.pos() + ": " + change);
			}
			if (change.kind() != want.kind() || change.from().getBlock() != want.from() || change.to().getBlock() != want.to() || change.dataChanged() != want.dataChanged()) {
				throw new AssertionError("Expected " + want + " at " + change.pos() + " but got " + change);
			}
		}
		Map<ChangeKind, Integer> counts = diff.counts();
		for (ChangeKind kind : ChangeKind.values()) {
			long want = expected.values().stream().filter(e -> e.kind() == kind).count();
			if (counts.get(kind) != want) {
				throw new AssertionError("Expected " + want + " " + kind + " changes but counted " + counts.get(kind));
			}
		}
	}

	/** The shell has exactly the given number of faces and edges per kind of change. */
	private static void assertShell(DiffHighlights.Shell shell, Map<ChangeKind, Integer> faces, Map<ChangeKind, Integer> edges) {
		for (ChangeKind kind : ChangeKind.values()) {
			long faceCount = shell.faces().stream().filter(f -> f.kind() == kind).count();
			long edgeCount = shell.edges().stream().filter(e -> e.kind() == kind).count();
			if (faceCount != faces.getOrDefault(kind, 0) || edgeCount != edges.getOrDefault(kind, 0)) {
				throw new AssertionError("Expected " + faces.getOrDefault(kind, 0) + " faces and " + edges.getOrDefault(kind, 0) + " edges for "
					+ kind + " but got " + faceCount + " and " + edgeCount + ": " + shell);
			}
		}
	}

	/**
	 * Without the world: a full column of changes of one kind merges into one cuboid shell, one of a different kind
	 * next to it keeps its own, a single block cut off by an unchanged one gets its own, and an L of blocks gets only
	 * its outline, concave corner included, with no edges between its blocks.
	 */
	private static void assertMerging(BuildBox box) {
		BlockPos min = box.min();
		BlockPos max = box.max();
		BuildDiff diff = new BuildDiff(box, List.of(
			// Top layer, west column: two blocks along z, both added.
			new BlockChange(new BlockPos(min.getX(), max.getY(), min.getZ()), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState()),
			new BlockChange(new BlockPos(min.getX(), max.getY(), max.getZ()), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState()),
			// Bottom layer, same column: also added, so the column merges into one 1x2x2 box.
			new BlockChange(new BlockPos(min.getX(), min.getY(), min.getZ()), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState()),
			new BlockChange(new BlockPos(min.getX(), min.getY(), max.getZ()), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState()),
			// Middle column, top: removed, so it cannot join the added ones.
			new BlockChange(new BlockPos(min.getX() + 1, max.getY(), min.getZ()), Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState()),
			// East column, top, far z: added but separated from the west column by the middle one.
			new BlockChange(new BlockPos(max.getX(), max.getY(), max.getZ()), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState())
		));
		DiffHighlights.Shell shell = DiffHighlights.build(diff);
		assertShell(shell, Map.of(ChangeKind.ADDED, 12, ChangeKind.REMOVED, 6), Map.of(ChangeKind.ADDED, 24, ChangeKind.REMOVED, 12));
		// The column's west face is one 2x2 rectangle, outset just past the blocks.
		double west = min.getX() - DiffHighlights.OUTSET;
		boolean westFace = shell.faces().stream().anyMatch(f -> f.kind() == ChangeKind.ADDED
			&& f.a().x == west && f.b().x == west && f.c().x == west && f.d().x == west
			&& new AABB(f.a(), f.c()).getYsize() == 2 && new AABB(f.a(), f.c()).getZsize() == 2);
		if (!westFace) {
			throw new AssertionError("Expected the added column's west side as one 2x2 face but got " + shell.faces());
		}

		// An L of three blocks on the bottom layer: two rectangles on top and on the bottom, six sides (two of them
		// merged along the long outer walls), and 6 + 6 + 6 edges around its six corners.
		BuildDiff ell = new BuildDiff(box, List.of(
			new BlockChange(min, Blocks.STONE.defaultBlockState(), Blocks.DIRT.defaultBlockState()),
			new BlockChange(min.east(), Blocks.STONE.defaultBlockState(), Blocks.DIRT.defaultBlockState()),
			new BlockChange(min.south(), Blocks.STONE.defaultBlockState(), Blocks.DIRT.defaultBlockState())
		));
		assertShell(DiffHighlights.build(ell), Map.of(ChangeKind.CHANGED, 10), Map.of(ChangeKind.CHANGED, 18));

		// A lone block in the far corner, with nothing changed at the near one, gets its shell where it is.
		DiffHighlights.Shell far = DiffHighlights.build(new BuildDiff(box, List.of(
			new BlockChange(max, Blocks.STONE.defaultBlockState(), Blocks.DIRT.defaultBlockState()))));
		assertShell(far, Map.of(ChangeKind.CHANGED, 6), Map.of(ChangeKind.CHANGED, 12));
		AABB around = new AABB(max).inflate(DiffHighlights.OUTSET + 1.0E-6);
		if (!far.faces().stream().allMatch(f -> around.contains(f.a()) && around.contains(f.c()))
			|| !far.edges().stream().allMatch(e -> around.contains(e.start()) && around.contains(e.end()))) {
			throw new AssertionError("Expected the shell of the lone block around " + max + " but got " + far);
		}

		if (!DiffHighlights.build(new BuildDiff(box, List.of())).faces().isEmpty()) {
			throw new AssertionError("Expected no shell for a diff without changes");
		}
	}
}
