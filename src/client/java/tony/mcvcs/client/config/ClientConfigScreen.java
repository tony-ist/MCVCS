package tony.mcvcs.client.config;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.mojang.serialization.Codec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.diff.ChangeKind;

/**
 * The settings of {@link ClientConfig} as a vanilla options screen, opened by the builds overlay's Settings item and by
 * Mod Menu's Config button. The settings
 * are saved to the file and put in force when the screen is closed, however it is closed.
 * <p>
 * The turning speed is set in whole degrees per second, and the auto download limit picked from a few steps, keeping
 * any other value the file holds among them. A setting left untouched keeps the exact value the file gave it. The
 * colors of the highlighted changes each open a {@link ColorPickerScreen}, which comes back here. Reset to Defaults
 * puts every setting back to its default, once confirmed.
 */
public final class ClientConfigScreen extends OptionsSubScreen {
	/** Auto download limits to pick from: never, a power of ten in between, and always. */
	private static final List<Integer> AUTO_DOWNLOAD_STEPS = List.of(0, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, Integer.MAX_VALUE);

	private final ClientConfig.Settings initial;
	private final OptionInstance<Boolean> showLabels;
	private final OptionInstance<Boolean> showSelectionBox;
	private final OptionInstance<Integer> changesOpacity;
	private final OptionInstance<Boolean> changesOnTop;
	private final OptionInstance<Boolean> liveChanges;
	private final OptionInstance<Integer> rotationSpeed;
	private final OptionInstance<Integer> cellSize;
	private final OptionInstance<Integer> autoDownloadLimit;
	private final OptionInstance<Boolean> showGroups;
	/** The colors (RGB) each kind of change is highlighted in, as picked so far. */
	private final Map<ChangeKind, Integer> colors = new EnumMap<>(ChangeKind.class);
	/** The buttons opening the color picker, laid out anew with the list. */
	private final Map<ChangeKind, ColorButton> colorButtons = new EnumMap<>(ChangeKind.class);
	private @Nullable Button resetButton;

