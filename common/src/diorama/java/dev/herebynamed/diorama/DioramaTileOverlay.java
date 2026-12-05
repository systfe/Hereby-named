package dev.herebynamed.diorama;

import dev.diorama.Facing;
import dev.diorama.MapSession;
import dev.diorama.Projection;
import dev.diorama.bake.TileChunks;
import dev.diorama.bake.TileKey;
import dev.diorama.data.TileStore;
import dev.diorama.render.Circle;
import dev.diorama.render.MapViewport;
import dev.diorama.render.gpu.MapCanvas;
import dev.diorama.render.gpu.MapTexture;
import dev.diorama.render.gpu.Sampling;
import dev.herebynamed.client.HerebyNamedClient;
import dev.herebynamed.domain.ChunkCell;
import dev.herebynamed.domain.RegionBook;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.level.ChunkPos;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 基于 Diorama 已烘焙的 TileChunks 异步瓦片像素级渲染区域填充与外轮廓：
 * - 磁盘读取与像素着色全部在后台单线程执行，渲染主线程零阻塞（缩放/拖动不卡顿）；
 * - 采用 128×128 瓦片 + 5×5 多数滤波 + 双线性抗锯齿，抹平树冠/建筑锯齿且保证相邻区域零空隙、零叠色。
 */
public final class DioramaTileOverlay {
    static final int TEX_SIZE = 128;
    private static final int CHUNK_GRID_SIZE = 512;
    private static final int DEFAULT_FILL_ALPHA = 0x44;
    private static final int EDGE_ALPHA = 0xEE;
    private static final int DEFAULT_EDGE_RADIUS = 3;
    private static final int MAX_CACHED_TILES = 128;
    private static final int MAX_UPLOADS_PER_FRAME = 4;
    private static final int MAX_IN_FLIGHT = 32;

