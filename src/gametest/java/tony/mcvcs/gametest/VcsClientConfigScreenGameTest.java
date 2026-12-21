package tony.mcvcs.gametest;

import java.nio.file.Files;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.client.config.ClientConfigScreen;
import tony.mcvcs.client.config.ColorPickerScreen;
import tony.mcvcs.diff.ChangeKind;

/**
 * The settings screen Mod Menu opens: it shows every setting, a click on a toggle flips it, a color opens the picker,
 * and closing the screen puts the settings in force and writes them to {@code config/mcvcs.json}. Reset to Defaults
 * asks first, and only Reset brings the defaults back.
 */
@SuppressWarnings("UnstableApiUsage")
public class VcsClientConfigScreenGameTest extends VcsGameTest {
	private static final int ORANGE = 0xFF9F43;

	@Override
	protected void run(ClientGameTestContext context) {
		try {
			context.runOnClient(client -> ClientConfig.save(ClientConfig.Settings.DEFAULT));
			context.runOnClient(client -> client.gui.setScreen(new ClientConfigScreen(client.gui.screen())));
			context.waitForScreen(ClientConfigScreen.class);
			context.takeScreenshot("mcvcs-config-screen");

			// Labels off: the screen shows it at once, the game only once the screen is closed.
			ScreenRectangle labels = context.computeOnClient(client -> ((ClientConfigScreen) client.gui.screen()).showLabelsButton());
			if (labels == null) {
				throw new AssertionError("Expected a Build Labels toggle on the settings screen");
			}
			clickAt(context, labels.left() + labels.width() / 2.0, labels.top() + labels.height() / 2.0);
			context.runOnClient(client -> {
				if (((ClientConfigScreen) client.gui.screen()).settings().showLabels()) {
					throw new AssertionError("Expected Build Labels to be off after clicking it");
				}
				if (!ClientConfig.settings().showLabels()) {
					throw new AssertionError("Expected labels to stay on until the screen is closed");
				}
			});
			context.takeScreenshot("mcvcs-config-screen-labels-off");

			// The Changed color opens the picker, starting at light blue; a ready-made color and Done bring it back here.
			int orange = ColorPickerScreen.PRESETS.indexOf(ORANGE);
			clickCenter(context, context.computeOnClient(client -> ((ClientConfigScreen) client.gui.screen()).colorButton(ChangeKind.CHANGED)));
			context.waitForScreen(ColorPickerScreen.class);
			context.runOnClient(client -> {
				int color = ((ColorPickerScreen) client.gui.screen()).color();
				if (color != ClientConfig.DEFAULT_CHANGED_COLOR) {
					throw new AssertionError("Expected the picker to start at " + ClientConfig.formatColor(ClientConfig.DEFAULT_CHANGED_COLOR) + " but got " + ClientConfig.formatColor(color));
				}
			});
			context.takeScreenshot("mcvcs-color-picker");
			// A click in the square picks a color off it; then the ready-made orange replaces it.
			ScreenRectangle square = context.computeOnClient(client -> ((ColorPickerScreen) client.gui.screen()).squareArea());
			clickAt(context, square.left() + square.width() * 0.8, square.top() + square.height() * 0.2);
			context.runOnClient(client -> {
				if (((ColorPickerScreen) client.gui.screen()).color() == ClientConfig.DEFAULT_CHANGED_COLOR) {
					throw new AssertionError("Expected a click in the square to change the color");
				}
			});
			clickCenter(context, context.computeOnClient(client -> ((ColorPickerScreen) client.gui.screen()).presetArea(orange)));
			context.takeScreenshot("mcvcs-color-picker-orange");
			context.getInput().pressKey(InputConstants.KEY_RETURN);
			context.waitForScreen(ClientConfigScreen.class);

			// Escape drops what was picked: Added stays green.
			clickCenter(context, context.computeOnClient(client -> ((ClientConfigScreen) client.gui.screen()).colorButton(ChangeKind.ADDED)));
			context.waitForScreen(ColorPickerScreen.class);
			clickCenter(context, context.computeOnClient(client -> ((ColorPickerScreen) client.gui.screen()).presetArea(orange)));
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitForScreen(ClientConfigScreen.class);
			context.runOnClient(client -> {
				ClientConfigScreen screen = (ClientConfigScreen) client.gui.screen();
				if (screen.color(ChangeKind.CHANGED) != ORANGE || screen.color(ChangeKind.ADDED) != ClientConfig.DEFAULT_ADDED_COLOR) {
					throw new AssertionError("Expected Changed orange and Added untouched but got " + ClientConfig.formatColor(screen.color(ChangeKind.CHANGED))
						+ " and " + ClientConfig.formatColor(screen.color(ChangeKind.ADDED)));
				}
				if (screen.settings().showLabels()) {
					throw new AssertionError("Expected Build Labels to stay off across the picker");
				}
			});
			context.takeScreenshot("mcvcs-config-screen-colors");

			// Groups are off to begin with; their toggle is at the bottom of the list. Opening a screen puts the cursor back
			// where the real mouse is, so move it over the list to scroll it.
			ScreenRectangle added = context.computeOnClient(client -> ((ClientConfigScreen) client.gui.screen()).colorButton(ChangeKind.ADDED));
			moveTo(context, added.left() + added.width() / 2.0, added.top() + added.height() / 2.0);
			context.getInput().scroll(-50);
			context.waitTicks(2);
			clickCenter(context, context.computeOnClient(client -> ((ClientConfigScreen) client.gui.screen()).showGroupsButton()));
			context.takeScreenshot("mcvcs-config-screen-groups-on");
			context.runOnClient(client -> {
				if (ClientConfig.settings().showGroups() || !((ClientConfigScreen) client.gui.screen()).settings().showGroups()) {
					throw new AssertionError("Expected Group Builds to start off and be on after clicking it");
				}
			});

			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitForScreen(TitleScreen.class);
			context.runOnClient(client -> {
				ClientConfig.Settings expected = ClientConfig.Settings.DEFAULT.withGroups(true).withDisplay(false, true).withColor(ChangeKind.CHANGED, ORANGE);
				if (!ClientConfig.settings().equals(expected)) {
					throw new AssertionError("Expected only groups switched on, labels switched off and Changed orange once the screen is closed but got " + ClientConfig.settings());
				}
				ClientConfig.load();
				if (ClientConfig.settings().showLabels()) {
					throw new AssertionError("Expected labels off in " + ClientConfig.file() + " but got " + ClientConfig.settings());
				}
			});
			String json = context.computeOnClient(client -> {
				try {
					return Files.readString(ClientConfig.file());
				} catch (java.io.IOException e) {
					throw new AssertionError("Could not read " + ClientConfig.file(), e);
				}
			});
			if (!json.contains("\"showLabels\": false")) {
				throw new AssertionError("Expected \"showLabels\": false in the config file but it holds " + json);
			}
			if (!json.contains("\"showGroups\": true")) {
				throw new AssertionError("Expected \"showGroups\": true in the config file but it holds " + json);
			}
			if (!json.contains("\"changedColor\": \"#FF9F43\"")) {
				throw new AssertionError("Expected \"changedColor\": \"#FF9F43\" in the config file but it holds " + json);
			}

			checkReset(context);
		} finally {
			// Back to the defaults, so the other tests see labels.
			context.runOnClient(client -> ClientConfig.save(ClientConfig.Settings.DEFAULT));
		}
	}

