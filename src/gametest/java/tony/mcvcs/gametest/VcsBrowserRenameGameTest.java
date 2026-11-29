package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.clickMenuItem;
import static tony.mcvcs.gametest.BrowserTestSupport.field;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.setField;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;

import java.nio.file.Files;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.navigation.ScreenRectangle;

import tony.mcvcs.build.BuildStorage;
import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.RenameBuildScreen;

/**
 * The Rename item of a cell's menu opens with the build's name and Save greyed out until it is a new, valid one; B
 * typed into the field is just a letter; Cancel keeps the old name and Enter saves the new one.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserRenameGameTest extends VcsGameTest {
	private static final String RENAMED = "gametest-browser-palace";

	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			hall(context, singleplayer);
			open(context);

			openRename(context);
			assertField(context, HALL, false);
			context.getInput().pressKey(InputConstants.KEY_B);
			context.waitTicks(2);
			if (context.computeOnClient(client -> !(client.gui.screen() instanceof RenameBuildScreen))) {
				throw new AssertionError("Expected B typed into the rename field to leave the window open");
			}
			setField(context, "1" + RENAMED);
			assertField(context, "1" + RENAMED, false);
			setField(context, RENAMED);
			assertField(context, RENAMED, true);
			screenshot(context, "mcvcs-builds-overlay-rename");

			// Cancel keeps the old name.
			clickWidget(context, RenameBuildScreen.CANCEL);
			context.waitForScreen(BuildBrowserScreen.class);
			context.waitTicks(5);
			if (context.computeOnClient(client -> summary(HALL)) == null) {
				throw new AssertionError("Expected Cancel to keep " + HALL);
			}

			// Enter saves, and the overlay comes back listing the build under its new name.
			openRename(context);
			setField(context, RENAMED);
			context.getInput().pressKey(InputConstants.KEY_RETURN);
			context.waitForScreen(BuildBrowserScreen.class);
			context.waitFor(client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED && summary(HALL) == null && summary(RENAMED) != null);
			if (!Files.isRegularFile(BuildStorage.buildFile(RENAMED)) || Files.exists(BuildStorage.directory(HALL))) {
				throw new AssertionError("Expected " + HALL + "'s folder to be moved to " + RENAMED);
			}
		});
	}

	/** Opens the menu of the hall's cell and clicks its Rename, which opens the rename window. */
	private static void openRename(ClientGameTestContext context) {
		clickMenuItem(context, HALL, BuildBrowserScreen.RENAME);
		context.waitForScreen(RenameBuildScreen.class);
	}

	/** The rename window's field holds {@code name}, and Save can be pressed or not as {@code canSave} says. */
	private static void assertField(ClientGameTestContext context, String name, boolean canSave) {
		context.runOnClient(client -> {
			if (!(client.gui.screen() instanceof RenameBuildScreen screen)) {
				throw new AssertionError("Expected the rename window but found " + client.gui.screen());
			}
			String value = field(client).getValue();
			if (!value.equals(name) || screen.canPressSave() != canSave) {
				throw new AssertionError("Expected the rename window to show '" + name + "' with Save " + (canSave ? "pressable" : "greyed out")
					+ " but it shows '" + value + "' with Save " + (screen.canPressSave() ? "pressable" : "greyed out"));
			}
		});
	}

	/** Clicks the button labelled {@code label} in the rename window. */
	private static void clickWidget(ClientGameTestContext context, String label) {
		ScreenRectangle widget = context.computeOnClient(client -> {
			ScreenRectangle found = client.gui.screen() instanceof RenameBuildScreen screen ? screen.widgetOf(label) : null;
			if (found == null) {
				throw new AssertionError("Expected " + label + " on " + client.gui.screen());
			}
			return found;
		});
		clickCentre(context, widget);
	}
}
