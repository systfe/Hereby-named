package dev.herebynamed.client;

import dev.herebynamed.domain.ChunkCell;
import dev.herebynamed.domain.RegionBook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceSourceDecouplingTest {
    @Test
    void xaeroClassesAreAbsentFromCommonTestRuntimeClasspath() {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("xaero.map.gui.GuiMap"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("xaero.map.MapProcessor"));
    }

    @Test
    void regionOverlayBuildsMeshFromSurfaceSourceAndDefersUnknownChunks() throws Exception {
        ChunkCell known = new ChunkCell(0, 0);
        ChunkCell unknown = new ChunkCell(1, 0);
        SurfaceSource source = new SurfaceSource() {
            @Override
            public String hostId() { return "fake"; }

            @Override
            public String mapIdentity(String dimension) { return "fake-world"; }

            @Override
            public Sample sample(String dimension, ChunkCell cell, boolean load) {
                return known.equals(cell) ? new Sample("minecraft:plains", false, 64, false) : Sample.UNKNOWN;
            }
        };

        RegionBook book = new RegionBook();
        String id = book.createRegion(1, "平原", 0x55aa55);
        book.paint(id, Set.of(known, unknown), true);

        RegionOverlay overlay = new RegionOverlay(source);
        overlay.update("minecraft:overworld", book.regions(), 1);
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (overlay.mesh().fills().isEmpty() && System.nanoTime() < deadline) {
            overlay.tick();
            Thread.sleep(10);
        }

        assertEquals(1, overlay.mesh().fills().size());
        var fill = overlay.mesh().fills().get(0);
        assertEquals(0, fill.x1());
        assertEquals(1, fill.x2());
        assertEquals(0, fill.z1());
        assertEquals(1, fill.z2());
    }

    @Test
    void selectionJobFloodFillAndRectangleRespectSurfaceSourceLoadingAndBiomes() {
        ChunkCell c0 = new ChunkCell(0, 0), c1 = new ChunkCell(1, 0), c2 = new ChunkCell(2, 0), desert = new ChunkCell(3, 0);
        AtomicInteger c1Queries = new AtomicInteger();
        SurfaceSource source = new SurfaceSource() {
            @Override
            public String hostId() { return "fake"; }

            @Override
            public String mapIdentity(String dimension) { return "fake-world"; }

            @Override
            public Sample sample(String dimension, ChunkCell cell, boolean load) {
                if (cell.equals(c1) && c1Queries.getAndIncrement() == 0) return Sample.LOADING;
                if (cell.equals(c0) || cell.equals(c1) || cell.equals(c2)) return new Sample("minecraft:forest", false);
                if (cell.equals(desert)) return new Sample("minecraft:desert", false);
                return Sample.UNKNOWN;
            }
        };

        SelectionJob flood = new SelectionJob("r1", true, source, "minecraft:overworld", c0, c0, true);
        assertFalse(flood.advance(), "loading chunk should pause flood selection");
        boolean floodDone = false;
        for (int i = 0; i < 20 && !floodDone; i++) floodDone = flood.advance();
        assertTrue(floodDone);
        assertEquals(Set.of(c0, c1, c2), flood.result());

        SelectionJob rect = new SelectionJob("r1", true, source, "minecraft:overworld", c0, new ChunkCell(3, 1), false);
        boolean rectDone = false;
        for (int i = 0; i < 20 && !rectDone; i++) rectDone = rect.advance();
        assertTrue(rectDone);
        assertEquals(Set.of(c0, c1, c2, desert), rect.result());
    }

    @Test
    void automaticRegionsDiscoversSamplesAndAppliesRegionViaSurfaceSource(@TempDir Path tempDir) throws Exception {
        Path configDir = tempDir.resolve("config");
        Path storeDir = tempDir.resolve("store");
        Files.createDirectories(configDir);
        Files.writeString(configDir.resolve("automatic.json"), """
                {
                  "enabled": true,
                  "unlockSpan": 256,
                  "minimumSpan": 256,
                  "analysisIntervalSeconds": 10,
                  "thresholds": {
                    "forest": { "minimumSpan": 256, "maximumSpan": 0 }
                  }
                }
                """);

        List<ChunkCell> discovered = new ArrayList<>();
        for (int x = 0; x < 16; x++) discovered.add(new ChunkCell(x, 0));

        SurfaceSource source = new SurfaceSource() {
            @Override
            public String hostId() { return "fake"; }

            @Override
            public String mapIdentity(String dimension) {
                return "minecraft:overworld".equals(dimension) ? "test-world/default" : null;
            }

            @Override
            public Sample sample(String dimension, ChunkCell cell, boolean load) {
                if (cell.z() == 0 && cell.x() >= 0 && cell.x() < 16) {
                    return new Sample("minecraft:forest", false, 70, false);
                }
                return Sample.UNKNOWN;
            }

            @Override
            public Supplier<ChunkCell> discover(String dimension) {
                Iterator<ChunkCell> it = discovered.iterator();
                return () -> it.hasNext() ? it.next() : null;
            }
        };

        ClientRegions regions = new ClientRegions(storeDir);
        AutomaticRegions auto = new AutomaticRegions(regions, configDir, source);
        AutomaticRegions.BiomeInfo forest = new AutomaticRegions.BiomeInfo(0.7f, Set.of("minecraft:is_forest"));

        boolean triggered = false;
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (regions.book("minecraft:overworld").regions().isEmpty() && System.nanoTime() < deadline) {
            regions.busy();
            auto.tick("minecraft:overworld", new ChunkCell(0, 0), id -> "minecraft:forest".equals(id) ? forest : null);
            if (!triggered && auto.sampleCount() >= 16) {
                auto.reanalyze();
                triggered = true;
            }
            Thread.sleep(10);
        }

        var created = regions.book("minecraft:overworld").regions();
        assertFalse(created.isEmpty(), "AutomaticRegions should create a forest region through SurfaceSource (status=" + auto.status() + ")");
        assertNotNull(created.get(0).automatic());
        assertTrue(created.get(0).cells().contains(new ChunkCell(0, 0)));
    }

    @Test
    void reanalyzeSkipsAlreadySampledDiscoveredChunksAndReachesTailQuickly(@TempDir Path tempDir) throws Exception {
        Path configDir = tempDir.resolve("config");
        Path storeDir = tempDir.resolve("store");
        Files.createDirectories(configDir);
        Files.writeString(configDir.resolve("automatic.json"), """
                {
                  "enabled": true,
                  "unlockSpan": 256
                }
                """);

        ChunkCell alreadySampled = new ChunkCell(50, 0);
        ChunkCell freshCell = new ChunkCell(51, 0);
        AtomicInteger sampledOldCount = new AtomicInteger();
        AtomicInteger sampledFreshCount = new AtomicInteger();

        SurfaceSource source = new SurfaceSource() {
            @Override
            public String hostId() { return "fake"; }

            @Override
            public String mapIdentity(String dimension) {
                return "minecraft:overworld".equals(dimension) ? "test-world/skip" : null;
            }

            @Override
            public Sample sample(String dimension, ChunkCell cell, boolean load) {
                if (cell.equals(alreadySampled)) sampledOldCount.incrementAndGet();
                if (cell.equals(freshCell)) sampledFreshCount.incrementAndGet();
                return new Sample("minecraft:plains", false, 64, false);
            }

            @Override
            public Supplier<ChunkCell> discover(String dimension) {
                Iterator<ChunkCell> it = List.of(alreadySampled, freshCell).iterator();
                return () -> it.hasNext() ? it.next() : null;
            }
        };

        ClientRegions regions = new ClientRegions(storeDir);
        AutomaticRegions auto = new AutomaticRegions(regions, configDir, source);
        AutomaticRegions.BiomeInfo plains = new AutomaticRegions.BiomeInfo(0.8f, Set.of());

        long deadline = System.nanoTime() + 3_000_000_000L;
        while (auto.sampleCount() < 51 && System.nanoTime() < deadline) {
            regions.busy();
            auto.tick("minecraft:overworld", new ChunkCell(0, 0), id -> "minecraft:plains".equals(id) ? plains : null);
            Thread.sleep(10);
        }
        int beforeReanalyzeOld = sampledOldCount.get();
        int beforeReanalyzeFresh = sampledFreshCount.get();
        assertTrue(beforeReanalyzeOld >= 1 && beforeReanalyzeFresh >= 1);

        auto.reanalyze();
        auto.tick("minecraft:overworld", new ChunkCell(0, 0), id -> "minecraft:plains".equals(id) ? plains : null);
        assertEquals(beforeReanalyzeOld, sampledOldCount.get(), "reanalyze discovery should skip already-sampled cells");
        assertEquals(beforeReanalyzeFresh, sampledFreshCount.get(), "reanalyze discovery should skip already-sampled tail too");
    }

    @Test
    void biomeDisplayUsesLocalizedModAndBiomeNameAndSupportsChineseOrIdSearch() {
        Map<String, String> zh = Map.of(
                "biome.biomesoplenty.field", "原野",
                "biome.biomesoplenty.bayou", "长沼"
        );
        String fieldDisplay = AutomaticConfigScreen.formatBiomeDisplay("biomesoplenty:field", zh::get);
        String bayouDisplay = AutomaticConfigScreen.formatBiomeDisplay("biomesoplenty:bayou", zh::get);
        String fallbackDisplay = AutomaticConfigScreen.formatBiomeDisplay("terralith:alpha_islands", zh::get);

        assertEquals("biomesoplenty：原野", fieldDisplay);
        assertEquals("biomesoplenty：长沼", bayouDisplay);
        assertEquals("terralith：alpha_islands", fallbackDisplay);

        assertTrue(AutomaticConfigScreen.matchesBiomeQuery("biomesoplenty:field", fieldDisplay, "原野"));
        assertTrue(AutomaticConfigScreen.matchesBiomeQuery("biomesoplenty:field", fieldDisplay, "biomesoplenty:原野"));
        assertTrue(AutomaticConfigScreen.matchesBiomeQuery("biomesoplenty:field", fieldDisplay, "biomesoplenty：原野"));
        assertTrue(AutomaticConfigScreen.matchesBiomeQuery("biomesoplenty:field", fieldDisplay, "field"));
        assertFalse(AutomaticConfigScreen.matchesBiomeQuery("biomesoplenty:field", fieldDisplay, "长沼"));
    }
}
