package dev.herebynamed.diorama;

import dev.herebynamed.HerebyNamed;
import dev.herebynamed.client.SurfaceSource;
import net.minecraft.world.level.ChunkPos;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;

/** Lightweight binary .mca region column reader that extracts surface height, biome ID, and water state without full chunk decoding. */
final class McaSurfaceReader {
    private static final int SECTOR_BYTES = 4096;
    private static final int MAX_SECTIONS = 64;
    private static final int COLUMN_INDEX = (8 << 4) | 8;
    private static final int BIOME_QUART_XZ = (2 << 2) | 2;
    private static final int BLOCK_COLUMN_XZ = (8 << 4) | 8;

    private McaSurfaceReader() {}

    static Map<Long, SurfaceSource.Sample> readRegion(Path file, int rx, int rz, int minBuild, int levelHeight) {
        Map<Long, SurfaceSource.Sample> result = new HashMap<>(1024);
        if (!Files.isRegularFile(file)) return result;
        byte[] raw;
        try {
            long size = Files.size(file);
            if (size < SECTOR_BYTES * 2L || size > 128L * 1024L * 1024L) return result;
            raw = Files.readAllBytes(file);
        } catch (IOException ex) {
            HerebyNamed.LOG.warn("Failed reading region file {}", file, ex);
            return result;
        }
        if (raw.length < SECTOR_BYTES * 2) return result;

        int heightBits = Math.max(1, ceilLog2(levelHeight + 1));
        Inflater inflater = new Inflater();
        byte[] inflateBuf = new byte[65536];
        SectionSlice[] sections = new SectionSlice[MAX_SECTIONS];
        for (int i = 0; i < MAX_SECTIONS; i++) sections[i] = new SectionSlice();

        try {
            int baseChunkX = rx * 32;
            int baseChunkZ = rz * 32;
            for (int slot = 0; slot < 1024; slot++) {
                int entry = readIntBE(raw, slot * 4);
                if (entry == 0) continue;
                long key = ChunkPos.asLong(baseChunkX + (slot & 31), baseChunkZ + (slot >> 5));
                SurfaceSource.Sample sample = SurfaceSource.Sample.UNKNOWN;
                int offset = (entry >>> 8) * SECTOR_BYTES;
                if (offset >= SECTOR_BYTES * 2 && offset + 5 <= raw.length) {
                    int payloadLen = readIntBE(raw, offset);
                    if (payloadLen > 1 && offset + 4 + payloadLen <= raw.length) {
                        int compression = raw[offset + 4] & 0xFF;
                        try {
                            Decompressed nbt = decompress(raw, offset + 5, payloadLen - 1, compression, inflater, inflateBuf);
                            if (nbt != null) {
                                inflateBuf = nbt.buf;
                                sample = parseChunkSample(nbt.buf, nbt.length, minBuild, heightBits, sections);
                            }
                        } catch (Exception ignored) {
                            // Treat single corrupt or half-written chunk slot as unavailable without failing whole region.
                        }
                    }
                }
                result.put(key, sample);
            }
        } finally {
            inflater.end();
        }
        return result;
    }

    private record Decompressed(byte[] buf, int length) {}

