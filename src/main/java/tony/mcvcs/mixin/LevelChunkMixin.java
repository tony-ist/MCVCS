package tony.mcvcs.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import tony.mcvcs.network.LiveDiffSender;

/**
 * Reports every block set in a loaded chunk to {@link LiveDiffSender}, whoever sets it: a player, redstone, a piston,
 * a command. The block is looked at again at the end of the tick, so whether it really changed does not matter here.
 */
@Mixin(LevelChunk.class)
public class LevelChunkMixin {
	@Inject(method = "setBlockState", at = @At("HEAD"))
	private void mcvcs$reportBlockSet(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> info) {
		LiveDiffSender.blockChanged(((LevelChunk) (Object) this).getLevel(), pos);
	}
}
