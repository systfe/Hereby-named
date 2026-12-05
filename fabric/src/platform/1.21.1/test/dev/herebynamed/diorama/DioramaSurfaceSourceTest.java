package dev.herebynamed.diorama;

import dev.herebynamed.client.SurfaceSource;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.Deflater;

import static org.junit.jupiter.api.Assertions.*;

class DioramaSurfaceSourceTest {
    @TempDir
    Path tempDir;

    @Test
    void mcaReaderExtractsFinishedFullChunksAndRejectsUnfinishedFrontier(@TempDir Path dir) throws Exception {
        // Land chunk at (0, 0): full, y=70, single-biome plains, grass_block (not water)
        byte[] plainsNbt = buildChunkNbt("minecraft:full", 70, -64, 384,
                new String[]{"minecraft:plains"}, null,
                new String[]{"minecraft:air", "minecraft:grass_block"}, false);

        // Ocean chunk at (1, 0): "full", y=62, 2-biome packed palette (ocean), water block via packed data
        byte[] oceanNbt = buildChunkNbt("full", 62, -64, 384,
                new String[]{"minecraft:plains", "minecraft:ocean"}, new int[]{1},
                new String[]{"minecraft:air", "minecraft:water"}, true);

        // Unfinished frontier chunk at (2, 0): structure_starts must produce Sample.UNKNOWN
        byte[] unfinishedNbt = buildChunkNbt("minecraft:structure_starts", 64, -64, 384,
                new String[]{"minecraft:plains"}, null,
                new String[]{"minecraft:air"}, false);

        Path mca = dir.resolve("r.0.0.mca");
        writeMca(mca, Map.of(
                0, plainsNbt,
                1, oceanNbt,
                2, unfinishedNbt
        ));

        Map<Long, SurfaceSource.Sample> samples = McaSurfaceReader.readRegion(mca, 0, 0, -64, 384);

        SurfaceSource.Sample land = samples.get(ChunkPos.asLong(0, 0));
        assertNotNull(land);
        assertEquals("minecraft:plains", land.biome());
        assertEquals(70, land.height());
        assertFalse(land.water());

        SurfaceSource.Sample ocean = samples.get(ChunkPos.asLong(1, 0));
        assertNotNull(ocean);
        assertEquals("minecraft:ocean", ocean.biome());
        assertEquals(62, ocean.height());
        assertTrue(ocean.water());

        SurfaceSource.Sample unfinished = samples.get(ChunkPos.asLong(2, 0));
        assertEquals(SurfaceSource.Sample.UNKNOWN, unfinished);
    }

    @Test
    void mcaReaderHandlesCorruptOrTruncatedFilesWithoutThrowing(@TempDir Path dir) throws Exception {
        Path tiny = dir.resolve("r.0.0.mca");
        Files.write(tiny, new byte[128]);
        assertTrue(McaSurfaceReader.readRegion(tiny, 0, 0, -64, 384).isEmpty());

        Path corrupt = dir.resolve("r.1.0.mca");
        byte[] bad = new byte[12288];
        // slot 0 points to sector 2 (offset 8192), length 32, type 2 zlib with garbage bytes
        bad[0] = 0; bad[1] = 0; bad[2] = 2; bad[3] = 1;
        bad[8192 + 3] = 32;
        bad[8192 + 4] = 2;
        bad[8192 + 5] = 0x7f;
        // slot 1 points past EOF (sector 99) -> also must resolve safely to UNKNOWN
        bad[4] = 0; bad[5] = 0; bad[6] = 99; bad[7] = 1;
        Files.write(corrupt, bad);
        Map<Long, SurfaceSource.Sample> res = McaSurfaceReader.readRegion(corrupt, 1, 0, -64, 384);
        assertEquals(SurfaceSource.Sample.UNKNOWN, res.get(ChunkPos.asLong(32, 0)));
        assertEquals(SurfaceSource.Sample.UNKNOWN, res.get(ChunkPos.asLong(33, 0)));
    }