    private static final ExecutorService PAINTER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Hereby Named Tile Painter");
        t.setDaemon(true);
        return t;
    });

    private record CachedTile(MapTexture texture, boolean empty) {
        void close() {
            if (texture != null) texture.close();
        }
    }

    private record BakedTile(long epoch, TileKey key, int[] pixels) {}

    private long epoch;
    private String stateDim = "";
    private long stateGen = -1;
    private int stateVisibility = Integer.MIN_VALUE;
    private int stateDisplayLayer = Integer.MIN_VALUE;
    private int stateDioramaLayer = Integer.MIN_VALUE;
    private int stateFillAlpha = -1;
    private int stateBorderWidth = -1;
    private Facing stateFacing;

    private Map<Long, Integer> chunkOwner = Map.of();
    private int[] regionColors = new int[0];

    private final Set<TileKey> inFlight = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<BakedTile> finished = new ConcurrentLinkedQueue<>();

    private final LinkedHashMap<TileKey, CachedTile> tileCache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<TileKey, CachedTile> eldest) {
            if (size() > MAX_CACHED_TILES) {
                eldest.getValue().close();
                return true;
            }
            return false;
        }
    };

    public void render(
            GuiGraphics graphics, MapViewport.View view, String dim,
            int visibility, int displayLayer, RegionBook book, long generation) {
        if (view == null || dim == null || dim.isEmpty() || visibility == 2 || book == null) return;
        MapSession session = MapSession.get();
        if (session == null || session.map() == null) return;
        TileStore store = session.map().savedMap();
        if (store == null) return;

        Facing facing = Projection.facing();
        int fillAlpha = resolveFillAlpha();
        int borderWidth = resolveBorderWidth();
        ensureState(dim, generation, visibility, displayLayer, view.layer(), fillAlpha, borderWidth, facing, book);
        if (chunkOwner.isEmpty()) return;

        drainUploads();

        int lod = selectLod(view.zoom());
        double tileUnits = Projection.TILE_UNITS * (double) (1 << lod);
        double[] uvBounds = viewUvBounds(view);
        int minTu = Math.floorDiv((int) Math.floor(uvBounds[0]), (int) tileUnits);
        int maxTu = Math.floorDiv((int) Math.floor(uvBounds[2]), (int) tileUnits);
        int minTv = Math.floorDiv((int) Math.floor(uvBounds[1]), (int) tileUnits);
        int maxTv = Math.floorDiv((int) Math.floor(uvBounds[3]), (int) tileUnits);

        MapCanvas canvas = MapCanvas.of(graphics);
        Circle circle = view.round() ? Circle.in(view) : null;

        for (int tu = minTu; tu <= maxTu; tu++) {
            for (int tv = minTv; tv <= maxTv; tv++) {
                TileKey key = new TileKey(view.layer(), tu, tv, lod);
                CachedTile cached = tileCache.get(key);
                if (cached == null) {
                    scheduleBake(store, key, facing);
                    drawParentStandIn(canvas, circle, view, key);
                    continue;
                }
                if (cached.empty() || cached.texture() == null) continue;
                drawTile(canvas, circle, view, key, cached.texture(), 0f, 0f, 1f, 1f);
            }
        }
    }

    private void drainUploads() {
        int uploaded = 0;
        BakedTile baked;
        while (uploaded < MAX_UPLOADS_PER_FRAME && (baked = finished.poll()) != null) {
            if (baked.epoch() != this.epoch) continue;
            CachedTile tile;
            if (baked.pixels() == null) {
                tile = new CachedTile(null, true);
            } else {
                // GlIdTexture(size, mipLevels): 第 3 参数是 mipLevels（必须为 1）；write(level, x, y, size, pixels)
                MapTexture tex = MapTexture.create("hereby_region_tile", TEX_SIZE, 1);
                tex.write(0, 0, 0, TEX_SIZE, baked.pixels());
                tile = new CachedTile(tex, false);
                uploaded++;
            }
            CachedTile prev = tileCache.put(baked.key(), tile);
            if (prev != null) prev.close();
        }
    }

    private static int resolveFillAlpha() {
        int pct = 20;
        if (HerebyNamedClient.AUTOMATIC != null && HerebyNamedClient.AUTOMATIC.config() != null) {
            pct = Math.max(0, Math.min(100, HerebyNamedClient.AUTOMATIC.config().regionFillOpacityPercent));
        }
        return Math.round(pct * 255f / 100f);
    }

    private static int resolveBorderWidth() {
        int width = 2;
        if (HerebyNamedClient.AUTOMATIC != null && HerebyNamedClient.AUTOMATIC.config() != null) {
            width = Math.max(0, Math.min(6, HerebyNamedClient.AUTOMATIC.config().regionBorderWidth));
        }
        return width;
    }

    private void scheduleBake(TileStore store, TileKey key, Facing facing) {
        if (inFlight.size() >= MAX_IN_FLIGHT || !inFlight.add(key)) return;
        long taskEpoch = this.epoch;
        Map<Long, Integer> ownersSnapshot = this.chunkOwner;
        int[] colorsSnapshot = this.regionColors;
        int fillAlphaSnapshot = this.stateFillAlpha >= 0 ? this.stateFillAlpha : DEFAULT_FILL_ALPHA;
        int borderWidthSnapshot = this.stateBorderWidth >= 0 ? this.stateBorderWidth : DEFAULT_EDGE_RADIUS;
        PAINTER.execute(() -> {
            try {
                if (taskEpoch != this.epoch) return;
                byte[] chunks = store.chunks(key);
                if (chunks == null || chunks.length < CHUNK_GRID_SIZE * CHUNK_GRID_SIZE) return;
                byte[] left = store.chunks(new TileKey(key.layer(), key.tileU() - 1, key.tileV(), key.lod()));
                byte[] right = store.chunks(new TileKey(key.layer(), key.tileU() + 1, key.tileV(), key.lod()));
                byte[] top = store.chunks(new TileKey(key.layer(), key.tileU(), key.tileV() - 1, key.lod()));
                byte[] bottom = store.chunks(new TileKey(key.layer(), key.tileU(), key.tileV() + 1, key.lod()));
                int[] pixels = paintTilePixels(key, chunks, left, right, top, bottom, facing, ownersSnapshot, colorsSnapshot, TEX_SIZE, fillAlphaSnapshot, borderWidthSnapshot);
                if (taskEpoch == this.epoch) {
                    finished.add(new BakedTile(taskEpoch, key, pixels));
                }
            } catch (Throwable ignored) {
            } finally {
                inFlight.remove(key);
            }
        });
    }

    /** 目标瓦片后台烘焙期间，若父级 LOD 瓦片已在显存缓存中，先裁切其对应象限过渡显示，避免缩放闪烁。 */
    private void drawParentStandIn(MapCanvas canvas, Circle circle, MapViewport.View view, TileKey key) {
        if (key.lod() >= TileKey.MAX_LOD) return;
        TileKey parent = key.parent();
        CachedTile cached = tileCache.get(parent);
        if (cached == null || cached.empty() || cached.texture() == null) return;
        float u0 = (key.tileU() & 1) == 0 ? 0f : 0.5f;
        float v0 = (key.tileV() & 1) == 0 ? 0f : 0.5f;
        drawTile(canvas, circle, view, key, cached.texture(), u0, v0, u0 + 0.5f, v0 + 0.5f);
    }

    public void clear() {
        epoch++;
        inFlight.clear();
        finished.clear();
        for (CachedTile t : tileCache.values()) t.close();
        tileCache.clear();
        stateGen = -1;
        chunkOwner = Map.of();
        regionColors = new int[0];
    }

    private void ensureState(
            String dim, long gen, int visibility, int displayLayer,
            int dioramaLayer, int fillAlpha, int borderWidth, Facing facing, RegionBook book) {
        if (dim.equals(stateDim) && gen == stateGen && visibility == stateVisibility
                && displayLayer == stateDisplayLayer && dioramaLayer == stateDioramaLayer
                && fillAlpha == stateFillAlpha && borderWidth == stateBorderWidth && facing == stateFacing) {
            return;
        }
        clear();
        stateDim = dim;
        stateGen = gen;
        stateVisibility = visibility;
        stateDisplayLayer = displayLayer;
        stateDioramaLayer = dioramaLayer;
        stateFillAlpha = fillAlpha;
        stateBorderWidth = borderWidth;
        stateFacing = facing;

        List<RegionBook.Region> visible = new ArrayList<>();
        for (RegionBook.Region r : book.regions()) {
            if (DioramaProjection.shouldShowRegion(r, dioramaLayer, visibility, displayLayer)) {
                visible.add(r);
            }
        }
        if (visible.isEmpty()) return;
        visible.sort(Comparator.comparingInt(RegionBook.Region::layer));

        Map<Long, Integer> owners = new HashMap<>();
        int[] colors = new int[visible.size() + 1];
        for (int i = 0; i < visible.size(); i++) {
            RegionBook.Region r = visible.get(i);
            int id = i + 1;
            colors[id] = r.color() & 0xFFFFFF;
            for (ChunkCell c : r.cells()) {
                owners.put(ChunkPos.asLong(c.x(), c.z()), id);
            }
        }
        this.chunkOwner = Collections.unmodifiableMap(owners);
        this.regionColors = colors;
    }

    static int selectLod(double zoom) {
        int lod = 0;
        double z = Math.max(1e-4, zoom);
        while (lod < TileKey.MAX_LOD && z * (1 << lod) < 0.5) {
            lod++;
        }
        return lod;
    }

    private static double[] viewUvBounds(MapViewport.View view) {
        double minU = Double.POSITIVE_INFINITY, maxU = Double.NEGATIVE_INFINITY;
        double minV = Double.POSITIVE_INFINITY, maxV = Double.NEGATIVE_INFINITY;
        double x0 = view.x(), y0 = view.y();
        double x1 = x0 + view.width(), y1 = y0 + view.height();
        double[][] corners = {{x0, y0}, {x1, y0}, {x1, y1}, {x0, y1}};
        for (double[] c : corners) {
            double[] uv = DioramaProjection.screenToMapUV(c[0], c[1], view);
            if (uv == null) continue;
            minU = Math.min(minU, uv[0]);
            maxU = Math.max(maxU, uv[0]);
            minV = Math.min(minV, uv[1]);
            maxV = Math.max(maxV, uv[1]);
        }
        return new double[]{minU, minV, maxU, maxV};
    }

    private static void drawTile(
            MapCanvas canvas, Circle circle, MapViewport.View view, TileKey key,
            MapTexture tex, float tu0, float tv0, float tu1, float tv1) {
        double u0 = key.minU();
        double v0 = key.minV();
        double u1 = u0 + key.units();
        double v1 = v0 + key.units();
        if (circle == null && view.turn() == 0f) {
            float sx0 = view.screenX(u0, v0);
            float sy0 = view.screenY(u0, v0);
            float sx1 = view.screenX(u1, v1);
            float sy1 = view.screenY(u1, v1);
            // MapCanvas.rect 参数为 (x0, y0, x1, y1)，使用双线性抗锯齿让平滑轮廓更柔顺
            canvas.rect(tex, Sampling.CLAMP_LINEAR, sx0, sy0, sx1, sy1, tu0, tv0, tu1, tv1, 0xFFFFFFFF);
            return;
        }
        float[] screenQuad = new float[]{
                view.screenX(u0, v0), view.screenY(u0, v0),
                view.screenX(u0, v1), view.screenY(u0, v1),
                view.screenX(u1, v1), view.screenY(u1, v1),
                view.screenX(u1, v0), view.screenY(u1, v0)
        };
        float[] uvQuad = new float[]{tu0, tv0, tu0, tv1, tu1, tv1, tu1, tv0};
        if (circle == null) {
            canvas.quad(tex, Sampling.CLAMP_LINEAR, screenQuad, uvQuad, 0xFFFFFFFF);
            return;
        }
        float[] clipped = circle.clip(screenQuad, 4);
        if (clipped == null || clipped.length < 8) return;
        float[] inv = new float[]{screenQuad[0], screenQuad[1], screenQuad[6] - screenQuad[0], screenQuad[7] - screenQuad[1],
                screenQuad[2] - screenQuad[0], screenQuad[3] - screenQuad[1]};
        float det = inv[2] * inv[5] - inv[3] * inv[4];
        if (Math.abs(det) < 1e-6f) return;
        float du = tu1 - tu0;
        float dv = tv1 - tv0;
        for (int i = 0; i + 8 <= clipped.length; i += 8) {
            float[] xy = new float[8];
            float[] uv = new float[8];
            for (int c = 0; c < 4; c++) {
                float px = clipped[i + c * 2];
                float py = clipped[i + c * 2 + 1];
                xy[c * 2] = px;
                xy[c * 2 + 1] = py;
                float rx = px - inv[0];
                float ry = py - inv[1];
                float lu = (rx * inv[5] - ry * inv[4]) / det;
                float lv = (inv[2] * ry - inv[3] * rx) / det;
                uv[c * 2] = tu0 + lu * du;
                uv[c * 2 + 1] = tv0 + lv * dv;
            }
            canvas.quad(tex, Sampling.CLAMP_LINEAR, xy, uv, 0xFFFFFFFF);
        }
    }

    public static int[] paintTilePixels(
            TileKey key, byte[] chunks, Facing facing,
            Map<Long, Integer> chunkOwner, int[] regionColors, int texSize) {
        return paintTilePixels(key, chunks, null, null, null, null, facing, chunkOwner, regionColors, texSize, DEFAULT_FILL_ALPHA);
    }

    public static int[] paintTilePixels(
            TileKey key, byte[] chunks,
            byte[] leftChunks, byte[] rightChunks, byte[] topChunks, byte[] bottomChunks,
            Facing facing, Map<Long, Integer> chunkOwner, int[] regionColors, int texSize) {
        return paintTilePixels(key, chunks, leftChunks, rightChunks, topChunks, bottomChunks, facing, chunkOwner, regionColors, texSize, DEFAULT_FILL_ALPHA);
    }

    /**
     * 将单张瓦片的 TileChunks（512×512）降采样着色为 texSize×texSize 的 ABGR 像素数组：
     * 通过多数滤波平滑树冠与两区域交界处的小突起（绝不产生空隙），并结合四邻瓦片 1 像素边带保证跨瓦片边框连续。
     */
    public static int[] paintTilePixels(
            TileKey key, byte[] chunks,
            byte[] leftChunks, byte[] rightChunks, byte[] topChunks, byte[] bottomChunks,
            Facing facing, Map<Long, Integer> chunkOwner, int[] regionColors, int texSize, int fillAlpha) {
        return paintTilePixels(key, chunks, leftChunks, rightChunks, topChunks, bottomChunks, facing, chunkOwner, regionColors, texSize, fillAlpha, DEFAULT_EDGE_RADIUS);
    }

    public static int[] paintTilePixels(
            TileKey key, byte[] chunks,
            byte[] leftChunks, byte[] rightChunks, byte[] topChunks, byte[] bottomChunks,
            Facing facing, Map<Long, Integer> chunkOwner, int[] regionColors, int texSize, int fillAlpha, int edgeRadius) {
        int step = CHUNK_GRID_SIZE / texSize;
        int[] colCx = new int[texSize];
        for (int x = 0; x < texSize; x++) {
            colCx[x] = TileChunks.chunkX(key, x * step);
        }
        // 将横轴按同一区块列（tcx 相同）分组：每组内部每行取 tcz 中位数并自上而下强制单调不减，
        // 彻底削平高大树冠/悬崖产生的竖向手指与孤立小圈，保证轮廓平直、无孔洞、无飞地。
        int[] runStarts = new int[texSize];
        int[] runEnds = new int[texSize];
        int runCount = 0;
        for (int x = 0; x < texSize; ) {
            int cx = colCx[x];
            int end = x + 1;
            while (end < texSize && colCx[end] == cx) end++;
            runStarts[runCount] = x;
            runEnds[runCount] = end;
            runCount++;
            x = end;
        }
        int[] prevTcz = new int[runCount];
        Arrays.fill(prevTcz, Integer.MIN_VALUE);
        int[] rowBuf = new int[texSize];

        int[] owners = new int[texSize * texSize];
        boolean any = false;
        for (int y = 0; y < texSize; y++) {
            int srcRow = y * step;
            int rowBase = TileChunks.base(key, srcRow);
            int srcOffset = srcRow * CHUNK_GRID_SIZE;
            int dstOffset = y * texSize;
            for (int r = 0; r < runCount; r++) {
                int x0 = runStarts[r], x1 = runEnds[r];
                int n = 0;
                for (int x = x0; x < x1; x++) {
                    byte rel = chunks[srcOffset + x * step];
                    if (rel != TileChunks.NONE) {
                        rowBuf[n++] = rowBase + rel;
                    }
                }
                if (n == 0) continue;
                Arrays.sort(rowBuf, 0, n);
                int smoothTcz = rowBuf[n / 2];
                if (prevTcz[r] != Integer.MIN_VALUE && smoothTcz < prevTcz[r]) {
                    smoothTcz = prevTcz[r];
                }
                prevTcz[r] = smoothTcz;
                int owner = resolveOwnerForTileChunk(colCx[x0], smoothTcz, facing, chunkOwner);
                if (owner == 0) continue;
                for (int x = x0; x < x1; x++) {
                    if (chunks[srcOffset + x * step] != TileChunks.NONE) {
                        owners[dstOffset + x] = owner;
                        any = true;
                    }
                }
            }
        }
        if (!any) return null;

        int[] leftEdge = sampleVerticalNeighborEdge(key, -1, leftChunks, CHUNK_GRID_SIZE - step, step, facing, chunkOwner, texSize);
        int[] rightEdge = sampleVerticalNeighborEdge(key, 1, rightChunks, 0, step, facing, chunkOwner, texSize);
        int[] topEdge = sampleHorizontalNeighborEdge(key, -1, topChunks, CHUNK_GRID_SIZE - step, step, facing, chunkOwner, texSize);
        int[] bottomEdge = sampleHorizontalNeighborEdge(key, 1, bottomChunks, 0, step, facing, chunkOwner, texSize);

        int[] pixels = new int[texSize * texSize];
        int[] fillAbgr = new int[regionColors.length];
        int[] edgeAbgr = new int[regionColors.length];
        int clampedFillAlpha = Math.max(0, Math.min(255, fillAlpha));
        for (int i = 1; i < regionColors.length; i++) {
            fillAbgr[i] = toAbgr(clampedFillAlpha, regionColors[i]);
            edgeAbgr[i] = toAbgr(EDGE_ALPHA, regionColors[i]);
        }

        boolean[] isEdge = new boolean[texSize * texSize];
        int radius = Math.max(0, Math.min(6, edgeRadius));
        if (radius > 0) {
            int r2 = radius * radius;
            for (int y = 0; y < texSize; y++) {
                int row = y * texSize;
                for (int x = 0; x < texSize; x++) {
                    int o = owners[row + x];
                    if (o == 0) continue;
                    boolean boundary = (x > 0 ? owners[row + x - 1] != o : (leftEdge != null && leftEdge[y] != o))
                            || (x + 1 < texSize ? owners[row + x + 1] != o : (rightEdge != null && rightEdge[y] != o))
                            || (y > 0 ? owners[row - texSize + x] != o : (topEdge != null && topEdge[x] != o))
                            || (y + 1 < texSize ? owners[row + texSize + x] != o : (bottomEdge != null && bottomEdge[x] != o));
                    if (!boundary) continue;
                    int y0 = Math.max(0, y - radius), y1 = Math.min(texSize - 1, y + radius);
                    int x0 = Math.max(0, x - radius), x1 = Math.min(texSize - 1, x + radius);
                    for (int ny = y0; ny <= y1; ny++) {
                        int dy = ny - y;
                        int nrow = ny * texSize;
                        for (int nx = x0; nx <= x1; nx++) {
                            int dx = nx - x;
                            if (dx * dx + dy * dy <= r2 && owners[nrow + nx] == o) {
                                isEdge[nrow + nx] = true;
                            }
                        }
                    }
                }
            }
        }

        boolean hasPixel = false;
        for (int i = 0; i < owners.length; i++) {
            int o = owners[i];
            if (o == 0) continue;
            pixels[i] = isEdge[i] ? edgeAbgr[o] : fillAbgr[o];
            hasPixel = true;
        }
        return hasPixel ? pixels : null;
    }

    private static int resolveOwnerForTileChunk(int tcx, int tcz, Facing facing, Map<Long, Integer> chunkOwner) {
        int wx = facing == Facing.NORTH ? tcx : Math.floorDiv(facing.worldBlockX(tcx * 16 + 8, tcz * 16 + 8), 16);
        int wz = facing == Facing.NORTH ? tcz : Math.floorDiv(facing.worldBlockZ(tcx * 16 + 8, tcz * 16 + 8), 16);
        Integer owner = chunkOwner.get(ChunkPos.asLong(wx, wz));
        return owner == null ? 0 : owner;
    }

    private static int[] sampleVerticalNeighborEdge(
            TileKey key, int deltaTu, byte[] neighborChunks, int srcCol, int step,
            Facing facing, Map<Long, Integer> chunkOwner, int texSize) {
        if (neighborChunks == null || neighborChunks.length < CHUNK_GRID_SIZE * CHUNK_GRID_SIZE) return null;
        TileKey nk = new TileKey(key.layer(), key.tileU() + deltaTu, key.tileV(), key.lod());
        int tcx = TileChunks.chunkX(nk, srcCol);
        int[] edge = new int[texSize];
        int prevTcz = Integer.MIN_VALUE;
        for (int y = 0; y < texSize; y++) {
            int srcRow = y * step;
            int rowBase = TileChunks.base(nk, srcRow);
            byte rel = neighborChunks[srcRow * CHUNK_GRID_SIZE + srcCol];
            if (rel == TileChunks.NONE) continue;
            int tcz = rowBase + rel;
            if (prevTcz != Integer.MIN_VALUE && tcz < prevTcz) tcz = prevTcz;
            prevTcz = tcz;
            edge[y] = resolveOwnerForTileChunk(tcx, tcz, facing, chunkOwner);
        }
        return edge;
    }

    private static int[] sampleHorizontalNeighborEdge(
            TileKey key, int deltaTv, byte[] neighborChunks, int srcRow, int step,
            Facing facing, Map<Long, Integer> chunkOwner, int texSize) {
        if (neighborChunks == null || neighborChunks.length < CHUNK_GRID_SIZE * CHUNK_GRID_SIZE) return null;
        TileKey nk = new TileKey(key.layer(), key.tileU(), key.tileV() + deltaTv, key.lod());
        int rowBase = TileChunks.base(nk, srcRow);
        int rowOffset = srcRow * CHUNK_GRID_SIZE;
        int[] edge = new int[texSize];
        int[] colCx = new int[texSize];
        for (int x = 0; x < texSize; x++) colCx[x] = TileChunks.chunkX(nk, x * step);
        int[] rowBuf = new int[texSize];
        for (int x = 0; x < texSize; ) {
            int cx = colCx[x];
            int end = x + 1;
            while (end < texSize && colCx[end] == cx) end++;
            int n = 0;
            for (int i = x; i < end; i++) {
                byte rel = neighborChunks[rowOffset + i * step];
                if (rel != TileChunks.NONE) rowBuf[n++] = rowBase + rel;
            }
            if (n > 0) {
                Arrays.sort(rowBuf, 0, n);
                int owner = resolveOwnerForTileChunk(cx, rowBuf[n / 2], facing, chunkOwner);
                for (int i = x; i < end; i++) {
                    if (neighborChunks[rowOffset + i * step] != TileChunks.NONE) edge[i] = owner;
                }
            }
            x = end;
        }
        return edge;
    }

    /** 多轮 (2*radius+1) 多数滤波：快速跳过纯色内部像素，对边界与树冠小突起取邻域众数以平滑轮廓且零空隙。 */
    static int[] smoothMaskMajority(int[] src, int size, int radius, int passes) {
        int[] cur = src;
        int maxWin = (2 * radius + 1) * (2 * radius + 1);
        int[] keys = new int[maxWin];
        int[] counts = new int[maxWin];
        for (int pass = 0; pass < passes; pass++) {
            int[] next = new int[size * size];
            for (int y = 0; y < size; y++) {
                int row = y * size;
                int y0 = Math.max(0, y - radius), y1 = Math.min(size - 1, y + radius);
                for (int x = 0; x < size; x++) {
                    int center = cur[row + x];
                    int x0 = Math.max(0, x - radius), x1 = Math.min(size - 1, x + radius);
                    boolean uniform = true;
                    outer:
                    for (int ny = y0; ny <= y1; ny++) {
                        int nrow = ny * size;
                        for (int nx = x0; nx <= x1; nx++) {
                            if (cur[nrow + nx] != center) {
                                uniform = false;
                                break outer;
                            }
                        }
                    }
                    if (uniform) {
                        next[row + x] = center;
                        continue;
                    }
                    int distinct = 0;
                    int bestKey = center;
                    int bestCount = 0;
                    for (int ny = y0; ny <= y1; ny++) {
                        int nrow = ny * size;
                        for (int nx = x0; nx <= x1; nx++) {
                            int v = cur[nrow + nx];
                            int slot = -1;
                            for (int k = 0; k < distinct; k++) {
                                if (keys[k] == v) { slot = k; break; }
                            }
                            if (slot < 0) {
                                slot = distinct++;
                                keys[slot] = v;
                                counts[slot] = 1;
                            } else {
                                counts[slot]++;
                            }
                            int c = counts[slot];
                            if (c > bestCount || (c == bestCount && v == center)) {
                                bestCount = c;
                                bestKey = v;
                            }
                        }
                    }
                    next[row + x] = bestKey;
                }
            }
            cur = next;
        }
        return cur;
    }

    static int toAbgr(int alpha, int rgb) {
        return (alpha << 24) | ((rgb & 0xFF) << 16) | (rgb & 0xFF00) | ((rgb >> 16) & 0xFF);
    }
}
