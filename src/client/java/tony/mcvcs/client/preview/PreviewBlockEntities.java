package tony.mcvcs.client.preview;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.MCVCS;
import tony.mcvcs.build.BuildBox;

/**
 * Makes the block entities of previewed blocks, such as signs with their text, for the game's own renderers to draw.
 * They know the level they are drawn in but are never added to it, so nothing ticks or finds them there.
 */
public final class PreviewBlockEntities {
	private PreviewBlockEntities() {
	}

	/**
	 * The block entity of {@code state} standing at {@code pos}, or null if such a block has none.
	 *
	 * @param data what can be seen of it, or null for one as it is when just placed
	 */
	public static @Nullable BlockEntity create(ClientLevel level, BlockPos pos, BlockState state, @Nullable CompoundTag data) {
		if (!(state.getBlock() instanceof EntityBlock block)) {
			return null;
		}
		BlockEntity blockEntity = block.newBlockEntity(pos, state);
		if (blockEntity == null) {
			return null;
		}
		blockEntity.setLevel(level);
		if (data != null) {
			blockEntity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
		}
		return blockEntity;
	}

	/**
	 * The block entities of all of {@code blocks}, which fill {@code box}, by box index. One that cannot be made is left
	 * out, so the rest of the preview still shows.
	 */
	static Int2ObjectMap<BlockEntity> createAll(ClientLevel level, BuildBox box, BlockState[] blocks, Int2ObjectMap<CompoundTag> data) {
		Int2ObjectMap<BlockEntity> blockEntities = new Int2ObjectOpenHashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
			int index = box.index(pos.getX(), pos.getY(), pos.getZ());
			BlockState state = blocks[index];
			if (!state.hasBlockEntity()) {
				continue;
			}
			try {
				BlockEntity blockEntity = create(level, pos.immutable(), state, data.get(index));
				if (blockEntity != null) {
					blockEntities.put(index, blockEntity);
				}
			} catch (RuntimeException e) {
				MCVCS.LOGGER.warn("Failed to preview {}", state, e);
			}
		}
		return blockEntities;
	}
}
