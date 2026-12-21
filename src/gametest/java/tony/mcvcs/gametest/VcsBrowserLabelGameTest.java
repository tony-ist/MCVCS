package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.clickMenuItem;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.field;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.setField;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.BrowserTestSupport.waitForAllVersions;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.navigation.ScreenRectangle;

import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.LabelScreen;

/**
 * The Labels item of a cell's menu shows every version of the build: Save label is greyed out until a version is
 * picked and the field holds a label the build does not have; B typed into the field is just a letter; Enter saves it.
 * Clicking a label changes it, renaming it or, with another version picked, moving it; its × removes it. After each the
 * window stays open, showing the build as it is then. A build with one version has it picked already, and need
 * not be selected.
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
			// Saving leaves the window open, showing the build as it is then with the field emptied.
			context.getInput().pressKey(InputConstants.KEY_RETURN);
			waitForTags(context, 1, "first");
			waitForChips(context, "first");
			if (context.computeOnClient(client -> !field(client).getValue().isEmpty())) {
				throw new AssertionError("Expected the field to be emptied after saving");
			}

			// Clicking a label changes it: the same label on the same version cannot be saved, a new one can.
			clickVersion(context, 2);
			clickWidget(context, "2.0.0");
			assertCanSave(context, false);
			setField(context, "stable");
			assertCanSave(context, true);
			screenshot(context, "mcvcs-builds-overlay-label-change");
			clickWidget(context, LabelScreen.CHANGE);
			waitForTags(context, 2, "stable");
			waitForChips(context, "stable");

			// Picking another version while changing a label moves it there.
			clickVersion(context, 1);
			clickWidget(context, "first");
			clickVersion(context, 2);
			assertCanSave(context, true);
			context.getInput().pressKey(InputConstants.KEY_RETURN);
			waitForTags(context, 1);
			waitForTags(context, 2, "first", "stable");
			waitForChips(context, "first", "stable");
			screenshot(context, "mcvcs-builds-overlay-labels");

			// The × removes a label, and the window stays open too.
			clickRemove(context, "stable");
			waitForTags(context, 2, "first");
			waitForChips(context, "first");
			clickRemove(context, "first");
			waitForTags(context, 2);
			waitForChips(context);
			screenshot(context, "mcvcs-builds-overlay-labels-none");
			clickWidget(context, LabelScreen.CLOSE);
			context.waitForScreen(BuildBrowserScreen.class);

			// The hall is not selected and has one version, so Save label works as soon as a label is typed.
			openLabel(context, HALL);
			setField(context, "span");
			assertCanSave(context, true);
			screenshot(context, "mcvcs-builds-overlay-label-one-version");
			clickWidget(context, LabelScreen.SAVE);
			context.waitFor(client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED
				&& summary(HALL).versions().getFirst().tags().contains("span"));
			waitForChips(context, "span");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitForScreen(BuildBrowserScreen.class);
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

	/**
	 * Waits until the list holds exactly {@code tags} on version {@code version} of the tower, the list staying on screen
	 * meanwhile rather than flashing "Loading".
	 */
	private static void waitForTags(ClientGameTestContext context, int version, String... tags) {
		context.waitFor(client -> {
			if (BuildBrowser.listState() != BuildBrowser.ListState.LOADED) {
				throw new AssertionError("Expected the list to stay on screen while it is asked for again, but it is " + BuildBrowser.listState());
			}
			return summary(TOWER).versions().stream().anyMatch(found -> found.version() == version && found.tags().equals(List.of(tags)));
		});
	}

	/** Waits until the label window shows exactly the labels {@code tags} under its grid. */
	private static void waitForChips(ClientGameTestContext context, String... tags) {
		context.waitFor(client -> client.gui.screen() instanceof LabelScreen screen && screen.chipLabels().equals(List.of(tags)));
	}

	/** Clicks the × beside {@code tag} in the label window. */
	private static void clickRemove(ClientGameTestContext context, String tag) {
		ScreenRectangle button = context.computeOnClient(client -> ((LabelScreen) client.gui.screen()).removeButtonOf(tag));
		if (button == null) {
			throw new AssertionError("Expected a remove button for " + tag);
		}
		clickCentre(context, button);
	}

	/** Clicks the button labelled {@code label} in the label window. */
	private static void clickWidget(ClientGameTestContext context, String label) {
		ScreenRectangle widget = context.computeOnClient(client -> ((LabelScreen) client.gui.screen()).widgetOf(label));
		clickCentre(context, widget);
	}
}
