package dev.sdesolator.lazyacres.autofarm;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

/** Drop and state equivalents of one empty-hand click. Never invoke a callback that spawns items. */
enum Crops {
    SINGLE, TOMATO, BEAN, RICE, CORN, LEMONGRASS, COLUMN;

    private static final TagKey<Block> BLACKLIST = TagKey.create(Registries.BLOCK,
            Identifier.fromNamespaceAndPath("rightclickharvest", "blacklist"));

    record Edit(BlockPos pos, BlockState before, BlockState after) {}

    static Crops of(BlockState state) {
        var block = state.getBlock();
        if (state.is(Blocks.COCOA) || state.is(Blocks.NETHER_WART)) return state.is(BLACKLIST) ? null : SINGLE;
        if (state.is(Blocks.SUGAR_CANE) || state.is(Blocks.CACTUS)) return state.is(BLACKLIST) ? null : COLUMN;
        if (!(block instanceof CropBlock)) return null;
        String name = id(block);
        // RCH passes both tomatoes to Farmer's Delight's native empty-hand handler.
        if (name.equals("farmersdelight:tomatoes") || name.equals("farmersdelight:tomatoes_on_rope")) return TOMATO;
        // These two have no harvest loot table. Use BeansBlock's native pick even without the RCH tag fix.
        if (name.equals("culturaldelights:rope_beans") || name.equals("culturaldelights:stick_beans")) return BEAN;
        if (state.is(BLACKLIST)) return null;
        if (block.getClass() == CropBlock.class || block == Blocks.CARROTS || block == Blocks.POTATOES
                || block == Blocks.BEETROOTS) return SINGLE;
        // Don't sweep in LeafCropBlock or arbitrary multi-block subclasses through instanceof.
        String type = block.getClass().getName();
        if (type.equals("com.epherical.croptopia.blocks.CroptopiaCropBlock")
                || type.equals("com.epherical.croptopia.blocks.TallCropBlock")) return SINGLE;
        return switch (name) {
            case "farmersdelight:cabbages", "farmersdelight:onions",
                 "culturaldelights:beans",
                 "culturaldelights:cucumbers", "culturaldelights:eggplants",
                 "rusticdelight:bell_peppers", "rusticdelight:dark_bell_peppers",
                 "rusticdelight:pale_bell_peppers", "rusticdelight:coffee", "rusticdelight:cotton",
                 "spanishdelight:green_bean_crop",
                 "ubesdelight:garlic_crop", "ubesdelight:ginger_crop", "ubesdelight:ube_crop" -> SINGLE;
            case "farmersdelight:rice_panicles" -> RICE;
            case "culturaldelights:corn" -> CORN;
            case "ubesdelight:lemongrass_stalk_crop" -> LEMONGRASS;
            default -> null;
        };
    }

