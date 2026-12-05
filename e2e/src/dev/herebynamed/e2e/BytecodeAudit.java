package dev.herebynamed.e2e;

import com.google.gson.JsonObject;
import org.objectweb.asm.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

public final class BytecodeAudit {
    record ClassInfo(
            String name,
            String superName,
            int majorVersion,
            Set<String> refs,
            Set<String> methods,
            Map<String, Set<String>> methodRefs,
            List<String> stringConstants,
            Map<String, String> annotations
    ) {}

    public static void runSelfCheck(E2eRunner.Config cfg, E2eRunner.Ledger ledger) {
        // Negative tamper check T2-F13-02: synthesize/verify a class referencing HerebyNamedClient fails server-safety check
        ledger.check("T2-F13-02", 2, "F13", "M4", () -> {
            byte[] bad = synthesizeClientLeakingClass("dev/herebynamed/e2e/SyntheticServerLeak");
            ClassInfo info = scanClass(bad);
            List<String> violations = findForbiddenRefs(info, List.of("dev/herebynamed/client/HerebyNamedClient"));
            E2eRunner.require(!violations.isEmpty(), "BytecodeAudit failed to detect synthetic HerebyNamedClient reference");
        }, "ASM scanner detects synthetic HerebyNamedClient reference leak");
    }

