package dev.herebynamed.diorama;

import com.mojang.math.Axis;
import dev.diorama.MapScreen;
import dev.diorama.MapSession;
import dev.diorama.Projection;
import dev.diorama.Settings;
import dev.diorama.bake.TileKey;
import dev.diorama.drawing.DrawMode;
import dev.diorama.render.Circle;
import dev.diorama.render.MapViewport;
import dev.diorama.render.gpu.MapCanvas;
import dev.herebynamed.client.ClientRegions;
import dev.herebynamed.client.EditorDialog;
import dev.herebynamed.client.HerebyNamedClient;
import dev.herebynamed.client.MapTools;
import dev.herebynamed.client.SelectionJob;
import dev.herebynamed.client.SurfaceSource;
import dev.herebynamed.domain.ChunkCell;
import dev.herebynamed.domain.RegionBook;
import dev.herebynamed.domain.RegionEdit;
import dev.herebynamed.domain.RegionMesh;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.*;
import java.util.function.IntConsumer;

/**
 * Replaces Diorama DrawMode's AREA and ERASE tools with Hereby Named's region creation/painting/erasing,
 * mounts non-colliding region/layer/settings controls at x >= 78 when DrawMode is open, and renders regions
 * + zoom-safe screen-spaced curved labels on MapScreen and clipped shapes on MinimapHud.
 */
public final class DioramaTerritoryController {
    public static final int BAR_LEFT_X = 78;
    public static final int TOP_Y = 20;
    public static final int BUTTON_SIZE = 20;
    public static final int GAP = 2;
    private static final int MAP_TOP_BAR = 16;
    private static final int MAP_BOTTOM_BAR = 14;

    private static final ClientRegions DATA = HerebyNamedClient.REGIONS;
    private static final List<Button> BUTTONS = new ArrayList<>();
    private static MapScreen currentScreen;
    private static Button drawButtonRef;
    private static Button visibilityButton;
    private static Button chunkLoaderButton;
    private static Popup popup;

    private static String dimension = "";
    private static String selectedRegionId = "";
    private static int currentLayer = 1;
    private static int displayLayer = 1;
    private static int visibility = 0; // 0 = all layers, 1 = single layer, 2 = hidden
    private static boolean territoryBrushActive;
    private static boolean territoryEraseMode;
    private static boolean chunkLoaderMode;
    private static ChunkCell dragStart;
    private static ChunkCell dragCurrent;
    private static int dragButton = -1;
    private static int gesture; // 0 = click or pan, 1 = shift rectangle, 2 = ctrl hold biome flood
    private static double downX;
    private static double downY;
    private static long downAt;
    private static boolean floodTriggered;
    private static SelectionJob selectionJob;
    private static boolean openingEditorDialog;

    private record PendingEdit(String dimension, RegionEdit.Action action, int layer, String regionId, String name, int color, Set<ChunkCell> cells) {}
    private static PendingEdit queuedEdit;
    private static RegionEdit.Action expected;
    private static long expectedGeneration;
    private static Set<String> previousRegionIds = Set.of();
    private static Set<Integer> previousLayers = Set.of();

    private static String cachedMeshDim = "";
    private static long cachedMeshGen = -1;
    private static int cachedMeshLayer = Integer.MIN_VALUE;
    private static int cachedVisibility = Integer.MIN_VALUE;
    private static int cachedDioramaLayer = Integer.MIN_VALUE;
    private static RegionMesh cachedMesh = new RegionMesh(List.of(), List.of(), List.of());
    private static final DioramaTileOverlay TILE_OVERLAY = new DioramaTileOverlay();

    private static final long PAN_DURATION_NANOS = 350_000_000L;
    private static boolean panActive;
    private static double panStartU;
    private static double panStartV;
    private static double panTargetU;
    private static double panTargetV;
    private static double panLastU;
    private static double panLastV;
    private static long panStartNanos;

    public record PlacedGlyph(char ch, float screenX, float screenY, float angleRad, int charWidth) {}

    public static void onMapScreenInit(MapScreen screen) {
        onMapScreenInit(screen, null);
    }

    public static void onMapScreenInit(MapScreen screen, Button drawButton) {
        DioramaIntegration.initialize();
        currentScreen = screen;
        drawButtonRef = drawButton;
        popup = null;
        panActive = false;
        openingEditorDialog = false;
        String nextDim = screen.dimension();
        if (!dimension.equals(nextDim)) {
            if (!dimension.isEmpty() && DATA.editing(dimension)) {
                DATA.exit();
            }
            dimension = nextDim;
            selectedRegionId = "";
            currentLayer = 1;
            displayLayer = 1;
            clearGesture();
            selectionJob = null;
            expected = null;
            queuedEdit = null;
            TILE_OVERLAY.clear();
        }
        syncSelectionState();
        if (screen.drawMode().active()) {
            ensureEditing();
        }
        rebuildButtons(screen);
        syncWidgetVisibility();
    }

    private static void rebuildButtons(MapScreen screen) {
        BUTTONS.clear();
        visibilityButton = null;
        chunkLoaderButton = null;
        popup = null;
        if (screen == null) return;

        visibilityButton = MapTools.icon(4, TOP_Y, 2 + visibility, visibilityHint(),
                () -> popup == null, b -> cycleVisibility(b));

        RegionBook book = dimension.isEmpty() ? new RegionBook() : DATA.book(dimension);
        RegionBook.Region selectedRegion = book.region(selectedRegionId).orElse(null);

        int totalBarWidth = 328;
        int startX = Math.max(BAR_LEFT_X, (screen.width - totalBarWidth) / 2);
        int[] cursor = {startX, TOP_Y};
        int maxRight = Math.max(BAR_LEFT_X + 120, screen.width - 28);

        String selectorLabel = selectedRegion == null ? "新增选区…" : selectedRegion.name();
        int selectorColor = selectedRegion == null ? 0x888888 : selectedRegion.color();
        String selectorHint = "切换当前区域 (Tab 切换)" + (selectedRegion == null ? "" : " · " + selectedRegion.name());
        addSelector(cursor, maxRight, 94, selectorLabel, selectorHint, selectorColor, b -> {
            ensureEditing();
            List<RegionBook.Region> regions = currentLayerRegions();
            if (regions.isEmpty()) {
                openCreateDialog();
                return;
            }
            openPopup(b, regions.stream().map(RegionBook.Region::name).toList(), idx -> {
                selectedRegionId = regions.get(idx).id();
                rebuildButtons(currentScreen);
                syncWidgetVisibility();
            });
        });

        addIcon(cursor, maxRight, 5, "新增区域 (配合左侧“区域”工具涂抹，“擦除”工具移除)", b -> openCreateDialog());
        Button renameBtn = addIcon(cursor, maxRight, 6, "修改当前区域名称与颜色", b -> openRenameDialog());
        renameBtn.active = selectedRegion != null;
        Button deleteBtn = addIcon(cursor, maxRight, 7, "删除当前区域", b -> openDeleteDialog());
        deleteBtn.active = selectedRegion != null;

        cursor[0] += 4;

        addSelector(cursor, maxRight, 48, "层 " + currentLayer, "切换当前图层 (当前层 " + currentLayer + ")", 0xAAAAAA, b -> {
            ensureEditing();
            List<Integer> layers = DATA.book(dimension).state().layers().stream().sorted().toList();
            if (layers.isEmpty()) return;
            openPopup(b, layers.stream().map(i -> "层 " + i).toList(), idx -> {
                currentLayer = layers.get(idx);
                displayLayer = currentLayer;
                syncSelectionState();
                rebuildButtons(currentScreen);
                syncWidgetVisibility();
            });
        });
        addIcon(cursor, maxRight, 8, "新增图层", b -> triggerEdit(RegionEdit.Action.ADD_LAYER, "", 0, Set.of()));
        addIcon(cursor, maxRight, 9, "删除当前图层及其区域", b -> openDeleteLayerDialog());

        cursor[0] += 4;

        addIcon(cursor, maxRight, 2 + visibility, visibilityHint(), b -> cycleVisibility(b));
        chunkLoaderButton = addIcon(cursor, maxRight, chunkLoaderMode ? 0 : 3,
                chunkLoaderMode ? "常加载区块模式已激活 (左键区块切换 / 再点退出)" : "常加载区块模式 (点击区块切换常加载)",
                b -> toggleChunkLoaderMode());
        addIcon(cursor, maxRight, 11, "自动地貌命名设置 (此地名曰 配置界面)", b -> openAutoSettings());
        addIcon(cursor, maxRight, 10,
                "左键单击涂抹 · 左键拖动地图 · 右键移除 · Shift 框选 · Ctrl 长按选群系 · Tab 换区 · Ctrl+Z/Y 撤销重做",
                b -> {});

        syncWidgetVisibility();
    }

