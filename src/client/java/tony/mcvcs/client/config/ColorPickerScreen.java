package tony.mcvcs.client.config;

import java.util.List;
import java.util.function.IntConsumer;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

/**
 * Picks one color: a saturation and brightness square beside a hue bar, both dragged, a hex field, a row of ready-made
 * colors, and the new color shown against the one it replaces. {@code Done} hands the color to whoever opened the
 * window, {@code Cancel} or Escape drops it, {@code Default} goes back to the color the setting starts with. Either way
 * the window goes back to the screen it was opened from.
 */
public final class ColorPickerScreen extends Screen {
	/** Ready-made colors, two rows of six: the default three first, then ones that stand out on most builds. */
	public static final List<Integer> PRESETS = List.of(
		0x4CE05A, 0xF04A4A, 0x7FAEFF, 0xF5D142, 0xFF9F43, 0xC77DFF,
		0x2EE6C9, 0xFF6EC7, 0x2E6BFF, 0xB6FF3B, 0xFFFFFF, 0x9A9A9A
	);
	private static final int PRESET_COLUMNS = 6;

	private static final int PADDING = 10;
	private static final int GAP = 8;
	private static final int SQUARE = 120;
	private static final int HUE_WIDTH = 14;
	private static final int SIDE_WIDTH = 136;
	private static final int SWATCH = 19;
	private static final int SWATCH_GAP = 4;
	private static final int ROW = 20;
	private static final int TITLE = 20;

	private static final int PANEL = 0xF0101018;
	private static final int BORDER = 0xFFB0B0B0;
	private static final int DARK_BORDER = 0xFF3A3A3A;
	private static final int GREY = 0xFFA0A0A0;
	private static final int WHITE = 0xFFFFFFFF;
	private static final int BLACK = 0xFF000000;
	private static final int INVALID = 0xFFFF6B6B;

	private final Screen parent;
	private final int initial;
	private final int fallback;
	private final IntConsumer onDone;

	/** The color being picked as hue, saturation and brightness, each 0 to 1; the hue is kept even where it cannot show. */
	private float hue;
	private float saturation;
	private float brightness;
	private @Nullable EditBox hexField;
	/** Set while the field is written from the picker, so its responder does not write the picker back. */
	private boolean syncing;
	private @Nullable Drag drag;

	private enum Drag {
		SQUARE, HUE
	}

	/**
	 * @param title    what the color is for
	 * @param initial  the color (RGB) the setting has now
	 * @param fallback the color (RGB) the setting starts with, for {@code Default}
	 * @param onDone   given the picked color (RGB) when {@code Done} is pressed
	 */
	public ColorPickerScreen(Screen parent, Component title, int initial, int fallback, IntConsumer onDone) {
		super(title);
		this.parent = parent;
		this.initial = initial & 0xFFFFFF;
		this.fallback = fallback & 0xFFFFFF;
		this.onDone = onDone;
		setColor(this.initial);
	}

	/** The color (RGB) picked so far. */
	public int color() {
		return hsvToRgb(hue, saturation, brightness);
	}

	/** Puts {@code rgb} in the picker and the hex field. */
	public void setColor(int rgb) {
		apply(rgb);
		syncHex();
	}

	/** Puts {@code rgb} in the picker alone. */
	private void apply(int rgb) {
		float[] hsv = rgbToHsv(rgb);
		// Grey has no hue and black no saturation either: keep what was there, so the markers do not jump.
		if (hsv[1] > 0 && hsv[2] > 0) {
			hue = hsv[0];
		}
		if (hsv[2] > 0) {
			saturation = hsv[1];
		}
		brightness = hsv[2];
	}

