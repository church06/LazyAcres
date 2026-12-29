package dev.sdesolator.lazyacres.autofarm;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerBlockEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Loaded geometry, shared by the whole component. Server thread only.
 * Cache positions and port order, never chunks, inventories or Fabric adapters.
 * The two views keep centered farms on their own row, even in a mixed installation.
 */
public final class FarmNetwork {
    private enum Kind { LANES, ROW, STORAGE }
    private static final int MAX_STORAGE_BLOCKS = 256;
    private static final Direction[] ADJACENT = {
            Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH, Direction.DOWN, Direction.UP
    };
    private static final RearPort.Outlet[] PORTS = RearPort.Outlet.values();
    private static final Map<ServerLevel, Index> LEVELS = new WeakHashMap<>();

    private static final class Index {
        final Map<Kind, Long2ObjectOpenHashMap<FarmNetwork>> components = new EnumMap<>(Kind.class);
        final Long2ObjectOpenHashMap<Set<FarmNetwork>> byChunk = new Long2ObjectOpenHashMap<>();

        void track(FarmNetwork network) {
            var index = components.get(network.kind);
            // Two incomplete, oversized components can overlap. Either one proves the limit.
            for (var pos : network.nodes.keySet()) index.putIfAbsent(pos.asLong(), network);
            network.chunks.forEach((long key) ->
                    byChunk.computeIfAbsent(key, ignored -> new HashSet<>()).add(network));
        }

        void invalidate(long chunk, BlockPos pos) {
            var networks = byChunk.get(chunk);
            if (networks == null) return;
            // Removing a network also removes it from every other chunk it watched.
            List<FarmNetwork> dirty = null;
            for (var network : networks) {
                if (pos != null && !network.watched.contains(pos.asLong())) continue;
                if (dirty == null) dirty = new ArrayList<>();
                dirty.add(network);
            }
            if (dirty != null) for (var network : dirty) network.discard(this);
        }
    }

