package tony.mcvcs.network;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.build.BoxSnapshot;
import tony.mcvcs.build.BuildBox;
import tony.mcvcs.diff.BlockChange;
import tony.mcvcs.diff.BuildDiff;

/**
 * Keeps a highlighted diff up to date while it is shown. For every player who has a diff highlighted, the blocks
 * inside its box are watched: any block set there, by a player, redstone or anything else, and any block entity whose
 * data changes, is compared against the version again at the end of the tick, and, if their client asked for it, see
 * {@link DiffLivePayload}, whatever it does not know yet goes out in a {@link DiffUpdatePayload}. Nothing is watched
 * or sent while no diff is highlighted.
 * <p>
 * The hooks in {@code LevelChunkMixin}, {@code LevelMixin} and {@code ServerChunkCacheMixin} report every block change,
 * some more than once; they cost one field read while no diff is live. Only touched on the server thread.
 */
public final class LiveDiffSender {
	/** Players whose client wants live changes. */
	private static final Set<UUID> WANTED = new HashSet<>();
	private static final Map<UUID, Session> SESSIONS = new HashMap<>();
	/** Whether any session runs, so the block change hooks return at once otherwise. */
	private static volatile boolean running;

	private LiveDiffSender() {
	}

	static void register() {
		PayloadTypeRegistry.serverboundPlay().register(DiffLivePayload.TYPE, DiffLivePayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(DiffUpdatePayload.TYPE, DiffUpdatePayload.STREAM_CODEC);
		ServerPlayNetworking.registerGlobalReceiver(DiffLivePayload.TYPE, (payload, context) -> setWanted(context.player(), payload.enabled()));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			WANTED.remove(handler.player.getUUID());
			stop(handler.player);
		});
		ServerTickEvents.END_SERVER_TICK.register(LiveDiffSender::flush);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			WANTED.clear();
			SESSIONS.clear();
			running = false;
		});
	}

	/** Whether {@code player}'s client wants live changes. */
	public static boolean wanted(ServerPlayer player) {
		return WANTED.contains(player.getUUID());
	}

	/**
	 * Switched off, the highlight stays as it is, but the box is still watched: switched back on, what changed
	 * meanwhile goes out at the next flush.
	 */
	private static void setWanted(ServerPlayer player, boolean enabled) {
		if (enabled) {
			WANTED.add(player.getUUID());
		} else {
			WANTED.remove(player.getUUID());
		}
	}

	/**
	 * Starts watching {@code diff}'s box for {@code player}, replacing what was watched before. Updates are sent only
	 * while they want live changes.
	 */
	static void start(ServerPlayer player, ResourceKey<Level> dimension, BoxSnapshot from, BuildDiff diff) {
		SESSIONS.put(player.getUUID(), new Session(dimension, from, diff));
		running = true;
	}

	static void stop(ServerPlayer player) {
		SESSIONS.remove(player.getUUID());
		running = !SESSIONS.isEmpty();
	}

	/** Called for every block set and every block entity changed, on any thread and in any level. */
	public static void blockChanged(Level level, BlockPos pos) {
		if (!running || !(level instanceof ServerLevel serverLevel) || !serverLevel.getServer().isSameThread()) {
			return;
		}
		for (Session session : SESSIONS.values()) {
			if (session.dimension.equals(level.dimension()) && session.box.contains(pos)) {
				session.dirty.add(session.box.index(pos.getX(), pos.getY(), pos.getZ()));
			}
		}
	}

	/** Sends every player what changed in their box this tick. */
	private static void flush(MinecraftServer server) {
		if (!running) {
			return;
		}
		Iterator<Map.Entry<UUID, Session>> sessions = SESSIONS.entrySet().iterator();
		while (sessions.hasNext()) {
			Map.Entry<UUID, Session> entry = sessions.next();
			Session session = entry.getValue();
			// Blocks set while live changes are off pile up until they are switched on again.
			if (session.dirty.isEmpty() || !WANTED.contains(entry.getKey())) {
				continue;
			}
			ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
			ServerLevel level = server.getLevel(session.dimension);
			if (player == null || level == null) {
				sessions.remove();
				continue;
			}
			session.flush(player, level);
		}
		running = !SESSIONS.isEmpty();
	}

	/** One player's highlighted diff: the version it compares against and what the client was last told. */
	private static final class Session {
		final ResourceKey<Level> dimension;
		final BuildBox box;
		final BoxSnapshot from;
		/** Every change the client highlights, by box index. */
		final Int2ObjectMap<BlockChange> sent = new Int2ObjectOpenHashMap<>();
		/** Box indices of blocks set since the last flush. */
		final IntSet dirty = new IntOpenHashSet();

		Session(ResourceKey<Level> dimension, BoxSnapshot from, BuildDiff diff) {
			this.dimension = dimension;
			this.box = diff.box();
			this.from = from;
			for (BlockChange change : diff.changes()) {
				sent.put(box.index(change.pos().getX(), change.pos().getY(), change.pos().getZ()), change);
			}
		}

		void flush(ServerPlayer player, ServerLevel level) {
			List<BlockChange> changed = new ArrayList<>();
			IntArrayList cleared = new IntArrayList();
			for (IntIterator it = dirty.iterator(); it.hasNext(); ) {
				int index = it.nextInt();
				BlockPos pos = box.pos(index);
				if (!level.isLoaded(pos)) {
					continue;
				}
				BlockChange change = changeAt(level, index, pos);
				if (Objects.equals(change, sent.get(index))) {
					continue;
				}
				if (change == null) {
					sent.remove(index);
					cleared.add(index);
				} else {
					sent.put(index, change);
					changed.add(change);
				}
			}
			dirty.clear();

			// Sliced as the diff itself is, so a big edit such as a fill stays under the payload limit.
			int total = Math.max(changed.size(), cleared.size());
			for (int offset = 0; offset < total; offset += DiffSender.CHANGES_PER_PACKET) {
				int changedCount = Math.max(0, Math.min(DiffSender.CHANGES_PER_PACKET, changed.size() - offset));
				int clearedCount = Math.max(0, Math.min(DiffSender.CHANGES_PER_PACKET, cleared.size() - offset));
				int[] clearedSlice = new int[clearedCount];
				cleared.getElements(offset, clearedSlice, 0, clearedCount);
				ServerPlayNetworking.send(player, new DiffUpdatePayload(DiffSender.slice(box, changed, offset, changedCount), clearedSlice));
			}
		}

		/** How the block at {@code pos} differs from the version now, or null if it does not. */
		@Nullable BlockChange changeAt(ServerLevel level, int index, BlockPos pos) {
			BlockState now = level.getBlockState(pos);
			BlockEntity blockEntity = level.getBlockEntity(pos);
			CompoundTag data = blockEntity == null ? null : BoxSnapshot.normalise(blockEntity.saveWithoutMetadata(level.registryAccess()));
			BlockState before = from.state(index);
			boolean dataChanged = !Objects.equals(from.data(index), data);
			return before != now || dataChanged ? new BlockChange(pos, before, now, dataChanged) : null;
		}
	}
}