    @Test
    void normalizeSurfaceYRejectsEmptyColumnSentinelsBelowMinBuild() {
        assertEquals(Integer.MIN_VALUE, DioramaSurfaceSource.normalizeSurfaceY(-66, -64));
        assertEquals(Integer.MIN_VALUE, DioramaSurfaceSource.normalizeSurfaceY(-65, -64));
        assertEquals(Integer.MIN_VALUE, DioramaSurfaceSource.normalizeSurfaceY(Integer.MIN_VALUE, -64));
        assertEquals(-64, DioramaSurfaceSource.normalizeSurfaceY(-64, -64));
        assertEquals(62, DioramaSurfaceSource.normalizeSurfaceY(62, -64));
    }

    @Test
    void regionFileNamesAndMcaHeadersMatchChunkPresence() {
        assertArrayEquals(new long[]{-4, 2}, DioramaSurfaceSource.parseRegionCoords("r.-4.2.mca"));
        assertNull(DioramaSurfaceSource.parseRegionCoords("r.abc.2.mca"));
        assertNull(DioramaSurfaceSource.parseRegionCoords("level.dat"));

        int[] header = new int[1024];
        // Chunk (-1, -1) -> local (31, 31) -> index (31 << 5) | 31 = 1023
        header[1023] = 0x000201;
        assertTrue(DioramaSurfaceSource.chunkExistsInHeader(header, -1, -1));
        assertFalse(DioramaSurfaceSource.chunkExistsInHeader(header, 0, 0));
        assertFalse(DioramaSurfaceSource.chunkExistsInHeader(new int[0], 0, 0));
    }

    @Test
    void compiledSamplingQueriesChunkSourceInsteadOfClientLevelHasChunk() throws Exception {
        String resource = '/' + DioramaSurfaceSource.class.getName().replace('.', '/') + ".class";
        byte[] bytecode;
        try (InputStream in = DioramaSurfaceSource.class.getResourceAsStream(resource)) {
            assertNotNull(in, "DioramaSurfaceSource bytecode should be on test classpath");
            bytecode = in.readAllBytes();
        }
        String text = new String(bytecode, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("getChunkSource"), "Expected ClientChunkCache lookup via getChunkSource");
        assertTrue(text.contains("isEmpty"), "Expected EmptyLevelChunk guard via isEmpty");
    }

    @Test
    void regionHeightTableRetainsOver200RegionsWithoutEvictionOrHoverOverwrite() {
        DioramaSurfaceSource source = new DioramaSurfaceSource();
        for (int rx = -10; rx < 10; rx++) {
            for (int rz = -5; rz < 5; rz++) {
                source.cacheChunkHeight(rx * 32 + 7, rz * 32 + 9, 120 + rx + rz);
            }
        }
        // First region must still be retained after 200 regions were populated
        assertEquals(105, source.cachedChunkHeight(-10 * 32 + 7, -5 * 32 + 9));
        // Hover backfill must not overwrite an already-known chunk center height
        source.cacheChunkHeightIfAbsent(-10 * 32 + 7, -5 * 32 + 9, 64);
        assertEquals(105, source.cachedChunkHeight(-10 * 32 + 7, -5 * 32 + 9));
        // Unknown chunk still accepts initial backfill
        source.cacheChunkHeightIfAbsent(0, 0, 188);
        assertEquals(188, source.cachedChunkHeight(0, 0));
    }

    private static byte[] buildChunkNbt(
            String status, int surfaceY, int minBuild, int levelHeight,
            String[] biomePalette, int[] packedBiomeChoice,
            String[] blockPalette, boolean waterAtSurface) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(baos);
        // Root TAG_Compound ""
        out.writeByte(10);
        out.writeUTF("");

        // sections TAG_List(TAG_Compound, count 1) written BEFORE Heightmaps & Status to exercise order independence
        out.writeByte(9);
        out.writeUTF("sections");
        out.writeByte(10);
        out.writeInt(1);

        // section compound
        out.writeByte(1);
        out.writeUTF("Y");
        out.writeByte(surfaceY >> 4);

