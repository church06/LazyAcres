package dev.sdesolator.lazyacres.compat.sereneseasons;

import dev.sdesolator.lazyacres.compat.SeasonIntegration;
import dev.sdesolator.lazyacres.greenhouse.GreenhouseConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import sereneseasons.api.season.SeasonHelper;
import sereneseasons.init.ModConfig;
import sereneseasons.init.ModFertility;
import sereneseasons.init.ModTags;
import sereneseasons.season.SeasonHooks;

public final class SereneSeasonsIntegration implements SeasonIntegration {
    @Override
    public boolean isCrop(BlockState state) {
        return ModFertility.isCrop(state);
    }

    @Override
    public boolean isOutOfSeason(Level level, BlockPos pos, BlockState state) {
        if (!ModConfig.fertility.seasonalCrops || !isCrop(state)) return false;
        String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return !ModFertility.isCropFertile(name, level, pos);
    }

    @Override
    public Enum<?> subSeason(Level level) {
        return SeasonHelper.getSeasonState(level).getSubSeason();
    }

    @Override
    public double outsideTemperature(Level level, BlockPos center) {
        return SeasonHooks.getBiomeTemperature(level, level.getBiome(center), center, level.getSeaLevel()) * 10F;
    }

    /** No seasonal tag means there is no temperature threshold to impose. The crop is not part of the room cache. */
    @Override
    public Double minimum(BlockState crop) {
        double min = Double.POSITIVE_INFINITY;
        if (crop.is(ModTags.Blocks.WINTER_CROPS)) min = GreenhouseConfig.winterMin;
        if (crop.is(ModTags.Blocks.SPRING_CROPS)) min = Math.min(min, GreenhouseConfig.springMin);
        if (crop.is(ModTags.Blocks.AUTUMN_CROPS)) min = Math.min(min, GreenhouseConfig.autumnMin);
        if (crop.is(ModTags.Blocks.SUMMER_CROPS)) min = Math.min(min, GreenhouseConfig.summerMin);
        return Double.isFinite(min) ? min : null;
    }
}
