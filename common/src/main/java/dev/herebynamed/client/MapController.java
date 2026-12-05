package dev.herebynamed.client;

import dev.herebynamed.domain.*;
import dev.herebynamed.mixin.GuiMapAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;
import xaero.map.gui.GuiMap;
import java.util.*;
import java.util.function.IntConsumer;

public final class MapController {
    private final GuiMap map;
    private final GuiMapAccessor view;
    private final Minecraft client = Minecraft.getInstance();
    private final ClientRegions data = HerebyNamedClient.REGIONS;
    private final SurfaceSource surfaceSource;
    private final List<Button> controls = new ArrayList<>();
    private final Map<Integer,String> remembered = new HashMap<>();
    private final RegionOverlay overlay;
    private String dimension = "", selected = "";
    private int layer = 1, visibility, displayLayer = 1;
    private boolean chunkLoaderMode;
    private long generation = -1;
    private SelectionJob job;
    private int pressed = -1, gesture;
    private double downX, downY;
    private ChunkCell start;
    private long downAt;
    private boolean triggered;
    private Popup popup;
    private RegionEdit.Action expected;
    private Set<String> previousRegionIds = Set.of();
    private Set<Integer> previousLayers = Set.of();
    private long expectedGeneration;
    private static final long PAN_DURATION_NANOS = 350_000_000L;
    private boolean panActive;
    private double panStartX, panStartZ, panTargetX, panTargetZ, panLastX, panLastZ;
    private long panStartNanos;

    public MapController(GuiMap map) { this.map = map; this.view = (GuiMapAccessor)map; surfaceSource = XaeroIntegration.surfaceSource(map.getMapProcessor()); overlay=new RegionOverlay(surfaceSource); }
    public GuiMap screen() { return map; }
    public void close() { job = null; pressed = -1; controls.clear(); data.exit(); }
    private String dimension() {
        var current = map.getMapProcessor().getMapWorld().getCurrentDimension();
        return current == null ? "" : current.getDimId().location().toString();
    }
    private RegionBook book() { return data.book(dimension); }
    private boolean editing() { return data.editing(dimension); }

