package dev.sdesolator.lazyacres.autofarm;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;

/** Dedicated-server thread only. Aggregate by fault across machines and dimensions. */
final class FarmWarnings {
    private static final long WINDOW = 5 * 60 * 20L;
    private record Fault(String phase, String type, List<StackTraceElement> frames, String fallback) {
        static Fault of(String phase, Throwable error) {
            var frames = Arrays.stream(error.getStackTrace())
                    .filter(f -> !f.getClassName().startsWith("java.") && !f.getClassName().startsWith("jdk."))
                    .limit(3).toList();
            String fallback = "";
            if (frames.isEmpty()) {
                var message = error.getMessage();
                if (message != null) {
                    int count = Math.min(80, message.codePointCount(0, message.length()));
                    fallback = message.substring(0, message.offsetByCodePoints(0, count));
                }
            }
            return new Fault(phase, error.getClass().getName(), frames, fallback);
        }
    }
    private record Window(long start, Set<GlobalPos> machines) {
        boolean expired(long now) {
            return now < start || now - start >= WINDOW;
        }
    }

    private static final Map<Fault, Window> faults = new HashMap<>();
    private static final Fault RELAY_LIMIT = new Fault("farm network", "size limit", List.of(), "");
    private static final Fault GROUP_LIMIT = new Fault("storage group", "size limit", List.of(), "");

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (faults.isEmpty() || server.getTickCount() % 20 != 0) return;
            long now = server.overworld().getGameTime();
            faults.entrySet().removeIf(entry -> {
                if (!entry.getValue().expired(now)) return false;
                summarize(entry.getKey(), entry.getValue());
                return true;
            });
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            faults.forEach(FarmWarnings::summarize);
            faults.clear();
        });
    }

    static void log(ServerLevel level, BlockPos machine, BlockPos target, String phase, Throwable error) {
        if (firstInWindow(level, machine, Fault.of(phase, error))) {
            LazyAcres.LOGGER.warn("Lazy Acres at {} ({}), {} at {}. Same error muted server-wide for 5 minutes",
                    machine, level.dimension().identifier(), phase, target, error);
        }
    }

    static void limit(ServerLevel level, BlockPos machine, int limit, boolean storage) {
        var key = storage ? GROUP_LIMIT : RELAY_LIMIT;
        if (firstInWindow(level, machine, key)) {
            LazyAcres.LOGGER.warn("Lazy Acres {} exceeds {} blocks at {} ({}). {} Muted server-wide for 5 minutes.",
                    key.phase(), limit, machine, level.dimension().identifier(),
                    storage ? "Using only the directly attached inventory." : "Using only each farm's own outlets.");
        }
    }

    private static boolean firstInWindow(ServerLevel level, BlockPos machine, Fault key) {
        long now = level.getServer().overworld().getGameTime();
        var window = faults.get(key);
        boolean first = window == null || window.expired(now);
        if (first) {
            if (window != null) summarize(key, window);
            window = new Window(now, new HashSet<>());
            faults.put(key, window);
        }
        window.machines().add(GlobalPos.of(level.dimension(), machine));
        return first;
    }

    private static void summarize(Fault key, Window window) {
        if (key == RELAY_LIMIT || key == GROUP_LIMIT) {
            LazyAcres.LOGGER.info("Lazy Acres {} limit affected {} distinct machine(s)", key.phase(), window.machines().size());
            return;
        }
        LazyAcres.LOGGER.info("Lazy Acres {} {} at {} affected {} distinct machine(s)",
                key.phase(), key.type(), key.frames().isEmpty() ? "unknown site" : key.frames(), window.machines().size());
    }
}
