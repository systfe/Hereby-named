# 0009. 升格为双地图兼容独立模组 此地名曰 (1.0.0) 并四端接入 Diorama 原装铅笔与渲染管线

## 状态

已采纳 (Accepted, 2026-12-02)

## 背景

`hereby_named`（`dev.herebynamed`，网络协议 `HBN3`）自 `1.0.0` 版本起正式升格为独立多地图疆域划分与地貌自动命名模组 **此地名曰 (Hereby Named)**，覆盖 Fabric 1.20.1、Forge 1.20.1、Fabric 1.21.1 与 NeoForge 1.21.1 四个发布目标。四个加载器目标均采用同一套双制图宿主解耦架构，同时兼容 Xaero's World Map（`xaeroworldmap`）与 Diorama（`diorama` `v0.11.0+` / `v0.12.0`）。

源码与编译实证表明：
- 全库核心领域模型（`RegionBook`、`RegionMesh`、`RegionEdit`、`BookCodec` `HBN3` 兼容 `HBN1`/`HBN2`）、自动地貌分类与命名（`auto/*`）、私人领地与常加载管理（`claim/*`）、服务端权威存储与分片传输（`server/*`、`net/*`）以及编辑器弹窗（`EditorDialog`）完全独立于具体地图模组。
- Diorama 公开插件接口缺少地表群系/高度采样、多边形填充、曲率衬线字体、小地图无字色块叠加与铅笔栏扩展钩子，需在四端均通过通用适配器（`common/src/diorama/`）及分版本 `MinimapHud` 钩子（`1.20.1` `float partialTick` 与 `1.21.1` `DeltaTracker`）通过官方映射、Intermediary refmap 与 Forge SRG refmap 对接 Diorama 内部类。

## 决策

1. **采用双地图兼容独立模组架构（此地名曰 / `1.0.0`），保持存档与协议向下兼容**：
   - 模组显示名称统一升级为 `此地名曰 (Hereby Named)`（移除旧版 `Xaero的世界地图 |` 前缀），版本号定为 `1.0.0`，保留 `mod_id = hereby_named`、Java 包名 `dev.herebynamed`、网络协议 `HBN3` 及存档目录结构不变。
   - 抽出 `SurfaceSource` 接口、`CompositeSurfaceSource` 聚合适配器、`XaeroIntegration` 与 `DioramaIntegration` 适配层，使 `AutomaticRegions`、`RegionOverlay` 与 `SelectionJob` 彻底剥离具体地图包直接引用；当客户端同时安装 Xaero's World Map 与 Diorama 时，双界面共享同一个 `HerebyNamedClient.REGIONS`（`ClientRegions` / `RegionBook`）状态实例并互补进行地表采样与探索发现，同时各自保持独立的视图显隐与图层筛选状态。

2. **全四端客户端地图前置门禁（`MapDependencyGate` + `MissingMapModScreen`）与独立服务端（Dedicated Server）解耦**：
   - 客户端启动时通过 `MapDependencyGate` 检查受支持的制图宿主：Fabric 1.20.1、Forge 1.20.1、Fabric 1.21.1 与 NeoForge 1.21.1 均允许安装 `xaeroworldmap` 或 `diorama` 之一（或同时安装两者）。若未检测到受支持的地图模组，立即通过 `MissingMapModScreen` 显示错误阻断界面并阻止进入主菜单。
   - 独立服务端（Dedicated Server）无需安装任何客户端地图模组即可正常启动并运行区域同步、私人领地保护与区块常加载，服务端与公共网络传输初始化路径不加载任何客户端或地图模组类。

3. **扩充 Diorama 原装铅笔栏（`DrawMode`）并复用 `DrawingOverlay` / `MapCanvas` / `Circle` 渲染管线**：
   - **铅笔栏工具接管与无碰撞顶栏扩展**：未开启 `DrawMode` 铅笔时保持 Diorama 原装地图界面简洁，仅在铅笔按钮显示入口提示并在鼠标悬停地表时于顶部居中展示当前所在区域名；点击开启原装铅笔后，通过 `DrawModeMixin` 直接**接管左侧原装 `AREA`（区域）与 `ERASE`（擦除）按钮**作为《此地名曰》的区域创建/涂抹与区域擦除工具，完整保留原装 `PEN`/`LINE`/`NOTE`/`MEASURE` 自由绘图、普通便签与测距功能；同时在 `x >= 78, y = 20` 安全区展开选区/新建/改名/删除/图层/显隐/常加载/自动命名设置横栏（避开调色盘 `x = 26..70` 与 Done 按钮），并通过 `PendingEdit` 队列与弹窗期间的编辑状态保持机制确保新建与覆盖确认不丢失；交互手势对齐 Xaero 端：无修饰键左键/中键拖动平移地图、左键单击点选（≤4px）、右键移除、`Shift`+拖动矩形框选（带选区预览）、`Ctrl`+长按通过 `SelectionJob` 分帧泛洪选择连续群系（上限 65,536 区块，支持 `Esc` 取消与异常提示）。
   - **全屏地图与小地图正确分层与防重叠排版**：`MapScreen` 全屏地图在地形与涂鸦绘制之后、顶底状态栏与控件/菜单之前绘制经上下栏裁剪的区域填充与 `hereby_named:map_font` 曲率衬线大字（在屏幕空间按当前缩放与投影切角动态计算字距，消除高倍放大字形重叠），同时保留普通手绘 `NOTE` 的原装黑底名牌样式；`MinimapHud` 遵循 `DrawingOverlay` 的 `notes = false` 语义，仅渲染经 `Circle` 裁剪与视角旋转后的半透明区域/领地边界色块，不绘制曲率大字。
   - **洞穴切片层级过滤（`TileKey.SURFACE`）**：当 Diorama 处于地表层（`layer == TileKey.SURFACE`）时显示全部区域与曲率大字；当切换至地下洞穴切片（`layer != TileKey.SURFACE`）时，自动隐藏地表自然/手动区域与曲率大字，仅保留存储在 `layer 1` 上的私人领地（`claim-*`）与常加载区块（`loader-*`）边界。

## 后果

- **四端共用 Diorama 适配与无加载器强绑定门控**：共用适配器位于 `common/src/diorama/`，`1.20.1` 与 `1.21.1` 仅分离 `MinimapHudMixin`；`hereby_named.diorama.mixins.json` 由不静态导入任何加载器类的 `DioramaMixinPlugin` 通过反射门控（同时支持 Fabric、Forge 与 NeoForge），未安装 `diorama` 时安全跳过全部 Diorama Mixin，且独立服务端与 `:common` 主源码保持零 Diorama 依赖。
- **斜投影坐标换算一致性**：`DioramaProjection` 统一封装 `Projection.u`/`Projection.v`/`Projection.zAt`、四向 `Facing` 与 `MapViewport.View` 旋转逆变换，并保证投影四边形满足逆时针（CCW）顶点序以适配 `MapCanvas` 与 `Circle.clip`。
