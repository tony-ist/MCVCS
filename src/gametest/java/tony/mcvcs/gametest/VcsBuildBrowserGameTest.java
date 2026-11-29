package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.BRIDGE;
import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.assertLeftOf;
import static tony.mcvcs.gametest.BrowserTestSupport.assertVersion;
import static tony.mcvcs.gametest.BrowserTestSupport.bridge;
import static tony.mcvcs.gametest.BrowserTestSupport.click;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.headerButton;
import static tony.mcvcs.gametest.BrowserTestSupport.hover;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.moveAway;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.settings;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.BrowserTestSupport.version;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForReady;
import static tony.mcvcs.gametest.VcsTestSupport.read;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.schematic;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;

import java.util.Arrays;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.locale.Language;
import net.minecraft.world.level.block.Blocks;

import tony.mcvcs.build.BuildBox;
import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserKey;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * The builds overlay: {@code B} opens it with every build of the world in a grid, each showing its newest committed
 * version, name and tags; a build too big to download by itself waits for a click; a very long one arrives as a
 * coarser grid of itself; the previews turn; reopening it picks up a new commit; hovering a cell shows its buttons;
 * and a player who may not run {@code /vcs} is told so.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBuildBrowserGameTest extends VcsGameTest {
	@Override
	protected void run(ClientGameTestContext context) {
		checkKey(context);
		inWorld(context, singleplayer -> checkOverlay(context, singleplayer));
		checkDenied(context);
	}

	private static void checkOverlay(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		BuildBox tower = tower(context, singleplayer, 2);
		hall(context, singleplayer);
		bridge(context, singleplayer);

		// B opens the overlay; the tower's preview downloads by itself, the hall waits for a click.
		context.getInput().pressKey(BuildBrowserKey.KEY);
		context.waitForScreen(BuildBrowserScreen.class);
		moveAway(context);
		waitForReady(context, TOWER, 2);
		assertVersion(context, TOWER, 2);
		if (context.computeOnClient(client -> BuildBrowser.thumbnail(summary(HALL)) != null)) {
			throw new AssertionError("Expected the hall's preview to wait for a click");
		}
		context.waitTicks(5);
		context.takeScreenshot("mcvcs-builds-overlay");

		// Clicking the hall's placeholder downloads its preview instead of placing it.
		click(context, HALL);
		waitForReady(context, HALL, 1);
		context.waitForScreen(BuildBrowserScreen.class);
		if (context.computeOnClient(client -> PreviewManager.place()) != null) {
			throw new AssertionError("Expected the first click on a placeholder to download the preview, not to place the build");
		}

		// The bridge is too long to send whole: it arrives as a 70x2x2 grid of every second block, drawn at full size.
		click(context, BRIDGE);
		waitForReady(context, BRIDGE, 1);
		BuildBox grid = context.computeOnClient(client -> BuildBrowser.thumbnail(summary(BRIDGE)).grid());
		int scale = context.computeOnClient(client -> BuildBrowser.thumbnail(summary(BRIDGE)).scale());
		if (scale != 2 || grid == null || grid.sizeX() != 70 || grid.sizeY() != 2 || grid.sizeZ() != 2) {
			throw new AssertionError("Expected the bridge's preview as a 70x2x2 grid at scale 2 but got " + grid + " at scale " + scale);
		}

		// The previews turn: two frames a moment apart show them from different sides.
		moveAway(context);
		ClientConfig.override(settings(90.0));
		context.waitTicks(5);
		context.takeScreenshot("mcvcs-builds-overlay-turning-1");
		context.waitTicks(10);
		context.takeScreenshot("mcvcs-builds-overlay-turning-2");
		ClientConfig.override(settings(0.0));

		// A commit while the overlay is open shows up only once it is opened again; it has no refresh button.
		if (context.computeOnClient(client -> headerButton(client, "Refresh")) != null) {
			throw new AssertionError("Expected no Refresh button in the overlay");
		}
		assertLeftOf(context, BuildBrowserScreen.CHECKOUT, BuildBrowserScreen.CREATE);
		setBlock(singleplayer, tower.max().below(), Blocks.DIAMOND_BLOCK.defaultBlockState());
		runCommand(context, "vcs select " + TOWER);
		runCommand(context, "vcs save");
		read(schematic(TOWER, 3));
		context.waitTicks(5);
		assertVersion(context, TOWER, 2);
		close(context);
		open(context);
		context.waitFor(client -> version(TOWER) == 3);
		waitForReady(context, TOWER, 3);
		screenshot(context, "mcvcs-builds-overlay-refreshed");

		// Hovering a cell shows its buttons over the preview.
		hover(context, TOWER);
		context.waitTicks(2);
		context.takeScreenshot("mcvcs-builds-overlay-buttons");

		// B again closes it.
		close(context);
	}

	/** The key is one of the game's key mappings, on {@code B} by default, with a readable name. */
	private static void checkKey(ClientGameTestContext context) {
		context.runOnClient(client -> {
			if (Arrays.stream(client.options.keyMappings).noneMatch(mapping -> mapping == BuildBrowserKey.KEY)) {
				throw new AssertionError("Expected the builds overlay key among the game's key mappings");
			}
			if (BuildBrowserKey.KEY.getDefaultKey().getValue() != InputConstants.KEY_B) {
				throw new AssertionError("Expected the builds overlay key to default to B but got " + BuildBrowserKey.KEY.getDefaultKey());
			}
			if (!Language.getInstance().has(BuildBrowserKey.KEY.getName())) {
				throw new AssertionError("Expected a translation for " + BuildBrowserKey.KEY.getName());
			}
		});
	}

	/** In a world without cheats the player may not run {@code /vcs}, so the overlay lists nothing and says why. */
	private static void checkDenied(ClientGameTestContext context) {
		try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(false)).create()) {
			singleplayer.getConnection().waitForChunksRender();
			context.getInput().pressKey(BuildBrowserKey.KEY);
			context.waitForScreen(BuildBrowserScreen.class);
			context.waitFor(client -> BuildBrowser.listState() == BuildBrowser.ListState.DENIED);
			context.takeScreenshot("mcvcs-builds-overlay-denied");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitFor(client -> client.gui.screen() == null);
		}
	}
}
