package tony.mcvcs.network;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import io.netty.buffer.ByteBuf;
import tony.mcvcs.MCVCS;

/**
 * Client to server: whether the player wants highlighted changes kept up to date as blocks change, see
 * {@link LiveDiffSender}. Sent on join and whenever the setting changes.
 */
public record DiffLivePayload(boolean enabled) implements CustomPacketPayload {
	public static final Type<DiffLivePayload> TYPE = new Type<>(MCVCS.id("diff_live"));
	public static final StreamCodec<ByteBuf, DiffLivePayload> STREAM_CODEC = ByteBufCodecs.BOOL.map(DiffLivePayload::new, DiffLivePayload::enabled);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
