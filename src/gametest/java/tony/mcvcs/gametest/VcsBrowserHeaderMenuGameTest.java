package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.assertLeftOf;
import static tony.mcvcs.gametest.BrowserTestSupport.assertTopLeft;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.clickHeader;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.headerButton;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.moveTo;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.BrowserTestSupport.visibleHeaderButton;
import static tony.mcvcs.gametest.VcsTestSupport.blockAt;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;
import static tony.mcvcs.gametest.VcsTestSupport.setBlock;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.world.level.block.Blocks;

import tony.mcvcs.build.BuildBox;
import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.CommitPreview;
import tony.mcvcs.client.browser.Thumbnail;
import tony.mcvcs.client.browser.UnplaceScreen;
import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.client.config.ClientConfigScreen;
import tony.mcvcs.client.resize.ClientResize;
import tony.mcvcs.network.BuildSummary;

/**
 * With the hall's only copy selected and one of its blocks changed, the three dots right of Create open a menu:
 * Settings opens the settings screen, which comes back to the overlay; Deselect drops the selection, keeping the
 * overlay open; Resize starts resizing, and the overlay's top left corner
 * then shows Confirm resizing and Cancel resizing; Unplace asks whether to remove the copy, with its preview, a
 * warning about the unsaved change and the box to keep the blocks unticked, and Cancel keeps it. Ticked, Remove takes
 * it out of the build and leaves its blocks, and with nothing selected Unplace and Deselect are greyed out.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserHeaderMenuGameTest extends VcsGameTest {
	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			BuildBox hall = hall(context, singleplayer);
			context.waitFor(client -> ClientPlacements.selected() != null && ClientPlacements.selected().build().equals(HALL));
			setBlock(singleplayer, hall.max(), Blocks.DIAMOND_BLOCK.defaultBlockState());
			open(context);
			context.runOnClient(client -> {
				Button create = headerButton(client, BuildBrowserScreen.CREATE);
				Button more = headerButton(client, BuildBrowserScreen.HEADER_MORE);
				if (more == null || more.getX() < create.getRight() || more.getY() != create.getY()) {
					throw new AssertionError("Expected the three dots right of " + BuildBrowserScreen.CREATE);
				}
			});
			openMenu(context, BuildBrowserScreen.UNPLACE);
			hoverItem(context, BuildBrowserScreen.UNPLACE);
			context.waitTicks(2);
			context.takeScreenshot("mcvcs-builds-overlay-header-menu");
			// Escape closes only the menu.
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitFor(client -> client.gui.screen() instanceof BuildBrowserScreen screen && screen.headerMenuItemOf(BuildBrowserScreen.UNPLACE) == null);

			// Settings opens the settings screen, and closing it comes back to the overlay.
			openMenu(context, BuildBrowserScreen.SETTINGS);
			ScreenRectangle settings = hoverItem(context, BuildBrowserScreen.SETTINGS);
			context.waitTicks(2);
			context.takeScreenshot("mcvcs-builds-overlay-header-menu-settings");
			clickCentre(context, settings);
			context.waitForScreen(ClientConfigScreen.class);
			screenshot(context, "mcvcs-builds-overlay-settings");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitForScreen(BuildBrowserScreen.class);
			if (context.computeOnClient(client -> ((BuildBrowserScreen) client.gui.screen()).headerMenuItemOf(BuildBrowserScreen.SETTINGS)) != null) {
				throw new AssertionError("Expected the menu to be closed on coming back from the settings");
			}

			// Deselect drops the selection and keeps the overlay open; select the hall again for the rest.
			clickItem(context, BuildBrowserScreen.DESELECT);
			context.waitFor(client -> ClientPlacements.selected() == null);
			if (!context.computeOnClient(client -> client.gui.screen() instanceof BuildBrowserScreen browser && browser.headerMenuItemOf(BuildBrowserScreen.DESELECT) == null)) {
				throw new AssertionError("Expected Deselect to close the menu and keep the overlay open");
			}
			runCommand(context, "vcs select " + HALL);
			context.waitFor(client -> ClientPlacements.selected() != null && ClientPlacements.selected().build().equals(HALL));

			// Resize closes the overlay and starts resizing; reopened, the overlay shows Confirm resizing in its top left
			// corner and Cancel resizing right of it, which stops it and hides both.
			if (context.computeOnClient(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_RESIZE)) != null) {
				throw new AssertionError("Expected no Cancel resizing button while nothing is being resized");
			}
			clickItem(context, BuildBrowserScreen.RESIZE);
			context.waitFor(client -> client.gui.screen() == null);
			context.waitFor(client -> ClientResize.active() != null && ClientResize.active().label().equals(ClientPlacements.selected().label()));
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_RESIZE) != null);
			assertTopLeft(context, BuildBrowserScreen.CONFIRM_RESIZE);
			assertLeftOf(context, BuildBrowserScreen.CONFIRM_RESIZE, BuildBrowserScreen.CANCEL_RESIZE);
			// Nothing dragged yet, so there is nothing to save.
			if (context.computeOnClient(client -> visibleHeaderButton(client, BuildBrowserScreen.CONFIRM_RESIZE).active)) {
				throw new AssertionError("Expected Confirm resizing to be greyed out while the size is unchanged");
			}
			screenshot(context, "mcvcs-builds-overlay-cancel-resize");
			clickHeader(context, BuildBrowserScreen.CANCEL_RESIZE);
			context.waitFor(client -> ClientResize.active() == null && visibleHeaderButton(client, BuildBrowserScreen.CANCEL_RESIZE) == null
				&& visibleHeaderButton(client, BuildBrowserScreen.CONFIRM_RESIZE) == null);
			context.waitForScreen(BuildBrowserScreen.class);

			checkUnplace(context);
			if (!blockAt(singleplayer, hall.min()).is(Blocks.GOLD_BLOCK) || !blockAt(singleplayer, hall.max()).is(Blocks.DIAMOND_BLOCK)) {
				throw new AssertionError("Expected the hall's blocks to stay with the box ticked, but found " + blockAt(singleplayer, hall.min()) + " and " + blockAt(singleplayer, hall.max()));
			}

			context.waitFor(client -> ClientPlacements.selected() == null);
			openMenu(context, BuildBrowserScreen.UNPLACE);
			context.waitTicks(2);
			if (context.computeOnClient(client -> ((BuildBrowserScreen) client.gui.screen()).headerMenuItemOf(BuildBrowserScreen.UNPLACE).active)) {
				throw new AssertionError("Expected Unplace to be greyed out with nothing selected");
			}
			if (context.computeOnClient(client -> ((BuildBrowserScreen) client.gui.screen()).headerMenuItemOf(BuildBrowserScreen.DESELECT).active)) {
				throw new AssertionError("Expected Deselect to be greyed out with nothing selected");
			}
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitFor(client -> client.gui.screen() instanceof BuildBrowserScreen screen && screen.headerMenuItemOf(BuildBrowserScreen.UNPLACE) == null);
		});
	}

	/** Unplace asks first and Cancel keeps the copy; with the box ticked, Remove takes it out and keeps its blocks. */
	private static void checkUnplace(ClientGameTestContext context) {
		clickItem(context, BuildBrowserScreen.UNPLACE);
		context.waitForScreen(UnplaceScreen.class);
		context.waitFor(client -> {
			UnplaceScreen screen = (UnplaceScreen) client.gui.screen();
			CommitPreview preview = BuildBrowser.commitPreview();
			return screen.summary() != null && preview != null && preview.thumbnail().state() == Thumbnail.State.READY;
		});
		context.runOnClient(client -> {
			UnplaceScreen screen = (UnplaceScreen) client.gui.screen();
			if (screen.summary().total() != 1) {
				throw new AssertionError("Expected 1 unsaved change but got " + screen.summary().total());
			}
			if (((Checkbox) screen.widgetOf(UnplaceScreen.KEEP)).selected()) {
				throw new AssertionError("Expected the box to keep the blocks to start unticked");
			}
			if (!(screen.widgetOf(UnplaceScreen.CLEAR) instanceof Checkbox clear) || clear.selected()) {
				throw new AssertionError("Expected an unticked " + UnplaceScreen.CLEAR + " box with unsaved changes");
			}
			if (screen.widgetOf(UnplaceScreen.REMOVE).active) {
				throw new AssertionError("Expected Remove to be greyed out until " + UnplaceScreen.CLEAR + " is ticked");
			}
		});
		screenshot(context, "mcvcs-builds-overlay-unplace");
		clickWidget(context, UnplaceScreen.REMOVE);
		context.waitTicks(2);
		if (!(context.computeOnClient(client -> client.gui.screen()) instanceof UnplaceScreen)) {
			throw new AssertionError("Expected Remove to do nothing until " + UnplaceScreen.CLEAR + " is ticked");
		}
		clickWidget(context, UnplaceScreen.CLEAR);
		context.waitTick();
		if (!context.computeOnClient(client -> ((UnplaceScreen) client.gui.screen()).widgetOf(UnplaceScreen.REMOVE).active)) {
			throw new AssertionError("Expected Remove to work once " + UnplaceScreen.CLEAR + " is ticked");
		}
		clickWidget(context, UnplaceScreen.CANCEL);
		context.waitForScreen(BuildBrowserScreen.class);
		context.waitTicks(5);
		if (context.computeOnClient(client -> ClientPlacements.selected()) == null) {
			throw new AssertionError("Expected Cancel to keep the hall in the world");
		}

		clickItem(context, BuildBrowserScreen.UNPLACE);
		context.waitForScreen(UnplaceScreen.class);
		// The unsaved changes, and their checkbox, arrive after the window opens.
		context.waitFor(client -> ((UnplaceScreen) client.gui.screen()).widgetOf(UnplaceScreen.CLEAR) != null);
		context.waitTick();
		clickWidget(context, UnplaceScreen.KEEP);
		context.waitTicks(2);
		context.runOnClient(client -> {
			UnplaceScreen screen = (UnplaceScreen) client.gui.screen();
			if (screen.widgetOf(UnplaceScreen.CLEAR) != null) {
				throw new AssertionError("Expected " + UnplaceScreen.CLEAR + " to be hidden with the blocks kept");
			}
			if (!screen.widgetOf(UnplaceScreen.REMOVE).active) {
				throw new AssertionError("Expected Remove to work with the blocks kept");
			}
		});
		screenshot(context, "mcvcs-builds-overlay-unplace-keep");
		clickWidget(context, UnplaceScreen.REMOVE);
		context.waitForScreen(BuildBrowserScreen.class);
		context.waitFor(client -> {
			BuildSummary hall = summary(HALL);
			return BuildBrowser.listState() == BuildBrowser.ListState.LOADED && hall != null && hall.placements() == 0;
		});
	}

	/** Opens the header's menu and waits for its item labelled {@code item}. */
	private static void openMenu(ClientGameTestContext context, String item) {
		clickHeader(context, BuildBrowserScreen.HEADER_MORE);
		context.waitFor(client -> client.gui.screen() instanceof BuildBrowserScreen screen && screen.headerMenuItemOf(item) != null);
	}

	/** Opens the header's menu and clicks its item labelled {@code item}. */
	private static void clickItem(ClientGameTestContext context, String item) {
		openMenu(context, item);
		clickCentre(context, hoverItem(context, item));
	}

	/** Moves the mouse onto the item labelled {@code label} in the open header menu, and says where it is. */
	private static ScreenRectangle hoverItem(ClientGameTestContext context, String label) {
		// The item is laid out when the menu is first drawn.
		context.waitTick();
		ScreenRectangle item = context.computeOnClient(client -> ((BuildBrowserScreen) client.gui.screen()).headerMenuItemOf(label).getRectangle());
		moveTo(context, item.left() + item.width() / 2.0, item.top() + item.height() / 2.0);
		return item;
	}

	/** Clicks the button or checkbox labelled {@code label} in the unplace window. */
	private static void clickWidget(ClientGameTestContext context, String label) {
		ScreenRectangle widget = context.computeOnClient(client -> {
			var found = client.gui.screen() instanceof UnplaceScreen screen ? screen.widgetOf(label) : null;
			if (found == null) {
				throw new AssertionError("Expected " + label + " on " + client.gui.screen());
			}
			return found.getRectangle();
		});
		clickCentre(context, widget);
	}
}
