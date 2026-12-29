package dev.sdesolator.lazyacres.autofarm;

import dev.sdesolator.lazyacres.autofarm.AutoFarmBlock.Status;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

final class AutoFarmEntity extends BlockEntity {
    private static final int CHECKS_PER_TICK = 6;
    private static final int CHANGE_CHECK = 10;
    private static final int IDLE_OUTPUT_CHECK = 20;
    private static final String SCAN_FORWARD = "scan_forward";
    // New machines each own one lane. A missing marker means the old centered square.
    private boolean scanForward = true;
    private Direction scanFacing;
    private final Map<BlockPos, Harvest> pending = new HashMap<>();
    private final Map<BlockPos, Crops.Plan> emptyTables = new HashMap<>();
    private int lootGeneration = LazyAcres.lootGeneration;
    private int cursor;
    private int sleep;
    private int idleDelay;
    private boolean collected;
    private Wait waiting;
    private int untilOutputCheck;
    private Status indication;
    private BlockPos refusedAt;

    private enum Visit { SKIPPED, COLLECTED, NO_OUTPUT }

    // Only blocked batches need snapshots. Remember every candidate on the selected
    // farm, so freeing a side slot wakes the source even when the back is unchanged.
    private record Wait(RearPort port, RearPort.Watch contents, Wait more) {
        private static final Wait MISSING = new Wait(null, null, null);

        static Wait capture(ServerLevel level, BlockPos origin, RearPort.Output current) {
            if (current == null) return MISSING;
            current.expand(level, origin);
            return new Wait(current.port, current.port.watch(current.storage),
                    capture(level, origin, current.next(level, origin)));
        }

        boolean changed(ServerLevel level, BlockPos origin, RearPort.Output current) {
            if (current == null) return port != null;
            if (port == null) return true;
            current.expand(level, origin);
            return !Objects.equals(port, current.port) || contents.changed(current.storage)
                    || more.changed(level, origin, current.next(level, origin));
        }
    }

    AutoFarmEntity(BlockPos pos, BlockState state) {
        super(LazyAcres.type, pos, state);
        scanFacing = state.getValue(AutoFarmBlock.FACING);
        sleep = Math.floorMod(pos.hashCode(), 20);
        untilOutputCheck = sleep + 1;
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        scanForward = input.getBooleanOr(SCAN_FORWARD, false);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putBoolean(SCAN_FORWARD, scanForward);
    }

