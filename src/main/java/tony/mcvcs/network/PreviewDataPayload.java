package tony.mcvcs.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import tony.mcvcs.MCVCS;

/**
 * Server to client, between a {@link PreviewBeginPayload} or {@link PlacePreviewBeginPayload} and its
 * {@link PreviewBlocksPayload}s: what can be seen of some of the preview's block entities, such as the text of its
 * signs. Not sent to a client too old to know it.
 *
 * @param data the data by {@link tony.mcvcs.build.BuildBox} index
 */
public record PreviewDataPayload(VisibleData data) implements CustomPacketPayload {
	public static final Type<PreviewDataPayload> TYPE = new Type<>(MCVCS.id("preview_data"));
	public static final StreamCodec<FriendlyByteBuf, PreviewDataPayload> STREAM_CODEC = CustomPacketPayload.codec(
		(payload, buf) -> payload.data.write(buf), buf -> new PreviewDataPayload(VisibleData.read(buf)));

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
