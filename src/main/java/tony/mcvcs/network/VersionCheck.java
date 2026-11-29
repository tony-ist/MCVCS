package tony.mcvcs.network;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import tony.mcvcs.MCVCS;

/**
 * Keeps out a player whose client has a different version of the mod than the server. The client sends its version
 * on join in a {@link ModVersionPayload}; the server disconnects it on a mismatch. A client without the mod sends
 * nothing and may stay.
 */
public final class VersionCheck {
	private VersionCheck() {
	}

	/** Registers the payload type and the receiver; must run on both sides, so it belongs in the main entrypoint. */
	public static void register() {
		PayloadTypeRegistry.serverboundPlay().register(ModVersionPayload.TYPE, ModVersionPayload.STREAM_CODEC);
		ServerPlayNetworking.registerGlobalReceiver(ModVersionPayload.TYPE, (payload, context) -> {
			if (!payload.version().equals(version())) {
				MCVCS.LOGGER.info("Disconnecting {}: they have MCVCS {} but the server has {}",
					context.player().getGameProfile().name(), payload.version(), version());
				context.player().connection.disconnect(mismatch(version(), payload.version()));
			}
		});
	}

	/** The version of the mod on this side, e.g. {@code 1.2.0}. */
	public static String version() {
		return FabricLoader.getInstance().getModContainer(MCVCS.MOD_ID).orElseThrow().getMetadata().getVersion().getFriendlyString();
	}

	/**
	 * Why a client on {@code clientVersion} cannot join a server on {@code serverVersion}, or on a version too old to
	 * say which when {@code serverVersion} is {@code null}.
	 */
	public static MutableComponent mismatch(String serverVersion, String clientVersion) {
		if (serverVersion == null) {
			return Component.literal("This server has an older version of MCVCS than your " + clientVersion
				+ ". Install the server's version of MCVCS to join.");
		}
		return Component.literal("This server has MCVCS " + serverVersion + " but you have " + clientVersion
			+ ". Install MCVCS " + serverVersion + " to join.");
	}
}
