package dev.sdesolator.lazyacres.compat;

import dev.sdesolator.lazyacres.compat.sereneseasons.SereneSeasonsIntegration;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** Optional crop rules and climate data. Room geometry and Sun Lamp lighting are always available. */
public interface SeasonIntegration {
    static SeasonIntegration load() {
        return FabricLoader.getInstance().isModLoaded("sereneseasons") ? new SereneSeasonsIntegration() : null;
    }

    boolean isCrop(BlockState state);
    boolean isOutOfSeason(Level level, BlockPos pos, BlockState state);
    Enum<?> subSeason(Level level);
    double outsideTemperature(Level level, BlockPos center);
    Double minimum(BlockState crop);
}
