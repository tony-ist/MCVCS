package tony.mcvcs.client.place;

import net.minecraft.core.Direction;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.Orientation;
import tony.mcvcs.client.preview.PlacePreview;

/**
 * Animates the copy a {@code /vcs place} is showing: it slides to where a turn of the mouse wheel moved it, turns to
 * the way it was turned and flips over when it is mirrored, instead of jumping there.
 * <p>
 * Only the drawing lags behind: the copy itself, what the server is told and what the keys and the status go by,
 * change at once. The lag is a {@link Pose}, the way the copy is drawn against where it really stands, which every
 * move or turn adds to and which shrinks away on its own, quickly at first and gently at the end. A new copy starts
 * with none.
 * <p>
 * The pose is a shift, then a turn about the vertical axis through the copy's middle, then a stretch along X and Z
 * that is {@code -1} along an axis just mirrored, so a mirror plays out as the copy flipping through flat. A turned
 * copy is drawn from the mesh it already has, turned on the GPU, until its blocks are meshed anew, see
 * {@link PlacePreviewBlocks}, so the turn starts at once however big the copy.
 */
public final class PlacePreviewMotion {
	/** How quickly a move fades, in seconds: after this long it is down to about a third. */
	private static final double MOVE_TIME_CONSTANT = 0.035;
	/** How quickly a turn or a mirror fades, a little slower than a move, there being more to follow. */
	private static final double TURN_TIME_CONSTANT = 0.05;
	/** Farthest the drawing may lag behind, in blocks along any axis, so fast scrolling does not leave it far behind. */
	private static final double MAX_LAG = 6.0;
	/** Farthest it may lag behind a turn: a full turn, so fast scrolling does not leave it spinning. */
	private static final double MAX_YAW = 2.0 * Math.PI;
	/** Below this, in blocks or radians, what is left is gone. */
	private static final double EPSILON = 1.0e-3;

	private static double x;
	private static double y;
	private static double z;
	private static double yaw;
	private static double stretchX = 1.0;
	private static double stretchZ = 1.0;
	private static long lastNanos;
	/** The copy the pose belongs to, by its blocks; any other is a new copy, which starts with none. */
	private static @Nullable BoxSnapshot copy;

	/**
	 * How the copy is drawn against where it stands: shifted by {@code offset} blocks, then turned {@code yaw} radians
	 * about the vertical axis through its middle (counterclockwise as seen from above, as {@code Matrix4f#rotateY}
	 * turns), then stretched by {@code stretchX} and {@code stretchZ} along those axes, about the same middle.
	 */
	public record Pose(Vec3 offset, double yaw, double stretchX, double stretchZ) {
		/** Whether the copy is drawn turned or stretched rather than square to the world. */
		public boolean turning() {
			return yaw != 0.0 || stretchX != 1.0 || stretchZ != 1.0;
		}

		/** Whether it is drawn mirrored, which turns its faces inside out. */
		public boolean mirrored() {
			return stretchX * stretchZ < 0.0;
		}

		/** Where {@code (dx, dy, dz)} from the middle of the copy is drawn, from that same middle. */
		public Vec3 apply(double dx, double dy, double dz) {
			double sx = dx * stretchX;
			double sz = dz * stretchZ;
			double cos = Math.cos(yaw);
			double sin = Math.sin(yaw);
			return new Vec3(cos * sx + sin * sz, dy, -sin * sx + cos * sz);
		}
	}

	private PlacePreviewMotion() {
	}

	/** The copy {@code preview} has just moved a block {@code direction}: it is drawn sliding there from where it was. */
	public static void moved(PlacePreview preview, Direction direction) {
		follow(preview);
		decay();
		x = clamp(x - direction.getStepX());
		y = clamp(y - direction.getStepY());
		z = clamp(z - direction.getStepZ());
	}

	/**
	 * The copy {@code before} has just been turned or mirrored by {@code step} into {@code after}: it is drawn turning
	 * there from the way it was, about its middle, and sliding over by however much its middle moved.
	 */
	public static void turned(PlacePreview before, PlacePreview after, Orientation step) {
		follow(before);
		decay();

		Vec3 from = PlacePreviewKeys.aabb(before.box()).getCenter();
		Vec3 to = PlacePreviewKeys.aabb(after.box()).getCenter();
		x = clamp(x + from.x - to.x);
		y = clamp(y + from.y - to.y);
		z = clamp(z + from.z - to.z);

		// Drawn the old way is drawn the new way with the step undone: the mirror is undone first, then the turn.
		if (step.mirror() == Mirror.FRONT_BACK) {
			stretchX = -stretchX;
		} else if (step.mirror() == Mirror.LEFT_RIGHT) {
			stretchZ = -stretchZ;
		}
		// A quarter turn clockwise as seen from above is rotateY(-pi/2); undoing it turns the pose back the other way,
		// and the stretches, being along X and Z, trade places as the axes do.
		double angle = switch (step.rotation()) {
			case NONE -> 0.0;
			case CLOCKWISE_90 -> -Math.PI / 2.0;
			case CLOCKWISE_180 -> Math.PI;
			case COUNTERCLOCKWISE_90 -> Math.PI / 2.0;
		};
		if (Math.abs(angle) == Math.PI / 2.0) {
			double swap = stretchX;
			stretchX = stretchZ;
			stretchZ = swap;
		}
		yaw = Math.max(-MAX_YAW, Math.min(MAX_YAW, yaw - angle));
	}

	/** How {@code preview} is drawn right now, against where it stands. */
	public static Pose pose(PlacePreview preview) {
		follow(preview);
		decay();
		return new Pose(new Vec3(x, y, z), yaw, stretchX, stretchZ);
	}

	/** How far from where {@code preview} stands it is drawn right now, in blocks. */
	public static Vec3 offset(PlacePreview preview) {
		return pose(preview).offset();
	}

	/** The box of {@code preview} shifted to where it is drawn right now, square to the world, as if not turning. */
	public static AABB aabb(PlacePreview preview) {
		return PlacePreviewKeys.aabb(preview.box()).move(offset(preview));
	}

	private static void follow(PlacePreview preview) {
		BoxSnapshot current = preview.unturned();
		if (current != copy) {
			copy = current;
			x = y = z = yaw = 0.0;
			stretchX = stretchZ = 1.0;
		}
	}

	/** Shrinks the pose by however long it has been since it last was, frames coming as fast or slow as they do. */
	private static void decay() {
		long now = Util.getNanos();
		double seconds = Math.max((now - lastNanos) / 1.0e9, 0.0);
		lastNanos = now;
		double move = Math.exp(-seconds / MOVE_TIME_CONSTANT);
		x = settle(x * move);
		y = settle(y * move);
		z = settle(z * move);
		double turn = Math.exp(-seconds / TURN_TIME_CONSTANT);
		yaw = settle(yaw * turn);
		stretchX = 1.0 - settle((1.0 - stretchX) * turn);
		stretchZ = 1.0 - settle((1.0 - stretchZ) * turn);
	}

	private static double settle(double value) {
		return Math.abs(value) < EPSILON ? 0.0 : value;
	}

	private static double clamp(double value) {
		return Math.max(-MAX_LAG, Math.min(MAX_LAG, value));
	}
}
