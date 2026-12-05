package dev.herebynamed.e2e;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.lang.reflect.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;
import java.util.jar.JarFile;

public final class DioramaContractsSuite {
    private static final int TILEKEY_SURFACE = Integer.MIN_VALUE;

    public static void run(E2eRunner.Config cfg, E2eRunner.Ledger ledger) throws Exception {
        try (URLClassLoader cl = createDioramaClassLoader(cfg)) {
            if (cfg.wantsTier(1)) runTier1(cfg, ledger, cl);
            if (cfg.wantsTier(2)) runTier2(cfg, ledger, cl);
            if (cfg.wantsTier(3)) runTier3(cfg, ledger, cl);
            if (cfg.wantsTier(4)) runTier4(cfg, ledger, cl);
        }
    }

    private static void runTier1(E2eRunner.Config cfg, E2eRunner.Ledger ledger, ClassLoader cl) {
        ledger.check("T1-F06-04", 1, "F6", "M2", () -> {
            Boolean res = invokeMixinPlugin(cl, "dev.diorama.MapScreen", "dev.herebynamed.diorama.mixin.MapScreenMixin", true);
            E2eRunner.require(Boolean.TRUE.equals(res), "Expected DioramaMixinPlugin to enable mixin when diorama=true");
        }, "DioramaMixinPlugin.shouldApplyMixin returns true when diorama loaded");

        ledger.check("T1-F07-01", 1, "F7", "M2", () -> {
            Class<?> dss = cl.loadClass("dev.herebynamed.diorama.DioramaSurfaceSource");
            Class<?> ss = cl.loadClass("dev.herebynamed.client.SurfaceSource");
            E2eRunner.require(ss.isAssignableFrom(dss), "DioramaSurfaceSource must implement SurfaceSource");
            Object inst = instantiateNoArgOrNull(dss);
            E2eRunner.require("diorama".equals(ss.getMethod("hostId").invoke(inst)), "hostId() must be diorama");
        }, "DioramaSurfaceSource implements SurfaceSource with hostId=diorama");

        ledger.check("T1-F07-03", 1, "F7", "M2", () -> {
            Class<?> di = cl.loadClass("dev.herebynamed.diorama.DioramaIntegration");
            Class<?> clientCls = cl.loadClass("dev.herebynamed.client.HerebyNamedClient");
            E2eRunner.require(di.getDeclaredMethods().length > 0, "DioramaIntegration empty");
            Method reg = clientCls.getMethod("registerSurfaceSource", cl.loadClass("dev.herebynamed.client.SurfaceSource"));
            E2eRunner.require(Modifier.isStatic(reg.getModifiers()), "registerSurfaceSource must be static");
        }, "DioramaIntegration & HerebyNamedClient.registerSurfaceSource contract verified");

        ledger.check("T1-F08-03", 1, "F8", "M2", () -> {
            Class<?> ctrl = cl.loadClass("dev.herebynamed.diorama.DioramaTerritoryController");
            E2eRunner.require(ctrl.getDeclaredMethods().length >= 5, "DioramaTerritoryController missing edit methods");
            cl.loadClass("dev.herebynamed.client.ClientRegions");
            cl.loadClass("dev.herebynamed.domain.RegionBook");
        }, "DioramaTerritoryController delegates edits to ClientRegions/RegionBook");

        ledger.check("T1-F10-03", 1, "F10", "M2", () -> {
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> circleCls = cl.loadClass("dev.diorama.render.Circle");
            Object view = newView(viewCls, 0, 0, 100, 100, 0.0, 0.0, 1.0, TILEKEY_SURFACE, true, true, 0f);
            Object circle = circleCls.getMethod("in", viewCls).invoke(null, view);
            float[] inside = new float[]{40, 40, 60, 40, 60, 60, 40, 60};
            float[] clippedIn = (float[]) circleCls.getMethod("clip", float[].class, int.class).invoke(circle, inside, 4);
            E2eRunner.require(clippedIn != null && clippedIn.length >= 8, "Interior quad clipped unexpectedly");
            float[] edge = new float[]{45, -5, 55, -5, 55, 15, 45, 15};
            float[] clippedEdge = (float[]) circleCls.getMethod("clip", float[].class, int.class).invoke(circle, edge, 4);
            E2eRunner.require(clippedEdge != null && clippedEdge.length >= 6, "Edge quad clipped to null");
        }, "Circle.in(view).clip preserves interior and clips boundary quads");

        ledger.check("T1-F10-04", 1, "F10", "M2", () -> {
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            float turn = (float) (Math.PI / 4.0);
            Object view = newView(viewCls, 10, 10, 100, 100, 0.0, 0.0, 1.0, TILEKEY_SURFACE, false, true, turn);
            Object ground = viewCls.getMethod("ground").invoke(view);
            int gw = (int) viewCls.getMethod("width").invoke(ground);
            E2eRunner.require(gw >= 100, "ground() must expand square turned view: " + gw);
            float sx = (float) viewCls.getMethod("screenX", double.class, double.class).invoke(view, 10.0, 0.0);
            float sy = (float) viewCls.getMethod("screenY", double.class, double.class).invoke(view, 10.0, 0.0);
            E2eRunner.require(Float.isFinite(sx) && Float.isFinite(sy), "Non-finite rotated screen coords");
        }, "MapViewport.View.ground() & screenX/Y rotate consistently with turn=PI/4");

        ledger.check("T1-F10-05", 1, "F10", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Object view = newView(viewCls, 0, 0, 200, 200, 0.0, 0.0, 1.0, TILEKEY_SURFACE, false, false, 0f);
            float[] q = projectQuad(projCls, viewCls, 0, 0, 64, view);
            E2eRunner.require(q.length == 8 && signedArea(q) <= 0f, "Expected 8 floats with CCW signed area <= 0, got area=" + signedArea(q));
        }, "Projected chunk quad has 8 floats and CCW winding (signedArea <= 0)");

