package tony.mcvcs.network;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import io.netty.buffer.ByteBuf;
import tony.mcvcs.MCVCS;

/**
 * Client to server: a {@code /vcs} command the overlay, one of its windows or one of the mod's keys runs for the
 * player, see {@link OverlayCommands}. Answered with an {@link OverlayCommandResultPayload} carrying the same id.
 *
 * @param id      chosen by the client to match the answer to the command
 * @param command the command, without its leading slash
 */
public record OverlayCommandPayload(int id, String command) implements CustomPacketPayload {
	public static final Type<OverlayCommandPayload> TYPE = new Type<>(MCVCS.id("overlay_command"));
	public static final StreamCodec<ByteBuf, OverlayCommandPayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.VAR_INT, OverlayCommandPayload::id,
		ByteBufCodecs.STRING_UTF8, OverlayCommandPayload::command,
		OverlayCommandPayload::new
	);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
