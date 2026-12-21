package tony.mcvcs.client.mixin;

import net.minecraft.client.renderer.SectionOcclusionGraph;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import tony.mcvcs.client.preview.PreviewManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Keeps the renderer from skipping the chunk sections a version preview draws blocks in.
 * <p>
 * The renderer never meshes a section it holds to be all air: the section graph keeps a set of them and leaves each
 * out, so nothing inside it is ever drawn, preview blocks included. A preview standing in what is currently empty air
 * would be invisible. The graph learns of changes to that set each frame, as sections that became empty and sections
 * that no longer are; when a preview shows, {@link PreviewManager} reports its sections as no longer empty, and this
 * keeps any of them from being reported empty again, by a chunk loading or a block breaking, until it goes.
 */
@Mixin(SectionOcclusionGraph.class)
abstract class SectionOcclusionGraphMixin {
	@ModifyVariable(method = "updateEmptySections", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private LongOpenHashSet mcvcs$keepPreviewedSections(LongOpenHashSet added) {
		return PreviewManager.withoutPreviewed(added);
	}
}
