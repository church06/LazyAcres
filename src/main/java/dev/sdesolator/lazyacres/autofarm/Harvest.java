package dev.sdesolator.lazyacres.autofarm;

import java.util.List;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;

/** A single drop roll. All inventory transactions are closed before the next world write. */
record Harvest(Crops.Plan plan, List<ItemStack> cropItems, List<ItemStack> items) {
    enum Result { COLLECTED, BLOCKED, CAPACITY_CHANGED, SKIPPED }

    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private boolean insert(Storage<ItemVariant> storage, Transaction tx) {
        for (var item : items) {
            if (storage.insert(ItemVariant.of(item), item.getCount(), tx) != item.getCount()) return false;
        }
        return true;
    }

    Result tryHarvest(AutoFarmEntity farm, ServerLevel level, LevelChunk chunk, RearPort.Output first) {
        // One roll and at most one world edit. A failed single-box trial can retry the whole connected group.
        // Close the trial before even looking up the next container.
        var selected = first;
        while (selected != null) {
            try (var tx = Transaction.openOuter()) {
                boolean fits = insert(selected.storage, tx);
                tx.abort();
                if (fits) break;
            }
            if (!selected.valid()) return Result.SKIPPED;
            if (!selected.expand(level, farm.getBlockPos())) selected = selected.next(level, farm.getBlockPos());
        }
        if (selected == null) return Result.BLOCKED;

        if (!selected.valid() || !matches(chunk, false)) return Result.SKIPPED;
        var preview = plan.removing() ? new CoverCheck(level, plan.edits()) : null;
        if (preview != null) {
            for (var edit : plan.edits()) {
                if (edit.after().isAir() && !preview.safeSides(edit)) return Result.SKIPPED;
            }
        }
        var attempt = new Attempt(farm, level, chunk, selected.port);
        try {
            if (!attempt.write(preview)) return Result.SKIPPED;
            var result = attempt.finish();
            if (result != Result.COLLECTED) return result;
        } catch (Exception | LinkageError | AssertionError error) {
            if (!attempt.committed) throw error;
            // Fabric may throw from a final notification after the storage has committed.
            // Restoring the plant in that case would duplicate the entire harvest.
            farm.warn(level, plan.key(), "committed storage notification", error);
        } finally {
            if (!attempt.committed) attempt.restore();
        }
        attempt.afterBreak();
        return Result.COLLECTED;
    }

    private boolean matches(LevelChunk chunk, boolean after) {
        for (var edit : plan.edits()) {
            if (chunk.getBlockState(edit.pos()) != (after ? edit.after() : edit.before())) return false;
        }
        return true;
    }

    private final class Attempt {
        private final AutoFarmEntity farm;
        private final ServerLevel level;
        private final LevelChunk chunk;
        private final RearPort port;
        private boolean committed;

        Attempt(AutoFarmEntity farm, ServerLevel level, LevelChunk chunk, RearPort port) {
            this.farm = farm;
            this.level = level;
            this.chunk = chunk;
            this.port = port;
        }

        boolean write(CoverCheck preview) {
            var edits = plan.edits();
            // Reset a stem before detaching its crown. A mature corn root would otherwise
            // break when the upper cells disappear. Remove attachments from the top down.
            int firstAir = edits.getFirst().after().isAir() ? 0 : 1;
            if (firstAir == 1 && !set(0, QUIET, Block.UPDATE_LIMIT)) return false;
            // Mature corn's middle cell breaks itself when it sees an empty crown.
            // Send the usual block update, but defer that one shape propagation until
            // the middle cell is also gone, or vanilla will drop it and run its hook.
            int crown = plan.kind() == Crops.CORN ? plan.cropCells() - 1 : -1;
            for (int i = edits.size() - 1; i >= firstAir; i--) {
                // An earlier write can add a new attachment beside the next cell.
                if ((firstAir == 1 || i < edits.size() - 1) && !preview.safeSides(edits.get(i))) return false;
                if (!set(i, Block.UPDATE_ALL, i == crown ? 0 : Block.UPDATE_LIMIT)) return false;
            }
            if (crown >= 0) {
                var top = edits.get(crown);
                top.after().updateNeighbourShapes(level, top.pos(), Block.UPDATE_CLIENTS);
            }
            return matches(chunk, true);
        }

