package tony.mcvcs.network;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import tony.mcvcs.MCVCS;
import tony.mcvcs.build.BoxSnapshot;

/**
 * What a player can see of some of the block entities of a preview: the text of a sign, the patterns of a banner. It
 * is what the game itself tells a client that loads the chunk, so it leaves out what is not seen, such as what a chest
 * holds.
 *
 * @param indices box index of each block
 * @param data    the data of each, by the same position
 */
public record VisibleData(int[] indices, List<CompoundTag> data) {
	/**
	 * Most data per payload, as the game counts it in memory, which is about what it takes to send. Well under the
	 * 1 MiB custom payload limit; a block with more than this on its own is previewed without its data.
	 */
	private static final int MAX_BYTES = 256 * 1024;

	static VisibleData read(FriendlyByteBuf buf) {
		int[] indices = buf.readVarIntArray();
		List<CompoundTag> data = new ArrayList<>();
		for (int i = 0; i < indices.length; i++) {
			CompoundTag tag = buf.readNbt();
			data.add(tag == null ? new CompoundTag() : tag);
		}
		return new VisibleData(indices, data);
	}

	void write(FriendlyByteBuf buf) {
		buf.writeVarIntArray(indices);
		data.forEach(buf::writeNbt);
	}

	/** Puts every block's data into {@code target} by its box index. */
	public void into(Int2ObjectMap<CompoundTag> target) {
		for (int i = 0; i < indices.length; i++) {
			target.put(indices[i], data.get(i));
		}
	}

	/** Hands what can be seen of the block entities of {@code snapshot} to {@code sink}, cut to fit a payload each; nothing if there is none. */
	static void slices(BoxSnapshot snapshot, HolderLookup.Provider registries, Consumer<VisibleData> sink) {
		IntArrayList indices = new IntArrayList();
		List<CompoundTag> data = new ArrayList<>();
		int bytes = 0;
		for (Int2ObjectMap.Entry<CompoundTag> entry : snapshot.blockEntities().int2ObjectEntrySet()) {
			CompoundTag visible = visible(snapshot.state(entry.getIntKey()), entry.getValue(), registries);
			int size = visible == null ? 0 : visible.sizeInBytes();
			if (visible == null || size > MAX_BYTES) {
				continue;
			}
			if (bytes + size > MAX_BYTES) {
				sink.accept(new VisibleData(indices.toIntArray(), List.copyOf(data)));
				indices.clear();
				data.clear();
				bytes = 0;
			}
			indices.add(entry.getIntKey());
			data.add(visible);
			bytes += size;
		}
		if (!indices.isEmpty()) {
			sink.accept(new VisibleData(indices.toIntArray(), List.copyOf(data)));
		}
	}

	/** What a client is told of a block entity of {@code state} saved as {@code saved}, or null if that is nothing. */
	private static @Nullable CompoundTag visible(BlockState state, CompoundTag saved, HolderLookup.Provider registries) {
		if (!(state.getBlock() instanceof EntityBlock block)) {
			return null;
		}
		try {
			BlockEntity blockEntity = block.newBlockEntity(BlockPos.ZERO, state);
			if (blockEntity == null) {
				return null;
			}
			blockEntity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, saved));
			CompoundTag visible = blockEntity.getUpdateTag(registries);
			return visible.isEmpty() ? null : visible;
		} catch (RuntimeException e) {
			// Some block, of a mod perhaps, that cannot be read outside a world: the preview does without its data.
			MCVCS.LOGGER.debug("Previewing {} without its data", state, e);
			return null;
		}
	}
}
