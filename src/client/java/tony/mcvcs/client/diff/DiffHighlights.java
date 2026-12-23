package tony.mcvcs.client.diff;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import tony.mcvcs.diff.BlockChange;
import tony.mcvcs.diff.BuildDiff;
import tony.mcvcs.diff.ChangeKind;
import org.jspecify.annotations.Nullable;

/**
 * Turns the changed blocks of a {@link BuildDiff} into the outer shell of each region of blocks changed the same way,
 * so a wall of changes reads as one tinted surface with a clean outline instead of a cage of per-box wireframes.
 * <p>
 * Faces: a block face is part of the shell when the block next to it is not changed the same way; faces sharing a plane
 * are greedily merged into rectangles, so their fills never overlap. Edges: only where the shell turns a corner, convex
 * or concave, merged into straight lines; edges between two faces lying flat in the same plane are left out.
 * <p>
 * Everything is pushed {@link #OUTSET} out of the blocks along the face normals, so it does not z-fight with the
 * blocks themselves. Deterministic. Built again for every live update that changes it, so the work follows the number of
 * changed blocks, not the volume of the box: all that grows with the space between them is a byte per block to clear.
 */
public final class DiffHighlights {
	/** How far faces and edges sit outside the blocks they cover. */
	public static final double OUTSET = 0.01;

	private DiffHighlights() {
	}

	/** A rectangle of the shell, corners in drawing order. */
	public record Face(Vec3 a, Vec3 b, Vec3 c, Vec3 d, ChangeKind kind) {
	}

	/** A straight edge of the shell. */
	public record Edge(Vec3 start, Vec3 end, ChangeKind kind) {
	}

	/** The shell of every region of changes in a diff. */
	public record Shell(List<Face> faces, List<Edge> edges) {
		public static final Shell EMPTY = new Shell(List.of(), List.of());
	}

	/** Every kind of change by the number {@link Grid#kinds} holds it as, which leaves 0 for unchanged blocks. */
	private static final @Nullable ChangeKind[] KINDS = kinds();
	/** Bits a coordinate takes in the key of a line, see {@link #lineKey}. */
	private static final int COORDINATE_BITS = 27;

	private static @Nullable ChangeKind[] kinds() {
		ChangeKind[] values = ChangeKind.values();
		@Nullable ChangeKind[] kinds = new ChangeKind[values.length + 1];
		System.arraycopy(values, 0, kinds, 1, values.length);
		return kinds;
	}

	/**
	 * The changed blocks of a diff, in the smallest box around them with a layer of unchanged blocks on every side, so a
	 * neighbour can be looked up without checking for the edge. Arrays of three are by axis: x, y, z.
	 *
	 * @param kinds  number of the kind of change of each cell, see {@link #KINDS}
	 * @param cells  the cell of every change
	 * @param low    corner of the smallest box, relative to the diff's box
	 * @param size   size of the smallest box, without the layer around it
	 * @param stride how far apart two cells next to each other along each axis are
	 */
	private record Grid(byte[] kinds, int[] cells, int[] low, int[] size, int[] stride) {
		static Grid of(BuildDiff diff) {
			BlockPos min = diff.box().min();
			int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
			int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
			for (BlockChange change : diff.changes()) {
				include(low, high, 0, change.pos().getX() - min.getX());
				include(low, high, 1, change.pos().getY() - min.getY());
				include(low, high, 2, change.pos().getZ() - min.getZ());
			}
			int[] size = {high[0] - low[0] + 1, high[1] - low[1] + 1, high[2] - low[2] + 1};
			int[] stride = {Math.multiplyExact(size[1] + 2, size[2] + 2), size[2] + 2, 1};

			byte[] kinds = new byte[Math.multiplyExact(size[0] + 2, stride[0])];
			int[] cells = new int[diff.changes().size()];
			int count = 0;
			for (BlockChange change : diff.changes()) {
				int cell = (change.pos().getX() - min.getX() - low[0] + 1) * stride[0]
					+ (change.pos().getY() - min.getY() - low[1] + 1) * stride[1]
					+ (change.pos().getZ() - min.getZ() - low[2] + 1);
				kinds[cell] = (byte) (change.kind().ordinal() + 1);
				cells[count++] = cell;
			}
			return new Grid(kinds, cells, low, size, stride);
		}

		private static void include(int[] low, int[] high, int axis, int value) {
			low[axis] = Math.min(low[axis], value);
			high[axis] = Math.max(high[axis], value);
		}