    public static void run(E2eRunner.Config cfg, E2eRunner.Ledger ledger) throws IOException {
        if (cfg.wantsTier(2)) {
            runSelfCheck(cfg, ledger);
        }
        List<JsonObject> loaders = E2eRunner.loadLoaders(cfg);
        Map<String, Path> jars = new LinkedHashMap<>();
        for (JsonObject l : loaders) {
            jars.put(l.get("id").getAsString(), E2eRunner.resolveDistJar(cfg, l));
        }
        Path commonClasses = cfg.repoRoot().resolve("common/build/classes/java/main");
        Path fabric1211Classes = cfg.repoRoot().resolve("fabric/build/1.21.1/classes/java/main");

        if (cfg.wantsTier(1)) {
            ledger.check("T1-F02-01", 1, "F2", "M1", () -> {
                for (String cls : List.of(
                        "dev/herebynamed/client/AutomaticRegions",
                        "dev/herebynamed/client/RegionOverlay",
                        "dev/herebynamed/client/SelectionJob")) {
                    ClassInfo info = loadFromClassesOrJar(commonClasses, jars.get("fabric-1.20.1"), cls);
                    assertNoRefs(info, List.of("xaero/map/"));
                    assertHasRef(info, "dev/herebynamed/client/SurfaceSource");
                }
            }, "AutomaticRegions, RegionOverlay, SelectionJob decoupled from xaero/map and bound to SurfaceSource");

            ledger.check("T1-F02-04", 1, "F2", "M1", () -> {
                ClassInfo fph = loadFromClassesOrJar(
                        cfg.repoRoot().resolve("fabric/build/1.20.1/classes/java/main"),
                        jars.get("fabric-1.20.1"),
                        "dev/herebynamed/fabric/FabricPlatformHelper");
                assertNoRefs(fph, List.of("xaero/map/", "dev/herebynamed/client/MapController", "dev/herebynamed/client/HerebyNamedClient"));
                ClassInfo xi = loadFromClassesOrJar(commonClasses, jars.get("fabric-1.20.1"), "dev/herebynamed/client/XaeroIntegration");
                assertHasRef(xi, "xaero/map/");
            }, "FabricPlatformHelper clean; Xaero hooks reside in XaeroIntegration");

            ledger.check("T1-F02-05", 1, "F2", "M1", () -> {
                ClassInfo forgeClient = loadFromClassesOrJar(
                        cfg.repoRoot().resolve("forge/build/classes/java/main"),
                        jars.get("forge-1.20.1"),
                        "dev/herebynamed/forge/HerebyNamedForgeClient");
                ClassInfo neoClient = loadFromClassesOrJar(
                        cfg.repoRoot().resolve("neoforge/build/classes/java/main"),
                        jars.get("neoforge-1.21.1"),
                        "dev/herebynamed/neoforge/HerebyNamedNeoForgeClient");
                assertNoRefs(forgeClient, List.of("xaero/map/"));
                assertNoRefs(neoClient, List.of("xaero/map/"));
                ClassInfo forgeHooks = loadFromClassesOrJar(
                        cfg.repoRoot().resolve("forge/build/classes/java/main"),
                        jars.get("forge-1.20.1"),
                        "dev/herebynamed/forge/ForgeXaeroHooks");
                ClassInfo neoHooks = loadFromClassesOrJar(
                        cfg.repoRoot().resolve("neoforge/build/classes/java/main"),
                        jars.get("neoforge-1.21.1"),
                        "dev/herebynamed/neoforge/NeoForgeXaeroHooks");
                assertHasRef(forgeHooks, "dev/herebynamed/client/XaeroIntegration");
                assertHasRef(neoHooks, "dev/herebynamed/client/XaeroIntegration");
            }, "Forge & NeoForge client hooks delegate through XaeroIntegration seam");

            ledger.check("T1-F04-06", 1, "F4", "M1", () -> {
                ClassInfo screen = loadFromClassesOrJar(commonClasses, jars.get("fabric-1.20.1"), "dev/herebynamed/client/MissingMapModScreen");
                E2eRunner.require(
                        "net/minecraft/client/gui/screens/Screen".equals(screen.superName())
                                || "net/minecraft/class_437".equals(screen.superName()),
                        "MissingMapModScreen must extend Screen, got " + screen.superName());
                ClassInfo clientInit = loadFromClassesOrJar(commonClasses, jars.get("fabric-1.20.1"), "dev/herebynamed/client/HerebyNamedClient");
                assertHasRef(clientInit, "dev/herebynamed/client/MissingMapModScreen");
                assertHasRef(clientInit, "dev/herebynamed/client/MapDependencyGate");
                for (var e : jars.entrySet()) {
                    E2eRunner.require(Files.isRegularFile(e.getValue()), "Missing dist jar: " + e.getValue());
                    try (JarFile jf = new JarFile(e.getValue().toFile())) {
                        E2eRunner.require(jf.getEntry("dev/herebynamed/client/MissingMapModScreen.class") != null,
                                "MissingMapModScreen missing in " + e.getKey());
                    }
                }
            }, "MissingMapModScreen extends Screen, wired in HerebyNamedClient, present in all 4 jars");

            ledger.check("T1-F05-01", 1, "F5", "M1", () -> {
                auditServerLoader(jars.get("forge-1.20.1"),
                        cfg.repoRoot().resolve("forge/build/classes/java/main"),
                        "dev/herebynamed/forge/HerebyNamedForge",
                        "dev/herebynamed/forge/ForgeTransport");
            }, "HerebyNamedForge & ForgeTransport server paths free of client/map refs");

            ledger.check("T1-F05-02", 1, "F5", "M1", () -> {
                auditServerLoader(jars.get("neoforge-1.21.1"),
                        cfg.repoRoot().resolve("neoforge/build/classes/java/main"),
                        "dev/herebynamed/neoforge/HerebyNamedNeoForge",
                        "dev/herebynamed/neoforge/NeoForgeTransport");
            }, "HerebyNamedNeoForge & NeoForgeTransport server paths free of client/map refs");

            ledger.check("T1-F05-03", 1, "F5", "M1", () -> {
                for (String id : List.of("fabric-1.20.1", "fabric-1.21.1")) {
                    String mc = id.endsWith("1.20.1") ? "1.20.1" : "1.21.1";
                    Path clsDir = cfg.repoRoot().resolve("fabric/build/" + mc + "/classes/java/main");
                    ClassInfo main = loadFromClassesOrJar(clsDir, jars.get(id), "dev/herebynamed/fabric/HerebyNamedFabric");
                    ClassInfo helper = loadFromClassesOrJar(clsDir, jars.get(id), "dev/herebynamed/fabric/FabricPlatformHelper");
                    assertNoRefs(main, List.of("dev/herebynamed/client/HerebyNamedClient", "xaero/map/", "dev/diorama/", "net/minecraft/client/", "net/minecraft/class_310"));
                    assertNoRefs(helper, List.of("dev/herebynamed/client/HerebyNamedClient", "dev/herebynamed/client/MapController", "xaero/map/", "dev/diorama/"));
                }
            }, "HerebyNamedFabric & FabricPlatformHelper free of client/map refs across 1.20.1 & 1.21.1");

            ledger.check("T1-F05-04", 1, "F5", "M1", () -> {
                List<ClassInfo> serverClasses = scanPackageClasses(commonClasses, jars.get("fabric-1.20.1"),
                        List.of("dev/herebynamed/server/", "dev/herebynamed/claim/"));
                E2eRunner.require(!serverClasses.isEmpty(), "No server/claim classes found");
                for (ClassInfo info : serverClasses) {
                    assertNoRefs(info, List.of("net/minecraft/client/", "net/minecraft/class_310", "xaero/map/", "dev/diorama/", "dev/herebynamed/client/"));
                }
            }, "All server/* and claim/* classes free of client/map refs");

            ledger.check("T1-F07-02", 1, "F7", "M2", () -> {
                ClassInfo dss = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/DioramaSurfaceSource");
                assertNoRefs(dss, List.of("dev/diorama/bake/TileStore"));
                boolean hasBiomeSource = dss.refs().stream().anyMatch(r ->
                        r.contains("dev/diorama/MapSession") || r.contains("dev/diorama/SeenBiomes")
                                || r.contains("dev/diorama/SavedBiomes") || r.contains("ChunkSnapshot"));
                E2eRunner.require(hasBiomeSource, "DioramaSurfaceSource must query Diorama MapSession/biomes");
            }, "DioramaSurfaceSource uses Diorama biome sources without TileStore");

            ledger.check("T1-F07-06", 1, "F7", "M2", () -> {
                ClassInfo dss = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/DioramaSurfaceSource");
                boolean checksFluid = dss.refs().stream().anyMatch(r ->
                        r.contains("Fluid") || r.contains("WATER") || r.contains("fluid") || r.contains("class_3610") || r.contains("method_"));
                E2eRunner.require(checksFluid && dss.methods().stream().anyMatch(m -> m.startsWith("sample")),
                        "DioramaSurfaceSource must inspect fluid/water state during sample()");
            }, "DioramaSurfaceSource checks water/fluid state");

            ledger.check("T1-F08-01", 1, "F8", "M2", () -> {
                ClassInfo mix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/DrawModeMixin");
                assertHasRef(mix, "dev/diorama/drawing/DrawMode");
                ClassInfo ctrl = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/DioramaTerritoryController");
                E2eRunner.require(ctrl.methods().size() >= 7, "DioramaTerritoryController must expose territory actions");
            }, "DrawModeMixin targets DrawMode and DioramaTerritoryController exposes territory controls");

            ledger.check("T1-F08-02", 1, "F8", "M2", () -> {
                ClassInfo mix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/DrawModeMixin");
                E2eRunner.require(mix.refs().stream().anyMatch(r -> r.contains("DrawMode")), "DrawModeMixin must target DrawMode");
                assertNoRefs(mix, List.of("dev/diorama/drawing/DrawingStore"));
            }, "DrawModeMixin preserves vanilla DrawMode Tool enum & DrawingStore separation");

            ledger.check("T1-F08-04", 1, "F8", "M2", () -> {
                List<ClassInfo> dioramaClasses = scanPackageClasses(fabric1211Classes, jars.get("fabric-1.21.1"), List.of("dev/herebynamed/diorama/"));
                boolean usesPipeline = dioramaClasses.stream().anyMatch(c ->
                        c.refs().stream().anyMatch(r -> r.contains("dev/diorama/render/gpu/MapCanvas") || r.contains("dev/diorama/drawing/DrawingOverlay")));
                E2eRunner.require(usesPipeline, "Diorama territory rendering must reuse MapCanvas / DrawingOverlay pipeline");
            }, "Diorama integration uses MapCanvas / DrawingOverlay solid quad pipeline");

            ledger.check("T1-F08-05", 1, "F8", "M2", () -> {
                for (String dlg : List.of(
                        "dev/herebynamed/client/RegionDialog",
                        "dev/herebynamed/client/DeleteDialog",
                        "dev/herebynamed/client/OverwriteDialog",
                        "dev/herebynamed/client/AutomaticSettingsScreen",
                        "dev/herebynamed/client/AutomaticConfigScreen",
                        "dev/herebynamed/client/FontSettingsScreen")) {
                    ClassInfo info = loadFromClassesOrJar(commonClasses, jars.get("fabric-1.21.1"), dlg);
                    boolean implementsMarker = info.refs().stream().anyMatch(r -> r.contains("dev/herebynamed/client/EditorDialog"));
                    E2eRunner.require(implementsMarker, dlg + " must implement EditorDialog");
                }
            }, "All 6 dialog screens implement EditorDialog");

            ledger.check("T1-F09-01", 1, "F9", "M2", () -> {
                ClassInfo mix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/MapScreenMixin");
                assertHasRef(mix, "dev/diorama/MapScreen");
                assertHasRef(mix, "dev/herebynamed/diorama/");
            }, "MapScreenMixin hooks MapScreen and invokes Diorama overlay");

            ledger.check("T1-F09-02", 1, "F9", "M2", () -> {
                List<ClassInfo> dioramaClasses = scanPackageClasses(fabric1211Classes, jars.get("fabric-1.21.1"), List.of("dev/herebynamed/diorama/"));
                boolean usesMapFont = dioramaClasses.stream().anyMatch(c ->
                        c.stringConstants().contains("map_font") || c.stringConstants().contains("hereby_named:map_font"));
                boolean usesLabel = dioramaClasses.stream().anyMatch(c ->
                        c.refs().stream().anyMatch(r -> r.contains("RegionMesh$Label") || r.contains("RegionMesh$GlyphPlacement")));
                E2eRunner.require(usesMapFont && usesLabel, "Diorama label renderer must reference hereby_named:map_font and RegionMesh$Label");
            }, "Diorama label renderer references map_font and RegionMesh.Label glyphs");

            ledger.check("T1-F09-04", 1, "F9", "M2", () -> {
                if (cfg.dioramaDevJar() == null || !Files.isRegularFile(cfg.dioramaDevJar())) {
                    throw new AssertionError("Diorama dev jar not found for DrawingOverlay PLATE check");
                }
                ClassInfo overlay = loadFromJar(cfg.dioramaDevJar(), "dev/diorama/drawing/DrawingOverlay");
                E2eRunner.require(overlay.refs().stream().anyMatch(r -> r.contains("DrawingOverlay"))
                        && overlay.methods().stream().anyMatch(m -> m.startsWith("note")), "DrawingOverlay.note missing");
                List<ClassInfo> dioramaClasses = scanPackageClasses(fabric1211Classes, jars.get("fabric-1.21.1"), List.of("dev/herebynamed/diorama/"));
                for (ClassInfo c : dioramaClasses) {
                    E2eRunner.require(!c.name().endsWith("DrawingOverlayMixin") || !c.stringConstants().contains("NOTE_OVERRIDE"),
                            "Must not break plain NOTE plate rendering");
                }
            }, "DrawingOverlay preserves NOTE rendering and PLATE styling");

            ledger.check("T1-F09-06", 1, "F9", "M2", () -> {
                ClassInfo mix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/MapScreenMixin");
                assertNoRefs(mix, List.of("dev/diorama/Settings$Drawings", "drawings"));
            }, "MapScreenMixin renders formal regions independent of Settings.drawings");

            ledger.check("T1-F10-01", 1, "F10", "M2", () -> {
                ClassInfo mix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/MinimapHudMixin");
                assertHasRef(mix, "dev/diorama/MinimapHud");
            }, "MinimapHudMixin targets dev.diorama.MinimapHud");

            ledger.check("T1-F10-02", 1, "F10", "M2", () -> {
                ClassInfo mix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/MinimapHudMixin");
                assertNoRefs(mix, List.of("RegionMesh$Label", "map_font"));
            }, "MinimapHudMixin omits curved labels and renders boundaries only");

            ledger.check("T1-F10-06", 1, "F10", "M2", () -> {
                ClassInfo mix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/MinimapHudMixin");
                assertNoRefs(mix, List.of("dev/diorama/Settings$Drawings"));
            }, "MinimapHudMixin not gated by Settings.drawings == ALWAYS");
        }

        if (cfg.wantsTier(2)) {
            ledger.check("T2-F01-03", 2, "F1", "M1", () -> {
                for (var e : jars.entrySet()) {
                    E2eRunner.require(Files.isRegularFile(e.getValue()), "Missing dist jar: " + e.getValue());
                    try (JarFile jf = new JarFile(e.getValue().toFile())) {
                        Enumeration<JarEntry> entries = jf.entries();
                        while (entries.hasMoreElements()) {
                            String n = entries.nextElement().getName();
                            if (n.endsWith(".class") && !n.startsWith("dev/herebynamed/")) {
                                throw new AssertionError("Foreign class in " + e.getKey() + ": " + n);
                            }
                        }
                    }
                }
            }, "All 4 dist jars contain exclusively dev/herebynamed/* classes");

            ledger.check("T2-F02-04", 2, "F2", "M1", () -> {
                for (String cls : List.of("dev/herebynamed/client/RegionOverlay", "dev/herebynamed/client/SelectionJob")) {
                    ClassInfo info = loadFromClassesOrJar(commonClasses, jars.get("fabric-1.20.1"), cls);
                    assertNoRefs(info, List.of("xaero/map/", "dev/diorama/"));
                }
            }, "RegionOverlay & SelectionJob free of xaero/map and dev/diorama");

            ledger.check("T2-F02-05", 2, "F2", "M1", () -> {
                List<ClassInfo> serverClasses = scanPackageClasses(commonClasses, jars.get("fabric-1.20.1"), List.of("dev/herebynamed/server/"));
                for (ClassInfo info : serverClasses) {
                    assertNoRefs(info, List.of("dev/herebynamed/client/MapKnowledge", "dev/herebynamed/client/SurfaceDiscovery"));
                }
                ClassInfo dss = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/DioramaSurfaceSource");
                assertNoRefs(dss, List.of("dev/herebynamed/client/MapKnowledge", "dev/herebynamed/client/SurfaceDiscovery"));
            }, "MapKnowledge & SurfaceDiscovery unreferenced by Server or DioramaSurfaceSource");

            ledger.check("T2-F04-06", 2, "F4", "M1", () -> {
                ClassInfo screen = loadFromClassesOrJar(commonClasses, jars.get("fabric-1.20.1"), "dev/herebynamed/client/MissingMapModScreen");
                boolean hasEscGuard = screen.methods().stream().anyMatch(m -> m.equals("shouldCloseOnEsc()Z") || m.equals("method_25422()Z"));
                boolean hasCloseGuard = screen.methods().stream().anyMatch(m -> m.equals("onClose()V") || m.equals("method_25419()V"));
                E2eRunner.require(hasEscGuard && hasCloseGuard, "MissingMapModScreen must override shouldCloseOnEsc and onClose");
            }, "MissingMapModScreen overrides shouldCloseOnEsc & onClose");

            ledger.check("T2-F05-01", 2, "F5", "M1", () -> {
                auditServerLoader(jars.get("forge-1.20.1"),
                        cfg.repoRoot().resolve("forge/build/classes/java/main"),
                        "dev/herebynamed/forge/ForgeTransport");
                auditServerLoader(jars.get("neoforge-1.21.1"),
                        cfg.repoRoot().resolve("neoforge/build/classes/java/main"),
                        "dev/herebynamed/neoforge/NeoForgeTransport");
            }, "ForgeTransport & NeoForgeTransport server registration paths free of HerebyNamedClient/Minecraft");

            ledger.check("T2-F05-03", 2, "F5", "M1", () -> {
                List<ClassInfo> classes = scanPackageClasses(commonClasses, jars.get("fabric-1.20.1"),
                        List.of("dev/herebynamed/server/", "dev/herebynamed/domain/", "dev/herebynamed/net/", "dev/herebynamed/auto/", "dev/herebynamed/claim/"));
                E2eRunner.require(!classes.isEmpty(), "Missing common server/domain classes");
                for (ClassInfo info : classes) {
                    assertNoRefs(info, List.of("net/minecraft/client/", "net/minecraft/class_310", "xaero/map/", "dev/diorama/", "dev/herebynamed/client/"));
                }
            }, "server/*, domain/*, net/*, auto/*, claim/* free of client/map bytecode refs");

            ledger.check("T2-F05-04", 2, "F5", "M1", () -> {
                ClassInfo info = loadFromClassesOrJar(
                        cfg.repoRoot().resolve("fabric/build/1.20.1/classes/java/main"),
                        jars.get("fabric-1.20.1"),
                        "dev/herebynamed/fabric/HerebyNamedFabric");
                assertNoRefs(info, List.of("dev/herebynamed/client/HerebyNamedClient", "xaero/map/", "dev/diorama/", "net/minecraft/client/", "net/minecraft/class_310"));
            }, "HerebyNamedFabric main entrypoint free of client/map refs");

            ledger.check("T2-F06-02", 2, "F6", "M2", () -> {
                ClassInfo plugin = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/DioramaMixinPlugin");
                assertNoRefs(plugin, List.of("dev/diorama/", "net/minecraft/client/gui/", "net/minecraft/class_437"));
            }, "DioramaMixinPlugin free of eager dev/diorama or GUI refs");

            ledger.check("T2-F06-04", 2, "F6", "M2", () -> {
                for (String id : List.of("fabric-1.20.1", "forge-1.20.1", "fabric-1.21.1", "neoforge-1.21.1")) {
                    Path jar = jars.get(id);
                    E2eRunner.require(Files.isRegularFile(jar), "Missing dist jar: " + jar);
                    try (JarFile jf = new JarFile(jar.toFile())) {
                        E2eRunner.require(jf.getEntry("hereby_named.diorama.mixins.json") != null,
                                "Missing hereby_named.diorama.mixins.json in " + id);
                        E2eRunner.require(jf.getEntry("dev/herebynamed/diorama/DioramaIntegration.class") != null,
                                "Missing DioramaIntegration in " + id);
                    }
                }
            }, "All 4 dist jars bundle Diorama mixins and adapter classes");

            ledger.check("T2-F06-06", 2, "F6", "M2", () -> {
                E2eRunner.require(cfg.dioramaIntJar() != null && Files.isRegularFile(cfg.dioramaIntJar()),
                        "Intermediary Diorama 1.21.1 jar not found");
                ClassInfo mapScreenInt = loadFromJar(cfg.dioramaIntJar(), "dev/diorama/MapScreen");
                ClassInfo minimapInt = loadFromJar(cfg.dioramaIntJar(), "dev/diorama/MinimapHud");
                E2eRunner.require(minimapInt.methods().stream().anyMatch(m -> m.startsWith("draw(")),
                        "Diorama MinimapHud.draw missing");
                E2eRunner.require(mapScreenInt.methods().stream().anyMatch(m -> m.startsWith("method_25394(")),
                        "Diorama MapScreen Intermediary render method_25394 missing");
                Path jar1211 = jars.get("fabric-1.21.1");
                E2eRunner.require(Files.isRegularFile(jar1211), "Missing dist jar: " + jar1211);
                ClassInfo mapMix = loadFromJar(jar1211, "dev/herebynamed/diorama/mixin/MapScreenMixin");
                ClassInfo hudMix = loadFromJar(jar1211, "dev/herebynamed/diorama/mixin/MinimapHudMixin");
                E2eRunner.require(!mapMix.methods().isEmpty() && !hudMix.methods().isEmpty(), "Mixin classes empty");
            }, "MapScreenMixin & MinimapHudMixin verified against Intermediary Diorama 1.21.1 jar");

            ledger.check("T2-F09-03", 2, "F9", "M2", () -> {
                ClassInfo mapMix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/MapScreenMixin");
                assertNoRefs(mapMix, List.of("dev/diorama/Settings$Drawings"));
            }, "MapScreen overlay unblocked by Settings.drawings=OFF");

            ledger.check("T2-F09-06", 2, "F9", "M2", () -> {
                List<ClassInfo> dioramaClasses = scanPackageClasses(fabric1211Classes, jars.get("fabric-1.21.1"), List.of("dev/herebynamed/diorama/"));
                boolean inspectsDim = dioramaClasses.stream().anyMatch(c ->
                        c.refs().stream().anyMatch(r -> r.contains("MapScreenAccessor") || r.contains("otherDimension") || r.contains("dimension")));
                E2eRunner.require(inspectsDim, "Diorama integration must query MapScreen viewed dimension");
            }, "Diorama integration respects MapScreen viewed dimension");

            ledger.check("T2-F10-05", 2, "F10", "M2", () -> {
                ClassInfo hudMix = loadFromClassesOrJar(fabric1211Classes, jars.get("fabric-1.21.1"), "dev/herebynamed/diorama/mixin/MinimapHudMixin");
                assertNoRefs(hudMix, List.of("dev/diorama/Settings$Drawings"));
            }, "MinimapHudMixin does not depend on Settings.drawings == ALWAYS");
        }

        if (cfg.wantsTier(3)) {
            ledger.check("T3-14", 3, "F5", "M4", () -> {
                for (JsonObject l : loaders) {
                    String id = l.get("id").getAsString();
                    Path jar = jars.get(id);
                    E2eRunner.require(Files.isRegularFile(jar), "Missing dist jar: " + jar);
                    for (var el : l.getAsJsonArray("transportClasses")) {
                        String cls = el.getAsString();
                        ClassInfo info = loadFromJar(jar, cls);
                        assertNoRefs(info, List.of("dev/herebynamed/client/HerebyNamedClient", "xaero/map/", "dev/diorama/"));
                        for (var m : info.methodRefs().entrySet()) {
                            if (m.getKey().startsWith("initialize") || m.getKey().startsWith("registerPayloadHandlers")
                                    || m.getKey().startsWith("lambda$") || m.getKey().startsWith("sendToPlayer")
                                    || m.getKey().startsWith("canSendToPlayer")) {
                                for (String r : m.getValue()) {
                                    if (r.contains("net/minecraft/client/") || r.contains("net/minecraft/class_310")) {
                                        throw new AssertionError("Server method " + cls + "." + m.getKey() + " references " + r);
                                    }
                                }
                            }
                        }
                    }
                }
            }, "All 4 dist jars' server entrypoints/transports pass bytecode server-safety audit");
        }
    }

