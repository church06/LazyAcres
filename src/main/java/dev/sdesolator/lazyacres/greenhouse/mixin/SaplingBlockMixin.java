package dev.sdesolator.lazyacres.greenhouse.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.sdesolator.lazyacres.greenhouse.Greenhouse;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.SaplingBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Saplings (and the mangrove propagule) under a Sun Lamp use the lamp's light when it is brighter. */
@Mixin(SaplingBlock.class)
public abstract class SaplingBlockMixin {
	@ModifyExpressionValue(method = "randomTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/level/ServerLevel;getMaxLocalRawBrightness(Lnet/minecraft/core/BlockPos;)I"))
	private int greenhouse$lampGrowLight(final int original, @Local(argsOnly = true) final ServerLevel level,
		@Local(argsOnly = true) final BlockPos pos) {
		return original < 9 ? Math.max(original, Greenhouse.lampLight(level, pos)) : original;
	}
}
