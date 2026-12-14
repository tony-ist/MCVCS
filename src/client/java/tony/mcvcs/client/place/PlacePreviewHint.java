package tony.mcvcs.client.place;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;

import tony.mcvcs.MCVCS;
import tony.mcvcs.client.preview.PlacePreview;
import tony.mcvcs.client.preview.PreviewManager;

/**
 * Two lines at the bottom middle of the screen, there for as long as a {@code /vcs place} copy is shown, saying how
 * to move, place, turn and mirror it. Unlike the action bar it does not fade, so it is still there when
 * the player comes back to the copy later.
 */
public final class PlacePreviewHint {
	/** Above the action bar, which is centred 68 pixels up from the bottom, so the two never overlap. */
	private static final int OFFSET_FROM_BOTTOM = 84;
	/** How far apart the two lines are, a line of text and the backdrop around it. */
	private static final int LINE_HEIGHT = 12;

	private PlacePreviewHint() {
	}

	public static void register() {
		HudElementRegistry.attachElementBefore(VanillaHudElements.OVERLAY_MESSAGE, MCVCS.id("place_preview_hint"), PlacePreviewHint::extract);
	}

	/** E.g. {@code Hold Left Alt and scroll to move · Numpad 5 to place}, the keys in green; {@code to paste} for a paste. */
	public static Component message() {
		PlacePreview preview = PreviewManager.place();
		return Component.literal("Hold ")
			.append(PlacePreviewKeys.keyName(PlacePreviewKeys.SCROLL).copy().withStyle(ChatFormatting.GREEN))
			.append(" and scroll to move · ")
			.append(PlacePreviewKeys.keyName(PlacePreviewKeys.CONFIRM).copy().withStyle(ChatFormatting.GREEN))
			.append(preview != null && preview.paste() ? " to paste" : " to place");
	}

	/** E.g. {@code Hold Left Control and scroll to turn, or left-click a side to mirror}, the key in green. */
	public static Component turnMessage() {
		return Component.literal("Hold ")
			.append(PlacePreviewKeys.keyName(Minecraft.getInstance().options.keySprint).copy().withStyle(ChatFormatting.GREEN))
			.append(" and scroll to turn, or left-click a side to mirror");
	}

	private static void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		if (PreviewManager.place() == null) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		int y = graphics.guiHeight() - OFFSET_FROM_BOTTOM;
		line(graphics, font, message(), y);
		line(graphics, font, turnMessage(), y - LINE_HEIGHT);
	}

	/** Draws {@code message} centred across the screen at height {@code y}. */
	private static void line(GuiGraphicsExtractor graphics, Font font, Component message, int y) {
		int width = font.width(message);
		graphics.textWithBackdrop(font, message, (graphics.guiWidth() - width) / 2, y, width, ARGB.white(255));
	}
}
