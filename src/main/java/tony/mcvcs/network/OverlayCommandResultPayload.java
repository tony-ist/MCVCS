package tony.mcvcs.network;

import java.util.List;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import tony.mcvcs.MCVCS;

/**
 * Server to client, in answer to an {@link OverlayCommandPayload}: how the command went and every reply it gave, which
 * typing it would have put in chat. The client decides what to show.
 *
 * @param id       the id of the command this answers
 * @param success  whether the command did what it was asked; false when it was refused, failed or was not understood
 * @param messages the replies in order, failures already in red
 */
public record OverlayCommandResultPayload(int id, boolean success, List<Component> messages) implements CustomPacketPayload {
	public static final Type<OverlayCommandResultPayload> TYPE = new Type<>(MCVCS.id("overlay_command_result"));
	public static final StreamCodec<RegistryFriendlyByteBuf, OverlayCommandResultPayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.VAR_INT, OverlayCommandResultPayload::id,
		ByteBufCodecs.BOOL, OverlayCommandResultPayload::success,
		ComponentSerialization.TRUSTED_STREAM_CODEC.apply(ByteBufCodecs.list()), OverlayCommandResultPayload::messages,
		OverlayCommandResultPayload::new
	);

	public OverlayCommandResultPayload {
		messages = List.copyOf(messages);
	}

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
