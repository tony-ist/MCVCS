package tony.mcvcs.client.place;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.network.UndoPayload;

/**
 * What {@code /vcs undo} would take back for this player, as the server last said, see {@link UndoPayload}, so the
 * builds overlay can offer it.
 */
public final class ClientUndo {
	private static volatile UndoPayload last = UndoPayload.NONE;

	private ClientUndo() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(UndoPayload.TYPE, (payload, context) -> last = payload);
		// The server forgets it when the player leaves.
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> last = UndoPayload.NONE);
	}

	/**
	 * What undo would take back, or null if nothing. A placed or saved copy that was since loaded or removed counts as
	 * nothing, since the server would refuse it; it only finds out when asked.
	 */
	public static @Nullable UndoPayload available() {
		UndoPayload undo = last;
		if (!undo.available()) {
			return null;
		}
		if (!undo.paste() && ClientPlacements.all().stream().noneMatch(placement ->
			placement.build().equals(undo.build()) && placement.placement().equals(undo.copy()) && placement.head() == undo.version())) {
			return null;
		}
		return undo;
	}
}
