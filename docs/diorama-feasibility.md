# `hereby-named` × Diorama (Fabric 1.21.1) 兼容性可行性验证与方案对比报告

- **评估基准**：
  - `hereby-named`：`main` 分支（`0.4.0`），77 个非测试主 Java 文件（`common` 58 + `fabric` 10 + `forge` 4 + `neoforge` 5；另有 15 个测试 Java 文件，含 `common/src/test` 14 个与 `fabric/src/platform/1.21.1/test/dev/herebynamed/net/RegionPayloadTest.java`），Minecraft `1.21.1`（Fabric Loom `1.9.2` + Official Mojang Mappings + Java 21）
  - `Diorama`：`SunkenInTime/diorama` `master` 分支提交 `82256626cd7505123dac1de06329768a3beadfa2`（`v0.12.0`，Public API `1.0.0-alpha.2`，Stonecutter `0.9.8`）
- **核心结论**：
  1. **无法通过 Diorama 公开接口（`dev.diorama:diorama-api:1.0.0-alpha.2`）直接适配实现功能对等**：公开 API 在地表群系/高度读取、填充多边形/区块覆盖、小地图/自定义曲率文字渲染、`MapScreen` 交互钩子与区块常加载同步 5 个方面均存在明确编译级接口缺口；必须通过 Fabric `1.21.1` Mojmap Mixin/Accessor 对接 Diorama 内部类。
  2. **方向 1（升格为双地图兼容独立模组）显著优于方向 2（另写 Diorama 临时附属）**：`hereby-named` 中仅 9 个主 Java 文件 + 8 个资源/构建配置文件引用 Xaero's World Map，其余 68 个主 Java 文件（区域状态机、自动命名、领地、常加载、网络与弹窗）已完全地图无关；两个方向面临完全相同的 Diorama 内部适配工作量，但方向 2 会额外产生全部 68 个非地图核心类的复制与双版本维护成本。

---

## 1. 动手验证前的极简审视（Ponytail `ultra` Scope Review）

遵循 `ponytail`（`ultra` 级别）原则，在编写任何验证代码前先剔除不必要的工作范围与伪命题：

### 1.1 主动裁剪的不必要复杂度与范围
1. **只验证 Fabric 1.21.1，不跑四加载器与 `dist/` 发布导出**：用户明确聚焦 Diorama（Fabric 1.21.1）且要求暂不交付正式发布包（R4）。`hereby-named` 的 1.20.1 Fabric/Forge 与 1.21.1 NeoForge 不参与本次 Diorama 原型验证，也不触发 `scripts/export-release.ps1`。
2. **不单独原型化能力（4）“区块常加载标记”与 `RegionBook` 多图层核心逻辑**：源码审查证明 `ChunkLoaderManager`（`common/src/main/java/dev/herebynamed/claim/ChunkLoaderManager.java`）与 `RegionBook`（`common/src/main/java/dev/herebynamed/domain/RegionBook.java`）含 **0% Xaero 耦合**。`MapController` 中的常加载模式（`chunkLoaderMode`）完全复用能力（3）的屏幕坐标反算 `cellAt(x, y)`、区块高亮边界渲染与斜杠命令 `/claim forceload toggle`。因此验证能力（3）的屏幕挂钩与坐标投影即等效覆盖能力（4）的地图端交互。
3. **以“当前实际已实现代码”而非“未落地的 `0.4.0-technical-plan.md` 草案”作为对等基线**：
   - 实际代码中的弯曲文字由 `RegionMesh.Area.label()`（`RegionMesh.java:119-214`）基于 PCA 主轴与二次曲率计算，由 `MapController.drawOverlay()`（`MapController.java:428-438`）单遍 `drawString` 绘制，而非规划文档中的 Zhang-Suen MAT 骨架化与 8 向描边 Halo。
   - 区域进入 HUD 标题仍在 `RegionTitles.render()`（`RegionTitles.java:98-128`）绘制居中标题（ActionBar 仅用于领地边界提示 `PlayerClaimBorderTracker.java:36,62`）。
4. **将“原版世界采样”与“地图模组离线缓存”解耦**：能力（1）的地貌分析算法（`TerrainAnalysis` / `TerrainClassifier` / `AutoNames`）完全不依赖地图模组；Diorama 只需要回答“如何获取已探索但已卸载区块的表面群系/高度”，而不参与分类与命名。