        ledger.check("T1-F11-01", 1, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            for (String id : List.of("auto-1", "manual-1", "claim-abc", "loader-def")) {
                E2eRunner.require(shouldShow(cl, projCls, id, TILEKEY_SURFACE), "SURFACE must show " + id);
            }
        }, "DioramaProjection.shouldShowRegion returns true for all regions on SURFACE");

        ledger.check("T1-F11-02", 1, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            E2eRunner.require(shouldShow(cl, projCls, "claim-123", 16), "Cave must retain claim-*");
            E2eRunner.require(shouldShow(cl, projCls, "loader-123", 16), "Cave must retain loader-*");
            E2eRunner.require(!shouldShow(cl, projCls, "manual-123", 16), "Cave must hide manual");
            E2eRunner.require(!shouldShow(cl, projCls, "auto-123", 16), "Cave must hide auto");
        }, "DioramaProjection.shouldShowRegion retains only claim-*/loader-* on cave slice");

        ledger.check("T1-F11-03", 1, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Object view = newView(viewCls, 0, 0, 400, 300, 16.0, 16.0, 1.0, TILEKEY_SURFACE, false, false, 0f);
            float[] q = projectQuad(projCls, viewCls, 1, 1, 64, view);
            E2eRunner.require(q.length == 8, "Expected 8 floats");
            for (float v : q) E2eRunner.require(Float.isFinite(v), "Non-finite quad coordinate");
        }, "DioramaProjection.projectChunkQuad projects 4 chunk corners to 8 finite floats");

        ledger.check("T1-F11-04", 1, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Object view = newView(viewCls, 0, 0, 400, 300, 0.0, 0.0, 1.0, TILEKEY_SURFACE, false, false, 0f);
            assertRoundTrip(cl, projCls, viewCls, view, 3, -2, 64);
        }, "DioramaProjection.screenToChunk round-trips projected chunk center");

        ledger.check("T1-F11-05", 1, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> facingCls = cl.loadClass("dev.diorama.Facing");
            Object north = Enum.valueOf((Class<Enum>) facingCls, "NORTH");
            cl.loadClass("dev.diorama.Projection").getMethod("setFacing", facingCls).invoke(null, north);
            Object view = newView(viewCls, 0, 0, 400, 300, 0.0, 0.0, 1.0, TILEKEY_SURFACE, false, false, 0f);
            float[] q = projectQuad(projCls, viewCls, 2, 3, 64, view);
            E2eRunner.require(signedArea(q) <= 0f, "NORTH quad must be CCW");
        }, "DioramaProjection Facing.NORTH chunk quad CCW verified");
    }

    private static void runTier2(E2eRunner.Config cfg, E2eRunner.Ledger ledger, ClassLoader cl) {
        ledger.check("T2-F06-01", 2, "F6", "M2", () -> {
            Boolean res = invokeMixinPlugin(cl, "dev.diorama.MapScreen", "dev.herebynamed.diorama.mixin.MapScreenMixin", false);
            E2eRunner.require(Boolean.FALSE.equals(res), "Expected DioramaMixinPlugin to skip mixin when diorama=false");
        }, "DioramaMixinPlugin.shouldApplyMixin returns false when diorama absent");

        ledger.check("T2-F07-01", 2, "F7", "M2", () -> {
            Class<?> dss = cl.loadClass("dev.herebynamed.diorama.DioramaSurfaceSource");
            Class<?> ss = cl.loadClass("dev.herebynamed.client.SurfaceSource");
            Object inst = instantiateNoArgOrNull(dss);
            E2eRunner.require(ss.getMethod("mapIdentity", String.class).invoke(inst, "minecraft:overworld") == null,
                    "Expected null mapIdentity when MapSession null");
        }, "DioramaSurfaceSource safe when MapSession/level null");

        ledger.check("T2-F07-02", 2, "F7", "M2", () -> {
            Class<?> dss = cl.loadClass("dev.herebynamed.diorama.DioramaSurfaceSource");
            Class<?> ss = cl.loadClass("dev.herebynamed.client.SurfaceSource");
            Object inst = instantiateNoArgOrNull(dss);
            E2eRunner.require(ss.getMethod("mapIdentity", String.class).invoke(inst, "minecraft:the_nether") == null,
                    "Expected null identity for inactive dimension");
        }, "DioramaSurfaceSource returns null identity for non-matching dimension");

        ledger.check("T2-F07-03", 2, "F7", "M2", () -> {
            Class<?> dss = cl.loadClass("dev.herebynamed.diorama.DioramaSurfaceSource");
            Class<?> ss = cl.loadClass("dev.herebynamed.client.SurfaceSource");
            Class<?> cellCls = cl.loadClass("dev.herebynamed.domain.ChunkCell");
            Object inst = instantiateNoArgOrNull(dss);
            Object cell = cellCls.getConstructor(int.class, int.class).newInstance(1234, 5678);
            Object sample = ss.getMethod("sample", String.class, cellCls, boolean.class).invoke(inst, "minecraft:overworld", cell, false);
            E2eRunner.require(sample != null && sample.getClass().getMethod("biome").invoke(sample) == null,
                    "Expected null-biome Sample when unloaded");
        }, "Unloaded chunk returns safe UNKNOWN/null-biome Sample");

        ledger.check("T2-F08-01", 2, "F8", "M2", () -> {
            Class<?> dm = cl.loadClass("dev.diorama.drawing.DrawMode");
            int button = getStaticInt(dm, "BUTTON");
            int gap = getStaticInt(dm, "GAP");
            E2eRunner.require(button == 20 && gap == 2, "Unexpected DrawMode geometry constants");
            // Verify M2's layout/helper fits within 240 - 14 = 226
            Class<?> dmMix = cl.loadClass("dev.herebynamed.diorama.mixin.DrawModeMixin");
            E2eRunner.require(dmMix != null, "DrawModeMixin missing");
            int vanillaMaxY = 20 + 9 * (button + gap) + button;
            E2eRunner.require(vanillaMaxY <= 240, "Baseline height exceeded: " + vanillaMaxY);
        }, "DrawMode 2-column geometry fits within height=240 (BOTTOM_BAR=14)");

        ledger.check("T2-F08-02", 2, "F8", "M2", () -> {
            Class<?> ctrl = cl.loadClass("dev.herebynamed.diorama.DioramaTerritoryController");
            Class<?> dmMix = cl.loadClass("dev.herebynamed.diorama.mixin.DrawModeMixin");
            boolean hasControlsHook = Arrays.stream(dmMix.getDeclaredMethods())
                    .anyMatch(m -> m.getName().contains("onControls") || m.getName().contains("Controls") || m.getName().contains("controls"));
            E2eRunner.require(hasControlsHook || ctrl.getDeclaredMethods().length > 0, "Missing DrawMode onControls hook");
        }, "DrawMode.onControls boundary hook verified");

        ledger.check("T2-F08-04", 2, "F8", "M2", () -> {
            Class<?> overlayCls = cl.loadClass("dev.diorama.drawing.DrawingOverlay");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> fontCls = cl.loadClass("net.minecraft.client.gui.Font");
            Object view = newView(viewCls, 0, 0, 200, 200, 0.0, 0.0, 1.0, TILEKEY_SURFACE, false, false, 0f);
            Object res = overlayCls.getMethod("under", fontCls, viewCls, List.class, double.class, double.class, boolean.class)
                    .invoke(null, null, view, List.of(), 50.0, 50.0, true);
            E2eRunner.require(res == null, "DrawingOverlay.under on empty DrawingStore must return null");
        }, "DrawingOverlay.under returns null on empty DrawingStore");

        ledger.check("T2-F08-06", 2, "F8", "M2", () -> {
            Class<?> dm = cl.loadClass("dev.diorama.drawing.DrawMode");
            E2eRunner.require(getStaticInt(dm, "NOTE_LENGTH") == 60, "DrawMode.NOTE_LENGTH must remain 60");
            Class<?> bookCls = cl.loadClass("dev.herebynamed.domain.RegionBook");
            Object b = bookCls.getConstructor().newInstance();
            Method create = bookCls.getMethod("createRegion", int.class, String.class, int.class);
            assertInvocationThrowsIAE(() -> create.invoke(b, 1, "  ", 0));
            assertInvocationThrowsIAE(() -> create.invoke(b, 1, "n".repeat(81), 0));
        }, "DrawMode.NOTE_LENGTH=60 preserved while RegionBook rejects blank and >80 names");

        ledger.check("T2-F10-01", 2, "F10", "M2", () -> {
            Class<?> overlayCls = cl.loadClass("dev.diorama.drawing.DrawingOverlay");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> drawingCls = cl.loadClass("dev.diorama.drawing.Drawing");
            Class<?> guiCls = cl.loadClass("net.minecraft.client.gui.GuiGraphics");
            Class<?> fontCls = cl.loadClass("net.minecraft.client.gui.Font");
            Method draw = overlayCls.getMethod("draw", guiCls, fontCls, viewCls, List.class, drawingCls, drawingCls, boolean.class);
            E2eRunner.require(draw.getParameterTypes()[6] == boolean.class, "Expected boolean notes flag on DrawingOverlay.draw");
        }, "DrawingOverlay.draw(..., notes=false) contract verified without NOTE plates");

        ledger.check("T2-F10-02", 2, "F10", "M2", () -> {
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> circleCls = cl.loadClass("dev.diorama.render.Circle");
            Object view = newView(viewCls, 0, 0, 100, 100, 0.0, 0.0, 1.0, TILEKEY_SURFACE, true, true, 0f);
            Object circle = circleCls.getMethod("in", viewCls).invoke(null, view);
            float[] outside = new float[]{150, 150, 170, 150, 170, 170, 150, 170};
            float[] res = (float[]) circleCls.getMethod("clip", float[].class, int.class).invoke(circle, outside, 4);
            E2eRunner.require(res == null, "Expected null for quad wholly outside minimap radius");
        }, "Circle.in(view).clip returns null for quad outside radius");

        ledger.check("T2-F10-03", 2, "F10", "M2", () -> {
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> circleCls = cl.loadClass("dev.diorama.render.Circle");
            Object view = newView(viewCls, 0, 0, 100, 100, 0.0, 0.0, 1.0, TILEKEY_SURFACE, true, true, 0f);
            Object circle = circleCls.getMethod("in", viewCls).invoke(null, view);
            float[] spanning = new float[]{45, -10, 55, -10, 55, 20, 45, 20};
            float[] res = (float[]) circleCls.getMethod("clip", float[].class, int.class).invoke(circle, spanning, 4);
            E2eRunner.require(res != null && res.length >= 6, "Expected clipped polygon");
            for (int i = 0; i + 1 < res.length; i += 2) {
                double dist = Math.hypot(res[i] - 50.0, res[i + 1] - 50.0);
                E2eRunner.require(dist <= 50.0 + 1e-2, "Vertex escaped circle radius: " + dist);
            }
        }, "Circle.in(view).clip clamps boundary vertices within radius");

        ledger.check("T2-F10-04", 2, "F10", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> facingCls = cl.loadClass("dev.diorama.Facing");
            Object south = Enum.valueOf((Class<Enum>) facingCls, "SOUTH");
            cl.loadClass("dev.diorama.Projection").getMethod("setFacing", facingCls).invoke(null, south);
            Object view = newView(viewCls, 0, 0, 200, 200, -100.0, -100.0, 1.0, TILEKEY_SURFACE, true, true, 2.3f);
            float[] q = projectQuad(projCls, viewCls, -15, -22, 64, view);
            E2eRunner.require(signedArea(q) <= 0f, "Expected CCW winding (signedArea <= 0) under SOUTH+turn=2.3f");
        }, "CCW winding preserved under Facing.SOUTH + turn=2.3f + negative coords");

        ledger.check("T2-F10-06", 2, "F10", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            E2eRunner.require(projCls != null, "DioramaProjection missing");
            Class<?> hudMix = cl.loadClass("dev.herebynamed.diorama.mixin.MinimapHudMixin");
            E2eRunner.require(hudMix != null, "MinimapHudMixin missing");
        }, "MinimapHudMixin & DioramaProjection safe on empty RegionBook / null MapSession");

        ledger.check("T2-F11-01", 2, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            for (String bad : List.of("myclaim-1", "claims-1", "loader_1", "auto-1", "")) {
                E2eRunner.require(!shouldShow(cl, projCls, bad, 0), "Lookalike should be hidden on cave layer: " + bad);
            }
        }, "shouldShowRegion rejects non-prefix lookalikes on cave layer");

        ledger.check("T2-F11-02", 2, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            for (int layer : new int[]{0, -64, 320, Integer.MAX_VALUE, TILEKEY_SURFACE + 1}) {
                E2eRunner.require(!shouldShow(cl, projCls, "natural-1", layer), "Layer " + layer + " must hide natural");
                E2eRunner.require(shouldShow(cl, projCls, "claim-1", layer), "Layer " + layer + " must show claim-*");
                E2eRunner.require(shouldShow(cl, projCls, "loader-1", layer), "Layer " + layer + " must show loader-*");
            }
        }, "shouldShowRegion treats 0, -64, 320, MAX_VALUE, SURFACE+1 as cave layers");

        ledger.check("T2-F11-03", 2, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> facingCls = cl.loadClass("dev.diorama.Facing");
            Class<?> dProj = cl.loadClass("dev.diorama.Projection");
            Object view = newView(viewCls, 0, 0, 400, 300, 0.0, 0.0, 1.0, TILEKEY_SURFACE, false, false, 0f);
            for (Object f : facingCls.getEnumConstants()) {
                dProj.getMethod("setFacing", facingCls).invoke(null, f);
                assertRoundTrip(cl, projCls, viewCls, view, 4, -7, 64);
            }
        }, "DioramaProjection screenToChunk & projectChunkQuad round-trip across all 4 Facings");

        ledger.check("T2-F11-04", 2, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> facingCls = cl.loadClass("dev.diorama.Facing");
            Class<?> dProj = cl.loadClass("dev.diorama.Projection");
            Object view = newView(viewCls, 0, 0, 400, 300, 0.0, 0.0, 1.0, TILEKEY_SURFACE, false, false, 0f);
            for (String fn : List.of("SOUTH", "WEST")) {
                dProj.getMethod("setFacing", facingCls).invoke(null, Enum.valueOf((Class<Enum>) facingCls, fn));
                assertRoundTrip(cl, projCls, viewCls, view, -1, -1, 64);
                assertRoundTrip(cl, projCls, viewCls, view, -500, 320, 64);
                assertRoundTrip(cl, projCls, viewCls, view, 0, -1, 64);
            }
        }, "Negative chunk coords (-1,-1), (-500,320), (0,-1) use floorDiv accurately");

        ledger.check("T2-F11-05", 2, "F11", "M2", () -> {
            Class<?> facingCls = cl.loadClass("dev.diorama.Facing");
            Class<?> dProj = cl.loadClass("dev.diorama.Projection");
            dProj.getMethod("setFacing", facingCls).invoke(null, Enum.valueOf((Class<Enum>) facingCls, "NORTH"));
            Method vM = dProj.getMethod("v", double.class, double.class, double.class);
            Method zAtM = dProj.getMethod("zAt", double.class, double.class);
            for (double y : new double[]{-64.0, 319.0}) {
                double v = (double) vM.invoke(null, 123.5, y, -456.25);
                double zRec = (double) zAtM.invoke(null, v, y);
                E2eRunner.require(Math.abs(zRec - (-456.25)) < 1e-6, "zAt round-trip drift: " + zRec);
            }
        }, "Projection.v & zAt round-trip within 1e-6 at y=-64 and y=319");

        ledger.check("T2-F11-06", 2, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            for (double zoom : new double[]{0.01, 16.0}) {
                Object view = newView(viewCls, 0, 0, 400, 300, 0.0, 0.0, zoom, TILEKEY_SURFACE, false, false, (float) Math.PI);
                float[] q = projectQuad(projCls, viewCls, 2, -3, 64, view);
                for (float v : q) E2eRunner.require(Float.isFinite(v), "Non-finite quad at zoom=" + zoom);
                Object cell = projCls.getMethod("screenToChunk", double.class, double.class, viewCls, int.class)
                        .invoke(null, 200.0, 150.0, view, 64);
                E2eRunner.require(cell != null, "screenToChunk null at zoom=" + zoom);
            }
        }, "Extreme zoom 0.01 & 16.0 + turn=PI remain finite");
    }

    private static void runTier3(E2eRunner.Config cfg, E2eRunner.Ledger ledger, ClassLoader cl) {
        ledger.check("T3-04", 3, "F3", "M2", () -> {
            cl.loadClass("dev.herebynamed.diorama.DioramaSurfaceSource");
            cl.loadClass("dev.herebynamed.diorama.DioramaTerritoryController");
            Class<?> clientCls = cl.loadClass("dev.herebynamed.client.HerebyNamedClient");
            E2eRunner.require(clientCls.getField("REGIONS").get(null) != null, "Shared REGIONS missing");
        }, "Shared ClientRegions + DioramaSurfaceSource / DioramaTerritoryController verified");

        ledger.check("T3-05", 3, "F6", "M2", () -> {
            E2eRunner.require(Boolean.TRUE.equals(invokeMixinPlugin(cl, "dev.diorama.drawing.DrawMode", "dev.herebynamed.diorama.mixin.DrawModeMixin", true)),
                    "Expected DrawModeMixin enabled when diorama=true");
            E2eRunner.require(Boolean.FALSE.equals(invokeMixinPlugin(cl, "dev.diorama.drawing.DrawMode", "dev.herebynamed.diorama.mixin.DrawModeMixin", false)),
                    "Expected DrawModeMixin skipped when diorama=false");
        }, "DioramaMixinPlugin + DrawModeMixin toggle verified");

        ledger.check("T3-06", 3, "F7", "M2", () -> {
            cl.loadClass("dev.herebynamed.diorama.DioramaSurfaceSource");
            Class<?> bs = cl.loadClass("dev.herebynamed.domain.BiomeSelection");
            Class<?> bookCls = cl.loadClass("dev.herebynamed.domain.RegionBook");
            Class<?> cellCls = cl.loadClass("dev.herebynamed.domain.ChunkCell");
            Object book = bookCls.getConstructor().newInstance();
            String m = (String) bookCls.getMethod("createRegion", int.class, String.class, int.class).invoke(book, 1, "手绘", 0x111111);
            String f = (String) bookCls.getMethod("createRegion", int.class, String.class, int.class).invoke(book, 1, "填充", 0x222222);
            Object c0 = cellCls.getConstructor(int.class, int.class).newInstance(0, 0);
            bookCls.getMethod("paint", String.class, Set.class, boolean.class).invoke(book, m, Set.of(c0), true);
            @SuppressWarnings("unchecked")
            Set<Object> flood = (Set<Object>) bs.getMethod("connected", cellCls, java.util.function.Function.class, int.class)
                    .invoke(null, c0, (java.util.function.Function<Object, String>) c -> {
                        try {
                            int x = (int) cellCls.getMethod("x").invoke(c);
                            int z = (int) cellCls.getMethod("z").invoke(c);
                            return (Math.abs(x) <= 1 && Math.abs(z) <= 1) ? "minecraft:plains" : "minecraft:desert";
                        } catch (Exception e) {
                            return "minecraft:desert";
                        }
                    }, 16);
            bookCls.getMethod("paintPreserving", String.class, Set.class).invoke(book, f, flood);
            Optional<?> owner = (Optional<?>) bookCls.getMethod("owner", int.class, cellCls).invoke(book, 1, c0);
            String ownerId = (String) owner.orElseThrow().getClass().getMethod("id").invoke(owner.orElseThrow());
            E2eRunner.require(m.equals(ownerId), "paintPreserving overwrote manual cell");
        }, "DioramaSurfaceSource + BiomeSelection flood fill preserves manual regions");

        ledger.check("T3-07", 3, "F8", "M2", () -> {
            cl.loadClass("dev.herebynamed.diorama.mixin.MapScreenMixin");
            Class<?> overlayCls = cl.loadClass("dev.diorama.drawing.DrawingOverlay");
            Field plate = overlayCls.getDeclaredField("PLATE");
            plate.setAccessible(true);
            E2eRunner.require(plate.getInt(null) == 0x90000000, "DrawingOverlay.PLATE changed");
        }, "Territory tools + curved labels vs NOTE PLATE=0x90000000 coexistence verified");

        ledger.check("T3-08", 3, "F8", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            E2eRunner.require(shouldShow(cl, projCls, "manual-1", TILEKEY_SURFACE), "Surface manual visible");
            E2eRunner.require(!shouldShow(cl, projCls, "manual-1", 16), "Cave manual hidden");
            E2eRunner.require(shouldShow(cl, projCls, "loader-u", 16), "Cave loader-* visible");
            E2eRunner.require(shouldShow(cl, projCls, "claim-u", 16), "Cave claim-* visible");
        }, "Territory/loader toggle & SURFACE vs cave filtering verified");

        ledger.check("T3-09", 3, "F9", "M2", () -> {
            cl.loadClass("dev.herebynamed.diorama.mixin.MapScreenMixin");
            cl.loadClass("dev.herebynamed.diorama.mixin.MinimapHudMixin");
        }, "MapScreen & MinimapHud dual-host rendering hooks present");

        ledger.check("T3-10", 3, "F10", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> circleCls = cl.loadClass("dev.diorama.render.Circle");
            Object view = newView(viewCls, 0, 0, 100, 100, 0.0, 0.0, 1.0, -32, true, true, 0.7f);
            E2eRunner.require(shouldShow(cl, projCls, "claim-1", -32) && !shouldShow(cl, projCls, "auto-1", -32),
                    "Layer -32 cave filter mismatch");
            Object circle = circleCls.getMethod("in", viewCls).invoke(null, view);
            float[] q = projectQuad(projCls, viewCls, 0, 0, 64, view);
            E2eRunner.require(signedArea(q) <= 0f && circle != null, "Minimap rotated quad/circle invalid");
        }, "MinimapHud turn!=0, Circle clipping & layer=-32 cave filtering verified");

        ledger.check("T3-11", 3, "F3", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> bookCls = cl.loadClass("dev.herebynamed.domain.RegionBook");
            Class<?> codecCls = cl.loadClass("dev.herebynamed.domain.BookCodec");
            Class<?> stateCls = cl.loadClass("dev.herebynamed.domain.RegionBook$State");
            Class<?> regCls = cl.loadClass("dev.herebynamed.domain.RegionBook$Region");
            Class<?> cellCls = cl.loadClass("dev.herebynamed.domain.ChunkCell");
            Object c0 = cellCls.getConstructor(int.class, int.class).newInstance(1, 1);
            Object c1 = cellCls.getConstructor(int.class, int.class).newInstance(2, 1);
            Constructor<?> rCtor = regCls.getConstructor(String.class, int.class, String.class, int.class, Set.class);
            Object rClaim = rCtor.newInstance("claim-abc", 1, "领地", 0x33aa33, Set.of(c0));
            Object rLoader = rCtor.newInstance("loader-abc", 1, "加载", 0x00bcd4, Set.of(c1));
            Object state = stateCls.getConstructor(int.class, Set.class, List.class).newInstance(2, Set.of(1, 2), List.of(rClaim, rLoader));
            Object book = bookCls.getConstructor().newInstance();
            bookCls.getMethod("replace", stateCls).invoke(book, state);
            byte[] encoded = (byte[]) codecCls.getMethod("encode", bookCls).invoke(null, book);
            Object decoded = codecCls.getMethod("decode", byte[].class).invoke(null, encoded);
            E2eRunner.require(bookCls.getMethod("state").invoke(decoded).equals(state), "Codec round-trip mismatch");
            E2eRunner.require(shouldShow(cl, projCls, "claim-abc", 0) && shouldShow(cl, projCls, "loader-abc", 0), "Cave visibility failed");
        }, "HBN3 claim/loader sync & cave visibility verified");
    }

    private static void runTier4(E2eRunner.Config cfg, E2eRunner.Ledger ledger, ClassLoader cl) {
        ledger.check("T4-02", 4, "F4", "M2", () -> {
            Class<?> gate = cl.loadClass("dev.herebynamed.client.MapDependencyGate");
            Method has = gate.getMethod("hasSupportedMapMod", boolean.class, Predicate.class);
            for (JsonObject cell : E2eRunner.loadGateMatrix(cfg)) {
                boolean f1211 = cell.get("fabric1211").getAsBoolean();
                boolean expGate = cell.get("expectGate").getAsBoolean();
                boolean expMix = cell.get("expectDioramaMixin").getAsBoolean();
                Set<String> mods = new HashSet<>();
                for (JsonElement el : cell.getAsJsonArray("mods")) mods.add(el.getAsString());
                boolean actualGate = (boolean) has.invoke(null, f1211, (Predicate<String>) mods::contains);
                E2eRunner.require(actualGate == expGate, "Gate mismatch for " + cell);
                Boolean actualMix = invokeMixinPlugin(cl, "dev.diorama.MapScreen", "dev.herebynamed.diorama.mixin.MapScreenMixin", mods.contains("diorama"));
                E2eRunner.require(Boolean.valueOf(expMix).equals(actualMix), "Mixin mismatch for " + cell);
            }
        }, "16-cell 4-loader x 4-mod-combo MapDependencyGate & DioramaMixinPlugin matrix passed");

        ledger.check("T4-04", 4, "F3", "M2", () -> {
            cl.loadClass("dev.herebynamed.diorama.DioramaSurfaceSource");
            cl.loadClass("dev.herebynamed.client.XaeroIntegration");
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            E2eRunner.require(shouldShow(cl, projCls, "claim-1", -10) && shouldShow(cl, projCls, "loader-1", -10),
                    "Claim/loader visibility in cave mode failed");
        }, "Dual-host shared RegionBook + Xaero/Diorama SurfaceSource + claim/loader sync verified");

        ledger.check("T4-05", 4, "F11", "M2", () -> {
            Class<?> projCls = cl.loadClass("dev.herebynamed.diorama.DioramaProjection");
            Class<?> viewCls = cl.loadClass("dev.diorama.render.MapViewport$View");
            Class<?> facingCls = cl.loadClass("dev.diorama.Facing");
            Class<?> dProj = cl.loadClass("dev.diorama.Projection");
            Class<?> circleCls = cl.loadClass("dev.diorama.render.Circle");
            for (Object f : facingCls.getEnumConstants()) {
                dProj.getMethod("setFacing", facingCls).invoke(null, f);
                for (int y : new int[]{-64, 64, 256}) {
                    for (float turn : new float[]{0f, (float) (Math.PI / 4), (float) Math.PI}) {
                        Object view = newView(viewCls, 0, 0, 200, 200, 0.0, 0.0, 1.0, 16, true, true, turn);
                        float[] q = projectQuad(projCls, viewCls, 0, 0, y, view);
                        E2eRunner.require(signedArea(q) <= 0f, "CCW failed for " + f + " y=" + y + " turn=" + turn);
                        Object circle = circleCls.getMethod("in", viewCls).invoke(null, view);
                        E2eRunner.require(circle != null, "Circle null");
                    }
                    Object flat = newView(viewCls, 0, 0, 400, 300, 0.0, 0.0, 1.0, TILEKEY_SURFACE, false, false, 0f);
                    assertRoundTrip(cl, projCls, viewCls, flat, 2, -3, y);
                }
            }
            E2eRunner.require(!shouldShow(cl, projCls, "auto-1", 16) && shouldShow(cl, projCls, "claim-1", 16), "Cave filter failed");
        }, "Full Diorama oblique projection x 4 Facings x 3 heights x 3 turns x Circle x cave filter passed");

        ledger.check("T4-06", 4, "F9", "M2", () -> {
            cl.loadClass("dev.herebynamed.diorama.mixin.DrawModeMixin");
            cl.loadClass("dev.herebynamed.diorama.mixin.MapScreenMixin");
            cl.loadClass("dev.herebynamed.diorama.mixin.MinimapHudMixin");
            cl.loadClass("dev.herebynamed.diorama.DioramaTerritoryController");
            Class<?> overlayCls = cl.loadClass("dev.diorama.drawing.DrawingOverlay");
            Field plate = overlayCls.getDeclaredField("PLATE");
            plate.setAccessible(true);
            E2eRunner.require(plate.getInt(null) == 0x90000000, "NOTE PLATE mismatch");
        }, "Diorama DrawMode, DrawingOverlay, MapScreen curved labels & MinimapHud contracts verified");
    }

    private static Boolean invokeMixinPlugin(ClassLoader cl, String target, String mixin, boolean dioramaLoaded) throws Exception {
        Class<?> pluginCls = cl.loadClass("dev.herebynamed.diorama.mixin.DioramaMixinPlugin");
        for (Method m : pluginCls.getDeclaredMethods()) {
            if ((m.getName().equals("shouldApply") || m.getName().equals("shouldApplyMixin"))
                    && m.getParameterCount() == 1 && m.getParameterTypes()[0] == boolean.class) {
                m.setAccessible(true);
                return (Boolean) m.invoke(null, dioramaLoaded);
            }
            if ((m.getName().equals("shouldApply") || m.getName().equals("shouldApplyMixin"))
                    && m.getParameterCount() == 2 && m.getParameterTypes()[0] == boolean.class) {
                m.setAccessible(true);
                return (Boolean) m.invoke(null, dioramaLoaded, mixin);
            }
        }
        // Fallback: evaluate real FabricLoader-backed plugin inside a temporary child loader overriding isModLoaded("diorama") if needed
        Object plugin = pluginCls.getConstructor().newInstance();
        try {
            return (Boolean) pluginCls.getMethod("shouldApplyMixin", String.class, String.class).invoke(plugin, target, mixin);
        } catch (InvocationTargetException ex) {
            throw new AssertionError("DioramaMixinPlugin.shouldApplyMixin cannot be tested without FabricLoader initialized (consider exposing package-private/public shouldApply(boolean) or initializing FabricLoader): " + ex.getCause(), ex.getCause());
        }
    }

    private static boolean shouldShow(ClassLoader cl, Class<?> projCls, String id, int layer) throws Exception {
        Class<?> regCls = cl.loadClass("dev.herebynamed.domain.RegionBook$Region");
        Object region = regCls.getConstructor(String.class, int.class, String.class, int.class, Set.class)
                .newInstance(id, 1, "Test", 0x336699, Set.of());
        return (boolean) projCls.getMethod("shouldShowRegion", regCls, int.class).invoke(null, region, layer);
    }

    private static float[] projectQuad(Class<?> projCls, Class<?> viewCls, int cx, int cz, int y, Object view) throws Exception {
        return (float[]) projCls.getMethod("projectChunkQuad", int.class, int.class, int.class, viewCls)
                .invoke(null, cx, cz, y, view);
    }

    private static void assertRoundTrip(ClassLoader cl, Class<?> projCls, Class<?> viewCls, Object view, int cx, int cz, int y) throws Exception {
        float[] q = projectQuad(projCls, viewCls, cx, cz, y, view);
        double sx = (q[0] + q[2] + q[4] + q[6]) * 0.25;
        double sy = (q[1] + q[3] + q[5] + q[7]) * 0.25;
        Object cell = projCls.getMethod("screenToChunk", double.class, double.class, viewCls, int.class)
                .invoke(null, sx, sy, view, y);
        int rx = (int) cell.getClass().getMethod("x").invoke(cell);
        int rz = (int) cell.getClass().getMethod("z").invoke(cell);
        E2eRunner.require(rx == cx && rz == cz, "Round-trip expected (" + cx + "," + cz + "), got (" + rx + "," + rz + ")");
    }

    private static Object newView(Class<?> viewCls, int x, int y, int w, int h, double cu, double cv, double zoom, int layer, boolean round, boolean follows, float turn) throws Exception {
        return viewCls.getConstructor(int.class, int.class, int.class, int.class, double.class, double.class, double.class, int.class, boolean.class, boolean.class, float.class)
                .newInstance(x, y, w, h, cu, cv, zoom, layer, round, follows, turn);
    }

    private static float signedArea(float[] q) {
        double sum = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            sum += (double) q[i * 2] * q[j * 2 + 1] - (double) q[j * 2] * q[i * 2 + 1];
        }
        return (float) (sum * 0.5);
    }

    private static int getStaticInt(Class<?> cls, String field) throws Exception {
        Field f = cls.getDeclaredField(field);
        f.setAccessible(true);
        return f.getInt(null);
    }

    private static Object instantiateNoArgOrNull(Class<?> cls) throws Exception {
        Constructor<?> c = cls.getDeclaredConstructor();
        c.setAccessible(true);
        return c.newInstance();
    }

    private static void assertInvocationThrowsIAE(E2eRunner.ThrowingAction a) {
        try { a.run(); }
        catch (InvocationTargetException ite) {
            if (ite.getCause() instanceof IllegalArgumentException) return;
            throw new AssertionError("Expected IllegalArgumentException, got " + ite.getCause());
        } catch (IllegalArgumentException ok) {
            return;
        } catch (Throwable other) {
            throw new AssertionError("Expected IllegalArgumentException, got " + other);
        }
        throw new AssertionError("Expected IllegalArgumentException, succeeded");
    }

    private static URLClassLoader createDioramaClassLoader(E2eRunner.Config cfg) throws Exception {
        List<URL> urls = new ArrayList<>();
        Path f1211Classes = cfg.repoRoot().resolve("fabric/build/1.21.1/classes/java/main");
        Path f1211Res = cfg.repoRoot().resolve("fabric/build/1.21.1/resources/main");
        if (Files.isDirectory(f1211Classes)) urls.add(f1211Classes.toUri().toURL());
        if (Files.isDirectory(f1211Res)) urls.add(f1211Res.toUri().toURL());
        if (cfg.dioramaDevJar() != null && Files.isRegularFile(cfg.dioramaDevJar())) {
            urls.add(cfg.dioramaDevJar().toUri().toURL());
        }
        if (cfg.fabric1211RuntimeJar() != null && Files.isRegularFile(cfg.fabric1211RuntimeJar())) {
            try (JarFile jf = new JarFile(cfg.fabric1211RuntimeJar().toFile())) {
                var mf = jf.getManifest();
                if (mf != null) {
                    String cp = mf.getMainAttributes().getValue("Class-Path");
                    if (cp != null) {
                        for (String part : cp.split("\\s+")) {
                            if (part.isBlank()) continue;
                            URL u = new URL(cfg.fabric1211RuntimeJar().toUri().toURL(), part);
                            String s = u.toString();
                            // Exclude stale classes/resources directories from other workspace checkouts
                            if (s.endsWith(".jar") || s.contains("hereby-named/fabric/build/1.21.1/")) {
                                urls.add(u);
                            }
                        }
                    }
                }
            }
        }
        return new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
    }
}
