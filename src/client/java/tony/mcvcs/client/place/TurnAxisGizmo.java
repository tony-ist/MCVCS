package tony.mcvcs.client.place;

import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Shows what the mouse wheel turns the {@code /vcs place} copy about while sprint is held: the upright axis through
 * its middle, dashed inside the box and solid where it sticks out of the top and the bottom, and a yellow circular
 * arrow around it above the box, with a head at each end for the two ways the wheel turns it. Everything outside the
 * box grows with the player's distance, so it stays as big on screen however far off they stand.
 */
public final class TurnAxisGizmo {
	private static final float AXIS_WIDTH = 3.0f;
	/** The circular arrow: the same yellow as the scroll axis chevrons. */
	private static final int ARROW_COLOR = 0xFFFFE14D;
	private static final float ARROW_WIDTH = 4.0f;
	/*
	 * The sizes below are in blocks for a player standing up to SCALE_DISTANCE blocks off; farther away they grow
	 * with the distance.
	 */
	private static final double SCALE_DISTANCE = 12.0;
	/** How far the axis reaches out of the top and the bottom of the box. */
	private static final double OUTSIDE = 3.0;
	/** How long each dash and gap of the axis inside the box is. */
	private static final double DASH = 0.2;
	/** How far above the top of the box the arrow goes round, and how wide a circle it makes. */
	private static final double ARROW_AT = 2.2;
	private static final double RADIUS = 1.1;
	/** How much of the circle is left open between the two heads, in radians. */
	private static final double OPENING = Math.toRadians(60.0);
	/** How many straight pieces the arrow is drawn with. */
	private static final int SEGMENTS = 32;

	private TurnAxisGizmo() {
	}

	/** The axis through the middle of {@code aabb}, drawn in {@code color}, with the arrow round it. */
	public static void draw(AABB aabb, int color) {
		Vec3 center = aabb.getCenter();
		Vec3 top = new Vec3(center.x, aabb.maxY, center.z);
		Vec3 bottom = new Vec3(center.x, aabb.minY, center.z);
		Vec3 eye = Minecraft.getInstance().gameRenderer.getMainCamera().position();
		double scale = Math.max(1.0, eye.distanceTo(top) / SCALE_DISTANCE);
		Vec3 up = new Vec3(0, 1, 0);

		// Dashed through the box, solid out of its top and bottom.
		double height = aabb.maxY - aabb.minY;
		double dash = DASH * scale;
		for (double from = 0.0; from < height; from += 2.0 * dash) {
			Gizmos.line(bottom.add(0, from, 0), bottom.add(0, Math.min(from + dash, height), 0), color, AXIS_WIDTH).setAlwaysOnTop();
		}
		Gizmos.line(top, top.add(up.scale(OUTSIDE * scale)), color, AXIS_WIDTH).setAlwaysOnTop();
		Gizmos.line(bottom, bottom.subtract(up.scale(OUTSIDE * scale)), color, AXIS_WIDTH).setAlwaysOnTop();

		// The circle, at an angle measured clockwise as seen from above from north, opens on the far side from the
		// player, where the heads point across their view rather than at them, so they read as arrows even edge on.
		Vec3 ring = top.add(up.scale(ARROW_AT * scale));
		double radius = RADIUS * scale;
		double awayFromEye = Math.atan2(ring.x - eye.x, -(ring.z - eye.z));
		double start = awayFromEye + OPENING / 2.0;
		double sweep = 2.0 * Math.PI - OPENING;
		Vec3 previous = onCircle(ring, radius, start);
		for (int i = 1; i <= SEGMENTS; i++) {
			Vec3 next = onCircle(ring, radius, start + sweep * i / SEGMENTS);
			Gizmos.line(previous, next, ARROW_COLOR, ARROW_WIDTH).setAlwaysOnTop();
			previous = next;
		}

		// A head at each end: clockwise as seen from above for a notch up, the other way for a notch down.
		double end = start + sweep;
		ScrollAxisGizmo.chevron(onCircle(ring, radius, end), tangent(end), eye, scale);
		ScrollAxisGizmo.chevron(onCircle(ring, radius, start), tangent(start).reverse(), eye, scale);
	}

	/** The point {@code angle} round the circle, clockwise as seen from above from north (negative Z). */
	private static Vec3 onCircle(Vec3 center, double radius, double angle) {
		return center.add(Math.sin(angle) * radius, 0.0, -Math.cos(angle) * radius);
	}

	/** The way round the circle at {@code angle}, clockwise as seen from above. */
	private static Vec3 tangent(double angle) {
		return new Vec3(Math.cos(angle), 0.0, Math.sin(angle));
	}
}