    static void register() {
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> chunkChanged(level, chunk.getPos()));
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> chunkChanged(level, chunk.getPos()));
        ServerBlockEntityEvents.BLOCK_ENTITY_LOAD.register((entity, level) -> changed(level, entity.getBlockPos()));
        ServerBlockEntityEvents.BLOCK_ENTITY_UNLOAD.register((entity, level) -> changed(level, entity.getBlockPos()));
        ServerLevelEvents.UNLOAD.register((server, level) -> LEVELS.remove(level));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> LEVELS.clear());
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) LEVELS.clear(); // storage tags may have changed
        });
    }

    private static void chunkChanged(ServerLevel level, ChunkPos chunk) {
        var index = LEVELS.get(level);
        if (index != null) index.invalidate(chunk.pack(), null);
    }

    // Called by LevelChunkMixin, including quiet changes that send no neighbor update.
    public static void onBlockChanged(Level level, BlockPos pos, BlockState before, BlockState after) {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) return;
        if (before.getBlock() instanceof AutoFarmBlock && after.is(before.getBlock())
                && before.getValue(AutoFarmBlock.FACING) == after.getValue(AutoFarmBlock.FACING)) return;
        changed(server, pos);
    }

    private static void changed(ServerLevel level, BlockPos pos) {
        var index = LEVELS.get(level);
        if (index != null) index.invalidate(ChunkPos.pack(pos), pos);
    }

    // A solid block without an entity is only a possible provider. Probe each side
    // lazily, after claims and chunk checks. A miss lasts until the block changes.
    static final class Node {
        final boolean lane;
        int outlets;
        int pending;

        Node(boolean lane) {
            this.lane = lane;
        }
    }

    record Target(BlockPos pos, Node node) {}
    private record Table(Set<Long> denied, List<Target> targets) {}

    private final Kind kind;
    private final Direction face;
    private final Direction[] steps;
    private final LongOpenHashSet watched = new LongOpenHashSet();
    private final LongOpenHashSet chunks = new LongOpenHashSet();
    private final Map<BlockPos, Node> nodes = new HashMap<>();
    private final Map<Long, BlockPos> representatives = new HashMap<>();
    private final Map<BlockPos, Table> tables = new HashMap<>();
    private final Map<BlockPos, List<Direction>> links = new HashMap<>();
    private int possibleOutlets;
    private boolean oversized;
    private boolean valid = true;

    private FarmNetwork(Kind kind, Direction face) {
        this.kind = kind;
        this.face = face;
        this.steps = switch (kind) {
            case ROW -> new Direction[]{face.getCounterClockWise(), face.getClockWise()};
            case LANES -> new Direction[]{face.getCounterClockWise(), face.getClockWise(), Direction.DOWN, Direction.UP};
            case STORAGE -> ADJACENT;
        };
    }

    private void discard(Index index) {
        valid = false;
        var positions = index.components.get(kind);
        for (var pos : nodes.keySet()) positions.remove(pos.asLong(), this);
        chunks.forEach((long key) -> {
            var bucket = index.byChunk.get(key);
            bucket.remove(this);
            if (bucket.isEmpty()) index.byChunk.remove(key);
        });
    }

    boolean valid() {
        return valid;
    }

    static FarmNetwork farms(ServerLevel level, BlockPos origin, Direction face, boolean vertical) {
        return get(level, origin, origin, vertical ? Kind.LANES : Kind.ROW, face, AcresConfig.maxNetworkSize);
    }

    static FarmNetwork storage(ServerLevel level, BlockPos origin, BlockPos box) {
        return get(level, origin, box, Kind.STORAGE, null, MAX_STORAGE_BLOCKS);
    }

    private static FarmNetwork get(ServerLevel level, BlockPos origin, BlockPos start,
                                   Kind kind, Direction face, int limit) {
        var index = LEVELS.computeIfAbsent(level, ignored -> new Index());
        var positions = index.components.computeIfAbsent(kind, ignored -> new Long2ObjectOpenHashMap<>());
        var net = positions.get(start.asLong());
        if (net != null && net.face != face) {
            net.discard(index);
            net = null;
        }
        if (net == null) {
            net = new FarmNetwork(kind, face);
            net.discover(level, start, limit);
            if (!net.nodes.containsKey(start)) return null;
            index.track(net);
        }
        if (net.oversized) FarmWarnings.limit(level, origin, limit, kind == Kind.STORAGE);
        // Keep the local node. Only traversal, never direct insertion, is disabled.
        return net;
    }

    private BlockState inspect(ServerLevel level, BlockPos pos) {
        if (!level.isInWorldBounds(pos)) return null;
        watched.add(pos.asLong());
        chunks.add(ChunkPos.pack(pos));
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    private Node read(ServerLevel level, BlockPos pos) {
        var state = inspect(level, pos);
        if (state == null || !state.hasBlockEntity()) return null;
        if (kind != Kind.STORAGE && (!(state.getBlock() instanceof AutoFarmBlock)
                || state.getValue(AutoFarmBlock.FACING) != face)) return null;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        var entity = chunk.getBlockEntity(pos);
        if (entity == null || entity.isRemoved()) return null;
        if (kind == Kind.STORAGE) return entity instanceof Container && groupable(state) ? new Node(false) : null;
        if (!(entity instanceof AutoFarmEntity farm)) return null;
        var node = new Node(farm.singleLane());
        for (var port : PORTS) {
            var side = inspect(level, pos.relative(port.direction(face)));
            if (side == null || side.isAir() || side.getBlock() instanceof AutoFarmBlock) continue;
            if (side.hasBlockEntity()) node.outlets |= 1 << port.ordinal();
            else node.pending |= 1 << port.ordinal();
        }
        return node;
    }

    static boolean groupable(BlockState state) {
        return state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST) || state.is(Blocks.BARREL)
                || state.is(BlockTags.SHULKER_BOXES) || state.is(ConventionalBlockTags.BARRELS)
                || (state.is(ConventionalBlockTags.CHESTS) && !state.is(ConventionalBlockTags.ENDER_CHESTS));
    }

    private boolean linked(Node a, Node b, Direction direction) {
        return kind != Kind.LANES || direction.getAxis().isHorizontal() || (a.lane && b.lane);
    }

    private void discover(ServerLevel level, BlockPos start, int limit) {
        var first = read(level, start);
        if (first == null) return;
        var queue = new ArrayDeque<BlockPos>();
        nodes.put(start, first);
        if ((first.outlets | first.pending) != 0) possibleOutlets++;
        queue.add(start);
        while (!queue.isEmpty()) {
            var pos = queue.removeFirst();
            var node = nodes.get(pos);
            representatives.putIfAbsent(ChunkPos.pack(pos), pos);
            for (var step : steps) {
                var next = pos.relative(step);
                if (nodes.containsKey(next)) continue;
                var neighbor = read(level, next);
                if (neighbor == null || !linked(node, neighbor, step)) continue;
                nodes.put(next, neighbor);
                if ((neighbor.outlets | neighbor.pending) != 0) possibleOutlets++;
                if (nodes.size() > limit) {
                    oversized = true;
                    return;
                }
                queue.addLast(next);
            }
        }
    }

    // Cache every physical edge, not one parent. If one face rejects an insert,
    // another reachable neighbour can still reach the same box through its own side.
    List<Direction> links(BlockPos pos) {
        if (oversized || !valid) return List.of();
        return links.computeIfAbsent(pos, p -> {
            var result = new ArrayList<Direction>(6);
            for (var step : ADJACENT) if (nodes.containsKey(p.relative(step))) result.add(step);
            return List.copyOf(result);
        });
    }

    Target local(BlockPos start) {
        return new Target(start, nodes.get(start));
    }

    void resolved(Node node, int bit, boolean present) {
        if ((node.pending & bit) == 0) return;
        node.pending &= ~bit;
        if (present) node.outlets |= bit;
        if ((node.outlets | node.pending) == 0) possibleOutlets--;
    }

    // OPAC claims are chunk-wide. Recheck every occupied chunk against the source
    // before reusing an order. A new claim can cut a route or expose a different one.
    List<Target> order(ServerLevel level, BlockPos origin, BlockPos start) {
        if (!valid || oversized || possibleOutlets == 0) return List.of();
        Set<Long> denied = null;
        for (var entry : representatives.entrySet()) {
            var pos = entry.getValue();
            if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null
                    || !RearPort.allowed(level, origin, pos)) {
                if (denied == null) denied = new HashSet<>();
                denied.add(entry.getKey());
            }
        }
        if (denied == null) denied = Set.of();
        if (denied.contains(ChunkPos.pack(start))) return List.of();
        var old = tables.get(start);
        if (old != null && denied.equals(old.denied)) return old.targets;

        // Project the cached graph onto this source once. Keep only potential
        // outlets, in hop order with stable left/right/down/up tie breaking.
        var queue = new ArrayDeque<Target>();
        var seen = new LongOpenHashSet();
        var targets = new ArrayList<Target>();
        queue.add(local(start));
        seen.add(start.asLong());
        while (!queue.isEmpty()) {
            var current = queue.removeFirst();
            if (!current.pos.equals(start) && (current.node.outlets | current.node.pending) != 0) targets.add(current);
            for (var step : steps) {
                var next = current.pos.relative(step);
                var node = nodes.get(next);
                if (node == null || !linked(nodes.get(current.pos), node, step)
                        || denied.contains(ChunkPos.pack(next)) || !seen.add(next.asLong())) continue;
                queue.add(new Target(next, node));
            }
        }
        var order = List.copyOf(targets);
        // Never retain untested walls as endpoints in a per-source route table.
        // The first traversal resolves virtual providers before the next lookup.
        if (targets.stream().allMatch(t -> t.node.outlets != 0)) {
            tables.put(start, new Table(denied, order));
        }
        return order;
    }
}
