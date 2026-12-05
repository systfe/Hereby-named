package dev.herebynamed.diorama;

import dev.diorama.Facing;
import dev.diorama.Projection;
import dev.diorama.bake.TileKey;
import dev.diorama.render.MapViewport;
import dev.herebynamed.domain.ChunkCell;
import dev.herebynamed.domain.RegionBook;
import net.minecraft.core.BlockPos;

import java.util.function.BiFunction;
import java.util.function.IntBinaryOperator;

/** Oblique projection, inverse screen picking, CCW quad normalization, viewport visibility, and cave-layer filtering for Diorama. */
public final class DioramaProjection {
    private static final int RAY_MAX_Y = 320;
    private static final int RAY_MIN_Y = -64;
    private static final int RAY_STEP_Y = 16;

    public static boolean shouldShowRegion(RegionBook.Region region, int dioramaLayer) {
        return shouldShowRegion(region, dioramaLayer, 0, 1);
    }

    public static boolean shouldShowRegion(RegionBook.Region region, int dioramaLayer, int visibility, int displayLayer) {
        if (region == null || visibility == 2) return false;
        if (dioramaLayer != TileKey.SURFACE) {
            String id = region.id();
            return id != null && (id.startsWith("claim-") || id.startsWith("loader-"));
        }
        return visibility != 1 || region.layer() == displayLayer;
    }

    public static float[] projectChunkQuad(int chunkX, int chunkZ, int surfaceY, MapViewport.View view) {
        return projectWorldRectQuad(chunkX * 16.0, chunkZ * 16.0, (chunkX + 1) * 16.0, (chunkZ + 1) * 16.0, surfaceY, view);
    }

    public static float[] projectWorldRectQuad(double x0, double z0, double x1, double z1, int surfaceY, MapViewport.View view) {
        return projectWorldRectQuad(x0, z0, x1, z1, surfaceY, surfaceY, surfaceY, surfaceY, view);
    }

    private static final double MAX_QUAD_RELIEF = 20.0;

    /**
     * 按四个角点各自海拔投影四边形，确保斜投影下相邻区块共边零断层；
     * 仅在南北向单区块落差过大（浮空岛/高建筑/北向悬崖导致 4~5 倍拉伸或翻折）时回退平铺，保留正常山地与东西坡的无缝共享顶点。
     */
    public static float[] projectWorldRectQuad(
            double x0, double z0, double x1, double z1,
            double y00, double y01, double y11, double y10, MapViewport.View view) {
        float[] q = projectCornersRaw(x0, z0, x1, z1, y00, y01, y11, y10, view);
        boolean steepNorthSouth = Math.abs(y01 - y00) > MAX_QUAD_RELIEF || Math.abs(y11 - y10) > MAX_QUAD_RELIEF;
        if (steepNorthSouth || !isUnfoldedCcw(q)) {
            double minY = Math.min(Math.min(y00, y01), Math.min(y11, y10));
            q = projectCornersRaw(x0, z0, x1, z1, minY, minY, minY, minY, view);
        }
        return normalizeCcw(q);
    }

    private static float[] projectCornersRaw(
            double x0, double z0, double x1, double z1,
            double y00, double y01, double y11, double y10, MapViewport.View view) {
        double u0 = Projection.u(x0, z0), v0 = Projection.v(x0, y00, z0);
        double u1 = Projection.u(x0, z1), v1 = Projection.v(x0, y01, z1);
        double u2 = Projection.u(x1, z1), v2 = Projection.v(x1, y11, z1);
        double u3 = Projection.u(x1, z0), v3 = Projection.v(x1, y10, z0);
        return new float[]{
                view.screenX(u0, v0), view.screenY(u0, v0),
                view.screenX(u1, v1), view.screenY(u1, v1),
                view.screenX(u2, v2), view.screenY(u2, v2),
                view.screenX(u3, v3), view.screenY(u3, v3)
        };
    }