### 1.2 跳过未检查的项与已知风险
- **跳过动态游戏内运行时启动（`runClient` / `runClientGameTest`）**：本次仅完成源码映射、Gradle 真实构建、Java 17/21 `javac` + Sponge Mixin AP 0.8.7 编译验证与 `javap` 字节码签名核验，未启动 Minecraft 客户端窗口做 GUI 像素级渲染实测。
- **已知风险**：
  1. **Mixins 生产混淆（Intermediary）陷阱**：实测 Diorama `1.21.1` 发布包（`diorama-0.12.0+1.21-1.21.1.jar`）中 `MapScreen.render` / `mouseClicked` 已重映射为 `method_25394` / `method_25402`，而 Diorama 自有类/字段未混淆；编写实际 Mixin 时若错误添加 `remap = false` 到原版覆写方法上，开发环境可编译但在生产包会注入失败。
  2. **Diorama 内部无稳定性保证**：`dev.diorama:diorama-api` 处于 `1.0.0-alpha.2`，而 `MapScreen` / `MinimapHud` 均为 `final` 类、主干源码以 `26.3` 编写并由 Stonecutter 0.9.8 转换，版本升级存在私有字段/方法签名漂移风险。
  3. **斜投影高度假设误差**：Diorama 为 60° 斜俯视三维投影（`v = z * sin - y * cos`），平面二维 `RegionMesh` 在缺乏局部高度或跨高差山体区域点击时，以固定 `y = 64` 反算会产生南北向屏幕偏移。

---

## 2. 四项核心能力在 Diorama (Fabric 1.21.1) 中的源码映射与接口缺口对照表