    private static Decompressed decompress(byte[] raw, int start, int len, int compression, Inflater inflater, byte[] scratch)
            throws DataFormatException, IOException {
        if (compression == 2) {
            inflater.reset();
            inflater.setInput(raw, start, len);
            int total = 0;
            while (!inflater.finished()) {
                if (total == scratch.length) {
                    if (scratch.length >= 16 * 1024 * 1024) return null;
                    scratch = Arrays.copyOf(scratch, scratch.length * 2);
                }
                int written = inflater.inflate(scratch, total, scratch.length - total);
                if (written == 0 && inflater.needsInput()) break;
                total += written;
            }
            return new Decompressed(scratch, total);
        }
        if (compression == 1) {
            try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(raw, start, len))) {
                byte[] out = gzip.readAllBytes();
                return new Decompressed(out.length > scratch.length ? out : copyInto(out, scratch), out.length);
            }
        }
        if (compression == 3) {
            byte[] buf = len > scratch.length ? Arrays.copyOfRange(raw, start, start + len) : scratch;
            if (buf == scratch) System.arraycopy(raw, start, scratch, 0, len);
            return new Decompressed(buf, len);
        }
        return null;
    }

    private static byte[] copyInto(byte[] src, byte[] dst) {
        System.arraycopy(src, 0, dst, 0, src.length);
        return dst;
    }

    private static SurfaceSource.Sample parseChunkSample(
            byte[] buf, int end, int minBuild, int heightBits, SectionSlice[] sections) {
        if (end < 4 || buf[0] != 10) return SurfaceSource.Sample.UNKNOWN;
        int rootNameLen = readUnsignedShortBE(buf, 1);
        int pos = 3 + rootNameLen;
        if (pos > end) return SurfaceSource.Sample.UNKNOWN;

        boolean finished = false;
        boolean sawStatus = false;
        int sampleY = Integer.MIN_VALUE;
        int sectionCount = 0;

        while (pos < end) {
            int type = buf[pos++] & 0xFF;
            if (type == 0) break;
            if (pos + 2 > end) return SurfaceSource.Sample.UNKNOWN;
            int nameLen = readUnsignedShortBE(buf, pos);
            pos += 2;
            if (pos + nameLen > end) return SurfaceSource.Sample.UNKNOWN;
            int nameStart = pos;
            pos += nameLen;

            if (type == 8 && equalsAscii(buf, nameStart, nameLen, "Status")) {
                if (pos + 2 > end) return SurfaceSource.Sample.UNKNOWN;
                int sLen = readUnsignedShortBE(buf, pos);
                pos += 2;
                if (pos + sLen > end) return SurfaceSource.Sample.UNKNOWN;
                finished = equalsAscii(buf, pos, sLen, "minecraft:full") || equalsAscii(buf, pos, sLen, "full");
                sawStatus = true;
                if (!finished) return SurfaceSource.Sample.UNKNOWN;
                pos += sLen;
            } else if (type == 10 && equalsAscii(buf, nameStart, nameLen, "Heightmaps")) {
                int payloadStart = pos;
                pos = skipPayload(buf, pos, end, 10, 0);
                if (pos < 0) return SurfaceSource.Sample.UNKNOWN;
                sampleY = readWorldSurfaceY(buf, payloadStart, pos, minBuild, heightBits);
            } else if (type == 9 && equalsAscii(buf, nameStart, nameLen, "sections")) {
                if (pos + 5 > end) return SurfaceSource.Sample.UNKNOWN;
                int elemType = buf[pos++] & 0xFF;
                int count = readIntBE(buf, pos);
                pos += 4;
                if (elemType == 10 && count > 0) {
                    for (int i = 0; i < count; i++) {
                        int secStart = pos;
                        int secEnd = skipPayload(buf, pos, end, 10, 0);
                        if (secEnd < 0) return SurfaceSource.Sample.UNKNOWN;
                        if (sectionCount < MAX_SECTIONS) {
                            sections[sectionCount].reset();
                            scanSectionMeta(buf, secStart, secEnd, sections[sectionCount]);
                            if (sections[sectionCount].hasY) sectionCount++;
                        }
                        pos = secEnd;
                    }
                } else {
                    pos = skipListItems(buf, pos, end, elemType, count, 0);
                    if (pos < 0) return SurfaceSource.Sample.UNKNOWN;
                }
            } else {
                pos = skipPayload(buf, pos, end, type, 0);
                if (pos < 0) return SurfaceSource.Sample.UNKNOWN;
            }
        }

        if (!sawStatus || !finished || sampleY < minBuild) return SurfaceSource.Sample.UNKNOWN;

        int targetSecY = sampleY >> 4;
        SectionSlice target = null;
        for (int i = 0; i < sectionCount; i++) {
            if (sections[i].y == targetSecY) {
                target = sections[i];
                break;
            }
        }
        if (target == null || target.biomesStart < 0) return SurfaceSource.Sample.UNKNOWN;

        String biomeId = readSectionBiome(buf, target.biomesStart, target.biomesEnd, (sampleY >> 2) & 3);
        if (biomeId == null) return SurfaceSource.Sample.UNKNOWN;
        boolean water = target.blocksStart >= 0 && readSectionWater(buf, target.blocksStart, target.blocksEnd, sampleY & 15);
        return new SurfaceSource.Sample(biomeId, false, sampleY, water);
    }

    private static int readWorldSurfaceY(byte[] buf, int pos, int end, int minBuild, int heightBits) {
        while (pos < end) {
            int type = buf[pos++] & 0xFF;
            if (type == 0) break;
            if (pos + 2 > end) return Integer.MIN_VALUE;
            int nameLen = readUnsignedShortBE(buf, pos);
            pos += 2;
            if (pos + nameLen > end) return Integer.MIN_VALUE;
            int nameStart = pos;
            pos += nameLen;

            if (type == 12 && equalsAscii(buf, nameStart, nameLen, "WORLD_SURFACE")) {
                if (pos + 4 > end) return Integer.MIN_VALUE;
                int count = readIntBE(buf, pos);
                int dataPos = pos + 4;
                if (count <= 0 || dataPos + count * 8 > end) return Integer.MIN_VALUE;
                int rawHeight = readPackedValue(buf, dataPos, count, heightBits, COLUMN_INDEX);
                return rawHeight <= 0 ? Integer.MIN_VALUE : (rawHeight + minBuild - 1);
            }
            pos = skipPayload(buf, pos, end, type, 0);
            if (pos < 0) return Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    private static void scanSectionMeta(byte[] buf, int pos, int end, SectionSlice out) {
        while (pos < end) {
            int type = buf[pos++] & 0xFF;
            if (type == 0) break;
            if (pos + 2 > end) return;
            int nameLen = readUnsignedShortBE(buf, pos);
            pos += 2;
            if (pos + nameLen > end) return;
            int nameStart = pos;
            pos += nameLen;

            if (type == 1 && nameLen == 1 && buf[nameStart] == 'Y') {
                if (pos >= end) return;
                out.y = buf[pos++];
                out.hasY = true;
            } else if (type == 10 && equalsAscii(buf, nameStart, nameLen, "biomes")) {
                out.biomesStart = pos;
                pos = skipPayload(buf, pos, end, 10, 0);
                if (pos < 0) return;
                out.biomesEnd = pos;
            } else if (type == 10 && equalsAscii(buf, nameStart, nameLen, "block_states")) {
                out.blocksStart = pos;
                pos = skipPayload(buf, pos, end, 10, 0);
                if (pos < 0) return;
                out.blocksEnd = pos;
            } else {
                pos = skipPayload(buf, pos, end, type, 0);
                if (pos < 0) return;
            }
        }
    }

    private static String readSectionBiome(byte[] buf, int pos, int end, int quartY) {
        String[] palette = null;
        int dataPos = -1;
        int dataCount = 0;

        while (pos < end) {
            int type = buf[pos++] & 0xFF;
            if (type == 0) break;
            if (pos + 2 > end) return null;
            int nameLen = readUnsignedShortBE(buf, pos);
            pos += 2;
            if (pos + nameLen > end) return null;
            int nameStart = pos;
            pos += nameLen;

            if (type == 9 && equalsAscii(buf, nameStart, nameLen, "palette")) {
                if (pos + 5 > end) return null;
                int elemType = buf[pos++] & 0xFF;
                int count = readIntBE(buf, pos);
                pos += 4;
                if (elemType == 8 && count > 0) {
                    palette = new String[count];
                    for (int i = 0; i < count; i++) {
                        if (pos + 2 > end) return null;
                        int sLen = readUnsignedShortBE(buf, pos);
                        pos += 2;
                        if (pos + sLen > end) return null;
                        palette[i] = new String(buf, pos, sLen, StandardCharsets.UTF_8);
                        pos += sLen;
                    }
                } else {
                    pos = skipListItems(buf, pos, end, elemType, count, 0);
                    if (pos < 0) return null;
                }
            } else if (type == 12 && equalsAscii(buf, nameStart, nameLen, "data")) {
                if (pos + 4 > end) return null;
                dataCount = readIntBE(buf, pos);
                dataPos = pos + 4;
                if (dataCount < 0 || dataPos + dataCount * 8 > end) return null;
                pos = dataPos + dataCount * 8;
            } else {
                pos = skipPayload(buf, pos, end, type, 0);
                if (pos < 0) return null;
            }
        }

        if (palette == null || palette.length == 0) return null;
        if (palette.length == 1 || dataPos < 0 || dataCount == 0) return palette[0];
        int bits = Math.max(1, ceilLog2(palette.length));
        int pIdx = readPackedValue(buf, dataPos, dataCount, bits, (quartY << 4) | BIOME_QUART_XZ);
        return (pIdx >= 0 && pIdx < palette.length) ? palette[pIdx] : null;
    }

    private static boolean readSectionWater(byte[] buf, int pos, int end, int localY) {
        boolean[] waterPalette = null;
        int dataPos = -1;
        int dataCount = 0;

        while (pos < end) {
            int type = buf[pos++] & 0xFF;
            if (type == 0) break;
            if (pos + 2 > end) return false;
            int nameLen = readUnsignedShortBE(buf, pos);
            pos += 2;
            if (pos + nameLen > end) return false;
            int nameStart = pos;
            pos += nameLen;

            if (type == 9 && equalsAscii(buf, nameStart, nameLen, "palette")) {
                if (pos + 5 > end) return false;
                int elemType = buf[pos++] & 0xFF;
                int count = readIntBE(buf, pos);
                pos += 4;
                if (elemType == 10 && count > 0) {
                    waterPalette = new boolean[count];
                    for (int i = 0; i < count; i++) {
                        int entryStart = pos;
                        int entryEnd = skipPayload(buf, pos, end, 10, 0);
                        if (entryEnd < 0) return false;
                        waterPalette[i] = readBlockEntryIsWater(buf, entryStart, entryEnd);
                        pos = entryEnd;
                    }
                } else {
                    pos = skipListItems(buf, pos, end, elemType, count, 0);
                    if (pos < 0) return false;
                }
            } else if (type == 12 && equalsAscii(buf, nameStart, nameLen, "data")) {
                if (pos + 4 > end) return false;
                dataCount = readIntBE(buf, pos);
                dataPos = pos + 4;
                if (dataCount < 0 || dataPos + dataCount * 8 > end) return false;
                pos = dataPos + dataCount * 8;
            } else {
                pos = skipPayload(buf, pos, end, type, 0);
                if (pos < 0) return false;
            }
        }

        if (waterPalette == null || waterPalette.length == 0) return false;
        if (waterPalette.length == 1 || dataPos < 0 || dataCount == 0) return waterPalette[0];
        int bits = Math.max(4, ceilLog2(waterPalette.length));
        int pIdx = readPackedValue(buf, dataPos, dataCount, bits, (localY << 8) | BLOCK_COLUMN_XZ);
        return pIdx >= 0 && pIdx < waterPalette.length && waterPalette[pIdx];
    }

    private static boolean readBlockEntryIsWater(byte[] buf, int pos, int end) {
        while (pos < end) {
            int type = buf[pos++] & 0xFF;
            if (type == 0) break;
            if (pos + 2 > end) return false;
            int nameLen = readUnsignedShortBE(buf, pos);
            pos += 2;
            if (pos + nameLen > end) return false;
            int nameStart = pos;
            pos += nameLen;

            if (type == 8 && equalsAscii(buf, nameStart, nameLen, "Name")) {
                if (pos + 2 > end) return false;
                int sLen = readUnsignedShortBE(buf, pos);
                pos += 2;
                if (pos + sLen > end) return false;
                if (isWaterBlockId(buf, pos, sLen)) return true;
                pos += sLen;
            } else if (type == 10 && equalsAscii(buf, nameStart, nameLen, "Properties")) {
                int pEnd = skipPayload(buf, pos, end, 10, 0);
                if (pEnd < 0) return false;
                if (hasWaterloggedTrue(buf, pos, pEnd)) return true;
                pos = pEnd;
            } else {
                pos = skipPayload(buf, pos, end, type, 0);
                if (pos < 0) return false;
            }
        }
        return false;
    }

    private static boolean hasWaterloggedTrue(byte[] buf, int pos, int end) {
        while (pos < end) {
            int type = buf[pos++] & 0xFF;
            if (type == 0) break;
            if (pos + 2 > end) return false;
            int nameLen = readUnsignedShortBE(buf, pos);
            pos += 2;
            if (pos + nameLen > end) return false;
            int nameStart = pos;
            pos += nameLen;

            if (type == 8 && equalsAscii(buf, nameStart, nameLen, "waterlogged")) {
                if (pos + 2 > end) return false;
                int sLen = readUnsignedShortBE(buf, pos);
                pos += 2;
                if (pos + sLen > end) return false;
                return equalsAscii(buf, pos, sLen, "true");
            }
            pos = skipPayload(buf, pos, end, type, 0);
            if (pos < 0) return false;
        }
        return false;
    }

    private static boolean isWaterBlockId(byte[] buf, int off, int len) {
        return equalsAscii(buf, off, len, "minecraft:water")
                || equalsAscii(buf, off, len, "minecraft:bubble_column")
                || equalsAscii(buf, off, len, "minecraft:kelp")
                || equalsAscii(buf, off, len, "minecraft:kelp_plant")
                || equalsAscii(buf, off, len, "minecraft:seagrass")
                || equalsAscii(buf, off, len, "minecraft:tall_seagrass");
    }

    private static int readPackedValue(byte[] buf, int dataPos, int dataCount, int bits, int entryIndex) {
        int valuesPerLong = 64 / bits;
        if (valuesPerLong <= 0) return -1;
        int longIndex = entryIndex / valuesPerLong;
        if (longIndex < 0 || longIndex >= dataCount) return -1;
        long word = readLongBE(buf, dataPos + longIndex * 8);
        int shift = (entryIndex % valuesPerLong) * bits;
        return (int) ((word >>> shift) & ((1L << bits) - 1L));
    }

    private static int skipPayload(byte[] buf, int pos, int end, int type, int depth) {
        if (depth > 512) return -1;
        return switch (type) {
            case 0 -> pos;
            case 1 -> pos + 1 <= end ? pos + 1 : -1;
            case 2 -> pos + 2 <= end ? pos + 2 : -1;
            case 3, 5 -> pos + 4 <= end ? pos + 4 : -1;
            case 4, 6 -> pos + 8 <= end ? pos + 8 : -1;
            case 7 -> {
                if (pos + 4 > end) yield -1;
                int n = readIntBE(buf, pos);
                yield n >= 0 && pos + 4L + n <= end ? pos + 4 + n : -1;
            }
            case 8 -> {
                if (pos + 2 > end) yield -1;
                int n = readUnsignedShortBE(buf, pos);
                yield pos + 2 + n <= end ? pos + 2 + n : -1;
            }
            case 9 -> {
                if (pos + 5 > end) yield -1;
                int elemType = buf[pos++] & 0xFF;
                int count = readIntBE(buf, pos);
                pos += 4;
                yield skipListItems(buf, pos, end, elemType, count, depth + 1);
            }
            case 10 -> {
                while (pos < end) {
                    int childType = buf[pos++] & 0xFF;
                    if (childType == 0) yield pos;
                    if (pos + 2 > end) yield -1;
                    int nameLen = readUnsignedShortBE(buf, pos);
                    pos += 2 + nameLen;
                    if (pos > end) yield -1;
                    pos = skipPayload(buf, pos, end, childType, depth + 1);
                    if (pos < 0) yield -1;
                }
                yield -1;
            }
            case 11 -> {
                if (pos + 4 > end) yield -1;
                int n = readIntBE(buf, pos);
                yield n >= 0 && pos + 4L + n * 4L <= end ? pos + 4 + n * 4 : -1;
            }
            case 12 -> {
                if (pos + 4 > end) yield -1;
                int n = readIntBE(buf, pos);
                yield n >= 0 && pos + 4L + n * 8L <= end ? pos + 4 + n * 8 : -1;
            }
            default -> -1;
        };
    }

    private static int skipListItems(byte[] buf, int pos, int end, int elemType, int count, int depth) {
        if (count <= 0) return pos;
        if (elemType == 0) return -1;
        int fixedSize = switch (elemType) {
            case 1 -> 1;
            case 2 -> 2;
            case 3, 5 -> 4;
            case 4, 6 -> 8;
            default -> 0;
        };
        if (fixedSize > 0) {
            long bytes = (long) count * fixedSize;
            return pos + bytes <= end ? (int) (pos + bytes) : -1;
        }
        for (int i = 0; i < count; i++) {
            pos = skipPayload(buf, pos, end, elemType, depth);
            if (pos < 0) return -1;
        }
        return pos;
    }

    private static int ceilLog2(int value) {
        return value <= 1 ? 0 : 32 - Integer.numberOfLeadingZeros(value - 1);
    }

    private static boolean equalsAscii(byte[] buf, int off, int len, String target) {
        if (len != target.length()) return false;
        for (int i = 0; i < len; i++) {
            if ((buf[off + i] & 0xFF) != target.charAt(i)) return false;
        }
        return true;
    }

    private static int readUnsignedShortBE(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    private static int readIntBE(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
                | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    private static long readLongBE(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 56)
                | ((b[off + 1] & 0xFFL) << 48)
                | ((b[off + 2] & 0xFFL) << 40)
                | ((b[off + 3] & 0xFFL) << 32)
                | ((b[off + 4] & 0xFFL) << 24)
                | ((b[off + 5] & 0xFFL) << 16)
                | ((b[off + 6] & 0xFFL) << 8)
                | (b[off + 7] & 0xFFL);
    }

    private static final class SectionSlice {
        int y;
        boolean hasY;
        int biomesStart = -1, biomesEnd = -1;
        int blocksStart = -1, blocksEnd = -1;

        void reset() {
            hasY = false;
            biomesStart = biomesEnd = blocksStart = blocksEnd = -1;
        }
    }
}
