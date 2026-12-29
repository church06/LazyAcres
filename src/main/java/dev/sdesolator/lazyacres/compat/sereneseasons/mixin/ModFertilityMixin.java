package dev.sdesolator.lazyacres.compat.sereneseasons.mixin;

import dev.sdesolator.lazyacres.greenhouse.GreenhouseConfig;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import sereneseasons.config.FertilityConfig;
import sereneseasons.init.ModFertility;

/**
 * Serene Seasons treats every crop below the underground level that cannot see the sky as always in season, so a
 * covered hole in the ground beat the whole greenhouse rule. Turn that off (configurable) so those crops follow the
 * normal season rule and need a greenhouse when out of season.
 */
@Mixin(value = ModFertility.class, remap = false)
public abstract class ModFertilityMixin {
	@Redirect(method = "isCropFertile", at = @At(value = "FIELD",
		target = "Lsereneseasons/config/FertilityConfig;undergroundFertilityLevel:I", opcode = Opcodes.GETFIELD))
	private static int greenhouse$noUndergroundExemption(final FertilityConfig config) {
		return GreenhouseConfig.disableUndergroundExemption ? Integer.MIN_VALUE : config.undergroundFertilityLevel;
	}
}
