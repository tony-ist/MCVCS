package tony.mcvcs.network;

import java.util.ArrayList;
import java.util.List;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.MCVCS;

/**
 * Runs the commands the overlay, its windows and the mod's keys send in an {@link OverlayCommandPayload}. Each runs
 * through the dispatcher as the player, so it is checked and behaves exactly as if typed, but its replies are
 * collected instead of going to chat and sent back in an {@link OverlayCommandResultPayload}, where the client decides
 * what to show. A command can also word a reply differently for the overlay, see {@link #fromOverlay}.
 */
public final class OverlayCommands {
	/** The player whose overlay command is running right now, on the server thread, or null. */
	private static @Nullable ServerPlayer running;

	private OverlayCommands() {
	}

	/** Registers the payload types and the receiver; must run on both sides, so it belongs in the main entrypoint. */
	public static void register() {
		PayloadTypeRegistry.serverboundPlay().register(OverlayCommandPayload.TYPE, OverlayCommandPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(OverlayCommandResultPayload.TYPE, OverlayCommandResultPayload.STREAM_CODEC);
		ServerPlayNetworking.registerGlobalReceiver(OverlayCommandPayload.TYPE, (payload, context) -> run(context.player(), payload));
	}

	/** Whether {@code source} is running a command the player's overlay sent rather than one they typed. */
	public static boolean fromOverlay(CommandSourceStack source) {
		return running != null && source.getPlayer() == running;
	}

	private static void run(ServerPlayer player, OverlayCommandPayload payload) {
		String command = Commands.trimOptionalPrefix(payload.command());
		if (!ChatButtons.ALLOWED_ROOTS.contains(ChatButtons.root(command))) {
			MCVCS.LOGGER.warn("{} sent an overlay command that is not ours: {}", player.getGameProfile().name(), command);
			return;
		}
		Replies replies = new Replies(player);
		boolean[] success = {false};
		// Our commands answer 0 when they refuse; an exception or a command that was not understood never gets here.
		CommandSourceStack source = player.createCommandSourceStack().withSource(replies)
			.withCallback((succeeded, result) -> success[0] = succeeded && result > 0);
		running = player;
		try {
			player.level().getServer().getCommands().performPrefixedCommand(source, command);
		} finally {
			running = null;
		}
		ServerPlayNetworking.send(player, new OverlayCommandResultPayload(payload.id(), success[0], replies.close()));
	}

	/**
	 * Collects the replies to one overlay command. Otherwise answers like the player, so game rules such as
	 * {@code sendCommandFeedback} still apply. A reply that comes after the answer went out goes to chat.
	 */
	private static final class Replies implements CommandSource {
		private final ServerPlayer player;
		private @Nullable List<Component> collected = new ArrayList<>();

		Replies(ServerPlayer player) {
			this.player = player;
		}

		@Override
		public void sendSystemMessage(Component message) {
			if (collected != null) {
				collected.add(message);
			} else {
				player.sendSystemMessage(message);
			}
		}

		@Override
		public boolean acceptsSuccess() {
			return player.commandSource().acceptsSuccess();
		}

		@Override
		public boolean acceptsFailure() {
			return player.commandSource().acceptsFailure();
		}

		@Override
		public boolean shouldInformAdmins() {
			return player.commandSource().shouldInformAdmins();
		}

		/** Every reply so far; later ones go straight to chat. */
		List<Component> close() {
			List<Component> replies = collected == null ? List.of() : collected;
			collected = null;
			return replies;
		}
	}
}
