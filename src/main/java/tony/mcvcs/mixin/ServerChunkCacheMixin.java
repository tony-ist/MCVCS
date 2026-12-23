package tony.mcvcs.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import tony.mcvcs.network.LiveDiffSender;

/**
 * Reports every block the clients are told about to {@link LiveDiffSender}. Mods such as Alternate Current set blocks
 * straight in the chunk section, so {@link LevelChunkMixin} never hears of them, but still have to tell the clients.
 * That one is needed as well: not every block set there is sent to the clients.
 */
@Mixin(ServerChunkCache.class)
public class ServerChunkCacheMixin {
	@Inject(method = "blockChanged", at = @At("HEAD"))
	private void mcvcs$reportBlockSent(BlockPos pos, CallbackInfo info) {
		LiveDiffSender.blockChanged(((ServerChunkCache) (Object) this).getLevel(), pos);
	}
}
