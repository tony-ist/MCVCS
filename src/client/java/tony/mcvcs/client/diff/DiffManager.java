package tony.mcvcs.client.diff;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

import tony.mcvcs.MCVCS;
import tony.mcvcs.diff.BlockChange;
import tony.mcvcs.diff.BuildDiff;
import tony.mcvcs.network.DiffBeginPayload;
import tony.mcvcs.network.DiffChangesPayload;
import tony.mcvcs.network.DiffClearPayload;
import org.jspecify.annotations.Nullable;

/**
 * Client side of the diff protocol. Holds the diff the server last sent so {@link DiffHighlightRenderer} can draw
 * it. Nothing in the world or its rendering is touched.
 * <p>
 * Packets and events are handled on the client thread, which is the render thread; a diff's shell is built on a
 * worker thread and the diff published through {@link #active} only once it is done.
 */
public final class DiffManager {
	/** The diff currently highlighted, or null for none. */
	private static volatile @Nullable ClientDiff active;
	/** The diff whose slices are still arriving; null between diffs. */
	private static @Nullable Pending pending;
	/** Bumped by every new diff and every clear, so the shell of a diff no longer wanted is never made active. */
	private static int generation;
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
		ClientPlayNetworking.registerGlobalReceiver(DiffClearPayload.TYPE, (payload, context) -> clear());
		// A diff belongs to the world it was requested in, so leaving that world drops it.
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear());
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

	private static void begin(DiffBeginPayload payload) {
		// Whatever diff was still being built is replaced by this one.
		generation++;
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

	/**
	 * Builds the shell of {@code target} on {@link #WORKER}, as for a big diff it takes a while, and makes it the
	 * active diff once it is done, unless another diff or a clear came in meanwhile. The diff highlighted until then
	 * stays highlighted.
	 */
	private static void publish(Pending target) {
		int started = generation;
		Minecraft client = Minecraft.getInstance();
		work(() -> {
			ClientDiff diff;
			try {
				diff = target.build();
			} catch (RuntimeException e) {
				MCVCS.LOGGER.error("Failed to highlight the diff of '{}' v{}", target.begin.name(), target.begin.version(), e);
				return;
			}
			client.execute(() -> {
				if (generation == started) {
					active = diff;
				}
			});
		});
	}

	private static void clear() {
		generation++;
		pending = null;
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

		ClientDiff build() {
			return new ClientDiff(begin.name(), begin.version(), begin.dimension(), new BuildDiff(begin.box(), changes));
		}
	}
}
