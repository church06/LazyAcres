package dev.sdesolator.lazyacres.greenhouse;

import dev.sdesolator.lazyacres.compat.SeasonIntegration;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.registry.FabricRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

public final class GreenhouseSeasons {
    static final SeasonIntegration SEASONS = SeasonIntegration.load();
    private static final Identifier LAMP = id("sun_lamp");
    static final TagKey<Block> GLAZING = TagKey.create(Registries.BLOCK, id("thermal_glass"));
    static final TagKey<Block> INSULATED = TagKey.create(Registries.BLOCK, id("thermal_insulated"));
    static final TagKey<Block> WOOD = TagKey.create(Registries.BLOCK, id("thermal_wood"));
    static final TagKey<Block> STONE = TagKey.create(Registries.BLOCK, id("thermal_stone"));
    private static final Identifier OLD_LAMP = Identifier.fromNamespaceAndPath("greenhouse_seasons", "sun_lamp");

    public static final TagKey<Block> SEALS = TagKey.create(Registries.BLOCK, id("seals"));
    public static final TagKey<Block> LEAKS = TagKey.create(Registries.BLOCK, id("leaks"));
    public static final TagKey<Block> SUN_LAMPS = TagKey.create(Registries.BLOCK, id("sun_lamps"));

    private GreenhouseSeasons() {}

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("lazy_acres", path);
    }

    public static void register() {
        var block = Registry.register(BuiltInRegistries.BLOCK, LAMP, new RedstoneLampBlock(
                BlockBehaviour.Properties.ofFullCopy(Blocks.REDSTONE_LAMP).setId(ResourceKey.create(Registries.BLOCK, LAMP))));
        var properties = new Item.Properties().setId(ResourceKey.create(Registries.ITEM, LAMP)).useBlockDescriptionPrefix();
        var item = Registry.register(BuiltInRegistries.ITEM, LAMP, new BlockItem(block, properties));
        // The loader supplies FabricRegistry at runtime. Only the new ID is ever registered or saved.
        ((FabricRegistry) BuiltInRegistries.BLOCK).addAlias(OLD_LAMP, LAMP);
        ((FabricRegistry) BuiltInRegistries.ITEM).addAlias(OLD_LAMP, LAMP);
        CreativeModeTabEvents.modifyOutputEvent(ResourceKey.create(
                Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("redstone_blocks")))
                .register(output -> output.insertAfter(Items.REDSTONE_LAMP, item));
        var insulated = registerGlass("insulated_glass", 0);
        var tempered = registerGlass("tempered_glass", 0);
        var glow = registerGlass("glow_glass", 15);
        CreativeModeTabEvents.modifyOutputEvent(ResourceKey.create(
                Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("colored_blocks")))
                .register(output -> output.insertAfter(Items.GLASS, insulated, tempered, glow));
        if (Greenhouse.temperatureEnabled()) {
            ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> Greenhouse.unload(level, chunk.getPos()));
            ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
                if (success) Greenhouse.clearCache();
            });
        }
        UseBlockCallback.EVENT.register(GreenhouseCheck::onUseBlock);
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> GreenhouseCommand.register(dispatcher));
    }

    private static BlockItem registerGlass(String path, int light) {
        var key = id(path);
        var block = Registry.register(BuiltInRegistries.BLOCK, key, new GreenhouseGlassBlock(
                BlockBehaviour.Properties.ofFullCopy(Blocks.GLASS).lightLevel(state -> light)
                        .setId(ResourceKey.create(Registries.BLOCK, key))));
        var properties = new Item.Properties().setId(ResourceKey.create(Registries.ITEM, key)).useBlockDescriptionPrefix();
        return Registry.register(BuiltInRegistries.ITEM, key, new BlockItem(block, properties));
    }
}
