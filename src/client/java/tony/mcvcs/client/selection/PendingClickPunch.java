package tony.mcvcs.client.selection;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.minecraft.world.InteractionResult;

import tony.mcvcs.command.PendingClick;

/**
 * Keeps the client from breaking the block whose punch the server is waiting for, see {@link PendingClick}. In creative
 * the client breaks what it punches at once and the server then puts it back, but not what a block entity held: the
 * text of a sign, punched or merely attached to the punched block, would be gone until the chunk is loaded again.
 * Instead the punch is only sent to the server.
 * <p>
 * One press of the button is one punch: holding it down does nothing more, or it would go on to break the block, or
 * pick it as the second corner of a box too, see {@link #holding}.
 */
public final class PendingClickPunch {
	/** Whether the attack button went down on a punch sent here and has not been let go since. */
	private static boolean held;

	private PendingClickPunch() {
	}

	public static void register() {
		// The same phase the server takes the punch in, so other mods' tools go first here too.
		AttackBlockCallback.EVENT.register(PendingClick.PHASE, (player, level, hand, pos, direction) -> {
			// In singleplayer the server's own punches come through here as well.
			if (!level.isClientSide() || !PendingClickHighlight.armed()) {
				return InteractionResult.PASS;
			}
			held = true;
			// Fabric sends the punch to the server on a success, and skips what the client would do to the block.
			return InteractionResult.SUCCESS;
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> held = false);
	}

	/**
	 * Whether the attack button is still held from a punch sent here, so holding it must not punch again.
	 * {@code down} is whether the button is held this tick; letting go ends it.
	 */
	public static boolean holding(boolean down) {
		if (!down) {
			held = false;
		}
		return held;
	}
}
