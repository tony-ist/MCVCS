package tony.mcvcs.gametest;

import static tony.mcvcs.gametest.BrowserTestSupport.HALL;
import static tony.mcvcs.gametest.BrowserTestSupport.assertLeftOf;
import static tony.mcvcs.gametest.BrowserTestSupport.assertTopLeft;
import static tony.mcvcs.gametest.BrowserTestSupport.clickCentre;
import static tony.mcvcs.gametest.BrowserTestSupport.clickHeader;
import static tony.mcvcs.gametest.BrowserTestSupport.close;
import static tony.mcvcs.gametest.BrowserTestSupport.field;
import static tony.mcvcs.gametest.BrowserTestSupport.hall;
import static tony.mcvcs.gametest.BrowserTestSupport.inWorld;
import static tony.mcvcs.gametest.BrowserTestSupport.open;
import static tony.mcvcs.gametest.BrowserTestSupport.screenshot;
import static tony.mcvcs.gametest.BrowserTestSupport.setField;
import static tony.mcvcs.gametest.BrowserTestSupport.visibleHeaderButton;
import static tony.mcvcs.gametest.VcsTestSupport.create;
import static tony.mcvcs.gametest.VcsTestSupport.fillBox;
import static tony.mcvcs.gametest.VcsTestSupport.playerPos;
import static tony.mcvcs.gametest.VcsTestSupport.runCommand;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

import tony.mcvcs.client.browser.BuildBrowserScreen;
import tony.mcvcs.client.browser.CreateBuildScreen;
import tony.mcvcs.client.selection.PendingClickHighlight;

