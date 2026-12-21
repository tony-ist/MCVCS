package tony.mcvcs.client.preview;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import org.jspecify.annotations.Nullable;

import tony.mcvcs.build.BuildBox;
import tony.mcvcs.build.ClientPlacement;

/**
 * A fully received preview: the build version's blocks, indexed in {@link BuildBox} order.
 * <p>
 * Immutable, so the section compile threads can read it without locking. {@code blocks} and {@code blockEntities} must
 * not be modified after construction.
 *
 * @param blockEntities what draws the signs, chests and the like among the blocks, by the same index, see
 *                      {@link PreviewBlockEntities}
 */
public record ClientPreview(String name, int version, ResourceKey<Level> dimension, BuildBox box, BlockState[] blocks,
							Int2ObjectMap<BlockEntity> blockEntities) {
	/** Whether {@code pos} in the dimension {@code dimension} is drawn from the preview instead of the real world. */
	public boolean covers(ResourceKey<Level> dimension, BlockPos pos) {
		return box.contains(pos) && this.dimension.equals(dimension);
	}

	/** Whether this is a preview of some version at {@code placement}, which its {@link ClientPlacement#label label} names. */
	public boolean isOf(ClientPlacement placement) {
		return name.equals(placement.label()) && dimension.equals(placement.dimension());
	}

	/** Block to draw at {@code pos}, which must be {@linkplain #covers covered}. */
	public BlockState stateAt(BlockPos pos) {
		return stateAt(pos.getX(), pos.getY(), pos.getZ());
	}

	/** {@link #stateAt(BlockPos)} by coordinates. */
	public BlockState stateAt(int x, int y, int z) {
		return blocks[box.index(x, y, z)];
	}

	/** Block entity to draw at {@code pos}, which must be {@linkplain #covers covered}, or null if its block has none. */
	public @Nullable BlockEntity blockEntityAt(BlockPos pos) {
		return blockEntityAt(pos.getX(), pos.getY(), pos.getZ());
	}

	/** {@link #blockEntityAt(BlockPos)} by coordinates. */
	public @Nullable BlockEntity blockEntityAt(int x, int y, int z) {
		return blockEntities.get(box.index(x, y, z));
	}
}