| 核心能力 | `hereby-named` 基线实现（地图无关核心 vs Xaero 耦合点） | Diorama 公开 API（`dev.diorama:diorama-api:1.0.0-alpha.2`）映射与缺口 | Diorama 内部实现（`dev.diorama.*` @ `82256626`）对应类与方法 | 结论（能否直接接口适配） |
|---|---|---|---|---|
| **1. 地貌自动识别命名** | **核心**：`TerrainClassifier.classify`（`auto/TerrainClassifier.java:19-50`）、`TerrainAnalysis.analyze`（`auto/TerrainAnalysis.java:61-78`）、`AutoNames.choose`（`auto/AutoNames.java:15-91`）。<br>**Xaero 耦合**：`AutomaticRegions.tick()`（`client/AutomaticRegions.java:99-140`）、`MapKnowledge.sample()`（`client/MapKnowledge.java:18-51`）读 `LeafRegionTexture` / `MapBlock` 群系+高度+水体，`SurfaceDiscovery`（`client/SurfaceDiscovery.java:15-40`）枚举 `RegionDetection`。 | **完全缺口**。<br>`DioramaApi`（`DioramaApi.java:22-84`）仅暴露 `world()` / `waypoints()` / `hud()` / `openLayer()` / `openView()`，无任何群系、高度、方块或已探索区块查询接口。`MapView.worldAt` Javadoc（`MapView.java:184-185`）明文确认 *"which this API doesn't read yet"*。 | **内部可用但分散**：<br>1) 内存近期快照：`MapSession.get().map()` -> `MapLevel.worldChunk(cx, cz)`（`render/MapLevel.java:268-270`，上限 `MAX_CHUNKS = 4096`）-> `ChunkSnapshot.surface(x, z)`（`data/ChunkSnapshot.java:753-755`）与 `noiseBiome(qx, qy, qz)`（`:681-704`）。<br>2) 多人离线缓存：`MapSession.get().seenBiomes()` -> `SeenBiomes.at(bx, bz)`（`data/SeenBiomes.java:120-124`，4×4 格精度存 `b.<rx>.<rz>.bin`，单人模式为 `null`）。<br>3) 单人离线缓存：`SavedBiomes.open(level)` -> `at(BlockPos)`（`data/SavedBiomes.java:67-105`，异步读 MCA）。<br>4) 瓦片磁盘 `TileStore`（`data/TileStore.java:68-119`）仅存 `OMT1` 烘焙像素、`SPT1` `TileSpots`（地表高度）、`CHK1` `TileChunks` 概览区块与 `LIT1` `BlockLight`，**既不存原始群系也不存水体标记**。 | **否**。公开 API 零地表接口；若复用离线探索记录需直接对接 `MapSession`/`SeenBiomes`/`SavedBiomes`，且水体判断需在 `ChunkSnapshot` 或原版 `ClientLevel` 补充。 |
| **2. 地图文字渲染** | **核心**：`RegionMesh.Area.label()`（`domain/RegionMesh.java:119-214`）输出 `Label` 中心/跨度/主轴角/曲率；内置字体 `hereby_named:map_font`；`RegionTitles`（`client/RegionTitles.java:98-128`）负责游玩 HUD 标题。<br>**Xaero 耦合**：`MapController.drawOverlay()`（`client/MapController.java:356-442`）通过 `GuiMapAccessor`（`mixin/GuiMapAccessor.java:7-15`）读 `cameraX/Z/scale` 后用 `GuiGraphics` + `Axis.ZP.rotation` 逐字斜向绘制；`MapController.render()`（`:290-296`）在顶部居中绘制悬停首尾区域名。 | **严重不足（不可对等）**。<br>`Marker.builder(dim,x,y,z).label(String)`（`Marker.java:39-247`）强制附带圆点或图标（无纯文字模式）、限长 32 UTF-16 字符（`MAX_LABEL_LENGTH = 32`）、剥离 `§` 格式符、固定白字黑底且不支持自定义字体/旋转/缩放/透明度，且**仅在全屏地图绘制，不在小地图显示**（`render/AddonOverlay.java:368`: `if (fullscreen && !marker.label().isEmpty())`）。`MapView` 仅能在插件自建 `Screen` 内渲染地表，无法注入 Diorama 自身地图。 | **需 Mixin + 斜投影换算**：<br>- 全屏宿主：`public final class MapScreen`（`MapScreen.java:85`），1.21.1 签名 `render(GuiGraphics, int, int, float)`（源 26.3 为 `extractRenderState`），私有视口字段 `centerU/centerV/zoom/layer/lastView/otherDimension`（`:125-190`）。<br>- 小地图宿主：`public final class MinimapHud`（`MinimapHud.java:48`），1.21.1 签名 `render(GuiGraphics, DeltaTracker)` / `draw(...)`（`:227`）。<br>- 投影公式：`Projection.u(x, z)`、`Projection.v(x, y, z) = z*sin - y*cos`（`Projection.java:15-74`）配合 `MapViewport.View.screenX(u, v)` / `screenY(u, v)`（`render/MapViewport.java:93-131`，含旋转 `turn`）。 | **否**。公开 API 无法实现曲率旋转字体、纯文字、自定义字体与小地图/全屏顶部文本；内部对接需适配斜投影 `y` 高度与 `MapScreen`/`MinimapHud` 私有状态。 |
| **3. 多图层区域划分与编辑** | **核心**：`RegionBook`（`domain/RegionBook.java:6-273`，256 图层、1024 区域、32 步撤销/重做）、`BiomeSelection.Walker`、`SelectionJob`、`RegionOverlay`、`EditorDialog` 弹窗。<br>**Xaero 耦合**：3 个加载器客户端事件监听 `screen instanceof GuiMap`（`FabricPlatformHelper.java:61-82` 等）挂载 `MapController` 工具栏、弹出菜单、矩形/群系洪水选区与半透明填充/描边叠加。 | **核心缺口**。<br>`MapLayer`（`MapLayer.java:74-96`）与 `LayerContent`（`LayerContent.java:21-116`）仅支持 1–8px 不透明折线 `MapLine`（每层 1024 条 / 4096 点上限，全局每帧 32768 段预算），**无多边形填充、无区块网格高亮**。且 `DioramaApi` 无任何 `MapScreen` 工具栏按钮、右键菜单 `MapMenu` 或鼠标/键盘拦截钩子。 | **无官方扩展点，需拦截 `MapScreen`**：<br>- `MapScreen`（`final` 类）1.21.1 交互签名：`mouseClicked(double, double, int)`、`mouseReleased`、`mouseDragged`、`keyPressed`（`MapScreen.java:895-926`）。<br>- 右键菜单 `MapMenu`（`MapMenu.java:13-166`）由 `MapScreen.openMenu` 动态构造，无注册表。<br>- 内部绘区模块 `DrawMode`/`DrawingOverlay`（`drawing/DrawingOverlay.java:224-257`）虽有耳切法多边形填充，但绑定二维 `(u, v)` 地图平面且无图层/权限模型。<br>- 反算坐标需通过 `MapViewport.View` + `Projection.zAt(v, y)`（`Projection.java:71-73`）或 `MapPick.standingSpot`（`bake/MapPick.java:93-97`）。 | **否**。公开 API 无法实现面状填充与地图内联编辑；内部适配可在 `MapScreen` 上沿用 Fabric `ScreenEvents` + `@Accessor`（读 `lastView`/`otherDimension`）复用全部 `RegionBook`/`EditorDialog` UI。 |
| **4. 区块常加载标记** | **核心**：`ChunkLoaderManager`（`claim/ChunkLoaderManager.java:14-180`）管理 `HEREBY_LOADER` `TicketType`；`HerebyNamedServer` 将野外常加载镜像为 layer-1 合成区域（`#00BCD4`）。<br>**Xaero 耦合**：零直接 Xaero API；完全依赖 `MapController`（`:98-101, 171-177, 298-327`）通过 `GuiMapAccessor` 点击换算执行 `/claim forceload toggle` 并渲染青色边框与 Tooltip。 | **完全缺口**。<br>`dev.diorama.api` 无区块加载、常加载状态读写或自定义客户端-服务端网络通道 API。 | **完全被动只读第三方**：<br>- `ShareProtocol`（`share/ShareProtocol.java:25-172`）的 `diorama:share` 通道仅同步瓦片、锁、坐标与涂鸦，不含常加载。<br>- `Claims`/`ClaimPaint`（`Claims.java:26-361`、`render/ClaimPaint.java:20-110`）通过反射只读轮询 FTB Chunks / OpenPAC / MineColonies 的 `forceLoaded` 字段并用 `FORCE_LOADED_ALPHA = 0x52` 着色。 | **否（对 Diorama 依赖为零）**。该能力服务端由 `hereby-named` 原版 `ServerLevel` 自持，地图端只需复用能力（3）的坐标反算与区块高亮即可完全对等。 |