    public void build() {
        controls.clear(); popup = null;
        String next = dimension();
        if (!dimension.equals(next)) {
            if (!dimension.isEmpty()) data.exit();
            dimension = next; remembered.clear(); selected = ""; layer = displayLayer = 1; job = null; pressed = -1;
        }
        if (dimension.isEmpty()) return;
        RegionBook book = book();
        if (expected != null && data.generation != expectedGeneration) {
            if (expected == RegionEdit.Action.ADD_LAYER) book.state().layers().stream().filter(i -> !previousLayers.contains(i)).findFirst().ifPresent(i -> layer=i);
            if (expected == RegionEdit.Action.CREATE) book.regions().stream().filter(r -> !previousRegionIds.contains(r.id())).findFirst().ifPresent(r -> { selected=r.id(); layer=r.layer(); });
            expected=null;
        }
        if (!book.state().layers().contains(layer)) layer = book.state().layers().stream().min(Integer::compareTo).orElse(0);
        if (!book.state().layers().contains(displayLayer)) displayLayer = layer;
        if (book.region(selected).filter(r -> r.layer() == layer).isEmpty()) {
            selected = book.regions().stream().filter(r -> r.layer() == layer).reduce((a,b) -> b).map(RegionBook.Region::id).orElse("");
        }
        icon(0,40,visibilityIcon(),visibilityText(),b -> cycleVisibility());
        icon(0,60,0,editing() ? "退出区域编辑模式" : "切换区域编辑模式", b -> {
            if (editing()) { job = null; pressed = -1; chunkLoaderMode = false; data.exit(); } else data.enter(dimension);
            build();
        });
        if(HerebyNamedClient.AUTOMATIC!=null) icon(0,80,11,"自动创建区域设置",b -> client.setScreen(new AutomaticSettingsScreen(map,HerebyNamedClient.AUTOMATIC)));
        if (editing()) {
            int[] cursor = {Math.max(24,(map.width-320)/2), 48};
            RegionBook.Region current = book.region(selected).orElse(null);
            select(cursor, current == null ? "新增选区…" : current.name(), 96,
                    "区域选择 · Tab 切换"+(current == null ? "" : " · "+current.name()), current == null ? 0x888888 : current.color(), b -> {
                List<RegionBook.Region> regions = currentRegions();
                openPopup(b, regions.stream().map(RegionBook.Region::name).toList(), i -> { selected = regions.get(i).id(); remembered.put(layer,selected); build(); });
            });
            tool(cursor,5,"新增选区",b -> client.setScreen(new RegionDialog(map,null,(name,color) -> edit(RegionEdit.Action.CREATE,name,color,Set.of()))));
            tool(cursor,6,"修改区域名称与颜色",b -> book.region(selected).ifPresent(r -> client.setScreen(new RegionDialog(map,r,(name,color) -> edit(RegionEdit.Action.RENAME,name,color,Set.of()))))).active=current!=null;
            tool(cursor,7,"删除选区",b -> book.region(selected).ifPresent(r -> client.setScreen(new DeleteDialog(map,"删除区域“"+r.name()+"”？",() -> edit(RegionEdit.Action.DELETE_REGION,"",0,Set.of()))))).active=current!=null;
            cursor[0]+=6;
            select(cursor,"层 "+layer,44,"图层选择 · 当前图层 "+layer,0xaaaaaa,b -> chooseLayer(b,false));
            tool(cursor,8,"新增图层",b -> edit(RegionEdit.Action.ADD_LAYER,"",0,Set.of()));
            tool(cursor,9,"删除当前图层及其区域",b -> {
                long count = book.regions().stream().filter(r -> r.layer() == layer).count();
                client.setScreen(new DeleteDialog(map,"删除图层 "+layer+" 及其 "+count+" 个区域？",() -> edit(RegionEdit.Action.DELETE_LAYER,"",0,Set.of())));
            });
            tool(cursor,visibilityIcon(),visibilityText(),b -> cycleVisibility());
            tool(cursor, chunkLoaderMode ? 0 : 3, chunkLoaderMode ? "常加载模式已激活 (点击任意区块切换常加载；再次点击退出)" : "设置为常加载区块 (点击后点击任意区块切换常加载)", b -> {
                chunkLoaderMode = !chunkLoaderMode;
                build();
            });
            tool(cursor,10,"左键单击选择；左键拖动地图；右键移除；Shift 拖动矩形；Ctrl 原地长按选择连续群系；Tab 切换区域；Ctrl+Z 撤销；Ctrl+Y 重做；Esc 取消选择",b -> {});
        }
        generation = data.generation; rebuildOverlay();
    }
    private String visibilityText() { return switch (visibility) { case 1 -> "显示此图层 · "+(editing()?layer:displayLayer); case 2 -> "不显示所有"; default -> "显示所有图层"; }; }
    private void cycleVisibility() {
        visibility = (visibility+1)%3;
        if (visibility == 1 && !editing()) {
            List<Integer> layers = book().state().layers().stream().sorted().toList();
            popup = new Popup(22,40,layers.stream().map(i -> "图层 "+i).toList(),i -> { displayLayer = layers.get(i); build(); });
            rebuildOverlay();
        } else build();
    }
    private void chooseLayer(Button button, boolean displayOnly) {
        List<Integer> layers = book().state().layers().stream().sorted().toList();
        openPopup(button,layers.stream().map(i -> "图层 "+i).toList(),i -> {
            if (displayOnly) displayLayer = layers.get(i);
            else { remembered.put(layer,selected); layer = layers.get(i); selected = remembered.getOrDefault(layer,""); }
            build();
        });
    }
    private void openPopup(Button source, List<String> names, IntConsumer select) {
        if (names.isEmpty()) { data.message("此图层尚无区域，请先新建"); return; }
        popup = new Popup(source.getX(),source.getY()+21,names,select);
    }
    private int visibilityIcon() { return 2+visibility; }
    private void place(int[] cursor,int width) {
        if(cursor[0]+width>map.width-24 && cursor[0]>24) { cursor[0]=24; cursor[1]+=22; }
    }
    private Button tool(int[] cursor,int icon,String hint,Button.OnPress action) {
        place(cursor,20);
        Button button=icon(cursor[0],cursor[1],icon,hint,action); cursor[0]+=21; return button;
    }
    private void select(int[] cursor,String value,int width,String hint,int color,Button.OnPress action) {
        place(cursor,width);
        add(MapTools.selector(cursor[0],cursor[1],width,value,hint,color,() -> popup==null,action)); cursor[0]+=width+3;
    }
    private Button icon(int x,int y,int icon,String hint,Button.OnPress action) {
        Button button=MapTools.icon(x,y,icon,hint,() -> popup==null,action); add(button); return button;
    }
    private void add(Button button) { controls.add(button); }
    private List<RegionBook.Region> currentRegions() { return book().regions().stream().filter(r -> r.layer()==layer).toList(); }
    private void edit(RegionEdit.Action action, String name, int color, Set<ChunkCell> cells) {
        if (job != null || data.busy()) return;
        expected=action; expectedGeneration=data.generation;
        previousLayers=book().state().layers();
        previousRegionIds=new HashSet<>(); for(var r:book().regions()) previousRegionIds.add(r.id());
        data.edit(dimension,action,layer,selected,name,color,cells);
    }
    private ChunkCell cellAt(double x, double y) {
        if (x < -10000 || x > 10000 || y < -10000 || y > 10000) return null;
        double guiScale = client.getWindow().getGuiScale(), scale = Math.max(0.000001, view.hereby$scale());
        double dx = (x * guiScale - client.getWindow().getWidth() / 2.0) / scale;
        double dz = (y * guiScale - client.getWindow().getHeight() / 2.0) / scale;
        if (Double.isNaN(dx) || Double.isNaN(dz) || Math.abs(dx) > 1e8 || Math.abs(dz) > 1e8) return null;
        long bx = (long) Math.floor(view.hereby$cameraX() + dx);
        long bz = (long) Math.floor(view.hereby$cameraZ() + dz);
        long cx = bx >> 4, cz = bz >> 4;
        if (Math.abs(cx) > ChunkCell.MAX_COORDINATE || Math.abs(cz) > ChunkCell.MAX_COORDINATE) return null;
        return new ChunkCell((int) cx, (int) cz);
    }
    private boolean onControl(double x,double y) {
        return map.getChildAt(x,y).filter(w -> w instanceof AbstractWidget aw && aw.visible).isPresent();
    }
    public boolean mouseDown(double x,double y,int button) {
        panActive = false;
        if (popup != null) { popup.click(x,y,button); return false; }
        for (Button control : controls) {
            if (control.mouseClicked(x,y,button)) return false;
        }
        if (chunkLoaderMode && button == 0 && !onControl(x, y)) {
            ChunkCell target = cellAt(x, y);
            if (target != null && client.getConnection() != null) {
                client.getConnection().sendCommand("claim forceload toggle " + target.x() + " " + target.z());
            }
            return false;
        }
        if (!editing() || onControl(x,y) || button>1) return true;
        if (job != null || data.busy()) return false;
        if (selected.isEmpty()) {
            if (button == 0 && !Screen.hasShiftDown() && !Screen.hasControlDown()) return true;
            data.message("请先新增选区"); return false;
        }
        start = cellAt(x, y);
        if (start == null) return true;
        pressed=button; downX=x; downY=y; downAt=System.nanoTime(); triggered=false;
        gesture = Screen.hasControlDown()?2:Screen.hasShiftDown()?1:0;
        return gesture==0 && button==0;
    }
    public boolean mouseUp(double x,double y,int button) {
        if (pressed != button) return true;
        int previousGesture=gesture; pressed=-1;
        if (editing() && !triggered && start != null) {
            ChunkCell to = cellAt(x, y);
            if (to != null) {
                if (previousGesture==1) begin(start,to,false,button==0);
                else if (previousGesture==0 && Math.hypot(x-downX,y-downY)<=4) begin(start,start,false,button==0);
            }
        }
        return previousGesture==0 && button==0;
    }
    public boolean key(int key,int modifiers) {
        if (popup!=null && key==GLFW.GLFW_KEY_ESCAPE) { popup=null; return false; }
        if (!editing()) return true;
        if (key==GLFW.GLFW_KEY_ESCAPE && (job!=null || pressed>=0)) { job=null; pressed=-1; return false; }
        if (job!=null || data.busy()) return key==GLFW.GLFW_KEY_ESCAPE;
        if (key==GLFW.GLFW_KEY_TAB) {
            List<RegionBook.Region> regions=currentRegions();
            if (!regions.isEmpty()) {
                int index=0; for(int i=0;i<regions.size();i++) if(regions.get(i).id().equals(selected)) index=i;
                RegionBook.Region next=regions.get(Math.floorMod(index+(Screen.hasShiftDown()?-1:1),regions.size()));
                selected=next.id();
                remembered.put(layer,selected); build();
                panToRegionIfOffscreen(next);
            }
            return false;
        }
        if ((modifiers & GLFW.GLFW_MOD_CONTROL)!=0 && (key==GLFW.GLFW_KEY_Z || key==GLFW.GLFW_KEY_Y)) {
            edit(key==GLFW.GLFW_KEY_Y || (modifiers & GLFW.GLFW_MOD_SHIFT)!=0 ? RegionEdit.Action.REDO:RegionEdit.Action.UNDO,"",0,Set.of()); return false;
        }
        return true;
    }
    private void begin(ChunkCell from,ChunkCell to,boolean flood,boolean add) {
        try { job=new SelectionJob(selected,add,surfaceSource,dimension,from,to,flood); }
        catch (IllegalArgumentException ex) { data.message(ex.getMessage()); }
    }
    public void tick() {
        data.busy();
        if (!dimension.equals(dimension()) || generation!=data.generation) build();
        if(visibility!=2) overlay.tick();
        if (!editing()) { job=null; pressed=-1; return; }
        if (pressed>=0 && gesture==2 && !triggered && System.nanoTime()-downAt>=500_000_000L) {
            double x=client.mouseHandler.xpos()/client.getWindow().getGuiScale(), y=client.mouseHandler.ypos()/client.getWindow().getGuiScale();
            if (Math.hypot(x-downX,y-downY)<=4) { triggered=true; begin(start,start,true,pressed==0); }
            else {
                ChunkCell c = cellAt(x, y);
                if (c != null) { downAt=System.nanoTime(); downX=x; downY=y; start=c; }
            }
        }
        if (job!=null) try {
            if (job.advance()) {
                SelectionJob completed=job; job=null;
                completeSelection(completed);
            }
        } catch (IllegalArgumentException ex) { job=null; data.message(ex.getMessage()); }
    }
    private void completeSelection(SelectionJob completed) {
        pressed=-1;
        Set<ChunkCell> cells=completed.result();
        if(completed.add && completed.biomeSelection()) {
            RegionBook.PaintPlan plan=book().planPaint(completed.region,cells);
            if(!plan.conflicts().isEmpty()) {
                String targetDimension=dimension;
                int targetLayer=layer; long version=data.generation;
                client.setScreen(new OverwriteDialog(map,plan.conflicts().size(),overwrite -> {
                    if(!dimension.equals(targetDimension) || !data.editing(targetDimension) || data.generation!=version) {
                        data.message("区域数据或编辑权已变化，请重新选择"); return;
                    }
                    data.edit(targetDimension,overwrite?RegionEdit.Action.ADD:RegionEdit.Action.ADD_PRESERVING,targetLayer,completed.region,"",0,cells);
                }));
                return;
            }
        }
        data.edit(dimension,completed.add?RegionEdit.Action.ADD:RegionEdit.Action.REMOVE,layer,completed.region,"",0,cells);
    }
    private void rebuildOverlay() {
        if (visibility==2 || dimension.isEmpty()) return;
        Integer shown=visibility==1?(editing()?layer:displayLayer):null;
        overlay.update(dimension,book().regions(),shown);
    }
    private static final java.lang.invoke.MethodHandle HIDDEN_UI_GETTER = findHiddenUiGetter();
    private static java.lang.invoke.MethodHandle findHiddenUiGetter() {
        try {
            var field = GuiMap.class.getField("hiddenUI");
            return java.lang.invoke.MethodHandles.publicLookup().unreflectGetter(field);
        } catch (Throwable ignored) {
            return null;
        }
    }
    private static boolean isHiddenUi() {
        if (HIDDEN_UI_GETTER != null) {
            try { return (boolean) HIDDEN_UI_GETTER.invokeExact(); }
            catch (Throwable ignored) {}
        }
        return false;
    }

