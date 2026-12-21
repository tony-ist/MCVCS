package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.assertLeftOf;
import static tony.mcvcs.gametest.BrowserTestSupport.assertTopLeft;
import static tony.mcvcs.gametest.BrowserTestSupport.clickButton;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.clickHeader;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.BrowserTestSupport.visibleHeaderButton;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForAllVersions;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForReady;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.navigation.ScreenRectangle;

import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.VersionPickerScreen;
import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.client.preview.PlacePreview;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * A cell's Place button starts {@code /vcs place} of its build after asking which version, newest first, even for a
 * build with one, which is then picked already, so the window's Place button or Enter goes ahead; ticking Overlapping paste there pastes it instead. While a copy is being placed, the overlay's top
 * left corner shows Confirm place and Cancel place, which drops the copy.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserPlaceGameTest extends VcsGameTest {
	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			tower(context, singleplayer, 2);
			hall(context, singleplayer);

			open(context);
			if (context.computeOnClient(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_PLACE)) != null) {
				throw new AssertionError("Expected no Cancel place button while nothing is being placed");
			}
			if (context.computeOnClient(client -> visibleHeaderButton(client, BuildBrowserScreen.CONFIRM_PLACE)) != null) {
				throw new AssertionError("Expected no Confirm place button while nothing is being placed");
			}

			// The hall has only one version, but Place still asks, since the window is where pasting is ticked.
			clickButton(context, HALL, BuildBrowserScreen.PLACE);
			context.waitForScreen(VersionPickerScreen.class);
			waitForAllVersions(context, HALL);
			screenshot(context, "mcvcs-builds-overlay-only-version");
			// That version is picked already, so Enter places it.
			context.getInput().pressKey(InputConstants.KEY_RETURN);
			context.waitFor(client -> client.gui.screen() == null);
			waitForPlacing(context, HALL + "/p2", 1, false);
			// While it is being placed, the overlay shows Confirm place in its top left corner and Cancel place right of it,
			// which drops the copy and hides both.
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_PLACE) != null);
			assertTopLeft(context, BuildBrowserScreen.CONFIRM_PLACE);
			assertLeftOf(context, BuildBrowserScreen.CONFIRM_PLACE, BuildBrowserScreen.CANCEL_PLACE);
			screenshot(context, "mcvcs-builds-overlay-cancel-place");
			clickHeader(context, BuildBrowserScreen.CANCEL_PLACE);
			context.waitFor(client -> PreviewManager.place() == null);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_PLACE) == null
				&& visibleHeaderButton(client, BuildBrowserScreen.CONFIRM_PLACE) == null);
			context.waitForScreen(BuildBrowserScreen.class);

			// The tower has two, so Place asks which, newest first, each with its preview and tags.
			waitForReady(context, TOWER, 2);
			clickButton(context, TOWER, BuildBrowserScreen.PLACE);
			context.waitForScreen(VersionPickerScreen.class);
			waitForAllVersions(context, TOWER);
			// None is picked, so there is no button to go ahead with.
			if (context.computeOnClient(client -> client.gui.screen() instanceof VersionPickerScreen screen && screen.widgetOf(VersionPickerScreen.PLACE) != null)) {
				throw new AssertionError("Expected no Place button while there are several versions to pick from");
			}
			screenshot(context, "mcvcs-builds-overlay-versions");
			// Escape goes back to the overlay.
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitForScreen(BuildBrowserScreen.class);

			// Clicking a version closes both and starts placing it where the player stands.
			clickButton(context, TOWER, BuildBrowserScreen.PLACE);
			context.waitForScreen(VersionPickerScreen.class);
			clickVersion(context, 1);
			context.waitFor(client -> client.gui.screen() == null);
			waitForPlacing(context, TOWER + "/p2", 1, false);
			// The copy hangs below the player's feet, so they look down at it.
			context.runOnClient(client -> client.player.setXRot(90.0f));
			context.waitTicks(5);
			context.takeScreenshot("mcvcs-builds-overlay-placing");
			// Placed for good, the tower has a second copy.
			runCommand(context, "vcs confirmPlace -f");
			context.waitFor(client -> ClientPlacements.all().stream().filter(placement -> placement.build().equals(TOWER)).count() == 2);
			context.runOnClient(client -> client.player.setXRot(0.0f));

			// Ticking Overlapping paste starts a paste instead, named after the build alone, as no copy is made.
			open(context);
			clickButton(context, HALL, BuildBrowserScreen.PLACE);
			context.waitForScreen(VersionPickerScreen.class);
			clickWidget(context, VersionPickerScreen.PASTE);
			context.waitFor(client -> client.gui.screen() instanceof VersionPickerScreen screen
				&& screen.widgetOf(VersionPickerScreen.PASTE) instanceof Checkbox checkbox && checkbox.selected());
			screenshot(context, "mcvcs-builds-overlay-versions-paste");
			clickWidget(context, VersionPickerScreen.PLACE);
			context.waitFor(client -> client.gui.screen() == null);
			waitForPlacing(context, HALL, 1, true);
			runCommand(context, "vcs cancelPlace");
			context.waitFor(client -> PreviewManager.place() == null);

			// The next window starts unticked again.
			open(context);
			clickButton(context, HALL, BuildBrowserScreen.PLACE);
			context.waitForScreen(VersionPickerScreen.class);
			if (!context.computeOnClient(client -> client.gui.screen() instanceof VersionPickerScreen screen
				&& screen.widgetOf(VersionPickerScreen.PASTE) instanceof Checkbox checkbox && !checkbox.selected())) {
				throw new AssertionError("Expected Overlapping paste to start unticked");
			}
			context.setScreen(() -> null);
		});
	}

	private static void waitForPlacing(ClientGameTestContext context, String label, int version, boolean paste) {
		context.waitFor(client -> {
			PlacePreview place = PreviewManager.place();
			return place != null && place.name().equals(label) && place.version() == version && place.paste() == paste;
		});
	}

	/** Clicks the button or checkbox labelled {@code label} in the version picker. */
	private static void clickWidget(ClientGameTestContext context, String label) {
		ScreenRectangle box = context.computeOnClient(client -> {
			AbstractWidget found = client.gui.screen() instanceof VersionPickerScreen screen ? screen.widgetOf(label) : null;
			if (found == null) {
				throw new AssertionError("Expected " + label + " on " + client.gui.screen());
			}
			return found.getRectangle();
		});
		clickCentre(context, box);
	}

	/** Clicks the cell of version {@code version} in the version picker. */
	private static void clickVersion(ClientGameTestContext context, int version) {
		ScreenRectangle cell = context.computeOnClient(client -> {
			ScreenRectangle found = client.gui.screen() instanceof VersionPickerScreen screen ? screen.cellOf(version) : null;
			if (found == null) {
				throw new AssertionError("Expected a cell for v" + version + " on " + client.gui.screen());
			}
			return found;
		});
		clickCentre(context, cell);
	}
}