    private static void place(int[] cursor, int maxRight, int width) {
        if (cursor[0] + width > maxRight && cursor[0] > BAR_LEFT_X) {
            cursor[0] = BAR_LEFT_X;
            cursor[1] += BUTTON_SIZE + GAP;
        }
    }

    private static Button addIcon(int[] cursor, int maxRight, int icon, String hint, Button.OnPress action) {
        place(cursor, maxRight, BUTTON_SIZE);
        Button button = MapTools.icon(cursor[0], cursor[1], icon, hint, () -> popup == null, action);
        cursor[0] += BUTTON_SIZE + 1;
        BUTTONS.add(button);
        return button;
    }

    private static Button addSelector(int[] cursor, int maxRight, int width, String value, String hint, int color, Button.OnPress action) {
        place(cursor, maxRight, width);
        Button button = MapTools.selector(cursor[0], cursor[1], width, value, hint, color, () -> popup == null, action);
        cursor[0] += width + 2;
        BUTTONS.add(button);
        return button;
    }

    private static String visibilityHint() {
        int shownLayer = currentScreen != null && currentScreen.drawMode().active() ? currentLayer : displayLayer;
        return switch (visibility) {
            case 1 -> "仅显示图层 " + shownLayer + " (点击切换隐藏)";
            case 2 -> "已隐藏所有区域显示 (点击恢复显示)";
            default -> "显示全部图层 (点击切换单层/隐藏)";
        };
    }

    private static void openPopup(Button anchor, List<String> names, IntConsumer onPick) {
        if (names.isEmpty()) return;
        popup = new Popup(anchor.getX(), anchor.getY() + BUTTON_SIZE + 1, names, onPick);
    }

    public static List<Button> buttons() {
        return Collections.unmodifiableList(BUTTONS);
    }

    /** Called by DrawModeMixin when AREA (paint=true) or ERASE (paint=false) is selected. */
    public static void onSelectDrawTool(boolean paintArea) {
        territoryBrushActive = paintArea;
        territoryEraseMode = !paintArea;
        chunkLoaderMode = false;
        clearGesture();
        selectionJob = null;
        ensureEditing();
        syncSelectionState();
        if (paintArea && selectedRegionId.isEmpty() && currentScreen != null) {
            openCreateDialog();
        } else {
            rebuildButtons(currentScreen);
        }
    }

    /** Called by DrawModeMixin when a native doodle tool (PEN/LINE/NOTE/MEASURE) is selected. */
    public static void onSelectNativeDrawTool() {
        territoryBrushActive = false;
        territoryEraseMode = false;
        clearGesture();
        selectionJob = null;
    }

    public static void toggleTerritoryBrush() {
        onSelectDrawTool(!territoryBrushActive);
    }

