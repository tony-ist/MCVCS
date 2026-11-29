package tony.mcvcs.client.diff;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.gizmos.Gizmo;
import net.minecraft.gizmos.GizmoPrimitives;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.ARGB;

import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.diff.ChangeKind;

/**
 * Draws the highlighted diff as the translucent, outlined shell of each region of changed blocks (see
 * {@link DiffHighlights}): green where blocks were added since the compared version, red where they were removed,
 * yellow where they were swapped for others.
 * <p>
 * Unlike the build labels, the shell is hidden by the blocks in front of it, so only changes in plain sight show:
 * drawn through walls, the changes of a big build pile up into one blur. {@link ClientConfig.Settings#changesOnTop}
 * draws it through walls all the same, for builds small enough to take it.
 */
public final class DiffHighlightRenderer {
	/** Color (ARGB) per {@link ChangeKind}; the fill is the same color at {@link #FILL_ALPHA}. */
	public static final int ADDED_COLOR = 0xFF4CE05A;
	public static final int REMOVED_COLOR = 0xFFF04A4A;
	public static final int CHANGED_COLOR = 0xFFF5D142;
	/** Opacity of the faces relative to the outline, which is as opaque as {@link ClientConfig.Settings#changesOpacity} says. */
	public static final float FILL_ALPHA = 0.3f;
	private static final float LINE_WIDTH = 2.0f;

	private DiffHighlightRenderer() {
	}

	public static void register() {
		LevelRenderEvents.END_EXTRACTION.register(DiffHighlightRenderer::emit);
	}

	/** The outline color of {@code kind}, at the opacity the settings ask for. */
	public static int stroke(ChangeKind kind) {
		int color = switch (kind) {
			case ADDED -> ADDED_COLOR;
			case REMOVED -> REMOVED_COLOR;
			case CHANGED -> CHANGED_COLOR;
		};
		return ARGB.multiplyAlpha(color, ClientConfig.settings().changesOpacity() / 100.0f);
	}

	private static void emit(LevelExtractionContext context) {
		ClientDiff diff = DiffManager.active();
		if (diff == null || !diff.dimension().equals(context.level().dimension()) || diff.shell().faces().isEmpty()) {
			return;
		}

		ChangeKind[] kinds = ChangeKind.values();
		int[] strokes = new int[kinds.length];
		int[] fills = new int[kinds.length];
		for (ChangeKind kind : kinds) {
			strokes[kind.ordinal()] = stroke(kind);
			fills[kind.ordinal()] = ARGB.multiplyAlpha(strokes[kind.ordinal()], FILL_ALPHA);
		}
		var gizmo = Gizmos.addGizmo(new ShellGizmo(diff.shell(), strokes, fills));
		if (ClientConfig.settings().changesOnTop()) {
			gizmo.setAlwaysOnTop();
		}
	}

	/** The whole shell as one gizmo, colored per kind of change. */
	private record ShellGizmo(DiffHighlights.Shell shell, int[] strokes, int[] fills) implements Gizmo {
		@Override
		public void emit(GizmoPrimitives primitives, float alphaMultiplier) {
			for (DiffHighlights.Face face : shell.faces()) {
				primitives.addQuad(face.a(), face.b(), face.c(), face.d(), ARGB.multiplyAlpha(fills[face.kind().ordinal()], alphaMultiplier));
			}
			for (DiffHighlights.Edge edge : shell.edges()) {
				primitives.addLine(edge.start(), edge.end(), ARGB.multiplyAlpha(strokes[edge.kind().ordinal()], alphaMultiplier), LINE_WIDTH);
			}
		}
	}
}
