package dev.herebynamed.client;

import dev.herebynamed.auto.AutoConfig;
import dev.herebynamed.domain.ChunkCell;
import dev.herebynamed.domain.RegionBook;
import dev.herebynamed.domain.RegionEdit;
import dev.herebynamed.domain.RegionStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class ClientRegionsSharingTest {
    @Test
    void multipleMapHostsShareSameClientRegionsAndRegionStoreState(@TempDir Path storeDir) throws Exception {
        ClientRegions sharedRegions = new ClientRegions(storeDir);
        String dim = "minecraft:overworld";

        assertTrue(sharedRegions.automaticAllowed());
        sharedRegions.enter(dim);
        assertTrue(sharedRegions.editing(dim));
        assertFalse(sharedRegions.automaticAllowed());

        long genBeforeCreate = sharedRegions.generation;
        sharedRegions.edit(dim, RegionEdit.Action.CREATE, 1, "", "翠微谷", 0x33aa66, Set.of());
        assertTrue(sharedRegions.generation > genBeforeCreate);

        // Second map host reads the exact same ClientRegions instance
        RegionBook hostBView = sharedRegions.book(dim);
        assertEquals(1, hostBView.regions().size());
        String regionId = hostBView.regions().get(0).id();
        assertEquals("翠微谷", hostBView.regions().get(0).name());

        // Host B paints cells and renames, then undoes/redoes
        ChunkCell a = new ChunkCell(2, 3), b = new ChunkCell(3, 3);
        sharedRegions.edit(dim, RegionEdit.Action.ADD, 1, regionId, "", 0, Set.of(a, b));
        sharedRegions.edit(dim, RegionEdit.Action.RENAME, 1, regionId, "青溪谷", 0x228855, Set.of());
        assertEquals("青溪谷", sharedRegions.book(dim).region(regionId).orElseThrow().name());

        sharedRegions.edit(dim, RegionEdit.Action.UNDO, 1, "", "", 0, Set.of());
        assertEquals("翠微谷", sharedRegions.book(dim).region(regionId).orElseThrow().name());
        sharedRegions.edit(dim, RegionEdit.Action.REDO, 1, "", "", 0, Set.of());
        assertEquals("青溪谷", sharedRegions.book(dim).region(regionId).orElseThrow().name());
        assertEquals(Set.of(a, b), sharedRegions.book(dim).region(regionId).orElseThrow().cells());

        sharedRegions.exit();
        assertFalse(sharedRegions.editing(dim));
        assertTrue(sharedRegions.automaticAllowed());

        RegionBook reloaded = new RegionStore(storeDir).load(dim);
        assertEquals(sharedRegions.book(dim).state(), reloaded.state());
    }

    @Test
    void automaticEditsPersistThroughSharedClientRegions(@TempDir Path storeDir) throws Exception {
        ClientRegions sharedRegions = new ClientRegions(storeDir);
        String dim = "minecraft:overworld";
        Set<ChunkCell> forestCells = Set.of(new ChunkCell(0, 0), new ChunkCell(1, 0));

        assertTrue(sharedRegions.automatic(new RegionEdit(dim, 0, RegionEdit.Action.AUTO_APPLY, 1,
                "FOREST:TEMPERATE", "松风林", 0x448844, forestCells)));

        long deadline = System.nanoTime() + 3_000_000_000L;
        while (sharedRegions.busy() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }

        RegionBook book = sharedRegions.book(dim);
        assertEquals(1, book.regions().size());
        assertEquals("松风林", book.regions().get(0).name());
        assertEquals(book.state(), new RegionStore(storeDir).load(dim).state());
    }

    @Test
    void allowAgainAndSuppressOffRebuildAfterDeletingAllRegions(@TempDir Path storeDir, @TempDir Path cfgDir) throws Exception {
        ClientRegions shared = new ClientRegions(storeDir);
        String dim = "minecraft:overworld";
        Set<ChunkCell> forest = new java.util.HashSet<>();
        for (int x = 0; x < 64; x++) forest.add(new ChunkCell(x, 0));

        assertTrue(shared.automatic(new RegionEdit(dim, 0, RegionEdit.Action.AUTO_APPLY, 1,
                "FOREST:TEMPERATE", "松风林", 0x448844, forest)));
        waitIdle(shared);

        // Delete all automatic regions while editing
        shared.enter(dim);
        String id = shared.book(dim).regions().get(0).id();
        shared.edit(dim, RegionEdit.Action.DELETE_REGION, 1, id, "", 0, Set.of());
        assertTrue(shared.book(dim).regions().isEmpty());
        assertFalse(shared.book(dim).state().suppressed().isEmpty());

        SurfaceSource forestSource = new SurfaceSource() {
            @Override public String hostId() { return "test"; }
            @Override public String mapIdentity(String d) { return "test/" + d; }
            @Override public Sample sample(String d, ChunkCell c, boolean load) {
                if (c.z() == 0 && c.x() >= 0 && c.x() < 64) {
                    return new Sample("minecraft:forest", false, 70, false);
                }
                return Sample.UNKNOWN;
            }
            @Override public java.util.function.Supplier<ChunkCell> discover(String d) {
                var it = forest.iterator();
                return () -> it.hasNext() ? it.next() : null;
            }
        };

        AutomaticRegions automatic = new AutomaticRegions(shared, cfgDir, forestSource);
        long deadline = System.nanoTime() + 5_000_000_000L;
        Function<String, AutomaticRegions.BiomeInfo> lookup = b -> new AutomaticRegions.BiomeInfo(0.7f, Set.of());
        while (!automatic.ready() && System.nanoTime() < deadline) {
            automatic.tick(dim, new ChunkCell(0, 0), lookup);
            Thread.sleep(10);
        }
        assertTrue(automatic.ready());

        // Queue allowAgain even while still editing; once exit() releases lock, tick() flushes it
        automatic.allowAgain();
        shared.exit();
        assertTrue(shared.automaticAllowed());
        for (int i = 0; i < 60 && !shared.book(dim).state().suppressed().isEmpty(); i++) {
            automatic.tick(dim, new ChunkCell(0, 0), lookup);
            waitIdle(shared);
            Thread.sleep(10);
        }
        assertTrue(shared.book(dim).state().suppressed().isEmpty(), "allowAgain should clear deleted suppression after exit()");

        // Sample all 64 chunks into worker cache before testing settings change
        for (int i = 0; i < 5; i++) {
            automatic.tick(dim, new ChunkCell(32, 0), lookup);
            waitIdle(shared);
            Thread.sleep(10);
        }

        // Now test turning suppressDeletedRegions OFF in settings -> deletes still rebuild automatically
        shared.enter(dim);
        if (shared.book(dim).regions().isEmpty()) {
            shared.edit(dim, RegionEdit.Action.AUTO_APPLY, 1, "FOREST:TEMPERATE", "松风林", 0x448844, forest);
        }
        shared.edit(dim, RegionEdit.Action.DELETE_REGION, 1, shared.book(dim).regions().get(0).id(), "", 0, Set.of());
        shared.exit();
        assertFalse(shared.book(dim).state().suppressed().isEmpty());

        AutoConfig draft = automatic.settingsDraft();
        draft.suppressDeletedRegions = false;
        draft.unlockSpan = 512;
        draft.thresholds.forest = new AutoConfig.Threshold(1000, 0);
        CompletableFuture<String> saved = new CompletableFuture<>();
        automatic.saveSettings(draft, saved::complete);
        assertEquals("", saved.get());

        long rebuildDeadline = System.nanoTime() + 12_000_000_000L;
        while (shared.book(dim).regions().isEmpty() && System.nanoTime() < rebuildDeadline) {
            automatic.tick(dim, new ChunkCell(32, 0), lookup);
            waitIdle(shared);
            Thread.sleep(20);
        }
        assertFalse(shared.book(dim).regions().isEmpty(), "Disabling suppressDeletedRegions must rebuild deleted regions");
        assertTrue(shared.book(dim).state().suppressed().isEmpty());
    }

    private static void waitIdle(ClientRegions regions) throws InterruptedException {
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (regions.busy() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }
}