---

## 3. 可复现的编译与最小原型验证过程及实测结果

全部验证均在干净环境执行，未修改 `hereby-named` 任何 Java/Gradle/资源文件，临时原型置于 `C:\Users\Lenovo\.gemini\antigravity\scratch\teamwork_tmp\a0e3d52f-3fa5-4f88-8869-33458767fa32\diorama_probe`。

### 3.1 Step 2a：`hereby-named` Fabric 1.21.1 基线编译验证
- **命令**（工作目录 `c:\Users\Lenovo\Desktop\desktop\工程\mc\mod\hereby-named`）：
  ```powershell
  & .\gradlew.bat '-Dorg.gradle.java.home=C:\Users\Lenovo\AppData\Roaming\.minecraft\runtime\java-runtime-delta' '-Pminecraft_version=1.21.1' :fabric:compileJava --console plain
  ```
- **退出码**：`0`（耗时 `14s`）
- **实测输出摘要**：
  ```text
  > Configure project :common
  Fabric Loom: 1.9.2
  > Configure project :fabric
  Fabric Loom: 1.9.2
  > Task :fabric:compileJava UP-TO-DATE
  BUILD SUCCESSFUL in 14s
  ```

### 3.2 Step 2b：Diorama `:api:build` 与 `:1.21.1` Stonecutter/Loom 编译与打包验证
- **命令**（工作目录 `...\teamwork_tmp\...\diorama`）：
  ```powershell
  & .\gradlew.bat '-Dorg.gradle.java.home=C:\Users\Lenovo\AppData\Roaming\.minecraft\runtime\java-runtime-epsilon' '-Porg.gradle.java.installations.paths=C:\Users\Lenovo\AppData\Roaming\.minecraft\runtime\java-runtime-beta,C:\Users\Lenovo\AppData\Roaming\.minecraft\runtime\java-runtime-delta,C:\Users\Lenovo\AppData\Roaming\.minecraft\runtime\java-runtime-epsilon' :api:build :1.21.1:compileJava --console plain
  & .\gradlew.bat '-Dorg.gradle.java.home=C:\Users\Lenovo\AppData\Roaming\.minecraft\runtime\java-runtime-epsilon' '-Porg.gradle.java.installations.paths=...' :1.21.1:jar :1.21.1:remapJar --console plain
  ```