    public static void cycleRegion() {
        ensureEditing();
        List<RegionBook.Region> list = currentLayerRegions();
        if (list.isEmpty()) {
            openCreateDialog();
            return;
        }
        int idx = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(selectedRegionId)) {
                idx = i;
                break;
            }
        }
        int step = Screen.hasShiftDown() ? -1 : 1;
        int nextIdx = idx < 0 ? 0 : Math.floorMod(idx + step, list.size());
        RegionBook.Region next = list.get(nextIdx);
        selectedRegionId = next.id();
        DATA.message("当前选区：" + next.name());
        rebuildButtons(currentScreen);
        panToRegionIfOffscreen(currentScreen, next);
    }

    private static void panToRegionIfOffscreen(MapScreen screen, RegionBook.Region region) {
        if (screen == null || region == null || region.cells().isEmpty()) return;
        MapViewport.View view = screen.view();
        if (view == null || !((Object) screen instanceof DioramaCameraControl cam)) return;
        DioramaSurfaceSource surface = DioramaIntegration.surfaceSource();
        if (DioramaProjection.isRegionVisible(region, view,
                (cx, cz) -> surface.surfaceHeightOrDefault(cx, cz, Integer.MIN_VALUE),
                MAP_TOP_BAR, MAP_BOTTOM_BAR)) {
            return;
        }
        double[] anchor = DioramaProjection.regionAnchor(region);
        if (anchor == null) return;
        int surfaceY = surface.surfaceHeightOrDefault((int) Math.floor(anchor[0]), (int) Math.floor(anchor[1]), 64);
        double wx = anchor[0] * 16.0;
        double wz = anchor[1] * 16.0;
        panStartU = cam.hereby$centerU();
        panStartV = cam.hereby$centerV();
        panTargetU = Projection.u(wx, wz);
        panTargetV = Projection.v(wx, surfaceY, wz);
        panLastU = panStartU;
        panLastV = panStartV;
        panStartNanos = System.nanoTime();
        panActive = true;
    }

    /** 逐帧平滑推进 Tab 切换引发的镜头平移；若玩家手动拖动或外部改动了视角则立即打断。 */
    public static void tickCameraPan(MapScreen screen) {
        if (!panActive || !((Object) screen instanceof DioramaCameraControl cam)) return;
        if (Math.abs(cam.hereby$centerU() - panLastU) > 1e-3 || Math.abs(cam.hereby$centerV() - panLastV) > 1e-3) {
            panActive = false;
            return;
        }
        double t = Math.min(1.0, (System.nanoTime() - panStartNanos) / (double) PAN_DURATION_NANOS);
        double eased = 1.0 - Math.pow(1.0 - t, 3.0);
        double nextU = panStartU + (panTargetU - panStartU) * eased;
        double nextV = panStartV + (panTargetV - panStartV) * eased;
        cam.hereby$setCamera(nextU, nextV);
        panLastU = nextU;
        panLastV = nextV;
        if (t >= 1.0) {
            panActive = false;
        }
    }

    public static void openCreateDialog() {
        if (currentScreen == null) return;
        ensureEditing();
        openEditorScreen(EditorDialog.regionDialog(currentScreen, null, (name, color) -> {
            ensureEditing();
            triggerEdit(RegionEdit.Action.CREATE, name, color, Set.of());
        }));
    }

    public static void openRenameDialog() {
        if (currentScreen == null || selectedRegionId.isEmpty()) return;
        ensureEditing();
        RegionBook.Region target = DATA.book(dimension).region(selectedRegionId).orElse(null);
        if (target == null) return;
        openEditorScreen(EditorDialog.regionDialog(currentScreen, target, (name, color) -> {
            ensureEditing();
            triggerEdit(RegionEdit.Action.RENAME, name, color, Set.of());
        }));
    }

    public static void openCreateOrRenameDialog() {
        if (DrawMode.shiftDown() && !selectedRegionId.isEmpty()) openRenameDialog();
        else openCreateDialog();
    }

    public static void openDeleteDialog() {
        if (currentScreen == null) return;
        ensureEditing();
        DATA.book(dimension).region(selectedRegionId).ifPresent(r -> openEditorScreen(
                EditorDialog.deleteDialog(currentScreen, "删除区域“" + r.name() + "”？", () -> {
                    ensureEditing();
                    triggerEdit(RegionEdit.Action.DELETE_REGION, "", 0, Set.of());
                })
        ));
    }

    private static void openDeleteLayerDialog() {
        if (currentScreen == null) return;
        ensureEditing();
        long count = DATA.book(dimension).regions().stream().filter(r -> r.layer() == currentLayer).count();
        openEditorScreen(EditorDialog.deleteDialog(currentScreen,
                "删除图层 " + currentLayer + " 及其 " + count + " 个区域？", () -> {
                    ensureEditing();
                    triggerEdit(RegionEdit.Action.DELETE_LAYER, "", 0, Set.of());
                }));
    }

    public static void cycleOrAddLayer() {
        ensureEditing();
        if (DrawMode.shiftDown()) {
            triggerEdit(RegionEdit.Action.ADD_LAYER, "", 0, Set.of());
            return;
        }
        List<Integer> layers = DATA.book(dimension).state().layers().stream().sorted().toList();
        if (layers.isEmpty()) return;
        int idx = layers.indexOf(currentLayer);
        currentLayer = layers.get((idx + 1) % layers.size());
        displayLayer = currentLayer;
        syncSelectionState();
        DATA.message("当前图层：层 " + currentLayer);
        rebuildButtons(currentScreen);
    }

    private static void cycleVisibility(Button source) {
        visibility = (visibility + 1) % 3;
        cachedMeshGen = -1;
        boolean editing = currentScreen != null && currentScreen.drawMode().active();
        if (editing) {
            displayLayer = currentLayer;
            rebuildButtons(currentScreen);
            return;
        }
        if (visibility == 1 && !dimension.isEmpty()) {
            List<Integer> layers = DATA.book(dimension).state().layers().stream().sorted().toList();
            if (!layers.isEmpty() && !layers.contains(displayLayer)) {
                displayLayer = layers.get(0);
            }
            rebuildButtons(currentScreen);
            if (source != null && !layers.isEmpty()) {
                popup = new Popup(source.getX() + BUTTON_SIZE + 2, source.getY(),
                        layers.stream().map(i -> "图层 " + i).toList(),
                        idx -> {
                            displayLayer = layers.get(idx);
                            cachedMeshGen = -1;
                            rebuildButtons(currentScreen);
                        });
            }
            return;
        }
        rebuildButtons(currentScreen);
    }

    public static void toggleChunkLoaderMode() {
        chunkLoaderMode = !chunkLoaderMode;
        if (chunkLoaderMode) {
            territoryBrushActive = false;
            territoryEraseMode = false;
        }
        rebuildButtons(currentScreen);
    }

    public static void openAutoSettings() {
        if (currentScreen == null || HerebyNamedClient.AUTOMATIC == null) return;
        if (!dimension.isEmpty() && DATA.editing(dimension)) {
            DATA.exit();
        }
        openEditorScreen(EditorDialog.automaticSettingsScreen(currentScreen, HerebyNamedClient.AUTOMATIC));
    }

    private static void openEditorScreen(Screen dialog) {
        openingEditorDialog = true;
        Minecraft.getInstance().setScreen(dialog);
    }

    private static void clearGesture() {
        dragStart = null;
        dragCurrent = null;
        dragButton = -1;
        gesture = 0;
        floodTriggered = false;
    }

    private static void triggerEdit(RegionEdit.Action action, String name, int color, Set<ChunkCell> cells) {
        triggerEditForRegion(action, selectedRegionId, name, color, cells);
    }

    private static void triggerEditForRegion(RegionEdit.Action action, String targetRegionId, String name, int color, Set<ChunkCell> cells) {
        if (dimension.isEmpty()) return;
        ensureEditing();
        if (!DATA.editing(dimension) || DATA.busy()) {
            queuedEdit = new PendingEdit(dimension, action, currentLayer, targetRegionId, name, color, Set.copyOf(cells));
            return;
        }
        dispatchEdit(dimension, action, currentLayer, targetRegionId, name, color, cells);
    }

    private static void dispatchEdit(String dim, RegionEdit.Action action, int layer, String targetRegionId, String name, int color, Set<ChunkCell> cells) {
        expected = action;
        expectedGeneration = DATA.generation;
        RegionBook book = DATA.book(dim);
        previousLayers = Set.copyOf(book.state().layers());
        Set<String> ids = new HashSet<>();
        for (RegionBook.Region r : book.regions()) ids.add(r.id());
        previousRegionIds = ids;
        DATA.edit(dim, action, layer, targetRegionId, name, color, cells);
    }

    private static List<RegionBook.Region> currentLayerRegions() {
        if (dimension.isEmpty()) return List.of();
        return DATA.book(dimension).regions().stream().filter(r -> r.layer() == currentLayer).toList();
    }

    private static void ensureEditing() {
        if (!dimension.isEmpty() && !DATA.editing(dimension)) {
            DATA.enter(dimension);
        }
    }

    private static void syncSelectionState() {
        if (dimension.isEmpty()) return;
        RegionBook book = DATA.book(dimension);
        if (expected != null && DATA.generation != expectedGeneration) {
            if (expected == RegionEdit.Action.ADD_LAYER) {
                book.state().layers().stream()
                        .filter(l -> !previousLayers.contains(l))
                        .findFirst()
                        .ifPresent(l -> {
                            currentLayer = l;
                            displayLayer = l;
                        });
            } else if (expected == RegionEdit.Action.CREATE) {
                book.regions().stream()
                        .filter(r -> !previousRegionIds.contains(r.id()))
                        .findFirst()
                        .ifPresent(r -> {
                            selectedRegionId = r.id();
                            currentLayer = r.layer();
                            displayLayer = r.layer();
                            territoryBrushActive = true;
                            territoryEraseMode = false;
                            chunkLoaderMode = false;
                        });
            }
            expected = null;
        }
        if (!book.state().layers().contains(currentLayer)) {
            currentLayer = book.state().layers().stream().min(Integer::compareTo).orElse(1);
            displayLayer = currentLayer;
        } else if (!book.state().layers().contains(displayLayer)) {
            displayLayer = currentLayer;
        }
        if (book.region(selectedRegionId).filter(r -> r.layer() == currentLayer).isEmpty()) {
            selectedRegionId = book.regions().stream()
                    .filter(r -> r.layer() == currentLayer)
                    .reduce((a, b) -> b)
                    .map(RegionBook.Region::id)
                    .orElse("");
        }
    }

    public static void onDrawModeToggled(boolean active) {
        onDrawModeToggled(active, false, false);
    }

    public static void onDrawModeToggled(boolean active, boolean areaSelected, boolean eraseSelected) {
        popup = null;
        if (active) {
            ensureEditing();
            territoryBrushActive = areaSelected;
            territoryEraseMode = eraseSelected;
            syncSelectionState();
            rebuildButtons(currentScreen);
        } else {
            territoryBrushActive = false;
            territoryEraseMode = false;
            chunkLoaderMode = false;
            clearGesture();
            selectionJob = null;
            queuedEdit = null;
            if (!dimension.isEmpty() && DATA.editing(dimension)) {
                DATA.exit();
            }
        }
        syncWidgetVisibility();
    }

    public static void onDrawModeClosed() {
        Minecraft mc = Minecraft.getInstance();
        if (openingEditorDialog || (mc != null && mc.screen instanceof EditorDialog)) {
            openingEditorDialog = false;
            return;
        }
        popup = null;
        territoryBrushActive = false;
        territoryEraseMode = false;
        chunkLoaderMode = false;
        clearGesture();
        selectionJob = null;
        queuedEdit = null;
        if (!dimension.isEmpty() && DATA.editing(dimension)) {
            DATA.exit();
        }
    }

    private static void syncWidgetVisibility() {
        boolean drawActive = currentScreen != null && currentScreen.drawMode().active();
        for (Button b : BUTTONS) {
            b.visible = drawActive;
        }
        if (visibilityButton != null) {
            visibilityButton.visible = currentScreen != null && !drawActive;
        }
    }

    public static boolean isOnTerritoryControls(double x, double y) {
        if (currentScreen == null) return false;
        if (popup != null && popup.contains(x, y)) return true;
        if (visibilityButton != null && visibilityButton.visible && isInside(visibilityButton, x, y)) return true;
        if (!currentScreen.drawMode().active()) return false;
        for (Button b : BUTTONS) {
            if (b.visible && isInside(b, x, y)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isTerritoryInteractive() {
        return currentScreen != null && currentScreen.drawMode().active()
                && (territoryBrushActive || territoryEraseMode || chunkLoaderMode);
    }

    public static boolean isSelectionModifierDown() {
        return DrawMode.shiftDown() || Screen.hasControlDown();
    }

    public static boolean shouldPanInDrawMode(boolean interactive, boolean modifierDown, int button) {
        if (!interactive) return true;
        return !modifierDown && (button == GLFW.GLFW_MOUSE_BUTTON_LEFT || button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
    }

    public static int classifyGesture(boolean shiftDown, boolean ctrlDown) {
        return ctrlDown ? 2 : shiftDown ? 1 : 0;
    }

    public static boolean shouldPassMouseToMap(int activeGesture, int button) {
        return activeGesture == 0 && button == GLFW.GLFW_MOUSE_BUTTON_LEFT;
    }

    public static boolean isClickWithinTolerance(double x1, double y1, double x2, double y2) {
        return Math.hypot(x2 - x1, y2 - y1) <= 4.0;
    }

    public static boolean handleMouseClick(MapScreen screen, double x, double y, int button) {
        if (popup != null) {
            popup.click(x, y, button);
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && visibilityButton != null
                && visibilityButton.visible && isInside(visibilityButton, x, y)) {
            if (visibilityButton.active) visibilityButton.onPress();
            return true;
        }
        if (!screen.drawMode().active()) return false;
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            for (Button b : BUTTONS) {
                if (b.visible && isInside(b, x, y)) {
                    if (b.active) b.onPress();
                    return true;
                }
            }
        }
        if (isOverMapChrome(screen, x, y)) return false;
        if (!isTerritoryInteractive() || screen.view() == null) return false;
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) return false;

        ChunkCell cell = pickCell(screen.view(), x, y);
        if (cell == null) return false;

        if (chunkLoaderMode) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null && mc.player.connection != null) {
                    mc.player.connection.sendCommand("claim forceload toggle " + cell.x() + " " + cell.z());
                }
                return true;
            }
            return false;
        }
        if ((territoryBrushActive || territoryEraseMode)
                && (button == GLFW.GLFW_MOUSE_BUTTON_LEFT || button == GLFW.GLFW_MOUSE_BUTTON_RIGHT)) {
            if (selectionJob != null || DATA.busy()) return true;
            ensureEditing();
            syncSelectionState();
            dragStart = cell;
            dragCurrent = cell;
            dragButton = button;
            downX = x;
            downY = y;
            downAt = System.nanoTime();
            floodTriggered = false;
            gesture = classifyGesture(DrawMode.shiftDown(), Screen.hasControlDown());
            return !shouldPassMouseToMap(gesture, button);
        }
        return false;
    }

    public static boolean handleMouseDrag(MapScreen screen, double x, double y, int button) {
        panActive = false;
        if (!isTerritoryInteractive() || dragStart == null || button != dragButton) return false;
        if (screen.view() != null) {
            ChunkCell hovered = pickCell(screen.view(), x, y);
            if (hovered != null) dragCurrent = hovered;
        }
        if (gesture == 0 && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (Screen.hasControlDown() && isClickWithinTolerance(downX, downY, x, y)) {
                gesture = 2;
                return true;
            }
            if (DrawMode.shiftDown()) {
                gesture = 1;
                return true;
            }
            return false;
        }
        return true;
    }

    public static boolean handleMouseRelease(MapScreen screen, double x, double y, int button) {
        if (!isTerritoryInteractive() || dragStart == null || button != dragButton) return false;
        ChunkCell start = dragStart;
        int prevGesture = gesture;
        boolean alreadyFlooded = floodTriggered;
        clearGesture();
        if (!alreadyFlooded && screen.view() != null) {
            ChunkCell end = pickCell(screen.view(), x, y);
            if (end == null) end = start;
            boolean add = !territoryEraseMode && button == GLFW.GLFW_MOUSE_BUTTON_LEFT;
            if (prevGesture == 1) {
                applyRectangleSelection(start, end, add);
            } else if (prevGesture == 0 && isClickWithinTolerance(downX, downY, x, y)) {
                applyCells(Set.of(start), add, false);
            }
        }
        return !shouldPassMouseToMap(prevGesture, button);
    }

    public static boolean handleScreenKeyPress(MapScreen screen, int key) {
        if (popup != null && key == GLFW.GLFW_KEY_ESCAPE) {
            popup = null;
            return true;
        }
        return false;
    }

    public static boolean handleKeyPress(int key, String dim) {
        if (popup != null && key == GLFW.GLFW_KEY_ESCAPE) {
            popup = null;
            return true;
        }
        if (!isTerritoryInteractive()) return false;
        if (key == GLFW.GLFW_KEY_ESCAPE && (selectionJob != null || dragStart != null)) {
            selectionJob = null;
            clearGesture();
            return true;
        }
        if (selectionJob != null || DATA.busy()) return false;
        if (key == GLFW.GLFW_KEY_TAB) {
            cycleRegion();
            return true;
        }
        boolean ctrl = Screen.hasControlDown();
        if (ctrl && key == GLFW.GLFW_KEY_Z) {
            triggerEdit(Screen.hasShiftDown()
                    ? RegionEdit.Action.REDO : RegionEdit.Action.UNDO, "", 0, Set.of());
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_Y) {
            triggerEdit(RegionEdit.Action.REDO, "", 0, Set.of());
            return true;
        }
        return false;
    }

    public static void onMapScreenTick(MapScreen screen) {
        String nextDim = screen.dimension();
        boolean changed = !dimension.equals(nextDim) || cachedMeshGen != DATA.generation;
        if (!dimension.equals(nextDim)) {
            dimension = nextDim;
            queuedEdit = null;
            selectionJob = null;
            clearGesture();
        }
        if (queuedEdit != null && queuedEdit.dimension().equals(dimension)) {
            ensureEditing();
            if (DATA.editing(dimension) && !DATA.busy()) {
                PendingEdit pending = queuedEdit;
                queuedEdit = null;
                dispatchEdit(pending.dimension(), pending.action(), pending.layer(),
                        pending.regionId(), pending.name(), pending.color(), pending.cells());
            }
        }
        if (changed) {
            syncSelectionState();
            rebuildButtons(screen);
            cachedMeshGen = -1;
        }
        if (!isTerritoryInteractive()) {
            selectionJob = null;
            clearGesture();
            return;
        }
        tickBiomeFloodHold(screen);
        tickSelectionJob();
    }

    private static void tickBiomeFloodHold(MapScreen screen) {
        if ((!territoryBrushActive && !territoryEraseMode) || dragStart == null || floodTriggered || selectionJob != null) {
            return;
        }
        if (!Screen.hasControlDown()) return;

        Minecraft mc = Minecraft.getInstance();
        double scale = Math.max(1.0, mc.getWindow().getGuiScale());
        double mx = mc.mouseHandler.xpos() / scale;
        double my = mc.mouseHandler.ypos() / scale;

        if (!isClickWithinTolerance(downX, downY, mx, my)) {
            if (screen.view() != null) {
                ChunkCell moved = pickCell(screen.view(), mx, my);
                if (moved != null) {
                    dragStart = moved;
                    dragCurrent = moved;
                    downX = mx;
                    downY = my;
                    downAt = System.nanoTime();
                }
            }
            return;
        }
        if (gesture == 0) {
            gesture = 2;
            downAt = System.nanoTime();
            return;
        }
        if (gesture == 2 && System.nanoTime() - downAt >= 450_000_000L) {
            floodTriggered = true;
            ChunkCell seed = dragStart;
            boolean add = !territoryEraseMode && dragButton == GLFW.GLFW_MOUSE_BUTTON_LEFT;
            startBiomeFloodJob(seed, add);
        }
    }

    private static void startBiomeFloodJob(ChunkCell seed, boolean add) {
        ensureEditing();
        syncSelectionState();
        String targetRegion = resolveTargetRegion(Set.of(seed), add);
        if (targetRegion.isEmpty()) {
            if (add) {
                DATA.message("请先在上方新增或选择区域");
                openCreateDialog();
            } else {
                DATA.message("当前图层此处没有可擦除的区域");
            }
            return;
        }
        SurfaceSource source = DioramaIntegration.surfaceSource();
        SurfaceSource.Sample seedSample = source.sample(dimension, seed, true);
        if (!seedSample.loading() && seedSample.biome() == null) {
            DATA.message("当前位置没有已记录的群系数据");
            return;
        }
        try {
            selectionJob = new SelectionJob(targetRegion, add, source, dimension, seed, seed, true);
        } catch (IllegalArgumentException ex) {
            DATA.message(ex.getMessage());
        }
    }

    private static void tickSelectionJob() {
        if (selectionJob == null) return;
        try {
            if (selectionJob.advance()) {
                SelectionJob completed = selectionJob;
                selectionJob = null;
                Set<ChunkCell> cells = completed.result();
                if (cells.isEmpty()) {
                    DATA.message("当前位置没有已记录的群系数据");
                    return;
                }
                dispatchSelectionResult(completed.region, cells, completed.add, completed.biomeSelection());
            }
        } catch (IllegalArgumentException ex) {
            selectionJob = null;
            DATA.message(ex.getMessage());
        }
    }

    private static void applyRectangleSelection(ChunkCell a, ChunkCell b, boolean add) {
        int x1 = Math.min(a.x(), b.x()), x2 = Math.max(a.x(), b.x());
        int z1 = Math.min(a.z(), b.z()), z2 = Math.max(a.z(), b.z());
        if (((long) x2 - x1 + 1) * ((long) z2 - z1 + 1) > 65_536) {
            DATA.message("矩形选区过大，单次最多 65536 个区块");
            return;
        }
        Set<ChunkCell> cells = new LinkedHashSet<>();
        for (int x = x1; x <= x2; x++) {
            for (int z = z1; z <= z2; z++) {
                cells.add(new ChunkCell(x, z));
            }
        }
        applyCells(cells, add, false);
    }

    private static String resolveTargetRegion(Set<ChunkCell> cells, boolean add) {
        if (!selectedRegionId.isEmpty()) return selectedRegionId;
        if (!add && !cells.isEmpty()) {
            ChunkCell first = cells.iterator().next();
            return DATA.book(dimension).owner(currentLayer, first).map(RegionBook.Region::id).orElse("");
        }
        return "";
    }

    private static void applyCells(Set<ChunkCell> cells, boolean add, boolean flood) {
        ensureEditing();
        syncSelectionState();
        String targetRegion = resolveTargetRegion(cells, add);
        if (targetRegion.isEmpty()) {
            if (add) {
                openCreateDialog();
            } else {
                DATA.message("当前图层此处没有可擦除的区域");
            }
            return;
        }
        dispatchSelectionResult(targetRegion, cells, add, flood);
    }

    private static void dispatchSelectionResult(String targetRegion, Set<ChunkCell> cells, boolean add, boolean flood) {
        if (add && flood && currentScreen != null) {
            RegionBook.PaintPlan plan = DATA.book(dimension).planPaint(targetRegion, cells);
            if (!plan.conflicts().isEmpty()) {
                openEditorScreen(EditorDialog.overwriteDialog(currentScreen, plan.conflicts().size(), overwrite ->
                        triggerEditForRegion(overwrite ? RegionEdit.Action.ADD : RegionEdit.Action.ADD_PRESERVING,
                                targetRegion, "", 0, cells)));
                return;
            }
        }
        triggerEditForRegion(add ? RegionEdit.Action.ADD : RegionEdit.Action.REMOVE, targetRegion, "", 0, cells);
    }

    private static ChunkCell pickCell(MapViewport.View view, double screenX, double screenY) {
        DioramaSurfaceSource surface = DioramaIntegration.surfaceSource();
        return DioramaProjection.pickChunk(
                screenX, screenY, view,
                (u, v) -> surface.pickSpotFromTileStore(u, v, view.layer()),
                (cx, cz) -> surface.surfaceHeightOrDefault(cx, cz, Integer.MIN_VALUE));
    }

    private static RegionMesh getFilteredMesh(String dim, int dioramaLayer) {
        if (dim == null || dim.isEmpty() || visibility == 2) {
            return new RegionMesh(List.of(), List.of(), List.of());
        }
        RegionBook book = DATA.book(dim);
        int activeLayer = visibility == 1 ? displayLayer : Integer.MIN_VALUE;
        if (dim.equals(cachedMeshDim) && DATA.generation == cachedMeshGen
                && cachedMeshLayer == activeLayer && cachedVisibility == visibility
                && cachedDioramaLayer == dioramaLayer) {
            return cachedMesh;
        }
        List<RegionBook.Region> filtered = new ArrayList<>();
        for (RegionBook.Region r : book.regions()) {
            if (!DioramaProjection.shouldShowRegion(r, dioramaLayer, visibility, displayLayer)) continue;
            filtered.add(r);
        }
        cachedMesh = RegionMesh.build(filtered, null);
        cachedMeshDim = dim;
        cachedMeshGen = DATA.generation;
        cachedMeshLayer = activeLayer;
        cachedVisibility = visibility;
        cachedDioramaLayer = dioramaLayer;
        return cachedMesh;
    }

    public static void onMapScreenRender(MapScreen screen, GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        onMapScreenRenderWorld(screen, graphics, mouseX, mouseY, delta);
        onMapScreenRenderUi(screen, graphics, mouseX, mouseY, delta, drawButtonRef);
    }

    /** Renders region fills, boundaries, and curved serif labels under Diorama's bars/waypoints/menus. */
    public static void onMapScreenRenderWorld(MapScreen screen, GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        MapViewport.View view = screen.view();
        String dim = screen.dimension();
        if (view == null || dim == null || dim.isEmpty()) return;
        graphics.enableScissor(0, MAP_TOP_BAR, screen.width, Math.max(MAP_TOP_BAR, screen.height - MAP_BOTTOM_BAR));
        if (visibility != 2) {
            TILE_OVERLAY.render(graphics, view, dim, visibility, displayLayer, DATA.book(dim), DATA.generation);
        }
        if (view.layer() == TileKey.SURFACE && visibility != 2) {
            RegionMesh mesh = getFilteredMesh(dim, view.layer());
            renderCurvedLabels(graphics, view, mesh);
        }
        if ((territoryBrushActive || territoryEraseMode) && gesture == 1 && dragStart != null && dragCurrent != null) {
            renderRectanglePreview(graphics, view, dragStart, dragCurrent,
                    !territoryEraseMode && dragButton == GLFW.GLFW_MOUSE_BUTTON_LEFT);
        }
        graphics.disableScissor();
    }

    private static void renderRectanglePreview(GuiGraphics graphics, MapViewport.View view, ChunkCell a, ChunkCell b, boolean add) {
        int x1 = Math.min(a.x(), b.x()), x2 = Math.max(a.x(), b.x());
        int z1 = Math.min(a.z(), b.z()), z2 = Math.max(a.z(), b.z());
        int stride = projectionStride(view.zoom());
        int argb = add ? 0x5522CCFF : 0x55FF4444;
        DioramaSurfaceSource surface = DioramaIntegration.surfaceSource();
        java.util.function.IntBinaryOperator heightLookup = (cx, cz) -> surface.surfaceHeightOrDefault(cx, cz, Integer.MIN_VALUE);
        float[] xyz = new float[12 * 128];
        int[] colors = new int[128];
        int quads = 0;
        for (int cx = x1; cx <= x2; cx += stride) {
            int nx = Math.min(x2 + 1, cx + stride);
            for (int cz = z1; cz <= z2; cz += stride) {
                int nz = Math.min(z2 + 1, cz + stride);
                float[] q = DioramaProjection.projectDrapedChunkQuad(cx, cz, nx, nz, heightLookup, view);
                if (!quadOverlapsView(q, view)) continue;
                quads = appendClippedQuad(null, q, argb, xyz, colors, quads);
                if (quads * 12 + 96 >= xyz.length) {
                    xyz = Arrays.copyOf(xyz, xyz.length * 2);
                    colors = Arrays.copyOf(colors, colors.length * 2);
                }
            }
        }
        if (quads > 0) {
            MapCanvas.of(graphics).solids(xyz, colors, quads);
        }
    }

    /** Renders hovered region pill, pencil hint, expanded territory bar, popups, and hover tooltips. */
    public static void onMapScreenRenderUi(MapScreen screen, GuiGraphics graphics, int mouseX, int mouseY, float delta, Button drawButton) {
        drawButtonRef = drawButton != null ? drawButton : drawButtonRef;
        MapViewport.View view = screen.view();
        String dim = screen.dimension();
        if (view == null || dim == null || dim.isEmpty()) return;

        Font font = Minecraft.getInstance().font;
        graphics.pose().pushPose();
        graphics.pose().translate(0f, 0f, 300f);

        if (drawButtonRef != null && drawButtonRef.visible && !screen.drawMode().active()) {
            graphics.fill(drawButtonRef.getX() + 15, drawButtonRef.getY() + 2, drawButtonRef.getX() + 18, drawButtonRef.getY() + 5, 0xFF55FFFF);
        }

        if (!screen.drawMode().active() && !isOverMapChrome(screen, mouseX, mouseY) && view.layer() == TileKey.SURFACE) {
            ChunkCell hover = pickCell(view, mouseX, mouseY);
            if (hover != null) {
                List<String> names = DATA.book(dim).namesAt(hover);
                for (int i = 0; i < names.size(); i++) {
                    String name = font.plainSubstrByWidth(names.get(i), Math.max(40, screen.width - 180));
                    int w = font.width(name);
                    int y = TOP_Y + i * 11;
                    graphics.fill(screen.width / 2 - w / 2 - 4, y - 1, screen.width / 2 + w / 2 + 4, y + 10, 0x99000000);
                    graphics.drawCenteredString(font, name, screen.width / 2, y, 0xFFFFFF);
                }
            }
        }

        syncWidgetVisibility();

        if (!screen.drawMode().active()) {
            if (visibilityButton != null && visibilityButton.visible) {
                visibilityButton.render(graphics, mouseX, mouseY, delta);
                if (popup == null && visibilityButton.isHovered()
                        && visibilityButton instanceof MapTools.HintedWidget hw && hw.showHint()) {
                    MapTools.drawTooltip(graphics, font, hw.hint(), mouseX, mouseY, screen.width, screen.height);
                }
            }
            if (popup != null) {
                popup.render(graphics, mouseX, mouseY);
            }
        } else {
            for (Button btn : BUTTONS) {
                btn.render(graphics, mouseX, mouseY, delta);
            }
            if (chunkLoaderButton != null && chunkLoaderMode) {
                DrawMode.outline(graphics, chunkLoaderButton.getX(), chunkLoaderButton.getY(), BUTTON_SIZE, BUTTON_SIZE, 0xFF55FFFF);
            }
            if (territoryBrushActive || territoryEraseMode || chunkLoaderMode) {
                String banner = chunkLoaderMode
                        ? "§b[常加载模式] 左键区块切换常加载 · 再次点击退出"
                        : territoryEraseMode
                        ? "§c[区域擦除] 左键点选/左键拖动地图 · Shift 框选 · Ctrl 长按移除群系"
                        : "§b[区域涂抹] 左键点选 · 左键拖动地图 · 右键移除 · Shift 框选 · Ctrl 长按选群系";
                graphics.drawCenteredString(font, banner, screen.width / 2, screen.height - 26, 0x55FFFF);
            }
            if (selectionJob != null || DATA.busy()) {
                String status = selectionJob != null
                        ? "正在选择 " + selectionJob.size() + " 个区块 · Esc 取消"
                        : "正在同步…";
                int statusY = (territoryBrushActive || territoryEraseMode || chunkLoaderMode)
                        ? screen.height - 37 : screen.height - 26;
                graphics.drawCenteredString(font, status, screen.width / 2, statusY, 0xFFFFFF);
            }
            if (popup != null) {
                popup.render(graphics, mouseX, mouseY);
            } else {
                for (Button btn : BUTTONS) {
                    if (btn.visible && btn.isHovered() && btn instanceof MapTools.HintedWidget hw && hw.showHint()) {
                        MapTools.drawTooltip(graphics, font, hw.hint(), mouseX, mouseY, screen.width, screen.height);
                        break;
                    }
                }
            }
        }

        graphics.pose().popPose();
    }

    public static void onMinimapRender(GuiGraphics graphics, float partialTick, int shownLayer, int[] bounds) {
        // 小地图不显示命名区域，仅在全屏地图（MapScreen）上渲染区域填充、边界与曲率标签
    }

    private static int projectionStride(double zoom) {
        if (zoom >= 0.12) return 1;
        if (zoom >= 0.06) return 2;
        return 4;
    }

    private static boolean quadOverlapsView(float[] q, MapViewport.View view) {
        float minX = Math.min(Math.min(q[0], q[2]), Math.min(q[4], q[6]));
        float maxX = Math.max(Math.max(q[0], q[2]), Math.max(q[4], q[6]));
        float minY = Math.min(Math.min(q[1], q[3]), Math.min(q[5], q[7]));
        float maxY = Math.max(Math.max(q[1], q[3]), Math.max(q[5], q[7]));
        return maxX >= view.x() && minX <= view.x() + view.width()
                && maxY >= view.y() && minY <= view.y() + view.height();
    }

    private static void renderRegionShapes(GuiGraphics graphics, MapViewport.View view, RegionMesh mesh) {
        if (mesh.fills().isEmpty() && mesh.edges().isEmpty()) return;
        Circle circle = view.round() ? Circle.in(view) : null;
        DioramaSurfaceSource surface = DioramaIntegration.surfaceSource();
        java.util.function.IntBinaryOperator heightLookup = (cx, cz) -> surface.surfaceHeightOrDefault(cx, cz, Integer.MIN_VALUE);
        boolean useElevation = view.layer() == TileKey.SURFACE;
        int stride = projectionStride(view.zoom());
        float borderHalfPx = (float) Math.max(1.25, Math.min(3.0, 1.25 * view.zoom()));
        float[] xyz = new float[12 * 256];
        int[] colors = new int[256];
        int quads = 0;

        for (RegionMesh.Fill fill : mesh.fills()) {
            int argb = 0x44000000 | (fill.color() & 0xFFFFFF);
            if (!useElevation) {
                float[] q = DioramaProjection.projectWorldRectQuad(
                        fill.x1() * 16.0, fill.z1() * 16.0, fill.x2() * 16.0, fill.z2() * 16.0, view.layer(), view);
                if (!quadOverlapsView(q, view)) continue;
                quads = appendClippedQuad(circle, q, argb, xyz, colors, quads);
                if (quads * 12 + 96 >= xyz.length) {
                    xyz = Arrays.copyOf(xyz, xyz.length * 2);
                    colors = Arrays.copyOf(colors, colors.length * 2);
                }
                continue;
            }
            // 按共享网格角点高度投影，使相邻区块无缝贴合山体曲面而不出现区块台阶断层
            for (int cx = fill.x1(); cx < fill.x2(); cx += stride) {
                int nx = Math.min(fill.x2(), cx + stride);
                for (int cz = fill.z1(); cz < fill.z2(); cz += stride) {
                    int nz = Math.min(fill.z2(), cz + stride);
                    float[] q = DioramaProjection.projectDrapedChunkQuad(cx, cz, nx, nz, heightLookup, view);
                    if (!quadOverlapsView(q, view)) continue;
                    quads = appendClippedQuad(circle, q, argb, xyz, colors, quads);
                    if (quads * 12 + 96 >= xyz.length) {
                        xyz = Arrays.copyOf(xyz, xyz.length * 2);
                        colors = Arrays.copyOf(colors, colors.length * 2);
                    }
                }
            }
        }
        for (RegionMesh.Edge edge : mesh.edges()) {
            int argb = 0xEE000000 | (edge.color() & 0xFFFFFF);
            if (!useElevation) {
                double[] bounds = expandEdgeBounds(edge, view.zoom());
                float[] q = DioramaProjection.projectWorldRectQuad(bounds[0], bounds[1], bounds[2], bounds[3], view.layer(), view);
                if (!quadOverlapsView(q, view)) continue;
                quads = appendClippedQuad(circle, q, argb, xyz, colors, quads);
                if (quads * 12 + 96 >= xyz.length) {
                    xyz = Arrays.copyOf(xyz, xyz.length * 2);
                    colors = Arrays.copyOf(colors, colors.length * 2);
                }
                continue;
            }
            if (edge.x1() == edge.x2()) {
                int x = edge.x1();
                for (int cz = edge.z1(); cz < edge.z2(); cz += stride) {
                    int nz = Math.min(edge.z2(), cz + stride);
                    float[] q = DioramaProjection.projectBorderRibbon(x, cz, x, nz, borderHalfPx, heightLookup, view);
                    if (q == null || !quadOverlapsView(q, view)) continue;
                    quads = appendClippedQuad(circle, q, argb, xyz, colors, quads);
                    if (quads * 12 + 96 >= xyz.length) {
                        xyz = Arrays.copyOf(xyz, xyz.length * 2);
                        colors = Arrays.copyOf(colors, colors.length * 2);
                    }
                }
            } else {
                int z = edge.z1();
                for (int cx = edge.x1(); cx < edge.x2(); cx += stride) {
                    int nx = Math.min(edge.x2(), cx + stride);
                    float[] q = DioramaProjection.projectBorderRibbon(cx, z, nx, z, borderHalfPx, heightLookup, view);
                    if (q == null || !quadOverlapsView(q, view)) continue;
                    quads = appendClippedQuad(circle, q, argb, xyz, colors, quads);
                    if (quads * 12 + 96 >= xyz.length) {
                        xyz = Arrays.copyOf(xyz, xyz.length * 2);
                        colors = Arrays.copyOf(colors, colors.length * 2);
                    }
                }
            }
        }
        if (quads > 0) {
            MapCanvas.of(graphics).solids(xyz, colors, quads);
        }
    }

    /** Expands a chunk boundary edge to 2.5x base outline width (minimum 2.5px at overview zoom, centered with mitered corners). */
    public static double[] expandEdgeBounds(RegionMesh.Edge edge, double zoom) {
        double half = Math.min(6.0, Math.max(1.25, 1.25 / Math.max(0.05, zoom)));
        double x0 = edge.x1() * 16.0, z0 = edge.z1() * 16.0;
        double x1 = edge.x2() * 16.0, z1 = edge.z2() * 16.0;
        if (x0 == x1) {
            return new double[]{x0 - half, z0 - half, x0 + half, z1 + half};
        }
        if (z0 == z1) {
            return new double[]{x0 - half, z0 - half, x1 + half, z0 + half};
        }
        return new double[]{x0 - half, z0 - half, x1 + half, z1 + half};
    }

    private static int appendClippedQuad(Circle circle, float[] quad, int argb, float[] xyz, int[] colors, int quads) {
        float[] corners = circle != null ? circle.clip(quad, 4) : quad;
        if (corners == null) return quads;
        for (int i = 0; i + 8 <= corners.length && (quads + 1) * 12 <= xyz.length; i += 8) {
            int base = quads * 12;
            for (int c = 0; c < 4; c++) {
                xyz[base + c * 3] = corners[i + c * 2];
                xyz[base + c * 3 + 1] = corners[i + c * 2 + 1];
                xyz[base + c * 3 + 2] = 0f;
            }
            colors[quads++] = argb;
        }
        return quads;
    }

    /**
     * 按屏幕像素与真实 pixelsPerChunk 量纲排布曲率标签：
     * curvature 来自 RegionMesh（单位 1/区块），换算到屏幕像素曲率需除以 pixelsPerChunk，
     * 使弧度与 0.4.0 Xaero 端完全一致，同时维持相邻字形防重叠约束。
     */
    public static List<PlacedGlyph> layoutScreenGlyphs(
            String name, int[] charWidths, float anchorSx, float anchorSy,
            float screenAngle, float textScale, double regionScreenSpan, double pixelsPerChunk, float curvature) {
        int n = name.length();
        if (n == 0 || textScale <= 0f) return List.of();
        while (screenAngle > (float) (Math.PI / 2.0)) screenAngle -= (float) Math.PI;
        while (screenAngle < (float) (-Math.PI / 2.0)) screenAngle += (float) Math.PI;

        int totalWidth = 0;
        for (int i = 0; i < n; i++) totalWidth += charWidths[i];
        float spacingFactor = (float) Math.max(1.25, Math.min(2.40,
                (regionScreenSpan * 0.65) / Math.max(1.0, totalWidth * textScale)));

        double[] sPos = new double[n];
        if (n > 1) {
            double cur = 0.0;
            double[] rel = new double[n];
            for (int i = 0; i < n - 1; i++) {
                cur += (charWidths[i] + charWidths[i + 1]) * 0.5 * textScale * spacingFactor;
                rel[i + 1] = cur;
            }
            double half = cur * 0.5;
            for (int i = 0; i < n; i++) sPos[i] = rel[i] - half;
        }

        double cos = Math.cos(screenAngle);
        double sin = Math.sin(screenAngle);
        double maxArcPx = Math.max(1.0, totalWidth * textScale * spacingFactor * 0.5);
        double screenCurv = curvature / Math.max(1.0, pixelsPerChunk);
        double normCurv = Math.max(-0.35 / maxArcPx, Math.min(0.35 / maxArcPx, screenCurv));

        List<PlacedGlyph> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double s = sPos[i];
            double p = normCurv * s * s;
            float gx = (float) (anchorSx + (s * cos - p * sin));
            float gy = (float) (anchorSy + (s * sin + p * cos));
            float localAngle = (float) (screenAngle + Math.atan(2.0 * normCurv * s));
            out.add(new PlacedGlyph(name.charAt(i), gx, gy, localAngle, charWidths[i]));
        }
        return out;
    }

    private static void renderCurvedLabels(GuiGraphics graphics, MapViewport.View view, RegionMesh mesh) {
        if (mesh.labels().isEmpty()) return;
        Font font = Minecraft.getInstance().font;
        ResourceLocation fontLoc = ResourceLocation.tryParse("hereby_named:map_font");
        float baseOpacity = 0.80f;
        if (HerebyNamedClient.AUTOMATIC != null && HerebyNamedClient.AUTOMATIC.config() != null) {
            String custom = HerebyNamedClient.AUTOMATIC.config().mapFont;
            if (custom != null && !custom.isBlank()) {
                ResourceLocation parsed = ResourceLocation.tryParse(custom);
                if (parsed != null) fontLoc = parsed;
            }
            baseOpacity = Math.max(0, Math.min(100, HerebyNamedClient.AUTOMATIC.config().mapFontOpacityPercent)) / 100.0f;
        }
        Style fontStyle = Style.EMPTY.withFont(fontLoc);
        double pixelsPerChunk = view.zoom() * 16.0;

        for (RegionMesh.Label label : mesh.labels()) {
            String name = label.name();
            if (name == null || name.isEmpty()) continue;
            int n = name.length();
            int[] charWidths = new int[n];
            int totalWidth = 0;
            for (int i = 0; i < n; i++) {
                charWidths[i] = font.width(FormattedCharSequence.forward(String.valueOf(name.charAt(i)), fontStyle));
                totalWidth += charWidths[i];
            }
            float textScale = label.textScale((int) Math.ceil(totalWidth * 1.35f), pixelsPerChunk, view.width());
            if (textScale < 0.45f) continue;

            double ax = label.x() * 16.0;
            double az = label.z() * 16.0;
            int labelY = DioramaIntegration.surfaceSource().surfaceHeightOrDefault(
                    (int) Math.floor(label.x()), (int) Math.floor(label.z()), 64);
            float anchorSx = view.screenX(Projection.u(ax, az), Projection.v(ax, labelY, az));
            float anchorSy = view.screenY(Projection.u(ax, az), Projection.v(ax, labelY, az));
            if (anchorSx < view.x() - 240 || anchorSx > view.x() + view.width() + 240
                    || anchorSy < view.y() - 240 || anchorSy > view.y() + view.height() + 240) {
                continue;
            }

            double tx = ax + Math.cos(label.angleRad()) * 16.0;
            double tz = az + Math.sin(label.angleRad()) * 16.0;
            float tipSx = view.screenX(Projection.u(tx, tz), Projection.v(tx, labelY, tz));
            float tipSy = view.screenY(Projection.u(tx, tz), Projection.v(tx, labelY, tz));
            float vx = tipSx - anchorSx;
            float vy = tipSy - anchorSy;
            float screenAngle = Math.hypot(vx, vy) < 1e-3 ? 0f : (float) Math.atan2(vy, vx);

            float alpha = (textScale < 0.70f ? (textScale - 0.45f) / 0.25f : 1.0f) * baseOpacity;
            int fgColor = ((int) (0xFF * alpha) << 24) | 0xFFFBF0;

            List<PlacedGlyph> glyphs = layoutScreenGlyphs(name, charWidths, anchorSx, anchorSy,
                    screenAngle, textScale, label.span() * pixelsPerChunk, pixelsPerChunk, label.curvature());
            for (PlacedGlyph g : glyphs) {
                if (g.screenX() < view.x() - 40 || g.screenX() > view.x() + view.width() + 40
                        || g.screenY() < view.y() - 40 || g.screenY() > view.y() + view.height() + 40) {
                    continue;
                }
                FormattedCharSequence seq = FormattedCharSequence.forward(String.valueOf(g.ch()), fontStyle);
                graphics.pose().pushPose();
                graphics.pose().translate(g.screenX(), g.screenY(), 0f);
                if (Math.abs(g.angleRad()) > 0.001f) {
                    graphics.pose().mulPose(Axis.ZP.rotation(g.angleRad()));
                }
                graphics.pose().scale(textScale, textScale, 1.0f);
                graphics.drawString(font, seq, -g.charWidth() / 2, -4, fgColor, false);
                graphics.pose().popPose();
            }
        }
    }

    private static boolean isOverMapChrome(MapScreen screen, double x, double y) {
        if (y < MAP_TOP_BAR || y >= screen.height - MAP_BOTTOM_BAR) return true;
        if (screen.drawMode().onControls(x, y)) return true;
        if (visibilityButton != null && visibilityButton.visible && isInside(visibilityButton, x, y)) return true;
        if (drawButtonRef != null && drawButtonRef.visible && isInside(drawButtonRef, x, y)) return true;
        return screen.children().stream().anyMatch(c -> c instanceof net.minecraft.client.gui.components.AbstractWidget w
                && w.visible && isInside(w, x, y));
    }

    private static boolean isInside(net.minecraft.client.gui.components.AbstractWidget w, double x, double y) {
        return x >= w.getX() && x < w.getX() + w.getWidth() && y >= w.getY() && y < w.getY() + w.getHeight();
    }

    private static final class Popup {
        final int x, y, rows, width;
        final List<String> names;
        final IntConsumer selected;
        int offset;

        Popup(int x, int y, List<String> names, IntConsumer selected) {
            Font font = Minecraft.getInstance().font;
            int screenW = currentScreen == null ? 400 : currentScreen.width;
            int screenH = currentScreen == null ? 300 : currentScreen.height;
            this.width = Math.min(Math.max(96, names.stream().mapToInt(font::width).max().orElse(60) + 16), Math.min(180, screenW - 28));
            this.x = Math.min(x, Math.max(BAR_LEFT_X, screenW - this.width - 4));
            this.y = y;
            this.names = names;
            this.selected = selected;
            this.rows = Math.max(1, Math.min(names.size(), Math.min(9, (screenH - y - 34) / 16)));
        }

        boolean contains(double mx, double my) {
            int totalH = rows * 16 + (names.size() > rows ? 16 : 0);
            return mx >= x && mx < x + width && my >= y && my < y + totalH;
        }

        void click(double mx, double my, int button) {
            Popup current = this;
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && mx >= x && mx < x + width && my >= y && my < y + rows * 16) {
                int index = offset + (int) (my - y) / 16;
                if (index < names.size()) {
                    popup = null;
                    selected.accept(index);
                    return;
                }
            }
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && mx >= x && mx < x + width && my >= y + rows * 16 && my < y + rows * 16 + 16 && names.size() > rows) {
                offset = Math.floorMod(offset + rows, names.size());
                return;
            }
            if (popup == current) popup = null;
        }

        void render(GuiGraphics context, int mx, int my) {
            Font font = Minecraft.getInstance().font;
            context.fill(x - 1, y - 1, x + width + 1, y + rows * 16 + (names.size() > rows ? 17 : 1), 0xCC000000);
            for (int i = 0; i < rows && i + offset < names.size(); i++) {
                boolean hover = mx >= x && mx < x + width && my >= y + i * 16 && my < y + (i + 1) * 16;
                context.fill(x, y + i * 16, x + width, y + (i + 1) * 16, hover ? 0x66555555 : 0x66000000);
                context.drawString(font, font.plainSubstrByWidth(names.get(i + offset), width - 8), x + 4, y + i * 16 + 4, 0xFFFFFF);
            }
            if (names.size() > rows) {
                context.drawString(font, "下一页 ▾", x + 4, y + rows * 16 + 4, 0xFFFFFF);
            }
        }
    }

    private DioramaTerritoryController() {}
}
