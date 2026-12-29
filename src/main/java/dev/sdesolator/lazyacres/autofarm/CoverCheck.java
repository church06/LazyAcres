package dev.sdesolator.lazyacres.autofarm;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.attribute.EnvironmentAttributeReader;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.WoolCarpetBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.ticks.LevelTickAccess;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickPriority;

/** Read-only preview of losing support. Never ask the live level to update a shape or queue a tick. */
final class CoverCheck implements LevelReader, ScheduledTickAccess {
    private final ServerLevel level;
    private final List<Crops.Edit> column;

    CoverCheck(ServerLevel level, List<Crops.Edit> column) {
        this.level = level;
        this.column = column;
    }

    static boolean includeSafeCovers(ServerLevel level, LevelChunk chunk, List<Crops.Edit> edits) {
        while (true) {
            var below = edits.getLast().pos();
            var pos = below.above();
            if (!level.isInWorldBounds(pos)) return true;
            var cover = chunk.getBlockState(pos);
            if (cover.isAir()) return true;
            if (cover.hasBlockEntity() || !cover.getFluidState().isEmpty()) return false;
            // A mod may implement arbitrary neighbour callbacks that a read-only view cannot predict.
            var block = cover.getBlock();
            if (!BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft")) return false;
            var preview = new CoverCheck(level, edits);
            var air = Blocks.AIR.defaultBlockState();
            try {
                if (cover.canSurvive(preview, pos)) {
                    // A falling block may survive but schedule its own removal. Refuse any
                    // scheduled work or state change we cannot account for in this plan.
                    return cover.updateShape(preview, preview, pos, Direction.DOWN, below, air,
                            RandomSource.create(0L)) == cover;
                }
            } catch (UnsupportedOperationException | ClassCastException unsupported) {
                return false;
            }
            // Only simple carpets have a known, reversible single-cell removal. Other
            // dependants (including multi-part pale moss) keep the entire plant in place.
            if (block.getClass() != CarpetBlock.class && block.getClass() != WoolCarpetBlock.class) return false;
            edits.add(new Crops.Edit(pos, cover, air));
        }
    }

    boolean safeSides(Crops.Edit edit) {
        try {
            for (var direction : Direction.Plane.HORIZONTAL) {
                var adjacent = edit.pos().relative(direction);
                var state = getBlockState(adjacent);
                if (state.isAir()) continue;
                if (!state.canSurvive(this, adjacent)) return false;
                // An observer's only scheduled work is a pulse. Let the live shape
                // update schedule it after removal, never during this preview.
                if (state.is(Blocks.OBSERVER)) continue;
                if (state.updateShape(this, this, adjacent, direction.getOpposite(),
                        edit.pos(), edit.after(), RandomSource.create(0L)) != state) return false;
            }
            return true;
        } catch (UnsupportedOperationException | ClassCastException unsupported) {
            return false;
        }
    }

    @Override public BlockState getBlockState(BlockPos pos) {
        // Plans are contiguous from bottom to top. A neighbour might rely on more
        // than one of the blocks being removed, so expose the entire final column.
        var base = column.getFirst().pos();
        int index = pos.getY() - base.getY();
        if (pos.getX() == base.getX() && pos.getZ() == base.getZ() && index >= 0 && index < column.size()) {
            return column.get(index).after();
        }
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) throw unsupported();
        return chunk.getBlockState(pos);
    }

    @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    @SuppressWarnings("deprecation") // Still abstract on the 26.3 LevelReader interface.
    @Override public boolean hasChunk(int x, int z) { return level.getChunkSource().getChunkNow(x, z) != null; }
    @Override public boolean isClientSide() { return false; }
    @Override public int getSeaLevel() { return level.getSeaLevel(); }
    @Override public DimensionType dimensionType() { return level.dimensionType(); }
    @Override public RegistryAccess registryAccess() { return level.registryAccess(); }
    @Override public FeatureFlagSet enabledFeatures() { return level.enabledFeatures(); }
    @Override public int getSkyDarken() { return level.getSkyDarken(); }

    // Returning live chunks, block entities or tick schedulers would bypass the preview.
    private static UnsupportedOperationException unsupported() { return new UnsupportedOperationException(); }
    @Override public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) { throw unsupported(); }
    @Override public BlockEntity getBlockEntity(BlockPos pos) { throw unsupported(); }
    @Override public int getHeight(Heightmap.Types type, int x, int z) { throw unsupported(); }
    @Override public BiomeManager getBiomeManager() { throw unsupported(); }
    @Override public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) { throw unsupported(); }
    @Override public EnvironmentAttributeReader environmentAttributes() { throw unsupported(); }
    @Override public WorldBorder getWorldBorder() { throw unsupported(); }
    @Override public List<VoxelShape> getEntityCollisions(Entity entity, AABB box) { throw unsupported(); }
    @Override public LevelLightEngine getLightEngine() { throw unsupported(); }
    @Override public <T> ScheduledTick<T> createTick(BlockPos pos, T v, int n, TickPriority p) { throw unsupported(); }
    @Override public <T> ScheduledTick<T> createTick(BlockPos pos, T v, int n) { throw unsupported(); }
    @Override public LevelTickAccess<Block> getBlockTicks() { throw unsupported(); }
    @Override public LevelTickAccess<Fluid> getFluidTicks() { throw unsupported(); }
}
