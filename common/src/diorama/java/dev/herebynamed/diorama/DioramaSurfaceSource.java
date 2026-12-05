package dev.herebynamed.diorama;

import dev.diorama.MapSession;
import dev.diorama.Projection;
import dev.diorama.WorldKey;
import dev.diorama.bake.TileKey;
import dev.diorama.bake.TileSpots;
import dev.diorama.data.ChunkSnapshot;
import dev.diorama.data.SeenBiomes;
import dev.diorama.data.TileStore;
import dev.diorama.render.MapLevel;
import dev.herebynamed.HerebyNamed;
import dev.herebynamed.client.SurfaceSource;
import dev.herebynamed.domain.ChunkCell;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads recorded surface biome, height, and water state from Diorama's MapSession, SeenBiomes, and saved .mca regions. */
public final class DioramaSurfaceSource implements SurfaceSource {
    private static final Field SESSION_LEVEL = resolveSessionLevel();
    private static final Pattern REGION_FILE = Pattern.compile("^r\\.(-?\\d+)\\.(-?\\d+)\\.mca$");
    private static final int SAVED_SAMPLE_CACHE_LIMIT = 16_384;
    private static final int REGION_HEADER_CACHE_LIMIT = 256;
    private static final int[] EMPTY_HEADER = new int[0];
    private static final short UNKNOWN_HEIGHT = Short.MIN_VALUE;
    private static final ExecutorService SAVED_READER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "Hereby Named Diorama I/O");
        thread.setDaemon(true);
        return thread;
    });

    private final Object savedLock = new Object();
    private final Map<Long, Sample> savedSamples = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Sample> eldest) {
            return size() > SAVED_SAMPLE_CACHE_LIMIT;
        }
    };
    private final Map<Long, int[]> regionHeaders = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, int[]> eldest) {
            return size() > REGION_HEADER_CACHE_LIMIT;
        }
    };
    // 按 32x32 区域文件存储紧凑地表高度表（每区域仅 2KB），避免大世界（100+ .mca）LRU 反复淘汰导致区域边缘上下跳动
    private final ConcurrentHashMap<Long, short[]> regionHeights = new ConcurrentHashMap<>();
    private final Set<Long> decodedHeightRegions = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean batchRunning = new AtomicBoolean(false);
    private volatile ClientLevel cachedLevel;
    private volatile Path cachedRegionDir;

    public DioramaSurfaceSource() {}

    private static Field resolveSessionLevel() {
        try {
            Field f = MapSession.class.getDeclaredField("level");
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Matches MapSession to ClientLevel without relying on Diorama 0.12.0+ MapSession#isFor. */
    public static boolean sessionMatches(MapSession session, ClientLevel level) {
        if (session == null || level == null) return false;
        if (SESSION_LEVEL != null) {
            try {
                return SESSION_LEVEL.get(session) == level;
            } catch (Throwable ignored) {}
        }
        return true;
    }

    @Override
    public String hostId() {
        return "diorama";
    }

    @Override
    public String mapIdentity(String dimension) {
        if (dimension == null || dimension.isBlank()) return null;
        try {
            MapSession session = MapSession.get();
            if (session == null) return null;
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null || !sessionMatches(session, mc.level)) return null;
            String currentDim = mc.level.dimension().location().toString();
            if (!dimension.equals(currentDim)) return null;
            String worldKey = WorldKey.current();
            return "diorama:" + (worldKey == null ? "local" : worldKey) + "/" + currentDim;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public Sample sample(String dimension, ChunkCell cell, boolean load) {
        if (dimension == null || cell == null) return Sample.UNKNOWN;
        try {
            MapSession session = MapSession.get();
            if (session == null) return Sample.UNKNOWN;
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null || !sessionMatches(session, mc.level)) return Sample.UNKNOWN;
            ClientLevel level = mc.level;
            if (!dimension.equals(level.dimension().location().toString())) return Sample.UNKNOWN;

            int cx = cell.x();
            int cz = cell.z();
            int bx = (cx << 4) + 8;
            int bz = (cz << 4) + 8;

            int minBuild = level.getMinBuildHeight();
            MapLevel map = session.map();
            ChunkSnapshot snap = map == null ? null : map.worldChunk(cx, cz);
            if (snap != null) {
                int sampleY = normalizeSurfaceY(snap.surface(8, 8), minBuild);
                boolean hasHeight = sampleY != Integer.MIN_VALUE;
                int biomeY = hasHeight ? sampleY : 64;
                Holder<Biome> holder = snap.knownNoiseBiome((cx << 2) + 2, biomeY >> 2, (cz << 2) + 2);
                String biomeId = unwrapBiome(holder);
                if (biomeId != null) {
                    boolean water = hasHeight
                            ? isWaterAt(level, snap, cx, cz, bx, sampleY, bz)
                            : isWaterBiomeId(biomeId);
                    return new Sample(biomeId, false, sampleY, water);
                }
            }

            LevelChunk chunk = loadedChunkOrNull(level, cx, cz);
            if (chunk != null) {
                // LevelChunk.getHeight(WORLD_SURFACE) already returns top non-air Y; subtracting 1 again would shift empty columns below minBuildHeight.
                int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, 8, 8);
                if (y >= minBuild) {
                    String biomeId = unwrapBiome(chunk.getNoiseBiome((cx << 2) + 2, y >> 2, (cz << 2) + 2));
                    if (biomeId != null) {
                        boolean water = chunk.getBlockState(new BlockPos(bx, y, bz)).getFluidState().is(FluidTags.WATER);
                        return new Sample(biomeId, false, y, water);
                    }
                }
            }

            SeenBiomes seen = session.seenBiomes();
            String seenBiome = seen == null ? null : seen.at(bx, bz);

            ensureLevel(level);
            Path regionDir = cachedRegionDir;
            long key = ChunkPos.asLong(cx, cz);
            Sample cachedSaved = cachedSavedSample(key);
            if (cachedSaved != null) {
                if (cachedSaved.biome() != null) return cachedSaved;
                return seenBiome != null
                        ? new Sample(seenBiome, false, Integer.MIN_VALUE, isWaterBiomeId(seenBiome))
                        : Sample.UNKNOWN;
            }

            if (load && regionDir != null && chunkExistsOnDisk(regionDir, cx, cz)) {
                scheduleSavedRegion(level, regionDir, cx >> 5, cz >> 5, minBuild, level.getHeight());
                return Sample.LOADING;
            }

            if (seenBiome != null) {
                return new Sample(seenBiome, false, Integer.MIN_VALUE, isWaterBiomeId(seenBiome));
            }
            return Sample.UNKNOWN;
        } catch (Throwable ignored) {
            return Sample.UNKNOWN;
        }
    }

    @Override
    public Supplier<ChunkCell> discover(String dimension) {
        if (mapIdentity(dimension) == null) return () -> null;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.player == null || mc.level == null) return () -> null;
            int px = mc.player.getBlockX() >> 4;
            int pz = mc.player.getBlockZ() >> 4;
            ensureLevel(mc.level);
            // 每次启动新一轮全图发现（60 秒定期扫描或手动点击「重新分析」）时刷新已缓存的 .mca 文件头与未探索 UNKNOWN 缓存，
            // 确保扩张地图后新生成的区块能被立刻发现并采样。
            synchronized (savedLock) {
                regionHeaders.clear();
                savedSamples.values().removeIf(s -> s.biome() == null);
            }
            Path regionDir = cachedRegionDir;
            if (regionDir != null && Files.isDirectory(regionDir)) {
                return savedRegionDiscovery(regionDir, px, pz);
            }
            return lazySpiral(px, pz, 64);
        } catch (Throwable ignored) {
            return () -> null;
        }
    }

    /** Lazily yields chunks in concentric square rings out to {@code maxRadius} without upfront allocation. */
    public static Supplier<ChunkCell> lazySpiral(int centerX, int centerZ, int maxRadius) {
        return new Supplier<>() {
            int r = 0;
            int dx = 0;
            int dz = 0;
            boolean started = false;

            @Override
            public ChunkCell get() {
                if (!started) {
                    started = true;
                    dx = 0;
                    dz = 0;
                    if (maxRadius < 0) return null;
                    return new ChunkCell(centerX, centerZ);
                }
                while (r <= maxRadius) {
                    if (r == 0) {
                        r = 1;
                        dx = -1;
                        dz = -1;
                        return new ChunkCell(centerX + dx, centerZ + dz);
                    }
                    dz++;
                    if (Math.abs(dx) != r) {
                        if (dz == -r + 1) dz = r;
                    }
                    if (dz > r) {
                        dx++;
                        if (dx > r) {
                            r++;
                            if (r > maxRadius) return null;
                            dx = -r;
                        }
                        dz = -r;
                    }
                    return new ChunkCell(centerX + dx, centerZ + dz);
                }
                return null;
            }
        };
    }

    /** 从 Diorama 已烘焙的 TileSpots 瓦片缓存中直接读取鼠标指向像素的精确地表坐标，并回填区块高度缓存。 */
    public BlockPos pickSpotFromTileStore(double u, double v, int dioramaLayer) {
        try {
            MapSession session = MapSession.get();
            if (session == null || session.map() == null) return null;
            TileStore store = session.map().savedMap();
            if (store == null) return null;
            int tileU = Math.floorDiv((int) Math.floor(u), Projection.TILE_UNITS);
            int tileV = Math.floorDiv((int) Math.floor(v), Projection.TILE_UNITS);
            TileKey key = new TileKey(dioramaLayer, tileU, tileV);
            int[] spots = store.spots(key);
            if (spots == null) return null;
            BlockPos pos = TileSpots.spot(key, spots, u, v);
            if (pos != null) {
                // 仅在尚无区块中心高度时回填，避免鼠标滑过树冠/水面时覆写区块高度导致边缘跳动
                cacheChunkHeightIfAbsent(Math.floorDiv(pos.getX(), 16), Math.floorDiv(pos.getZ(), 16), pos.getY());
            }
            return pos;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public int surfaceHeightOrDefault(int chunkX, int chunkZ, int fallbackY) {
        try {
            int cached = cachedChunkHeight(chunkX, chunkZ);
            if (cached != Integer.MIN_VALUE) return cached;

            Minecraft mc = Minecraft.getInstance();
            ClientLevel level = mc == null ? null : mc.level;
            int minBuild = level != null ? level.getMinBuildHeight() : -64;
            MapSession session = MapSession.get();
            if (session != null && session.map() != null) {
                ChunkSnapshot snap = session.map().worldChunk(chunkX, chunkZ);
                if (snap != null) {
                    int y = normalizeSurfaceY(snap.surface(8, 8), minBuild);
                    if (y != Integer.MIN_VALUE) {
                        cacheChunkHeight(chunkX, chunkZ, y);
                        return y;
                    }
                }
            }
            if (level != null) {
                LevelChunk chunk = loadedChunkOrNull(level, chunkX, chunkZ);
                if (chunk != null) {
                    int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, 8, 8);
                    if (y >= minBuild) {
                        cacheChunkHeight(chunkX, chunkZ, y);
                        return y;
                    }
                }
                ensureLevel(level);
            }
            long key = ChunkPos.asLong(chunkX, chunkZ);
            Sample saved = cachedSavedSample(key);
            if (saved != null && saved.height() != Integer.MIN_VALUE) {
                cacheChunkHeight(chunkX, chunkZ, saved.height());
                return saved.height();
            }

            // 单人模式下对尚未解码过高度的区域文件仅触发一次异步 .mca 读取
            int rx = chunkX >> 5, rz = chunkZ >> 5;
            Path regionDir = cachedRegionDir;
            if (level != null && regionDir != null
                    && !decodedHeightRegions.contains(ChunkPos.asLong(rx, rz))
                    && chunkExistsOnDisk(regionDir, chunkX, chunkZ)) {
                scheduleSavedRegion(level, regionDir, rx, rz, minBuild, level.getHeight());
            }
        } catch (Throwable ignored) {}
        return fallbackY;
    }

    void cacheChunkHeight(int chunkX, int chunkZ, int y) {
        if (y < Short.MIN_VALUE + 1 || y > Short.MAX_VALUE) return;
        short[] table = regionHeightTable(chunkX >> 5, chunkZ >> 5);
        table[((chunkZ & 31) << 5) | (chunkX & 31)] = (short) y;
    }

    void cacheChunkHeightIfAbsent(int chunkX, int chunkZ, int y) {
        if (y < Short.MIN_VALUE + 1 || y > Short.MAX_VALUE) return;
        short[] table = regionHeightTable(chunkX >> 5, chunkZ >> 5);
        int idx = ((chunkZ & 31) << 5) | (chunkX & 31);
        if (table[idx] == UNKNOWN_HEIGHT) {
            table[idx] = (short) y;
        }
    }

    int cachedChunkHeight(int chunkX, int chunkZ) {
        short[] table = regionHeights.get(ChunkPos.asLong(chunkX >> 5, chunkZ >> 5));
        if (table == null) return Integer.MIN_VALUE;
        short val = table[((chunkZ & 31) << 5) | (chunkX & 31)];
        return val == UNKNOWN_HEIGHT ? Integer.MIN_VALUE : val;
    }

    private short[] regionHeightTable(int rx, int rz) {
        return regionHeights.computeIfAbsent(ChunkPos.asLong(rx, rz), k -> {
            short[] arr = new short[1024];
            Arrays.fill(arr, UNKNOWN_HEIGHT);
            return arr;
        });
    }

    static int normalizeSurfaceY(int rawY, int minBuild) {
        return rawY >= minBuild ? rawY : Integer.MIN_VALUE;
    }

    private void ensureLevel(ClientLevel level) {
        if (cachedLevel == level) return;
        synchronized (savedLock) {
            if (cachedLevel == level) return;
            savedSamples.clear();
            regionHeights.clear();
            decodedHeightRegions.clear();
            regionHeaders.clear();
            cachedLevel = level;
            cachedRegionDir = resolveRegionDir(level);
        }
    }

    private static Path resolveRegionDir(ClientLevel level) {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc == null ? null : mc.getSingleplayerServer();
        if (server == null) return null;
        return DimensionType.getStorageFolder(level.dimension(), server.getWorldPath(LevelResource.ROOT)).resolve("region");
    }

    private Sample cachedSavedSample(long chunkKey) {
        synchronized (savedLock) {
            return savedSamples.get(chunkKey);
        }
    }

    private boolean chunkExistsOnDisk(Path regionDir, int chunkX, int chunkZ) {
        int[] header = regionHeader(regionDir, chunkX >> 5, chunkZ >> 5);
        return chunkExistsInHeader(header, chunkX, chunkZ);
    }

    static boolean chunkExistsInHeader(int[] header, int chunkX, int chunkZ) {
        if (header == null || header.length < 1024) return false;
        return header[((chunkZ & 31) << 5) | (chunkX & 31)] != 0;
    }

    static long[] parseRegionCoords(String fileName) {
        if (fileName == null) return null;
        Matcher matcher = REGION_FILE.matcher(fileName);
        if (!matcher.matches()) return null;
        try {
            return new long[]{Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private int[] regionHeader(Path regionDir, int rx, int rz) {
        long rKey = ChunkPos.asLong(rx, rz);
        synchronized (savedLock) {
            int[] cached = regionHeaders.get(rKey);
            if (cached != null) return cached;
        }
        int[] loaded = readRegionHeader(regionDir.resolve("r." + rx + "." + rz + ".mca"));
        synchronized (savedLock) {
            regionHeaders.putIfAbsent(rKey, loaded);
            return regionHeaders.get(rKey);
        }
    }

    private static int[] readRegionHeader(Path file) {
        if (!Files.isRegularFile(file)) return EMPTY_HEADER;
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            if (ch.size() < 4096) return EMPTY_HEADER;
            ByteBuffer buf = ByteBuffer.allocate(4096);
            while (buf.hasRemaining() && ch.read(buf) > 0) {}
            if (buf.hasRemaining()) return EMPTY_HEADER;
            buf.flip();
            int[] header = new int[1024];
            for (int i = 0; i < 1024; i++) header[i] = buf.getInt();
            return header;
        } catch (IOException ex) {
            HerebyNamed.LOG.warn("Failed reading region header {}", file, ex);
            return EMPTY_HEADER;
        }
    }

    /** Enumerates all existing chunks across saved MCA regions on disk, ordered nearest to the player first. */
    private Supplier<ChunkCell> savedRegionDiscovery(Path regionDir, int playerChunkX, int playerChunkZ) {
        List<long[]> regions = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(regionDir, "r.*.mca")) {
            for (Path file : stream) {
                long[] coords = parseRegionCoords(file.getFileName().toString());
                if (coords != null && Files.size(file) >= 4096) regions.add(coords);
            }
        } catch (IOException ex) {
            HerebyNamed.LOG.warn("Failed listing saved regions in {}", regionDir, ex);
            return lazySpiral(playerChunkX, playerChunkZ, 64);
        }
        if (regions.isEmpty()) return lazySpiral(playerChunkX, playerChunkZ, 64);
        regions.sort(Comparator.comparingLong(r -> {
            long dx = (r[0] * 32 + 16) - playerChunkX;
            long dz = (r[1] * 32 + 16) - playerChunkZ;
            return dx * dx + dz * dz;
        }));
        return new Supplier<>() {
            int regionIdx = 0;
            int offset = 1024;
            int rx, rz;
            int[] header = EMPTY_HEADER;

            @Override
            public ChunkCell get() {
                while (true) {
                    while (offset >= 1024) {
                        if (regionIdx >= regions.size()) return null;
                        long[] r = regions.get(regionIdx++);
                        rx = (int) r[0];
                        rz = (int) r[1];
                        header = regionHeader(regionDir, rx, rz);
                        offset = 0;
                        if (header.length < 1024) offset = 1024;
                    }
                    int i = offset++;
                    if (header[i] != 0) return new ChunkCell(rx * 32 + (i & 31), rz * 32 + (i >> 5));
                }
            }
        };
    }

    /** Decodes all existing columns in one .mca region off the client thread so sequential discovery rarely stalls. */
    private void scheduleSavedRegion(ClientLevel level, Path regionDir, int rx, int rz, int minBuild, int levelHeight) {
        if (!batchRunning.compareAndSet(false, true)) return;
        SAVED_READER.execute(() -> {
            try {
                if (cachedLevel != level) return;
                Path file = regionDir.resolve("r." + rx + "." + rz + ".mca");
                Map<Long, Sample> decoded = McaSurfaceReader.readRegion(file, rx, rz, minBuild, levelHeight);
                synchronized (savedLock) {
                    if (cachedLevel == level) {
                        savedSamples.putAll(decoded);
                        short[] table = regionHeightTable(rx, rz);
                        for (Map.Entry<Long, Sample> e : decoded.entrySet()) {
                            Sample s = e.getValue();
                            if (s != null && s.height() != Integer.MIN_VALUE
                                    && s.height() > Short.MIN_VALUE && s.height() <= Short.MAX_VALUE) {
                                int cx = ChunkPos.getX(e.getKey());
                                int cz = ChunkPos.getZ(e.getKey());
                                table[((cz & 31) << 5) | (cx & 31)] = (short) s.height();
                            }
                        }
                        decodedHeightRegions.add(ChunkPos.asLong(rx, rz));
                    }
                }
            } finally {
                batchRunning.set(false);
            }
        });
    }

    private static String unwrapBiome(Holder<Biome> holder) {
        if (holder == null) return null;
        return holder.unwrapKey().map(k -> k.location().toString()).orElse(null);
    }

    /** Vanilla ClientLevel#hasChunk unconditionally returns true; check ClientChunkCache and reject EmptyLevelChunk instead. */
    private static LevelChunk loadedChunkOrNull(ClientLevel level, int chunkX, int chunkZ) {
        if (!level.getChunkSource().hasChunk(chunkX, chunkZ)) return null;
        LevelChunk chunk = level.getChunk(chunkX, chunkZ);
        return chunk.isEmpty() ? null : chunk;
    }

    private static boolean isWaterAt(ClientLevel level, ChunkSnapshot snap, int cx, int cz, int bx, int y, int bz) {
        LevelChunk chunk = loadedChunkOrNull(level, cx, cz);
        if (chunk != null) {
            return chunk.getBlockState(new BlockPos(bx, y, bz)).getFluidState().is(FluidTags.WATER);
        }
        int sectionIdx = (y >> 4) - level.getMinSection();
        if (sectionIdx >= 0 && sectionIdx < snap.sectionCount()) {
            BlockState uniform = snap.uniformSection(sectionIdx);
            if (uniform != null) {
                return uniform.getFluidState().is(FluidTags.WATER);
            }
            ChunkSnapshot.Packed packed = snap.packed(sectionIdx);
            if (packed != null && packed.palette() != null) {
                for (BlockState state : packed.palette()) {
                    if (state != null && state.getFluidState().is(FluidTags.WATER)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isWaterBiomeId(String biomeId) {
        return biomeId.contains("ocean") || biomeId.contains("river");
    }
}
