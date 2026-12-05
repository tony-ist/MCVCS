package tony.mcvcs.client.diff;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import tony.mcvcs.MCVCS;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.diff.BlockChange;
import tony.mcvcs.diff.BuildDiff;
import tony.mcvcs.network.DiffBeginPayload;
import tony.mcvcs.network.DiffChangesPayload;
import tony.mcvcs.network.DiffClearPayload;
import tony.mcvcs.network.DiffLivePayload;
import tony.mcvcs.network.DiffUpdatePayload;
import org.jspecify.annotations.Nullable;

/**
 * Client side of the diff protocol. Holds the diff the server last sent so {@link DiffHighlightRenderer} can draw
 * it, and applies the updates the server sends while blocks inside it change, see
 * {@link tony.mcvcs.network.LiveDiffSender}. Tells the server whether it wants those updates, as the settings say.
 * Nothing in the world or its rendering is touched.
 * <p>
 * Packets and events are handled on the client thread, which is the render thread; a diff's shell is built on a
 * worker thread and the diff published through {@link #active} only once it is done. Updates arriving meanwhile are
 * gathered and built together once the build before them is done, so a busy redstone clock costs one build at a time.
 */
public final class DiffManager {
	/** The diff currently highlighted, or null for none. */
	private static volatile @Nullable ClientDiff active;
	/** The diff whose slices are still arriving; null between diffs. */
	private static @Nullable Pending pending;
	/** Every change of the diff as the server last said, once all its slices arrived; null without one. */
	private static @Nullable Live live;
	/** Bumped by every new diff and every clear, so the shell of a diff no longer wanted is never made active. */
	private static int generation;
	/** Numbers each diff the server sends, see {@link ClientDiff#session}. */
	private static long sessions;
	/** Whether the server was last told live changes are wanted; null if not told since joining. */
	private static @Nullable Boolean liveSent;
	/** Builds shells and packs meshes one at a time, away from the client thread. */
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, "MCVCS changes builder");
		thread.setDaemon(true);
		return thread;
	});

	private DiffManager() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(DiffBeginPayload.TYPE, (payload, context) -> begin(payload));
		ClientPlayNetworking.registerGlobalReceiver(DiffChangesPayload.TYPE, (payload, context) -> changes(payload));
		ClientPlayNetworking.registerGlobalReceiver(DiffUpdatePayload.TYPE, (payload, context) -> update(payload));
		ClientPlayNetworking.registerGlobalReceiver(DiffClearPayload.TYPE, (payload, context) -> clear());
		// A diff belongs to the world it was requested in, so leaving that world drops it.
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear());
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> liveSent = null);
		ClientTickEvents.END_CLIENT_TICK.register(client -> sendLive());
	}

	/** The diff currently highlighted, if any. */
	public static @Nullable ClientDiff active() {
		return active;
	}

	/**
	 * Runs the work too slow for the client thread one job at a time: building the shell of a diff that arrived and
	 * packing it for the GPU, see {@link DiffHighlightRenderer}.
	 */
	static void work(Runnable job) {
		WORKER.execute(job);
	}

	/** Tells the server whether live changes are wanted whenever the setting differs from what it was last told. */
	private static void sendLive() {
		boolean wanted = ClientConfig.settings().liveChanges();
		if (liveSent != null && liveSent == wanted || !ClientPlayNetworking.canSend(DiffLivePayload.TYPE)) {
			return;
		}
		ClientPlayNetworking.send(new DiffLivePayload(wanted));
		liveSent = wanted;
	}

	private static void begin(DiffBeginPayload payload) {
		// Whatever diff was still being built is replaced by this one.
		generation++;
		live = null;
		Pending target = new Pending(payload);
		if (target.complete()) {
			pending = null;
			publish(target);
		} else {
			pending = target;
		}
	}

	private static void changes(DiffChangesPayload payload) {
		Pending target = pending;
		if (target == null) {
			MCVCS.LOGGER.warn("Ignoring diff changes that arrived without a diff begin");
			return;
		}

		try {
			target.accept(payload);
		} catch (IndexOutOfBoundsException | IllegalArgumentException e) {
			MCVCS.LOGGER.error("Dropping diff of '{}' v{}: malformed slice", target.begin.name(), target.begin.version(), e);
			pending = null;
			return;
		}

		if (target.complete()) {
			pending = null;
			publish(target);
		}
	}

	/** Applies blocks that changed in the world since the diff was sent, then rebuilds the highlight. */
	private static void update(DiffUpdatePayload payload) {
		Live target = live;
		if (target == null) {
			// The diff was dropped here, e.g. on a dimension change, while the server still watches it.
			return;
		}
		try {
			target.apply(payload);
		} catch (IndexOutOfBoundsException | IllegalArgumentException e) {
			MCVCS.LOGGER.error("Ignoring malformed update of the diff of '{}' v{}", target.begin.name(), target.begin.version(), e);
			return;
		}
		rebuild(target);
	}

	/** Makes {@code target}, a diff whose every slice arrived, the one updates apply to, and builds its highlight. */
	private static void publish(Pending target) {
		Live started = new Live(target.begin, ++sessions);
		for (BlockChange change : target.changes) {
			started.changes.put(target.begin.box().index(change.pos().getX(), change.pos().getY(), change.pos().getZ()), change);
		}
		live = started;
		rebuild(started);
	}

	/**
	 * Builds the shell of {@code target} as it is now on {@link #WORKER}, as for a big diff it takes a while, and makes
	 * it the active diff once it is done, unless another diff or a clear came in meanwhile. The diff highlighted until
	 * then stays highlighted. While one build runs, updates wait for it and go into the next.
	 */
	private static void rebuild(Live target) {
		if (target.building || !target.dirty) {
			return;
		}
		target.building = true;
		target.dirty = false;
		ClientDiff shown = active;
		// The shell only depends on where each kind of change is; a block changed into another of the same kind keeps it.
		DiffHighlights.Shell reuse = !target.shapeChanged && shown != null && shown.session() == target.session ? shown.shell() : null;
		target.shapeChanged = false;
		BuildDiff diff = target.snapshot();
		int started = generation;
		Minecraft client = Minecraft.getInstance();
		DiffManager.work(() -> {
			ClientDiff built;
			try {
				built = reuse != null
					? new ClientDiff(target.begin.name(), target.begin.version(), target.begin.dimension(), diff, reuse, target.session)
					: new ClientDiff(target.begin.name(), target.begin.version(), target.begin.dimension(), diff, target.session);
			} catch (RuntimeException e) {
				MCVCS.LOGGER.error("Failed to highlight the diff of '{}' v{}", target.begin.name(), target.begin.version(), e);
				client.execute(() -> target.building = false);
				return;
			}
			client.execute(() -> {
				target.building = false;
				if (generation != started) {
					return;
				}
				active = built;
				rebuild(target);
			});
		});
	}

	private static void clear() {
		generation++;
		pending = null;
		live = null;
		active = null;
	}

	/** A diff being assembled from its slices. */
	private static final class Pending {
		private final DiffBeginPayload begin;
		private final List<BlockChange> changes;

		Pending(DiffBeginPayload begin) {
			this.begin = begin;
			this.changes = new ArrayList<>(begin.total());
		}

		void accept(DiffChangesPayload slice) {
			if (changes.size() + slice.size() > begin.total()) {
				throw new IllegalArgumentException("Slice of " + slice.size() + " changes exceeds the " + begin.total() + " announced");
			}
			changes.addAll(slice.changes(begin.box()));
		}

		boolean complete() {
			return changes.size() == begin.total();
		}
	}

	/** A received diff as live updates keep changing it. Only touched on the client thread. */
	private static final class Live {
		final DiffBeginPayload begin;
		final long session;
		/** Every change, by box index. */
		final Int2ObjectOpenHashMap<BlockChange> changes = new Int2ObjectOpenHashMap<>();
		/** Whether the changes differ from those of the last build started. */
		boolean dirty = true;
		/** Whether a change appeared, went or turned into another kind since the last build started. */
		boolean shapeChanged = true;
		/** Whether a build is running on the worker. */
		boolean building;

		Live(DiffBeginPayload begin, long session) {
			this.begin = begin;
			this.session = session;
		}

		void apply(DiffUpdatePayload update) {
			int volume = Math.toIntExact(begin.box().volume());
			for (int index : update.cleared()) {
				if (index < 0 || index >= volume) {
					throw new IndexOutOfBoundsException("Box index " + index + " is outside " + begin.box());
				}
			}
			for (BlockChange change : update.changed().changes(begin.box())) {
				BlockChange old = changes.put(begin.box().index(change.pos().getX(), change.pos().getY(), change.pos().getZ()), change);
				shapeChanged |= old == null || old.kind() != change.kind();
			}
			for (int index : update.cleared()) {
				shapeChanged |= changes.remove(index) != null;
			}
			dirty = true;
		}

		/** The changes as they are now, in box order as {@link BuildDiff} keeps them. */
		BuildDiff snapshot() {
			int[] indices = changes.keySet().toIntArray();
			Arrays.sort(indices);
			List<BlockChange> list = new ArrayList<>(indices.length);
			for (int index : indices) {
				list.add(changes.get(index));
			}
			return new BuildDiff(begin.box(), list);
		}
	}
}
