package dev.sdesolator.lazyacres.autofarm;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;

public final class LazyAcresClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        // Creative search and JEI both index the alternate language in the item tooltip.
        ItemTooltipCallback.EVENT.register((stack, context, flag, lines) -> {
            var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (id == null || !id.getNamespace().equals(LazyAcres.ID.getNamespace())) return;
            switch (id.getPath()) {
                case "auto_farm", "sun_lamp", "insulated_glass", "tempered_glass", "glow_glass" ->
                        lines.add(Component.translatable("lazy_acres.search." + id.getPath()).withStyle(ChatFormatting.GRAY));
            }
        });
    }
}
