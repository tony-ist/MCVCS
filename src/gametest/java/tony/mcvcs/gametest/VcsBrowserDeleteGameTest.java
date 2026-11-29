package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.TOWER;
import static tony.mcvcs.gametest.BrowserTestSupport.clickButton;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.clickMenuItem;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.summary;
import static tony.mcvcs.gametest.BrowserTestSupport.tower;
import static tony.mcvcs.gametest.VcsTestSupport.blockAt;

import java.nio.file.Files;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.world.level.block.Blocks;

import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildStorage;
import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.DeleteBuildScreen;

/**
 * The three dots in a hovered cell's corner open its menu, which Escape closes. Its Delete asks first, with the box to
 * also empty the copies unticked, and Cancel keeps the build; ticked, deleting empties its copies too, unticked it
 * leaves their blocks standing.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserDeleteGameTest extends VcsGameTest {
	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			BuildBox tower = tower(context, singleplayer, 1);
			BuildBox hall = hall(context, singleplayer);

			// The three dots in a hovered cell's corner open its menu; Escape closes only the menu.
			open(context);
			clickButton(context, HALL, BuildBrowserScreen.MORE);
			context.waitFor(client -> client.gui.screen() instanceof BuildBrowserScreen screen && screen.buttonOf(BuildBrowserScreen.DELETE) != null);
			context.waitTicks(2);
			context.takeScreenshot("mcvcs-builds-overlay-menu");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitFor(client -> client.gui.screen() instanceof BuildBrowserScreen screen && screen.buttonOf(BuildBrowserScreen.DELETE) == null);

			// Delete asks first, with the box to also empty the copies unticked; Cancel goes back and keeps the build.
			openDelete(context, HALL);
			String question = context.computeOnClient(client -> client.gui.screen().getTitle().getString());
			if (!question.equals("Delete " + HALL + "?")) {
				throw new AssertionError("Expected the delete window to ask about " + HALL + " but it says " + question);
			}
			context.runOnClient(client -> {
				Checkbox checkbox = client.gui.screen().children().stream().filter(Checkbox.class::isInstance).map(Checkbox.class::cast).findFirst().orElseThrow();
				if (checkbox.selected()) {
					throw new AssertionError("Expected the box to also delete the placed blocks to start unticked");
				}
			});
			screenshot(context, "mcvcs-builds-overlay-delete");
			clickWidget(context, DeleteBuildScreen.CANCEL);
			context.waitForScreen(BuildBrowserScreen.class);
			context.waitTicks(5);
			if (context.computeOnClient(client -> summary(HALL)) == null || !Files.exists(BuildStorage.directory(HALL))) {
				throw new AssertionError("Expected Cancel to keep " + HALL);
			}

			// Ticked, deleting the hall empties its box too, and the overlay comes back without it.
			openDelete(context, HALL);
			clickWidget(context, DeleteBuildScreen.CLEAR);
			clickWidget(context, DeleteBuildScreen.DELETE);
			context.waitForScreen(BuildBrowserScreen.class);
			context.waitFor(client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED && summary(HALL) == null);
			if (Files.exists(BuildStorage.directory(HALL))) {
				throw new AssertionError("Expected " + HALL + "'s folder to be gone");
			}
			if (!blockAt(singleplayer, hall.min()).isAir() || !blockAt(singleplayer, hall.max()).isAir()) {
				throw new AssertionError("Expected deleting " + HALL + " with the box ticked to empty its copy");
			}

			// Unticked, deleting the tower leaves its blocks standing.
			openDelete(context, TOWER);
			clickWidget(context, DeleteBuildScreen.DELETE);
			context.waitForScreen(BuildBrowserScreen.class);
			context.waitFor(client -> BuildBrowser.listState() == BuildBrowser.ListState.LOADED && summary(TOWER) == null);
			if (Files.exists(BuildStorage.directory(TOWER))) {
				throw new AssertionError("Expected " + TOWER + "'s folder to be gone");
			}
			if (!blockAt(singleplayer, tower.min()).is(Blocks.STONE_BRICKS)) {
				throw new AssertionError("Expected deleting " + TOWER + " with the box unticked to leave its blocks, but found " + blockAt(singleplayer, tower.min()));
			}
			screenshot(context, "mcvcs-builds-overlay-deleted");
		});
	}

	/** Opens the menu of {@code name}'s cell and clicks its Delete, which asks whether to delete it. */
	private static void openDelete(ClientGameTestContext context, String name) {
		clickMenuItem(context, name, BuildBrowserScreen.DELETE);
		context.waitForScreen(DeleteBuildScreen.class);
	}

	/** Clicks the button or checkbox labelled {@code label} in the delete window. */
	private static void clickWidget(ClientGameTestContext context, String label) {
		ScreenRectangle widget = context.computeOnClient(client -> {
			ScreenRectangle found = client.gui.screen() instanceof DeleteBuildScreen screen ? screen.widgetOf(label) : null;
			if (found == null) {
				throw new AssertionError("Expected " + label + " on " + client.gui.screen());
			}
			return found;
		});
		clickCentre(context, widget);
	}
}