	@Override
	protected void init() {
		Layout layout = layout();
		String typed = hexField == null ? ClientConfig.formatColor(color()) : hexField.getValue();
		EditBox field = new EditBox(font, layout.sideLeft() + 1, layout.hexTop(), SIDE_WIDTH - 2, ROW, Component.translatable("options.mcvcs.color.hex"));
		field.setMaxLength(7);
		field.setValue(typed);
		field.setResponder(this::typed);
		hexField = addRenderableWidget(field);

		int buttonWidth = (layout.width() - 2 * PADDING - 2 * GAP) / 3;
		int left = layout.left() + PADDING;
		addRenderableWidget(Button.builder(Component.translatable("options.mcvcs.color.default"), button -> setColor(fallback))
			.bounds(left, layout.buttonsTop(), buttonWidth, ROW)
			.tooltip(Tooltip.create(Component.translatable("options.mcvcs.color.default.tooltip", ClientConfig.formatColor(fallback))))
			.build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose())
			.bounds(left + buttonWidth + GAP, layout.buttonsTop(), buttonWidth, ROW)
			.build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> done())
			.bounds(left + 2 * (buttonWidth + GAP), layout.buttonsTop(), buttonWidth, ROW)
			.build());
	}

	/** A hex code typed into the field: applied at once if it is one, the field turned red while it is not. */
	private void typed(String text) {
		if (syncing || hexField == null) {
			return;
		}
		Integer rgb = ClientConfig.parseColor(text);
		hexField.setTextColor(rgb == null ? INVALID : 0xFFE0E0E0);
		if (rgb != null) {
			apply(rgb);
		}
	}

	private void syncHex() {
		if (hexField == null) {
			return;
		}
		syncing = true;
		hexField.setValue(ClientConfig.formatColor(color()));
		hexField.setTextColor(0xFFE0E0E0);
		syncing = false;
	}

	private void done() {
		onDone.accept(color());
		onClose();
	}

	@Override
	public void onClose() {
		if (minecraft != null) {
			minecraft.gui.setScreen(parent);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		Layout layout = layout();
		graphics.fill(layout.left(), layout.top(), layout.right(), layout.bottom(), PANEL);
		graphics.outline(layout.left() - 1, layout.top() - 1, layout.width() + 2, layout.height() + 2, BORDER);
		graphics.centeredText(font, title, width / 2, layout.top() + (TITLE - font.lineHeight) / 2 + 2, WHITE);

		square(graphics, layout.square());
		hueBar(graphics, layout.hue());
		comparison(graphics, layout);
		graphics.text(font, Component.translatable("options.mcvcs.color.hex"), layout.sideLeft(), layout.hexTop() - font.lineHeight - 2, GREY);
		presets(graphics, layout, mouseX, mouseY);
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	/** Saturation across, brightness down, at the picked hue; a ring marks the picked color. */
	private void square(GuiGraphicsExtractor graphics, ScreenRectangle area) {
		for (int i = 0; i < area.width(); i++) {
			float s = i / (float) (area.width() - 1);
			graphics.fillGradient(area.left() + i, area.top(), area.left() + i + 1, area.bottom(), ARGB.opaque(hsvToRgb(hue, s, 1.0f)), BLACK);
		}
		graphics.outline(area.left() - 1, area.top() - 1, area.width() + 2, area.height() + 2, DARK_BORDER);

		int x = area.left() + Math.round(saturation * (area.width() - 1));
		int y = area.top() + Math.round((1.0f - brightness) * (area.height() - 1));
		// Not clipped to the square: bright colors sit on its top edge, and the ring must show whole there too.
		graphics.outline(x - 4, y - 4, 9, 9, BLACK);
		graphics.outline(x - 3, y - 3, 7, 7, WHITE);
		graphics.fill(x - 2, y - 2, x + 3, y + 3, ARGB.opaque(color()));
	}

	/** Every hue from top to bottom, red round to red; a notch marks the picked one. */
	private void hueBar(GuiGraphicsExtractor graphics, ScreenRectangle area) {
		int segments = 6;
		for (int i = 0; i < segments; i++) {
			int top = area.top() + area.height() * i / segments;
			int bottom = area.top() + area.height() * (i + 1) / segments;
			graphics.fillGradient(area.left(), top, area.right(), bottom,
				ARGB.opaque(hsvToRgb(i / (float) segments, 1, 1)), ARGB.opaque(hsvToRgb((i + 1) / (float) segments, 1, 1)));
		}
		graphics.outline(area.left() - 1, area.top() - 1, area.width() + 2, area.height() + 2, DARK_BORDER);

		int y = area.top() + Math.round(hue * (area.height() - 1));
		graphics.outline(area.left() - 2, y - 2, area.width() + 4, 5, BLACK);
		graphics.outline(area.left() - 1, y - 1, area.width() + 2, 3, WHITE);
	}

	/**
	 * The new color beside the one it replaces, both as the color itself and as the highlight looks over a grey
	 * block: tinted faces inside a solid outline.
	 */
	private void comparison(GuiGraphicsExtractor graphics, Layout layout) {
		ScreenRectangle area = layout.comparison();
		int half = area.width() / 2;
		swatch(graphics, area.left(), area.top(), half, area.height(), color());
		swatch(graphics, area.left() + half, area.top(), area.width() - half, area.height(), initial);
		graphics.outline(area.left() - 1, area.top() - 1, area.width() + 2, area.height() + 2, DARK_BORDER);
		int labels = area.bottom() + 3;
		graphics.centeredText(font, Component.translatable("options.mcvcs.color.new"), area.left() + half / 2, labels, GREY);
		graphics.centeredText(font, Component.translatable("options.mcvcs.color.current"), area.left() + half + (area.width() - half) / 2, labels, GREY);
	}

	/** {@code rgb} solid on the left; on the right, as a highlighted block looks with it. */
	private static void swatch(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int rgb) {
		int solid = width / 2;
		graphics.fill(x, y, x + solid, y + height, ARGB.opaque(rgb));
		int blockLeft = x + solid;
		graphics.fillGradient(blockLeft, y, x + width, y + height, 0xFF8A8A8A, 0xFF5E5E5E);
		graphics.fill(blockLeft, y, x + width, y + height, ARGB.color(0.3f * 0.75f, rgb));
		graphics.outline(blockLeft + 2, y + 2, x + width - blockLeft - 4, height - 4, ARGB.color(0.75f, rgb));
	}

	private void presets(GuiGraphicsExtractor graphics, Layout layout, int mouseX, int mouseY) {
		for (int i = 0; i < PRESETS.size(); i++) {
			ScreenRectangle cell = layout.preset(i);
			int rgb = PRESETS.get(i);
			boolean hovered = cell.containsPoint(mouseX, mouseY);
			boolean picked = rgb == color();
			graphics.fill(cell.left(), cell.top(), cell.right(), cell.bottom(), ARGB.opaque(rgb));
			graphics.outline(cell.left() - 1, cell.top() - 1, cell.width() + 2, cell.height() + 2, picked || hovered ? WHITE : DARK_BORDER);
			if (hovered) {
				graphics.setTooltipForNextFrame(font, Component.literal(ClientConfig.formatColor(rgb)), mouseX, mouseY);
			}
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			Layout layout = layout();
			if (inside(layout.square(), event.x(), event.y())) {
				drag = Drag.SQUARE;
				dragTo(event.x(), event.y());
				return true;
			}
			if (inside(layout.hue(), event.x(), event.y())) {
				drag = Drag.HUE;
				dragTo(event.x(), event.y());
				return true;
			}
			for (int i = 0; i < PRESETS.size(); i++) {
				if (inside(layout.preset(i), event.x(), event.y())) {
					setColor(PRESETS.get(i));
					return true;
				}
			}
			ScreenRectangle comparison = layout.comparison();
			if (inside(comparison, event.x(), event.y()) && event.x() >= comparison.left() + comparison.width() / 2.0) {
				setColor(initial);
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (drag != null) {
			dragTo(event.x(), event.y());
			return true;
		}
		return super.mouseDragged(event, dragX, dragY);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		drag = null;
		return super.mouseReleased(event);
	}

	/** Moves whatever is being dragged to the mouse, held to its area. */
	private void dragTo(double mouseX, double mouseY) {
		Layout layout = layout();
		if (drag == Drag.SQUARE) {
			ScreenRectangle area = layout.square();
			saturation = Mth.clamp((float) (mouseX - area.left()) / (area.width() - 1), 0.0f, 1.0f);
			brightness = 1.0f - Mth.clamp((float) (mouseY - area.top()) / (area.height() - 1), 0.0f, 1.0f);
		} else if (drag == Drag.HUE) {
			ScreenRectangle area = layout.hue();
			hue = Mth.clamp((float) (mouseY - area.top()) / (area.height() - 1), 0.0f, 1.0f);
		}
		syncHex();
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		// Enter picks the color, unless it is pressing a focused button.
		if (event.isConfirmation() && !(getFocused() instanceof Button)) {
			done();
			return true;
		}
		return super.keyPressed(event);
	}

	private static boolean inside(ScreenRectangle area, double x, double y) {
		return x >= area.left() && x < area.right() && y >= area.top() && y < area.bottom();
	}

	/** Where the saturation and brightness square is, for tests to click. */
	public ScreenRectangle squareArea() {
		return layout().square();
	}

	/** Where the ready-made color {@code index} of {@link #PRESETS} is, for tests to click. */
	public ScreenRectangle presetArea(int index) {
		return layout().preset(index);
	}

	/** Where the hue bar is, for tests to click. */
	public ScreenRectangle hueArea() {
		return layout().hue();
	}

	/**
	 * The window: the title, then the square, the hue bar and a column holding the comparison, the hex field and the
	 * ready-made colors, side by side; the buttons along the bottom.
	 */
	private Layout layout() {
		int panelWidth = PADDING + SQUARE + GAP + HUE_WIDTH + GAP + 4 + SIDE_WIDTH + PADDING;
		int panelHeight = TITLE + SQUARE + GAP + 4 + ROW + PADDING;
		int left = (width - panelWidth) / 2;
		int top = Math.max(4, (height - panelHeight) / 2);
		return new Layout(left, top, panelWidth, panelHeight, font.lineHeight);
	}

	private record Layout(int left, int top, int width, int height, int lineHeight) {
		int right() {
			return left + width;
		}

		int bottom() {
			return top + height;
		}

		int contentTop() {
			return top + TITLE;
		}

		ScreenRectangle square() {
			return new ScreenRectangle(left + PADDING, contentTop(), SQUARE, SQUARE);
		}

		ScreenRectangle hue() {
			return new ScreenRectangle(left + PADDING + SQUARE + GAP, contentTop(), HUE_WIDTH, SQUARE);
		}

		int sideLeft() {
			return left + PADDING + SQUARE + GAP + HUE_WIDTH + GAP + 4;
		}

		ScreenRectangle comparison() {
			return new ScreenRectangle(sideLeft(), contentTop(), SIDE_WIDTH, 26);
		}

		int hexTop() {
			return comparison().bottom() + 3 + lineHeight + 4 + lineHeight + 2;
		}

		ScreenRectangle preset(int index) {
			int rows = (PRESETS.size() + PRESET_COLUMNS - 1) / PRESET_COLUMNS;
			int gridWidth = PRESET_COLUMNS * SWATCH + (PRESET_COLUMNS - 1) * SWATCH_GAP;
			int gridTop = contentTop() + SQUARE - rows * SWATCH - (rows - 1) * SWATCH_GAP;
			int column = index % PRESET_COLUMNS;
			int row = index / PRESET_COLUMNS;
			return new ScreenRectangle(sideLeft() + (SIDE_WIDTH - gridWidth) / 2 + column * (SWATCH + SWATCH_GAP),
				gridTop + row * (SWATCH + SWATCH_GAP), SWATCH, SWATCH);
		}

		int buttonsTop() {
			return contentTop() + SQUARE + GAP + 4;
		}
	}

	/** {@code h}, {@code s} and {@code v}, each 0 to 1, as RGB. */
	public static int hsvToRgb(float h, float s, float v) {
		float hh = (h % 1.0f + 1.0f) % 1.0f * 6.0f;
		int sector = Math.min(5, (int) hh);
		float f = hh - sector;
		float p = v * (1 - s);
		float q = v * (1 - s * f);
		float t = v * (1 - s * (1 - f));
		float r, g, b;
		switch (sector) {
			case 0 -> { r = v; g = t; b = p; }
			case 1 -> { r = q; g = v; b = p; }
			case 2 -> { r = p; g = v; b = t; }
			case 3 -> { r = p; g = q; b = v; }
			case 4 -> { r = t; g = p; b = v; }
			default -> { r = v; g = p; b = q; }
		}
		return Math.round(r * 255) << 16 | Math.round(g * 255) << 8 | Math.round(b * 255);
	}

	/** {@code rgb} as hue, saturation and brightness, each 0 to 1. */
	public static float[] rgbToHsv(int rgb) {
		float r = (rgb >> 16 & 0xFF) / 255.0f;
		float g = (rgb >> 8 & 0xFF) / 255.0f;
		float b = (rgb & 0xFF) / 255.0f;
		float max = Math.max(r, Math.max(g, b));
		float min = Math.min(r, Math.min(g, b));
		float delta = max - min;
		float h;
		if (delta == 0) {
			h = 0;
		} else if (max == r) {
			h = ((g - b) / delta % 6 + 6) % 6 / 6.0f;
		} else if (max == g) {
			h = ((b - r) / delta + 2) / 6.0f;
		} else {
			h = ((r - g) / delta + 4) / 6.0f;
		}
		return new float[] {h, max == 0 ? 0 : delta / max, max};
	}
}
