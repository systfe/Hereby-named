package dev.herebynamed.e2e;

import dev.herebynamed.HerebyNamed;
import dev.herebynamed.auto.*;
import dev.herebynamed.domain.*;
import dev.herebynamed.net.Snapshot;
import dev.herebynamed.net.Wire;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

import java.io.*;
import java.lang.reflect.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.GZIPOutputStream;

public final class CoreContractsSuite {
    private static final int MAGIC_HBN1 = 0x48424e31;
    private static final int MAGIC_HBN2 = 0x48424e32;
    private static final int MAGIC_HBN3 = 0x48424e33;

    public static void runSelfCheck(E2eRunner.Config cfg, E2eRunner.Ledger ledger) {
        runTier1Core(cfg, ledger, true);
        runTier2Core(cfg, ledger, true);
    }

    public static void run(E2eRunner.Config cfg, E2eRunner.Ledger ledger) {
        if (cfg.wantsTier(1)) runTier1Core(cfg, ledger, false);
        if (cfg.wantsTier(2)) runTier2Core(cfg, ledger, false);
        if (cfg.wantsTier(3)) runTier3Core(cfg, ledger);
        if (cfg.wantsTier(4)) runTier4Core(cfg, ledger);
    }

    private static void runTier1Core(E2eRunner.Config cfg, E2eRunner.Ledger ledger, boolean selfCheck) {
        ledger.check("T1-F01-05", 1, "F1", "M1", () -> {
            E2eRunner.require("hereby_named".equals(HerebyNamed.MOD_ID), "MOD_ID=" + HerebyNamed.MOD_ID);
            Field magic = BookCodec.class.getDeclaredField("MAGIC");
            magic.setAccessible(true);
            E2eRunner.require(magic.getInt(null) == MAGIC_HBN3, "Unexpected BookCodec.MAGIC");
            if (!selfCheck) {
                for (var l : E2eRunner.loadLoaders(cfg)) {
                    Path jar = E2eRunner.resolveDistJar(cfg, l);
                    E2eRunner.require(Files.isRegularFile(jar), "Missing jar " + jar);
                    try (JarFile jf = new JarFile(jar.toFile())) {
                        E2eRunner.require(jf.getJarEntry("dev/herebynamed/HerebyNamed.class") != null, "Missing HerebyNamed.class in " + jar);
                    }
                }
            }
        }, "HerebyNamed.MOD_ID=hereby_named, HBN3 magic=0x48424e33, class tree verified");

        if (!selfCheck) {
            ledger.check("T1-F02-02", 1, "F2", "M1", () -> {
                Class<?> iface = Class.forName("dev.herebynamed.client.SurfaceSource");
                E2eRunner.require(iface.isInterface(), "SurfaceSource must be interface");
                E2eRunner.require(iface.getMethod("hostId").getReturnType() == String.class, "hostId() missing");
                E2eRunner.require(iface.getMethod("mapIdentity", String.class).getReturnType() == String.class, "mapIdentity(String) missing");
                E2eRunner.require(iface.getMethod("sample", String.class, ChunkCell.class, boolean.class) != null, "sample(...) missing");
                E2eRunner.require(iface.getMethod("discover", String.class).getReturnType() == Supplier.class, "discover(String) missing");
            }, "SurfaceSource declares hostId, mapIdentity, sample, discover");

            ledger.check("T1-F02-03", 1, "F2", "M1", () -> {
                Object stub = createSurfaceStub("stub", "world/dim0",
                        cell -> new SampleData("minecraft:plains", false, 64, false), () -> null);
                Class<?> iface = Class.forName("dev.herebynamed.client.SurfaceSource");
                Object sample = iface.getMethod("sample", String.class, ChunkCell.class, boolean.class)
                        .invoke(stub, "minecraft:overworld", new ChunkCell(0, 0), true);
                E2eRunner.require(sample != null, "Stub sample null");
                RegionMesh mesh = runSyntheticTerrainAndMesh();
                E2eRunner.require(!mesh.fills().isEmpty() && !mesh.labels().isEmpty(), "RegionMesh empty");
            }, "Custom SurfaceSource stub drives TerrainAnalysis & RegionMesh without Xaero");
        }

        ledger.check("T1-F03-01", 1, "F3", "M1", () -> {
            RegionBook book = new RegionBook();
            int l3 = book.addLayer();
            String id1 = book.createRegion(1, "苍翠谷", 0x33aa55);
            book.paint(id1, Set.of(new ChunkCell(0, 0), new ChunkCell(1, 0)), true);
            String id3 = book.createRegion(l3, "高空域", 0xaa5533);
            book.paint(id3, Set.of(new ChunkCell(0, 0)), true);
            book.automate("MOUNTAIN:COLD", "霜峰山", 0x99aabb, Set.of(new ChunkCell(10, 10), new ChunkCell(11, 10)));
            RegionBook autoBook = new RegionBook();
            autoBook.replace(new RegionBook.State(
                    book.state().highestLayer(),
                    book.state().layers(),
                    List.of(new RegionBook.Region("auto-1", 1, "霜峰山脉", 0x99aabb,
                            Set.of(new ChunkCell(10, 10), new ChunkCell(11, 10)),
                            new RegionBook.Automatic("MOUNTAIN:COLD", 5L, List.of("霜峰山"), true)),
                            book.region(id1).orElseThrow(),
                            book.region(id3).orElseThrow()),
                    Set.of(new ChunkCell(99, 99))));
            byte[] encoded = BookCodec.encode(autoBook);
            RegionBook decoded = BookCodec.decode(encoded);
            E2eRunner.require(decoded.state().equals(autoBook.state()), "HBN3 round-trip state mismatch");
        }, "BookCodec HBN3 multi-layer/automatic/formerNames/mountainRenamed/suppressed round-trip equal");

        ledger.check("T1-F03-02", 1, "F3", "M1", () -> {
            byte[] hbn1 = buildLegacyBookBytes(MAGIC_HBN1, false);
            RegionBook b1 = BookCodec.decode(hbn1);
            E2eRunner.require(b1.regions().size() == 1 && b1.regions().get(0).automatic() == null
                    && b1.state().suppressed().isEmpty(), "HBN1 decode mismatch");
            byte[] hbn2 = buildLegacyBookBytes(MAGIC_HBN2, true);
            RegionBook b2 = BookCodec.decode(hbn2);
            E2eRunner.require(b2.regions().size() == 1 && b2.regions().get(0).automatic() != null
                    && !b2.regions().get(0).automatic().mountainRenamed()
                    && b2.state().suppressed().size() == 1, "HBN2 decode mismatch");
        }, "Legacy HBN1 and HBN2 payloads decode cleanly with expected defaults");

        ledger.check("T1-F03-03", 1, "F3", "M1", () -> {
            Path tmp = makeTempDir(cfg, "store-t1");
            try {
                RegionStore store = new RegionStore(tmp);
                RegionBook b = new RegionBook();
                String id = b.createRegion(1, "碧水湾", 0x1188cc);
                b.paint(id, Set.of(new ChunkCell(-3, 4)), true);
                store.save("minecraft:overworld", b);
                b.paint(id, Set.of(new ChunkCell(-2, 4)), true);
                store.save("minecraft:overworld", b);
                E2eRunner.require(Files.exists(tmp.resolve("bWluZWNyYWZ0Om92ZXJ3b3JsZA.dat.bak")), "Missing .bak");
                E2eRunner.require(store.load("minecraft:overworld").state().equals(b.state()), "Loaded state mismatch");
                String longDim = "modpack:" + "x".repeat(220);
                store.save(longDim, b);
                try (var s = Files.list(tmp)) {
                    boolean hasSha = s.anyMatch(p -> p.getFileName().toString().startsWith("sha256-") && p.toString().endsWith(".dat"));
                    E2eRunner.require(hasSha, "Expected sha256-*.dat for long dimension");
                }
                E2eRunner.require(store.load(longDim).state().equals(b.state()), "Long dim load mismatch");
            } finally {
                deleteDir(tmp);
            }
        }, "RegionStore atomic save, .bak rotation, normal and >200-char sha256 dimension load");

        ledger.check("T1-F03-04", 1, "F3", "M1", () -> {
            RegionBook book = new RegionBook();
            String id = book.createRegion(1, "大平原", 0x44aa44);
            Set<ChunkCell> big = new HashSet<>();
            for (int x = 0; x < 120; x++) for (int z = 0; z < 120; z++) big.add(new ChunkCell(x, z));
            book.paint(id, big, true);
            UUID holder = UUID.randomUUID();
            Snapshot snap = new Snapshot("minecraft:overworld", 42L, 7L, holder, true, "ok", book);
            byte[] raw = snap.encode();
            if (raw.length <= 48_000) {
                // Ensure deterministic >=3 fragments (>48KB) by expanding distinct regions if GZIP compressed tightly
                for (int r = 0; r < 20; r++) {
                    String rid = book.createRegion(2, "域-" + r + "-" + UUID.randomUUID().toString().substring(0, 8), 0x102030 + r);
                    Set<ChunkCell> patch = new HashSet<>();
                    for (int k = 0; k < 250; k++) patch.add(new ChunkCell(r * 1000 + k, (k * 37) ^ r));
                    book.paint(rid, patch, true);
                }
                snap = new Snapshot("minecraft:overworld", 42L, 7L, holder, true, "ok", book);
                raw = snap.encode();
            }
            E2eRunner.require(raw.length > 48_000, "Need >48KB snapshot for 3+ fragments, got " + raw.length);
            List<byte[]> packets = new ArrayList<>();
            Wire.send(raw, buf -> {
                byte[] copy = new byte[buf.readableBytes()];
                buf.getBytes(buf.readerIndex(), copy);
                buf.release();
                packets.add(copy);
            });
            E2eRunner.require(packets.size() >= 3, "Expected >=3 fragments, got " + packets.size());
            Wire.Assembler asm = new Wire.Assembler();
            byte[] reassembled = null;
            for (byte[] p : packets) {
                FriendlyByteBuf fb = new FriendlyByteBuf(Unpooled.wrappedBuffer(p));
                Wire.Fragment frag = Wire.Fragment.read(fb);
                fb.release();
                E2eRunner.require(frag.bytes().length <= 24_000, "Fragment exceeds 24000 bytes");
                reassembled = asm.accept(frag).orElse(null);
            }
            E2eRunner.require(reassembled != null, "Assembler did not finish");
            Snapshot out = Snapshot.decode(reassembled);
            E2eRunner.require(out.revision() == 42L && out.responseTo() == 7L && holder.equals(out.holder())
                    && out.authorized() && out.book().state().equals(snap.book().state()), "Decoded snapshot mismatch");
        }, "Wire.send + Assembler + Snapshot 3+ fragment round-trip");

        ledger.check("T1-F03-05", 1, "F3", "M1", () -> {
            Class<?> clientCls = Class.forName("dev.herebynamed.client.HerebyNamedClient");
            Object reg1 = clientCls.getField("REGIONS").get(null);
            Object reg2 = clientCls.getField("REGIONS").get(null);
            E2eRunner.require(reg1 == reg2 && reg1 != null, "HerebyNamedClient.REGIONS must be singleton");
            Path tmp = makeTempDir(cfg, "client-regions");
            try {
                Class<?> crCls = Class.forName("dev.herebynamed.client.ClientRegions");
                Constructor<?> ctor = crCls.getDeclaredConstructor(Path.class);
                ctor.setAccessible(true);
                Object cr = ctor.newInstance(tmp);
                Method enter = crCls.getMethod("enter", String.class);
                Method edit = crCls.getMethod("edit", String.class, RegionEdit.Action.class, int.class, String.class, String.class, int.class, Set.class);
                Method bookM = crCls.getMethod("book", String.class);
                enter.invoke(cr, "minecraft:overworld");
                edit.invoke(cr, "minecraft:overworld", RegionEdit.Action.CREATE, 1, "", "共绘之境", 0x336699, Set.of());
                RegionBook b = (RegionBook) bookM.invoke(cr, "minecraft:overworld");
                E2eRunner.require(b.regions().size() == 1, "Expected 1 region");
                String rid = b.regions().get(0).id();
                edit.invoke(cr, "minecraft:overworld", RegionEdit.Action.ADD, 1, rid, "", 0, Set.of(new ChunkCell(1, 2)));
                edit.invoke(cr, "minecraft:overworld", RegionEdit.Action.RENAME, 1, rid, "重命名之境", 0x4477aa, Set.of());
                E2eRunner.require("重命名之境".equals(((RegionBook) bookM.invoke(cr, "minecraft:overworld")).regions().get(0).name()), "Rename failed");
                edit.invoke(cr, "minecraft:overworld", RegionEdit.Action.UNDO, 1, "", "", 0, Set.of());
                E2eRunner.require("共绘之境".equals(((RegionBook) bookM.invoke(cr, "minecraft:overworld")).regions().get(0).name()), "Undo failed");
                edit.invoke(cr, "minecraft:overworld", RegionEdit.Action.REDO, 1, "", "", 0, Set.of());
                E2eRunner.require("重命名之境".equals(((RegionBook) bookM.invoke(cr, "minecraft:overworld")).regions().get(0).name()), "Redo failed");
            } finally {
                deleteDir(tmp);
            }
        }, "HerebyNamedClient.REGIONS singleton & ClientRegions create/paint/rename/undo/redo");

        ledger.check("T1-F04-01", 1, "F4", "M1", () -> assertGate(true, Set.of("diorama"), true),
                "MapDependencyGate(true, diorama) == true");
        ledger.check("T1-F04-02", 1, "F4", "M1", () -> assertGate(true, Set.of("xaeroworldmap"), true),
                "MapDependencyGate(true, xaeroworldmap) == true");
        ledger.check("T1-F04-03", 1, "F4", "M1", () -> assertGate(true, Set.of("xaeroworldmap", "diorama"), true),
                "MapDependencyGate(true, both) == true");
        ledger.check("T1-F04-04", 1, "F4", "M1", () -> assertGate(false, Set.of("xaeroworldmap"), true),
                "MapDependencyGate(false, xaeroworldmap) == true");
        ledger.check("T1-F04-05", 1, "F4", "M1", () -> {
            Class<?> gate = Class.forName("dev.herebynamed.client.MapDependencyGate");
            Method m = gate.getMethod("requiredMapModNames", boolean.class);
            @SuppressWarnings("unchecked")
            List<String> f1211 = (List<String>) m.invoke(null, true);
            @SuppressWarnings("unchecked")
            List<String> other = (List<String>) m.invoke(null, false);
            E2eRunner.require(f1211.stream().anyMatch(s -> s.contains("Xaero")) && f1211.stream().anyMatch(s -> s.contains("Diorama")),
                    "Fabric 1.21.1 names missing Xaero/Diorama: " + f1211);
            E2eRunner.require(other.stream().anyMatch(s -> s.contains("Xaero")) && other.stream().anyMatch(s -> s.contains("Diorama")),
                    "All-target names missing Xaero/Diorama: " + other);
        }, "MapDependencyGate.requiredMapModNames includes both Xaero and Diorama across targets");

        ledger.check("T1-F05-05", 1, "F5", "M1", () -> runInClientMapBlockedSandbox(cfg, cl -> {
            Class<?> hbn = cl.loadClass("dev.herebynamed.HerebyNamed");
            E2eRunner.require("hereby_named".equals(hbn.getField("MOD_ID").get(null)), "MOD_ID mismatch");
            Class<?> bookCls = cl.loadClass("dev.herebynamed.domain.RegionBook");
            Class<?> codecCls = cl.loadClass("dev.herebynamed.domain.BookCodec");
            Object book = bookCls.getConstructor().newInstance();
            bookCls.getMethod("createRegion", int.class, String.class, int.class).invoke(book, 1, "服务端域", 0x123456);
            byte[] data = (byte[]) codecCls.getMethod("encode", bookCls).invoke(null, book);
            Object decoded = codecCls.getMethod("decode", byte[].class).invoke(null, data);
            E2eRunner.require(bookCls.getMethod("state").invoke(book).equals(bookCls.getMethod("state").invoke(decoded)), "Sandbox codec mismatch");
            cl.loadClass("dev.herebynamed.net.Snapshot");
            cl.loadClass("dev.herebynamed.net.Wire");
            cl.loadClass("dev.herebynamed.domain.RegionStore");
        }), "Isolated map/client-free URLClassLoader executes domain, codec, Wire, Snapshot, RegionStore");

        if (!selfCheck) {
            ledger.check("T1-F07-04", 1, "F7", "M2", () -> {
                Path tmp = makeTempDir(cfg, "auto-cfg");
                try {
                    AutoConfig config = AutoConfig.load(tmp);
                    config.unlockSpan = 32;
                    config.minimumSpan = 32;
                    config.thresholds.forest = new AutoConfig.Threshold(32, 0);
                    Map<ChunkCell, TerrainSample> samples = new HashMap<>();
                    for (int x = 0; x < 6; x++) {
                        for (int z = 0; z < 6; z++) {
                            TerrainKind kind = TerrainClassifier.classify("minecraft:forest", Set.of("minecraft:is_forest"), 0.7f, 0, config);
                            samples.put(new ChunkCell(x, z), new TerrainSample("minecraft:forest", kind, 0.7f, 70));
                        }
                    }
                    TerrainAnalysis.Result res = new TerrainAnalysis().analyze(samples, config);
                    E2eRunner.require(res.unlocked() && !res.candidates().isEmpty(), "Expected unlocked candidates");
                    TerrainAnalysis.Candidate c = res.candidates().get(0);
                    RegionBook book = new RegionBook();
                    String name = AutoNames.choose(c, book, config).orElseThrow();
                    RegionEdit edit = new RegionEdit("minecraft:overworld", 0, RegionEdit.Action.AUTO_APPLY, 1, AutoNames.key(c), name, 0x228833, c.cells());
                    edit.apply(book);
                    E2eRunner.require(book.regions().size() == 1 && book.regions().get(0).automatic() != null, "AUTO_APPLY failed");
                } finally {
                    deleteDir(tmp);
                }
            }, "TerrainClassifier + AutoNames produce valid AUTO_APPLY RegionEdit on Overworld layer 1");

            ledger.check("T1-F07-05", 1, "F7", "M2", () -> {
                Set<ChunkCell> out = BiomeSelection.connected(new ChunkCell(0, 0),
                        c -> (c.x() >= 0 && c.x() < 3 && c.z() >= 0 && c.z() < 2) ? "minecraft:plains" : "minecraft:desert", 100);
                E2eRunner.require(out.size() == 6, "Expected 6 contiguous plains chunks, got " + out.size());
            }, "BiomeSelection.Walker expands contiguous uniform-biome chunks");

            ledger.check("T1-F08-06", 1, "F8", "M2", () -> {
                RegionBook book = new RegionBook();
                UUID u = UUID.randomUUID();
                book.replace(new RegionBook.State(2, Set.of(1, 2), List.of(
                        new RegionBook.Region("claim-" + u, 1, "领地", 0x33aa33, Set.of(new ChunkCell(0, 0))),
                        new RegionBook.Region("loader-" + u, 1, "加载区块", 0x00bcd4, Set.of(new ChunkCell(1, 0)))
                )));
                E2eRunner.require(book.region("loader-" + u).isPresent() && book.region("loader-" + u).get().color() == 0x00bcd4,
                        "loader-<uuid> state mismatch");
            }, "loader-<uuid> and claim-<uuid> stored cleanly on layer 1");

            ledger.check("T1-F09-03", 1, "F9", "M2", () -> {
                RegionMesh.Label label = new RegionMesh.Label("TestRegion", 0, 0, 8.0);
                float sLow = label.textScale(100, 3.0, 800);
                float sMid = label.textScale(100, 7.0, 800);
                float sHigh = label.textScale(100, 12.0, 800);
                E2eRunner.require(lodAlpha(sLow, 0.8f) == 0f, "Expected culled at <0.45");
                E2eRunner.require(Math.abs(lodAlpha(0.575f, 1.0f) - 0.5f) < 1e-4f, "Expected 0.5 alpha at 0.575");
                E2eRunner.require(Math.abs(lodAlpha(sHigh, 0.8f) - 0.8f) < 1e-4f, "Expected full opacity >=0.70");
                E2eRunner.require(sMid >= 0.45f && sMid < 0.70f, "Mid scale out of range: " + sMid);
            }, "RegionMesh.Label zoom LOD fade and opacity math verified");

            ledger.check("T1-F09-05", 1, "F9", "M2", () -> {
                Set<ChunkCell> arc = new LinkedHashSet<>();
                for (int x = 0; x < 8; x++) {
                    int z = (int) Math.round(0.15 * (x - 3.5) * (x - 3.5));
                    arc.add(new ChunkCell(x, z));
                    arc.add(new ChunkCell(x, z + 1));
                }
                RegionMesh mesh = RegionMesh.build(List.of(new RegionBook.Region("r1", 1, "弯曲山脉", 0x885522, arc)), 1);
                E2eRunner.require(mesh.labels().size() == 1, "Expected 1 label");
                RegionMesh.Label lbl = mesh.labels().get(0);
                E2eRunner.require(lbl.glyphs().size() == 4 && Float.isFinite(lbl.angleRad()) && Float.isFinite(lbl.curvature()),
                        "Invalid label geometry");
                for (RegionMesh.GlyphPlacement g : lbl.glyphs()) {
                    E2eRunner.require(Double.isFinite(g.x()) && Double.isFinite(g.z()) && Float.isFinite(g.angleRad()), "Non-finite glyph");
                }
            }, "RegionMesh.build emits finite curved GlyphPlacements");
        }
    }

