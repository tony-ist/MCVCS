package tony.mcvcs.build;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.ByIdMap;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Which way a placement faces: how build space is turned and mirrored on its way into the world, about build space
 * {@code (0, 0, 0)}, before {@link Placement#origin} moves it into place. The mirror goes first and the rotation
 * second, as in the game's own structure placement, so a block state is turned the way the game turns it,
 * {@code state.mirror(mirror).rotate(rotation)}.
 * <p>
 * Versions are always saved unturned, in the build's own orientation, so every placement can face its own way and
 * still share them: {@link #apply} turns a saved version into the world, and {@link #inverse} turns the world back.
 * The eight orientations are every way a box can be turned about its vertical axis and mirrored; turning or mirroring
 * one again gives another of them, see {@link #then}.
 *
 * @param mirror   which horizontal axis is flipped first, if any: {@link Mirror#FRONT_BACK} flips X, {@link Mirror#LEFT_RIGHT} Z
 * @param rotation how far it is then turned about the vertical axis, clockwise as seen from above
 */
public record Orientation(Mirror mirror, Rotation rotation) {
	/** As the build was saved: neither turned nor mirrored. */
	public static final Orientation NONE = new Orientation(Mirror.NONE, Rotation.NONE);
	/**
	 * Stored as two fields of the placement, each left out while it is {@code none}, so placements made before
	 * orientations existed read as unturned and an unturned one is written as it always was.
	 */
	public static final MapCodec<Orientation> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
		Mirror.CODEC.optionalFieldOf("mirror", Mirror.NONE).forGetter(Orientation::mirror),
		Rotation.CODEC.optionalFieldOf("rotation", Rotation.NONE).forGetter(Orientation::rotation)
	).apply(instance, Orientation::new));
	public static final StreamCodec<ByteBuf, Orientation> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.idMapper(ByIdMap.continuous(Mirror::ordinal, Mirror.values(), ByIdMap.OutOfBoundsStrategy.ZERO), Mirror::ordinal), Orientation::mirror,
		Rotation.STREAM_CODEC, Orientation::rotation,
		Orientation::new
	);

	/** Every orientation there is. */
	private static final Orientation[] ALL = all();

	private static Orientation[] all() {
		Orientation[] all = new Orientation[Mirror.values().length * Rotation.values().length];
		int i = 0;
		for (Mirror mirror : Mirror.values()) {
			for (Rotation rotation : Rotation.values()) {
				all[i++] = new Orientation(mirror, rotation);
			}
		}
		return all;
	}

	/** Turned by {@code rotation} alone. */
	public static Orientation of(Rotation rotation) {
		return new Orientation(Mirror.NONE, rotation);
	}

	/** Mirrored by {@code mirror} alone. */
	public static Orientation of(Mirror mirror) {
		return new Orientation(mirror, Rotation.NONE);
	}

	/** Where {@code pos} goes: mirrored, then turned, both about {@code (0, 0, 0)}. */
	public BlockPos apply(BlockPos pos) {
		int x = mirror == Mirror.FRONT_BACK ? -pos.getX() : pos.getX();
		int z = mirror == Mirror.LEFT_RIGHT ? -pos.getZ() : pos.getZ();
		return switch (rotation) {
			case NONE -> new BlockPos(x, pos.getY(), z);
			case CLOCKWISE_90 -> new BlockPos(-z, pos.getY(), x);
			case CLOCKWISE_180 -> new BlockPos(-x, pos.getY(), -z);
			case COUNTERCLOCKWISE_90 -> new BlockPos(z, pos.getY(), -x);
		};
	}

	/** Where {@code box} goes: the box its turned corners span. */
	public BuildBox apply(BuildBox box) {
		BlockPos a = apply(box.min());
		BlockPos b = apply(box.max());
		return new BuildBox(
			new BlockPos(Math.min(a.getX(), b.getX()), a.getY(), Math.min(a.getZ(), b.getZ())),
			new BlockPos(Math.max(a.getX(), b.getX()), b.getY(), Math.max(a.getZ(), b.getZ())));
	}

	/** {@code state} turned this way: stairs face the other way, rails curve the other way, and so on. */
	public BlockState apply(BlockState state) {
		return state.mirror(mirror).rotate(rotation);
	}

	/** This orientation followed by {@code next}, as one. */
	public Orientation then(Orientation next) {
		// Two points off the vertical axis, on different axes, pin a turn and a mirror down; the eight are tried.
		BlockPos x = next.apply(apply(new BlockPos(1, 0, 0)));
		BlockPos z = next.apply(apply(new BlockPos(0, 0, 1)));
		for (Orientation candidate : ALL) {
			if (candidate.apply(new BlockPos(1, 0, 0)).equals(x) && candidate.apply(new BlockPos(0, 0, 1)).equals(z)) {
				return candidate;
			}
		}
		throw new IllegalStateException("No orientation is " + this + " followed by " + next);
	}

	/** The orientation that undoes this one, turning the world back into build space. */
	public Orientation inverse() {
		for (Orientation candidate : ALL) {
			if (then(candidate).equals(NONE)) {
				return candidate;
			}
		}
		throw new IllegalStateException("No orientation undoes " + this);
	}

	/** Whether this turns or mirrors anything at all. */
	public boolean isNone() {
		return equals(NONE);
	}
}
