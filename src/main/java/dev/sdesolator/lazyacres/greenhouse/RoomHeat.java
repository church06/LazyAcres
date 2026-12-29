package dev.sdesolator.lazyacres.greenhouse;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/** Geometry is collected once per sealed room. Only daylight and the sub-season can change without a block update. */
final class RoomHeat {
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final int COVERED = DIRECTIONS.length;
    private static final int DIRECT_MASK = (1 << COVERED) - 1;
    private static final int SIDES = DIRECT_MASK & ~((1 << Direction.UP.ordinal()) | (1 << Direction.DOWN.ordinal()));
    private static final int POST_TOP = SIDES | (1 << Direction.DOWN.ordinal());

    /** Low six bits touch room air. High six bits sit behind the closed side of a partial air cell. */
    static final class Boundary {
        private final Long2IntOpenHashMap faces = new Long2IntOpenHashMap();

        void add(long outside, Direction direction, boolean covered) {
            int bit = direction.ordinal() + (covered ? COVERED : 0);
            faces.put(outside, faces.get(outside) | (1 << bit));
        }

        private static boolean oppositePair(int contacts) {
            for (Direction side : DIRECTIONS) {
                if ((contacts & (1 << side.ordinal())) != 0
                        && (contacts & (1 << side.getOpposite().ordinal())) != 0) return true;
            }
            return false;
        }

        /** A partition of thickness N has a room cell N steps beyond its first wall block. */
        static boolean internal(long wall, Direction dir, LongOpenHashSet cells) {
            long beyond = wall;
            for (int depth = 1; depth <= GreenhouseConfig.internalDepth; depth++) {
                beyond = BlockPos.offset(beyond, dir);
                if (cells.contains(beyond)) return true;
            }
            return false;
        }

        /** The rim of a hole runs along a partition. Both blocks must straddle the same room. */
        boolean rim(long wall, Direction dir, int contacts) {
            int next = faces.get(BlockPos.offset(wall, dir));
            return next != 0 && oppositePair(contacts & (next | (next >>> COVERED)));
        }

        /** Only the top of a freestanding post can start this check. The four exposed
         * sides at every level distinguish the post from the edge of a hole in a wall. */
        BlockState postFloor(Level level, BlockPos top, int bottomY) {
            int y = top.getY();
            while (y > bottomY && (faces.get(BlockPos.asLong(top.getX(), y - 1, top.getZ())) & SIDES) == SIDES) {
                y--;
            }
            if (y == top.getY()) return null;
            var floor = top.atY(y - 1);
            var backing = level.getBlockState(floor);
            return Greenhouse.closes(level, floor, backing, Direction.UP) ? backing : null;
        }
    }

    private final BlockPos center;
    private final Long2IntOpenHashMap roofs = new Long2IntOpenHashMap();
    private double loss;
    private double heat;
    private int exposed;
    private boolean daylight;
    private Enum<?> season;
    private Greenhouse.Climate cached;

    RoomHeat(Level level, BlockPos center, LongOpenHashSet cells, Boundary boundary, int bottomY) {
        this.center = level.isLoaded(center) ? center : nearestCell(center, cells);
        for (var it = boundary.faces.long2IntEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            long key = entry.getLongKey();
            if (cells.contains(key)) continue; // a partial block entered from another direction
            var pos = BlockPos.of(key);
            var state = level.getBlockState(pos);
            int direct = entry.getIntValue() & DIRECT_MASK;
            int covered = entry.getIntValue() >>> COVERED;
            int contacts = direct | covered;
            // Heat is supplied once per exposed block, even when none of its faces lead outside.
            if (direct != 0) heat += source(state);
            for (Direction dir : DIRECTIONS) {
                int bit = 1 << dir.ordinal();
                if ((contacts & bit) == 0 || Boundary.internal(key, dir, cells)) continue;
                if (boundary.rim(key, dir, contacts)) {
                    // A free-standing post also has opposite pairs, but it covers part of the floor.
                    if (dir == Direction.DOWN && (direct & POST_TOP) == POST_TOP) {
                        var floor = boundary.postFloor(level, pos, bottomY);
                        if (floor != null) loss += lossPerFace(floor);
                    }
                    continue;
                }
                if ((covered & bit) != 0) {
                    // A bottom slab or composter can cover an actual floor. Keep a free-standing
                    // slab's own insulation and never collect heat or light through its solid face.
                    boolean floor = dir == Direction.DOWN && Greenhouse.closes(level, pos, state, Direction.UP);
                    loss += lossPerFace(floor ? state : level.getBlockState(pos.relative(dir.getOpposite())));
                } else {
                    // A corner appliance or a 2x2 group can have two adjacent sides exposed.
                    BlockState surface = state;
                    if (dir == Direction.DOWN && Integer.bitCount(direct & SIDES) >= 2) {
                        var under = pos.below();
                        var backing = level.getBlockState(under);
                        if (Greenhouse.closes(level, under, backing, Direction.UP)) surface = backing;
                    }
                    loss += lossPerFace(surface);
                    if (dir == Direction.UP && state.is(GreenhouseSeasons.GLAZING)) {
                        long column = column(pos);
                        if (!roofs.containsKey(column) || pos.getY() > roofs.get(column)) roofs.put(column, pos.getY());
                    }
                }
            }
        }
        // Sky light accounts for opaque roofs (including tinted glass). Explicitly exclude even thin snow.
        for (var it = roofs.long2IntEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            var roof = BlockPos.of(entry.getLongKey()).atY(entry.getIntValue());
            var chunk = level.getChunk(roof);
            if (chunk.getSkyLightSources().getLowestSourceY(roof.getX() & 15, roof.getZ() & 15) <= roof.getY()
                    && !snowAbove(chunk, roof)) exposed++;
        }
    }

