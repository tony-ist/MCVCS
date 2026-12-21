package tony.mcvcs.client.place;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import tony.mcvcs.client.place.PlacePreviewKeys.ScrollAxis;
import tony.mcvcs.client.place.PlacePreviewStatus.Status;
import tony.mcvcs.client.preview.PlacePreview;
import tony.mcvcs.client.preview.PreviewManager;
import org.jspecify.annotations.Nullable;

/**
 * Draws the box of the copy a {@code /vcs place} is showing, with its name and version above it, so the player can
 * see where it stands while they move it about.
 * <p>
 * The outline is green while {@code /vcs confirmPlace} would put the copy down and red while it would be refused,
 * see {@link PlacePreviewStatus}. Unlike the selected placement's box, which is depth-tested against the world, this
 * one is drawn on top of everything: a copy being lined up behind a wall or inside a hillside still has to be found,
 * and its blocks are not really there to hide it.
 * <p>
 * While the scroll key is held, the axis the wheel moves the copy along is drawn too, see {@link ScrollAxisGizmo};
 * while sprint is held, the axis it turns the copy about, see {@link TurnAxisGizmo}.
 */
public final class PlacePreviewRenderer {
	/** Line color (ARGB) while the copy can be placed where it stands: the green of a preview. */
	public static final int COLOR = 0xFF7CFF7C;
	/** Line color (ARGB) while it would be refused: a light red, the same one {@code /vcs changes} marks removals with. */
	public static final int REFUSED_COLOR = 0xFFFF6B6B;
	/** Width of the outline, in pixels. */
	private static final float LINE_WIDTH = 2.0f;
	/** {@link #COLOR} at {@link #LINE_WIDTH}. */
	private static final GizmoStyle STYLE = GizmoStyle.stroke(COLOR, LINE_WIDTH);
	/** {@link #REFUSED_COLOR} at {@link #LINE_WIDTH}. */
	private static final GizmoStyle REFUSED_STYLE = GizmoStyle.stroke(REFUSED_COLOR, LINE_WIDTH);
	/** Text size in the units of {@link TextGizmo.Style}: the same as the placement labels use. */
	private static final float SCALE = 0.6f;
	/** Gap between the top of the box and the bottom of the text, in blocks. */
	private static final double GAP = 0.5;
	/** Pushed slightly outside the blocks so the lines do not z-fight with faces on the box's surface. */
	private static final double OUTSET = 0.01;

	private PlacePreviewRenderer() {
	}

	public static void register() {
		LevelRenderEvents.END_EXTRACTION.register(PlacePreviewRenderer::emit);
	}

	private static void emit(LevelExtractionContext context) {
		PlacePreview preview = PreviewManager.place();
		if (preview == null || !preview.dimension().equals(context.level().dimension())) {
			return;
		}

		Status status = PlacePreviewStatus.status();
		// A status worked out for another box is one move old, so the box speaks for itself until the next tick.
		boolean placeable = status == null || !status.box().equals(preview.box()) || status.placeable();
		// Where the copy is drawn, sliding, turning or flipping after a turn of the wheel, see PlacePreviewMotion.
		PlacePreviewMotion.Pose pose = PlacePreviewMotion.pose(preview);
		AABB aabb = PlacePreviewKeys.aabb(preview.box()).move(pose.offset());
		if (pose.turning()) {
			turnedOutline(aabb.inflate(OUTSET), pose, placeable ? COLOR : REFUSED_COLOR);
		} else {
			Gizmos.cuboid(aabb.inflate(OUTSET), placeable ? STYLE : REFUSED_STYLE).setAlwaysOnTop();
		}

		// The text hangs down from its position, so the position is lifted by the text's own height to keep the gap.
		double lift = GAP + Minecraft.getInstance().font.lineHeight * SCALE / 16.0;
		Vec3 center = aabb.getCenter();
		TextGizmo.Style style = TextGizmo.Style.forColorAndCentered(placeable ? COLOR : REFUSED_COLOR).withScale(SCALE);
		Gizmos.billboardText(label(preview, status, placeable), new Vec3(center.x, aabb.maxY + lift, center.z), style).setAlwaysOnTop();

		ScrollAxis axis = PlacePreviewKeys.scrollAxis();
		if (PlacePreviewKeys.turnShown(Minecraft.getInstance())) {
			// Sprint wins over the scroll key, the wheel turning the copy while both are held.
			TurnAxisGizmo.draw(aabb, placeable ? COLOR : REFUSED_COLOR);
		} else if (axis != null) {
			// The face looked at is the one facing the player, which is the way the copy comes back towards them.
			ScrollAxisGizmo.draw(aabb, axis.away().getOpposite(), placeable ? COLOR : REFUSED_COLOR);
		}
	}

	/** The twelve edges of {@code aabb} turned and stretched about its middle as {@code pose} says, in {@code color}. */
	private static void turnedOutline(AABB aabb, PlacePreviewMotion.Pose pose, int color) {
		Vec3 center = aabb.getCenter();
		double hx = aabb.getXsize() / 2.0;
		double hy = aabb.getYsize() / 2.0;
		double hz = aabb.getZsize() / 2.0;
		Vec3[] corners = new Vec3[8];
		for (int i = 0; i < 8; i++) {
			// Bit 0 picks the X side, bit 1 the Y side, bit 2 the Z side.
			corners[i] = center.add(pose.apply((i & 1) == 0 ? -hx : hx, (i & 2) == 0 ? -hy : hy, (i & 4) == 0 ? -hz : hz));
		}
		for (int i = 0; i < 8; i++) {
			for (int bit = 1; bit < 8; bit <<= 1) {
				if ((i & bit) == 0) {
					Gizmos.line(corners[i], corners[i | bit], color, LINE_WIDTH).setAlwaysOnTop();
				}
			}
		}
	}

	/** What floats above the copy: what it would be called and at which version, and why it cannot be placed. */
	private static String label(PlacePreview preview, @Nullable Status status, boolean placeable) {
		String label = preview.name() + " v" + preview.version() + (preview.paste() ? " (PASTING)" : " (PLACING)");
		String reason = placeable || status == null ? null : status.reason();
		return reason == null ? label : label + " - " + reason;
	}
}