- **退出码**：均为 `0`（`:api:build :1.21.1:compileJava` 耗时 `3m 33s`；`:1.21.1:jar :1.21.1:remapJar` 耗时 `28s`）
- **实测输出摘要与产物**：
  ```text
  Running Stonecutter 0.9.8
  > Configure project :1.21.1
  Fabric Loom: 1.18.4
  > Task :api:compileJava
  > Task :api:jar
  > Task :1.21.1:stonecutterGenerate
  > Task :api:build
  > Task :1.21.1:compileJava
  BUILD SUCCESSFUL in 3m 33s
  ...
  > Task :1.21.1:jar
  > Task :1.21.1:remapJar
  BUILD SUCCESSFUL in 28s
  ```
  生成可复现产物：
  - `diorama\api\build\libs\diorama-api-1.0.0-alpha.2.jar`（43,422 bytes）
  - `diorama\versions\1.21.1\build\devlibs\diorama-0.12.0+1.21-1.21.1-dev.jar`（Mojmap，1,949,440 bytes）
  - `diorama\versions\1.21.1\build\libs\diorama-0.12.0+1.21-1.21.1.jar`（Intermediary，1,989,458 bytes）

### 3.3 Step 2c：最小可验证原型（`diorama_probe\verify.ps1`）
执行脚本：
```powershell
powershell -ExecutionPolicy Bypass -File "C:\Users\Lenovo\.gemini\antigravity\scratch\teamwork_tmp\a0e3d52f-3fa5-4f88-8869-33458767fa32\diorama_probe\verify.ps1"
```
- **Probe 1（公开插件 API 正向编译，`PublicApiProbe.java`）**：使用 JDK 17（`--release 17`）仅链接 `diorama-api-1.0.0-alpha.2.jar`，退出码 **`0`**，生成 `PublicApiProbe.class`，证明公开 API 仅能推入 `MapLine` 线框、`Marker` 附带点位标签与独立屏幕 `MapView`。
- **Probe 1 Gap Check（公开 API 缺口编译反证，`PublicApiParityGapCheck.java`）**：使用 JDK 17 对 `DioramaApi` / `Marker.Builder` / `LayerContent.Builder` 尝试调用对等能力，退出码 **`1`**，编译器实测报出 5 项符号缺失：
  ```text
  PublicApiParityGapCheck.java:16: 错误: 找不到符号  api.sampleSurfaceBiome(dim, 0, 0)
  PublicApiParityGapCheck.java:18: 错误: 找不到符号  .font("hereby_named:map_font")
  PublicApiParityGapCheck.java:20: 错误: 找不到符号  content.addPolygon(...)
  PublicApiParityGapCheck.java:21: 错误: 找不到符号  api.registerMapScreenHook(...)
  PublicApiParityGapCheck.java:23: 错误: 找不到符号  api.toggleChunkForceLoad(dim, 0, 0)
  5 个错误
  ```
