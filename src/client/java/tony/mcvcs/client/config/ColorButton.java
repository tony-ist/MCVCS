package tony.mcvcs.client.config;

import java.util.function.IntSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;

/** A settings button naming a color setting, with a swatch of its color at the right; pressing it opens the picker. */
public final class ColorButton extends AbstractButton {
	private static final int SWATCH_MARGIN = 4;

	private final IntSupplier color;
	private final Runnable onPress;

	public ColorButton(int width, int height, Component message, IntSupplier color, Runnable onPress) {
		super(0, 0, width, height, message);
		this.color = color;
		this.onPress = onPress;
	}

	@Override
	public void onPress(InputWithModifiers input) {
		onPress.run();
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		extractDefaultSprite(graphics);
		int side = getHeight() - 2 * SWATCH_MARGIN;
		int swatchLeft = getRight() - SWATCH_MARGIN - 2 * side;
		int top = getY() + SWATCH_MARGIN;
		graphics.fill(swatchLeft - 1, top - 1, getRight() - SWATCH_MARGIN + 1, top + side + 1, 0xFF000000);
		graphics.fill(swatchLeft, top, getRight() - SWATCH_MARGIN, top + side, ARGB.opaque(color.getAsInt()));
		int textColor = active ? 0xFFFFFFFF : 0xFFA0A0A0;
		int textWidth = swatchLeft - getX() - 2 * SWATCH_MARGIN;
		int x = getX() + SWATCH_MARGIN + Math.max(0, (textWidth - font().width(getMessage())) / 2);
		graphics.text(font(), getMessage(), x, getY() + (getHeight() - font().lineHeight) / 2 + 1, ARGB.multiplyAlpha(textColor, alpha));
	}

	private static Font font() {
		return Minecraft.getInstance().font;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
