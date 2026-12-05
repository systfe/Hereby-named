package dev.herebynamed.client;

import dev.herebynamed.domain.ChunkCell;
import java.util.function.Supplier;

public interface SurfaceSource {
    record Sample(String biome, boolean loading, int height, boolean water) {
        public Sample(String biome, boolean loading) {
            this(biome, loading, Integer.MIN_VALUE, false);
        }

        public static final Sample UNKNOWN = new Sample(null, false);
        public static final Sample LOADING = new Sample(null, true);
    }

    String hostId();

    /** Non-null world/map identity when available for {@code dimension}; null when unavailable. */
    String mapIdentity(String dimension);

    Sample sample(String dimension, ChunkCell cell, boolean load);

    default Supplier<ChunkCell> discover(String dimension) {
        return () -> null;
    }
}
