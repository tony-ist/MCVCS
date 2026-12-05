package tony.mcvcs.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import tony.mcvcs.MCVCS;

/**
 * Server to client: blocks of the highlighted diff that changed in the world since it was sent, see
 * {@link LiveDiffSender}.
 *
 * @param changed blocks that now differ from the compared version, replacing whatever the client had for them
 * @param cleared box indices of blocks that are the same as the compared version again
 */
public record DiffUpdatePayload(DiffChangesPayload changed, int[] cleared) implements CustomPacketPayload {
	public static final Type<DiffUpdatePayload> TYPE = new Type<>(MCVCS.id("diff_update"));
	public static final StreamCodec<FriendlyByteBuf, DiffUpdatePayload> STREAM_CODEC = CustomPacketPayload.codec(DiffUpdatePayload::write, DiffUpdatePayload::read);

	private static DiffUpdatePayload read(FriendlyByteBuf buf) {
		DiffChangesPayload changed = DiffChangesPayload.STREAM_CODEC.decode(buf);
		return new DiffUpdatePayload(changed, buf.readVarIntArray());
	}

	private void write(FriendlyByteBuf buf) {
		DiffChangesPayload.STREAM_CODEC.encode(buf, changed);
		buf.writeVarIntArray(cleared);
	}

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
