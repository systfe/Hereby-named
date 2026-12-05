# 此地名曰 (Hereby Named)

Minecraft `1.0.0` 客户端与独立服务端多地图区域划分、探索自动命名、私人领地与常加载集成模组。

## Language

### 自动区域发现与命名 (Automatic Region Discovery)

**Biome Patch**:
探索区域内同种生物群系在空间上连续相邻构成的最小几何连通斑块。自动区域分析以群系斑块为图节点进行归并与跨度计算。
_Avoid_: Biome Chunk, Biome Area

**Tiny Patch Absorption**:
面积不超过 3 个区块且完全被单一主导斑块包围的微小异质群系斑块，自动并入主导斑块，避免区域内部产生未着色孔洞。
_Avoid_: Hole Filling, Micro Merge

**River Bridge**:
连接两侧同种主导分类且宽度不超过 128 格的狭窄河流斑块，作为拓扑粘合桥梁联通两岸斑块，并将河道区块纳入合并区域。
_Avoid_: River Connection, Water Seam

**Candidate**:
由一个或多个相邻的相容群系斑块聚合而成、待检验是否满足跨度与水体比例门槛的潜在自动区域。
_Avoid_: Draft Region, Region Proposal

**Biome Override（群系优先级规则）**:
玩家在配置界面为单个生物群系显式指定的有序允许区域类型列表（按选中先后决定优先级，空列表表示禁止任何自动区域吸收），优先于内置启发式推断；高优先级未成区的区块在次优先级回退时，会与同类既有候选共同参与合并、跨河桥接与颈部切开。
_Avoid_: Custom Biome Rule, Biome Remap

**Default Name**:
预先定义的完整地域专名白名单，直接使用或根据其所属地形附加特定词尾。
_Avoid_: Whitelist Name, Static Name

**Root**:
用于随机组合生成全新专名素材的单字或精炼字素，具备独立的地形与气候偏好。
_Avoid_: Syllable, Word Piece, Prefix

### 疆域、领地与常加载 (Regions, Claims & Force-Loading)

**Region**:
具有唯一标识、显示名称、所属图层与明确区块所有权的命名地理区域，在地图地表视图（`TileKey.SURFACE`）上高亮并在玩家进入时提示。
_Avoid_: Territory, Zone, Area

**Claim（私人领地）**:
玩家在某个维度内圈定的受保护区块集合，拥有独立的领主、信任成员名单与权限配置，并在地图地表与洞穴切片（cave slice）上均显示为专属边界；与地理命名区域在语义和编辑规则上相互区分。
_Avoid_: Public Region, Auto Region

**Claim Flag（领地权限标志）**:
控制访客、信任成员或环境事件（如破坏、放置、交互、容器、爆炸与火焰蔓延）在私人领地内是否被允许的独立权限项。
_Avoid_: Server Rule, Global Permission

**Force-Loaded Chunk（常加载区块）**:
被玩家标记为持续保持加载的区块，在无玩家停留时仍维持服务端世界活动，并在地图地表与洞穴切片视图上均保留边界显示。
_Avoid_: Recorded Chunk, Temporary Loaded Chunk

### 制图宿主与视觉表达 (Cartographic Hosts & Rendering)

**Cartographic Host（制图宿主）**:
此地名曰（`1.0.0`）客户端运行所必需的外部地图画布（如 Xaero's World Map 或 Diorama），负责提供已探索地表风貌，并承载命名区域、私人领地与常加载区块的可视化及交互编辑；多个制图宿主并存时共享同一份区域与领地数据。
_Avoid_: Map Backend, Surface Cache, Tile Store

**Map Sketch（地图涂鸦）**:
玩家在制图宿主原装铅笔工具中自由绘制的线条、多边形色块与定点便签，仅作为画布视觉批注，不具备区块所有权、进入区域提示或领地保护语义。
_Avoid_: Region, Claim, Waypoint

**Curved Label（曲率标签）**:
沿命名区域主轴走向贴合区域形状切向排布、随地图缩放平滑淡入淡出的全屏地图文字标识。
_Avoid_: Flat Label, Waypoint Label

**Map Font（地图字体）**:
专用于全屏地图区域曲率标签的衬线制图字体，与常规界面文字及定点便签名牌相区分。
_Avoid_: Chat Font, UI Font

**Oblique Map View（斜投影视图）**:
以固定俯仰角斜向俯视三维地形的制图视角，呈现的南北屏幕位置会随地表高度起伏而偏移，并区分地表层（`TileKey.SURFACE`）与地下洞穴切片（cave slice），区别于正交平面俯视图。
_Avoid_: Orthographic Top-Down View, Flat Map
