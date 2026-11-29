package tony.mcvcs.client.diff;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.ARGB;

import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.diff.ChangeKind;

/**
 * Draws the highlighted diff as translucent colored boxes over the changed blocks: green where a block was added
 * since the compared version, red where one was removed, yellow where it was swapped for another.
 * <p>
 * Unlike the build labels, the boxes are hidden by the blocks in front of them, so only changes in plain sight show:
 * drawn through walls, the changes of a big build pile up into one blur. {@link ClientConfig.Settings#changesOnTop}
 * draws them through walls all the same, for builds small enough to take it. The boxes are pushed slightly outside the
 * blocks they cover so their faces do not z-fight with those of the blocks themselves.
 */
public final class DiffHighlightRenderer {
	/** Box color (ARGB) per {@link ChangeKind}; the fill is the same color at {@link #FILL_ALPHA}. */
	public static final int ADDED_COLOR = 0xFF4CE05A;
	public static final int REMOVED_COLOR = 0xFFF04A4A;
	public static final int CHANGED_COLOR = 0xFFF5D142;
	/** Opacity of the box faces relative to the outline, which is as opaque as {@link ClientConfig.Settings#changesOpacity} says. */
	public static final float FILL_ALPHA = 0.3f;
	private static final float LINE_WIDTH = 2.0f;
	private static final double OUTSET = 0.01;

	private DiffHighlightRenderer() {
	}

	public static void register() {
		LevelRenderEvents.END_EXTRACTION.register(DiffHighlightRenderer::emit);
	}

	/** The style boxes of {@code kind} are drawn in, at the opacity the settings ask for. */
	public static GizmoStyle style(ChangeKind kind) {
		int color = switch (kind) {
			case ADDED -> ADDED_COLOR;
			case REMOVED -> REMOVED_COLOR;
			case CHANGED -> CHANGED_COLOR;
		};
		int stroke = ARGB.multiplyAlpha(color, ClientConfig.settings().changesOpacity() / 100.0f);
		return GizmoStyle.strokeAndFill(stroke, LINE_WIDTH, ARGB.multiplyAlpha(stroke, FILL_ALPHA));
	}

	private static void emit(LevelExtractionContext context) {
		ClientDiff diff = DiffManager.active();
		if (diff == null || !diff.dimension().equals(context.level().dimension())) {
			return;
		}

		boolean onTop = ClientConfig.settings().changesOnTop();
		for (DiffHighlights.Highlight highlight : diff.highlights()) {
			var gizmo = Gizmos.cuboid(highlight.aabb().inflate(OUTSET), style(highlight.kind()));
			if (onTop) {
				gizmo.setAlwaysOnTop();
			}
		}
	}
}
