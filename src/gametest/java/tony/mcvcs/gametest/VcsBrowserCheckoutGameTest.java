package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.clickHeader;
import static tony.mcvcs.gametest.BrowserTestSupport.headerButton;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForAllVersions;
import static tony.mcvcs.gametest.VcsTestSupport.blockAt;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.world.level.block.Blocks;

import tony.mcvcs.build.Build;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.ClientPlacement;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.CheckoutScreen;
import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.client.diff.DiffManager;

/**
 * With the tower's main copy selected, holding v2, and one of its blocks changed: Checkout names the build and the
 * copy, shows every version, says one block is changed and greys out its button until the unticked override box is
 * ticked; Show modified blocks runs {@code /vcs changes}; ticked, checking out v1 puts it into the copy. With nothing
 * changed, Show modified blocks is gone and v2 goes back without ticking.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserCheckoutGameTest extends VcsGameTest {
	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			BuildBox tower = tower(context, singleplayer, 2);
			String label = TOWER + "/" + Build.MAIN;
			context.waitFor(client -> {
				ClientPlacement selected = ClientPlacements.selected();
				return selected != null && selected.label().equals(label) && selected.head() == 2;
			});
			setBlock(singleplayer, tower.min(), Blocks.EMERALD_BLOCK.defaultBlockState());

			openCheckout(context);
			context.waitFor(client -> ((CheckoutScreen) client.gui.screen()).modified() == 1);
			waitForAllVersions(context, TOWER);
			context.runOnClient(client -> {
				CheckoutScreen screen = (CheckoutScreen) client.gui.screen();
				String title = screen.getTitle().getString();
				if (!title.contains(TOWER) || !title.contains(Build.MAIN)) {
					throw new AssertionError("Expected the checkout window to name " + TOWER + " and " + Build.MAIN + " but it says " + title);
				}
				if (((Checkbox) screen.widgetOf(CheckoutScreen.OVERRIDE)).selected()) {
					throw new AssertionError("Expected the override box to start unticked");
				}
				if (screen.widgetOf(CheckoutScreen.SHOW_MODIFIED) == null) {
					throw new AssertionError("Expected Show modified blocks while a block is modified");
				}
				if (screen.widgetOf(CheckoutScreen.CHECKOUT).active) {
					throw new AssertionError("Expected Check out to be greyed out before a version is picked");
				}
			});
			screenshot(context, "mcvcs-builds-overlay-checkout");

			// Picked, v1 still cannot be checked out over the changed block until the box is ticked.
			clickVersion(context, 1);
			context.runOnClient(client -> {
				var button = ((CheckoutScreen) client.gui.screen()).widgetOf(CheckoutScreen.CHECKOUT);
				if (!button.getMessage().getString().equals(CheckoutScreen.CHECKOUT + " v1") || button.active) {
					throw new AssertionError("Expected a greyed-out 'Check out v1' but got '" + button.getMessage().getString() + "', active " + button.active);
				}
			});
			screenshot(context, "mcvcs-builds-overlay-checkout-picked");

			// Show modified blocks closes everything and highlights the change.
			clickWidget(context, CheckoutScreen.SHOW_MODIFIED);
			context.waitFor(client -> client.gui.screen() == null);
			context.waitFor(client -> DiffManager.active() != null);

			// Ticked, v1 goes into the copy over the changed block.
			openCheckout(context);
			clickVersion(context, 1);
			clickWidget(context, CheckoutScreen.OVERRIDE);
			context.waitFor(client -> ((CheckoutScreen) client.gui.screen()).widgetOf(CheckoutScreen.CHECKOUT).active);
			clickWidget(context, CheckoutScreen.CHECKOUT);
			context.waitFor(client -> client.gui.screen() == null);
			context.waitFor(client -> ClientPlacements.selected() != null && ClientPlacements.selected().head() == 1);
			if (!blockAt(singleplayer, tower.min()).is(Blocks.STONE_BRICKS) || blockAt(singleplayer, tower.max()).is(Blocks.GOLD_BLOCK)) {
				throw new AssertionError("Expected v1 in " + label + " but found " + blockAt(singleplayer, tower.min()) + " and " + blockAt(singleplayer, tower.max()));
			}

			// Nothing changed now: no Show modified blocks, and v2 goes back without ticking the box.
			openCheckout(context);
			context.waitFor(client -> ((CheckoutScreen) client.gui.screen()).modified() == 0);
			if (context.computeOnClient(client -> ((CheckoutScreen) client.gui.screen()).widgetOf(CheckoutScreen.SHOW_MODIFIED)) != null) {
				throw new AssertionError("Expected no Show modified blocks with nothing modified");
			}
			clickVersion(context, 2);
			clickWidget(context, CheckoutScreen.CHECKOUT);
			context.waitFor(client -> client.gui.screen() == null);
			context.waitFor(client -> ClientPlacements.selected() != null && ClientPlacements.selected().head() == 2);
			if (!blockAt(singleplayer, tower.max()).is(Blocks.GOLD_BLOCK)) {
				throw new AssertionError("Expected v2 back in " + label + " but found " + blockAt(singleplayer, tower.max()));
			}
		});
	}

	/** Opens the overlay and its checkout window. */
	private static void openCheckout(ClientGameTestContext context) {
		open(context);
		context.waitFor(client -> headerButton(client, BuildBrowserScreen.CHECKOUT).active);
		clickHeader(context, BuildBrowserScreen.CHECKOUT);
		context.waitForScreen(CheckoutScreen.class);
	}

	/** Clicks the cell of version {@code version} in the checkout window. */
	private static void clickVersion(ClientGameTestContext context, int version) {
		ScreenRectangle cell = context.computeOnClient(client -> {
			ScreenRectangle found = client.gui.screen() instanceof CheckoutScreen screen ? screen.cellOf(version) : null;
			if (found == null) {
				throw new AssertionError("Expected a cell for v" + version + " on " + client.gui.screen());
			}
			return found;
		});
		clickCentre(context, cell);
	}

	/** Clicks the button or checkbox labelled {@code label} in the checkout window. */
	private static void clickWidget(ClientGameTestContext context, String label) {
		ScreenRectangle widget = context.computeOnClient(client -> {
			ScreenRectangle found = client.gui.screen() instanceof CheckoutScreen screen ? screen.rectangleOf(label) : null;
			if (found == null) {
				throw new AssertionError("Expected " + label + " on " + client.gui.screen());
			}
			return found;
		});
		clickCentre(context, widget);
	}
}
