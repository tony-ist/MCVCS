package tony.mcvcs.network;

import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import io.netty.buffer.ByteBuf;
import tony.mcvcs.MCVCS;

/**
 * Server to client: what {@code /vcs undo} would take back for this player, so the builds overlay can offer it. Sent
 * whenever that changes.
 *
 * @param build   the build that was placed, pasted or saved, or "" when there is nothing to undo
 * @param copy    the name of the copy that was placed or saved, or "" for a paste, which makes none
 * @param version the version the copy was placed at or saved as; undo is refused once the copy holds another one
 * @param save    whether it is a save that would be taken back, rather than a place or paste
 */
public record UndoPayload(String build, String copy, int version, boolean save) implements CustomPacketPayload {
	public static final Type<UndoPayload> TYPE = new Type<>(MCVCS.id("undo"));
	public static final StreamCodec<ByteBuf, UndoPayload> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.STRING_UTF8, UndoPayload::build,
		ByteBufCodecs.STRING_UTF8, UndoPayload::copy,
		ByteBufCodecs.VAR_INT, UndoPayload::version,
		ByteBufCodecs.BOOL, UndoPayload::save,
		UndoPayload::new
	);
	/** Nothing to undo. */
	public static final UndoPayload NONE = new UndoPayload("", "", 0, false);

	public boolean available() {
		return !build.isEmpty();
	}

	public boolean paste() {
		return copy.isEmpty();
	}

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
