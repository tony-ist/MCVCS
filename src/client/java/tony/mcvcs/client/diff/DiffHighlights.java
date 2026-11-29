package tony.mcvcs.client.diff;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import tony.mcvcs.build.BuildBox;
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
 * blocks themselves. Built once per diff, deterministic, and linear in the volume of the box.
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

	/** One straight line of unit edges: its kind, the axis it runs along, where it crosses the other two, and its outset. */
	private record LineKey(ChangeKind kind, int axis, int a, int b, int c, int ox, int oy, int oz) {
	}

	public static Shell build(BuildDiff diff) {
		if (diff.changes().isEmpty()) {
			return Shell.EMPTY;
		}
		BuildBox box = diff.box();
		int[] size = {box.sizeX(), box.sizeY(), box.sizeZ()};
		// Same layout as BuildBox.index, so a change's box index is its slot here.
		@Nullable ChangeKind[] kinds = new ChangeKind[Math.toIntExact(box.volume())];
		for (BlockChange change : diff.changes()) {
			kinds[box.index(change.pos().getX(), change.pos().getY(), change.pos().getZ())] = change.kind();
		}

		BlockPos min = box.min();
		double[] origin = {min.getX(), min.getY(), min.getZ()};
		List<Face> faces = new ArrayList<>();
		Map<LineKey, BitSet> lines = new LinkedHashMap<>();
		int[] p = new int[3];

		// Each of the six directions as (normal axis n, sign); u and v are the other two axes, so that u x v points along +n.
		for (int n = 0; n < 3; n++) {
			int u = (n + 1) % 3;
			int v = (n + 2) % 3;
			for (int sign = -1; sign <= 1; sign += 2) {
				@Nullable ChangeKind[] mask = new ChangeKind[size[u] * size[v]];
				for (int layer = 0; layer < size[n]; layer++) {
					boolean any = false;
					for (int i = 0; i < size[u]; i++) {
						for (int j = 0; j < size[v]; j++) {
							p[n] = layer;
							p[u] = i;
							p[v] = j;
							ChangeKind kind = kindAt(kinds, size, p[0], p[1], p[2]);
							if (kind != null && !sameKind(kinds, size, p, n, sign, kind)) {
								mask[i * size[v] + j] = kind;
								any = true;
								addEdges(kinds, size, lines, p, n, sign, kind);
							}
						}
					}
					if (any) {
						addFaces(faces, mask, size[u], size[v], n, u, v, sign, layer, origin);
					}
				}
			}
		}

		List<Edge> edges = new ArrayList<>();
		for (Map.Entry<LineKey, BitSet> entry : lines.entrySet()) {
			LineKey key = entry.getKey();
			BitSet steps = entry.getValue();
			for (int start = steps.nextSetBit(0); start >= 0; start = steps.nextSetBit(start)) {
				int end = steps.nextClearBit(start);
				double[] from = {key.a(), key.b(), key.c()};
				double[] to = {key.a(), key.b(), key.c()};
				from[key.axis()] = start;
				to[key.axis()] = end;
				edges.add(new Edge(at(from, origin, key), at(to, origin, key), key.kind()));
				start = end;
			}
		}
		return new Shell(List.copyOf(faces), List.copyOf(edges));
	}

	/**
	 * Greedily covers the faces in {@code mask}, one layer of one direction, with rectangles of a single kind, clearing
	 * the mask as it goes.
	 */
	private static void addFaces(
		List<Face> faces, @Nullable ChangeKind[] mask, int sizeU, int sizeV, int n, int u, int v, int sign, int layer, double[] origin
	) {
		double plane = layer + (sign > 0 ? 1 : 0) + sign * OUTSET;
		for (int i = 0; i < sizeU; i++) {
			for (int j = 0; j < sizeV; j++) {
				ChangeKind kind = mask[i * sizeV + j];
				if (kind == null) {
					continue;
				}
				int width = 1;
				while (j + width < sizeV && mask[i * sizeV + j + width] == kind) {
					width++;
				}
				int height = 1;
				while (i + height < sizeU && rowIs(mask, sizeV, i + height, j, width, kind)) {
					height++;
				}
				for (int di = 0; di < height; di++) {
					for (int dj = 0; dj < width; dj++) {
						mask[(i + di) * sizeV + j + dj] = null;
					}
				}

				Vec3 c00 = corner(origin, n, u, v, plane, i, j);
				Vec3 c10 = corner(origin, n, u, v, plane, i + height, j);
				Vec3 c11 = corner(origin, n, u, v, plane, i + height, j + width);
				Vec3 c01 = corner(origin, n, u, v, plane, i, j + width);
				// Counter-clockwise seen from outside, as the vanilla cuboid faces are wound.
				faces.add(sign > 0 ? new Face(c00, c10, c11, c01, kind) : new Face(c00, c01, c11, c10, kind));
				j += width - 1;
			}
		}
	}

	/**
	 * Records the edges of the exposed face of block {@code p} towards {@code sign} along {@code n}: on each of its four
	 * sides, unless the face continues flat into the neighbour's.
	 */
	private static void addEdges(@Nullable ChangeKind[] kinds, int[] size, Map<LineKey, BitSet> lines, int[] p, int n, int sign, ChangeKind kind) {
		for (int s = 0; s < 3; s++) {
			if (s == n) {
				continue;
			}
			int axis = 3 - n - s;
			for (int side = -1; side <= 1; side += 2) {
				int[] q = p.clone();
				q[s] += side;
				int[] offset = new int[3];
				offset[n] = sign;
				if (kindAt(kinds, size, q[0], q[1], q[2]) != kind) {
					// Convex: the shell bends away around this block.
					offset[s] = side;
				} else if (sameKind(kinds, size, q, n, sign, kind)) {
					// Concave: the neighbour's neighbour rises out of the face, which meets its side here.
					offset[s] = -side;
				} else {
					// The face continues flat into the neighbour's.
					continue;
				}
				int[] line = p.clone();
				line[n] += sign > 0 ? 1 : 0;
				line[s] += side > 0 ? 1 : 0;
				line[axis] = 0;
				lines.computeIfAbsent(
					new LineKey(kind, axis, line[0], line[1], line[2], offset[0], offset[1], offset[2]), key -> new BitSet()
				).set(p[axis]);
			}
		}
	}

	/** Whether the block one step from {@code p} towards {@code sign} along {@code n} is changed as {@code kind}. */
	private static boolean sameKind(@Nullable ChangeKind[] kinds, int[] size, int[] p, int n, int sign, ChangeKind kind) {
		int[] q = p.clone();
		q[n] += sign;
		return kindAt(kinds, size, q[0], q[1], q[2]) == kind;
	}

	private static @Nullable ChangeKind kindAt(@Nullable ChangeKind[] kinds, int[] size, int x, int y, int z) {
		if (x < 0 || y < 0 || z < 0 || x >= size[0] || y >= size[1] || z >= size[2]) {
			return null;
		}
		return kinds[(x * size[1] + y) * size[2] + z];
	}

	private static boolean rowIs(@Nullable ChangeKind[] mask, int sizeV, int i, int j, int width, ChangeKind kind) {
		for (int dj = 0; dj < width; dj++) {
			if (mask[i * sizeV + j + dj] != kind) {
				return false;
			}
		}
		return true;
	}

	private static Vec3 corner(double[] origin, int n, int u, int v, double plane, int i, int j) {
		double[] c = new double[3];
		c[n] = plane;
		c[u] = i;
		c[v] = j;
		return new Vec3(origin[0] + c[0], origin[1] + c[1], origin[2] + c[2]);
	}

	private static Vec3 at(double[] local, double[] origin, LineKey key) {
		return new Vec3(
			origin[0] + local[0] + key.ox() * OUTSET,
			origin[1] + local[1] + key.oy() * OUTSET,
			origin[2] + local[2] + key.oz() * OUTSET
		);
	}
}