    private void panToRegionIfOffscreen(RegionBook.Region region) {
        if (region == null || region.cells().isEmpty() || view.hereby$scale() <= 0) return;
        double scale = view.hereby$scale() / client.getWindow().getGuiScale();
        for (ChunkCell cell : region.cells()) {
            int x1 = screenX(cell.x(), scale), z1 = screenZ(cell.z(), scale);
            int x2 = screenX(cell.x() + 1, scale), z2 = screenZ(cell.z() + 1, scale);
            if (x2 >= 0 && x1 <= map.width && z2 >= 0 && z1 <= map.height) return;
        }
        long sumX = 0, sumZ = 0;
        int count = region.cells().size();
        for (ChunkCell cell : region.cells()) { sumX += cell.x(); sumZ += cell.z(); }
        double meanX = (double) sumX / count, meanZ = (double) sumZ / count;
        double bestDist = Double.POSITIVE_INFINITY, anchorX = meanX + 0.5, anchorZ = meanZ + 0.5;
        for (ChunkCell cell : region.cells()) {
            double dx = cell.x() - meanX, dz = cell.z() - meanZ, d = dx * dx + dz * dz;
            if (d < bestDist) { bestDist = d; anchorX = cell.x() + 0.5; anchorZ = cell.z() + 0.5; }
        }
        panStartX = view.hereby$cameraX();
        panStartZ = view.hereby$cameraZ();
        panTargetX = anchorX * 16.0;
        panTargetZ = anchorZ * 16.0;
        panLastX = panStartX;
        panLastZ = panStartZ;
        panStartNanos = System.nanoTime();
        panActive = true;
    }