        // biomes compound
        out.writeByte(10);
        out.writeUTF("biomes");
        out.writeByte(9);
        out.writeUTF("palette");
        out.writeByte(8);
        out.writeInt(biomePalette.length);
        for (String b : biomePalette) out.writeUTF(b);
        if (packedBiomeChoice != null) {
            int bits = Math.max(1, 32 - Integer.numberOfLeadingZeros(biomePalette.length - 1));
            long[] biomeLongs = packUniformOrTarget(64, bits, (((surfaceY >> 2) & 3) << 4) | 10, packedBiomeChoice[0]);
            out.writeByte(12);
            out.writeUTF("data");
            out.writeInt(biomeLongs.length);
            for (long l : biomeLongs) out.writeLong(l);
        }
        out.writeByte(0); // end biomes

        // block_states compound
        out.writeByte(10);
        out.writeUTF("block_states");
        out.writeByte(9);
        out.writeUTF("palette");
        out.writeByte(10);
        out.writeInt(blockPalette.length);
        for (String blk : blockPalette) {
            out.writeByte(8);
            out.writeUTF("Name");
            out.writeUTF(blk);
            out.writeByte(0);
        }
        int blockBits = Math.max(4, 32 - Integer.numberOfLeadingZeros(Math.max(1, blockPalette.length - 1)));
        long[] blockLongs = packUniformOrTarget(4096, blockBits, ((surfaceY & 15) << 8) | 0x88, waterAtSurface ? 1 : 1);
        out.writeByte(12);
        out.writeUTF("data");
        out.writeInt(blockLongs.length);
        for (long l : blockLongs) out.writeLong(l);
        out.writeByte(0); // end block_states

        out.writeByte(0); // end section

        // Heightmaps compound
        out.writeByte(10);
        out.writeUTF("Heightmaps");
        int heightBits = 32 - Integer.numberOfLeadingZeros(levelHeight);
        int rawH = surfaceY + 1 - minBuild;
        long[] hmLongs = packUniformOrTarget(256, heightBits, (8 << 4) | 8, rawH);
        out.writeByte(12);
        out.writeUTF("WORLD_SURFACE");
        out.writeInt(hmLongs.length);
        for (long l : hmLongs) out.writeLong(l);
        out.writeByte(0); // end Heightmaps

        // Status
        out.writeByte(8);
        out.writeUTF("Status");
        out.writeUTF(status);

        out.writeByte(0); // end root
        return baos.toByteArray();
    }

    private static long[] packUniformOrTarget(int size, int bits, int targetIdx, int targetVal) {
        int valuesPerLong = 64 / bits;
        int count = (size + valuesPerLong - 1) / valuesPerLong;
        long[] data = new long[count];
        int longIdx = targetIdx / valuesPerLong;
        int shift = (targetIdx % valuesPerLong) * bits;
        data[longIdx] |= ((long) targetVal) << shift;
        return data;
    }

    private static void writeMca(Path mca, Map<Integer, byte[]> chunks) throws IOException {
        byte[] header = new byte[8192];
        ByteArrayOutputStream sectors = new ByteArrayOutputStream();
        int nextSector = 2;
        for (var e : chunks.entrySet()) {
            int slot = e.getKey();
            byte[] compressed = zlibCompress(e.getValue());
            int totalBytes = 5 + compressed.length;
            int sectorCount = (totalBytes + 4095) / 4096;
            int loc = (nextSector << 8) | sectorCount;
            ByteBuffer.wrap(header, slot * 4, 4).putInt(loc);
            ByteArrayOutputStream chunkBuf = new ByteArrayOutputStream(sectorCount * 4096);
            DataOutputStream cdos = new DataOutputStream(chunkBuf);
            cdos.writeInt(compressed.length + 1);
            cdos.writeByte(2);
            cdos.write(compressed);
            while (chunkBuf.size() < sectorCount * 4096) chunkBuf.write(0);
            sectors.writeBytes(chunkBuf.toByteArray());
            nextSector += sectorCount;
        }
        ByteArrayOutputStream full = new ByteArrayOutputStream(8192 + sectors.size());
        full.writeBytes(header);
        full.writeBytes(sectors.toByteArray());
        Files.write(mca, full.toByteArray());
    }

    private static byte[] zlibCompress(byte[] input) {
        Deflater deflater = new Deflater();
        deflater.setInput(input);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(input.length);
        byte[] buf = new byte[4096];
        while (!deflater.finished()) {
            int n = deflater.deflate(buf);
            out.write(buf, 0, n);
        }
        deflater.end();
        return out.toByteArray();
    }
}