    /** 检查四边形四条连续边的叉积是否全部严格为负（严格凸且未上下翻折）。 */
    public static boolean isUnfoldedCcw(float[] q) {
        if (q == null || q.length < 8) return false;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) & 3;
            int k = (i + 2) & 3;
            double ax = q[j * 2] - q[i * 2];
            double ay = q[j * 2 + 1] - q[i * 2 + 1];
            double bx = q[k * 2] - q[j * 2];
            double by = q[k * 2 + 1] - q[j * 2 + 1];
            if (ax * by - ay * bx >= -1e-4) return false;
        }
        return true;
    }

    /**
     * 对区块地表高度做 3x3 邻域中值滤波：
     * 抹除高建筑与小浮空岛造成的孤立高度尖峰，同时保留宽广山脉（如雷暴山）的真实海拔。
     */
    public static int medianHeight3x3(int cx, int cz, IntBinaryOperator surfaceHeightLookup) {
        if (surfaceHeightLookup == null) return Integer.MIN_VALUE;
        int[] vals = new int[9];
        int count = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int h = surfaceHeightLookup.applyAsInt(cx + dx, cz + dz);
                if (h != Integer.MIN_VALUE) {
                    int pos = count++;
                    while (pos > 0 && vals[pos - 1] > h) {
                        vals[pos] = vals[pos - 1];
                        pos--;
                    }
                    vals[pos] = h;
                }
            }
        }
        if (count == 0) return Integer.MIN_VALUE;
        return vals[count / 2];
    }

    /** 计算区块网格角点 (vx, vz) 周围 4 个相邻区块经 3x3 中值滤波后的共享平均地表高度。 */
    public static double cornerHeight(int vx, int vz, IntBinaryOperator surfaceHeightLookup) {
        if (surfaceHeightLookup == null) return 64.0;
        double sum = 0.0;
        int count = 0;
        for (int dx = -1; dx <= 0; dx++) {
            for (int dz = -1; dz <= 0; dz++) {
                int h = medianHeight3x3(vx + dx, vz + dz, surfaceHeightLookup);
                if (h != Integer.MIN_VALUE) {
                    sum += h;
                    count++;
                }
            }
        }
        return count > 0 ? sum / count : 64.0;
    }

    /** 按四个共享网格角点海拔投影连续贴地填充块。 */
    public static float[] projectDrapedChunkQuad(
            int x0, int z0, int x1, int z1, IntBinaryOperator surfaceHeightLookup, MapViewport.View view) {
        double y00 = cornerHeight(x0, z0, surfaceHeightLookup);
        double y01 = cornerHeight(x0, z1, surfaceHeightLookup);
        double y11 = cornerHeight(x1, z1, surfaceHeightLookup);
        double y10 = cornerHeight(x1, z0, surfaceHeightLookup);
        return projectWorldRectQuad(x0 * 16.0, z0 * 16.0, x1 * 16.0, z1 * 16.0, y00, y01, y11, y10, view);
    }

    /**
     * 在屏幕空间把两个共享网格角点连成连续等宽丝带，用于区域外轮廓描边。
     * 端点沿切向微延以封住拐角缺口，确保斜坡上的多段边界首尾无缝衔接。
     */
    public static float[] projectBorderRibbon(
            int vx0, int vz0, int vx1, int vz1, float halfWidthPx,
            IntBinaryOperator surfaceHeightLookup, MapViewport.View view) {
        double wx0 = vx0 * 16.0, wz0 = vz0 * 16.0;
        double wx1 = vx1 * 16.0, wz1 = vz1 * 16.0;
        double y0 = cornerHeight(vx0, vz0, surfaceHeightLookup);
        double y1 = cornerHeight(vx1, vz1, surfaceHeightLookup);
        float sx0 = view.screenX(Projection.u(wx0, wz0), Projection.v(wx0, y0, wz0));
        float sy0 = view.screenY(Projection.u(wx0, wz0), Projection.v(wx0, y0, wz0));
        float sx1 = view.screenX(Projection.u(wx1, wz1), Projection.v(wx1, y1, wz1));
        float sy1 = view.screenY(Projection.u(wx1, wz1), Projection.v(wx1, y1, wz1));
        float dx = sx1 - sx0;
        float dy = sy1 - sy0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 1e-4f) return null;
        float tx = dx / len, ty = dy / len;
        float nx = -ty * halfWidthPx, ny = tx * halfWidthPx;
        float cap = halfWidthPx * 0.85f;
        float ax = sx0 - tx * cap, ay = sy0 - ty * cap;
        float bx = sx1 + tx * cap, by = sy1 + ty * cap;
        return normalizeCcw(new float[]{
                ax + nx, ay + ny,
                bx + nx, by + ny,
                bx - nx, by - ny,
                ax - nx, ay - ny
        });
    }

    private static float[] normalizeCcw(float[] q) {
        if (signedArea(q) > 0f) {
            float tx = q[2], ty = q[3];
            q[2] = q[6];
            q[3] = q[7];
            q[6] = tx;
            q[7] = ty;
        }
        return q;
    }

    public static double[] screenToMapUV(double screenX, double screenY, MapViewport.View view) {
        if (view == null) return null;
        double zoom = Math.max(1e-9, view.zoom());
        double dx = (screenX - (view.x() + view.width() / 2.0)) / zoom;
        double dy = (screenY - (view.y() + view.height() / 2.0)) / zoom;
        float turn = view.turn();
        double du;
        double dv;
        if (turn == 0f) {
            du = dx;
            dv = dy;
        } else {
            double cos = Math.cos(turn);
            double sin = Math.sin(turn);
            du = dx * cos + dy * sin;
            dv = -dx * sin + dy * cos;
        }
        return new double[]{view.centerU() + du, view.centerV() + dv};
    }

    public static ChunkCell mapUVToChunk(double u, double v, int surfaceY) {
        double turnedZ = Projection.zAt(v, surfaceY);
        Facing facing = Projection.facing();
        double worldX = facing.worldX(u, turnedZ);
        double worldZ = facing.worldZ(u, turnedZ);
        if (!Double.isFinite(worldX) || !Double.isFinite(worldZ)) return null;
        long bx = (long) Math.floor(worldX);
        long bz = (long) Math.floor(worldZ);
        long cx = Math.floorDiv(bx, 16L);
        long cz = Math.floorDiv(bz, 16L);
        if (Math.abs(cx) > ChunkCell.MAX_COORDINATE || Math.abs(cz) > ChunkCell.MAX_COORDINATE) return null;
        return new ChunkCell((int) cx, (int) cz);
    }

    public static ChunkCell screenToChunk(double screenX, double screenY, MapViewport.View view, int surfaceY) {
        double[] uv = screenToMapUV(screenX, screenY, view);
        return uv == null ? null : mapUVToChunk(uv[0], uv[1], surfaceY);
    }

    /**
     * 斜投影精确区块拾取：优先查询 Diorama 已烘焙的 TileSpots 像素级地表坐标；
     * 未命中时沿斜视线自顶向下步进求交，避免从 y=64 起步被山北低谷截停而错位 2~5 个区块。
     */
    public static ChunkCell pickChunk(
            double screenX, double screenY, MapViewport.View view,
            BiFunction<Double, Double, BlockPos> tileSpotLookup,
            IntBinaryOperator surfaceHeightLookup) {
        double[] uv = screenToMapUV(screenX, screenY, view);
        if (uv == null) return null;
        double u = uv[0], v = uv[1];
        if (tileSpotLookup != null) {
            BlockPos exact = tileSpotLookup.apply(u, v);
            if (exact != null) {
                long cx = Math.floorDiv((long) exact.getX(), 16L);
                long cz = Math.floorDiv((long) exact.getZ(), 16L);
                if (Math.abs(cx) <= ChunkCell.MAX_COORDINATE && Math.abs(cz) <= ChunkCell.MAX_COORDINATE) {
                    return new ChunkCell((int) cx, (int) cz);
                }
            }
        }
        if (surfaceHeightLookup != null) {
            for (int rayY = RAY_MAX_Y; rayY >= RAY_MIN_Y; rayY -= RAY_STEP_Y) {
                ChunkCell candidate = mapUVToChunk(u, v, rayY);
                if (candidate == null) continue;
                int terrainY = surfaceHeightLookup.applyAsInt(candidate.x(), candidate.z());
                if (terrainY != Integer.MIN_VALUE && terrainY >= rayY) {
                    ChunkCell refined = mapUVToChunk(u, v, terrainY);
                    return refined != null ? refined : candidate;
                }
            }
        }
        return mapUVToChunk(u, v, 64);
    }

    /** 判断区域的任意已占有区块是否落在当前地图可视区内（用于 Tab 切换决定是否平滑滑动视角）。 */
    public static boolean isRegionVisible(
            RegionBook.Region region, MapViewport.View view,
            IntBinaryOperator surfaceHeightLookup, int topInset, int bottomInset) {
        if (region == null || view == null || region.cells().isEmpty()) return true;
        float minX = view.x();
        float maxX = view.x() + view.width();
        float minY = view.y() + topInset;
        float maxY = view.y() + view.height() - bottomInset;
        for (ChunkCell cell : region.cells()) {
            int y = surfaceHeightLookup == null ? 64 : surfaceHeightLookup.applyAsInt(cell.x(), cell.z());
            if (y == Integer.MIN_VALUE) y = 64;
            double wx = cell.x() * 16.0 + 8.0;
            double wz = cell.z() * 16.0 + 8.0;
            double u = Projection.u(wx, wz);
            double v = Projection.v(wx, y, wz);
            float sx = view.screenX(u, v);
            float sy = view.screenY(u, v);
            if (sx >= minX && sx <= maxX && sy >= minY && sy <= maxY) {
                return true;
            }
        }
        return false;
    }

    /** 计算区域内部最接近质心的已占有区块中心（区块坐标），与 RegionMesh 标签锚点保持一致。 */
    public static double[] regionAnchor(RegionBook.Region region) {
        if (region == null || region.cells().isEmpty()) return null;
        long sumX = 0, sumZ = 0;
        int count = region.cells().size();
        for (ChunkCell cell : region.cells()) {
            sumX += cell.x();
            sumZ += cell.z();
        }
        double meanX = (double) sumX / count;
        double meanZ = (double) sumZ / count;
        double bestDist = Double.POSITIVE_INFINITY;
        double anchorX = meanX + 0.5;
        double anchorZ = meanZ + 0.5;
        for (ChunkCell cell : region.cells()) {
            double dx = cell.x() - meanX;
            double dz = cell.z() - meanZ;
            double d = dx * dx + dz * dz;
            if (d < bestDist) {
                bestDist = d;
                anchorX = cell.x() + 0.5;
                anchorZ = cell.z() + 0.5;
            }
        }
        return new double[]{anchorX, anchorZ};
    }

    public static float signedArea(float[] q) {
        double sum = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            sum += (double) q[i * 2] * q[j * 2 + 1] - (double) q[j * 2] * q[i * 2 + 1];
        }
        return (float) (sum * 0.5);
    }

    private DioramaProjection() {}
}