		/** Puts where {@code cell} is, relative to {@link #low}, in {@code p}. */
		void locate(int cell, int[] p) {
			p[0] = cell / stride[0] - 1;
			p[1] = cell % stride[0] / stride[1] - 1;
			p[2] = cell % stride[1] - 1;
		}

		/** The cell at {@code p}, the inverse of {@link #locate}. */
		int cell(int[] p) {
			return (p[0] + 1) * stride[0] + (p[1] + 1) * stride[1] + p[2] + 1;
		}
	}

	public static Shell build(BuildDiff diff) {
		if (diff.changes().isEmpty()) {
			return Shell.EMPTY;
		}
		Grid grid = Grid.of(diff);
		int[] size = grid.size();
		BlockPos min = diff.box().min();
		double[] origin = {min.getX(), min.getY(), min.getZ()};
		List<Face> faces = new ArrayList<>();
		// Along each line of unit edges, which of them are there.
		Long2ObjectLinkedOpenHashMap<BitSet> lines = new Long2ObjectLinkedOpenHashMap<>();
		int[] exposed = new int[grid.cells().length];
		int[] p = new int[3];

		// Each of the six directions as (normal axis n, sign); u and v are the other two axes, so that u x v points along +n.
		for (int n = 0; n < 3; n++) {
			int u = (n + 1) % 3;
			int v = (n + 2) % 3;
			int layerSize = size[u] * size[v];
			byte[] mask = new byte[layerSize];
			for (int sign = -1; sign <= 1; sign += 2) {
				// The changes with a face in this direction, numbered so that sorting them goes layer by layer.
				int count = 0;
				int step = sign * grid.stride()[n];
				for (int cell : grid.cells()) {
					if (grid.kinds()[cell + step] != grid.kinds()[cell]) {
						grid.locate(cell, p);
						exposed[count++] = p[n] * layerSize + p[u] * size[v] + p[v];
					}
				}
				Arrays.sort(exposed, 0, count);

				for (int start = 0, end; start < count; start = end) {
					int layer = exposed[start] / layerSize;
					for (end = start; end < count && exposed[end] / layerSize == layer; end++) {
						int slot = exposed[end] % layerSize;
						p[n] = layer;
						p[u] = slot / size[v];
						p[v] = slot % size[v];
						int cell = grid.cell(p);
						mask[slot] = grid.kinds()[cell];
						addEdges(grid, lines, p, cell, n, sign);
					}
					for (int i = start; i < end; i++) {
						addFace(faces, grid, mask, exposed[i] % layerSize, n, u, v, sign, layer, origin);
					}
				}
			}
		}

		List<Edge> edges = new ArrayList<>(lines.size());
		for (Long2ObjectMap.Entry<BitSet> entry : lines.long2ObjectEntrySet()) {
			BitSet steps = entry.getValue();
			for (int start = steps.nextSetBit(0); start >= 0; start = steps.nextSetBit(start)) {
				int end = steps.nextClearBit(start);
				edges.add(edge(entry.getLongKey(), start, end, grid.low(), origin));
				start = end;
			}
		}
		return new Shell(List.copyOf(faces), List.copyOf(edges));
	}

	/**
	 * Covers the face at {@code slot} of {@code mask}, which holds the faces of one layer of one direction, and as many of
	 * the same kind around it as fit with the largest rectangle that starts there, clearing them from the mask. Does
	 * nothing if a rectangle before it covered it already.
	 */
	private static void addFace(List<Face> faces, Grid grid, byte[] mask, int slot, int n, int u, int v, int sign, int layer, double[] origin) {
		byte kind = mask[slot];
		if (kind == 0) {
			return;
		}
		int sizeU = grid.size()[u];
		int sizeV = grid.size()[v];
		int i = slot / sizeV;
		int j = slot % sizeV;
		int width = 1;
		while (j + width < sizeV && mask[slot + width] == kind) {
			width++;
		}
		int height = 1;
		while (i + height < sizeU && rowIs(mask, slot + height * sizeV, width, kind)) {
			height++;
		}
		for (int di = 0; di < height; di++) {
			Arrays.fill(mask, slot + di * sizeV, slot + di * sizeV + width, (byte) 0);
		}

		double plane = grid.low()[n] + layer + (sign > 0 ? 1 : 0) + sign * OUTSET;
		int fromU = grid.low()[u] + i;
		int fromV = grid.low()[v] + j;
		Vec3 c00 = corner(origin, n, u, v, plane, fromU, fromV);
		Vec3 c10 = corner(origin, n, u, v, plane, fromU + height, fromV);
		Vec3 c11 = corner(origin, n, u, v, plane, fromU + height, fromV + width);
		Vec3 c01 = corner(origin, n, u, v, plane, fromU, fromV + width);
		// Counter-clockwise seen from outside, as the vanilla cuboid faces are wound.
		faces.add(sign > 0 ? new Face(c00, c10, c11, c01, KINDS[kind]) : new Face(c00, c01, c11, c10, KINDS[kind]));
	}

