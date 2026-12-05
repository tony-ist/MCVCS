package tony.mcvcs.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import tony.mcvcs.network.LiveDiffSender;

/**
 * Reports every block entity whose data changed, such as a chest something was put in, to {@link LiveDiffSender}:
 * the block itself stays the same, so {@link LevelChunkMixin} never hears of it.
 */
@Mixin(Level.class)
public class LevelMixin {
	@Inject(method = "blockEntityChanged", at = @At("HEAD"))
	private void mcvcs$reportBlockEntityChanged(BlockPos pos, CallbackInfo info) {
		LiveDiffSender.blockChanged((Level) (Object) this, pos);
	}
}
