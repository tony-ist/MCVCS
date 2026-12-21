package tony.mcvcs.client.mixin.sodium;

import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import tony.mcvcs.client.preview.ClientPreview;
import tony.mcvcs.client.preview.PreviewManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Under Sodium, feeds its chunk mesher preview blocks instead of real ones inside the preview box, as
 * {@link tony.mcvcs.client.mixin.RenderSectionRegionMixin} does for the game's own mesher.
 * <p>
 * {@link LevelSlice} is Sodium's snapshot of the world a section is meshed from. Its other block and fluid getters
 * all go through {@code getBlockState(int, int, int)}, so overriding that one is enough. The same goes for block
 * entities, such as signs with their text, and {@code getBlockEntity(int, int, int)}.
 */
@Mixin(value = LevelSlice.class, remap = false)
abstract class LevelSliceMixin {
	@Shadow
	@Final
	private ClientLevel level;

	@Inject(method = "getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;", at = @At("HEAD"), cancellable = true)
	private void mcvcs$previewBlockState(int x, int y, int z, CallbackInfoReturnable<BlockState> cir) {
		ClientPreview preview = PreviewManager.covering(level, x, y, z);
		if (preview != null) {
			cir.setReturnValue(preview.stateAt(x, y, z));
		}
	}

	/** Never the real one inside the preview box, or a real sign would show its text on the previewed one. */
	@Inject(method = "getBlockEntity(III)Lnet/minecraft/world/level/block/entity/BlockEntity;", at = @At("HEAD"), cancellable = true)
	private void mcvcs$previewBlockEntity(int x, int y, int z, CallbackInfoReturnable<BlockEntity> cir) {
		ClientPreview preview = PreviewManager.covering(level, x, y, z);
		if (preview != null) {
			cir.setReturnValue(preview.blockEntityAt(x, y, z));
		}
	}

	/**
	 * Sodium meshes nothing in a section that is all air in the real world; one the preview draws blocks in is meshed
	 * all the same. See {@link tony.mcvcs.client.mixin.SectionOcclusionGraphMixin} for the game's own renderer.
	 */
	@WrapOperation(method = "prepare", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;hasOnlyAir()Z"))
	private static boolean mcvcs$meshPreviewedSection(LevelChunkSection section, Operation<Boolean> original,
			@Local(argsOnly = true) Level level, @Local(argsOnly = true) SectionPos pos) {
		return original.call(section) && !PreviewManager.drawsIn(level, pos.x(), pos.y(), pos.z());
	}
}
