package tony.mcvcs.build;

import java.util.Arrays;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Every block inside a build's box at one moment, in {@link BuildBox} order: the world as it is now, or a version as
 * it was saved. Two snapshots of the same box can be compared block for block, see {@link tony.mcvcs.diff.BuildDiff},
 * or streamed to a client, see {@link tony.mcvcs.network.PreviewSender}.
 * <p>
 * Besides its state, a block with a block entity contributes that entity's saved data: the contents of a container,
 * the text of a sign, the timers of a furnace. The data is kept as the block entity saves it minus its id and
 * position, which the snapshot already knows, so what the world reports and what a schematic holds compare equal
 * when nothing changed. Neither array nor map may be modified after construction.
 *
 * @param box           the box the blocks fill
 * @param blocks        one state per block of the box, indexed by {@link BuildBox#index}
 * @param blockEntities the data of every block entity in the box that has any, by the same index
 */
public record BoxSnapshot(BuildBox box, BlockState[] blocks, Int2ObjectMap<CompoundTag> blockEntities) {
	/** Keys of a saved block entity that say what and where it is rather than what it holds. */
	private static final Set<String> METADATA_KEYS = Set.of("id", "x", "y", "z");

	public BoxSnapshot {
		if (blocks.length != box.volume()) {
			throw new IllegalArgumentException("Expected " + box.volume() + " blocks for " + box + " but got " + blocks.length);
		}
		blockEntities = Int2ObjectMaps.unmodifiable(blockEntities);
	}

	/** The blocks currently inside {@code box} in {@code level}. On the server this loads any chunk the box touches. */
	public static BoxSnapshot ofLevel(BuildBox box, Level level) {
		BlockState[] blocks = new BlockState[Math.toIntExact(box.volume())];
		Int2ObjectMap<CompoundTag> blockEntities = new Int2ObjectOpenHashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
			int index = box.index(pos.getX(), pos.getY(), pos.getZ());
			blocks[index] = level.getBlockState(pos);
			BlockEntity blockEntity = level.getBlockEntity(pos);
			if (blockEntity != null) {
				put(blockEntities, index, blockEntity.saveWithoutMetadata(level.registryAccess()));
			}
		}
		return new BoxSnapshot(box, blocks, blockEntities);
	}

	/**
	 * The blocks of {@code schematic}, a version, turned {@code orientation} and laid inside {@code box} over the world
	 * box {@code covered}, with air everywhere else in the box. A version smaller than the box it is looked at through,
	 * such as one saved before {@code /vcs fit} grew the box, sits where the placement puts it and the rest of the box
	 * counts as air.
	 * <p>
	 * A schematic carries the world coordinates it was copied from, but they are the ones of the placement it was
	 * committed from and mean nothing at another one, so the position comes from {@code covered} instead, see
	 * {@link BuildPlacement#boxOf}; only the shape of the schematic's box is used. It is always saved unturned, so
	 * {@code orientation} is the one of the placement it is looked at through, see {@link BuildPlacement#orientation}.
	 *
	 * @param covered where in {@code box} the version's blocks go, which must be inside it and the size of the
	 *                schematic's box once turned
	 * @throws IllegalArgumentException if {@code covered} is not inside the box or not the turned schematic's size
	 */
	public static BoxSnapshot ofSchematic(BuildBox box, Schematic schematic, BuildBox covered, Orientation orientation) {
		if (!box.contains(covered)) {
			throw new IllegalArgumentException("Version covers " + covered + ", which is not inside the box " + box);
		}
		BoxSnapshot placed = schematic.blocks().oriented(orientation, covered);
		// The version covers the box exactly, so it can be taken as it is.
		if (box.equals(covered)) {
			return placed;
		}

		BlockState[] blocks = new BlockState[Math.toIntExact(box.volume())];
		Arrays.fill(blocks, Blocks.AIR.defaultBlockState());
		Int2ObjectMap<CompoundTag> blockEntities = new Int2ObjectOpenHashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(covered.min(), covered.max())) {
			int index = box.index(pos.getX(), pos.getY(), pos.getZ());
			int placedIndex = covered.index(pos.getX(), pos.getY(), pos.getZ());
			blocks[index] = placed.state(placedIndex);
			CompoundTag data = placed.data(placedIndex);
			if (data != null) {
				blockEntities.put(index, data);
			}
		}
		return new BoxSnapshot(box, blocks, blockEntities);
	}

	/**
	 * These blocks turned {@code orientation} and laid in {@code target}, which must be the size of this box once
	 * turned: each block goes where the turn takes it, and is itself turned, so stairs and rails face the new way. Block
	 * entity data goes along unchanged, as it does when the game places a turned structure. This very snapshot when
	 * nothing is turned and the box stays where it is.
	 *
	 * @throws IllegalArgumentException if {@code target} is not the size of this box turned
	 */
	public BoxSnapshot oriented(Orientation orientation, BuildBox target) {
		BuildBox local = new BuildBox(BlockPos.ZERO, new BlockPos(box.sizeX() - 1, box.sizeY() - 1, box.sizeZ() - 1));
		BuildBox turned = orientation.apply(local);
		if (turned.sizeX() != target.sizeX() || turned.sizeY() != target.sizeY() || turned.sizeZ() != target.sizeZ()) {
			throw new IllegalArgumentException("Schematic is " + turned.sizeX() + "x" + turned.sizeY() + "x" + turned.sizeZ()
				+ " but is placed over " + target.sizeX() + "x" + target.sizeY() + "x" + target.sizeZ());
		}
		if (orientation.isNone() && target.equals(box)) {
			return this;
		}

		// A turned block lands where its turned position is, measured from the corner the turned box starts at.
		BlockPos shift = target.min().subtract(turned.min());
		BlockState[] turnedBlocks = new BlockState[blocks.length];
		Int2ObjectMap<CompoundTag> turnedEntities = new Int2ObjectOpenHashMap<>();
		// Turning a state means looking up its neighbours in the block's state table, and a build has few kinds of block.
		Reference2ObjectOpenHashMap<BlockState, BlockState> states = new Reference2ObjectOpenHashMap<>();
		for (int index = 0; index < blocks.length; index++) {
			BlockPos pos = orientation.apply(box.pos(index).subtract(box.min())).offset(shift);
			int turnedIndex = target.index(pos.getX(), pos.getY(), pos.getZ());
			turnedBlocks[turnedIndex] = states.computeIfAbsent(blocks[index], (BlockState state) -> orientation.apply(state));
			CompoundTag data = blockEntities.get(index);
			if (data != null) {
				turnedEntities.put(turnedIndex, data);
			}
		}
		return new BoxSnapshot(target, turnedBlocks, turnedEntities);
	}

	/** Records {@code data} for the block at {@code index} unless nothing is left of it once normalised. */
	private static void put(Int2ObjectMap<CompoundTag> blockEntities, int index, CompoundTag data) {
		CompoundTag normalised = normalise(data);
		if (normalised != null) {
			blockEntities.put(index, normalised);
		}
	}

	/**
	 * {@code data} without the keys that identify or locate the block entity, or null if that leaves nothing, so
	 * a block entity with no data of its own is the same as none. {@code data} itself is left alone.
	 */
	public static @Nullable CompoundTag normalise(CompoundTag data) {
		CompoundTag normalised = data.copy();
		for (String key : METADATA_KEYS) {
			normalised.remove(key);
		}
		return normalised.isEmpty() ? null : normalised;
	}

	/** The block at box index {@code index}. */
	public BlockState state(int index) {
		return blocks[index];
	}

	/** The block at world position {@code pos}, which must be inside the box. */
	public BlockState stateAt(BlockPos pos) {
		return blocks[box.index(pos.getX(), pos.getY(), pos.getZ())];
	}

	/** The block entity data of the block at box index {@code index}, or null if it has none. */
	public @Nullable CompoundTag data(int index) {
		return blockEntities.get(index);
	}

	/** The block entity data of the block at world position {@code pos}, which must be inside the box, or null if it has none. */
	public @Nullable CompoundTag dataAt(BlockPos pos) {
		return data(box.index(pos.getX(), pos.getY(), pos.getZ()));
	}

	/** Number of blocks in the snapshot, the box's volume. */
	public int size() {
		return blocks.length;
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof BoxSnapshot snapshot && box.equals(snapshot.box) && Arrays.equals(blocks, snapshot.blocks) && blockEntities.equals(snapshot.blockEntities);
	}

	@Override
	public int hashCode() {
		return 31 * (31 * box.hashCode() + Arrays.hashCode(blocks)) + blockEntities.hashCode();
	}

	@Override
	public String toString() {
		return "BoxSnapshot[box=" + box + ", blocks=" + blocks.length + ", blockEntities=" + blockEntities.size() + "]";
	}
}
