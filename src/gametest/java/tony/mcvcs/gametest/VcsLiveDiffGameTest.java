package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.putItem;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;

import java.util.Map;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.client.diff.ClientDiff;
import tony.mcvcs.client.diff.DiffHighlightRenderer;
import tony.mcvcs.client.diff.DiffManager;
import tony.mcvcs.diff.BlockChange;
import tony.mcvcs.diff.ChangeKind;

/**
 * With live changes on, the highlighted diff follows the world without running {@code /vcs changes} again, even one
 * shown with nothing changed yet: blocks
 * placed and broken, a block put back the way the version has it, a lamp lit by redstone and a barrel filled all show
 * up as they happen. With the setting off, the highlight stays as it was shown.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsLiveDiffGameTest extends VcsGameTest {
	private static final String BUILD_NAME = "gametest-live-diff";

	@Override
	protected void run(ClientGameTestContext context) {
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getConnection().waitForChunksRender();
			context.runOnClient(client -> ClientConfig.override(ClientConfig.settings().withLiveChanges(true)));

			// v1: a 3x2x2 stone box with an unlit lamp in the top north-east corner and an empty barrel in the bottom
			// north-west one.
			BlockPos min = playerPos(singleplayer).offset(2, 0, 2);
			BlockPos max = min.offset(2, 1, 1);
			BlockPos lamp = new BlockPos(max.getX(), max.getY(), min.getZ());
			BlockPos barrel = min;
			BlockPos first = new BlockPos(min.getX() + 1, max.getY(), min.getZ());
			BlockPos second = new BlockPos(min.getX() + 1, min.getY(), min.getZ());
			fillBox(singleplayer, min, max, Blocks.STONE.defaultBlockState(), lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
			setBlock(singleplayer, barrel, Blocks.BARREL.defaultBlockState());
			create(context, singleplayer, BUILD_NAME, min, max);

			// Nothing changed yet, but there is still something to show: whatever gets built next.
			runCommand(context, "vcs changes");
			waitForChanges(context, "an empty highlight", Map::isEmpty);
			setBlock(singleplayer, first, Blocks.DIAMOND_BLOCK.defaultBlockState());
			waitForChanges(context, "one changed block", changes -> changes.size() == 1 && changes.get(first) == ChangeKind.CHANGED);
			long session = context.computeOnClient(client -> DiffManager.active().session());

			// Placed and broken blocks show up without asking again.
			setBlock(singleplayer, second, Blocks.AIR.defaultBlockState());
			waitForChanges(context, "a removed block next to the changed one",
				changes -> changes.size() == 2 && changes.get(second) == ChangeKind.REMOVED);

			// A block put back the way v1 has it is no longer highlighted.
			setBlock(singleplayer, first, Blocks.STONE.defaultBlockState());
			waitForChanges(context, "only the removed block", changes -> changes.size() == 1 && changes.get(second) == ChangeKind.REMOVED);

			// Redstone: a redstone block above the lamp, outside the box, lights it.
			setBlock(singleplayer, lamp.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
			waitForChanges(context, "the lamp lit", changes -> changes.get(lamp) == ChangeKind.CHANGED);
			BlockChange lit = context.computeOnClient(client -> DiffManager.active().diff().changes().stream()
				.filter(change -> change.pos().equals(lamp)).findFirst().orElseThrow());
			if (lit.from().getValue(RedstoneLampBlock.LIT) || !lit.to().getValue(RedstoneLampBlock.LIT)) {
				throw new AssertionError("Expected the lamp to go from unlit to lit but got " + lit);
			}

			// A change of contents alone: a diamond in the barrel.
			putItem(singleplayer, barrel, 0, new ItemStack(Items.DIAMOND));
			waitForChanges(context, "the barrel filled", changes -> changes.size() == 3 && changes.get(barrel) == ChangeKind.CHANGED);

			// Every update belongs to the diff that was shown, not a new one.
			long after = context.computeOnClient(client -> DiffManager.active().session());
			if (after != session) {
				throw new AssertionError("Expected live updates to keep session " + session + " but got " + after);
			}
			context.waitFor(client -> DiffHighlightRenderer.drawn());
			lookAt(context, min, max);
			context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
			context.waitTicks(2);
			screenshotLastFrame(context, "mcvcs-live-diff");

			// Turned off, the highlight stays as it was.
			context.runOnClient(client -> ClientConfig.override(ClientConfig.settings().withLiveChanges(false)));
			context.waitTicks(5);
			setBlock(singleplayer, first, Blocks.GOLD_BLOCK.defaultBlockState());
			context.waitTicks(10);
			Map<BlockPos, ChangeKind> frozen = changes(context);
			if (frozen.size() != 3 || frozen.containsKey(first)) {
				throw new AssertionError("Expected the highlight to stay at 3 changes with live changes off but got " + frozen);
			}

			// Showing changes again picks up the gold block.
			runCommand(context, "vcs changes");
			waitForChanges(context, "the gold block after asking again", changes -> changes.size() == 4 && changes.get(first) == ChangeKind.CHANGED);

				// Shown with live changes off, then switched on: what was built meanwhile catches up, and later blocks follow.
				setBlock(singleplayer, first, Blocks.STONE.defaultBlockState());
				context.waitTicks(10);
				if (changes(context).size() != 4) {
					throw new AssertionError("Expected the highlight to stay at 4 changes with live changes off but got " + changes(context));
				}
				context.runOnClient(client -> ClientConfig.override(ClientConfig.settings().withLiveChanges(true)));
				waitForChanges(context, "the stone block put back after switching live on", changes -> changes.size() == 3 && !changes.containsKey(first));
				setBlock(singleplayer, first, Blocks.GOLD_BLOCK.defaultBlockState());
				waitForChanges(context, "the gold block again with live on", changes -> changes.size() == 4 && changes.get(first) == ChangeKind.CHANGED);

			// Blocks set past the chunk, as Alternate Current sets redstone dust, are followed both ways too.
			setBlockPastChunk(singleplayer, first, Blocks.STONE.defaultBlockState());
			waitForChanges(context, "the stone block put back past the chunk", changes -> changes.size() == 3 && !changes.containsKey(first));
			setBlockPastChunk(singleplayer, first, Blocks.GOLD_BLOCK.defaultBlockState());
			waitForChanges(context, "the gold block set past the chunk", changes -> changes.size() == 4 && changes.get(first) == ChangeKind.CHANGED);

			runCommand(context, "vcs changes off");
			context.waitFor(client -> DiffManager.active() == null);
		} finally {
			context.runOnClient(client -> ClientConfig.load());
		}
	}

	/**
	 * Sets a block straight in its chunk section and only tells the clients, never calling {@code LevelChunk.setBlockState},
	 * the way Alternate Current sets redstone dust.
	 */
	private static void setBlockPastChunk(TestSingleplayerContext singleplayer, BlockPos pos, BlockState state) {
		singleplayer.getServer().runOnServer(server -> {
			ServerLevel level = server.overworld();
			LevelChunk chunk = level.getChunkAt(pos);
			chunk.getSection(chunk.getSectionIndex(pos.getY())).setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, state);
			level.getChunkSource().blockChanged(pos);
			chunk.markUnsaved();
		});
	}

	private static Map<BlockPos, ChangeKind> changes(ClientGameTestContext context) {
		return context.computeOnClient(client -> {
			ClientDiff diff = DiffManager.active();
			Map<BlockPos, ChangeKind> kinds = new java.util.HashMap<>();
			if (diff != null) {
				for (BlockChange change : diff.diff().changes()) {
					kinds.put(change.pos(), change.kind());
				}
			}
			return kinds;
		});
	}

	private static void waitForChanges(ClientGameTestContext context, String what, Predicate<Map<BlockPos, ChangeKind>> expected) {
		try {
			context.waitFor(client -> {
				ClientDiff diff = DiffManager.active();
				if (diff == null) {
					return false;
				}
				Map<BlockPos, ChangeKind> kinds = new java.util.HashMap<>();
				for (BlockChange change : diff.diff().changes()) {
					kinds.put(change.pos(), change.kind());
				}
				return expected.test(kinds);
			}, 200);
		} catch (AssertionError e) {
			throw new AssertionError("Expected " + what + " but the highlight shows " + changes(context), e);
		}
	}
}