- **Probe 2（Fabric 1.21.1 Mojmap Mixin + 内部适配器原型，`DioramaMapScreenMixin.java`、`DioramaMinimapHudMixin.java`、`DioramaInternalAdapterProbe.java`）**：使用 JDK 21（`--release 21`）联合编译 `hereby-named` Fabric 1.21.1 类、Diorama `dev.jar`、MC 1.21.1 Mojmap jar、Fabric Loader `0.19.5`、Fabric API `0.116.17+1.21.1` 与 `sponge-mixin:0.17.4+mixin.0.8.7`（含完整注解处理器 + ASM 9.8），退出码 **`0`**：
  ```text
  注: SpongePowered MIXIN Annotation Processor Version=0.8.7
  Probe 2 exit code: 0
  ```
  同时通过 `javap` 对比 `diorama-0.12.0+1.21-1.21.1-dev.jar`（Mojmap）与 `diorama-0.12.0+1.21-1.21.1.jar`（Intermediary）确认：**`MapScreen` 为 `final` 类无法继承**，其覆盖自原版 `Screen` 的 `render` / `mouseClicked` 在发布包中被重映射为 `method_25394` / `method_25402`，而 `MinimapHud` 实现的是 Diorama 自有接口 `dev.diorama.compat.HudElement`，故其方法名 `render` 在发布包中保持未混淆（`render(net.minecraft.class_332, net.minecraft.class_9779)`）。`hereby-named` 领域类型（`RegionBook`、`RegionMesh`、`ChunkCell`）与 Diorama 内部 `Projection`、`MapViewport.View`、`MapSession`、`MapLevel`、`ChunkSnapshot`、`SeenBiomes`、`SavedBiomes` 在 Fabric 1.21.1 Mojmap 下完全二进制兼容，可无映射障碍联合编译。
  - *原型简化说明*：为在无 Loom refmap 环境下完成纯 `javac` 联合编译，Probe 2 在 `DioramaMapScreenMixin` 与 `DioramaMinimapHudMixin` 上使用了 `@Mixin(remap = false)`，且 `DioramaInternalAdapterProbe` 以屏幕轴对齐矩形（AABB `graphics.fill`）示例区域填充并在 `handleMapClick` 中简化假设 `view.turn() == 0`。如 ADR 0009 所述，正式生产实现须依赖 Loom 生成 refmap（处理 `MinimapHud.render` 参数与 `MapScreen` 的 Intermediary 重映射）、改用投影四顶点四边形绘制斜投影/旋转区块填充，并在点击反算中补全 `view.turn()` 逆旋转。

---

## 4. 方向 1 vs 方向 2 全面对比与选型结论

### 4.1 耦合面事实盘点
对 `hereby-named` 全部 **77 个非测试主 Java 文件**（`common` 58 + `fabric` 10 + `forge` 4 + `neoforge` 5；另有 **15 个测试文件**）及构建/资源文件扫描显示，Xaero's World Map 引用严格局限在 **9 个主 Java 文件** 与 **8 个资源/构建配置文件**（共 17 个文件）：
- `common`（8 个）：6 个主 Java（`mixin/GuiMapAccessor.java`、`client/MapKnowledge.java`、`client/SurfaceDiscovery.java`、`client/MapController.java`、`client/AutomaticRegions.java`、`client/HerebyNamedClient.java`）+ `common/src/main/resources/hereby_named.mixins.json` + `common/build.gradle`。
- `fabric` / `forge` / `neoforge`（9 个）：3 个客户端集成 Java（`FabricPlatformHelper.java`、`HerebyNamedForgeClient.java`、`HerebyNamedNeoForgeClient.java`）+ 3 个模组元数据（`fabric/src/main/resources/fabric.mod.json`、`forge/src/main/resources/META-INF/mods.toml`、`neoforge/src/main/resources/META-INF/neoforge.mods.toml`）+ 3 个构建脚本（`fabric/build.gradle`、`forge/build.gradle`、`neoforge/build.gradle`）。

其余 **68 个主 Java 文件**（包括 `domain/*`、`auto/*`、`claim/*`、`server/*`、`net/*`、`RegionOverlay`、`RegionTitles`、`SelectionJob`、`ClientRegions`、`MapTools` 与所有 `EditorDialog`）以及全部 **15 个测试文件** 已完全地图无关。

### 4.2 维度对比表

