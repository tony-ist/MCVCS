package tony.mcvcs.client.preview;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.Orientation;

/**
 * The copy a {@code /vcs place} is about to put down, drawn where it would land and moved, turned and mirrored by
 * the player before {@code /vcs confirmPlace} makes it real.
 * <p>
 * Moving or turning it only changes its box and the way it faces: the blocks stay as the server sent them, unturned,
 * and are only laid out the way it faces when they are meshed, away from the client thread, see {@link #layout}. A
 * copy can be millions of blocks, and turning it must not stall the game. Immutable, so other threads can read it
 * without locking.
 *
 * @param name        what the copy would be called
 * @param version     the version it shows
 * @param dimension   the dimension it stands in
 * @param box         where it stands right now
 * @param force       whether the {@code /vcs place} was given {@code -f}, so blocks standing in the way do not refuse it
 * @param paste       whether the {@code /vcs place} was given {@code -p}, so the copy's blocks are pasted without its
 *                    air instead of becoming a copy that is tracked
 * @param unturned    the blocks as the server sent them, in a box starting at {@code (0, 0, 0)}; the same snapshot
 *                    however the copy is moved or turned, so it tells one copy from another
 * @param orientation which way the copy faces now, against the way the build was saved
 */
public record PlacePreview(String name, int version, ResourceKey<Level> dimension, BuildBox box, boolean force, boolean paste,
						   BoxSnapshot unturned, Orientation orientation) {
	/** A copy as it first arrives, facing the way the build was saved, with what can be seen of its block entities by box index. */
	public PlacePreview(ClientPreview blocks, Int2ObjectMap<CompoundTag> data, boolean force, boolean paste) {
		this(blocks.name(), blocks.version(), blocks.dimension(), blocks.box(), force, paste,
			new BoxSnapshot(blocks.box().relativeTo(blocks.box().min()), blocks.blocks(), data), Orientation.NONE);
	}

	/** The same copy drawn with its minimum corner at {@code min} instead. */
	public PlacePreview movedTo(BlockPos min) {
		return new PlacePreview(name, version, dimension, sized(box, min), force, paste, unturned, orientation);
	}

	/**
	 * The same copy facing {@code orientation} instead. It turns about its middle, so it stays where it is as nearly as
	 * whole blocks allow: a box that is not square grows along one side and shrinks along the other, half each way, and
	 * turning it back puts it exactly where it was. Only the box is worked out; no block is touched.
	 */
	public PlacePreview turnedTo(Orientation orientation) {
		BuildBox turned = orientation.apply(unturned.box());
		BlockPos min = box.min().offset(shift(box.sizeX(), turned.sizeX()), 0, shift(box.sizeZ(), turned.sizeZ()));
		return new PlacePreview(name, version, dimension, sized(turned, min), force, paste, unturned, orientation);
	}

	/**
	 * The blocks laid out the way the copy faces, in a box from {@code (0, 0, 0)} the size of {@link #box}. Reads every
	 * block of the copy, so it is for the mesher's thread, not the client's.
	 */
	public BoxSnapshot layout() {
		return unturned.oriented(orientation, sized(orientation.apply(unturned.box()), BlockPos.ZERO));
	}

	/**
	 * How far the near side of a box moves when it goes from {@code from} to {@code to} blocks across and keeps its
	 * middle: half the difference, rounded away from zero, so that growing and then shrinking by the same amount
	 * comes back to where it started.
	 */
	private static int shift(int from, int to) {
		int growth = to - from;
		return growth >= 0 ? -Math.ceilDiv(growth, 2) : -Math.floorDiv(growth, 2);
	}

	/** A box the size of {@code size} with its minimum corner at {@code min}. */
	private static BuildBox sized(BuildBox size, BlockPos min) {
		return new BuildBox(min, min.offset(size.sizeX() - 1, size.sizeY() - 1, size.sizeZ() - 1));
	}
}