        boolean set(int index, int flags, int depth) {
            var edit = plan.edits().get(index);
            var current = chunk.getBlockState(edit.pos());
            if (current == edit.after()) return true; // already changed by a neighbour update
            // A loot, storage or neighbour callback might have placed a new cover since the preview.
            if (edit.after().isAir()) {
                var above = chunk.getBlockState(edit.pos().above());
                if (index == plan.edits().size() - 1 ? above != plan.roof() : !above.isAir()) return false;
            }
            return current == edit.before() && level.setBlock(edit.pos(), edit.after(), flags, depth);
        }

        Result finish() {
            // Neighbour updates and third-party hooks can change permissions or replace the output.
            if (!farm.active(level, port.face()) || !RearPort.allowed(level, farm.getBlockPos(), plan.key())) {
                return Result.SKIPPED;
            }
            // Resolve again from the original machine. Topology may be cached, permissions and handles never are.
            var current = farm.findOutput(level, port.face());
            while (current != null && !current.matches(port, level, farm.getBlockPos())) {
                current = current.next(level, farm.getBlockPos());
            }
            if (current == null || !current.valid()) return Result.SKIPPED;
            try (var tx = Transaction.openOuter()) {
                // Capacity changed after the dry run. Restore and retry with a fresh
                // route rather than falling through to a second port after a world edit.
                if (!insert(current.storage, tx)) return Result.CAPACITY_CHANGED;
                if (!current.valid() || !matches(chunk, true)) return Result.SKIPPED;
                tx.addCloseCallback((context, result) -> committed = result.wasCommitted());
                tx.commit();
                return Result.COLLECTED;
            }
        }

        void restore() {
            // A failed write may already have changed the world. Rebuild from the bottom
            // and verify each support before proceeding, including after a thrown setBlock.
            var first = plan.edits().getFirst();
            if (plan.kind() == Crops.COLUMN && !chunk.getBlockState(first.pos().below()).is(first.before().getBlock())) {
                reportObstruction(first);
                return;
            }
            for (var edit : plan.edits()) {
                for (int pass = 0; pass < 2 && chunk.getBlockState(edit.pos()) == edit.after(); pass++) {
                    try {
                        level.setBlock(edit.pos(), edit.before(), Block.UPDATE_ALL);
                    } catch (Exception | LinkageError | AssertionError error) {
                        farm.warn(level, edit.pos(), "restore", error);
                    }
                }
                if (chunk.getBlockState(edit.pos()) != edit.before()) {
                    reportObstruction(edit);
                    return;
                }
            }
        }

        private void reportObstruction(Crops.Edit blocked) {
            // A replacement may already have paid out. Do not start another inventory
            // transaction or create item entities for any covers we could not put back.
            StringBuilder missing = new StringBuilder();
            for (int i = plan.cropCells(); i < plan.edits().size(); i++) {
                var cover = plan.edits().get(i);
                if (chunk.getBlockState(cover.pos()) != cover.before()) {
                    missing.append(" unrestored cover ").append(cover.before()).append(" at ").append(cover.pos());
                }
            }
            farm.warn(level, blocked.pos(), missing.isEmpty() ? "incomplete restore" : "unrestored cover",
                    new IllegalStateException("Stopped column rollback at " + blocked.pos()
                            + " (found " + chunk.getBlockState(blocked.pos()) + ")." + missing));
        }

        void afterBreak() {
            // RCH calls this once on the clicked cell. Native picking has no break hook.
            if (plan.kind() == Crops.TOMATO || plan.kind() == Crops.BEAN) return;
            var click = plan.edits().getFirst();
            try {
                click.before().spawnAfterBreak(level, click.pos(), ItemStack.EMPTY, true);
            } catch (Exception | LinkageError | AssertionError error) {
                farm.warn(level, click.pos(), "post-harvest hook", error);
            }
        }
    }
}
