package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.clickMenuItem;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.setField;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForAllVersions;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.navigation.ScreenRectangle;

import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.LabelScreen;

/**
 * The Label item of a cell's menu shows every version of the build: Save label is greyed out until a version is
 * picked and the field holds a label the build does not have; B typed into the field is just a letter; Enter saves it
 * and the overlay comes back showing it. A build with one version has it picked already, and need not be selected.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserLabelGameTest extends VcsGameTest {
	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			// The hall first, so the tower is the one selected.
			hall(context, singleplayer);
			tower(context, singleplayer, 2);
			open(context);

			openLabel(context, TOWER);
			waitForAllVersions(context, TOWER);
			setField(context, "first");
			assertCanSave(context, false);
			clickVersion(context, 1);
			assertCanSave(context, true);
			// Already on v2.
			setField(context, "2.0.0");
			assertCanSave(context, false);
			setField(context, "first");
			context.getInput().pressKey(InputConstants.KEY_B);
			context.waitTicks(2);
			if (context.computeOnClient(client -> !(client.gui.screen() instanceof LabelScreen))) {
				throw new AssertionError("Expected B typed into the label field to leave the window open");
			}
			setField(context, "first");
			screenshot(context, "mcvcs-builds-overlay-label");
			context.getInput().pressKey(InputConstants.KEY_RETURN);
			context.waitForScreen(BuildBrowserScreen.class);
			context.waitFor(client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED
				&& summary(TOWER).versions().stream().anyMatch(version -> version.version() == 1 && version.tags().contains("first")));

			// The hall is not selected and has one version, so Save label works as soon as a label is typed.
			openLabel(context, HALL);
			setField(context, "span");
			assertCanSave(context, true);
			clickWidget(context, LabelScreen.SAVE);
			context.waitForScreen(BuildBrowserScreen.class);
			context.waitFor(client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED
				&& summary(HALL).versions().getFirst().tags().contains("span"));
			close(context);
		});
	}

	/** Opens the menu of {@code name}'s cell and clicks its Label, which opens the label window. */
	private static void openLabel(ClientGameTestContext context, String name) {
		clickMenuItem(context, name, BuildBrowserScreen.LABEL_VERSION);
		context.waitForScreen(LabelScreen.class);
	}

	private static void assertCanSave(ClientGameTestContext context, boolean expected) {
		boolean actual = context.computeOnClient(client -> ((LabelScreen) client.gui.screen()).canPressSave());
		if (actual != expected) {
			throw new AssertionError("Expected " + LabelScreen.SAVE + " to be " + (expected ? "pressable" : "greyed out"));
		}
	}

	/** Clicks the cell of version {@code version} in the label window. */
	private static void clickVersion(ClientGameTestContext context, int version) {
		ScreenRectangle cell = context.computeOnClient(client -> ((LabelScreen) client.gui.screen()).cellOf(version));
		clickCentre(context, cell);
	}

	/** Clicks the button labelled {@code label} in the label window. */
	private static void clickWidget(ClientGameTestContext context, String label) {
		ScreenRectangle widget = context.computeOnClient(client -> ((LabelScreen) client.gui.screen()).widgetOf(label));
		clickCentre(context, widget);
	}
}
