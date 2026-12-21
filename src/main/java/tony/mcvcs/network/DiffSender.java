package tony.mcvcs.network;

import java.util.BitSet;
import java.util.List;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;

import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.BuildPlacement;
import tony.mcvcs.diff.BlockChange;
import tony.mcvcs.diff.BuildDiff;

/** Server side of the diff protocol: turns a {@link BuildDiff} into a {@link DiffBeginPayload} and {@link DiffChangesPayload}s. */
public final class DiffSender {
	/**
	 * Changes per {@link DiffChangesPayload}. A change is three var-ints of at most three bytes each plus a bit, so a
	 * slice stays well under the 1 MiB custom payload limit even with a palette as long as the slice.
	 */
	public static final int CHANGES_PER_PACKET = 32768;

	private DiffSender() {
	}

	/** Registers the payload types; must run on both sides, so it belongs in the main entrypoint. */
	public static void register() {
		PayloadTypeRegistry.clientboundPlay().register(DiffBeginPayload.TYPE, DiffBeginPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(DiffChangesPayload.TYPE, DiffChangesPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(DiffClearPayload.TYPE, DiffClearPayload.STREAM_CODEC);
		LiveDiffSender.register();
	}

	/** Whether the player's client has this mod and can therefore highlight diffs. */
	public static boolean canSend(ServerPlayer player) {
		return ServerPlayNetworking.canSend(player, DiffBeginPayload.TYPE);
	}

	/**
	 * Streams {@code diff}, what is inside {@code placement} compared against version {@code version} of its build,
	 * to {@code player} so the client highlights it inside the box it was taken over, see
	 * {@link BuildPlacement#viewBoxOf}. If the player asked for live changes, the blocks inside are watched from now
	 * on and the highlight kept up to date, see {@link LiveDiffSender}.
	 *
	 * @param from the version's side of {@code diff}, which the world is compared against as it changes
	 * @throws IllegalArgumentException if the diff does not cover the placement's box
	 */
	public static void send(ServerPlayer player, BuildPlacement placement, int version, BoxSnapshot from, BuildDiff diff) {
		BuildBox box = diff.box();
		if (!box.contains(placement.box())) {
			throw new IllegalArgumentException("Diff covers " + box + " but '" + placement.label() + "' covers " + placement.box());
		}

		List<BlockChange> changes = diff.changes();
		int total = changes.size();
		ServerPlayNetworking.send(player, new DiffBeginPayload(placement.label(), version, placement.dimension(), box, total));
		for (int offset = 0; offset < total; offset += CHANGES_PER_PACKET) {
			ServerPlayNetworking.send(player, slice(box, changes, offset, Math.min(CHANGES_PER_PACKET, total - offset)));
		}
		LiveDiffSender.start(player, placement.dimension(), from, diff);
	}

	/** {@code count} of {@code changes} from {@code offset} on, as one slice with positions as indices into {@code box}. */
	static DiffChangesPayload slice(BuildBox box, List<BlockChange> changes, int offset, int count) {
		BlockPalette palette = new BlockPalette();
		int[] indices = new int[count];
		int[] from = new int[count];
		int[] to = new int[count];
		BitSet dataChanged = new BitSet(count);
		for (int i = 0; i < count; i++) {
			BlockChange change = changes.get(offset + i);
			indices[i] = box.index(change.pos().getX(), change.pos().getY(), change.pos().getZ());
			from[i] = palette.indexOf(change.from());
			to[i] = palette.indexOf(change.to());
			dataChanged.set(i, change.dataChanged());
		}
		return new DiffChangesPayload(palette.states(), indices, from, to, dataChanged);
	}

	/** Stops highlighting, and with it any live updates. */
	public static void clear(ServerPlayer player) {
		LiveDiffSender.stop(player);
		ServerPlayNetworking.send(player, DiffClearPayload.INSTANCE);
	}
}
