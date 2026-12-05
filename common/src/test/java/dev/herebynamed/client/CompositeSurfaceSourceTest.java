package dev.herebynamed.client;

import dev.herebynamed.domain.ChunkCell;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class CompositeSurfaceSourceTest {
    @Test
    void compositeSourceComplementsSamplesAndDiscoveryAcrossXaeroAndDiorama() {
        ChunkCell xaeroOnly = new ChunkCell(0, 0);
        ChunkCell dioramaOnly = new ChunkCell(5, 5);
        ChunkCell loadingCell = new ChunkCell(9, 9);

        SurfaceSource xaero = new SurfaceSource() {
            @Override
            public String hostId() { return "xaero"; }

            @Override
            public String mapIdentity(String dimension) {
                return "minecraft:overworld".equals(dimension) ? "xaero:world/dim0" : null;
            }

            @Override
            public Sample sample(String dimension, ChunkCell cell, boolean load) {
                if (xaeroOnly.equals(cell)) return new Sample("minecraft:plains", false, 68, false);
                if (loadingCell.equals(cell)) return Sample.LOADING;
                return Sample.UNKNOWN;
            }

            @Override
            public Supplier<ChunkCell> discover(String dimension) {
                Iterator<ChunkCell> it = List.of(xaeroOnly, loadingCell).iterator();
                return () -> it.hasNext() ? it.next() : null;
            }
        };

        SurfaceSource diorama = new SurfaceSource() {
            @Override
            public String hostId() { return "diorama"; }

            @Override
            public String mapIdentity(String dimension) {
                return "minecraft:overworld".equals(dimension) ? "diorama:world/dim0" : null;
            }

            @Override
            public Sample sample(String dimension, ChunkCell cell, boolean load) {
                if (dioramaOnly.equals(cell)) return new Sample("minecraft:forest", false, 72, false);
                return Sample.UNKNOWN;
            }

            @Override
            public Supplier<ChunkCell> discover(String dimension) {
                Iterator<ChunkCell> it = List.of(xaeroOnly, dioramaOnly).iterator();
                return () -> it.hasNext() ? it.next() : null;
            }
        };

        CompositeSurfaceSource composite = new CompositeSurfaceSource(List.of(xaero, diorama));
        assertEquals("xaero:world/dim0", composite.mapIdentity("minecraft:overworld"));
        assertNull(composite.mapIdentity("minecraft:the_nether"));

        assertEquals("minecraft:plains", composite.sample("minecraft:overworld", xaeroOnly, true).biome());
        assertEquals("minecraft:forest", composite.sample("minecraft:overworld", dioramaOnly, true).biome());
        assertTrue(composite.sample("minecraft:overworld", loadingCell, true).loading());
        assertEquals(SurfaceSource.Sample.UNKNOWN, composite.sample("minecraft:overworld", new ChunkCell(99, 99), true));

        List<ChunkCell> discovered = new ArrayList<>();
        Supplier<ChunkCell> gen = composite.discover("minecraft:overworld");
        ChunkCell next;
        while ((next = gen.get()) != null) discovered.add(next);
        assertEquals(List.of(xaeroOnly, loadingCell, dioramaOnly), discovered);
    }
}
