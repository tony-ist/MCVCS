package tony.mcvcs.build;

import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;

import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;

/**
 * The blocks the builds overlay previews a version with: the version itself when it is small, or a coarser grid of it
 * when it is big. A preview is a few dozen pixels across, so a build hundreds of blocks long gets less than a pixel
 * per block and loses nothing to being sampled; what it gains is a mesh and a download a fraction of the size.
 * <p>
 * A version whose longest side is over {@link #MAX_SIDE} blocks is cut into cubes of {@link #scaleFor scale} blocks a
 * side, and each cube becomes one block of the grid. The grid starts at {@code (0, 0, 0)}; its blocks are
 * {@code scale} times as big as the version's, and the cubes along its far edges may reach past the version, where
 * there is only air.
 */
public final class PreviewGrid {
	/** Longest side, in blocks, a preview grid may have. */
	public static final int MAX_SIDE = 128;

	private PreviewGrid() {
	}

	/** How many blocks of a version of extent {@code extent} each block of its preview grid stands for along each side. */
	public static int scaleFor(BuildBox extent) {
		int longest = Math.max(extent.sizeX(), Math.max(extent.sizeY(), extent.sizeZ()));
		return Math.max(1, ceilDiv(longest, MAX_SIDE));
	}

	/** The grid a version of extent {@code extent} is previewed with at {@code scale}, from {@code (0, 0, 0)}. */
	public static BuildBox grid(BuildBox extent, int scale) {
		return new BuildBox(BlockPos.ZERO, new BlockPos(
			ceilDiv(extent.sizeX(), scale) - 1, ceilDiv(extent.sizeY(), scale) - 1, ceilDiv(extent.sizeZ(), scale) - 1));
	}

	/**
	 * The blocks of {@code schematic}, a version of extent {@code extent}, sampled onto its {@link #grid} at
	 * {@code scale}. Each block of the grid takes a block of its cube that would be drawn, preferring one that fills
	 * its whole space, so a wall stays a wall however thin and redstone dust running over a floor does not hide it.
	 * A cube with nothing to draw in it is air. Block entity data, such as the text of a sign, is kept at scale 1 and
	 * left out of a coarser grid, where it would be too small to make out.
	 *
	 * @throws IllegalArgumentException if the schematic is not the size of {@code extent}
	 */
	public static BoxSnapshot sample(Schematic schematic, BuildBox extent, int scale) {
		return sample(schematic.blocks(), extent, scale);
	}

	/**
	 * The blocks of {@code saved}, which is the size of {@code extent}, sampled onto its {@link #grid} at {@code scale}
	 * the same way as {@link #sample(Schematic, BuildBox, int)}; used for blocks not yet committed as well.
	 *
	 * @throws IllegalArgumentException if the snapshot is not the size of {@code extent}
	 */
	public static BoxSnapshot sample(BoxSnapshot saved, BuildBox extent, int scale) {
		return sample(saved, extent, scale, () -> false);
	}

	/**
	 * {@link #sample(BoxSnapshot, BuildBox, int)}, given up as soon as {@code cancelled} says so, which it is asked
	 * once for every slice of the grid across X.
	 *
	 * @throws CancellationException if it was given up
	 */
	public static BoxSnapshot sample(BoxSnapshot saved, BuildBox extent, int scale, BooleanSupplier cancelled) {
		BuildBox region = saved.box();
		if (region.sizeX() != extent.sizeX() || region.sizeY() != extent.sizeY() || region.sizeZ() != extent.sizeZ()) {
			throw new IllegalArgumentException("Blocks are " + region.sizeX() + "x" + region.sizeY() + "x" + region.sizeZ()
				+ " but the version is " + extent.sizeX() + "x" + extent.sizeY() + "x" + extent.sizeZ());
		}

		BuildBox grid = grid(extent, scale);
		BlockState[] blocks = new BlockState[Math.toIntExact(grid.volume())];
		BlockPos min = region.min();

		for (int gx = 0; gx < grid.sizeX(); gx++) {
			if (cancelled.getAsBoolean()) {
				throw new CancellationException();
			}
			for (int gy = 0; gy < grid.sizeY(); gy++) {
				for (int gz = 0; gz < grid.sizeZ(); gz++) {
					BlockState chosen = Blocks.AIR.defaultBlockState();
					cube:
					for (int dx = 0; dx < scale; dx++) {
						int x = gx * scale + dx;
						if (x >= extent.sizeX()) {
							break;
						}
						for (int dy = 0; dy < scale; dy++) {
							int y = gy * scale + dy;
							if (y >= extent.sizeY()) {
								break;
							}
							for (int dz = 0; dz < scale; dz++) {
								int z = gz * scale + dz;
								if (z >= extent.sizeZ()) {
									break;
								}
								BlockState state = saved.state(region.index(min.getX() + x, min.getY() + y, min.getZ() + z));
								// A version small enough to go whole keeps every block as it is.
								if (scale == 1 || state.isSolidRender()) {
									chosen = state;
									break cube;
								}
								if (chosen.isAir() && state.getRenderShape() == RenderShape.MODEL) {
									chosen = state;
								}
							}
						}
					}
					blocks[grid.index(gx, gy, gz)] = chosen;
				}
			}
		}
		// At scale 1 the grid is the size of the region, so a block has the same index in both.
		return new BoxSnapshot(grid, blocks, scale == 1 ? saved.blockEntities() : Int2ObjectMaps.emptyMap());
	}

	private static int ceilDiv(int value, int divisor) {
		return (value + divisor - 1) / divisor;
	}
}
