package tony.mcvcs.client.mixin.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunkSection;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import tony.mcvcs.client.preview.PreviewManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Under Sodium, keeps a section that loads while a version preview draws blocks in it from being set aside as empty
 * air, so it is meshed and the preview shows there. See {@link LevelSliceMixin} for sections already loaded.
 */
@Mixin(value = RenderSectionManager.class, remap = false)
abstract class RenderSectionManagerMixin {
	@Shadow
	@Final
	private ClientLevel level;

	@WrapOperation(method = "onSectionAdded", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;hasOnlyAir()Z"))
	private boolean mcvcs$keepPreviewedSection(LevelChunkSection section, Operation<Boolean> original, int x, int y, int z) {
		return original.call(section) && !PreviewManager.drawsIn(level, x, y, z);
	}
}