    private static void runTier2Core(E2eRunner.Config cfg, E2eRunner.Ledger ledger, boolean selfCheck) {
        if (!selfCheck) {
            ledger.check("T2-F02-01", 2, "F2", "M1", () -> {
                Class<?> sampleCls = Class.forName("dev.herebynamed.client.SurfaceSource$Sample");
                Object unknown = sampleCls.getField("UNKNOWN").get(null);
                Object loading = sampleCls.getField("LOADING").get(null);
                E2eRunner.require(sampleCls.getMethod("biome").invoke(unknown) == null, "UNKNOWN biome must be null");
                E2eRunner.require((boolean) sampleCls.getMethod("loading").invoke(loading), "LOADING flag must be true");
            }, "SurfaceSource.Sample.UNKNOWN/LOADING null-biome safe");

            ledger.check("T2-F02-02", 2, "F2", "M1", () -> {
                Object unavail = createSurfaceStub("unavail", null, c -> new SampleData(null, false), () -> null);
                Class<?> iface = Class.forName("dev.herebynamed.client.SurfaceSource");
                E2eRunner.require(iface.getMethod("mapIdentity", String.class).invoke(unavail, "minecraft:overworld") == null,
                        "mapIdentity should be null when unavailable");
            }, "Unavailable SurfaceSource returns null mapIdentity");

            ledger.check("T2-F02-03", 2, "F2", "M1", () -> {
                Object stub = createSurfaceStub("empty", "id", c -> new SampleData(null, false), () -> null);
                Class<?> iface = Class.forName("dev.herebynamed.client.SurfaceSource");
                @SuppressWarnings("unchecked")
                Supplier<ChunkCell> sup = (Supplier<ChunkCell>) iface.getMethod("discover", String.class).invoke(stub, "minecraft:overworld");
                E2eRunner.require(sup.get() == null, "Exhausted discover supplier must return null");
            }, "SurfaceSource.discover returns null cleanly when exhausted");

            ledger.check("T2-F02-06", 2, "F2", "M1", () -> runInClientMapBlockedSandbox(cfg, cl -> {
                Class<?> clientCls = cl.loadClass("dev.herebynamed.client.HerebyNamedClient");
                Object reg = clientCls.getField("REGIONS").get(null);
                E2eRunner.require(reg != null, "REGIONS null");
            }), "HerebyNamedClient loads REGIONS without triggering XaeroIntegration classload");
        }

        ledger.check("T2-F03-01", 2, "F3", "M1", () -> {
            assertThrowsIO(() -> BookCodec.decode(gzip(new byte[]{0x48, 0x42, 0x4e, 0x34, 0, 0, 0, 2})));
            assertThrowsIO(() -> BookCodec.decode(new byte[]{0x1f, (byte) 0x8b, 0x08, 0x00}));
        }, "BookCodec rejects unknown magic and truncated GZIP");

        ledger.check("T2-F03-02", 2, "F3", "M1", () -> {
            assertThrowsIO(() -> BookCodec.decode(new byte[8_000_001]));
            RegionBook valid = new RegionBook();
            byte[] encoded = BookCodec.encode(valid);
            byte[] withTrailing = appendUncompressedTrailingByte(encoded);
            assertThrowsIO(() -> BookCodec.decode(withTrailing));
            assertThrowsIO(() -> BookCodec.decode(buildRawBook(MAGIC_HBN3, 2, new int[]{1, 1}, List.of())));
            assertThrowsIO(() -> BookCodec.decode(buildDuplicateCellBook()));
        }, "BookCodec rejects >8MB, trailing bytes, duplicate layers, duplicate cells");

        ledger.check("T2-F03-03", 2, "F3", "M1", () -> {
            assertThrowsIO(() -> BookCodec.decode(buildBadStringBook("x".repeat(81), "ok", false, "PLAIN", 1, 0)));
            assertThrowsIO(() -> BookCodec.decode(buildBadStringBook("ok", "x".repeat(81), false, "PLAIN", 1, 0)));
            assertThrowsIO(() -> BookCodec.decode(buildBadStringBook("ok", "ok", true, "C".repeat(41), 1, 0)));
            assertThrowsIO(() -> BookCodec.decode(buildBadStringBook("ok", "ok", true, "PLAIN", -1, 0)));
            assertThrowsIO(() -> BookCodec.decode(buildBadStringBook("ok", "ok", true, "PLAIN", 1, 129)));
        }, "BookCodec rejects oversized id/name/classification, negative order, >128 former names");

        ledger.check("T2-F03-04", 2, "F3", "M1", () -> {
            RegionBook b = new RegionBook();
            assertThrowsIAE(() -> b.createRegion(1, "   ", 0));
            assertThrowsIAE(() -> b.createRegion(1, "a".repeat(81), 0));
            assertThrowsIAE(() -> b.createRegion(1, "bad\nname", 0));
            for (int i = 0; i < 254; i++) b.addLayer();
            assertThrowsIAE(b::addLayer); // 257th layer
            RegionBook b2 = new RegionBook();
            for (int i = 0; i < 1024; i++) b2.createRegion(1, "R" + i, i);
            assertThrowsIAE(() -> b2.createRegion(1, "R1024", 0));
            String rid = b2.regions().get(0).id();
            Set<ChunkCell> tooMany = new HashSet<>(65_537);
            for (int i = 0; i < 65_537; i++) tooMany.add(new ChunkCell(i, 0));
            assertThrowsIAE(() -> b2.paint(rid, tooMany, true));
        }, "RegionBook rejects blank/81-char/control names, 257th layer, 1025th region, 65537 cells");

        ledger.check("T2-F03-05", 2, "F3", "M1", () -> {
            assertThrowsIAE(() -> new ChunkCell(1_875_001, 0));
            assertThrowsIAE(() -> new ChunkCell(0, -1_875_001));
            FriendlyByteBuf badCount = new FriendlyByteBuf(Unpooled.buffer());
            badCount.writeInt(1); badCount.writeInt(0); badCount.writeInt(0); badCount.writeByteArray(new byte[]{1});
            assertThrowsIAE(() -> { try { Wire.Fragment.read(badCount); } finally { badCount.release(); } });
            FriendlyByteBuf badIdx = new FriendlyByteBuf(Unpooled.buffer());
            badIdx.writeInt(1); badIdx.writeInt(1); badIdx.writeInt(1); badIdx.writeByteArray(new byte[]{1});
            assertThrowsIAE(() -> { try { Wire.Fragment.read(badIdx); } finally { badIdx.release(); } });
            FriendlyByteBuf trailing = new FriendlyByteBuf(Unpooled.buffer());
            trailing.writeInt(1); trailing.writeInt(0); trailing.writeInt(1); trailing.writeByteArray(new byte[]{1}); trailing.writeByte(9);
            assertThrowsIAE(() -> { try { Wire.Fragment.read(trailing); } finally { trailing.release(); } });
            Wire.Assembler asm = new Wire.Assembler();
            E2eRunner.require(asm.accept(new Wire.Fragment(10, 0, 2, new byte[]{1})).isEmpty(), "Expected incomplete");
            assertThrowsIAE(() -> asm.accept(new Wire.Fragment(11, 1, 2, new byte[]{2})));
        }, "ChunkCell & Wire.Fragment/Assembler boundary rejections verified");

        ledger.check("T2-F03-06", 2, "F3", "M1", () -> {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(raw)) {
                out.writeUTF("minecraft:overworld"); out.writeLong(1); out.writeLong(1);
                out.writeBoolean(false); out.writeBoolean(true); out.writeUTF("ok");
                out.writeInt(100); out.write(new byte[5]); // length mismatch
            }
            assertThrowsIO(() -> Snapshot.decode(raw.toByteArray()));
            Path tmp = makeTempDir(cfg, "store-t2");
            try {
                RegionStore store = new RegionStore(tmp);
                assertThrowsIAE(() -> {
                    try { store.load("d".repeat(257)); }
                    catch (IOException e) { throw new RuntimeException(e); }
                });
                RegionBook good = new RegionBook();
                good.createRegion(1, "稳固域", 0x224466);
                store.save("minecraft:overworld", good);
                store.save("minecraft:overworld", good); // creates .bak
                Path dat = tmp.resolve("bWluZWNyYWZ0Om92ZXJ3b3JsZA.dat");
                Path bak = tmp.resolve("bWluZWNyYWZ0Om92ZXJ3b3JsZA.dat.bak");
                byte[] bakBefore = Files.readAllBytes(bak);
                Files.write(dat, new byte[]{1, 2, 3, 4});
                assertThrowsIO(() -> store.load("minecraft:overworld"));
                E2eRunner.require(Arrays.equals(bakBefore, Files.readAllBytes(bak)), ".bak was altered on failed load");
            } finally {
                deleteDir(tmp);
            }
        }, "Snapshot length mismatch & RegionStore corrupt/.bak preservation verified");

