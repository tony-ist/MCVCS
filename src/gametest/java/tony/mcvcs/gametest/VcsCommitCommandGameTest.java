package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.VcsTestSupport.assertBlock;
import static tony.mcvcs.gametest.VcsTestSupport.assertOrigin;
import static tony.mcvcs.gametest.VcsTestSupport.assertSize;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.read;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.schematic;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;

import tony.mcvcs.build.Build;
import tony.mcvcs.build.Schematic;
import tony.mcvcs.client.diff.DiffManager;
import tony.mcvcs.command.VcsCommandCommit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Blocks;

/**
 * {@code /vcs save} saves the box captured at create time as the next version, and warns in yellow, without
 * refusing, when blocks outside the box touch it. A box that has not changed since the version it holds is refused,
 * and no version is written.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsCommitCommandGameTest extends VcsGameTest {
	private static final String BUILD_NAME = "gametest-commit";

	/** Every game message the client has received, filled on the client thread. */
	private static final List<Component> RECEIVED = new ArrayList<>();

	static {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> { if (!overlay) RECEIVED.add(VcsTestSupport.withoutPrefix(message)); });
	}

	@Override
	protected void run(ClientGameTestContext context) {
		// Before the world exists: the player is told their selection on join, so it must be gone by then.
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getClientLevel().waitForChunksRender();

			// Same 3x2x2 box as the create test, stone with a gold block at the top north-west corner, but hovering one
			// block above the ground so that nothing touches it.
			BlockPos min = playerPos(singleplayer).offset(2, 1, 2);
			BlockPos max = min.offset(2, 1, 1);
			BlockPos originCorner = new BlockPos(min.getX(), max.getY(), min.getZ());
			BlockPos expectedOrigin = originCorner.above();
			BlockPos opposite = min.offset(max).subtract(originCorner);
			BlockPos gold = originCorner;

			fillBox(singleplayer, min, max, Blocks.STONE.defaultBlockState(), gold, Blocks.GOLD_BLOCK.defaultBlockState());

			// Nothing to commit before a build has been created.
			runCommand(context, "vcs save");
			if (Files.exists(schematic(BUILD_NAME, 2))) {
				throw new AssertionError("Commit without a selected build must not write " + schematic(BUILD_NAME, 2));
			}

			create(context, singleplayer, BUILD_NAME, min, max);
			read(schematic(BUILD_NAME, 1));

			// Edit the box itself; commit follows the box captured at create time and sees the edit.
			setBlock(singleplayer, opposite, Blocks.DIAMOND_BLOCK.defaultBlockState());

			List<Component> committed = run(context, "vcs save");
			Schematic v2 = read(schematic(BUILD_NAME, 2));
			assertOrigin(v2, expectedOrigin);
			assertSize(v2, new Vec3i(3, 2, 2));
			assertBlock(v2, originCorner, Blocks.GOLD_BLOCK);
			assertBlock(v2, opposite, Blocks.DIAMOND_BLOCK);
			// Nothing touches the box, so the commit message is all there is.
			assertMessages(committed, List.of("Saved " + BUILD_NAME + "/" + Build.MAIN + " as v2"));

			// Nothing inside the box has changed since v2, so there is nothing to commit, even with a block now
			// touching the box only at a corner, which is outside it. With a tag, the refusal points at /vcs label.
			BlockPos outside = max.offset(1, 1, 1);
			setBlock(singleplayer, outside, Blocks.GOLD_BLOCK.defaultBlockState());
			assertMessages(run(context, "vcs save"), List.of("Nothing to save: " + BUILD_NAME + "/" + Build.MAIN + " has no changes since v2"));
			assertMessages(run(context, "vcs save 2.0.0"),
				List.of("Nothing to save: " + BUILD_NAME + "/" + Build.MAIN + " has no changes since v2; run /vcs label 2 2.0.0 to label that version"));
			if (Files.exists(schematic(BUILD_NAME, 3))) {
				throw new AssertionError("Commit without changes must not write " + schematic(BUILD_NAME, 3));
			}

			// A change inside the box bumps the version. The block touching the box is left out of it, and a yellow
			// warning says so.
			setBlock(singleplayer, min, Blocks.DIAMOND_BLOCK.defaultBlockState());
			// The changes are highlighted before saving and gone after, as they are all in the new version.
			runCommand(context, "vcs changes");
			context.waitFor(client -> DiffManager.active() != null);
			List<Component> warned = run(context, "vcs save");
			if (context.computeOnClient(client -> DiffManager.active()) != null) {
				throw new AssertionError("Expected the changes to be hidden after saving");
			}
			Schematic v3 = read(schematic(BUILD_NAME, 3));
			assertOrigin(v3, expectedOrigin);
			assertSize(v3, new Vec3i(3, 2, 2));
			assertBlock(v3, opposite, Blocks.DIAMOND_BLOCK);
			assertBlock(v3, min, Blocks.DIAMOND_BLOCK);
			assertMessages(warned, List.of("Saved " + BUILD_NAME + "/" + Build.MAIN + " as v3", VcsCommandCommit.notEnclosedWarning(false).getString()));
			if (!TextColor.fromLegacyFormat(ChatFormatting.YELLOW).equals(warned.get(1).getStyle().getColor())) {
				throw new AssertionError("Expected the warning to be yellow but its style is " + warned.get(1).getStyle());
			}

			context.takeScreenshot("mcvcs-vcs-commit");
		}
	}

	/** Runs {@code command} and returns every game message it produced, in order. */
	private static List<Component> run(ClientGameTestContext context, String command) {
		context.runOnClient(client -> RECEIVED.clear());
		runCommand(context, command);
		context.waitTicks(5);
		return context.computeOnClient(client -> List.copyOf(RECEIVED));
	}

	/** The messages are exactly {@code prefixes} long and each starts with its prefix. */
	private static void assertMessages(List<Component> messages, List<String> prefixes) {
		List<String> texts = messages.stream().map(Component::getString).toList();
		if (texts.size() != prefixes.size()) {
			throw new AssertionError("Expected messages starting with " + prefixes + " but got " + texts);
		}
		for (int i = 0; i < prefixes.size(); i++) {
			if (!texts.get(i).startsWith(prefixes.get(i))) {
				throw new AssertionError("Expected message " + i + " to start with '" + prefixes.get(i) + "' but got " + texts);
			}
		}
	}
}
