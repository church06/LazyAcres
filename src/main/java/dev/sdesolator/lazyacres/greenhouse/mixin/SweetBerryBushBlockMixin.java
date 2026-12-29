package dev.sdesolator.lazyacres.greenhouse.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.sdesolator.lazyacres.greenhouse.Greenhouse;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Sweet berry bushes under a Sun Lamp use the lamp's light when it is brighter. */
@Mixin(SweetBerryBushBlock.class)
public abstract class SweetBerryBushBlockMixin {
	@ModifyExpressionValue(method = "randomTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/level/ServerLevel;getRawBrightness(Lnet/minecraft/core/BlockPos;I)I"))
	private int greenhouse$lampGrowLight(final int original, @Local(argsOnly = true) final ServerLevel level,
		@Local(argsOnly = true) final BlockPos pos) {
		return original < 9 ? Math.max(original, Greenhouse.lampLight(level, pos)) : original;
	}
}
