package tony.mcvcs.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import tony.mcvcs.MCVCS;

/**
 * Server to client, between a {@link ThumbnailBeginPayload} and its {@link ThumbnailBlocksPayload}s: what can be seen
 * of some of the version's block entities, such as the text of its signs. Not sent to a client too old to know it, nor
 * for a version sent as a coarser grid, see {@link tony.mcvcs.build.PreviewGrid}.
 *
 * @param build   the build's name
 * @param version the version the blocks are of
 * @param data    the data by {@link tony.mcvcs.build.BuildBox} index
 */
public record ThumbnailDataPayload(String build, int version, VisibleData data) implements CustomPacketPayload {
	public static final Type<ThumbnailDataPayload> TYPE = new Type<>(MCVCS.id("thumbnail_data"));
	public static final StreamCodec<FriendlyByteBuf, ThumbnailDataPayload> STREAM_CODEC = CustomPacketPayload.codec(ThumbnailDataPayload::write, ThumbnailDataPayload::read);

	private static ThumbnailDataPayload read(FriendlyByteBuf buf) {
		return new ThumbnailDataPayload(buf.readUtf(), buf.readVarInt(), VisibleData.read(buf));
	}

	private void write(FriendlyByteBuf buf) {
		buf.writeUtf(build);
		buf.writeVarInt(version);
		data.write(buf);
	}

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