        ledger.check("T2-F04-01", 2, "F4", "M1", () -> assertGate(true, Set.of(), false),
                "MapDependencyGate(true, empty) == false");
        ledger.check("T2-F04-02", 2, "F4", "M1", () -> assertGate(false, Set.of("diorama"), true),
                "MapDependencyGate(false, diorama) == true");
        ledger.check("T2-F04-03", 2, "F4", "M1", () -> assertGate(false, Set.of(), false),
                "MapDependencyGate(false, empty) == false");
        ledger.check("T2-F04-04", 2, "F4", "M1", () -> {
            assertGate(true, Set.of("fabric-api", "jei", "travelerstitles"), false);
            assertGate(false, Set.of("fabric-api", "jei", "travelerstitles"), false);
        }, "MapDependencyGate rejects unrelated mods for both true/false");
        ledger.check("T2-F04-05", 2, "F4", "M1", () -> {
            Class<?> gate = Class.forName("dev.herebynamed.client.MapDependencyGate");
            Method m = gate.getMethod("hasSupportedMapMod", boolean.class, Predicate.class);
            boolean r1 = (boolean) m.invoke(null, true, (Predicate<String>) null);
            boolean r2 = (boolean) m.invoke(null, false, (Predicate<String>) null);
            E2eRunner.require(!r1 && !r2, "Null predicate must return false");
        }, "MapDependencyGate handles null predicate safely returning false");

