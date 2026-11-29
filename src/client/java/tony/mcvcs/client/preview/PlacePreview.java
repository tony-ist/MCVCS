package tony.mcvcs.client.preview;

import net.minecraft.core.BlockPos;

import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.Orientation;

/**
 * The copy a {@code /vcs place} is about to put down, drawn where it would land and moved, turned and mirrored by
 * the player before {@code /vcs confirmPlace} makes it real.
 * <p>
 * Moving it is only a matter of laying the same {@link ClientPreview#blocks} over another box. Turning or mirroring it
 * lays the blocks the server sent, which are unturned, out anew, see {@link #turnedTo}. Immutable, like the preview it
 * holds, so the section compile threads can read it without locking.
 *
 * @param blocks      what is drawn, and where it is drawn right now
 * @param force       whether the {@code /vcs place} was given {@code -f}, so blocks standing in the way do not refuse it
 * @param unturned    the blocks as the server sent them, in a box starting at {@code (0, 0, 0)}, which
 *                    {@link #blocks} are turned {@link #orientation} from
 * @param orientation which way the copy faces now, against the way the build was saved
 */
public record PlacePreview(ClientPreview blocks, boolean force, BoxSnapshot unturned, Orientation orientation) {
	/** A copy as it first arrives, facing the way the build was saved. */
	public PlacePreview(ClientPreview blocks, boolean force) {
		this(blocks, force, new BoxSnapshot(blocks.box().relativeTo(blocks.box().min()), blocks.blocks(), Int2ObjectMaps.emptyMap()), Orientation.NONE);
	}

	/** Where the copy stands right now. */
	public BuildBox box() {
		return blocks.box();
	}

	/** The same copy drawn with its minimum corner at {@code min} instead. */
	public PlacePreview movedTo(BlockPos min) {
		BuildBox moved = sized(blocks.box(), min);
		return new PlacePreview(new ClientPreview(blocks.name(), blocks.version(), blocks.dimension(), moved, blocks.blocks()), force, unturned, orientation);
	}

	/**
	 * The same copy facing {@code orientation} instead. It turns about its middle, so it stays where it is as nearly as
	 * whole blocks allow: a box that is not square grows along one side and shrinks along the other, half each way, and
	 * turning it back puts it exactly where it was.
	 */
	public PlacePreview turnedTo(Orientation orientation) {
		BuildBox box = blocks.box();
		BuildBox turned = orientation.apply(unturned.box());
		BlockPos min = box.min().offset(shift(box.sizeX(), turned.sizeX()), 0, shift(box.sizeZ(), turned.sizeZ()));
		BuildBox target = sized(turned, min);
		ClientPreview drawn = new ClientPreview(blocks.name(), blocks.version(), blocks.dimension(), target, unturned.oriented(orientation, target).blocks());
		return new PlacePreview(drawn, force, unturned, orientation);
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
