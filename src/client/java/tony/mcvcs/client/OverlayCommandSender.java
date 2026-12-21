package tony.mcvcs.client;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import tony.mcvcs.network.OverlayCommandPayload;
import tony.mcvcs.network.OverlayCommandResultPayload;
import tony.mcvcs.network.OverlayCommands;

/**
 * Runs the {@code /vcs} commands behind the overlay, its windows and the mod's keys. The server runs each as if typed,
 * see {@link OverlayCommands}, but sends its replies back here instead of to chat, so the caller decides what the
 * player sees. All calls are on the client thread.
 */
public final class OverlayCommandSender {
	/** What to do with the answer to each command still waiting for one, by id. */
	private static final Map<Integer, Consumer<OverlayCommandResultPayload>> PENDING = new HashMap<>();
	private static int lastId;

	private OverlayCommandSender() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(OverlayCommandResultPayload.TYPE, (payload, context) -> {
			Consumer<OverlayCommandResultPayload> onResult = PENDING.remove(payload.id());
			if (onResult == null) {
				onResult = OverlayCommandSender::showInChat;
			}
			onResult.accept(payload);
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> PENDING.clear());
	}

	/** Runs {@code command}, given without its leading slash, and shows its replies in chat as typing it would. */
	public static void run(String command) {
		run(command, OverlayCommandSender::showInChat);
	}

	/**
	 * Runs {@code command}, given without its leading slash, and hands how it went to {@code onResult} instead of
	 * showing anything; pass {@link #showInChat} on from there for the replies to still go to chat.
	 */
	public static void run(String command, Consumer<OverlayCommandResultPayload> onResult) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) {
			return;
		}
		if (!ClientPlayNetworking.canSend(OverlayCommandPayload.TYPE)) {
			// A server without the mod: typed instead, so the player at least sees what the server says.
			player.connection.sendCommand(command);
			return;
		}
		int id = ++lastId;
		PENDING.put(id, onResult);
		ClientPlayNetworking.send(new OverlayCommandPayload(id, command));
	}

	/** Puts every reply in chat, exactly as if the server had sent it there. */
	public static void showInChat(OverlayCommandResultPayload result) {
		Minecraft client = Minecraft.getInstance();
		for (Component message : result.messages()) {
			client.gui.chatListener().handleSystemMessage(message, true);
		}
	}
}