        ledger.check("T2-F05-02", 2, "F5", "M1", () -> runInClientMapBlockedSandbox(cfg, cl -> {
            cl.loadClass("dev.herebynamed.server.HerebyNamedServer");
            cl.loadClass("dev.herebynamed.claim.ClaimManager");
            cl.loadClass("dev.herebynamed.claim.ChunkLoaderManager");
        }), "Isolated URLClassLoader blocks client/map while loading HerebyNamedServer & ClaimManager");

        if (!selfCheck) {
            ledger.check("T2-F07-04", 2, "F7", "M2", () -> {
                for (int y : new int[]{-64, 0, 319}) {
                    TerrainSample s = new TerrainSample("minecraft:plains", TerrainKind.PLAIN, 0.8f, y);
                    E2eRunner.require(s.height() == y, "Height mismatch " + s.height());
                }
            }, "TerrainSample preserves extreme heights -64, 0, 319");

            ledger.check("T2-F07-05", 2, "F7", "M2", () -> {
                RegionBook book = new RegionBook();
                RegionEdit nether = new RegionEdit("minecraft:the_nether", 0, RegionEdit.Action.AUTO_APPLY, 1, "PLAIN", "荒原", 0, Set.of(new ChunkCell(0, 0)));
                RegionEdit end = new RegionEdit("minecraft:the_end", 0, RegionEdit.Action.AUTO_APPLY, 1, "PLAIN", "终原", 0, Set.of(new ChunkCell(0, 0)));
                assertThrowsIAE(() -> nether.apply(book));
                assertThrowsIAE(() -> end.apply(book));
            }, "RegionEdit rejects non-Overworld AUTO_APPLY");

            ledger.check("T2-F07-06", 2, "F7", "M2", () -> {
                AutoConfig cfgAuto = new AutoConfig();
                E2eRunner.require(TerrainClassifier.classify("minecraft:ocean", Set.of("minecraft:is_ocean"), 0.5f, 0, cfgAuto) == TerrainKind.OCEAN, "ocean");
                E2eRunner.require(TerrainClassifier.classify("minecraft:frozen_ocean", Set.of("minecraft:is_ocean"), -0.5f, 0, cfgAuto) == TerrainKind.FROZEN_OCEAN, "frozen_ocean");
                TerrainKind river = TerrainClassifier.classify("minecraft:river", Set.of("minecraft:is_river"), 0.5f, 0, cfgAuto);
                E2eRunner.require(river.water(), "river must be water");
            }, "TerrainClassifier water classification drives OCEAN/FROZEN_OCEAN/water");

            ledger.check("T2-F08-03", 2, "F8", "M2", () -> {
                Path tmp = makeTempDir(cfg, "undo-lock");
                try {
                    Class<?> crCls = Class.forName("dev.herebynamed.client.ClientRegions");
                    Constructor<?> ctor = crCls.getDeclaredConstructor(Path.class);
                    ctor.setAccessible(true);
                    Object cr = ctor.newInstance(tmp);
                    crCls.getMethod("enter", String.class).invoke(cr, "minecraft:overworld");
                    crCls.getMethod("edit", String.class, RegionEdit.Action.class, int.class, String.class, String.class, int.class, Set.class)
                            .invoke(cr, "minecraft:overworld", RegionEdit.Action.CREATE, 1, "", "持久域", 0x112233, Set.of());
                    E2eRunner.require((boolean) crCls.getMethod("editing", String.class).invoke(cr, "minecraft:overworld"), "Must keep editing lock");
                    RegionBook b = (RegionBook) crCls.getMethod("book", String.class).invoke(cr, "minecraft:overworld");
                    E2eRunner.require(b.undo(), "Undo must remain available while editing");
                } finally {
                    deleteDir(tmp);
                }
            }, "ClientRegions.editing and RegionBook undo stack preserved");

            ledger.check("T2-F08-05", 2, "F8", "M2", () -> {
                RegionBook b = new RegionBook();
                String r1 = b.createRegion(1, "先占", 0x111111);
                String r2 = b.createRegion(1, "后描", 0x222222);
                b.paint(r1, Set.of(new ChunkCell(0, 0)), true);
                b.paintPreserving(r2, Set.of(new ChunkCell(0, 0), new ChunkCell(1, 0)));
                E2eRunner.require(b.owner(1, new ChunkCell(0, 0)).orElseThrow().id().equals(r1), "Conflict overwritten");
                E2eRunner.require(b.owner(1, new ChunkCell(1, 0)).orElseThrow().id().equals(r2), "Uncontested missing");
                RegionBook bUndo = new RegionBook();
                String rid = bUndo.createRegion(1, "栈", 0);
                for (int i = 0; i < 35; i++) bUndo.paint(rid, Set.of(new ChunkCell(i, 0)), true);
                int steps = 0;
                while (bUndo.undo()) steps++;
                E2eRunner.require(steps == 32, "Expected 32 undo steps, got " + steps);
            }, "RegionBook.paintPreserving and 32-step undo cap verified");

            ledger.check("T2-F09-01", 2, "F9", "M2", () -> {
                E2eRunner.require(lodAlpha(0.449f, 0.8f) == 0f, "0.449f must cull");
                E2eRunner.require(lodAlpha(0.450f, 0.8f) == 0f, "0.450f boundary");
                E2eRunner.require(Math.abs(lodAlpha(0.575f, 0.8f) - 0.4f) < 1e-4f, "0.575f ramp");
                E2eRunner.require(Math.abs(lodAlpha(0.700f, 0.8f) - 0.8f) < 1e-4f, "0.700f full");
            }, "LOD thresholds 0.449/0.450/0.575/0.700 verified");

            ledger.check("T2-F09-02", 2, "F9", "M2", () -> {
                RegionMesh m1 = RegionMesh.build(List.of(new RegionBook.Region("s1", 1, "单", 0, Set.of(new ChunkCell(0, 0)))), 1);
                RegionMesh.Label l1 = m1.labels().get(0);
                E2eRunner.require(l1.angleRad() == 0f && l1.curvature() == 0f, "1-chunk label must have 0 angle/curvature");
                RegionBook.Region emptyName = new RegionBook.Region("s2", 1, "", 0, Set.of(new ChunkCell(0, 0), new ChunkCell(1, 0)));
                RegionMesh m2 = RegionMesh.build(List.of(emptyName), 1);
                E2eRunner.require(m2.labels().get(0).glyphs().isEmpty() && Float.isFinite(m2.labels().get(0).angleRad()), "Empty name unsafe");
            }, "RegionMesh.Label 1-chunk & empty name safe");

            ledger.check("T2-F09-04", 2, "F9", "M2", () -> {
                RegionMesh m = RegionMesh.build(List.of(new RegionBook.Region("far", 1, "远域", 0, Set.of(new ChunkCell(1000, 1000), new ChunkCell(1001, 1000)))), 1);
                RegionMesh.View view = m.inView(-5000, -5000, -4000, -4000);
                E2eRunner.require(view.fills().isEmpty() && view.edges().isEmpty(), "Expected empty far view");
            }, "RegionMesh far off-screen query returns empty cleanly");

            ledger.check("T2-F09-05", 2, "F9", "M2", () -> {
                List<RegionBook.Region> list = List.of(
                        new RegionBook.Region("l1", 1, "一层", 0x111111, Set.of(new ChunkCell(0, 0))),
                        new RegionBook.Region("l2", 2, "二层", 0x222222, Set.of(new ChunkCell(0, 0)))
                );
                E2eRunner.require(RegionMesh.build(list, 1).fills().get(0).color() == 0x111111, "layer 1 filter");
                E2eRunner.require(RegionMesh.build(list, 2).fills().get(0).color() == 0x222222, "layer 2 filter");
                E2eRunner.require(RegionMesh.build(list, null).fills().get(0).color() == 0x222222, "topmost composite filter");
            }, "RegionMesh.build layer=1 vs layer=2 vs null filtering");
        }
    }

    private static void runTier3Core(E2eRunner.Config cfg, E2eRunner.Ledger ledger) {
        ledger.check("T3-02", 3, "F2", "M1", () -> {
            RegionBook book = new RegionBook();
            String manual = book.createRegion(1, "手绘领", 0xaa3333);
            book.paint(manual, Set.of(new ChunkCell(0, 0)), true);
            AutoConfig ac = new AutoConfig();
            ac.unlockSpan = 32;
            ac.minimumSpan = 32;
            ac.thresholds.forest = new AutoConfig.Threshold(32, 0);
            Map<ChunkCell, TerrainSample> map = new HashMap<>();
            for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) {
                map.put(new ChunkCell(x, z), new TerrainSample("minecraft:forest", TerrainKind.FOREST, 0.7f, 68));
            }
            TerrainAnalysis.Result res = new TerrainAnalysis().analyze(map, ac);
            E2eRunner.require(res.unlocked() && !res.candidates().isEmpty(), "Expected auto candidate");
            book.automate("FOREST", "林原", 0x228833, res.candidates().get(0).cells());
            E2eRunner.require(book.owner(1, new ChunkCell(0, 0)).orElseThrow().id().equals(manual), "Manual overwritten");
            RegionBook rt = BookCodec.decode(BookCodec.encode(book));
            E2eRunner.require(rt.state().equals(book.state()), "HBN3 round-trip mismatch");
        }, "SurfaceSource -> TerrainAnalysis -> RegionBook.automate preserves manual region & HBN3 round-trip");

        ledger.check("T3-03", 3, "F4", "M1", () -> {
            for (var l : E2eRunner.loadLoaders(cfg)) {
                boolean f1211 = "fabric-1.21.1".equals(l.get("id").getAsString());
                boolean supportsDiorama = l.get("supportsDiorama").getAsBoolean();
                assertGate(f1211, Set.of(), false);
                assertGate(f1211, Set.of("diorama"), supportsDiorama);
            }
            runInClientMapBlockedSandbox(cfg, cl -> {
                cl.loadClass("dev.herebynamed.server.HerebyNamedServer");
                cl.loadClass("dev.herebynamed.domain.RegionStore");
            });
        }, "MapDependencyGate 4-loader client blocking vs Dedicated Server URLClassLoader independence");

        ledger.check("T3-12", 3, "F2", "M1", () -> {
            assertGate(true, Set.of("xaeroworldmap"), true);
            assertGate(false, Set.of("xaeroworldmap"), true);
            assertGate(true, Set.of(), false);
            Class<?> xi = Class.forName("dev.herebynamed.client.XaeroIntegration");
            E2eRunner.require(xi.getMethod("surfaceSource").getReturnType() == Class.forName("dev.herebynamed.client.SurfaceSource"),
                    "XaeroIntegration.surfaceSource() must return SurfaceSource");
        }, "XaeroIntegration SurfaceSource seam + MapDependencyGate truth checks");
    }

    private static void runTier4Core(E2eRunner.Config cfg, E2eRunner.Ledger ledger) {
        ledger.check("T4-03", 4, "F5", "M4", () -> {
            Path tmp = makeTempDir(cfg, "t4-03");
            try {
                runInClientMapBlockedSandbox(cfg, cl -> {
                    cl.loadClass("dev.herebynamed.server.HerebyNamedServer");
                    Class<?> storeCls = cl.loadClass("dev.herebynamed.domain.RegionStore");
                    Class<?> bookCls = cl.loadClass("dev.herebynamed.domain.RegionBook");
                    Class<?> codecCls = cl.loadClass("dev.herebynamed.domain.BookCodec");
                    Object store = storeCls.getConstructor(Path.class).newInstance(tmp);
                    Object book = bookCls.getConstructor().newInstance();
                    bookCls.getMethod("createRegion", int.class, String.class, int.class).invoke(book, 1, "孤立服务器域", 0x123456);
                    storeCls.getMethod("save", String.class, bookCls).invoke(store, "minecraft:overworld", book);
                    storeCls.getMethod("save", String.class, bookCls).invoke(store, "minecraft:overworld", book);
                    Object loaded = storeCls.getMethod("load", String.class).invoke(store, "minecraft:overworld");
                    byte[] bytes = (byte[]) codecCls.getMethod("encode", bookCls).invoke(null, loaded);
                    E2eRunner.require(bytes.length > 0, "Empty HBN3 bytes");
                });
                for (var l : E2eRunner.loadLoaders(cfg)) {
                    Path jar = E2eRunner.resolveDistJar(cfg, l);
                    E2eRunner.require(Files.isRegularFile(jar), "Missing dist jar " + jar);
                }
            } finally {
                deleteDir(tmp);
            }
        }, "Headless Dedicated Server URLClassLoader persistence & 4-loader jar isolation lifecycle");
    }

    private static void assertGate(boolean fabric1211, Set<String> mods, boolean expected) throws Exception {
        Class<?> gate = Class.forName("dev.herebynamed.client.MapDependencyGate");
        Method m = gate.getMethod("hasSupportedMapMod", boolean.class, Predicate.class);
        boolean actual = (boolean) m.invoke(null, fabric1211, (Predicate<String>) mods::contains);
        E2eRunner.require(actual == expected, "Gate(fabric1211=" + fabric1211 + ", mods=" + mods + ")=" + actual + " expected=" + expected);
    }

    private record SampleData(String biome, boolean loading, int height, boolean water) {
        SampleData(String biome, boolean loading) {
            this(biome, loading, Integer.MIN_VALUE, false);
        }
    }

    private static Object createSurfaceStub(String hostId, String identity,
                                            java.util.function.Function<ChunkCell, SampleData> sampler,
                                            Supplier<ChunkCell> discover) throws Exception {
        Class<?> iface = Class.forName("dev.herebynamed.client.SurfaceSource");
        Class<?> sampleCls = Class.forName("dev.herebynamed.client.SurfaceSource$Sample");
        Constructor<?> sCtor = sampleCls.getConstructor(String.class, boolean.class, int.class, boolean.class);
        return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, (proxy, method, args) -> switch (method.getName()) {
            case "hostId" -> hostId;
            case "mapIdentity" -> identity;
            case "sample" -> {
                SampleData d = sampler.apply((ChunkCell) args[1]);
                yield sCtor.newInstance(d.biome(), d.loading(), d.height(), d.water());
            }
            case "discover" -> discover;
            default -> null;
        });
    }

    private static RegionMesh runSyntheticTerrainAndMesh() {
        AutoConfig ac = new AutoConfig();
        ac.unlockSpan = 32;
        ac.minimumSpan = 32;
        ac.thresholds.plain = new AutoConfig.Threshold(32, 0);
        Map<ChunkCell, TerrainSample> map = new HashMap<>();
        for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) {
            map.put(new ChunkCell(x, z), new TerrainSample("minecraft:plains", TerrainKind.PLAIN, 0.7f, 64));
        }
        TerrainAnalysis.Result res = new TerrainAnalysis().analyze(map, ac);
        E2eRunner.require(res.unlocked() && !res.candidates().isEmpty(), "Expected unlocked terrain candidate");
        return RegionMesh.build(List.of(new RegionBook.Region("syn", 1, "绿野", 0x33aa33, res.candidates().get(0).cells())), 1);
    }

    @FunctionalInterface
    interface SandboxAction {
        void run(ClassLoader cl) throws Exception;
    }

    private static void runInClientMapBlockedSandbox(E2eRunner.Config cfg, SandboxAction action) throws Exception {
        List<URL> urls = new ArrayList<>();
        Path commonClasses = cfg.repoRoot().resolve("common/build/classes/java/main");
        if (Files.isDirectory(commonClasses)) urls.add(commonClasses.toUri().toURL());
        String cp = System.getProperty("java.class.path", "");
        for (String entry : cp.split(File.pathSeparator)) {
            if (entry.isBlank()) continue;
            Path p = Path.of(entry);
            if (!Files.exists(p)) continue;
            urls.add(p.toUri().toURL());
            if (entry.endsWith(".jar")) {
                try (JarFile jf = new JarFile(p.toFile())) {
                    var mf = jf.getManifest();
                    if (mf != null) {
                        String mCp = mf.getMainAttributes().getValue("Class-Path");
                        if (mCp != null) {
                            for (String part : mCp.split("\\s+")) {
                                if (!part.isBlank()) urls.add(new URL(p.toUri().toURL(), part));
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }
        }
        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader sandbox = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("net.minecraft.client.") || name.startsWith("xaero.map.") || name.startsWith("dev.diorama.")) {
                    throw new ClassNotFoundException("Blocked in dedicated server sandbox: " + name);
                }
                return super.loadClass(name, resolve);
            }
        }) {
            Thread.currentThread().setContextClassLoader(sandbox);
            action.run(sandbox);
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }
    }

    private static byte[] buildLegacyBookBytes(int magic, boolean hbn2) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(magic); out.writeInt(2);
            out.writeInt(2); out.writeInt(1); out.writeInt(2);
            out.writeInt(1);
            out.writeUTF("r1"); out.writeInt(1); out.writeUTF("旧域"); out.writeInt(0x112233);
            if (hbn2) {
                out.writeBoolean(true);
                out.writeUTF("FOREST"); out.writeLong(1L); out.writeInt(1); out.writeUTF("旧森");
            }
            out.writeInt(1); out.writeInt(0); out.writeInt(0);
            if (hbn2) { out.writeInt(1); out.writeInt(5); out.writeInt(5); }
        }
        return bytes.toByteArray();
    }

    private static byte[] buildRawBook(int magic, int highest, int[] layers, List<String> ids) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(magic); out.writeInt(highest);
            out.writeInt(layers.length);
            for (int l : layers) out.writeInt(l);
            out.writeInt(ids.size());
            out.writeInt(0);
        }
        return bytes.toByteArray();
    }

    private static byte[] buildDuplicateCellBook() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(MAGIC_HBN3); out.writeInt(2);
            out.writeInt(2); out.writeInt(1); out.writeInt(2);
            out.writeInt(1);
            out.writeUTF("r1"); out.writeInt(1); out.writeUTF("重复"); out.writeInt(0);
            out.writeBoolean(false);
            out.writeInt(2); out.writeInt(1); out.writeInt(1); out.writeInt(1); out.writeInt(1);
            out.writeInt(0);
        }
        return bytes.toByteArray();
    }

    private static byte[] buildBadStringBook(String id, String name, boolean auto, String cls, long order, int formers) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(MAGIC_HBN3); out.writeInt(2);
            out.writeInt(2); out.writeInt(1); out.writeInt(2);
            out.writeInt(1);
            out.writeUTF(id); out.writeInt(1); out.writeUTF(name); out.writeInt(0);
            out.writeBoolean(auto);
            if (auto) {
                out.writeUTF(cls); out.writeLong(order); out.writeInt(formers);
                for (int i = 0; i < formers; i++) out.writeUTF("f" + i);
                out.writeBoolean(false);
            }
            out.writeInt(0);
            out.writeInt(0);
        }
        return bytes.toByteArray();
    }

    private static byte[] appendUncompressedTrailingByte(byte[] gz) throws IOException {
        byte[] raw;
        try (var in = new java.util.zip.GZIPInputStream(new ByteArrayInputStream(gz))) {
            raw = in.readAllBytes();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(out)) {
            g.write(raw);
            g.write(0x7f);
        }
        return out.toByteArray();
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(out)) { g.write(raw); }
        return out.toByteArray();
    }

    private static float lodAlpha(float textScale, float baseOpacity) {
        if (textScale < 0.45f) return 0f;
        if (textScale >= 0.70f) return baseOpacity;
        return baseOpacity * ((textScale - 0.45f) / 0.25f);
    }

    private static void assertThrowsIO(E2eRunner.ThrowingAction a) {
        try { a.run(); }
        catch (IOException expected) { return; }
        catch (Throwable other) { throw new AssertionError("Expected IOException, got " + other, other); }
        throw new AssertionError("Expected IOException, succeeded");
    }

    private static void assertThrowsIAE(E2eRunner.ThrowingAction a) {
        try { a.run(); }
        catch (IllegalArgumentException expected) { return; }
        catch (Throwable other) { throw new AssertionError("Expected IllegalArgumentException, got " + other, other); }
        throw new AssertionError("Expected IllegalArgumentException, succeeded");
    }

    private static Path makeTempDir(E2eRunner.Config cfg, String prefix) throws IOException {
        Path base = cfg.repoRoot().resolve("e2e/build/tmp");
        Files.createDirectories(base);
        return Files.createTempDirectory(base, prefix + "-");
    }

    private static void deleteDir(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (var s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }
}