	public ClientConfigScreen(Screen parent) {
		super(parent, Minecraft.getInstance().options, Component.translatable("options.mcvcs.title"));
		initial = ClientConfig.settings();

		showLabels = OptionInstance.createBoolean("options.mcvcs.show_labels",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.show_labels.tooltip")), initial.showLabels());
		showSelectionBox = OptionInstance.createBoolean("options.mcvcs.show_selection_box",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.show_selection_box.tooltip")), initial.showSelectionBox());
		changesOpacity = new OptionInstance<>("options.mcvcs.changes_opacity",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.changes_opacity.tooltip")),
			(caption, value) -> Options.genericValueLabel(caption, Component.translatable("options.mcvcs.changes_opacity.value", value)),
			new OptionInstance.IntRange(ClientConfig.MIN_CHANGES_OPACITY, 100),
			initial.changesOpacity(), value -> {});
		changesOnTop = OptionInstance.createBoolean("options.mcvcs.changes_on_top",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.changes_on_top.tooltip")), initial.changesOnTop());
		liveChanges = OptionInstance.createBoolean("options.mcvcs.live_changes",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.live_changes.tooltip")), initial.liveChanges());
		rotationSpeed = new OptionInstance<>("options.mcvcs.rotation_speed",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.rotation_speed.tooltip")),
			(caption, value) -> Options.genericValueLabel(caption, Component.translatable("options.mcvcs.rotation_speed.value", value)),
			new OptionInstance.IntRange(0, (int) ClientConfig.MAX_ROTATION_SPEED),
			(int) Math.round(initial.rotationSpeed()), value -> {});
		cellSize = new OptionInstance<>("options.mcvcs.cell_size",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.cell_size.tooltip")),
			Options::genericValueLabel,
			new OptionInstance.IntRange(ClientConfig.MIN_CELL_SIZE, ClientConfig.MAX_CELL_SIZE),
			initial.cellSize(), value -> {});
		autoDownloadLimit = new OptionInstance<>("options.mcvcs.auto_download_limit",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.auto_download_limit.tooltip")),
			(caption, value) -> Options.genericValueLabel(caption, autoDownloadLabel(value)),
			new OptionInstance.SliderableEnum<>(autoDownloadSteps(initial.autoDownloadLimit()), Codec.INT),
			initial.autoDownloadLimit(), value -> {});
		showGroups = OptionInstance.createBoolean("options.mcvcs.show_groups",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.mcvcs.show_groups.tooltip")), initial.showGroups());
		for (ChangeKind kind : ChangeKind.values()) {
			colors.put(kind, initial.color(kind));
		}
	}

	@Override
	protected void addOptions() {
		if (list == null) {
			return;
		}
		list.addHeader(Component.translatable("options.mcvcs.world"));
		list.addSmall(showLabels, showSelectionBox, changesOpacity, changesOnTop, liveChanges);
		list.addHeader(Component.translatable("options.mcvcs.colors"));
		List<AbstractWidget> buttons = new ArrayList<>();
		for (ChangeKind kind : ChangeKind.values()) {
			ColorButton button = new ColorButton(Button.DEFAULT_WIDTH, Button.DEFAULT_HEIGHT, colorName(kind), () -> colors.get(kind), () -> pickColor(kind));
			button.setTooltip(Tooltip.create(Component.translatable("options.mcvcs.color.tooltip")));
			colorButtons.put(kind, button);
			buttons.add(button);
		}
		list.addSmall(buttons);
		list.addHeader(Component.translatable("options.mcvcs.overlay"));
		list.addSmall(rotationSpeed, cellSize, autoDownloadLimit, showGroups);
	}

	/** Reset to Defaults left of Done, as the key binds screen has Reset Keys. */
	@Override
	protected void addFooter() {
		LinearLayout footer = layout.addToFooter(LinearLayout.horizontal().spacing(8));
		resetButton = footer.addChild(Button.builder(Component.translatable("options.mcvcs.reset"), button -> confirmReset()).build());
		footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> onClose()).build());
	}

	/**
	 * Asks before putting every setting back to its default. Yes saves the defaults and opens this screen afresh
	 * showing them; No comes back here with the settings as they were picked.
	 */
	private void confirmReset() {
		Minecraft client = minecraft;
		if (client == null) {
			return;
		}
		if (list != null) {
			list.applyUnsavedChanges();
		}
		client.gui.setScreen(new ConfirmScreen(reset -> {
			if (reset) {
				ClientConfig.save(ClientConfig.Settings.DEFAULT);
				client.gui.setScreen(new ClientConfigScreen(lastScreen));
			} else {
				client.gui.setScreen(this);
			}
		}, Component.translatable("options.mcvcs.reset.title"), Component.translatable("options.mcvcs.reset.message"),
			Component.translatable("options.mcvcs.reset.confirm"), CommonComponents.GUI_CANCEL));
	}

	/** Where the Reset to Defaults button is laid out now, for tests to click; null if nowhere. */
	public @Nullable ScreenRectangle resetButton() {
		return resetButton == null ? null : resetButton.getRectangle();
	}

	private static Component colorName(ChangeKind kind) {
		return Component.translatable("options.mcvcs.color." + kind.name().toLowerCase(Locale.ROOT));
	}

	/** Opens the picker for {@code kind}'s color, coming back here with the color picked, if any. */
	private void pickColor(ChangeKind kind) {
		if (minecraft == null) {
			return;
		}
		if (list != null) {
			list.applyUnsavedChanges();
		}
		minecraft.gui.setScreen(new ColorPickerScreen(this, colorName(kind), colors.get(kind), ClientConfig.Settings.defaultColor(kind),
			rgb -> colors.put(kind, rgb)));
	}

	/** The color picked so far for {@code kind}, as the screen shows it. */
	public int color(ChangeKind kind) {
		return colors.get(kind);
	}

	/** Where the button picking {@code kind}'s color is laid out now, for tests to click; null if nowhere. */
	public @Nullable ScreenRectangle colorButton(ChangeKind kind) {
		ColorButton button = colorButtons.get(kind);
		return button == null ? null : button.getRectangle();
	}

	/** Saves the settings on the way out, whether by Done or Escape. */
	@Override
	public void removed() {
		super.removed();
		ClientConfig.Settings settings = settings();
		if (!settings.equals(ClientConfig.settings())) {
			ClientConfig.save(settings);
		}
	}

	/** The settings as the screen shows them now. */
	public ClientConfig.Settings settings() {
		// The slider shows whole degrees; one left where it started keeps the fraction the file may have given.
		double speed = rotationSpeed.get() == Math.round(initial.rotationSpeed()) ? initial.rotationSpeed() : rotationSpeed.get();
		return new ClientConfig.Settings(speed, cellSize.get(), autoDownloadLimit.get(), showGroups.get(), showLabels.get(), showSelectionBox.get(), changesOpacity.get(),
			changesOnTop.get(), liveChanges.get(), colors.get(ChangeKind.ADDED), colors.get(ChangeKind.REMOVED), colors.get(ChangeKind.CHANGED));
	}

	/** Where the toggle for {@link ClientConfig.Settings#showLabels} is laid out now, for tests to click; null if nowhere. */
	public @Nullable ScreenRectangle showLabelsButton() {
		AbstractWidget widget = list == null ? null : list.findOption(showLabels);
		return widget == null ? null : widget.getRectangle();
	}

	/** Where the toggle for {@link ClientConfig.Settings#showGroups} is laid out now, for tests to click; null if nowhere. */
	public @Nullable ScreenRectangle showGroupsButton() {
		AbstractWidget widget = list == null ? null : list.findOption(showGroups);
		return widget == null ? null : widget.getRectangle();
	}

	/** {@link #AUTO_DOWNLOAD_STEPS}, with {@code current} put in its place among them if it is none of them. */
	private static List<Integer> autoDownloadSteps(int current) {
		List<Integer> steps = new ArrayList<>(AUTO_DOWNLOAD_STEPS);
		if (!steps.contains(current)) {
			int index = 0;
			while (steps.get(index) < current) {
				index++;
			}
			steps.add(index, current);
		}
		return List.copyOf(steps);
	}

	private static Component autoDownloadLabel(int limit) {
		if (limit == 0) {
			return Component.translatable("options.mcvcs.auto_download_limit.never");
		}
		if (limit == Integer.MAX_VALUE) {
			return Component.translatable("options.mcvcs.auto_download_limit.always");
		}
		// Short enough for a half-width slider: 1M, 10K, or a value of the file's own such as 2,500.
		String count = limit % 1_000_000 == 0 ? limit / 1_000_000 + "M" : limit % 1_000 == 0 ? limit / 1_000 + "K" : String.format("%,d", limit);
		return Component.translatable("options.mcvcs.auto_download_limit.value", count);
	}
}
