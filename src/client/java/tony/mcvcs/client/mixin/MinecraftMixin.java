package tony.mcvcs.client.mixin;

import net.minecraft.client.Minecraft;

import tony.mcvcs.client.place.PlacePreviewKeys;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lets a left click with sprint held mirror the copy {@code /vcs place} is showing, see
 * {@link PlacePreviewKeys#clicked}.
 * <p>
 * {@code startAttack} is what a press of the attack key comes to, before anything is hit or broken: a click taken
 * there is answered as an attack made, which keeps the game from going on to break blocks in the same tick.
 * {@code continueAttack} is what holding the key down comes to every tick after, which would go on to break the block
 * behind the copy, so it is skipped until the key is let go.
 */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
	private void mcvcs$mirrorPlacePreview(CallbackInfoReturnable<Boolean> cir) {
		if (PlacePreviewKeys.clicked((Minecraft) (Object) this)) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void mcvcs$holdMirrorClick(boolean down, CallbackInfo ci) {
		if (PlacePreviewKeys.holdingMirrorClick(down)) {
			ci.cancel();
		}
	}
}
