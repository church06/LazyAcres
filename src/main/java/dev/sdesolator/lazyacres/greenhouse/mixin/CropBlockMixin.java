package dev.sdesolator.lazyacres.greenhouse.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.sdesolator.lazyacres.greenhouse.Greenhouse;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.CropBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A crop under its greenhouse's Sun Lamp uses the lamp's light (when brighter) for growing and for staying planted. */
@Mixin(CropBlock.class)
public abstract class CropBlockMixin {
	@ModifyExpressionValue(method = "randomTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/level/ServerLevel;getRawBrightness(Lnet/minecraft/core/BlockPos;I)I"))
	private int greenhouse$lampGrowLight(final int original, @Local(argsOnly = true) final ServerLevel level,
		@Local(argsOnly = true) final BlockPos pos) {
		return original < 9 ? Math.max(original, Greenhouse.lampLight(level, pos)) : original;
	}

	@Inject(method = "hasSufficientLight", at = @At("RETURN"), cancellable = true)
	private static void greenhouse$lampSurviveLight(final LevelReader level, final BlockPos pos,
		final CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && level instanceof Level real && Greenhouse.lampLight(real, pos) >= 8) {
			cir.setReturnValue(true);
		}
	}
}