    /** Check snow on the inner pane and on the highest roof without scanning the column. */
    private static boolean snowAbove(ChunkAccess chunk, BlockPos roof) {
        int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, roof.getX() & 15, roof.getZ() & 15);
        if (top <= roof.getY()) return false;
        return chunk.getBlockState(roof.atY(top)).is(Blocks.SNOW)
                || top > roof.getY() + 1 && chunk.getBlockState(roof.above()).is(Blocks.SNOW);
    }

    /** An L-shaped room can surround an unloaded center chunk. All visited cells are already loaded.
     * Break ties by position so the first crop queried cannot change the room's temperature. */
    private static BlockPos nearestCell(BlockPos center, LongOpenHashSet cells) {
        long closest = 0, best = Long.MAX_VALUE;
        for (var it = cells.iterator(); it.hasNext();) {
            long cell = it.nextLong();
            long dx = BlockPos.getX(cell) - center.getX();
            long dy = BlockPos.getY(cell) - center.getY();
            long dz = BlockPos.getZ(cell) - center.getZ();
            long distance = dx * dx + dy * dy + dz * dz;
            if (distance < best || distance == best && cell < closest) {
                best = distance;
                closest = cell;
            }
        }
        return BlockPos.of(closest);
    }

    private static long column(BlockPos pos) {
        return BlockPos.asLong(pos.getX(), 0, pos.getZ());
    }

    boolean aboveRoof(BlockPos pos) {
        return pos.getY() > roofs.getOrDefault(column(pos), Integer.MAX_VALUE);
    }

    private static double lossPerFace(BlockState state) {
        if (state.is(GreenhouseSeasons.INSULATED)) return GreenhouseConfig.insulatedLoss;
        if (state.is(GreenhouseSeasons.WOOD)) return GreenhouseConfig.woodLoss;
        if (state.is(GreenhouseSeasons.STONE)) return GreenhouseConfig.stoneLoss;
        if (state.is(GreenhouseSeasons.GLAZING)) return GreenhouseConfig.glassLoss;
        return GreenhouseConfig.defaultLoss;
    }

    private static double source(BlockState state) {
        if (state.is(GreenhouseSeasons.SUN_LAMPS) && Greenhouse.isLit(state)) return GreenhouseConfig.lampHeat;
        if ((state.is(Blocks.FURNACE) || state.is(Blocks.SMOKER) || state.is(Blocks.BLAST_FURNACE))
                && state.getValue(BlockStateProperties.LIT)) return GreenhouseConfig.furnaceHeat;
        return 0;
    }

    static boolean changed(BlockState before, BlockState after) {
        return source(before) != source(after) || before.getBlock() != after.getBlock()
                && (lossPerFace(before) != lossPerFace(after)
                || before.is(GreenhouseSeasons.GLAZING) != after.is(GreenhouseSeasons.GLAZING));
    }

    Greenhouse.Climate climate(Level level) {
        var now = GreenhouseSeasons.SEASONS.subSeason(level);
        boolean sunny = level.dimensionType().hasSkyLight() && level.isBrightOutside();
        if (cached == null || now != season || sunny != daylight) {
            season = now;
            daylight = sunny;
            double outside = GreenhouseSeasons.SEASONS.outsideTemperature(level, center);
            double total = heat + (sunny ? exposed * GreenhouseConfig.sunHeat : 0);
            double rise = loss > 0 ? Math.min(GreenhouseConfig.heatCap, total / loss) : 0;
            cached = new Greenhouse.Climate(outside, outside + rise, total, loss, GreenhouseConfig.heatCap);
        }
        return cached;
    }
}
