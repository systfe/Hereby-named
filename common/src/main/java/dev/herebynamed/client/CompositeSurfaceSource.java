package dev.herebynamed.client;

import dev.herebynamed.domain.ChunkCell;

import java.util.*;
import java.util.function.Supplier;

/**
 * Aggregates multiple registered cartographic hosts (e.g., Xaero + Diorama) so automatic
 * naming and terrain sampling seamlessly fall back across whichever host holds data for a chunk.
 */
final class CompositeSurfaceSource implements SurfaceSource {
    private final List<SurfaceSource> sources;

    CompositeSurfaceSource(List<SurfaceSource> sources) {
        this.sources = sources;
    }

    @Override
    public String hostId() {
        return "composite";
    }

    @Override
    public String mapIdentity(String dimension) {
        for (SurfaceSource source : sources) {
            String id = source.mapIdentity(dimension);
            if (id != null) return id;
        }
        return null;
    }

    @Override
    public Sample sample(String dimension, ChunkCell cell, boolean load) {
        boolean anyLoading = false;
        for (SurfaceSource source : sources) {
            Sample sample = source.sample(dimension, cell, load);
            if (sample != null) {
                if (sample.biome() != null) return sample;
                if (sample.loading()) anyLoading = true;
            }
        }
        return anyLoading ? Sample.LOADING : Sample.UNKNOWN;
    }

    @Override
    public Supplier<ChunkCell> discover(String dimension) {
        List<Supplier<ChunkCell>> iterators = new ArrayList<>();
        for (SurfaceSource source : sources) {
            if (source.mapIdentity(dimension) != null) {
                iterators.add(source.discover(dimension));
            }
        }
        if (iterators.isEmpty()) return () -> null;
        Set<ChunkCell> seen = new HashSet<>();
        return () -> {
            while (!iterators.isEmpty()) {
                Supplier<ChunkCell> head = iterators.get(0);
                ChunkCell cell = head.get();
                if (cell == null) {
                    iterators.remove(0);
                    continue;
                }
                if (seen.size() > 8192) seen.clear();
                if (seen.add(cell)) return cell;
            }
            return null;
        };
    }
}