    private static String id(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    private static int height(BlockState state) {
        return state.getBlock().getStateDefinition().getProperty("height") instanceof IntegerProperty height
                ? state.getValue(height) : -1;
    }

    boolean mature(LevelChunk chunk, BlockPos pos, BlockState state) {
        if (this == COLUMN) return chunk.getBlockState(pos.above()).is(state.getBlock())
                || chunk.getBlockState(pos.below()).is(state.getBlock());
        if (state.is(Blocks.COCOA)) return state.getValue(CocoaBlock.AGE) == 2;
        if (state.is(Blocks.NETHER_WART)) return state.getValue(NetherWartBlock.AGE) == NetherWartBlock.MAX_AGE;
        if (!(state.getBlock() instanceof CropBlock crop) || !crop.isMaxAge(state)) return false;
        return switch (this) {
            case CORN -> height(state) == 0;
            case RICE -> id(chunk.getBlockState(pos.below()).getBlock()).equals("farmersdelight:rice");
            case LEMONGRASS -> {
                var leaf = chunk.getBlockState(pos.above());
                yield id(leaf.getBlock()).equals("ubesdelight:lemongrass_leaf_crop") && !leaf.is(BLACKLIST)
                        && leaf.getBlock() instanceof CropBlock top && top.isMaxAge(leaf);
            }
            default -> true;
        };
    }

    // Edits are bottom-to-top. For a column the clicked position is always the first removable cell.
    record Plan(Crops kind, List<Edit> edits, int cropCells, BlockState roof) {
        private static final int HEALTH_PROBES = 8;

        BlockPos key() {
            return edits.getFirst().pos();
        }

        boolean removing() {
            return edits.getLast().after().isAir();
        }

        boolean sameCrop(Plan other) {
            return kind == other.kind && cropCells == other.cropCells
                    && edits.subList(0, cropCells).equals(other.edits.subList(0, cropCells));
        }

        // Only the first roll can be paid out. A table which never produces anything
        // after the seed deduction must not consume a mature plant.
        Harvest roll(ServerLevel level, Harvest previous) {
            // The roof or carpet may have changed independently of the crop.
            var cropItems = previous == null ? cropDrops(level, null) : previous.cropItems();
            if (previous == null && cropItems.isEmpty()) {
                var random = RandomSource.create();
                int i = 0;
                while (i < HEALTH_PROBES && cropDrops(level, random).isEmpty()) i++;
                if (i == HEALTH_PROBES) return null;
            }
            // Cover drops are reserved separately. They cannot make a broken crop table valid.
            if (cropCells == edits.size()) return new Harvest(this, cropItems, cropItems);
            var items = new ArrayList<>(cropItems);
            for (int i = cropCells; i < edits.size(); i++) {
                var edit = edits.get(i);
                items.addAll(Block.getDrops(edit.before(), level, edit.pos(), null, null, ItemStack.EMPTY));
            }
            return new Harvest(this, cropItems, items);
        }

        // Use the same block loot context for diagnostics but an independent random source.
        // Calling Block.getDrops again would advance the crop's shared random sequence.
        private List<ItemStack> drops(ServerLevel level, Edit edit, RandomSource probe) {
            var actor = edit.pos().equals(key()) ? FakePlayer.get(level) : null;
            if (probe == null) return Block.getDrops(edit.before(), level, edit.pos(), null, actor, ItemStack.EMPTY);
            var table = edit.before().getBlock().getLootTable();
            if (table.isEmpty()) return List.of();
            var params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(edit.pos()))
                    .withParameter(LootContextParams.BLOCK_STATE, edit.before())
                    .withParameter(LootContextParams.TOOL, ItemStack.EMPTY)
                    .withOptionalParameter(LootContextParams.THIS_ENTITY, actor)
                    .create(LootContextParamSets.BLOCK);
            return level.getServer().reloadableRegistries().getLootTable(table.get()).getRandomItems(params, probe);
        }

        private List<ItemStack> cropDrops(ServerLevel level, RandomSource probe) {
            List<ItemStack> items = new ArrayList<>();
            var first = edits.getFirst();
            if (kind == TOMATO || kind == BEAN) {
                String item = kind == TOMATO ? "farmersdelight:tomato" : "culturaldelights:bean_pod";
                var fruit = BuiltInRegistries.ITEM.getOptional(Identifier.parse(item)).orElseThrow();
                items.add(new ItemStack(fruit, 1 + level.getRandom().nextInt(2)));
                if (kind == TOMATO) {
                    advanceDropPosition(level);
                    if (level.getRandom().nextFloat() < 0.05) {
                        var rotten = BuiltInRegistries.ITEM.getOptional(Identifier.parse("farmersdelight:rotten_tomato"));
                        items.add(new ItemStack(rotten.orElseThrow()));
                    }
                }
                return items;
            }

            // RCH removes at most one matching clone item, never taking a seed from the output.
            // Unattached upper parts use vanilla's no-player break context.
            var seed = kind == COLUMN ? null : first.before().getCloneItemStack(level, key(), true).getItem();
            boolean retained = false;
            for (int i = 0; i < cropCells; i++) {
                var edit = edits.get(i);
                if (kind == CORN && i > 0 && edit.before().is(first.before().getBlock())) continue;
                for (var stack : drops(level, edit, probe)) {
                    if (!retained && seed != null && !stack.isEmpty() && stack.is(seed)) {
                        stack.shrink(1);
                        retained = true;
                    }
                    if (!stack.isEmpty()) items.add(stack);
                    if (kind == LEMONGRASS && i == 0 && probe == null) advanceDropPosition(level);
                }
            }
            return items;
        }
    }

    Plan plan(ServerLevel level, LevelChunk chunk, BlockPos pos, BlockState state) {
        List<Edit> edits = new ArrayList<>(3);
        if (this == COLUMN) {
            var block = state.getBlock();
            while (chunk.getBlockState(pos.below()).is(block)) pos = pos.below();
            for (var above = pos.above(); level.isInWorldBounds(above); above = above.above()) {
                var part = chunk.getBlockState(above);
                boolean flower = block == Blocks.CACTUS && part.is(Blocks.CACTUS_FLOWER) && !edits.isEmpty();
                if (!part.is(block) && !flower) break;
                if (part.is(BLACKLIST)) return null;
                edits.add(remove(above, part));
                if (flower) break;
            }
            if (edits.isEmpty()) return null;
        } else {
            if (!(state.getBlock().getStateDefinition().getProperty("age") instanceof IntegerProperty age)) return null;
            var next = state.setValue(age, 0);
            if (this == LEMONGRASS) {
                if (!(state.getBlock().getStateDefinition().getProperty("supporting") instanceof BooleanProperty support)) {
                    return null;
                }
                next = next.setValue(support, false);
            }
            edits.add(new Edit(pos, state, next));
            if (this == CORN) {
                for (int h = 1; h <= 2; h++) {
                    var part = chunk.getBlockState(pos.above(h));
                    if (!part.is(state.getBlock()) || height(part) != h || !((CropBlock) part.getBlock()).isMaxAge(part)) {
                        return null;
                    }
                    edits.add(remove(pos.above(h), part));
                }
            } else if (this == LEMONGRASS) {
                edits.add(remove(pos.above(), chunk.getBlockState(pos.above())));
            }
        }
        int cropCells = edits.size();
        BlockState roof = null;
        if (edits.getLast().after().isAir()) {
            if (!CoverCheck.includeSafeCovers(level, chunk, edits)) return null;
            roof = chunk.getBlockState(edits.getLast().pos().above());
        }
        return new Plan(this, List.copyOf(edits), cropCells, roof);
    }

    private static Edit remove(BlockPos pos, BlockState state) {
        return new Edit(pos, state, Blocks.AIR.defaultBlockState());
    }

    private static void advanceDropPosition(ServerLevel level) {
        // 26.3 Block.popResource draws x/y/z *before* checking the stack. Reproduce just these
        // draws when the same click has a second roll (rotten tomato or dislodged leaf).
        var random = level.getRandom();
        for (int i = 0; i < 3; i++) random.nextDouble();
    }
}
