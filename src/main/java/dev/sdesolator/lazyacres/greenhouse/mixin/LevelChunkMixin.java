package dev.sdesolator.lazyacres.greenhouse.mixin;

import dev.sdesolator.lazyacres.autofarm.FarmNetwork;
import dev.sdesolator.lazyacres.greenhouse.Greenhouse;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every real block change in a loaded chunk: clear cached greenhouse rooms that it may have opened or closed. */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {
	@Inject(method = "setBlockState", at = @At("RETURN"))
	private void greenhouse$changed(final BlockPos pos, final BlockState state, final int flags,
		final CallbackInfoReturnable<BlockState> cir) {
		final BlockState old = cir.getReturnValue();
		if (old == null || old == state) {
			return;
		}
		final Level level = ((LevelChunk) (Object) this).getLevel();
		if (!level.isClientSide()) {
			FarmNetwork.onBlockChanged(level, pos, old, state);
			Greenhouse.onBlockChanged(level, pos, old, state);
		}
	}
}