    private void tickCameraPan() {
        if (!panActive) return;
        if (Math.abs(view.hereby$cameraX() - panLastX) > 1e-3 || Math.abs(view.hereby$cameraZ() - panLastZ) > 1e-3) {
            panActive = false;
            return;
        }
        double t = Math.min(1.0, (System.nanoTime() - panStartNanos) / (double) PAN_DURATION_NANOS);
        double eased = 1.0 - Math.pow(1.0 - t, 3.0);
        double nextX = panStartX + (panTargetX - panStartX) * eased;
        double nextZ = panStartZ + (panTargetZ - panStartZ) * eased;
        view.hereby$setCameraX(nextX);
        view.hereby$setCameraZ(nextZ);
        panLastX = nextX;
        panLastZ = nextZ;
        if (t >= 1.0) panActive = false;
    }

    public void render(GuiGraphics context,int mouseX,int mouseY) {
        if (dimension.isEmpty() || isHiddenUi()) return;
        tickCameraPan();
        drawOverlay(context);
        context.pose().pushPose(); context.pose().translate(0,0,500);
        List<String> names=book().namesAtBlock(view.hereby$mouseX(),view.hereby$mouseZ());
        for(int i=0;i<names.size();i++) {
            String name=client.font.plainSubstrByWidth(names.get(i),Math.max(30,map.width-160));
            int width=client.font.width(name), y=24+i*11;
            context.fill(map.width/2-width/2-3,y-1,map.width/2+width/2+3,y+10,0x99000000);
            context.drawCenteredString(client.font,name,map.width/2,y,0xffffff);
        }
        for(Button control:controls) control.render(context,mouseX,mouseY,0);
        if (chunkLoaderMode) {
            context.drawCenteredString(client.font, "§b[常加载模式] 点击任意区块即可设置或取消常加载", map.width / 2, map.height - 35, 0x55ffff);
        }
        if (editing() && (job!=null || data.busy())) {
            String status=job!=null?"正在选择 "+job.size()+" 个区块 · Esc 取消":"正在同步…";
            context.drawCenteredString(client.font,status,map.width/2,map.height-23,0xffffff);
        }
        if(popup!=null) popup.render(context,mouseX,mouseY);
        else {
            for(Button control:controls) {
                if(control.isHovered() && control instanceof MapTools.HintedWidget hw && hw.showHint()) {
                    MapTools.drawTooltip(context, client.font, hw.hint(), mouseX, mouseY, map.width, map.height);
                }
            }
            if (!onControl(mouseX, mouseY) && mouseX >= 0 && mouseX < map.width && mouseY >= 0 && mouseY < map.height) {
                ChunkCell hoverCell = cellAt(mouseX, mouseY);
                if (hoverCell != null) {
                    if (chunkLoaderMode) {
                        String tip = "§b[常加载模式] §7区块坐标: (" + hoverCell.x() + ", " + hoverCell.z() + ")\n§f点击切换该区块的常加载状态";
                        MapTools.drawTooltip(context, client.font, tip, mouseX, mouseY, map.width, map.height);
                    } else {
                        List<String> hoverNames = book().namesAt(hoverCell);
                        for (String hn : hoverNames) {
                            if (hn.contains("[领主:") || hn.contains("[玩家:")) {
                                String tip = (hn.contains("[领主:") ? "§6[私人领地] §f" : "§b[常加载区块] §f") + hn + "\n§7区块坐标: (" + hoverCell.x() + ", " + hoverCell.z() + ")"
                                        + "\n§e可使用常加载按钮配置，或在控制台使用 /claim 管理";
                                MapTools.drawTooltip(context, client.font, tip, mouseX, mouseY, map.width, map.height);
                                break;
                            }
                        }
                    }
                }
            }
        }
        context.pose().popPose();
    }

