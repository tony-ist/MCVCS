package tony.mcvcs.client.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import tony.mcvcs.client.preview.ClientPreview;
import tony.mcvcs.client.preview.PreviewManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Feeds the chunk mesher preview blocks instead of real ones inside the preview box.
 * <p>
 * {@link RenderSectionRegion} is the snapshot of the world a section is meshed from; every block, fluid, face-culling
 * and ambient-occlusion lookup during meshing goes through the first two getters. Overriding them is enough to make the
 * built geometry show the preview while the actual world stays untouched. The third one hands over the block entities
 * the game then draws every frame along with the section, such as signs with their text and chests.
 */
@Mixin(RenderSectionRegion.class)
abstract class RenderSectionRegionMixin {
	@Shadow
	@Final
	private ClientLevel level;

	@Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
	private void mcvcs$previewBlockState(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
		ClientPreview preview = PreviewManager.covering(level, pos);
		if (preview != null) {
			cir.setReturnValue(preview.stateAt(pos));
		}
	}

	@Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
	private void mcvcs$previewFluidState(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
		ClientPreview preview = PreviewManager.covering(level, pos);
		if (preview != null) {
			cir.setReturnValue(preview.stateAt(pos).getFluidState());
		}
	}

	/** Never the real one inside the preview box, or a real sign would show its text on the previewed one. */
	@Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
	private void mcvcs$previewBlockEntity(BlockPos pos, CallbackInfoReturnable<BlockEntity> cir) {
		ClientPreview preview = PreviewManager.covering(level, pos);
		if (preview != null) {
			cir.setReturnValue(preview.blockEntityAt(pos));
		}
	}
}
