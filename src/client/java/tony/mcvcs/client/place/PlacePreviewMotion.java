package tony.mcvcs.client.place;

import net.minecraft.core.Direction;
import net.minecraft.util.Util;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.client.preview.PlacePreview;

/**
 * Slides the copy a {@code /vcs place} is showing smoothly from where it stood to where a turn of the mouse wheel put
 * it, instead of jumping a block a notch.
 * <p>
 * Only the drawing lags behind: the copy itself, what the server is told and what the keys and the status go by,
 * moves at once. The lag is an offset from where the copy stands to where it is drawn, which a move adds to and which
 * shrinks away on its own, quickly at first and gently at the end. A new copy, or one turned or mirrored, starts with
 * none, so those still snap.
 */
public final class PlacePreviewMotion {
	/** How quickly the offset shrinks, in seconds: after this long it is down to about a third. */
	private static final double TIME_CONSTANT = 0.035;
	/** Farthest the drawing may lag behind, in blocks along any axis, so fast scrolling does not leave it far behind. */
	private static final double MAX_LAG = 6.0;
	/** Below this, in blocks, the offset is gone. */
	private static final double EPSILON = 1.0e-3;

	private static double x;
	private static double y;
	private static double z;
	private static long lastNanos;
	/** The blocks the offset belongs to; a different array is a new, turned or mirrored copy, which starts with none. */
	private static BlockState @Nullable [] blocks;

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

	/** How far from where {@code preview} stands it is drawn right now, in blocks. */
	public static Vec3 offset(PlacePreview preview) {
		follow(preview);
		decay();
		return new Vec3(x, y, z);
	}

	/** The box of {@code preview} where it is drawn right now. */
	public static AABB aabb(PlacePreview preview) {
		return PlacePreviewKeys.aabb(preview.box()).move(offset(preview));
	}

	private static void follow(PlacePreview preview) {
		BlockState[] current = preview.blocks().blocks();
		if (current != blocks) {
			blocks = current;
			x = y = z = 0.0;
		}
	}

	/** Shrinks the offset by however long it has been since it last was, frames coming as fast or slow as they do. */
	private static void decay() {
		long now = Util.getNanos();
		double seconds = (now - lastNanos) / 1.0e9;
		lastNanos = now;
		if (x == 0.0 && y == 0.0 && z == 0.0) {
			return;
		}
		double keep = Math.exp(-Math.max(seconds, 0.0) / TIME_CONSTANT);
		x = settle(x * keep);
		y = settle(y * keep);
		z = settle(z * keep);
	}

	private static double settle(double value) {
		return Math.abs(value) < EPSILON ? 0.0 : value;
	}

	private static double clamp(double value) {
		return Math.max(-MAX_LAG, Math.min(MAX_LAG, value));
	}
}