/**
 * The overlay's Create asks for a name, refusing a bad or taken one, and starts {@code /vcs create} with dashes for the
 * name's spaces, and with {@code -b} if ticked to; while it waits for a hit, the overlay's top left corner shows Cancel new build. The window keeps the name and the
 * box until the build is created.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsBrowserCreateGameTest extends VcsGameTest {
	/** Named in the create window, then made directly, since no block is hit. */
	private static final String NEW = "gametest-browser-new";
	/** What is typed into the create window to get {@link #NEW}. */
	private static final String NEW_TYPED = "gametest browser new";
	/** In the way of {@link #NEW}, so creating it there fails. */
	private static final String SHED = "gametest-browser-shed";

	@Override
	protected void run(ClientGameTestContext context) {
		inWorld(context, singleplayer -> {
			hall(context, singleplayer);
			open(context);

			// Create asks for a name, refusing a bad one; B typed into the field is just a letter.
			clickHeader(context, BuildBrowserScreen.CREATE);
			context.waitForScreen(CreateBuildScreen.class);
			context.getInput().typeChars("1bad");
			context.getInput().pressKey(InputConstants.KEY_B);
			context.waitTicks(2);
			if (context.computeOnClient(client -> !(client.gui.screen() instanceof CreateBuildScreen screen) || screen.canCreate())) {
				throw new AssertionError("Expected the create window to stay open with Create greyed out for a name starting with a digit");
			}
			// With dashes for its spaces, the name is that of the hall but for case, so it is refused.
			setField(context, "");
			context.getInput().typeChars("Gametest browser HALL");
			context.waitTicks(2);
			if (context.computeOnClient(client -> !(client.gui.screen() instanceof CreateBuildScreen screen) || screen.canCreate())) {
				throw new AssertionError("Expected Create greyed out for a name that becomes " + HALL);
			}
			clickWidget(context, CreateBuildScreen.CREATE);
			context.waitTicks(20);
			context.takeScreenshot("mcvcs-builds-overlay-create-taken");
			context.runOnClient(client -> client.gui.screen().setFocused(field(client)));
			context.getInput().pressKey(InputConstants.KEY_RETURN);
			context.waitTicks(2);
			if (context.computeOnClient(client -> !(client.gui.screen() instanceof CreateBuildScreen))) {
				throw new AssertionError("Expected Enter not to create a build whose name is taken");
			}
			setField(context, "");
			context.getInput().typeChars(NEW_TYPED);
			screenshot(context, "mcvcs-builds-overlay-create");
			// Unticked, it waits for one hit block.
			clickWidget(context, CreateBuildScreen.CREATE);
			context.waitFor(client -> client.gui.screen() == null);
			context.waitFor(client -> PendingClickHighlight.armed() && PendingClickHighlight.corner() == null);
			assertActionBar(context, "Hit any block of your build to save it as " + NEW);

			// While it waits, the overlay shows Cancel new build in its top left corner, which cancels it and hides itself.
			open(context);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_CREATION) != null);
			assertTopLeft(context, BuildBrowserScreen.CANCEL_CREATION);
			// Placing at the same time, Confirm place and Cancel place take the corner and Cancel new build moves right of them.
			runCommand(context, "vcs place " + HALL);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_PLACE) != null);
			assertTopLeft(context, BuildBrowserScreen.CONFIRM_PLACE);
			assertLeftOf(context, BuildBrowserScreen.CONFIRM_PLACE, BuildBrowserScreen.CANCEL_PLACE);
			assertLeftOf(context, BuildBrowserScreen.CANCEL_PLACE, BuildBrowserScreen.CANCEL_CREATION);
			screenshot(context, "mcvcs-builds-overlay-cancel-creation");
			clickHeader(context, BuildBrowserScreen.CANCEL_PLACE);
			context.waitFor(client -> visibleHeaderButton(client, BuildBrowserScreen.CANCEL_PLACE) == null);
			assertTopLeft(context, BuildBrowserScreen.CANCEL_CREATION);
			clickHeader(context, BuildBrowserScreen.CANCEL_CREATION);
			context.waitFor(client -> !PendingClickHighlight.armed() && visibleHeaderButton(client, BuildBrowserScreen.CANCEL_CREATION) == null);
			close(context);

			// Not created yet, so the window opens with the name kept; ticked, it waits for two corners instead.
			openCreate(context);
			assertDraft(context, NEW_TYPED, false);
			clickWidget(context, CreateBuildScreen.BOX);
			clickWidget(context, CreateBuildScreen.CREATE);
			context.waitFor(client -> client.gui.screen() == null);
			context.waitTicks(5);
			assertActionBar(context, "Hit one corner of " + NEW);
			// Typed, the command cancels it just the same.
			runCommand(context, "vcs cancelCreate");
			context.waitFor(client -> !PendingClickHighlight.armed());

			// Refused for overlapping another build, it keeps the name and the ticked box.
			BlockPos shedMin = playerPos(singleplayer).offset(4, 3, -8);
			BlockPos shedMax = shedMin.offset(1, 1, 1);
			fillBox(singleplayer, shedMin, shedMax, Blocks.OAK_PLANKS.defaultBlockState(), shedMin, Blocks.OAK_PLANKS.defaultBlockState());
			create(context, singleplayer, SHED, shedMin, shedMax);
			create(context, singleplayer, NEW, shedMin, shedMax);
			openCreate(context);
			assertDraft(context, NEW_TYPED, true);
			screenshot(context, "mcvcs-builds-overlay-create-kept");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitForScreen(BuildBrowserScreen.class);
			close(context);

			// Created, the window starts empty and unticked again.
			create(context, singleplayer, NEW, shedMin.offset(0, 4, 0), shedMax.offset(0, 4, 0));
			openCreate(context);
			assertDraft(context, "", false);
		});
	}

	/** Opens the overlay and its create window. */
	private static void openCreate(ClientGameTestContext context) {
		open(context);
		clickHeader(context, BuildBrowserScreen.CREATE);
		context.waitForScreen(CreateBuildScreen.class);
	}

	/** The create window shows {@code name} with the box ticked or not as {@code box} says. */
	private static void assertDraft(ClientGameTestContext context, String name, boolean box) {
		context.runOnClient(client -> {
			String value = field(client).getValue();
			boolean ticked = client.gui.screen().children().stream().filter(Checkbox.class::isInstance).map(Checkbox.class::cast).findFirst().orElseThrow().selected();
			if (!value.equals(name) || ticked != box) {
				throw new AssertionError("Expected the create window to show '" + name + "' with the box " + (box ? "ticked" : "unticked")
					+ " but it shows '" + value + "' with the box " + (ticked ? "ticked" : "unticked"));
			}
		});
	}

	/** Clicks the button or checkbox labelled {@code label} in the create window. */
	private static void clickWidget(ClientGameTestContext context, String label) {
		ScreenRectangle widget = context.computeOnClient(client -> {
			ScreenRectangle found = client.gui.screen() instanceof CreateBuildScreen screen ? screen.widgetOf(label) : null;
			if (found == null) {
				throw new AssertionError("Expected " + label + " on " + client.gui.screen());
			}
			return found;
		});
		clickCentre(context, widget);
	}

	private static void assertActionBar(ClientGameTestContext context, String expected) {
		String message = context.computeOnClient(VcsTestSupport::overlayMessage);
		if (!expected.equals(message)) {
			throw new AssertionError("Expected the action bar to say '" + expected + "' but it says '" + message + "'");
		}
	}
}
