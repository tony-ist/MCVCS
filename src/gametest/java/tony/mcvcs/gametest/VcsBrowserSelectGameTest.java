package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.BRIDGE;
import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.bridge;
import static tony.mcvcs.gametest.BrowserTestSupport.clickButton;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.headerButton;
import static tony.mcvcs.gametest.BrowserTestSupport.hover;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.core.BlockPos;

import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.ClientPlacement;
import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.PlacementPickerScreen;
import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.command.VcsCommandUnplace;
import tony.mcvcs.network.BuildSummary;

/**
 * A cell's Select and TP buttons select its build's copy and teleport on top of it (selecting it too), asking which copy, headed with the
 * build's name, for a build with several; for a build placed nowhere both are greyed out and do nothing, and with
 * nothing selected Checkout is greyed out too.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserSelectGameTest extends VcsGameTest {
	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			BuildBox tower = tower(context, singleplayer, 1);
			hall(context, singleplayer);
			BuildBox bridge = bridge(context, singleplayer);

			// Select closes the overlay and selects the hall's only copy.
			open(context);
			clickButton(context, HALL, BuildBrowserScreen.SELECT);
			context.waitFor(client -> client.gui.screen() == null);
			context.waitFor(client -> {
				ClientPlacement selected = ClientPlacements.selected();
				return selected != null && selected.build().equals(HALL);
			});

			// A second copy of the tower, below the player's feet.
			runCommand(context, "vcs place " + TOWER);
			runCommand(context, "vcs confirmPlace -f");
			context.waitFor(client -> ClientPlacements.all().stream().filter(placement -> placement.build().equals(TOWER)).count() == 2);

			// With two copies, Select asks which one, headed with the build's name; Escape goes back to the overlay.
			open(context);
			clickButton(context, TOWER, BuildBrowserScreen.SELECT);
			context.waitForScreen(PlacementPickerScreen.class);
			String header = context.computeOnClient(client -> client.gui.screen().getTitle().getString());
			if (!header.contains(TOWER)) {
				throw new AssertionError("Expected the placement picker's header to name " + TOWER + " but it says " + header);
			}
			screenshot(context, "mcvcs-builds-overlay-picker");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitForScreen(BuildBrowserScreen.class);

			// Clicking a copy closes both and selects it.
			clickButton(context, TOWER, BuildBrowserScreen.SELECT);
			context.waitForScreen(PlacementPickerScreen.class);
			clickRow(context, Build.MAIN);
			context.waitFor(client -> client.gui.screen() == null);
			context.waitFor(client -> {
				ClientPlacement selected = ClientPlacements.selected();
				return selected != null && selected.label().equals(TOWER + "/" + Build.MAIN);
			});

			// TP asks the same way and teleports on top of the copy picked.
			open(context);
			clickButton(context, TOWER, BuildBrowserScreen.TP);
			context.waitForScreen(PlacementPickerScreen.class);
			clickRow(context, Build.MAIN);
			context.waitFor(client -> client.gui.screen() == null);
			BlockPos onTower = new BlockPos(tower.min().getX() + 1, tower.max().getY() + 1, tower.min().getZ() + 1);
			context.waitFor(client -> client.player.blockPosition().equals(onTower));

			// With one copy, TP closes the overlay and puts the player on top of the bridge, at its centre.
			open(context);
			clickButton(context, BRIDGE, BuildBrowserScreen.TP);
			context.waitFor(client -> client.gui.screen() == null);
			BlockPos onBridge = new BlockPos(bridge.min().getX() + 70, bridge.max().getY() + 1, bridge.min().getZ() + 1);
			context.waitFor(client -> client.player.blockPosition().equals(onBridge));
			// Going to a copy selects it too.
			context.waitFor(client -> {
				ClientPlacement selected = ClientPlacements.selected();
				return selected != null && selected.build().equals(BRIDGE);
			});

			// A build placed nowhere has Select and TP greyed out, and pressing one does nothing.
			runCommand(context, "vcs select " + HALL);
			runCommand(context, "vcs unplace " + VcsCommandUnplace.KEEP);
			context.waitFor(client -> ClientPlacements.selected() == null);
			open(context);
			context.waitFor(client -> {
				BuildSummary hall = summary(HALL);
				return BuildBrowser.listState() == BuildBrowser.ListState.LOADED && hall != null && hall.placements() == 0;
			});
			// Nothing is selected any more, so Checkout is greyed out.
			context.waitFor(client -> !headerButton(client, BuildBrowserScreen.CHECKOUT).active);
			hover(context, HALL);
			context.runOnClient(client -> {
				BuildBrowserScreen screen = (BuildBrowserScreen) client.gui.screen();
				if (screen.buttonOf(BuildBrowserScreen.SELECT).active || screen.buttonOf(BuildBrowserScreen.TP).active || !screen.buttonOf(BuildBrowserScreen.PLACE).active) {
					throw new AssertionError("Expected only Place to be pressable on a build with no placements");
				}
			});
			context.waitTicks(2);
			context.takeScreenshot("mcvcs-builds-overlay-unplaced");
			clickButton(context, HALL, BuildBrowserScreen.SELECT);
			context.waitTicks(2);
			context.waitForScreen(BuildBrowserScreen.class);
			if (context.computeOnClient(client -> ClientPlacements.selected()) != null) {
				throw new AssertionError("Expected Select to do nothing on a build placed nowhere");
			}
		});
	}

	/** Clicks the row of the copy called {@code name} in the placement picker. */
	private static void clickRow(ClientGameTestContext context, String name) {
		ScreenRectangle row = context.computeOnClient(client -> {
			ScreenRectangle found = client.gui.screen() instanceof PlacementPickerScreen screen ? screen.rowOf(name) : null;
			if (found == null) {
				throw new AssertionError("Expected a row for " + name + " on " + client.gui.screen());
			}
			return found;
		});
		clickCentre(context, row);
	}
}
