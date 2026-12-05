# 此地名曰 (Hereby Named)

[![Version](https://img.shields.io/badge/Version-1.0.0-orange.svg)](https://github.com/)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.20.1%20%7C%201.21.1-brightgreen.svg)](https://minecraft.net/)
[![Mod Loaders](https://img.shields.io/badge/Mod%20Loader-Fabric%20%7C%20Forge%20%7C%20NeoForge-blue.svg)](https://github.com/)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

**此地名曰 (Hereby Named)** 是一款跨平台 Minecraft 地理命名与领地管理模组（全端支持 **Fabric 1.20.1 / 1.21.1**、**Forge 1.20.1** 及 **NeoForge 1.21.1**），现已同时原生适配 **Xaero's World Map** 与 **Diorama** 两款地图宿主模组（任装其一即可运行，双装时共享同一份区域、领地与常加载数据）。

在广袤的方块世界中，你是否曾希望那些跨越数千格的雄伟山脉、浩瀚大洋、广袤原野与幽深森林拥有属于自己的名字？本模组可在地图上提供**自动宏观地貌识别与命名**、**随地形走势的曲率排版**、**手动多图层圈地绘制与区块常加载**、**踏足新领地时的电影级视听效果**，以及**多人联机共享与领地费用权限配置**。

---

## ✨ 核心特性

- 🗺️ **双地图宿主原生适配（Xaero's World Map & Diorama）**
  - **Xaero's World Map**：完整支持正交全屏地图绘制、编辑、曲率标签、领地与常加载边界。
  - **Diorama**：深度适配斜投影 3D 全屏地图，采用 `128×128` 后台异步瓦片着色与按区块列平直化算法，彻底消除高大树冠与悬崖锯齿，零空隙、零叠色、拖动缩放流畅不卡顿；支持精确斜投影地表点选与 `Tab` 平滑镜头居中跳转；小地图保持纯净不叠加区域。

- 🌍 **智能探索地貌自动命名**
  - **有序多优先级群系分类**：每个群系可配置多级允许归属类别（按选中先后决定优先级），高优先级未达门槛时自动逐级回退，并与同类既有区域自然合并与跨河桥接；显式置空则禁止被任何自动区域吸收。
  - **双轨山地判定**：兼顾原版小型高耸山峰与大型地形模组山脉——宽山脉（默认跨度 `≥ 600` 格）与高独峰（底面积 `≥ 64` 区块、跨度 `≥` 最小跨度且相对山脚外缘落差 `≥ 70` 格）均可独立成山，随探索自动演化为“山脉”或“峦”。
  - **形态学切颈、跨河桥接与夹缝修补**：采用可配置 $W \times W$ 形态学开运算（默认 `4` 区块，范围 `2～16`）切断狭长走廊与封闭湖泊的窄河尾端；未成湖的河流可作为陆地跨河桥梁（河流、沙滩、石岸、浮空岛统一遵循 `< 1/3` 附属面积上限且不可单独成区）；自动填平相邻区域交界处的封闭小缝隙。
  - **沙漠 / 荒漠自动区分**：恶地、荒地主导的干旱区域自动使用“荒漠”词尾，其余使用“沙漠”。
  - **广泛模组群系兼容**：内置 80+ 条精调群系默认规则，开箱适配 Terralith、Biomes O' Plenty、Biomes We've Gone (BWG)、Regions Unexplored、Nature's Spirit、Mystic's Biomes、WWOO 等主流地形模组。

- 📜 **欧陆风云 (EU4) 风格曲率自适应排版与视觉自定义**
  - 区域名称沿地形主轴拟合二次样条曲率曲线，单字符沿切线角度自然旋转排布，防重叠间距保护；
  - 内置商用开源高清字体 **思源宋体 (Noto Serif SC)** 与古典英文字体 **Cinzel**，支持切换原版或自定义字体；
  - 支持游戏内滑块实时调节 **地图字体不透明度**（默认 `85%`）、**区域填充不透明度**（默认 `20%`）及 **地图边界线宽度**（`0～6`，默认 `2`，设为 `0` 即隐藏边界线）。

- 🎬 **电影级入界体验**
  - 踏入新区域时，屏幕上下平滑淡入宽银幕黑边（Letterbox）并伴随羊皮纸翻页/羽毛笔手绘音效；
  - 兼容 **Traveler's Titles** 模组，未安装时无缝启用内置平滑 HUD 标题渲染。

- 🏰 **多图层圈地与独立区块常加载 (Chunk Loader)**
  - 支持 256 个图层分层管理；支持单击、`Shift + 拖拽` 矩形框选、`Ctrl + 长按` 同群系漫延选取，以及 32 步撤销/重做（`Ctrl+Z` / `Ctrl+Y`）；
  - 可对任意区块开启常加载，地图上清晰呈现青色边框标识并在服务端持久化保存。

- ⚡ **多线程防卡死引擎**
  - 地表采样、地形分析、瓦片像素着色与网络快照编解码全部由独立后台线程调度，扩张地图或点击「重新分析」时自动刷新磁盘缓存与邻域采样，不阻塞游戏主线程。

---

## 🎮 地图界面常用快捷操作

| 快捷操作 | 功能说明 |
| :--- | :--- |
| **点击铅笔 / 区域工具图标** | 进入 / 退出区域编辑模式（Diorama 下集成在绘制工具栏） |
| **点击漏斗图标** | 切换区块常加载 (Chunk Loader) 绘制工具 |
| **点击齿轮图标** | 打开自动区域设置面板（区域门槛、全局参数、默认名、词根、群系分类） |
| **普通左键 / 右键** | 单击将光标所在区块**添加进** / **移出**当前选中区域 |
| **Shift + 左键 / 右键拖拽** | 矩形框选批量**添加** / **移除**大片区块 |
| **Ctrl + 左键 / 右键长按 0.5s** | 自动向外漫延选取整片**相连的同种群系** |
| **Tab / Shift + Tab** | 在当前图层的所有区域间循环切换（目标不在视野内时自动平滑居中） |
| **Ctrl + Z / Ctrl + Y** | 撤销（Undo）与重做（Redo）操作（最多保留 32 步历史） |
| **Esc 键** | 取消正在进行中的长按或矩形选择操作 |

---

## 📦 安装与版本支持

将对应平台与 Minecraft 版本的模组 jar 文件放入客户端（或服务器）的 `mods` 目录即可。客户端至少需安装 **Xaero's World Map** 或 **Diorama** 中的一款地图模组。

| 模组端 / 平台 | 支持版本 | 必需依赖（地图二选一） | 推荐搭配 |
| :--- | :--- | :--- | :--- |
| **Fabric** | 1.20.1 / 1.21.1 | [Fabric API](https://curseforge.com/minecraft/mc-mods/fabric-api)<br>[Xaero's World Map](https://curseforge.com/minecraft/mc-mods/xaeros-world-map) 或 [Diorama](https://modrinth.com/mod/diorama) | [Traveler's Titles](https://curseforge.com/minecraft/mc-mods/travelers-titles) |
| **Forge** | 1.20.1 | [Xaero's World Map](https://curseforge.com/minecraft/mc-mods/xaeros-world-map) 或 [Diorama](https://modrinth.com/mod/diorama) | [Traveler's Titles](https://curseforge.com/minecraft/mc-mods/travelers-titles) |
| **NeoForge** | 1.21.1 | [Xaero's World Map](https://curseforge.com/minecraft/mc-mods/xaeros-world-map) 或 [Diorama](https://modrinth.com/mod/diorama) | [Traveler's Titles](https://curseforge.com/minecraft/mc-mods/travelers-titles) |

---

## 📖 常用配置指南

### 1. 地图视觉与自动区域参数

#### 游戏内图形化配置（推荐）
打开全屏地图后点击齿轮图标进入「自动区域设置」：
- **区域门槛**：按类别单独调整最小/最大跨度（默认山地 `600`、原野/森林/沙漠/北地 `1500`、花草甸 `1200`、湖泊 `700～2000`、大洋 `2000`、冻洋 `1000`）；
- **全局参数**：可配置启用跨度、颈部切开宽度（`2～16` 区块，默认 `4`）、自动创建开关、删除保护开关、地图显示字体、地图字体不透明度（默认 `85%`）、区域填充不透明度（默认 `20%`）与地图边界线宽度（`0～6`，默认 `2`，设为 `0` 隐藏边界线）；
- **群系分类**：支持中英文关键词实时搜索群系，点击任意群系即可勾选并排序其允许归属的多个区域类别。

#### 配置文件修改
配置文件位于 `.minecraft/config/hereby-named/automatic.json`：
```json
{
  "neckCutWidth": 4,
  "mapFont": "hereby_named:map_font",
  "mapFontOpacityPercent": 85,
  "regionFillOpacityPercent": 20,
  "regionBorderWidth": 2
}
```

---

### 2. 领地扩张费用与常加载费用设置

服务器管理员或单人游戏开启作弊后，可直接在聊天栏使用指令配置，或编辑服务端/存档目录下的 `.minecraft/config/hereby-named/claim_config.json`：

- **查询当前费用配置**：`/claim config`
- **设置圈地/扩张区块费用**（默认消耗物品为绿宝石）：`/claim config cost <数量> [物品ID]`
  - 例：`/claim config cost 50 minecraft:emerald`、`/claim config cost 0`（免费）
- **设置常加载区块费用**：`/claim config forceload_cost <数量> [物品ID]`
  - 例：`/claim config forceload_cost 64 minecraft:lapis_lazuli`
- **重载配置文件**：`/claim config reload`

---

### 3. 区块常加载 (Chunk Loader) 使用方法

- **地图工具栏**：打开全屏地图，点击漏斗图标切换至常加载模式，单击任意区块即可开启或关闭常加载；
- **指令切换**：`/claim forceload toggle <X坐标> <Z坐标>`
- 常加载区块在地图上以青色边框（`#00BCD4`）标识，并在服务端持久化保存于 `chunk_loaders.json`。

---

### 4. 视听沉浸感配置（宽银幕黑边与入界音效）

首次运行后会在 `.minecraft/config/hereby-named/` 下生成：
- **`title-sound.json`**：控制入界音效开关（`enabled`）、通道（`category`）、多层音效合成（`layers`）及随机音调微调（`pitchJitter`）；
- **`title-visuals.json`**：控制宽银幕黑边占比（`letterboxPercent`，默认 `8.0%`）、动画时长（`letterboxMs`，默认 `1300ms`）、缓动曲线（`curve`）与防刷屏冷却（`repeatCooldownMs` / `switchCooldownMs`）。

---

## 🏗️ 从源码构建

本项目采用 Multi-Loader（Common + Fabric + Forge + NeoForge）Gradle 构建系统：

```powershell
# 运行单元测试
./gradlew.bat :common:test

# 自动化导出全部 4 端发布包（Fabric 1.20.1 / Forge 1.20.1 / Fabric 1.21.1 / NeoForge 1.21.1 -> dist/）
powershell -ExecutionPolicy Bypass -File ./scripts/export-release.ps1 -Version 1.0.0
```

---

## 📄 开源许可证

本项目基于 [MIT License](LICENSE) 协议开源。
欢迎提交 Issue 报告缺陷或发起 Pull Request 贡献代码！
