package dev.sdesolator.lazyacres.autofarm;

import dev.sdesolator.lazyacres.greenhouse.GreenhouseSeasons;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LazyAcres implements ModInitializer {
    static final Logger LOGGER = LoggerFactory.getLogger("lazy_acres");
    static final Identifier ID = Identifier.fromNamespaceAndPath("lazy_acres", "auto_farm");
    static BlockEntityType<AutoFarmEntity> type;
    static int radius;
    static int lootGeneration;

    @Override
    public void onInitialize() {
        FarmWarnings.register();
        FarmNetwork.register();
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) lootGeneration++;
        });
        radius = AcresConfig.load(FabricLoader.getInstance().getConfigDir());
        var block = Registry.register(BuiltInRegistries.BLOCK, ID, new AutoFarmBlock(
                BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, ID))
                        .sound(SoundType.METAL).strength(3.0f).pushReaction(PushReaction.IMMOVEABLE)));
        var properties = new Item.Properties().setId(ResourceKey.create(Registries.ITEM, ID)).useBlockDescriptionPrefix();
        var item = Registry.register(BuiltInRegistries.ITEM, ID, new BlockItem(block, properties));
        type = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, ID,
                FabricBlockEntityTypeBuilder.create(AutoFarmEntity::new, block).build());
        GreenhouseSeasons.register();
        CreativeModeTabEvents.modifyOutputEvent(ResourceKey.create(
                Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("functional_blocks")))
                .register(entries -> entries.insertAfter(Items.COMPOSTER, item));
        LOGGER.info("Lazy Acres ready (radius={}, height=3, max_network_size={})", radius, AcresConfig.maxNetworkSize);
    }
}
