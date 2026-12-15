package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.assertLeftOf;
import static tony.mcvcs.gametest.BrowserTestSupport.clickHeader;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.moveTo;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.BrowserTestSupport.visibleHeaderButton;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForReady;
import static tony.mcvcs.gametest.VcsTestSupport.blockAt;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.lookAt;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.resetBuilds;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.schematic;
import static tony.mcvcs.gametest.VcsTestSupport.screenshotLastFrame;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;
import static tony.mcvcs.gametest.VcsTestSupport.teleport;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildPlacement;
import tony.mcvcs.build.BuildRegistry;
import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.Thumbnail;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * {@code /vcs undo}, and the overlay's undo button, take back the last place, paste or save: a placed copy is removed
 * and whatever a forced placement overwrote comes back, a paste has its blocks emptied, and a saved version is deleted
 * with every block left as it is. Undo is refused while placed or pasted blocks have changed, while another copy holds
 * the saved version, and for good once the copy has been loaded since.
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

			// Saved after it was placed, a copy's save is what gets undone: the version and its label go, the blocks stay.
			place(context, "b");
			open(context);
			waitForReady(context, DECO, 1);
			hoverUndo(context, "mcvcs-builds-overlay-undo-place-hint");
			close(context);
			setBlock(singleplayer, middle, Blocks.DIAMOND_BLOCK.defaultBlockState());
			assertOnlyMessage(run(context, "vcs save shiny"), "Saved " + DECO + "/b as v2 (shiny)");
			assertVersions(singleplayer, 2, "b", 2);
			open(context);
			waitForReady(context, DECO, 2);
			Thumbnail undone = context.computeOnClient(client -> BuildBrowser.thumbnail(summary(DECO)));
			hoverUndo(context, "mcvcs-builds-overlay-undo-save-hint");
			context.runOnClient(client -> RECEIVED.clear());
			clickHeader(context, BuildBrowserScreen.UNDO);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO) == null);
			// The open overlay goes back to the version before by itself, and counts the change as unsaved.
			waitForReady(context, DECO, 1);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.DIFF + " (1)") != null);
			assertOnlyMessage(context.computeOnClient(client -> List.copyOf(RECEIVED)),
				"Undid saving " + DECO + "/b as v2 (shiny); it is at v1 again, with your changes unsaved");
			screenshot(context, "mcvcs-builds-overlay-undo-save-after");
			close(context);
			assertVersions(singleplayer, 1, "b", 1);
			assertBlock(singleplayer, middle, Blocks.DIAMOND_BLOCK.defaultBlockState());
			if (Files.exists(schematic(DECO, 2))) {
				throw new AssertionError("Expected the undone version's schematic to be gone");
			}
			// The place before it is not undone next.
			assertOnlyMessage(run(context, "vcs undo"), "Nothing to undo");
			assertPlacements(singleplayer, List.of("b", Build.MAIN));

			// Saved again with other blocks, the same number and label name a new version, with a preview of its own.
			setBlock(singleplayer, middle, Blocks.EMERALD_BLOCK.defaultBlockState());
			assertOnlyMessage(run(context, "vcs save shiny"), "Saved " + DECO + "/b as v2 (shiny)");
			open(context);
			waitForReady(context, DECO, 2);
			if (context.computeOnClient(client -> BuildBrowser.thumbnail(summary(DECO))) == undone) {
				throw new AssertionError("Expected a new preview for the version saved after the undone one");
			}
			close(context);

			// Another copy at that version keeps it, until it holds another.
			assertOnlyMessage(run(context, "vcs select " + DECO + " " + Build.MAIN), "Selected");
			assertOnlyMessage(run(context, "vcs load 2"), "Loaded " + DECO + "/" + Build.MAIN + " v2");
			assertOnlyMessage(run(context, "vcs undo"), "Can't undo: " + DECO + "/" + Build.MAIN + " is at v2 too; load another version there first");
			assertVersions(singleplayer, 2, "b", 2);
			assertOnlyMessage(run(context, "vcs load 1"), "Loaded " + DECO + "/" + Build.MAIN + " v1");
			assertOnlyMessage(run(context, "vcs undo"), "Undid saving " + DECO + "/b as v2 (shiny)");
			assertVersions(singleplayer, 1, "b", 1);

			// Loaded over since, the saved blocks are nowhere but in the version, so it stays.
			assertOnlyMessage(run(context, "vcs select " + DECO + " b"), "Selected");
			assertOnlyMessage(run(context, "vcs save"), "Saved " + DECO + "/b as v2");
			assertOnlyMessage(run(context, "vcs load 1"), "Loaded " + DECO + "/b v1");
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO) == null);
			close(context);
			assertOnlyMessage(run(context, "vcs undo"), "Can't undo: " + DECO + "/b was loaded, renamed or removed since you saved it");
			assertOnlyMessage(run(context, "vcs undo"), "Nothing to undo");
			assertVersions(singleplayer, 2, "b", 1);

			// A save that grew the box gives the old box back, and the copy its old version, not the one before the undone.
			BuildBox before = boxOf(singleplayer, "b");
			BlockPos outside = copyMin.west();
			setBlock(singleplayer, outside, Blocks.GOLD_BLOCK.defaultBlockState());
			assertOnlyMessage(run(context, "vcs fit"), "Expanded " + DECO + "/b");
			assertVersions(singleplayer, 3, "b", 3);
			assertOnlyMessage(run(context, "vcs undo"), "Undid saving " + DECO + "/b as v3; it is at v1 again");
			assertVersions(singleplayer, 2, "b", 1);
			assertBlock(singleplayer, outside, Blocks.GOLD_BLOCK.defaultBlockState());
			if (!boxOf(singleplayer, "b").equals(before)) {
				throw new AssertionError("Expected the box " + before + " back but got " + boxOf(singleplayer, "b"));
			}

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

	/** The build has versions 1 to {@code versions}, and its copy {@code copy} holds {@code head}. */
	private static void assertVersions(TestSingleplayerContext singleplayer, int versions, String copy, int head) {
		Build build = singleplayer.getServer().computeOnServer(server -> BuildRegistry.find(server, DECO).orElseThrow());
		int actualHead = build.placement(copy).orElseThrow().head();
		if (build.version() != versions || actualHead != head) {
			throw new AssertionError("Expected v" + versions + " with " + copy + " at v" + head + " but got v" + build.version() + " with it at v" + actualHead);
		}
	}

	private static BuildBox boxOf(TestSingleplayerContext singleplayer, String copy) {
		return singleplayer.getServer().computeOnServer(server -> BuildRegistry.find(server, DECO).flatMap(build -> BuildPlacement.of(build, copy)).orElseThrow().box());
	}

	/** Rests the mouse on the undo button until its tooltip shows and takes a screenshot called {@code name}. */
	private static void hoverUndo(ClientGameTestContext context, String name) {
		context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO) != null);
		ScreenRectangle button = context.computeOnClient(client -> visibleHeaderButton(client, BuildBrowserScreen.UNDO).getRectangle());
		moveTo(context, button.left() + button.width() / 2.0, button.top() + button.height() / 2.0);
		context.waitTicks(5);
		context.takeScreenshot(name);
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