    static void tick(Level level, BlockPos pos, BlockState state, AutoFarmEntity farm) {
        if (!(level instanceof ServerLevel server)) return;
        var facing = state.getValue(AutoFarmBlock.FACING);
        farm.indication = null;
        try {
            farm.untilOutputCheck--;
            farm.step(server, facing);
            // Active farms already know the answer. Check an idle route at most once a second.
            if (farm.indication == null && farm.untilOutputCheck <= 0 && !farm.isRemoved()) {
                farm.preview(server, farm.output(server, facing));
            }
        } catch (Exception | LinkageError | AssertionError error) {
            farm.warn(server, pos, "output check", error);
            farm.waiting = null;
            farm.indication = Status.BLOCKED;
        }
        // Publish at most once, after all storage transactions and any rollback have finished.
        if (farm.indication == null || farm.isRemoved()) return;
        farm.untilOutputCheck = IDLE_OUTPUT_CHECK;
        try {
            var live = farm.getBlockState();
            if (live.getValue(AutoFarmBlock.STATUS) != farm.indication && farm.active(server, facing)) {
                server.setBlock(pos, live.setValue(AutoFarmBlock.STATUS, farm.indication),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        } catch (Exception | LinkageError | AssertionError error) {
            farm.warn(server, pos, "indicator", error);
        }
    }

    boolean singleLane() {
        return scanForward;
    }

    // Both the initial check and the pre-commit check use the initiating farm's
    // saved scan mode. Legacy centered farms keep their horizontal-only routes.
    RearPort.Output findOutput(ServerLevel level, Direction facing) {
        return RearPort.find(level, worldPosition, facing, scanForward);
    }

    private RearPort.Output output(ServerLevel level, Direction facing) {
        try {
            var current = findOutput(level, facing);
            if (current != null) return current;
        } catch (Exception | LinkageError | AssertionError error) {
            warn(level, worldPosition, "output check", error);
        }
        indication = Status.BLOCKED;
        return null;
    }

    private void preview(ServerLevel level, RearPort.Output current) {
        // Spare slots do not imply that a filter will accept the batch it just rejected.
        while (current != null && refusedAt == null) {
            if (current.hasSpace(level, worldPosition)) {
                indication = Status.OK;
                return;
            }
            current = current.next(level, worldPosition);
        }
        indication = Status.BLOCKED;
    }

    private void step(ServerLevel level, Direction facing) {
        if (scanFacing != facing) {
            // A refused cell can fall outside the new field. Recheck the outlets and
            // restart the sweep, keeping previously rolled batches keyed by crop.
            scanFacing = facing;
            refusedAt = null;
            waiting = null;
            collected = false;
            cursor = sleep = idleDelay = untilOutputCheck = 0;
        }
        if (lootGeneration != LazyAcres.lootGeneration) {
            // Retry broken tables, but do not give a previously rolled crop another draw.
            emptyTables.clear();
            lootGeneration = LazyAcres.lootGeneration;
            waiting = null;
            collected = false;
            cursor = idleDelay = 0;
            sleep = Math.floorMod(worldPosition.hashCode(), 20);
        }
        if (sleep > 0) {
            sleep--;
            if (waiting == null || sleep % CHANGE_CHECK != 0) return;
            var current = output(level, facing);
            if (current == null) {
                waiting = Wait.MISSING;
                return;
            }
            if (!waiting.changed(level, worldPosition, current)) {
                indication = Status.BLOCKED;
                return;
            }
            preview(level, current);
            sleep = idleDelay = 0;
        }
        // One sweep has a single forward-only cursor. A filter rejecting wheat must not
        // make a hopper wake us at the same wheat forever while carrots sit behind it.
        if (cursor == 0) waiting = null;
        int r = LazyAcres.radius;
        int length = 2 * r + 1;
        int columns = scanForward ? length : length * length;
        for (int i = 0; i < CHECKS_PER_TICK; i++) {
            int index = cursor++;
            int column = index / 3;
            int dy = index % 3 - 1;
            var target = scanForward
                    ? worldPosition.offset(facing.getStepX() * (column + 1), dy, facing.getStepZ() * (column + 1))
                    : worldPosition.offset(column % length - r, dy, column / length - r);
            Visit result = Visit.SKIPPED;
            try {
                result = visit(level, target, facing, dy == -1);
            } catch (Exception | LinkageError | AssertionError error) {
                warn(level, target, "harvest", error);
            }
            if (result == Visit.COLLECTED) {
                collected = true;
                idleDelay = 0;
                waiting = null;
            }
            if (result == Visit.NO_OUTPUT || cursor == columns * 3) {
                // One missing route applies to the whole field. Wake early on a new
                // outlet, but keep scanning past filters that rejected just one batch.
                cursor = 0;
                if (result == Visit.NO_OUTPUT || !collected) {
                    idleDelay = Math.min(200, Math.max(20, idleDelay * 2));
                    sleep = idleDelay;
                }
                collected = false;
                return;
            }
            if (result == Visit.COLLECTED || isRemoved()) return;
        }
    }

    boolean active(ServerLevel level, Direction face) {
        var chunk = level.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return !isRemoved() && chunk != null && chunk.getBlockEntity(worldPosition) == this
                && getBlockState().getValue(AutoFarmBlock.FACING) == face;
    }

    private Visit visit(ServerLevel level, BlockPos target, Direction facing, boolean lowest) {
        // Expire the refusal on revisiting the scanned cell. A tall crop's loot key may
        // be outside the scan altogether, even after a player removes the upper stem.
        if (target.equals(refusedAt)) refusedAt = null;
        if (!level.isInWorldBounds(target)) return Visit.SKIPPED;
        var chunk = level.getChunkSource().getChunkNow(target.getX() >> 4, target.getZ() >> 4);
        if (chunk == null) return Visit.SKIPPED;
        var crop = chunk.getBlockState(target);
        var kind = crop.isAir() ? null : Crops.of(crop);
        if (kind == null || !kind.mature(chunk, target, crop)) {
            pending.remove(target);
            emptyTables.remove(target);
            return Visit.SKIPPED;
        }
        if (kind == Crops.COLUMN && !lowest && chunk.getBlockState(target.below()).is(crop.getBlock())) return Visit.SKIPPED;
        if (!RearPort.allowed(level, worldPosition, target)) return Visit.SKIPPED;
        var plan = kind.plan(level, chunk, target, crop);
        if (plan == null || (plan.removing() && !RearPort.loadedAround(level, target))) return Visit.SKIPPED;

        var key = plan.key();
        if (plan.equals(emptyTables.get(key))) return Visit.SKIPPED;
        emptyTables.remove(key);
        var harvest = pending.get(key);
        if (harvest != null && !plan.sameCrop(harvest.plan())) {
            pending.remove(key);
            harvest = null;
        }
        var targetPort = output(level, facing);
        if (targetPort == null) {
            waiting = Wait.MISSING;
            return Visit.NO_OUTPUT;
        }
        if (harvest == null || !plan.equals(harvest.plan())) {
            harvest = plan.roll(level, harvest);
            if (harvest == null) {
                emptyTables.put(key, plan);
                if (untilOutputCheck <= 0 && indication == null) preview(level, targetPort);
                return Visit.SKIPPED;
            }
            // A healthy zero is a real result, unlike the no-table verdict above. Neither
            // a failed attempt nor changing the output should give this crop another roll.
            pending.put(key, harvest);
        }
        Harvest.Result result;
        try {
            result = harvest.tryHarvest(this, level, chunk, targetPort);
        } catch (Exception | LinkageError | AssertionError error) {
            // In particular, a broken adapter may claim free slots but fail on insert.
            refusedAt = target;
            indication = Status.BLOCKED;
            throw error;
        }
        if (result == Harvest.Result.COLLECTED) {
            pending.remove(key);
            refusedAt = null;
            indication = Status.OK;
            return Visit.COLLECTED;
        }
        if (result == Harvest.Result.BLOCKED || result == Harvest.Result.CAPACITY_CHANGED) {
            refusedAt = target;
            indication = Status.BLOCKED;
            // After a real write and rollback the original adapters may already be stale.
            if (result == Harvest.Result.BLOCKED && !collected && waiting == null) {
                waiting = Wait.capture(level, worldPosition, targetPort);
            }
        }
        return Visit.SKIPPED;
    }

    void warn(ServerLevel level, BlockPos pos, String phase, Throwable error) {
        FarmWarnings.log(level, worldPosition, pos, phase, error);
    }
}
