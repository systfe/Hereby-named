package dev.herebynamed.diorama;

import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.TileKey;
import dev.diorama.render.MapViewport;
import dev.herebynamed.client.SelectionJob;
import dev.herebynamed.client.SurfaceSource;
import dev.herebynamed.domain.ChunkCell;
import dev.herebynamed.domain.RegionBook;
import dev.herebynamed.domain.RegionMesh;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DioramaProjectionTest {
    @Test
    void caveLayerFilteringRetainsOnlyClaimsAndLoaders() {
        RegionBook.Region auto = new RegionBook.Region("auto-1", 1, "凛风山脉", 0x336699, Set.of());
        RegionBook.Region manual = new RegionBook.Region("manual-1", 1, "王城", 0x993333, Set.of());
        RegionBook.Region claim = new RegionBook.Region("claim-123", 1, "领地", 0x33aa33, Set.of());
        RegionBook.Region loader = new RegionBook.Region("loader-456", 1, "常加载", 0x00bcd4, Set.of());

        assertTrue(DioramaProjection.shouldShowRegion(auto, TileKey.SURFACE));
        assertTrue(DioramaProjection.shouldShowRegion(manual, TileKey.SURFACE));
        assertTrue(DioramaProjection.shouldShowRegion(claim, TileKey.SURFACE));
        assertTrue(DioramaProjection.shouldShowRegion(loader, TileKey.SURFACE));

        assertFalse(DioramaProjection.shouldShowRegion(auto, 16));
        assertFalse(DioramaProjection.shouldShowRegion(manual, -32));
        assertTrue(DioramaProjection.shouldShowRegion(claim, 16));
        assertTrue(DioramaProjection.shouldShowRegion(loader, -32));
    }

    @Test
    void projectChunkQuadAndScreenToChunkRoundTripAcrossAllFacings() {
        MapViewport.View view = new MapViewport.View(0, 0, 400, 300, 0.0, 0.0, 1.0, TileKey.SURFACE, false, false, 0f);
        for (Facing facing : Facing.values()) {
            Projection.setFacing(facing);
            for (int[] coords : new int[][]{{0, 0}, {3, -2}, {-1, -1}, {-500, 320}}) {
                int cx = coords[0], cz = coords[1];
                float[] q = DioramaProjection.projectChunkQuad(cx, cz, 64, view);
                assertEquals(8, q.length);
                assertTrue(DioramaProjection.signedArea(q) <= 0f, "Expected CCW winding for " + facing);
                double sx = (q[0] + q[2] + q[4] + q[6]) * 0.25;
                double sy = (q[1] + q[3] + q[5] + q[7]) * 0.25;
                ChunkCell picked = DioramaProjection.screenToChunk(sx, sy, view, 64);
                assertEquals(new ChunkCell(cx, cz), picked, "Round-trip failed for " + facing);
            }
        }
        Projection.setFacing(Facing.NORTH);
    }

    @Test
    void zoomedScreenGlyphLayoutNeverOverlapsAdjacentCharacters() {
        int[] widths = {8, 8, 8, 8};
        for (float zoom : new float[]{1.0f, 3.0f, 8.0f}) {
            float textScale = 3.0f;
            var placed = DioramaTerritoryController.layoutScreenGlyphs(
                    "泰瑞安诺", widths, 200f, 150f, 0.35f, textScale, 20.0 * zoom, 16.0 * zoom, 0.015f);
            assertEquals(4, placed.size());
            for (int i = 0; i + 1 < placed.size(); i++) {
                var a = placed.get(i);
                var b = placed.get(i + 1);
                double dist = Math.hypot(b.screenX() - a.screenX(), b.screenY() - a.screenY());
                double minRequired = (a.charWidth() + b.charWidth()) * 0.5 * textScale;
                assertTrue(dist >= minRequired, "Glyph overlap at zoom=" + zoom + ": dist=" + dist + " < " + minRequired);
            }
        }
    }

    @Test
    void editModeAllowsLeftAndMiddleMapPanWhileLockingShiftRectAndCtrlFlood() {
        assertEquals(0, DioramaTerritoryController.classifyGesture(false, false));
        assertEquals(1, DioramaTerritoryController.classifyGesture(true, false));
        assertEquals(2, DioramaTerritoryController.classifyGesture(false, true));
        assertEquals(2, DioramaTerritoryController.classifyGesture(true, true));

        assertTrue(DioramaTerritoryController.shouldPassMouseToMap(0, GLFW.GLFW_MOUSE_BUTTON_LEFT));
        assertFalse(DioramaTerritoryController.shouldPassMouseToMap(1, GLFW.GLFW_MOUSE_BUTTON_LEFT));
        assertFalse(DioramaTerritoryController.shouldPassMouseToMap(2, GLFW.GLFW_MOUSE_BUTTON_LEFT));
        assertFalse(DioramaTerritoryController.shouldPassMouseToMap(0, GLFW.GLFW_MOUSE_BUTTON_RIGHT));

        assertTrue(DioramaTerritoryController.shouldPanInDrawMode(true, false, GLFW.GLFW_MOUSE_BUTTON_LEFT));
        assertTrue(DioramaTerritoryController.shouldPanInDrawMode(true, false, GLFW.GLFW_MOUSE_BUTTON_MIDDLE));
        assertFalse(DioramaTerritoryController.shouldPanInDrawMode(true, false, GLFW.GLFW_MOUSE_BUTTON_RIGHT));
        assertFalse(DioramaTerritoryController.shouldPanInDrawMode(true, true, GLFW.GLFW_MOUSE_BUTTON_LEFT));

        assertTrue(DioramaTerritoryController.isClickWithinTolerance(100.0, 100.0, 102.0, 103.0));
        assertFalse(DioramaTerritoryController.isClickWithinTolerance(100.0, 100.0, 105.0, 100.0));
    }

    @Test
    void incrementalBiomeFloodJobHandlesBiomesOver4096Chunks() {
        SurfaceSource widePlains = new SurfaceSource() {
            @Override
            public String hostId() { return "test"; }

            @Override
            public String mapIdentity(String dim) { return "test/" + dim; }

            @Override
            public Sample sample(String dim, ChunkCell cell, boolean load) {
                if (cell.x() >= 0 && cell.x() < 70 && cell.z() >= 0 && cell.z() < 70) {
                    return new Sample("minecraft:plains", false, 64, false);
                }
                return new Sample("minecraft:ocean", false, 62, true);
            }
        };
        SelectionJob job = new SelectionJob(
                "r1", true, widePlains, "minecraft:overworld", new ChunkCell(0, 0), new ChunkCell(0, 0), true);
        while (!job.advance()) {
            assertTrue(job.size() <= 4900);
        }
        assertEquals(4900, job.result().size());
    }

    @Test
    void visibilityModesFilterAllSingleLayerAndHiddenCleanly() {
        RegionBook.Region layer1 = new RegionBook.Region("r1", 1, "一层", 0x336699, Set.of());
        RegionBook.Region layer2 = new RegionBook.Region("r2", 2, "二层", 0x993333, Set.of());
        RegionBook.Region claim1 = new RegionBook.Region("claim-1", 1, "领地", 0x33aa33, Set.of());

        assertTrue(DioramaProjection.shouldShowRegion(layer1, TileKey.SURFACE, 0, 1));
        assertTrue(DioramaProjection.shouldShowRegion(layer2, TileKey.SURFACE, 0, 1));

        assertTrue(DioramaProjection.shouldShowRegion(layer1, TileKey.SURFACE, 1, 1));
        assertFalse(DioramaProjection.shouldShowRegion(layer2, TileKey.SURFACE, 1, 1));
        assertFalse(DioramaProjection.shouldShowRegion(layer1, TileKey.SURFACE, 1, 2));
        assertTrue(DioramaProjection.shouldShowRegion(layer2, TileKey.SURFACE, 1, 2));

        assertFalse(DioramaProjection.shouldShowRegion(layer1, TileKey.SURFACE, 2, 1));
        assertFalse(DioramaProjection.shouldShowRegion(layer2, TileKey.SURFACE, 2, 2));
        assertFalse(DioramaProjection.shouldShowRegion(claim1, 16, 2, 1));
    }

    @Test
    void regionOutlineThicknessIsScaledToTwoPointFiveTimes() {
        RegionMesh.Edge vertical = new RegionMesh.Edge(2, 0, 2, 3, 0x33AAFF);
        double[] at1x = DioramaTerritoryController.expandEdgeBounds(vertical, 1.0);
        assertEquals(2.5, at1x[2] - at1x[0], 1e-6);
        assertEquals(32.0, (at1x[0] + at1x[2]) * 0.5, 1e-6);

        double[] overview = DioramaTerritoryController.expandEdgeBounds(vertical, 0.5);
        assertEquals(5.0, overview[2] - overview[0], 1e-6);
        assertEquals(2.5, (overview[2] - overview[0]) * 0.5, 1e-6);

        RegionMesh.Edge horizontal = new RegionMesh.Edge(0, -1, 4, -1, 0x33AAFF);
        double[] hBounds = DioramaTerritoryController.expandEdgeBounds(horizontal, 1.0);
        assertEquals(2.5, hBounds[3] - hBounds[1], 1e-6);
        assertEquals(-16.0, (hBounds[1] + hBounds[3]) * 0.5, 1e-6);
    }

    @Test
    void lazySpiralEnumeratesUniqueRingsUpToUnlockSpanWithoutDuplicates() {
        var small = DioramaSurfaceSource.lazySpiral(5, -3, 2);
        java.util.Set<ChunkCell> seen = new java.util.HashSet<>();
        ChunkCell next;
        int count = 0;
        while ((next = small.get()) != null) {
            assertTrue(seen.add(next), "Duplicate spiral cell " + next);
            count++;
        }
        assertEquals(25, count);

        assertFalse(DioramaSurfaceSource.sessionMatches(null, null));
    }

    @Test
    void curvedLabelPreserves040CurvatureMagnitudeAtOverviewZoom() {
        // Typical curved mountain range from RegionMesh (span=16 chunks, curvature=0.015 / chunk) at overview zoom=0.35
        int[] widths = {8, 8, 8, 8};
        double pixelsPerChunk = 0.35 * 16.0;
        double regionScreenSpan = 16.0 * pixelsPerChunk;
        float textScale = 1.2f;
        var placed = DioramaTerritoryController.layoutScreenGlyphs(
                "雷暴山脉", widths, 200f, 150f, 0.0f, textScale, regionScreenSpan, pixelsPerChunk, 0.015f);
        assertEquals(4, placed.size());
        float angleDelta = Math.abs(placed.get(3).angleRad() - placed.get(0).angleRad());
        float arcBendPx = Math.abs(placed.get(0).screenY() - placed.get(1).screenY());
        assertTrue(angleDelta >= 0.15f,
                "Expected visible 0.4.0-equivalent glyph angle sweep >= 0.15 rad, got " + angleDelta);
        assertTrue(arcBendPx >= 1.0f,
                "Expected visible arc bend >= 1px, got " + arcBendPx);
    }

    @Test
    void obliqueMountainPickingHitsTrueHighAltitudeChunkInsteadOfShiftingSouth() {
        // Mountain peak at chunk (0, 6) with surface y=200; surrounding plains at y=64
        MapViewport.View view = new MapViewport.View(0, 0, 400, 300, 0.0, 0.0, 1.0, TileKey.SURFACE, false, false, 0f);
        for (Facing facing : Facing.values()) {
            Projection.setFacing(facing);
            float[] peakQuad = DioramaProjection.projectChunkQuad(0, 6, 200, view);
            double sx = (peakQuad[0] + peakQuad[2] + peakQuad[4] + peakQuad[6]) * 0.25;
            double sy = (peakQuad[1] + peakQuad[3] + peakQuad[5] + peakQuad[7]) * 0.25;

            // 1) Raymarch fallback without TileSpots must still hit (0, 6) rather than y=64 plain 4 chunks away
            ChunkCell rayPicked = DioramaProjection.pickChunk(sx, sy, view, null,
                    (cx, cz) -> (cx == 0 && cz == 6) ? 200 : 64);
            assertEquals(new ChunkCell(0, 6), rayPicked, "Raymarch mountain pick failed for " + facing);

            // 2) Exact TileSpots lookup takes priority and hits (0, 6)
            ChunkCell spotPicked = DioramaProjection.pickChunk(sx, sy, view,
                    (u, v) -> new net.minecraft.core.BlockPos(8, 200, 6 * 16 + 8),
                    (cx, cz) -> 64);
            assertEquals(new ChunkCell(0, 6), spotPicked, "TileSpots mountain pick failed for " + facing);
        }
        Projection.setFacing(Facing.NORTH);
    }

    @Test
    void regionVisibilityAndAnchorDetectOnScreenVsOffScreenForTabPan() {
        Projection.setFacing(Facing.NORTH);
        MapViewport.View view = new MapViewport.View(0, 0, 400, 300, 0.0, 0.0, 1.0, TileKey.SURFACE, false, false, 0f);

        RegionBook.Region onScreen = new RegionBook.Region("r1", 1, "近区", 0x336699,
                Set.of(new ChunkCell(0, 0), new ChunkCell(50, 50)));
        assertTrue(DioramaProjection.isRegionVisible(onScreen, view, (cx, cz) -> 64, 16, 14),
                "Region with at least one chunk in viewport must not trigger Tab pan");

        RegionBook.Region offScreen = new RegionBook.Region("r2", 1, "雷暴山", 0x993333,
                Set.of(new ChunkCell(120, 120), new ChunkCell(121, 120), new ChunkCell(120, 121)));
        assertFalse(DioramaProjection.isRegionVisible(offScreen, view, (cx, cz) -> 200, 16, 14),
                "Completely off-screen region must trigger Tab pan");

        double[] anchor = DioramaProjection.regionAnchor(offScreen);
        assertNotNull(anchor);
        assertEquals(120.5, anchor[0], 1e-6);
        assertEquals(120.5, anchor[1], 1e-6);
    }

    @Test
    void drapedChunksAndBorderRibbonsShareExactScreenVerticesAcrossSteepSlopes() {
        Projection.setFacing(Facing.NORTH);
        MapViewport.View view = new MapViewport.View(0, 0, 400, 300, 0.0, 0.0, 1.0, TileKey.SURFACE, false, false, 0f);
        // Steep 120-block cliff between chunk x=0 (y=64) and chunk x=1 (y=184)
        java.util.function.IntBinaryOperator cliff = (cx, cz) -> cx >= 1 ? 184 : 64;

        float[] left = DioramaProjection.projectDrapedChunkQuad(0, 0, 1, 1, cliff, view);
        float[] right = DioramaProjection.projectDrapedChunkQuad(1, 0, 2, 1, cliff, view);
        assertTrue(DioramaProjection.signedArea(left) <= 0f);
        assertTrue(DioramaProjection.signedArea(right) <= 0f);

        // Two corners of left's shared edge (vx=1, vz=0 and vx=1, vz=1) must appear in right with 0.0 px gap
        int sharedCorners = 0;
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                if (Math.hypot(left[i * 2] - right[j * 2], left[i * 2 + 1] - right[j * 2 + 1]) < 1e-4) {
                    sharedCorners++;
                }
            }
        }
        assertEquals(2, sharedCorners, "Adjacent draped chunks must share 2 exact screen vertices with zero seam gap");

        // Consecutive sloped border ribbons must produce valid CCW quads
        float[] seg1 = DioramaProjection.projectBorderRibbon(0, 0, 1, 0, 1.5f, cliff, view);
        float[] seg2 = DioramaProjection.projectBorderRibbon(1, 0, 2, 0, 1.5f, cliff, view);
        assertNotNull(seg1);
        assertNotNull(seg2);
        assertTrue(DioramaProjection.signedArea(seg1) <= 0f);
        assertTrue(DioramaProjection.signedArea(seg2) <= 0f);
    }

    @Test
    void floatingIslandHeightSpikeNeverProducesFoldedBowtieQuad() {
        Projection.setFacing(Facing.NORTH);
        MapViewport.View view = new MapViewport.View(0, 0, 400, 300, 0.0, 0.0, 1.0, TileKey.SURFACE, false, false, 0f);
        // 1) Whole south edge spikes to y=180 over y=63 ocean (would invert upside-down without guard)
        float[] flipped = DioramaProjection.projectWorldRectQuad(0, 0, 16, 16, 63, 180, 180, 63, view);
        assertTrue(DioramaProjection.isUnfoldedCcw(flipped), "Inverted floating-island quad must fall back to unfolded flat quad");
        assertEquals(flipped[1], flipped[7], 1e-4f, "Fallback quad must lie flat at ocean y=63");

        // 2) Single corner spikes to y=180 (would form a bowtie without guard)
        float[] bowtie = DioramaProjection.projectWorldRectQuad(0, 0, 16, 16, 63, 180, 63, 63, view);
        assertTrue(DioramaProjection.isUnfoldedCcw(bowtie), "Bowtie floating-island quad must fall back to unfolded flat quad");

        // 3) 3x3 median rejects isolated tall building / small floating island spike while preserving wide mountain
        assertEquals(63, DioramaProjection.medianHeight3x3(0, 0, (cx, cz) -> (cx == 0 && cz == 0) ? 200 : 63));
        assertEquals(200, DioramaProjection.medianHeight3x3(5, 5, (cx, cz) -> 200));
    }

    @Test
    void tileOverlayPaintsSinglePassNonOverlappingFillAndBorderPixels() {
        Projection.setFacing(Facing.NORTH);
        dev.diorama.bake.TileKey key = new dev.diorama.bake.TileKey(TileKey.SURFACE, 0, 0, 0);
        byte[] chunks = new byte[512 * 512];
        java.util.Arrays.fill(chunks, dev.diorama.bake.TileChunks.NONE);
        // Populate a solid square of known chunks in the center of the tile
        int targetCx = dev.diorama.bake.TileChunks.chunkX(key, 256);
        int targetCz = dev.diorama.bake.TileChunks.base(key, 256);
        for (int r = 100; r < 400; r++) {
            int base = dev.diorama.bake.TileChunks.base(key, r);
            byte rel = (byte) (targetCz - base);
            for (int c = 100; c < 400; c++) {
                if (dev.diorama.bake.TileChunks.chunkX(key, c) == targetCx) {
                    chunks[r * 512 + c] = rel;
                }
            }
        }
        java.util.Map<Long, Integer> owner = java.util.Map.of(net.minecraft.world.level.ChunkPos.asLong(targetCx, targetCz), 1);
        int[] colors = {0, 0x336699};
        int[] pixels = DioramaTileOverlay.paintTilePixels(key, chunks, Facing.NORTH, owner, colors, 128);
        assertNotNull(pixels);
        int fillAbgr = DioramaTileOverlay.toAbgr(0x44, 0x336699);
        int edgeAbgr = DioramaTileOverlay.toAbgr(0xEE, 0x336699);
        int fillCount = 0, edgeCount = 0;
        for (int p : pixels) {
            if (p == fillAbgr) fillCount++;
            else if (p == edgeAbgr) edgeCount++;
            else assertEquals(0, p, "Unexpected blended/corrupt pixel: " + Integer.toHexString(p));
        }
        assertTrue(fillCount > 0 && edgeCount > 0, "Expected both interior fill and border pixels");
        assertEquals(0, DioramaTileOverlay.selectLod(1.0));
        assertTrue(DioramaTileOverlay.selectLod(0.1) >= 2);

        // 2-pass 5x5 majority smoothing removes a small yellow tree-crown island inside a green region & removes stray 2x2 speckles
        int size = 64;
        int[] mask = new int[size * size];
        for (int y = 10; y < 50; y++) for (int x = 10; x < 50; x++) mask[y * size + x] = 1;
        // 3x3 foreign region tree-crown island inside region 1
        for (int y = 28; y < 31; y++) for (int x = 28; x < 31; x++) mask[y * size + x] = 2;
        // Stray 2x2 speckle outside region
        mask[56 * size + 56] = 1; mask[56 * size + 57] = 1; mask[57 * size + 56] = 1; mask[57 * size + 57] = 1;
        int[] cleaned = DioramaTileOverlay.smoothMaskMajority(mask, size, 2, 2);
        assertEquals(1, cleaned[29 * size + 29], "Foreign tree-crown island inside region must be smoothed into host region");
        assertEquals(0, cleaned[56 * size + 56], "Stray 2x2 forest speckle outside region must be removed");

        // Adjacent regions must touch with zero gap after majority smoothing
        int[] adj = new int[size * size];
        for (int y = 10; y < 50; y++) {
            for (int x = 10; x < 30; x++) adj[y * size + x] = 1;
            for (int x = 30; x < 50; x++) adj[y * size + x] = 2;
        }
        int[] adjClean = DioramaTileOverlay.smoothMaskMajority(adj, size, 2, 2);
        assertEquals(1, adjClean[30 * size + 29], "Left region edge must remain intact against adjacent region");
        assertEquals(2, adjClean[30 * size + 30], "Right region edge must touch left region with zero gap");

        // Region ending right on a tile seam (x = 127) must draw its border when right neighbor tile differs
        byte[] rightEmpty = new byte[512 * 512];
        java.util.Arrays.fill(rightEmpty, dev.diorama.bake.TileChunks.NONE);
        byte[] seamTile = new byte[512 * 512];
        java.util.Arrays.fill(seamTile, dev.diorama.bake.TileChunks.NONE);
        int edgeCx = dev.diorama.bake.TileChunks.chunkX(key, 508);
        int edgeCz = dev.diorama.bake.TileChunks.base(key, 256);
        for (int r = 100; r < 400; r++) {
            int base = dev.diorama.bake.TileChunks.base(key, r);
            byte rel = (byte) (edgeCz - base);
            for (int c = 440; c < 512; c++) {
                if (dev.diorama.bake.TileChunks.chunkX(key, c) == edgeCx) {
                    seamTile[r * 512 + c] = rel;
                }
            }
        }
        var seamOwner = java.util.Map.of(net.minecraft.world.level.ChunkPos.asLong(edgeCx, edgeCz), 1);
        int[] seamPixels = DioramaTileOverlay.paintTilePixels(
                key, seamTile, null, rightEmpty, null, null, Facing.NORTH, seamOwner, colors, 128);
        assertNotNull(seamPixels);
        assertEquals(edgeAbgr, seamPixels[64 * 128 + 127],
                "Border must be drawn on tile seam x=127 when right neighbor tile has no matching region");
    }
}