    private void drawOverlay(GuiGraphics context) {
        if (visibility==2 || view.hereby$scale()<=0) return;
        double scale=view.hereby$scale()/client.getWindow().getGuiScale();
        RegionMesh mesh=overlay.mesh();
        double halfWidth=map.width/(2*scale),halfHeight=map.height/(2*scale);
        RegionMesh.View visible=mesh.inView((view.hereby$cameraX()-halfWidth-1)/16,(view.hereby$cameraZ()-halfHeight-1)/16,
                (view.hereby$cameraX()+halfWidth+1)/16,(view.hereby$cameraZ()+halfHeight+1)/16);
        int fillOpacityPct = 20;
        int borderWidth = 2;
        if (HerebyNamedClient.AUTOMATIC != null && HerebyNamedClient.AUTOMATIC.config() != null) {
            fillOpacityPct = Math.max(0, Math.min(100, HerebyNamedClient.AUTOMATIC.config().regionFillOpacityPercent));
            borderWidth = Math.max(0, Math.min(6, HerebyNamedClient.AUTOMATIC.config().regionBorderWidth));
        }
        int fillAlphaBits = (Math.round(fillOpacityPct * 255f / 100f) & 0xFF) << 24;
        context.enableScissor(0,0,map.width,map.height);
        for(var fill:visible.fills()) {
            int x=screenX(fill.x1(),scale), y=screenZ(fill.z1(),scale);
            int x2=screenX(fill.x2(),scale), y2=screenZ(fill.z2(),scale);
            if(x2<0 || y2<0 || x>map.width || y>map.height) continue;
            // Adjacent shapes share exactly the same rounded boundary: no bright grid seams.
            context.fill(Math.max(0,x),Math.max(0,y),Math.min(map.width,x2),Math.min(map.height,y2),fillAlphaBits|fill.color());
        }
        if (borderWidth > 0) {
            int borderBefore = (borderWidth - 1) / 2;
            int borderAfter = borderWidth - borderBefore;
            for(var edge:visible.edges()) {
                int x=screenX(edge.x1(),scale), y=screenZ(edge.z1(),scale);
                int x2=screenX(edge.x2(),scale), y2=screenZ(edge.z2(),scale);
                if(x2+borderAfter<0 || y2+borderAfter<0 || x-borderBefore>map.width || y-borderBefore>map.height) continue;
                int ex1 = x - borderBefore, ez1 = y - borderBefore;
                int ex2 = Math.max(x + borderAfter, x2 + borderAfter - 1), ez2 = Math.max(y + borderAfter, y2 + borderAfter - 1);
                context.fill(Math.max(0, ex1), Math.max(0, ez1), Math.min(map.width, ex2), Math.min(map.height, ez2), 0xee000000 | edge.color());
            }
        }
        context.pose().pushPose(); context.pose().translate(0,0,10);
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

        for(var label:mesh.labels()) {
            String name = label.name();
            int n = name.length();
            if (n == 0) continue;

            int[] charWidths = new int[n];
            int totalCharWidth = 0;
            for (int i = 0; i < n; i++) {
                charWidths[i] = client.font.width(FormattedCharSequence.forward(String.valueOf(name.charAt(i)), fontStyle));
                totalCharWidth += charWidths[i];
            }

            float regionScreenSpan = (float)(label.span() * scale * 16.0);
            float targetSpan = Math.min(regionScreenSpan * 0.75f, map.width * 0.8f);
            float baseScale = targetSpan / Math.max(1.0f, totalCharWidth * 1.35f);
            float textScale = Math.max(0.0f, Math.min(3.0f, baseScale));
            if (textScale < 0.45f) continue; // LOD culling
            float alpha = (textScale < 0.7f ? Math.max(0.0f, (textScale - 0.45f) / 0.25f) : 1.0f) * baseOpacity;
            int fgColor = ((int)(0xFF * alpha) << 24) | 0xFFFBF0;

            float spacingFactor = (float)Math.max(1.25, Math.min(2.5, (regionScreenSpan * 0.65) / Math.max(1.0, totalCharWidth * textScale)));

            double[] uPositions = new double[n];
            if (n > 1) {
                double curU = 0.0;
                double[] relU = new double[n];
                relU[0] = 0.0;
                for (int i = 0; i < n - 1; i++) {
                    double stepScreen = (charWidths[i] + charWidths[i+1]) * 0.5 * textScale * spacingFactor;
                    double stepChunk = stepScreen / Math.max(0.001, scale * 16.0);
                    curU += stepChunk;
                    relU[i + 1] = curU;
                }
                double halfU = curU / 2.0;
                for (int i = 0; i < n; i++) {
                    uPositions[i] = relU[i] - halfU;
                }
            }

            double cosTheta = Math.cos(label.angleRad());
            double sinTheta = Math.sin(label.angleRad());
            double curv = label.curvature();

            int anchorScreenX = screenX(label.x(), scale);
            int anchorScreenZ = screenZ(label.z(), scale);
            if (anchorScreenX < -200 || anchorScreenX > map.width + 200 || anchorScreenZ < -200 || anchorScreenZ > map.height + 200) continue;

            for (int i = 0; i < n; i++) {
                double u = uPositions[i];
                double v = curv * u * u;
                double xi = label.x() + (u * cosTheta - v * sinTheta);
                double zi = label.z() + (u * sinTheta + v * cosTheta);

                int sx = screenX(xi, scale);
                int sz = screenZ(zi, scale);
                if (sx < -40 || sx > map.width + 40 || sz < -40 || sz > map.height + 40) continue;

                float localAngle = (float)(label.angleRad() + Math.atan(2.0 * curv * u));

                context.pose().pushPose();
                context.pose().translate(sx, sz, 0);
                if (Math.abs(localAngle) > 0.001f) {
                    context.pose().mulPose(com.mojang.math.Axis.ZP.rotation(localAngle));
                }
                context.pose().scale(textScale, textScale, 1.0f);
                FormattedCharSequence charSeq = FormattedCharSequence.forward(String.valueOf(name.charAt(i)), fontStyle);
                int cw = charWidths[i];
                context.drawString(client.font, charSeq, -cw / 2, -4, fgColor, false);
                context.pose().popPose();
            }
        }
        context.pose().popPose();
        context.disableScissor();
    }
    private int screenX(double chunk,double scale) { return (int)Math.floor(map.width/2.0+(chunk*16-view.hereby$cameraX())*scale); }
    private int screenZ(double chunk,double scale) { return (int)Math.floor(map.height/2.0+(chunk*16-view.hereby$cameraZ())*scale); }
    private final class Popup {
        final int x,y,rows,width;
        final List<String> names;
        final IntConsumer selected;
        int offset;
        Popup(int x,int y,List<String> names,IntConsumer selected) {
            width=Math.min(Math.max(96,names.stream().mapToInt(client.font::width).max().orElse(60)+16),Math.min(160,map.width-28));
            this.x=Math.min(x,Math.max(0,map.width-width-4)); this.y=y; this.names=names; this.selected=selected;
            rows=Math.max(1,Math.min(names.size(),Math.min(9,(map.height-y-34)/16)));
        }
        void click(double mx,double my,int button) {
            Popup current=this;
            if(button==0 && mx>=x && mx<x+width && my>=y && my<y+rows*16) {
                int index=offset+(int)(my-y)/16;
                if(index<names.size()) { popup=null; selected.accept(index); return; }
            }
            if(button==0 && mx>=x && mx<x+width && my>=y+rows*16 && my<y+rows*16+16 && names.size()>rows) {
                offset=Math.floorMod(offset+rows,names.size()); return;
            }
            if(popup==current) popup=null;
        }
        void render(GuiGraphics context,int mx,int my) {
            context.fill(x-1,y-1,x+width+1,y+rows*16+(names.size()>rows?17:1),0xcc000000);
            for(int i=0;i<rows && i+offset<names.size();i++) {
                boolean hover=mx>=x&&mx<x+width&&my>=y+i*16&&my<y+(i+1)*16;
                context.fill(x,y+i*16,x+width,y+(i+1)*16,hover?0x66555555:0x66000000);
                context.drawString(client.font,client.font.plainSubstrByWidth(names.get(i+offset),width-8),x+4,y+i*16+4,0xffffff);
            }
            if(names.size()>rows) context.drawString(client.font,"下一页 ▾",x+4,y+rows*16+4,0xffffff);
        }
    }
}
