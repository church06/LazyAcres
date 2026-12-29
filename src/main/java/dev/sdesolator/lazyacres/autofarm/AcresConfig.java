package dev.sdesolator.lazyacres.autofarm;

import dev.sdesolator.lazyacres.greenhouse.GreenhouseConfig;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/** Import missing greenhouse settings once, without rewriting administrator settings. */
public final class AcresConfig {
    static int maxNetworkSize;
    private static final String IMPORTED = "greenhouse_imported";
    private final Path file;
    private final Properties current = new Properties();
    private final StringBuilder additions = new StringBuilder();
    private final String original; // null only if the main file could not be read safely
    private final boolean importComplete;
    private Properties legacy;
    private boolean legacyReadable = true;
    private int imported;

    private AcresConfig(Path directory) {
        file = directory.resolve("lazy_acres.properties");
        original = read(file, current, "Using defaults in memory and leaving the main file unchanged");
        importComplete = parseFlag(IMPORTED, current.getProperty(IMPORTED), false);
    }

    static int load(Path directory) {
        var config = new AcresConfig(directory);
        int radius = config.number("radius", 4, 1, 7);
        // Leave any old max_relay_hops line untouched, including 0. It no longer limits distance.
        maxNetworkSize = config.number("max_network_size", 256, 1, 1024);
        GreenhouseConfig.load(config);
        config.save();
        return radius;
    }

    private static String read(Path path, Properties values, String onFailure) {
        try {
            if (Files.notExists(path)) return "";
            String text = Files.readString(path);
            values.load(new StringReader(text.startsWith("\uFEFF") ? text.substring(1) : text));
            return text;
        } catch (IOException | IllegalArgumentException error) {
            values.clear(); // Properties.load can leave partially parsed entries.
            LazyAcres.LOGGER.warn("Cannot read {} ({}: {}). {}", path, error.getClass().getSimpleName(),
                    error.getMessage(), onFailure);
            return null;
        }
    }

    private String value(String key) {
        String currentValue = current.getProperty(key);
        if (currentValue != null || original == null || importComplete || !key.startsWith("greenhouse_")) {
            return currentValue;
        }
        if (legacy == null) {
            legacy = new Properties();
            legacyReadable = read(file.resolveSibling("greenhouse_seasons.properties"), legacy,
                    "Deferring greenhouse import until restart. Farm settings can still be saved") != null;
        }
        String old = legacy.getProperty(key.substring("greenhouse_".length()));
        if (old != null) imported++;
        return old;
    }

    private void addMissing(String key, Object value) {
        if (current.containsKey(key) || (!legacyReadable && key.startsWith("greenhouse_"))) return;
        additions.append(key).append('=').append(value).append('\n');
    }

    public int number(String key, int fallback, int min, int max) {
        String text = value(key);
        int value = Math.clamp(fallback, min, max);
        if (text != null) {
            try {
                int requested = Integer.parseInt(text.trim());
                value = Math.clamp(requested, min, max);
                if (value != requested) LazyAcres.LOGGER.warn("Clamped {} from {} to {}", key, requested, value);
            } catch (NumberFormatException e) {
                LazyAcres.LOGGER.warn("Bad number for {}, using {}", key, value);
            }
        }
        addMissing(key, value);
        return value;
    }

    public double decimal(String key, double fallback, double min, double max) {
        String text = value(key);
        double value = Math.clamp(fallback, min, max);
        if (text != null) {
            try {
                double requested = Double.parseDouble(text.trim());
                if (!Double.isFinite(requested)) throw new NumberFormatException();
                value = Math.clamp(requested, min, max);
                if (value != requested) LazyAcres.LOGGER.warn("Clamped {} from {} to {}", key, requested, value);
            } catch (NumberFormatException e) {
                LazyAcres.LOGGER.warn("Bad number for {}, using {}", key, value);
            }
        }
        addMissing(key, value);
        return value;
    }

    public boolean flag(String key, boolean fallback) {
        boolean value = parseFlag(key, value(key), fallback);
        addMissing(key, value);
        return value;
    }

    private static boolean parseFlag(String key, String text, boolean fallback) {
        if (text == null) return fallback;
        return switch (text.trim()) {
            case "true" -> true;
            case "false" -> false;
            default -> {
                LazyAcres.LOGGER.warn("Expected true or false for {}, using {}", key, fallback);
                yield fallback;
            }
        };
    }

    private void save() {
        if (original == null) return;
        // Persist the marker atomically with the values, including on upgrades with all nine keys.
        if (!importComplete && legacyReadable) additions.append(IMPORTED).append("=true\n");
        if (additions.isEmpty()) return;
        try {
            Files.createDirectories(file.getParent());
            var temp = Files.createTempFile(file.getParent(), "lazy_acres-", ".tmp");
            try {
                String eol = original.contains("\r\n") ? "\r\n" : "\n";
                String header = original.isEmpty()
                        ? "# Lazy Acres radius (1-7), network size (1-1024) and greenhouse settings. Restart to apply changes." : original;
                if (!header.endsWith("\n") && !header.endsWith("\r")) header += eol;
                if (header.endsWith("\\" + eol)) header += eol; // end any continued property
                Files.writeString(temp, header + additions.toString().replace("\n", eol));
                try {
                    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            if (imported > 0) LazyAcres.LOGGER.info("Imported {} settings from greenhouse_seasons.properties into {}", imported, file);
        } catch (IOException error) {
            LazyAcres.LOGGER.warn("Cannot update {}, using settings in memory", file, error);
        }
    }
}
