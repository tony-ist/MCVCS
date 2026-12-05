package tony.mcvcs.client.diff;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import tony.mcvcs.diff.BuildDiff;

/**
 * A fully received diff: which build and version the world was compared against, the diff itself and the shell
 * that highlights it, see {@link DiffHighlights}. Live updates replace it with a new one of the same {@code session},
 * see {@link DiffManager}; the shell is shared between the two when no change turned into another kind.
 * <p>
 * Immutable, so the render thread can read it without locking.
 *
 * @param session the same for every diff following one {@code /vcs changes}, different for the next one
 */
public record ClientDiff(String name, int version, ResourceKey<Level> dimension, BuildDiff diff, DiffHighlights.Shell shell, long session) {
	public ClientDiff(String name, int version, ResourceKey<Level> dimension, BuildDiff diff, long session) {
		this(name, version, dimension, diff, DiffHighlights.build(diff), session);
	}
}
