package tony.mcvcs.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import io.netty.buffer.ByteBuf;
import tony.mcvcs.MCVCS;
import tony.mcvcs.build.Orientation;

/**
 * Client to server: the player turned or mirrored the copy {@code /vcs place} is about to put down, which now faces
 * {@code orientation} and starts at {@code min}. Turning a copy that is not square changes the size of its box, so it
 * shifts its corner too, which is why both come together. The client has already drawn it so; the server only
 * remembers how {@code /vcs confirmPlace} will place it.
 * <p>
 * Both are absolute, like {@link PlacePreviewMovePayload}, which goes on carrying plain moves, so a client that
 * cannot turn copies still moves them on a server that can. The server works the box out from the version's own
 * size and the orientation; a client cannot ask for a box of its own making.
 */
public record PlacePreviewTurnPayload(BlockPos min, Orientation orientation) implements CustomPacketPayload {
	public static final Type<PlacePreviewTurnPayload> TYPE = new Type<>(MCVCS.id("place_preview_turn"));
	public static final StreamCodec<ByteBuf, PlacePreviewTurnPayload> STREAM_CODEC = StreamCodec.composite(
		BlockPos.STREAM_CODEC, PlacePreviewTurnPayload::min,
		Orientation.STREAM_CODEC, PlacePreviewTurnPayload::orientation,
		PlacePreviewTurnPayload::new
	);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