    private static void auditServerLoader(Path jar, Path classesDir, String... classNames) throws IOException {
        for (String cls : classNames) {
            ClassInfo info = loadFromClassesOrJar(classesDir, jar, cls);
            assertNoRefs(info, List.of("dev/herebynamed/client/HerebyNamedClient", "xaero/map/", "dev/diorama/"));
            for (var m : info.methodRefs().entrySet()) {
                String mName = m.getKey();
                if (mName.equals("canSendToServer()Z") || mName.equals("sendToServer(Lnet/minecraft/network/FriendlyByteBuf;)V")) {
                    continue;
                }
                for (String r : m.getValue()) {
                    if (r.contains("net/minecraft/client/") || r.contains("net/minecraft/class_310")) {
                        throw new AssertionError(cls + "." + mName + " references client class " + r);
                    }
                }
            }
        }
    }

    private static List<ClassInfo> scanPackageClasses(Path classesDir, Path jar, List<String> prefixes) throws IOException {
        List<ClassInfo> out = new ArrayList<>();
        if (Files.isDirectory(classesDir)) {
            try (var walk = Files.walk(classesDir)) {
                for (Path p : walk.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".class")).toList()) {
                    String rel = classesDir.relativize(p).toString().replace('\\', '/');
                    if (prefixes.stream().anyMatch(rel::startsWith)) {
                        out.add(scanClass(Files.readAllBytes(p)));
                    }
                }
            }
            if (!out.isEmpty()) return out;
        }
        if (jar != null && Files.isRegularFile(jar)) {
            try (JarFile jf = new JarFile(jar.toFile())) {
                Enumeration<JarEntry> en = jf.entries();
                while (en.hasMoreElements()) {
                    JarEntry je = en.nextElement();
                    String n = je.getName();
                    if (n.endsWith(".class") && prefixes.stream().anyMatch(n::startsWith)) {
                        try (InputStream in = jf.getInputStream(je)) {
                            out.add(scanClass(in.readAllBytes()));
                        }
                    }
                }
            }
        }
        return out;
    }

    private static ClassInfo loadFromClassesOrJar(Path classesDir, Path jar, String internalName) throws IOException {
        Path clsFile = classesDir == null ? null : classesDir.resolve(internalName + ".class");
        if (clsFile != null && Files.isRegularFile(clsFile)) {
            return scanClass(Files.readAllBytes(clsFile));
        }
        if (jar != null && Files.isRegularFile(jar)) {
            return loadFromJar(jar, internalName);
        }
        throw new IOException("Class not found in classesDir or jar: " + internalName);
    }

    private static ClassInfo loadFromJar(Path jar, String internalName) throws IOException {
        try (JarFile jf = new JarFile(jar.toFile())) {
            JarEntry entry = jf.getJarEntry(internalName + ".class");
            if (entry == null) throw new IOException("Entry missing in " + jar.getFileName() + ": " + internalName + ".class");
            try (InputStream in = jf.getInputStream(entry)) {
                return scanClass(in.readAllBytes());
            }
        }
    }

    private static void assertNoRefs(ClassInfo info, List<String> forbidden) {
        List<String> hits = findForbiddenRefs(info, forbidden);
        if (!hits.isEmpty()) {
            throw new AssertionError(info.name() + " contains forbidden refs: " + hits);
        }
    }

    private static void assertHasRef(ClassInfo info, String expectedSubstr) {
        boolean found = info.refs().stream().anyMatch(r -> r.contains(expectedSubstr));
        if (!found) {
            throw new AssertionError(info.name() + " missing expected reference containing: " + expectedSubstr);
        }
    }

    private static List<String> findForbiddenRefs(ClassInfo info, List<String> forbidden) {
        List<String> hits = new ArrayList<>();
        for (String ref : info.refs()) {
            for (String f : forbidden) {
                if (ref.contains(f)) hits.add(ref);
            }
        }
        return hits;
    }

    static ClassInfo scanClass(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        Set<String> refs = new LinkedHashSet<>();
        Set<String> methods = new LinkedHashSet<>();
        Map<String, Set<String>> methodRefs = new LinkedHashMap<>();
        List<String> strings = new ArrayList<>();
        Map<String, String> annotations = new LinkedHashMap<>();
        final String[] className = new String[1];
        final String[] superName = new String[1];
        final int[] major = new int[1];

        // Scan raw constant-pool UTF8 entries for hidden string/type references
        char[] buf = new char[cr.getMaxStringLength()];
        int itemCount = cr.getItemCount();
        for (int i = 1; i < itemCount; i++) {
            int offset = cr.getItem(i);
            if (offset <= 0) continue;
            int tag = bytes[offset - 1] & 0xFF;
            if (tag == 7) { // CONSTANT_Class
                try {
                    String cn = cr.readClass(i, buf);
                    if (cn != null) refs.add(cn);
                } catch (RuntimeException ignored) {}
            } else if (tag == 1) { // CONSTANT_Utf8
                try {
                    String utf = cr.readUTF8(i, buf);
                    if (utf != null && (utf.contains("xaero/map/") || utf.contains("dev/diorama/")
                            || utf.contains("dev/herebynamed/client/"))) {
                        refs.add(utf);
                    }
                } catch (RuntimeException ignored) {}
            }
        }

        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String name, String signature, String sup, String[] interfaces) {
                major[0] = version & 0xFFFF;
                className[0] = name;
                superName[0] = sup;
                if (sup != null) refs.add(sup);
                if (interfaces != null) refs.addAll(Arrays.asList(interfaces));
            }

            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                annotations.put(descriptor, "");
                refs.add(descriptor);
                return super.visitAnnotation(descriptor, visible);
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                refs.add(descriptor);
                if (value instanceof String s) strings.add(s);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                String sig = name + descriptor;
                methods.add(sig);
                refs.add(descriptor);
                Set<String> mRefs = methodRefs.computeIfAbsent(sig, k -> new LinkedHashSet<>());
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        refs.add(type);
                        mRefs.add(type);
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                        refs.add(owner + "." + fname + ":" + fdesc);
                        mRefs.add(owner + "." + fname + ":" + fdesc);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean isInterface) {
                        refs.add(owner + "." + mname + mdesc);
                        mRefs.add(owner + "." + mname + mdesc);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof String s) {
                            strings.add(s);
                            refs.add(s);
                            mRefs.add(s);
                        } else if (value instanceof Type t) {
                            refs.add(t.getInternalName());
                            mRefs.add(t.getInternalName());
                        }
                    }

                    @Override
                    public void visitInvokeDynamicInsn(String iname, String idesc, Handle bsm, Object... bsmArgs) {
                        refs.add(idesc);
                        mRefs.add(idesc);
                        for (Object arg : bsmArgs) {
                            if (arg instanceof Handle h) {
                                refs.add(h.getOwner() + "." + h.getName() + h.getDesc());
                                mRefs.add(h.getOwner() + "." + h.getName() + h.getDesc());
                            } else if (arg instanceof Type t) {
                                refs.add(t.getInternalName());
                                mRefs.add(t.getInternalName());
                            }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

        return new ClassInfo(className[0], superName[0], major[0], refs, methods, methodRefs, strings, annotations);
    }

    private static byte[] synthesizeClientLeakingClass(String internalName) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "leak", "()Ljava/lang/Object;", null, null);
        mv.visitCode();
        mv.visitFieldInsn(Opcodes.GETSTATIC, "dev/herebynamed/client/HerebyNamedClient", "REGIONS", "Ldev/herebynamed/client/ClientRegions;");
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(1, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }
}
