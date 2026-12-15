package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.assertLeftOf;
import static tony.mcvcs.gametest.BrowserTestSupport.clickHeader;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.visibleHeaderButton;
import static tony.mcvcs.gametest.VcsTestSupport.blockAt;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;
import static tony.mcvcs.gametest.VcsTestSupport.teleport;

import java.util.ArrayList;
import java.util.List;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildRegistry;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * {@code /vcs undo}, and the overlay's Undo placing button, take back the last place or paste: a placed copy is
 * removed and whatever a forced placement overwrote comes back, and a paste has its blocks emptied. Undo is refused
 * while those blocks have changed, and for good once the copy has been saved since.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsUndoCommandGameTest extends VcsGameTest {
	private static final String DECO = "gametest-undo-deco";

	/** Every game message the client has received, filled on the client thread. */
	private static final List<Component> RECEIVED = new ArrayList<>();

	static {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> { if (!overlay) RECEIVED.add(VcsTestSupport.withoutPrefix(message)); });
	}

	@Override
	protected void run(ClientGameTestContext context) {
		resetBuilds();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
			singleplayer.getClientLevel().waitForChunksRender();
			ClientConfig.override(BrowserTestSupport.settings(0.0));
			// The copies land below the player's feet, so they spectate to stay put.
			runCommand(context, "gamemode spectator");
			BlockPos start = playerPos(singleplayer);

			assertOnlyMessage(run(context, "vcs undo"), "Nothing to undo");

			// The decoration: a 3x3x3 box of air with stone in one corner, glass in the middle and gold in the far corner.
			BlockPos decoMin = start.offset(2, 1, 2);
			BlockPos decoMax = decoMin.offset(2, 2, 2);
			fillBox(singleplayer, decoMin, decoMax, Blocks.AIR.defaultBlockState(), decoMin, Blocks.STONE.defaultBlockState());
			setBlock(singleplayer, decoMin.offset(1, 1, 1), Blocks.GLASS.defaultBlockState());
			setBlock(singleplayer, decoMax, Blocks.GOLD_BLOCK.defaultBlockState());
			create(context, singleplayer, DECO, decoMin, decoMax);

			// A forced copy, in the air off to the side, over a dirt block where the decoration has air.
			teleport(singleplayer, start.offset(12, 6, 0));
			context.waitTicks(2);
			BlockPos copyMin = playerPos(singleplayer).offset(0, -3, 0);
			BlockPos copyMax = copyMin.offset(2, 2, 2);
			BlockPos dirt = copyMin.offset(1, 0, 1);
			setBlock(singleplayer, dirt, Blocks.DIRT.defaultBlockState());
			place(context, "a");
			assertBlock(singleplayer, copyMin, Blocks.STONE.defaultBlockState());
			assertBlock(singleplayer, dirt, Blocks.AIR.defaultBlockState());
			assertPlacements(singleplayer, List.of("a", Build.MAIN));

			// The overlay offers to undo it, in its top left corner.
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO) != null);
			screenshot(context, "mcvcs-builds-overlay-undo");
			close(context);
			// Lining up another copy, it comes after Confirm placing and Cancel placing.
			assertOnlyMessage(run(context, "vcs place " + DECO + " latest x"), "Showing " + DECO + "/x");
			context.waitFor(client -> PreviewManager.place() != null);
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_PLACE) != null
				&& visibleHeaderButton(client, BuildBrowserScreen.UNDO) != null);
			assertLeftOf(context, BuildBrowserScreen.CANCEL_PLACE, BuildBrowserScreen.UNDO);
			screenshot(context, "mcvcs-builds-overlay-undo-placing");
			close(context);
			assertOnlyMessage(run(context, "vcs cancelPlace"), "Dropped the copy of " + DECO + "/x");
			context.waitFor(client -> PreviewManager.place() == null);

			// Built on since, it is refused, and stays on offer.
			BlockPos middle = copyMin.offset(1, 1, 1);
			setBlock(singleplayer, middle, Blocks.DIAMOND_BLOCK.defaultBlockState());
			assertOnlyMessage(run(context, "vcs undo"), "Can't undo: " + DECO + "/a has 1 unsaved change since you placed it");
			assertPlacements(singleplayer, List.of("a", Build.MAIN));

			// Put back as it was, the overlay's button removes the copy and brings the dirt back.
			setBlock(singleplayer, middle, Blocks.GLASS.defaultBlockState());
			lookAt(context, copyMin, copyMax);
			screenshotLastFrame(context, "mcvcs-vcs-undo-before");
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO) != null);
			context.runOnClient(client -> RECEIVED.clear());
			clickHeader(context, BuildBrowserScreen.UNDO);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO) == null);
			context.waitTicks(5);
			assertOnlyMessage(context.computeOnClient(client -> List.copyOf(RECEIVED)), "Removed " + DECO + "/a, the copy you placed, and put back the 1 block it overwrote");
			close(context);
			assertPlacements(singleplayer, List.of(Build.MAIN));
			assertBlock(singleplayer, copyMin, Blocks.AIR.defaultBlockState());
			assertBlock(singleplayer, middle, Blocks.AIR.defaultBlockState());
			assertBlock(singleplayer, dirt, Blocks.DIRT.defaultBlockState());
			lookAt(context, copyMin, copyMax);
			screenshotLastFrame(context, "mcvcs-vcs-undo-after");
			assertOnlyMessage(run(context, "vcs undo"), "Nothing to undo");

			// A copy saved since is no longer the one that was placed: undo is refused, and the overlay stops offering it.
			place(context, "b");
			setBlock(singleplayer, middle, Blocks.DIAMOND_BLOCK.defaultBlockState());
			run(context, "vcs save");
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO) == null);
			close(context);
			assertOnlyMessage(run(context, "vcs undo"), "Can't undo: " + DECO + "/b was saved, loaded or removed since you placed it");
			assertPlacements(singleplayer, List.of("b", Build.MAIN));
			assertOnlyMessage(run(context, "vcs undo"), "Nothing to undo");

			// A paste, somewhere clear.
			teleport(singleplayer, start.offset(-12, 6, 0));
			context.waitTicks(2);
			BlockPos pasteMin = playerPos(singleplayer).offset(0, -3, 0);
			BlockPos gap = pasteMin.offset(1, 0, 0);
			BlockPos gold = pasteMin.offset(2, 2, 2);
			assertOnlyMessage(run(context, "vcs place " + DECO + " 1 -p"), "Showing " + DECO + " v1 to paste");
			context.waitFor(client -> PreviewManager.place() != null);
			assertOnlyMessage(run(context, "vcs confirmPlace"), "Pasted " + DECO + " v1 (3 blocks)");
			context.waitFor(client -> PreviewManager.place() == null);
			assertBlock(singleplayer, gold, Blocks.GOLD_BLOCK.defaultBlockState());

			// A pasted block changed refuses it.
			setBlock(singleplayer, gold, Blocks.DIAMOND_BLOCK.defaultBlockState());
			assertOnlyMessage(run(context, "vcs undo"), "Can't undo: 1 block you pasted of " + DECO + " has changed since");
			// Put back, it goes, and a block built in a gap of the paste stays.
			setBlock(singleplayer, gold, Blocks.GOLD_BLOCK.defaultBlockState());
			setBlock(singleplayer, gap, Blocks.DIRT.defaultBlockState());
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO) != null);
			close(context);
			assertOnlyMessage(run(context, "vcs undo"), "Removed the 3 blocks of " + DECO + " you pasted");
			assertBlock(singleplayer, pasteMin, Blocks.AIR.defaultBlockState());
			assertBlock(singleplayer, pasteMin.offset(1, 1, 1), Blocks.AIR.defaultBlockState());
			assertBlock(singleplayer, gold, Blocks.AIR.defaultBlockState());
			assertBlock(singleplayer, gap, Blocks.DIRT.defaultBlockState());
			assertOnlyMessage(run(context, "vcs undo"), "Nothing to undo");
		} finally {
			ClientConfig.load();
		}
	}

	/** Places the decoration as copy {@code copy} where the player hangs, overwriting whatever is in the way. */
	private static void place(ClientGameTestContext context, String copy) {
		assertOnlyMessage(run(context, "vcs place " + DECO + " latest " + copy), "Showing " + DECO + "/" + copy);
		context.waitFor(client -> PreviewManager.place() != null);
		assertOnlyMessage(run(context, "vcs confirmPlace -f"), "Placed " + DECO + "/" + copy);
		context.waitFor(client -> PreviewManager.place() == null);
	}

	private static void assertBlock(TestSingleplayerContext singleplayer, BlockPos pos, BlockState expected) {
		BlockState actual = blockAt(singleplayer, pos);
		if (actual != expected) {
			throw new AssertionError("Expected " + expected + " at " + pos.toShortString() + " but found " + actual);
		}
	}

	private static void assertPlacements(TestSingleplayerContext singleplayer, List<String> expected) {
		List<String> actual = singleplayer.getServer().computeOnServer(server ->
			BuildRegistry.find(server, DECO).map(Build::placementNames).orElse(List.of()));
		if (!actual.equals(expected)) {
			throw new AssertionError("Expected " + DECO + " to have copies " + expected + " but got " + actual);
		}
	}

	/** Runs {@code command} and returns every game message it produced, in order. */
	private static List<Component> run(ClientGameTestContext context, String command) {
		context.waitTicks(5);
		context.runOnClient(client -> RECEIVED.clear());
		runCommand(context, command);
		context.waitTicks(5);
		return context.computeOnClient(client -> List.copyOf(RECEIVED));
	}

	private static void assertOnlyMessage(List<Component> messages, String prefix) {
		if (messages.size() != 1 || !messages.get(0).getString().startsWith(prefix)) {
			throw new AssertionError("Expected only a message starting with '" + prefix + "' but got " + messages.stream().map(Component::getString).toList());
		}
	}
}