| 对比维度 | 方向 1：升格为双地图兼容独立模组（Xaero + Diorama） | 方向 2：保留附属身份，另写一版 Diorama 临时附属 |
|---|---|---|
| **受影响模块与文件清单** | **改造极小且集中**：在 `common` 抽出 2 个小接口（`MapViewportHost` 与 `SurfaceSource`），将原 `GuiMapAccessor`/`MapKnowledge`/`SurfaceDiscovery`/`MapController` 中 Xaero 相关部分收敛为 `xaero` 后端（改约 9 个现有主 Java 文件）；在 `fabric/src/platform/1.21.1/` 新增 1 组 Diorama 后端类与 1 个 Mixin/Accessor（约 4–5 个新文件），并在 `fabric/build.gradle`（`:19-22` 当前仅注册 `src/platform/${mc}/java`）补充 `src/platform/${mc}/resources`（或使用 `IMixinConfigPlugin`）以隔离 `1.21.1` 专属 Mixin。`forge`、`neoforge`、`fabric 1.20.1` 仅需跟随 `common` 接口签名微调 1 处屏幕挂载。 | **整库复制级改动**：原有 `hereby-named` 几乎零改动，但新建的 Diorama 临时附属必须复制或重写全部 **68 个地图无关主 Java 文件**（`RegionBook`、`RegionMesh`、`TerrainAnalysis`、`TerrainClassifier`、`AutoNames`、`ClaimManager`、`ChunkLoaderManager`、`HerebyNamedServer`、`net/*`、`EditorDialog` 群）**外加**与方向 1 完全相同的 Diorama 后端与 Mixin 代码。 |
| **接口耦合度** | 地图后端（Xaero / Diorama）与领域核心（`domain/*`、`auto/*`、`claim/*`）严格正交解耦；即使未装任何地图模组，`hereby-named` 仍可独立提供 `/claim`、常加载与区域进入标题。 | 新版与 Diorama 强绑定，且形成两份独立模组代码库、两个模组 ID 与两套潜在冲突的客户端-服务端网络通道或存档目录。 |
| **Fabric 1.21.1 及跨端适配工作量** | Diorama 仅存在于 `fabric/src/platform/1.21.1/` 的 `modCompileOnly` 与 `isModLoaded("diorama")` 运行时门控后；**1.20.1 Fabric、1.20.1 Forge 与 1.21.1 NeoForge 完全不引入 Diorama 依赖**，现行 4 包发布流程（`scripts/export-release.ps1`）继续有效。若未来扩展 Diorama 其他 MC 版本，只需在对应平台目录增补适配器。 | 仅为 Fabric 1.21.1 单独维护一个新工程；无法直接复用四端共用打包体系，后续任何自动命名词库更新、领地权限修复或协议升级（如 `HBN3` / `regions_v4`）都需人工双端同步移植。 |
| **后续维护成本** | **低（单源码真相）**：自动命名算法、领地保护、常加载、网络编解码、字体资源与 UI 弹窗全部单份维护；仅在 Diorama 升级内部签名时更新 `fabric/src/platform/1.21.1` 内数个适配文件。 | **高（双倍技术债）**：功能演进或 Bug 修复必须同时维护两套仓库，且服务端若同时存在 Xaero 玩家与 Diorama 玩家时，两个独立模组 ID 无法在同一个服务端直接互通共享区域与领地数据。 |

### 4.3 明确选型结论

**选择方向 1（将 `hereby-named` 升格为兼容 Xaero's World Map 与 Diorama 的独立模组）明显更简便、风险更低且长期收益显著。**

理由可直接由实测事实推导：
1. 两个方向面对 Diorama 公开 API 缺口时，**必须编写的 Diorama 内部 Mixin/Accessor 与斜投影适配代码量完全相等**；
2. 方向 2 为避免修改现有 9 个 Xaero 耦合主 Java 文件，反而付出“复制并长期双份维护 68 个非地图主 Java 文件 + 割裂服务端联机互通”的代价，属于典型的整体高成本陷阱；
3. 方向 1 将 9 个现有耦合主 Java 文件重构至两个极简接口背后后，即可单份复用全部核心领域、服务端权威与 4 加载器发布体系，同时将 Diorama 的不稳定性安全隔离在 `fabric/src/platform/1.21.1/` 单点边界内。

---

## 5. 交付边界声明（R4）

- 本次评估严格遵守交付边界要求：**未运行 `scripts/export-release.ps1`，未修改或导出 `dist/` 下任何发布包，未修改 `hereby-named` 仓库内任何 Java、Gradle 或模组资源源文件**。
- `hereby-named` 仓库仅新增/更新以下文档：
  - `GLOSSARY.md`（补充 0.4.0 领地、常加载、曲率标签、地图字体、制图宿主及斜投影视图术语）
  - `docs/adr/0009-diorama-compatibility-and-mod-architecture.md`（记录选型架构决策）
  - `docs/diorama-feasibility.md`（本可行性验证与方案对比报告）
- 所有临时编译验证工程与输出均隔离保存于 `C:\Users\Lenovo\.gemini\antigravity\scratch\teamwork_tmp\a0e3d52f-3fa5-4f88-8869-33458767fa32\diorama_probe` 与 `diorama`。