	/** Reset to Defaults asks first: Cancel keeps the settings, Reset puts the defaults in force and on the screen. */
	private static void checkReset(ClientGameTestContext context) {
		ClientConfig.Settings changed = context.computeOnClient(client -> ClientConfig.settings());
		if (changed.equals(ClientConfig.Settings.DEFAULT)) {
			throw new AssertionError("Expected changed settings to reset");
		}
		context.runOnClient(client -> client.gui.setScreen(new ClientConfigScreen(client.gui.screen())));
		context.waitForScreen(ClientConfigScreen.class);
		clickCenter(context, context.computeOnClient(client -> ((ClientConfigScreen) client.gui.screen()).resetButton()));
		context.waitForScreen(ConfirmScreen.class);
		context.takeScreenshot("mcvcs-config-reset-confirm");
		clickCenter(context, context.computeOnClient(client -> buttonOf(client.gui.screen(), CommonComponents.GUI_CANCEL.getString())));
		context.waitForScreen(ClientConfigScreen.class);
		context.runOnClient(client -> {
			if (!((ClientConfigScreen) client.gui.screen()).settings().equals(changed) || !ClientConfig.settings().equals(changed)) {
				throw new AssertionError("Expected Cancel to keep the settings but got " + ClientConfig.settings());
			}
		});

		clickCenter(context, context.computeOnClient(client -> ((ClientConfigScreen) client.gui.screen()).resetButton()));
		context.waitForScreen(ConfirmScreen.class);
		clickCenter(context, context.computeOnClient(client -> buttonOf(client.gui.screen(), "Reset")));
		context.waitForScreen(ClientConfigScreen.class);
		context.runOnClient(client -> {
			if (!ClientConfig.settings().equals(ClientConfig.Settings.DEFAULT)) {
				throw new AssertionError("Expected the defaults in force after Reset but got " + ClientConfig.settings());
			}
			if (!((ClientConfigScreen) client.gui.screen()).settings().equals(ClientConfig.Settings.DEFAULT)) {
				throw new AssertionError("Expected the screen to show the defaults after Reset but got " + ((ClientConfigScreen) client.gui.screen()).settings());
			}
		});
		context.takeScreenshot("mcvcs-config-reset-done");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitForScreen(TitleScreen.class);
	}

	/** Where the button labelled {@code label} on {@code screen} is. */
	private static ScreenRectangle buttonOf(Screen screen, String label) {
		return screen.children().stream()
			.filter(child -> child instanceof Button button && button.getMessage().getString().equals(label))
			.map(child -> ((Button) child).getRectangle())
			.findFirst()
			.orElseThrow(() -> new AssertionError("Expected a " + label + " button on " + screen));
	}

	private static void clickCenter(ClientGameTestContext context, @Nullable ScreenRectangle area) {
		if (area == null) {
			throw new AssertionError("Expected something to click but it is not on screen");
		}
		clickAt(context, area.left() + area.width() / 2.0, area.top() + area.height() / 2.0);
	}

	private static void clickAt(ClientGameTestContext context, double x, double y) {
		moveTo(context, x, y);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
	}

	private static void moveTo(ClientGameTestContext context, double x, double y) {
		double scale = context.computeOnClient(client -> {
			Window window = client.getWindow();
			return (double) window.getScreenWidth() / window.getGuiScaledWidth();
		});
		context.getInput().setCursorPos(x * scale, y * scale);
		context.waitTick();
	}
}
