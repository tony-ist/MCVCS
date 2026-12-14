package tony.mcvcs.client.place;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.client.preview.PlacePreview;
import tony.mcvcs.client.preview.PreviewManager;
import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.ClientPlacement;
import tony.mcvcs.build.Orientation;
import org.jspecify.annotations.Nullable;

/**
 * Whether the copy a {@code /vcs place} is showing could be placed where it stands, worked out on the client so the
 * player sees it while they are still moving it: the box is drawn green while {@code /vcs confirmPlace} would
 * succeed and red while it would be refused.
 * <p>
 * Every reason the server refuses is checked here, against what the client already knows: the world's build height,
 * which the copy may not stick out of, the placements it was sent, which may never be overlapped, and the blocks
 * around it, which are only overwritten with {@code -f}. A copy to be pasted ({@code -p}) may overlap placements, and
 * only the blocks where its own non-air blocks would go count as in the way, with no {@code -f} to overwrite them. The
 * server checks again when the placement is confirmed and has the last word; this is only a light ahead of the
 * command.
 * <p>
 * Overlaps are looked for every tick, there being a handful of placements at most. The blocks in the way are counted
 * when the copy moves and every {@link #RECOUNT_TICKS} ticks while it stands still, since that means reading the
 * whole box; the recount catches blocks built into it and chunks that were not loaded yet the last time. A box of
 * more than {@link #SCAN_LIMIT} blocks is not read at all: counting millions of blocks would cost more than the
 * warning is worth, so a copy that big is drawn green until the server says otherwise.
 */
public final class PlacePreviewStatus {
	/** Largest box, in blocks, whose contents are counted; see above. */
	public static final long SCAN_LIMIT = 200_000;
	/** How often, in ticks, the blocks in the way of a copy standing still are counted again. */
	public static final int RECOUNT_TICKS = 10;

	/** What the copy stands over right now; null when none is being shown. */
	private static volatile @Nullable Status status;
	/** Ticks since the blocks in the way were last counted. */
	private static int sinceCount;
	/** Which way the copy faced when the blocks in the way were last counted. */
	private static Orientation orientation = Orientation.NONE;

	/**
	 * @param box         where the copy stands, so a status is never read for a box it was not worked out for
	 * @param overlapping the label of the placement it overlaps, or null if it overlaps none
	 * @param inTheWay    how many blocks stand inside the box, or 0 when the box was too big to count
	 * @param force       whether the {@code /vcs place} was given {@code -f}, which overwrites those blocks
	 * @param height      whether the box sticks out above ({@link Height#TOO_HIGH}) or below the world's build height
	 */
	public record Status(BuildBox box, @Nullable String overlapping, int inTheWay, boolean force, Height height) {
		/** Whether {@code /vcs confirmPlace} would put the copy down as things stand. */
		public boolean placeable() {
			return height == Height.OK && overlapping == null && (force || inTheWay == 0);
		}

		/** Why it would be refused, in a few words for the action bar, or null when it would not be. */
		public @Nullable String reason() {
			if (height == Height.TOO_HIGH) {
				return TOO_HIGH;
			}
			if (height == Height.TOO_LOW) {
				return TOO_LOW;
			}
			if (overlapping != null) {
				return "overlaps " + overlapping;
			}
			if (inTheWay > 0 && !force) {
				return inTheWay + (inTheWay == 1 ? " block" : " blocks") + " in the way";
			}
			return null;
		}
	}

	/** Where the box stands against the world's build height. */
	public enum Height {
		OK, TOO_HIGH, TOO_LOW;

		static Height of(BuildBox box, ClientLevel level) {
			if (box.max().getY() > level.getMaxY()) {
				return TOO_HIGH;
			}
			return box.min().getY() < level.getMinY() ? TOO_LOW : OK;
		}
	}

	/** The reason given while the copy sticks out above the world. */
	public static final String TOO_HIGH = "build is too high, move it down";
	/** The reason given while the copy sticks out below the world. */
	public static final String TOO_LOW = "build is too low, move it up";

	private PlacePreviewStatus() {
	}

	public static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(PlacePreviewStatus::refresh);
	}

	/** What the copy stands over, or null when none is shown or it has not been looked at yet. */
	public static @Nullable Status status() {
		return status;
	}

	/**
	 * Works the status out again. Called every tick, and straight after a move so the message that reports it is
	 * never a tick behind.
	 */
	public static void refresh(Minecraft client) {
		PlacePreview preview = PreviewManager.place();
		ClientLevel level = client.level;
		if (preview == null || level == null || !preview.dimension().equals(level.dimension())) {
			status = null;
			return;
		}

		BuildBox box = preview.box();
		Status previous = status;
		// The overlap is cheap enough to ask about every time; the blocks inside the box are counted again on a move
		// and now and then while it stands still.
		int inTheWay;
		// A copy turned in place keeps its box when it is square, but not which of its blocks land where.
		if (previous != null && previous.box().equals(box) && preview.orientation().equals(orientation) && ++sinceCount < RECOUNT_TICKS) {
			inTheWay = previous.inTheWay();
		} else {
			inTheWay = preview.paste() ? underPasted(level, preview) : inTheWay(level, box);
			orientation = preview.orientation();
			sinceCount = 0;
		}
		// A paste goes inside other placements as readily as anywhere else.
		String overlapping = preview.paste() ? null : overlapping(box, level.dimension());
		status = new Status(box, overlapping, inTheWay, preview.force(), Height.of(box, level));
	}

	/**
	 * How many blocks stand where the copy to be pasted would set one of its own, which are all its blocks but air;
	 * 0 when it is too big to be worth counting.
	 */
	private static int underPasted(ClientLevel level, PlacePreview preview) {
		BuildBox box = preview.box();
		if (box.volume() > SCAN_LIMIT) {
			return 0;
		}
		BoxSnapshot unturned = preview.unturned();
		Orientation orientation = preview.orientation();
		// The unturned blocks start at (0, 0, 0); turned, they span this box, whose minimum corner goes on the copy's.
		BuildBox turned = orientation.apply(unturned.box());
		BlockPos shift = box.min().subtract(turned.min());
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		int count = 0;
		for (BlockPos pos : BlockPos.betweenClosed(unturned.box().min(), unturned.box().max())) {
			if (unturned.stateAt(pos).isAir()) {
				continue;
			}
			BlockPos to = orientation.apply(pos);
			at.set(to.getX() + shift.getX(), to.getY() + shift.getY(), to.getZ() + shift.getZ());
			if (!level.getBlockState(at).isAir()) {
				count++;
			}
		}
		return count;
	}

	/** The label of the placement {@code box} intersects in {@code dimension}, or null if it intersects none. */
	private static @Nullable String overlapping(BuildBox box, ResourceKey<Level> dimension) {
		for (ClientPlacement placement : ClientPlacements.all()) {
			if (placement.dimension().equals(dimension) && placement.box().intersects(box)) {
				return placement.label();
			}
		}
		return null;
	}

	/** How many blocks stand inside {@code box}, or 0 when it is too big to be worth counting. */
	private static int inTheWay(ClientLevel level, BuildBox box) {
		if (box.volume() > SCAN_LIMIT) {
			return 0;
		}
		int count = 0;
		for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
			if (!level.getBlockState(pos).isAir()) {
				count++;
			}
		}
		return count;
	}
}