	/**
	 * Records the edges of the exposed face of the block in {@code cell}, at {@code p}, towards {@code sign} along
	 * {@code n}: on each of its four sides, unless the face continues flat into the neighbour's.
	 */
	private static void addEdges(Grid grid, Long2ObjectLinkedOpenHashMap<BitSet> lines, int[] p, int cell, int n, int sign) {
		byte[] kinds = grid.kinds();
		byte kind = kinds[cell];
		for (int s = 0; s < 3; s++) {
			if (s == n) {
				continue;
			}
			int axis = 3 - n - s;
			for (int side = -1; side <= 1; side += 2) {
				int neighbour = cell + side * grid.stride()[s];
				int outset;
				if (kinds[neighbour] != kind) {
					// Convex: the shell bends away around this block.
					outset = side;
				} else if (kinds[neighbour + sign * grid.stride()[n]] == kind) {
					// Concave: the neighbour's neighbour rises out of the face, which meets its side here.
					outset = -side;
				} else {
					// The face continues flat into the neighbour's.
					continue;
				}
				int alongN = p[n] + (sign > 0 ? 1 : 0);
				int alongS = p[s] + (side > 0 ? 1 : 0);
				// The key names the two axes the line does not run along in a fixed order, whichever of them n is.
				long key = n == (axis + 1) % 3
					? lineKey(kind, axis, alongN, alongS, sign, outset)
					: lineKey(kind, axis, alongS, alongN, outset, sign);
				BitSet steps = lines.get(key);
				if (steps == null) {
					steps = new BitSet();
					lines.put(key, steps);
				}
				steps.set(p[axis]);
			}
		}
	}

	/**
	 * One straight line of unit edges as a single number: its kind, the axis it runs along, where it crosses the next
	 * axis and the one after that, relative to {@link Grid#low}, and which way it is outset along those two (-1 or 1).
	 */
	private static long lineKey(byte kind, int axis, int first, int second, int firstOutset, int secondOutset) {
		long key = kind;
		key = key << 2 | axis;
		key = key << 1 | (firstOutset > 0 ? 1 : 0);
		key = key << 1 | (secondOutset > 0 ? 1 : 0);
		key = key << COORDINATE_BITS | first;
		return key << COORDINATE_BITS | second;
	}

	/** The edge from {@code start} to {@code end} along the line {@code key} stands for, see {@link #lineKey}. */
	private static Edge edge(long key, int start, int end, int[] low, double[] origin) {
		int coordinate = (1 << COORDINATE_BITS) - 1;
		int second = (int) key & coordinate;
		int first = (int) (key >>> COORDINATE_BITS) & coordinate;
		int flags = (int) (key >>> 2 * COORDINATE_BITS);
		int axis = flags >> 2 & 3;
		int a = (axis + 1) % 3;
		int b = (axis + 2) % 3;
		double onA = origin[a] + (low[a] + first) + ((flags & 2) != 0 ? OUTSET : -OUTSET);
		double onB = origin[b] + (low[b] + second) + ((flags & 1) != 0 ? OUTSET : -OUTSET);
		Vec3 from = vec(axis, a, origin[axis] + (low[axis] + start), onA, onB);
		Vec3 to = vec(axis, a, origin[axis] + (low[axis] + end), onA, onB);
		return new Edge(from, to, KINDS[flags >> 4]);
	}

	private static boolean rowIs(byte[] mask, int from, int width, byte kind) {
		for (int slot = from; slot < from + width; slot++) {
			if (mask[slot] != kind) {
				return false;
			}
		}
		return true;
	}

	private static Vec3 corner(double[] origin, int n, int u, int v, double plane, int i, int j) {
		return vec(n, u, origin[n] + plane, origin[u] + i, origin[v] + j);
	}

	/** The point at {@code onN} along axis {@code n}, {@code onU} along axis {@code u} and {@code onV} along the third. */
	private static Vec3 vec(int n, int u, double onN, double onU, double onV) {
		return new Vec3(
			n == 0 ? onN : u == 0 ? onU : onV,
			n == 1 ? onN : u == 1 ? onU : onV,
			n == 2 ? onN : u == 2 ? onU : onV
		);
	}
}
