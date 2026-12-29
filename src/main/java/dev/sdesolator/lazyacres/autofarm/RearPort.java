package dev.sdesolator.lazyacres.autofarm;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.fabricmc.fabric.api.transfer.v1.item.ItemStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.base.CombinedStorage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/** An ordered group behind a single inlet. The first device is the one touching the farm. */
record RearPort(Direction face, Outlet outlet, List<Device> devices) {
    enum Outlet {
        BACK, LEFT, RIGHT;

        Direction direction(Direction facing) {
            return switch (this) {
                case BACK -> facing.getOpposite();
                case LEFT -> facing.getCounterClockWise();
                case RIGHT -> facing.getClockWise();
            };
        }
    }

    private static final Outlet[] PORTS = Outlet.values();
    private static final boolean HAS_OPAC = FabricLoader.getInstance().isModLoaded("openpartiesandclaims");

    static boolean loadedAround(ServerLevel level, BlockPos pos) {
        var chunks = level.getChunkSource();
        for (int x = (pos.getX() - 1) >> 4; x <= (pos.getX() + 1) >> 4; x++) {
            for (int z = (pos.getZ() - 1) >> 4; z <= (pos.getZ() + 1) >> 4; z++) {
                if (chunks.getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    static boolean allowed(ServerLevel level, BlockPos machine, BlockPos pos) {
        // Only a missing mod bypasses claims. A broken API still fails the current operation.
        return !HAS_OPAC || Opac.allowed(level, machine, pos);
    }

    // Keep OPAC types out of the class loaded on every farm, including vanilla-only servers.
    private static final class Opac {
        static boolean allowed(ServerLevel level, BlockPos machine, BlockPos pos) {
            var api = xaero.pac.common.server.api.OpenPACServerAPI.get(level.getServer());
            if (api == null) return false;
            var claims = api.getServerClaimsManager();
            if (claims == null) return false;
            var dim = level.dimension().identifier();
            var target = claims.get(dim, pos);
            if (target == null) return true;
            var origin = claims.get(dim, machine);
            return origin != null && origin.getPlayerId() != null
                    && origin.getPlayerId().equals(target.getPlayerId())
                    && origin.getSubConfigIndex() == target.getSubConfigIndex();
        }
    }

    private record Device(BlockPos pos, Direction inlet, BlockState state, BlockEntity entity,
                          BlockPos other, BlockEntity partner) {
        boolean sameDevice(Device otherDevice) {
            return pos.equals(otherDevice.pos) && inlet == otherDevice.inlet
                    && state.is(otherDevice.state.getBlock()) && entity == otherDevice.entity
                    && partner == otherDevice.partner && Objects.equals(other, otherDevice.other);
        }

        private static boolean unopened(BlockEntity block) {
            return block instanceof RandomizableContainer box && box.getLootTable() != null;
        }

        boolean unopened() {
            return unopened(entity) || unopened(partner);
        }
    }

    // Short-lived handles. Never retain an adapter across attempts or across a world write.
    static final class Output {
        RearPort port;
        Storage<ItemVariant> storage;
        private boolean expanded;
        private final FarmNetwork network;
        private final FarmNetwork group;
        private final FarmNetwork.Target end;
        private final int remaining;
        private Output next;
        private boolean checked;

        private Output(RearPort port, Storage<ItemVariant> storage, FarmNetwork network,
                       FarmNetwork group, FarmNetwork.Target end, int remaining) {
            this.port = port;
            this.storage = storage;
            this.network = network;
            this.group = group;
            this.end = end;
            this.remaining = remaining;
        }

        boolean valid() {
            return network.valid() && (group == null || group.valid());
        }

        Output next(ServerLevel level, BlockPos origin) {
            if (!checked) {
                next = writable(ports(level, origin, network, end, port.face, remaining), level, origin);
                checked = true;
            }
            return next;
        }

        // Most harvests fit in the first box. Open the rest of this group only
        // between transactions, when the direct dry run actually needed more room.
        boolean expand(ServerLevel level, BlockPos origin) {
            if (group == null || expanded || !valid()) return false;
            expanded = true;
            var first = new Part(port.devices.getFirst(), storage);
            if (group.links(first.device.pos).isEmpty()) return false;
            var devices = new ArrayList<Device>(port.devices);
            var stores = new ArrayList<Storage<ItemVariant>>();
            stores.add(storage);
            var connected = new LongOpenHashSet();
            var queue = new ArrayDeque<BlockPos>();
            first.mark(connected, queue);
            while (!queue.isEmpty()) {
                var at = queue.removeFirst();
                for (var step : group.links(at)) {
                    var next = at.relative(step);
                    if (connected.contains(next.asLong())) continue;
                    var part = open(level, origin, next, step.getOpposite());
                    if (part == null || !part.writable()) continue;
                    part.mark(connected, queue);
                    devices.add(part.device);
                    stores.add(part.storage);
                }
            }
            if (devices.size() == 1) return false;
            port = new RearPort(port.face, port.outlet, List.copyOf(devices));
            storage = new CombinedStorage<>(stores);
            return true;
        }

        boolean matches(RearPort selected, ServerLevel level, BlockPos origin) {
            if (port.outlet != selected.outlet || !port.devices.getFirst().sameDevice(selected.devices.getFirst())) {
                return false;
            }
            if (selected.devices.size() > 1) expand(level, origin);
            return selected.sameDevice(port);
        }

        boolean hasSpace(ServerLevel level, BlockPos origin) {
            return available() || (expand(level, origin) && available());
        }

        private boolean available() {
            // Never unpack loot for a status light.
            for (var device : port.devices) if (device.unopened()) return true;
            int budget = 64 * port.devices.size();
            int seen = 0;
            for (var view : storage) {
                if (++seen > budget || view.getAmount() < view.getCapacity()) return true;
            }
            // An insert-only network can expose no views.
            return seen == 0;
        }
    }

    static Output find(ServerLevel level, BlockPos origin, Direction face, boolean vertical) {
        var network = FarmNetwork.farms(level, origin, face, vertical);
        if (network == null) return null;
        var local = ports(level, origin, network, network.local(origin), face, 0);
        if (local != null) return writable(local, level, origin);
        for (var end : network.order(level, origin, origin)) {
            var port = ports(level, origin, network, end, face, 0);
            // Once a farm has an outlet, only that farm's other ports are alternatives.
            if (port != null) return writable(port, level, origin);
        }
        return null;
    }

    private static Output writable(Output output, ServerLevel level, BlockPos origin) {
        if (output == null || (output.storage != null && output.storage.supportsInsertion())) return output;
        return output.next(level, origin);
    }

    private static Output ports(ServerLevel level, BlockPos origin, FarmNetwork network,
                                FarmNetwork.Target end, Direction face, int start) {
        var node = end.node();
        for (int i = start; i < PORTS.length; i++) {
            if (!network.valid()) return null;
            int bit = 1 << i;
            if (((node.outlets | node.pending) & bit) == 0) continue;
            var outlet = PORTS[i];
            var side = outlet.direction(face);
            var pos = end.pos().relative(side);
            var first = open(level, origin, pos, side.getOpposite());
            // A denied or unloaded face is not evidence of a missing provider.
            if (first == null) continue;
            network.resolved(node, bit, first.storage != null);
            if (first.storage == null && !(first.device.entity instanceof Container)) continue;
            FarmNetwork group = null;
            // Any valid direct output still works. Only storage blocks share overflow.
            if (first.writable() && first.device.entity instanceof Container
                    && FarmNetwork.groupable(first.device.state)) {
                group = FarmNetwork.storage(level, origin, pos);
            }
            var port = new RearPort(face, outlet, List.of(first.device));
            return new Output(port, first.storage, network, group, end, i + 1);
        }
        return null;
    }

    private record Part(Device device, Storage<ItemVariant> storage) {
        boolean writable() {
            return storage != null && storage.supportsInsertion();
        }

        void mark(LongOpenHashSet connected, ArrayDeque<BlockPos> queue) {
            if (connected.add(device.pos.asLong())) queue.addLast(device.pos);
            if (device.other != null && connected.add(device.other.asLong())) queue.addLast(device.other);
        }
    }

    private static Part open(ServerLevel level, BlockPos origin, BlockPos pos, Direction inlet) {
        var chunks = level.getChunkSource();
        var chunk = chunks.getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !loadedAround(level, pos) || !allowed(level, origin, pos)) return null;
        var state = chunk.getBlockState(pos);
        if (state.isAir() || state.getBlock() instanceof AutoFarmBlock) return null;
        BlockPos other = null;
        BlockEntity partner = null;
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            other = ChestBlock.getConnectedBlockPos(pos, state);
            if (!loadedAround(level, other) || !allowed(level, origin, other)) return null;
            var second = chunks.getChunkNow(other.getX() >> 4, other.getZ() >> 4);
            if (second == null) return null;
            var mate = second.getBlockState(other);
            if (!mate.is(state.getBlock()) || mate.getValue(ChestBlock.TYPE) == ChestType.SINGLE
                    || !ChestBlock.getConnectedBlockPos(other, mate).equals(pos)) return null;
            partner = second.getBlockEntity(other);
            if (!(partner instanceof Container) || partner.isRemoved()) return null;
        }
        var entity = chunk.getBlockEntity(pos);
        if ((entity != null && entity.isRemoved()) || (other != null && !(entity instanceof Container))) return null;
        var storage = ItemStorage.SIDED.find(level, pos, state, entity, inlet);
        return new Part(new Device(pos, inlet, state, entity, other, partner), storage);
    }

    // A barrel may open, but every selected inventory and chest half must still be the same.
    boolean sameDevice(RearPort port) {
        if (port == null || face != port.face || outlet != port.outlet || devices.size() != port.devices.size()) return false;
        for (int i = 0; i < devices.size(); ++i) if (!devices.get(i).sameDevice(port.devices.get(i))) return false;
        return true;
    }

    interface Watch {
        boolean changed(Storage<ItemVariant> current);
    }

    // Compare small vanilla containers directly instead of enumerating their Fabric storage views.
    private static Watch watchContainer(Container box) {
        var saved = new ItemStack[box.getContainerSize()];
        for (int i = 0; i < saved.length; i++) saved[i] = box.getItem(i).copy();
        return ignored -> {
            if (box.getContainerSize() != saved.length) return true;
            for (int i = 0; i < saved.length; i++) {
                if (!ItemStack.matches(saved[i], box.getItem(i))) return true;
            }
            return false;
        };
    }

    Watch watch(Storage<ItemVariant> storage) {
        if (devices.size() == 1 && devices.getFirst().entity instanceof Container box && box.getContainerSize() <= 64
                && (devices.getFirst().other == null || devices.getFirst().partner instanceof Container)) {
            var first = watchContainer(box);
            if (devices.getFirst().other == null) return first;
            var second = watchContainer((Container) devices.getFirst().partner);
            return current -> first.changed(current) || second.changed(current);
        }
        // Fabric's default getVersion() changes even on read. Bound the work on networks with
        // many views. Changes outside this prefix are picked up on the next full retry.
        record Slot(ItemVariant item, long amount, long capacity) {}
        var slots = new ArrayList<Slot>();
        for (var view : storage) {
            slots.add(new Slot(view.getResource(), view.getAmount(), view.getCapacity()));
            if (slots.size() == 64) break;
        }
        return current -> {
            if (!current.supportsInsertion()) return true;
            int i = 0;
            for (var view : current) {
                if (i == slots.size()) return true;
                var slot = slots.get(i++);
                if (slot.amount != view.getAmount() || slot.capacity != view.getCapacity()
                        || !slot.item.equals(view.getResource())) return true;
                if (i == 64) break;
            }
            return i != slots.size();
        };
    }
}
