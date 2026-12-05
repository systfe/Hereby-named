package dev.herebynamed.domain;

import dev.herebynamed.net.Snapshot;
import dev.herebynamed.net.Wire;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class BookCodecCompatibilityTest {
    @Test
    void hbn3RoundTripAndWireSnapshotPreserveManualAutomaticClaimsLoadersSuppressedAndLayers() throws Exception {
        RegionBook book = new RegionBook();
        int layer3 = book.addLayer();
        assertEquals(3, layer3);
        String tempRegion = book.createRegion(layer3, "临时", 0x111111);
        book.paint(tempRegion, Set.of(new ChunkCell(9, 9)), true);
        book.deleteLayer(layer3);
        // highestLayer remains 3 even after deleting layer 3, so next addLayer allocates 4
        assertEquals(4, book.addLayer());

        String manualId = book.createRegion(1, "王城", 0xd4af37);
        book.paint(manualId, Set.of(new ChunkCell(0, 0), new ChunkCell(1, 0)), true);

        // Claim & wild loader layer-1 entries as stored by HerebyNamedServer
        String claimId = "claim-" + UUID.randomUUID();
        String loaderId = "loader-" + UUID.randomUUID();
        List<RegionBook.Region> withClaims = new ArrayList<>(book.regions());
        withClaims.add(new RegionBook.Region(claimId, 1, "王城 [领主: Alice]", 0x33cc99, Set.of(new ChunkCell(2, 0))));
        withClaims.add(new RegionBook.Region(loaderId, 1, "野地常加载 [玩家: Bob]", 0x55aaff, Set.of(new ChunkCell(3, 0))));
        book.replace(new RegionBook.State(book.state().highestLayer(), book.state().layers(), withClaims, book.state().suppressed()));

        // Automatic region + mountain upgrade + suppressed deleted automatic cell
        Set<ChunkCell> mountain = new HashSet<>();
        for (int x = 10; x < 110; x++) mountain.add(new ChunkCell(x, 0));
        book.automate("MOUNTAIN:TEMPERATE", "青云峰", 0x8899aa, Set.of(new ChunkCell(10, 0)));
        book.automate("MOUNTAIN:TEMPERATE", "青云岭", 0x8899aa, mountain);
        book.automate("FOREST:TEMPERATE", "待删林", 0x228833, Set.of(new ChunkCell(50, 50)));
        book.deleteRegion(book.owner(1, new ChunkCell(50, 50)).orElseThrow().id());

        byte[] encoded = BookCodec.encode(book);
        try (DataInputStream header = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(encoded)))) {
            assertEquals(0x48424e33, header.readInt());
        }

        RegionBook decoded = BookCodec.decode(encoded);
        assertEquals(book.state(), decoded.state());
        assertEquals("王城 [领主: Alice]", decoded.region(claimId).orElseThrow().name());
        assertEquals("野地常加载 [玩家: Bob]", decoded.region(loaderId).orElseThrow().name());
        assertTrue(decoded.state().suppressed().contains(new ChunkCell(50, 50)));

        // Full Snapshot + Wire fragmentation round-trip
        UUID holder = UUID.randomUUID();
        Snapshot snapshot = new Snapshot("minecraft:overworld", 7L, 42L, holder, true, "", decoded);
        List<Wire.Fragment> fragments = new ArrayList<>();
        Wire.send(snapshot.encode(), packet -> {
            try { fragments.add(Wire.Fragment.read(packet)); }
            finally { packet.release(); }
        });
        Wire.Assembler assembler = new Wire.Assembler();
        byte[] reassembled = null;
        for (Wire.Fragment fragment : fragments) {
            reassembled = assembler.accept(fragment).orElse(null);
        }
        assertNotNull(reassembled);
        Snapshot received = Snapshot.decode(reassembled);
        assertEquals(book.state(), received.book().state());
        assertEquals(holder, received.holder());
        assertEquals(7L, received.revision());
    }

    @Test
    void hbn1LegacyAndHbn2DecodeAndUpgradeToHbn3() throws Exception {
        byte[] hbn1 = gzip(out -> {
            out.writeInt(0x48424e31);
            out.writeInt(2); // highest (>= 2)
            out.writeInt(2); out.writeInt(1); out.writeInt(2); // layers: [1, 2]
            out.writeInt(1); // 1 region
            out.writeUTF("r-legacy"); out.writeInt(1); out.writeUTF("旧城"); out.writeInt(0xabcdef);
            out.writeInt(1); out.writeInt(4); out.writeInt(-2);
        });
        RegionBook decodedHbn1 = BookCodec.decode(hbn1);
        assertEquals(1, decodedHbn1.regions().size());
        assertNull(decodedHbn1.regions().get(0).automatic());
        assertTrue(decodedHbn1.state().suppressed().isEmpty());
        assertEquals(Set.of(new ChunkCell(4, -2)), decodedHbn1.regions().get(0).cells());

        byte[] reencodedHbn1 = BookCodec.encode(decodedHbn1);
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(reencodedHbn1)))) {
            assertEquals(0x48424e33, in.readInt());
        }
        assertEquals(decodedHbn1.state(), BookCodec.decode(reencodedHbn1).state());

        byte[] hbn2 = gzip(out -> {
            out.writeInt(0x48424e32);
            out.writeInt(2);
            out.writeInt(2); out.writeInt(1); out.writeInt(2);
            out.writeInt(1);
            out.writeUTF("auto-1"); out.writeInt(1); out.writeUTF("旧自动林"); out.writeInt(0x337744);
            out.writeBoolean(true);
            out.writeUTF("FOREST:TEMPERATE"); out.writeLong(3L);
            out.writeInt(1); out.writeUTF("更早林");
            out.writeInt(1); out.writeInt(7); out.writeInt(8);
            out.writeInt(1); out.writeInt(99); out.writeInt(100); // suppressed
        });
        RegionBook decodedHbn2 = BookCodec.decode(hbn2);
        assertNotNull(decodedHbn2.regions().get(0).automatic());
        assertFalse(decodedHbn2.regions().get(0).automatic().mountainRenamed());
        assertEquals(List.of("更早林"), decodedHbn2.regions().get(0).automatic().formerNames());
        assertEquals(Set.of(new ChunkCell(99, 100)), decodedHbn2.state().suppressed());
    }

    @Test
    void rejectsUnknownMagicAndTrailingBytes() throws Exception {
        byte[] badMagic = gzip(out -> {
            out.writeInt(0x48424e30);
            out.writeInt(1); out.writeInt(1); out.writeInt(1); out.writeInt(0);
        });
        assertThrows(IOException.class, () -> BookCodec.decode(badMagic));

        byte[] trailing = gzip(out -> {
            out.writeInt(0x48424e33);
            out.writeInt(1); out.writeInt(1); out.writeInt(1); out.writeInt(0); out.writeInt(0);
            out.writeByte(0x7f);
        });
        assertThrows(IOException.class, () -> BookCodec.decode(trailing));
    }

    @FunctionalInterface
    private interface DataWriter {
        void write(DataOutputStream out) throws IOException;
    }

    private static byte[] gzip(DataWriter writer) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            writer.write(out);
        }
        return bytes.toByteArray();
    }
}
