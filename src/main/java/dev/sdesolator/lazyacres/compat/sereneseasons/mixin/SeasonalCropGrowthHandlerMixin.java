package dev.sdesolator.lazyacres.compat.sereneseasons.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.sdesolator.lazyacres.greenhouse.Greenhouse;
import dev.sdesolator.lazyacres.greenhouse.GreenhouseConfig;
import glitchcore.event.player.PlayerInteractEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import sereneseasons.season.SeasonalCropGrowthHandler;

/**
 * Serene Seasons asks this for out-of-season crops (random ticks and player bone meal). The original only looked for
 * any glass up to 16 blocks straight above; check closure, light and temperature.
 */
@Mixin(value = SeasonalCropGrowthHandler.class, remap = false)
public abstract class SeasonalCropGrowthHandlerMixin {
	@Inject(method = "isGlassAboveBlock", at = @At("HEAD"), cancellable = true)
	private static void greenhouse$closedRoom(final Level world, final BlockPos cropPos,
		final CallbackInfoReturnable<Boolean> cir) {
		// the client has no room cache; let it through and leave the decision to the server
		cir.setReturnValue(world.isClientSide() || Greenhouse.isGreenhouse(world, cropPos));
	}

	// SS can allow one in six attempts (0) or destroy the crop (2). A lit but cold greenhouse only pauses it.
	@ModifyExpressionValue(method = "onCropGrowth", at = @At(value = "FIELD",
		target = "Lsereneseasons/config/FertilityConfig;outOfSeasonCropBehavior:I"))
	private static int greenhouse$pauseColdGrowth(int behavior, @Local(argsOnly = true) Level level,
		@Local(argsOnly = true) BlockPos pos) {
		return greenhouse$behavior(behavior, level, pos);
	}

	@Unique
	private static int greenhouse$behavior(int behavior, Level level, BlockPos pos) {
		return behavior != 1 && GreenhouseConfig.temperature && !level.isClientSide()
			&& Greenhouse.evaluate(level, pos, true).status() == Greenhouse.Status.COLD ? 1 : behavior;
	}

	@ModifyExpressionValue(method = "applyBonemeal", at = @At(value = "FIELD",
		target = "Lsereneseasons/config/FertilityConfig;outOfSeasonCropBehavior:I"))
	private static int greenhouse$pauseColdBoneMeal(int behavior,
		@Local(argsOnly = true) PlayerInteractEvent.UseBlock event) {
		return greenhouse$behavior(behavior, event.getPlayer().level(), event.getHitResult().getBlockPos());
	}
}
