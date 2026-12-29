package dev.sdesolator.lazyacres.compat.sereneseasons.mixin;

import dev.sdesolator.lazyacres.greenhouse.Greenhouse;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import sereneseasons.init.ModConfig;

/**
 * Serene Seasons only stops bone meal used by a player's right click; dispensers and other automation call growCrop
 * directly. Apply the same rule there (a refused dispenser keeps its bone meal, like any failed dispense). Player clicks
 * are skipped here because Serene Seasons has already ruled on them.
 */
@Mixin(BoneMealItem.class)
public abstract class BoneMealItemMixin {
	@Unique
	private static int greenhouse$playerUseDepth;

	@Inject(method = "useOn", at = @At("HEAD"))
	private void greenhouse$enterPlayerUse(final UseOnContext context, final CallbackInfoReturnable<InteractionResult> cir) {
		if (context.getPlayer() != null && !context.getLevel().isClientSide()) {
			greenhouse$playerUseDepth++;
		}
	}

	@Inject(method = "useOn", at = @At("RETURN"))
	private void greenhouse$exitPlayerUse(final UseOnContext context, final CallbackInfoReturnable<InteractionResult> cir) {
		if (context.getPlayer() != null && !context.getLevel().isClientSide() && greenhouse$playerUseDepth > 0) {
			greenhouse$playerUseDepth--;
		}
	}

	@Inject(method = "growCrop", at = @At("HEAD"), cancellable = true)
	private static void greenhouse$season(final ItemStack itemStack, final Level level, final BlockPos pos,
		final CallbackInfoReturnable<Boolean> cir) {
		if (level.isClientSide() || greenhouse$playerUseDepth > 0) {
			return;
		}
		final BlockState state = level.getBlockState(pos);
		if (!Greenhouse.isOutOfSeason(level, pos, state)) return;
		var status = Greenhouse.evaluate(level, pos, true).status();
		if (status.ok()) return;
		// Preserve Serene Seasons' "grow slowly" setting outside a temperature-blocked room.
		if (status != Greenhouse.Status.COLD && ModConfig.fertility.outOfSeasonCropBehavior == 0
			&& level.getRandom().nextInt(6) == 0) {
			return;
		}
		cir.setReturnValue(false);
	}
}
