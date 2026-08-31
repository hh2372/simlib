# SimLib 项目概览

> 状态：现行总览  
> 最近核对：2026-09-01  
> 项目主旨：LOD 世界与传感器引擎  
> 事实优先级：当前源码与测试 > 本概览 > 现行专题契约

本文是 SimLib 当前实现的统一入口。它描述已经存在于工作树并经源码或测试核对的能力。规划中的演进不写入本文。

## 1. 项目定位

SimLib 以一个独立于游戏后端的 LOD 世界为状态中心，把外部世界压缩成适合传感器计算的地形、实体、表面和信号快照，再在这些快照上执行几何传播、红外和雷达仿真。

项目的两条主干同等重要：

1. **LOD 世界主干**：镜像世界、持久化地形、维护动态实体与表面、构建查询索引、提供调试渲染数据。
2. **传感器主干**：在同一几何版本上完成遮挡传播、红外成像、雷达回波、搜索跟踪、扫描调度和延迟补偿。

Minecraft 是目前最完整的接入和验证环境，但不是 core 的类型依赖。Forge、NeoForge、Valkyrien Skies、游戏实体和区块对象只能出现在平台模块；`core` 的输入必须先转换为中立 record、数值和数组。

当前边界：

- core 负责 CPU 侧的世界镜像、几何、信号、结果和调试数据，不控制游戏渲染或网络协议。
- Minecraft 主世界与 LOD 世界通过更新队列和自包含结果解耦；传感器查询不回读 Minecraft 对象。
- Web viewer 是调试器和参考客户端，不是物理模型的权威来源；物理量和最终显示单元由后端产生，显示层只做坐标、颜色与画布映射。
- 文档中的性能数字是特定代码与机器上的快照，不构成性能承诺。

## 2. 模块、语言与目录

| 模块 | Java | 责任 |
|---|---:|---|
| `core` | 17 | 后端中立的 LOD 世界、地形存储、传播、红外、雷达、调试 Web 与测试基准 |
| `forge-1.20.1` | 17 | Forge 1.20.1 生命周期、区块/方块/实体同步、VS 舰船表面和 IR 调试录制 |
| `neoforge-1.21.1` | 21 | NeoForge 1.21.1 生命周期、区块/方块/实体同步、Sable 船只表面与 IR 调试链路 |

`settings.gradle` 同时包含三个模块。Forge 与 NeoForge 的 `sourceSets.main` 直接纳入 `core/src/main/java` 与 `core/src/main/resources`，因此平台编译也会验证 core 与对应 Minecraft 映射是否兼容；平台 `processResources` 在打包资源（含 viewer 脚本）缺失时直接构建失败。

core 的主包职责：

| 包 | 主要内容 |
|---|---|
| `world` | LOD server/engine/world、地形 chunk 与文件、平坦高度场、HYBRID 索引、mesh/tile、实体帧 |
| `body` | 物理实体形状、位姿、边界与表面补丁输入 |
| `surface` | 六面信号纹理、表面 texel、外露面、材质映射与二面角散射体提取 |
| `propagation` | 地形/动态遮挡、批量射线、首击、表面命中、穿透路径与自适应采样 |
| `sensor` | 波段、材质、射线预算、共享帧计时、延迟跟踪与测量质量 |
| `infrared` | IR profile、热源、辐亮度模型、图像查询、搜索、诱饵和补偿 |
| `radar` | 雷达签名、查询与功率模型、扫描、航迹、PPI、火控和主动导引 |
| `debug` | 独立预览、离线 viewer、Web API、压力测试和导引验证仿真 |
| `event` | 世界事件总线、锁定/RWR/武器结算事件与可取消拦截 Hook |
| `hud` | 中立 HUD 帧、绘制命令、包围盒投影、partialTick 插值、延迟回灌与基准 |
| `math` / `signal` | 后端中立的向量矩阵与基础面/雷达表面数据 |

## 3. 总体数据流

```mermaid
flowchart LR
    A["Minecraft / VS / 离线数据"] --> B["Forge 或 NeoForge 适配层"]
    B -->|"中立快照与增量更新"| C["LodWorldServer 更新队列"]
    C --> D["LodWorldEngine 按 worldId 路由"]
    D --> E["LodWorld 状态与版本"]

    E --> F["FlatHeightField / HybridTerrainIndex"]
    E --> G["DynamicOcclusionIndex"]
    E --> H["SignalTargetIndex / RadarTargetIndex"]
    F --> I["GeometryPropagationService"]
    G --> I
    H --> J["红外、搜索与雷达查询"]
    I --> J

    J --> K["自包含结果与计时/质量"]
    K --> L["游戏客户端 / Web viewer / 测试"]
    E --> M["SLMB/SLMT mesh 与 terrain tile"]
    M --> L
```

更新与查询采用不同语义：

- 状态更新通过 `LodWorldServer.submit` 或 `submitPriority` 进入有界队列。默认队列容量为 4096，每个 50ms tick 最多处理 2048 个更新；队列满时会计入 dropped updates。
- 遮挡、传播、红外和雷达查询是同步调用，直接经 server/engine 路由到目标 `LodWorld`，并从版本一致的不可变索引或快照计算结果。
- 世界状态使用并发容器和单调版本号。查询构造上下文时会核对版本；静态场景复用缓存，运动实体场景按捕获时刻重建必要快照，避免混用新旧几何。

## 4. LOD 世界与生命周期

### 4.1 顶层对象

- `SimlibCore` 持有默认 `LodWorldServer` 与 `LodDebugWebServer`，提供启动、调试 Web 启动、统一关闭入口和 `clearWorldStates()`（清空 engine 全部世界并停止调试 Web；平台在服务器停止事件中调用，避免静态单例跨存档累积地形与航迹）。
- `SimlibThreadBudget` 是全 mod 的线程总预算：总量经系统属性 `simlib.lod.totalThreads` 可调（默认 8、最小 3，`configure(int)` 运行时可改），分配固定两项保留——`LodWorldServer` 更新 worker 1 条、`LodTerrainFileStore` 落盘 1 条；调试 Web 请求池只在 `start()/stop()` 之间经 `webServerActive` 计入 clamp(total/4, 1..4) 条份额（池大小随预算变更监听器实时伸缩、核心线程 30s 闲置超时）；**其余全部给 `LodParallelism` 查询并行池**。显式覆盖仍有效：`simlib.lod.parallel=false` 与 `simlib.lod.parallelWorkers` 固定值优先于预算；查询池在预算之上仍受 CPU headroom 上限（`min(8, max(1, cpu-2))`）二次钳制。瞬时调试工具（guidance live tick）与 1–2 条 web accept 线程按设计不计入预算。`summary()` 输出全分配与池现状；`SimlibThreadBudgetTest` 守分配/钳制/再平衡/监听器行为。
- `LodWorldServer` 是平台层的首选入口：异步接收状态更新，同步代理查询，暴露队列与处理统计。worker 按 tick 捕获 `Throwable` 并记录 `lastFailure`/`lastFailureNanos`，`ensureWorkerAlive()` 可在 worker 意外死亡时自动重启（平台每 tick 调用一次），`stats()` 输出 `workerAlive/restarts/lastFailure`。
- `LodWorldEngine` 以 `worldId` 管理多个 `LodWorld`，负责地形文件根目录、世界创建/清理和 API 转发；`clear()` 一次清空全部世界。
- `LodWorld` 保存单个世界的地形、物理实体、玩家标记、热源、雷达签名、诱饵、控制器和各类版本缓存。`clear()`/`clearDynamic()` 统一清全部 gameplay 状态：五类雷达控制器（搜索/火控/主动/SARH/被动导引头）、干扰机、目标属性、雷达目标记忆、实体表面状态、轨迹历史、per-seeker 计数与结果缓存；注册表/配置类（`sensorMaterials`、`hooks`、`iffPolicy`）按设计保留。`clearSeekerState(seekerId)`（三层同步转发）回收单个 seeker 的 tick 计数、延迟估计与搜索结果缓存，`clearGameplayRadar(radarId)` 顺带调用一次；`SeekerResultCache` 按 (worldId, seekerId) 作用域索引查询且双层定界（≤256 scope × 每 scope ≤256 目标，按 tick 逐出），`SensorLatencyTracker` 估计表上限 1024 条（最久未见逐出）并支持 `forget/clear`。

### 4.2 版本与一致性

每个世界至少维护以下独立版本：

| 版本 | 变化来源 | 主要失效对象 |
|---|---|---|
| `worldVersion` | 任意影响世界输出的变化 | 结果快照和等待者 |
| `terrainVersion` | 地形 chunk/cell 的装载、更新或清理 | HYBRID 地形索引、地形输出 |
| `dynamicVersion` | 物理实体、热源、材质表面变化 | 动态 BVH、IR 目标索引、实体快照 |
| `radarVersion` | 雷达签名、雷达诱饵等雷达目标变化 | `RadarTargetIndex` 与雷达结果 |
| `sensorNoiseSeed` | 显式设置 | 确定性噪声与传播结果 |

`sensorFrameContext` 在捕获点收集版本、实体姿态和索引。静态场景可复用缓存；存在运动实体（线速度或角速度非零）时，会基于有效姿态生成同一捕获时刻的动态遮挡、信号目标和雷达目标快照——有效姿态 = `采样位姿 + 速度 × (捕获时刻 − 采样时刻)`，外推间隔钳制到 [0, 250ms]（详见 §6）。所有雷达与红外结果都携带对应版本，调用方可以识别过期数据。

### 4.3 实体帧

平台层使用 `LodEntityFrame` 与 `LodEntityTripleBuffer` 汇聚实体变化，避免在游戏 tick 中逐项阻塞 LOD 世界。普通实体可同步成体积热源或简化物理实体；玩家另以 `LodPlayerMarker` 提供可视化标记。

物理实体位姿经 `PhysicalEntityPoseInput` 进入更新队列。位姿可携带平台打点的采样时刻 `timestampNanos`（游戏刻内读取实体姿态的瞬间，`System.nanoTime()` 墙钟域）；库侧以它作为该位姿的时间锚（缺省退回队列到达时刻），捕获时按速度外推到查询时刻（§6）。`LodWorld.updatePhysicalEntityPoses` 可把同一平台帧的多实体位姿一次提交、只递增一次动态版本。Forge `VsShipSurfaceTracker` 以 latest-only 邮箱合并整帧位姿并走优先队列：worker 忙时旧帧被新帧覆盖，不再逐帧补播；位姿携带 VS `Ship.velocity`/`omega`（bounds 中心线速度另含 `ω×r`），可在游戏 tick 间连续外推。NeoForge `SableShipSurfaceTracker` 同样在采样点打墙钟时间戳并携带 Sable 速度量。

## 5. 地形管线

### 5.1 从 Minecraft 到中立快照

平台桥接层在区块装载或方块变化时复制必要的 section 状态，生成不含 Minecraft 类型的 `LodTerrainSnapshot`。Forge 除 BlockEvent 外还由 `LevelChunkMixin` 捕获活塞/模组等直接 `setBlockState` 变化（VS 船坞坐标排除，避免误灌成静态地形）。`LodTerrainSnapshotParser` 将其压缩成 4×4×4 的 `LodTerrainCell`；非空判定以真实占用块数为准，单个新方块不会因 1/64＜5% 被压成 `EMPTY`，而是由 2m `subcellMask` 保留；流体主导单元记为 `FLUID`+`WATER_ID`。增量删除最后一个 cell 时会显式移除已发布的空 `FlatHeightFieldRegion`，IR/遮挡不再残留旧地形。

离线场景可由 `AnvilTerrainLodBaker` 直接读取 MCA region。平台和离线入口最终汇合到同一 terrain chunk/file/world 管线。

### 5.2 存储格式

`LodTerrainFileStore` 支持：

- 单 chunk 文件：兼容 `.slod` / `.slob`，当前二进制魔数为 `SLOB`、版本 5；读取器仍接受版本 2–4，并把版本 4 中以 `SURFACE`+`WATER_ID` 存储的旧水单元自动迁移为 `FLUID`。
- region 文件：`.slor`，魔数 `SLOR`、版本 2；每个 region 为 32×32 chunk，并带索引表。
- 文件根目录按清洗后的 `worldId` 分区；加载接口支持全量、chunk 半径和方块半径筛选。

### 5.3 查询结构

`LodWorld` 同时保留 terrain chunk 数据和派生的平坦高度场：前者服务持久化、分页和渲染，后者服务低内存遮挡查询。

- `FlatHeightField` 以 2m subcell 列保存基础地形、悬空区间和需要精确表达的列/子格信息，内部按 **512×512 方块（256×256 个 2m 列）固定分区**（`FlatHeightFieldRegion`）：只有被数据触及的区才分配内存，远处孤立 chunk 不再放大内存跨度；单格地形改动只重建所属区（`LodWorld` 把脏 chunk 归并成 dirty region 集合一次性重建，`terrainHeightField` 整体 copy-on-write 不可变替换）。区序号上限 16384（约 8192 km 见方），超限时 `colIndex` 返回 -1 并记一次告警。
- `HybridTerrainIndex` 在 2m 精查前使用每区各自的 64m、16m 两级 tile max 粗筛；查询只读数组并使用线程局部 scratch；构建时保存所有非空区的联合包围盒用于快速拒绝。
- `terrainVersion` 改变后索引惰性重建；生产路径不使用旧 `TerrainOcclusionIndex`。
- `HybridTerrainRenderedCellParityTest`、`HybridTerrainIndexGapTest`、`FlatHeightFieldRegionTest` 和精确列测试用于守住渲染数据与遮挡数据的对应关系。

### 5.4 可视化输出

- `TerrainMeshBuilder` / `SlmbEncoder` 构建服务端网格二进制，浏览器只需上传顶点数据。
- `TerrainTileService` / `TerrainTileMeshBuilder` 输出 manifest 与可流式加载的 terrain tile。
- 水单元 `FLUID`/`WATER_ID` 在 `TerrainMeshBuilder` 与 `TerrainTileMeshBuilder` 中统一输出蓝色（RGB 52,105,178），平台与离线缓存无需额外配色逻辑。
- `SlmtEncoder` 提供 tile mesh 格式；`MeshCacheManager` 按版本缓存构建结果。
- Web API 暴露 terrain index、chunk、snapshot、visual、mesh、manifest 和 tile 等调试入口。

### 5.5 持久化回读（A+B 双路）

磁盘 `.slor` 数据经两条路径回灌内存，保证重启后传感器射线对上一会话勘测过的区域不再穿透：

- **方案 A：启动回读**。双平台 `ServerStartedEvent` 对每维度 `submit` 一次 `engine.loadCachedTerrainChunks(worldId)`（走 worker 队列串行执行，符合写路径线程契约，与 live 快照写天然排序），磁盘地形在玩家进入前回灌内存。开关：`-Dsimlib.lod.startupTerrainLoad=false` 关闭；`-Dsimlib.lod.startupTerrainLoadBlockRadius=N` 按原点半径（方块）封顶。回灌后 `terrainChunks` 与射线索引口径与上一会话一致。
- **方案 B：查询侧透明回填**。`LodWorldServer.tracePropagation` / `tracePropagationSurface` 完全 miss 时，沿 segment 做 16m chunk 网格 XZ DDA（上限 4096 格），经 `LodWorld.backfillPersistedTerrainAlongSegment` 把磁盘有据而内存缺失的 chunk 回填：`loadMany` 保证每个 region 文件最多读一次、`putIfAbsent` 保证不覆盖 live 数据、负缓存（65536 条，满则全清重学）记住磁盘无据 chunk 防虚空射线反复 stat 文件系统；回填数 >0 时重建不可变查询快照并重打一次。`-Dsimlib.lod.terrainBackfill=false` 关闭。engine/server 同步公开 `backfillPersistedTerrainAlongSegment` 供调用方显式使用。
- **live 语义边界**。`terrainLiveChunks` 集合区分 live 快照/增量编辑与磁盘回填；平台 bridge 的 `ensureChunk` 与 pending flush 用 `terrainChunkLiveSnapshotted` 判定——回填 chunk 立即服务射线但不抑制 live 重快照（sameContent 快照零版本 bump），陈旧持久数据不会在游戏实际加载该 chunk 后残留；`markDirty`/dirtyCell flush 仍以 `terrainChunkLoaded` 判定（回填数据是合法的增量载体）。
- **并发加固**。`rebuildTerrainRegions` 为 `synchronized`：回读线程与 worker 并发 rebuild 的 read-modify-write 互斥。
- **覆盖边界**：方案 B 只包两个单射线入口；`queryOcclusionBatch`/`querySurfaceBatch`/`traceSignalPath` 与 IR/雷达帧内射线不做 miss 重试（热路径，由方案 A 覆盖；A 关闭时这些路径仍只见内存地形）。`TerrainBackfillTest` 守 miss 回填重试命中、DDA 覆盖范围、负缓存、live 标记与 miss 保持。

### 5.6 地形内存压缩 compact

`LodWorld.compactTerrainMemory(store)`（engine/server 三层转发，`TerrainCompactResult{evictedChunks, persistedChunks}`）：把内存中的地形 chunk 工作集（shell chunk、每 chunk changeVersion、live 快照标记）一次性逐出，**保留 FlatHeightField 查询索引**——射线/IR/雷达查询零变化。百万 chunk 规模内存驻留约 -70%，compact 本身亚秒级。写入端点 `GET /api/terrain/compact?world=...`（写头保护，经 worker 队列执行）；benchmark `runRealBackendCeiling` 加 `--compactAfterLoad` 参数。

语义与前置：

- **落盘先行**：逐出前按 region 分组检查每个内存 chunk 的 region 文件条目，缺失者 `saveAll` 持久化（内存生成型世界如 benchmark `buildTerrain` 路径由此可恢复，独立单文件 legacy chunk 顺带迁入 region 文件）；持久化后复验条目存在，失败则拒绝逐出。已在盘上的 chunk 不重写。
- **逐出后写路径磁盘兜底（region 驻留）**：高度场 region 重建的 cell 收集源是内存 chunk，为避免"整区重建只看到局部 chunk 而抹掉同区其余高度场"，`terrainRegionsResident`（region 键集合，内存覆盖 ⊇ region 文件时标记）：`putTerrainCell`/`putTerrainChunk`/单 chunk 装载/方案 B 回填在重建前先 `ensureRegionResident`——region 文件缺失则零 IO 直接标记；存在则一次性读入整 region chunk（shell 化，边界环境 132 chunk 稀疏读提供提取上下文，与全量加载的 shell 逐位一致）并标记，后续编辑零 IO。`loadTerrainChunks` 批量装载后对脏 region 校验"内存 ⊇ 盘"并标记。
- **冷 cell 编辑合并基底**：`putTerrainCell` 遇内存缺 chunk 时基底从磁盘重读（region 驻留 shell，独立单文件再经 `store.load` 兜底，真虚空才退空 chunk），保证该 chunk 其余已持久化 cell 不丢。
- **消费面不变**：viewer tile/manifest 本就磁盘流式；`/api/terrain/index|visual.bin|mesh|chunks` 走 IncludingStored/磁盘优先；terrain 拍照导出（`/api/snapshot/terrain`）用 IncludingStored 保持导出可用；`terrainCells`/内存型 `terrainChunkInfoPage` 等纯内存调试面 compact 后返回空直到 region 被重新触达（文档化降级）。
- 接线：`GuidanceSceneController.start()` 在 .slor 装载后自动 compact（`-Dsimlib.guidance.compactAfterLoad=false` 关闭）；游戏运行时不自动 compact（按视距分页本就几十 MB）。最适场景：离线/guidance/超大半径 benchmark；持续全图乱编会按触付费逐渐装回内存。
- `LodTerrainFileStore` 的 region 索引头/单 chunk 读为缓冲流；`loadChunksSparse` 按 region 分组只读请求条目，供边界环等稀疏批量读。

## 6. 动态实体、表面与材质

动态目标的核心表示是 `PhysicalCubeEntity`，其形状、位姿和表面可通过三个中立输入分阶段维护：

1. `PhysicalEntityShapeInput` 注册实体 ID、本地边界与基础形状。
2. `PhysicalEntitySurfacePatchInput` 增量 upsert/remove 外露面，避免每 tick 重建完整纹理。
3. `PhysicalEntityPoseInput` 更新位置、旋转、线速度和角速度，可选携带采样时刻 `timestampNanos`（null = 锚定在队列到达时刻，向后兼容）；表面数据与位姿解耦。

**位姿时间锚与速度外推**：`LodWorld` 为每个物理实体保存位姿时间锚（`updatePhysicalEntityPose` 与 `applyPhysicalEntitySurfacePatch` 附带的位姿优先取输入的 `timestampNanos`，轨迹历史 `EntityTrajectoryHistory` 用同一锚记录）。捕获时刻 T 的有效位姿为 `pose(t_sample) + v × (T − t_sample)`：线速度外推位置、角速度外推旋转；外推间隔钳制到 **[0, 250ms]**——负值（时钟混域或未来打点）钳 0 绝不回推，实体停更/卸载时最多外推 250ms 后冻结不过推，上限可经系统属性 `simlib.entity.maxExtrapolateMs` 调整。`hasMovingPhysicalEntities` 判定为**线速度或角速度非零**，移动实体走逐捕获重建路径（缓存路径会冻结外推结果）。时钟域口径：所有世界的传感器捕获时刻恒为 `System.nanoTime()` 墙钟，因此位姿锚也必须使用墙钟——导引仿真世界同样如此（其场景逻辑钟只作噪声 epoch 与数据链/发射 TTL，不作位姿锚）。测试/仿真可用 `LodWorld.setPoseExtrapolationCapNanosForSimulation(0)` 冻结外推（位姿更新不受影响，仅 v×Δt 项归零），供精确断言消除墙钟抖动。`LodWorldEntityExtrapolationTest` 守外推、封顶、钳 0、退化与重采样边界行为。

`SurfaceTextureMapper` 是外露网格面进入六面信号纹理的边界：`mapGridFaceRect` 把每个方块的**完整 UV 足迹**按重叠面积光栅化到包围盒六面纹理，跨 texel 边界的面按面积比例分摊、未覆盖 texel 保持零值透明；`rawFacePlane`/`mappedDepth` 是面平面与内缩偏移的唯一口径，信号查询和显示重建都不再各自二次偏移。`FaceSignalTexture` 与 `SixFaceSignalTexture` 保存温度、辐亮度、材质、深度、覆盖率和雷达派生数据；`SensorMaterialRegistry` 把材质 ID 映射为不同波段的透射、反射和发射属性。实体同时保留权威 `rawFaces`：`SurfaceFacePatchBuilder` 先把它们按方向、平面、材质和温度合并为最大共面矩形（`SurfaceFacePatch`），近场 IR 与显示重建按 patch 投影——大甲板/侧舷是一个大面，空白包围盒区域不生成任何 patch，因此保持透明；`SurfacePatchAudit.comparePatches` 把理论六邻域外露面逐格与 patch 覆盖对账，报告缺失、多余、重复、跨虚空矩形、平面偏移和属性错配；远场雷达按距离与分辨单元足迹选择既有六面纹理 LOD。

信号源包括：

- 物理实体表面热源与雷达散射面。
- `VolumetricThermalSource` 和 `OmniThermalSource`。
- `RadarSignature`、`RadarDecoySource` 与 `IrDecoySource`。
- 调试用 `GlowingCollisionBox` 和离散 `LodBlock`。

Forge 的 `VsShipSurfaceTracker` 发现 VS 舰船，分批扫描方块外露面，限制每 tick 扫描和变更数量，再向 core 提交表面补丁与位姿；NeoForge 的 `SableShipSurfaceTracker` 对 Sable（1.21.1 的 VS 后继者）子层（sub-level）重复同一链路，实体 ID 前缀 `sable:sublevel:<uuid>`，方块坐标使用 Sable 场院区（plotyard）空间，位姿由 `logicalPose()` 映射到世界。两者共用 core 的表面补丁/位姿/RWR/IFF 入口，不重复造轮子。

## 7. 几何传播与遮挡

`GeometryPropagationService` 把地形索引、动态遮挡索引、世界版本、材质注册表和噪声种子封装成一次查询使用的不可变服务。

主要能力：

- `queryOcclusionBatch`：批量返回地形或动态实体首个遮挡命中。
- `tracePropagation`：返回首个传播命中。
- `tracePropagationSurface` / `querySurfaceBatch`：返回带表面法线、材质等信息的命中。
- `traceSignalPath`：按 `SensorBand` 处理有限层数的透射路径。
- `DynamicOcclusionIndex`：对物理实体构建 BVH。**面级终裁**：候选 AABB 后先求随姿态旋转的 OBB 区间，携带权威外露面的实体再以 `SurfaceFacePatch` 合并面（含 depth 内缩的偏移面）在局部空间做射线-面片求交作为终裁——命中点落在真实面上而非盒面，盒内无方块的区域（船头斜削、上层建筑空隙、甲板凹槽上方）不再遮挡瞄准线/视线；命中面经 `surfaceData` 直接报告面片法线/材质/温度。面片命中为双向（背面穿越同样遮挡）；射线允许端点恰在面上（面心探针场景，±1e-6 容差）；原点已在盒内的射线保持旧语义不与本实体碰撞。无 rawFaces 的实体（纯包围盒体、LOD_BLOCK、发光碰撞盒）保持 OBB 命中不变。面几何（`EntityFaceGeometry`：面片 BVH）按 (bounds, rawFaces) 身份 LRU 缓存 256 项——容量必须覆盖全场景带面实体，否则位姿驱动的顺序重建扫描会抖动缓存。**静态项缓存**：重建的位姿无关部分（ensureMapped 映射纹理、主材质、面片几何、局部中心）由每世界 `DynamicOcclusionIndex.ItemCache` 按四引用身份（bounds/rawFaces/texture/textureLods）复用（LRU 2048）——位姿更新共享全部引用故全命中，静态变更（重注册/表面补丁/雷达签名）自动失效；`-Dsimlib.sensor.entityStaticCache` 可关，`-Dsimlib.capture.debugTiming` 输出重建分段计时。代价：增量打补丁中的实体在完成扫描前只有已注册的面参与遮挡，盒不再兜底（VS/Sable 初始导入几秒内船体部分透明）。
- `AdaptiveRaySampler`：按目标表面与预算渐进采样，复用紧凑缓存并返回覆盖质量。

硬射线预算不会被简单解释为"未检测"。`SensorMeasurementQuality` 显式携带 `budgetExhausted`、采样覆盖率、置信度、已用射线和上限，供调用方区分负结果与预算不足。

## 8. 红外系统

### 8.1 图像查询

`IrSeekerFrameQuery` 定义 seeker 位姿、视场、距离、图像宽高、目标/采样/射线预算、源实体、遮挡阈值、`IrSensorProfile` 和噪声 epoch。默认 profile 为 gameplay-balanced LWIR，也提供 MWIR 配置。`InfraredSeeker` 维护 n×n CPU 分辨率上限：**4×4 至 1024×1024**，完整采样射线预算为每像素一条、最高 1024²=1048576 条；网页 `/api/sensor/frame` 与 viewer 的 IR n×n 输入同步接受该上限。viewer IR 选项卡提供临时 **white bg** 调试开关：只把 radiance 与 background 矩阵相同的真实背景像素显示为白色；冷于背景的实体面仍按自身绝对辐亮度显示，不修改后端矩阵和导引头物理。

`IrSeekerFrameQueryEngine` 的主要步骤：

1. 从 `SignalTargetIndex` 按距离、视场与代理信号选择候选。
2. 将物理表面、体积热源、全向热源和 IR 诱饵投影到图像。
3. 通过共享传播服务检查地形与动态遮挡。
4. 应用波段辐亮度、大气传输、背景和确定性探测器噪声；近场精确面按 `Lsurface = transmission × Lbehind + (1-transmission) × (emissivity × Lblackbody + (1-emissivity) × Lenvironment)` 合成表观辐亮度，其中 `Lenvironment` 是 profile 的局部漫反射环境基线，只有材质显式声明的红外透射率才允许后景进入船面；维护可见率只衰减覆盖率，并以每像素 4×4 子采样的独立射线—面平面交点保留各样本最近面，避免相邻前景 patch 无法撤销后方热面所造成的方块状漏色。带权威 `rawFaces` 的实体包围盒只作为传播加速和遮挡代理：背景射线必须穿过代理继续取得后方地形、海面或天空，随后仅由精确 raw face 把船体合成到该背景上。
5. 返回辐亮度矩阵、背景矩阵、目标/采样/射线统计、诊断、版本、计时与测量质量。

`IrSeekerFrameResult` 同时提供原始 radiance 和扣除背景后的 contrast 指标；质心、离轴角和矩阵统计都从结果对象计算，不要求显示层重新理解物理模型。

**IR 帧分段计时开关**：`-Dsimlib.ir.debugTiming=true` 时引擎按查询累计输出八段墙钟均值（candidates/pixel-rays/occlusion-batch/background-passes/accumulate/maintenance/early-out/project-synthesize），默认关闭零开销；`runIrFrameStressBenchmark` 任务另加 `-PirDebugTiming=true` 转发，并新增 indexMs/irMs 分段统计（经 `SensorFrameTiming` 拆分索引构建与红外段）。

**探针共享点云与 tier-1 射线**：IR maintenance 探针的两处纯性能设计，输出逐位不变（`IrProbeCloudEquivalenceTest` 守等价）。① `RadarHullLinkProbe.rawFaceWorldCloud` 把逐实体世界面心+法线点云（每面 6 double）抽为纯位姿函数，`IrProbeCloudCache`（每批一份、LRU 192、锁内首算防并行重复计算）让一个批内全部 seeker 复用同一实体点云，`samplePointsSpread` 4 参重载从云执行完全相同的选择（cull/排序/3×3 分桶不变）；② 探针与早退 AABB 射线改走 `GeometryPropagationService.traceFirstOcclusionBatch`（tier-1：同一段测试、免 hit 位置 Vec3d/材质查找/surfaceData 面片二次求交），`recordMaintenance` 只消费 `OcclusionHit`（blocked/type/id）。

### 8.2 搜索与延迟补偿

`SeekerSearch` 是预算化的接触搜索入口，使用 `CandidateProvider`、`VisibilityEstimator` 和 `SeekerResultCache`，支持 SEARCH、ACQUIRE、TRACK、LOST 等模式。它与 IR 图像帧并存：前者输出接触列表，后者输出二维传感器图像。

**接触级视线**：`SeekerContact` 除无符号 `angleErrorRadians` 外携带 `lineOfSight`（seeker→目标中心的单位向量）、`signedAzimuthRadians`、`signedElevationRadians`（雷达同口径姿态基：right = up×forward，azimuth = atan2(side, ahead)，正方位为右舷）；生产路径全部携带，下游导引头不需要从 renderSnapshot/质心反推视线。旧构造器兼容（LOS=null、角度 NaN）；`aged()` 透传。`/api/seeker/search`、IR 录制器 JSON 同步输出这三个字段（NaN 角度序列化为 null，不伪造成 0）。

**探测器灵敏度进入查询**：`SeekerQuery` 有 `noiseFloorSignal`（噪声底，与 thermalSignal 同单位）与 `minimumSnr`（检测 SNR 门限）两个参数（默认 0 = 旧行为不变）。`CandidateProvider` 在候选阶段直接丢弃 `thermalSignal < noiseFloorSignal × minimumSnr` 的候选——热噪声目标不再消耗 maxCandidates 名额或精化射线预算；TRACK 锁定目标豁免（跟踪语义优先于灵敏度门）。`SeekerResultCache` 的缓存匹配同步携带 noiseFloor/minimumSnr/halfAngle/maxRange，不同灵敏度的查询不会互串缓存。`/api/seeker/search` 接受同名查询参数，web 接触 JSON 另补 `rawThermalSignal`（供下游自行算 SNR）。

`EntityTrajectoryHistory` 保存有限轨迹样本。`IrLatencyCompensation` 根据 `SensorLatencyTracker` 的历史 EWMA 将 seeker 平台和目标外推到预计交付时刻；调用方可在真实显示或网络交付后调用 `recordIrOutputDelivery` 回灌端到端时间。

## 9. 雷达系统

### 9.1 单次雷达查询

`RadarQuery` 同时区分：

- `halfAngleRadians`：候选粗选锥。
- `beamAzHalfWidthRadians` / `beamElHalfWidthRadians`：实际二维波束半宽。
- 功率、收发增益、波长、噪声、最小 SNR、波形和预算。
- 平台速度、源实体、遮挡阈值、`RadarSensorProfile` 与噪声 epoch。

`RadarQueryEngine` 从 `RadarTargetIndex` 取候选，计算表面 RCS、方向图、可见面积、1/r⁴ 单站功率、多普勒、FMCW 测距、杂波掩盖、反射/多径和诱饵。二维高斯方向图在单轴一个 3dB 半宽处降至 0.5，粗选锥内但波束外的目标不会获得完整照射。

雷达目标可携带独立的中立身份属性（`RadarTargetAttributes`：阵营、目标类型、威胁等级和显示名）。平台层通过 `putRadarTargetAttributes` 按实体 ID 写入；Forge 侧由 `VsShipSurfaceTracker` 每秒同步一次舰船属性，中立映射规则收口在 core 的 `RadarTargetAttributeClassifier`（载人船体报 `FRIEND`，其余 `UNKNOWN`，威胁度按船体体积归一化），属性随 `RadarTargetState`、`RadarEcho`、`RadarTrack`、detection 与网页 `targetField` 贯穿；火控与主动导引头按 IFF 规则拒绝锁定友军，搜索仍保留友军航迹用于态势显示。

扩展目标不再压成一条横线或一个质心。`RadarScatterCellBuilder` 从权威外露面或六面纹理 LOD 构造查询相对散射叶片，先用局部角域 z-buffer 只消除船体自身真正重叠的后层面，再按距离、方位和俯仰分辨单元守恒合并 RCS，单目标最多输出 64 个单元。每个单元分别执行外部 LOS、二维方向图、双径因子和功率计算；最强的至多 4 个单元还可执行二阶反射，因此船体质心落在双径零点时不会把整个船同时归零。

检测门限允许最强散射单元或整船积分触发，但上报给航迹的距离和角度使用同一目标全部未掩盖单元的 RCS 加权质心，避免最强亮点切换时锁定框在船体单元间跳动；航迹管理器再对同一实体施加分辨单元级测量门控，超限的新亮点按 coast 处理而不是立刻吸附。

移动平台上的雷达支持参考系补偿：`RadarQuery` 携带 `RadarReferenceFrame`，查询仍从当前位姿发射和选波束，但回波、扩展单元、检测与显示场统一折算到参考原点与参考朝向，避免平台平移或旋转把静止目标扫成斜线、造成距离闪烁。搜索雷达按扫描起点锚定参考系，火控与主动导引头在锁定建立时锚定，并在目标切换或失锁时重置。

地杂波的竖直射线只负责定位地表列，随后必须通过雷达到地面的真实斜视首击，山脊和动态实体因此能遮住后方地杂波。杂波按距离/方位单元加入确定性材质散斑，水面附加确定性多普勒展宽。目标的每个扩展单元在自己的距离/方位邻域与杂波竞争；仅当全部单元都失效时目标级 `clutterMasked` 才置位，检测阶段对未掩盖单元做非相干聚合并保留最强独立亮点，多径按反射距离单元分组。

当前结果包括：

- `RadarEcho`：目标级回波、方位/俯仰、距离、速度、功率、SNR、可见性、反射与扩展目标单元；每个 `ExtentCell` 独立携带方位、俯仰、距离、总/直达/反射功率、反射距离和杂波掩盖状态。
- `RadarDetection`：处理后的直接、多径或诱饵检测。
- `beamRangeProfile`：当前波束若干子束/俯仰射线的首击距离、功率、遮挡类型和 ID；山脊或船体自身会成为距离单元回波。
- `SensorMeasurementQuality` 与候选、评估、射线、缓存命中和版本统计。

`RadarVisibilityCache` 对原点按 32m 网格量化，并缓存粗目标门与逐散射单元的 LOS、双径和反射结果；预算不足的未采样单元记为低置信度未知，而不是直接当成未命中，调用方可从测量质量识别预算耗尽。

检测与电子战：`RadarSensorProfile` 支持 HPRF/MPRF/LPRF 距离/速度模糊解算与 CFAR 自适应门限，`gameplayBalanced()` 与 `GameplayRadarProfile` 的三个出厂 profile 均默认开启 CFAR；`RadarJammerSource` 抬高噪声底、触发距离/速度波门拖引，检测与回波携带 `jammingPower/jammed/rangeGatePull/velocityGatePull` 字段。`recordRadarOutputDelivery` 与 `predictRadarTargetForDelivery` 把雷达航迹外推到真实交付时刻，对齐 IR 延迟链路。

### 9.2 扫描、PPI 与控制器

- `RadarScanScheduler` 按扫描间隔复用 held frame，并维护扫描级 PPI 持久单元。
- **目标不进入余晖**：`RadarPpiField` 与 `RadarScanScheduler` 的持久场只保留环境/杂波残影，只能通过 `decayTo(nowNanos)` 按 3 秒时间常数衰减（最多 8192 格，输出每格 `ageMs`），向该场写入目标回波的入口已删除，因此船只随检测出现和消失，不会在扫描线后拖出缓慢消逸的残影。
- **船只显示元素独立于余晖层**：`RadarDisplayProjection.spans(query, result, azOffset, elOffset)` 在 core 侧把每个通过处理门限的检测连同其存活的 `ExtentCell` 聚合成一个 `RadarTargetSpan`（min/max 方位、俯仰、距离、功率、SNR、cellCount）：无历史、无衰减、逐帧重建。投影不按波束半宽做角度门限：单元角度是扫描锚定参考系的绝对角（可达 ±45°），波束偏离中心时整条船不会被误删、屏上横坐标角度与实际扫描几何一致。`SearchRadarFrame.targetSpans()` 携带该列表，网页 `targetField` 与游戏 HUD 共用同一投影。
- **整船一体化绘制**：`RadarEcho.HullExtent` 由 `RadarQueryEngine` 按目标的**全部散射单元几何**（包括本次驻留未照亮的）在参考系下量出方位/俯仰/距离轮廓，`RadarDisplayProjection` 用它作为 `RadarTargetSpan` 的绘制跨度，功率、SNR、距离与质心仍只来自被照亮单元——一旦检测到船体就直接出整条线，不随扫描逐步展开。多径（MULTIPATH）检测不套用轮廓，仍按反射单元几何绘制。
- **目标元素保持 3 秒**：`RadarTargetSpanRetention`（默认 `DEFAULT_HOLD_NANOS = 3s`）按 `sourceId|kind` 保留每个目标**最新一次检测的 span 原样**：新检测直接替换旧元素并重置计时，超过保持时间一步删除。保持不是余晖：期间不变暗、不拖尾、不修改几何，目标也仍不进入 `RadarPpiField`。`SearchRadarController` 在新帧和 held 帧（`held(timestamp, heldSpans)`）都让该层老化；网页层按 `radarId` 各自持有一份保持状态。
- **强制连通探针**：仿 RWR 足迹规则，`RadarHullLinkProbe` 在散射单元全部落空（自遮挡、预算耗尽、LOD 过粗、双径零点）时发射最多 12 条探针射线；探针取自与散射同源的几何（有权威外露面时取面心并包含 depth 内缩，纯包围盒实体才退回盒心/面心/八角）、背面剔除、按近远排序，任一探针可见即以保守整船回波（confidence 0.35）输出；因为不探包围盒外壳，被遮挡物完全遮蔽的船体仍然保持未检测。
- `SearchRadarController` 不向 PPI 写入回波，只调 `ppiField.decayTo(now)` 并输出 `targetSpans`；`SingleTargetTrackCore`（火控与主动导引头）同样只衰减不写入。
- `SearchRadarController` 使用方位快轴、俯仰慢轴的逐行光栅扫描；相邻行反向扫方位，行边界连续，俯仰只在一行结束后步进。
- 搜索、火控与导引头支持 `RadarOperatingMode`（SRC/PD/HDN/ACM）与 `RadarScanPattern`（RASTER/WIDE/NARROW/VERTICAL）配置；模式通过 `GameplayRadarProfile` 注入并在查询结果中携带。搜索控制器按模式施加后端速度门（PD 5 m/s、HDN 15 m/s），火控在 ACM 下用采集锥并略微放宽锁定门限；模式切换不重建底层物理 profile。
- `RadarTrackManager` 管理捕获、维持、coast 和航迹容量。
- `FireControlRadarController` 与 `ActiveRadarSeekerController` 只输出锁定状态与原始测量：`RadarTrack`（方位/俯仰/距离/径向速度/SNR/置信度）加纯视线方向 `targetDirection`（指向目标当前位置的单位向量），**火控解算、提前量、比例导引等预测类输出全部不在 core**（`FireControlSolution` 与 `RadarSeekerGuidance` 已删除），预测与制导律由下游玩法模组承担；coast 期间只保留航迹、不输出外推方向。火控与主动导引头复用 `SingleTargetTrackCore` 共享的窄波束单目标锁定核心，控制器只保留各自的候选与输出语义；搜索、火控与主动导引头都通过 `RadarReferenceFrame` 做平台运动补偿，三类控制器共享 profile、查询与 PPI。
- **半主动（SARH）与反辐射导引头**：`SemiActiveRadarSeekerController`（SEMI_ACTIVE_SEEKER profile）无发射机，在指定目标上接收火控雷达锁定照射（`lockIllumination` 发射）溅射的能量，双基地 SNR 门 + 双腿 LOS（照射腿与接收腿都走 `PropagationFilter.ignoring` 忽略目标船壳），输出纯视线与航迹；`PassiveRadarSeekerController`（PASSIVE_SEEKER profile）对发射源自由空间功率探测（P×100/R_km²、锁定照射×1.5 优先）、友军过滤、弹到发射源 LOS 探测，舰船载雷达源解析到母舰。`LodWorld.updateSemiActiveRadarSeeker`/`updatePassiveRadarSeeker` 经 `RadarFrameAccess.passiveAccess` 注入发射表/目标表/LOS，引擎/服务器层同步转发。`GuidanceLiveDriver.emitVesselRadars` 使导引世界每艘舰/坦/机以 1Hz 发出真实发射源信号（HOSTILE 阵营），反辐射弹因此有目标。出厂 profile：`semiActiveSeeker()`（20° 采集锥）与 `passiveSeeker()`（30° 采集锥/25km）。
- **雷达测角噪声**：主动雷达、SARH、反辐射三类导引头的 `LodRadarSeeker`/`LodSarhSeeker`/`LodPassiveRadarSeeker` 均加入 `SeekerAngleNoise` 确定性逐帧角度抖动（幅度 2.8e-3 rad，同帧可复现，逐帧去相关）；红外导引头经辐亮度矩阵的探测器噪声本为真实噪声通路。
- **火控数据链（信息平台）**：`RadarDataLink` 是每世界一份的共享上行总线，`DataLinkMessage` 携带雷达 ID、目标 ID、世界坐标位置/速度、质量与发布时刻；`LodWorld.updateFireControlRadar` 在 `SINGLE_TARGET_TRACK` 时按请求平台时钟自动发布，并顺带用同一时钟清理过期（逻辑时钟世界不会误清）。接收方按目标 ID 调频率，多雷达报同一目标时取最新（≤3 秒 TTL 与发射老化同口径）。`DataLinkMessage.extrapolatedPosition` 用报文速度外推，填补上行间隙。`LodWorld`/`LodWorldEngine`/`LodWorldServer` 三层同步暴露 `radarDataLink()`/`radarDataLinkLatest(targetId, now)`/`pruneRadarDataLink(now)`；`radarDataLink.clear()` 随世界清空。调试端点 `GET /api/radar/datalink`。
- 火控与主动导引头锁定后使用 `TrackIlluminationPattern` 连续照射：围绕预测视线执行四个窄子波束查询，按目标合并回波与检测，并按子波束功率差反馈波束中心（照射足迹不写入 PPI）；搜索雷达不参与照射，后续相控阵可替换该照射层。
- `LodWorld` 持有共享 `RadarTargetMemory`：每次传感器帧捕获记录全部雷达目标的世界坐标轨迹，搜索、火控与导引头共用；照射中断时按绝对坐标记忆外推航迹，目标重新出现时直接续接，不再因短暂停止照射而丢失。
- **生命周期回收与逻辑时钟**：`RadarWeaponChain` 对 IMPACT/MISS/FUEL_EXHAUSTED 终态保留 10 秒后由 `pruneCompleted(nowNanos)` 移除（`updateGuidance` 入口顺带清理，不依赖外部定时器）；`RadarTargetMemory` 对 60 秒未观测的航迹由 `pruneStale(nowNanos)` 丢弃（传感器帧捕获时顺带清理）；IR/雷达诱饵由 `LodWorld` 记录写入时刻，`pruneExpiredDecoys(nowNanos)` 按 `ageSeconds + 流逝时间 >= lifetimeSeconds` 判定过期并从索引移除（IR 走 `dynamicVersion`、雷达走 `radarVersion`）；launch/finish/worldTrack 的时间参数为调用方传入的逻辑时钟，不依赖 `System.nanoTime()` 墙钟。`LodWorld`/`LodWorldEngine`/`LodWorldServer` 三层同步暴露 `pruneRadarWeapons` / `pruneRadarTargetMemory`。
- 共享记忆同时维护每目标一条世界坐标 Track File（`RadarWorldTrack`），按目标 ID 融合并记录最后观察雷达；火控与主动导引头锁定新目标时自动生成 `RadarTrackHandoff`（ACTIVE/COMPLETE/REJECTED），交接过程目标 ID 不变、航迹不重置。网页 fire-control/seeker API 回传 `handoff` 字段。
- `RadarWeaponChain` 提供发射许可（校验火控锁定 `locked` 与 IFF）、中制导/末制导状态机（MID_COURSE/TERMINAL，1500 m 内或显式请求触发末制导交接）与命中/脱靶/燃料耗尽结算，**不计算任何制导量**；`RadarRwrSensor` 把发射功率与几何转换为威胁告警（含锁定信号）。`LodWorld`、`LodWorldEngine`、`LodWorldServer` 均暴露对应入口。
- **事件总线与拦截 Hook**：core 的 `event` 包把领域状态跃迁以不可变事件外发——`RadarLockEvent`（火控/主动导引头锁定 ACQUIRED/SWITCHED/LOST 边沿，含控制器移除）、`RwrAlertEvent`（标记接收天线逐发射源 RAISED/CLEARED 边沿，持续照射不重复发，天线消失全部 CLEARED）、`WeaponResolveEvent`（IMPACT/MISS/FUEL_EXHAUSTED 结算，含燃料耗尽路径）。每世界一个 `SimlibEventBus`（有界 4096，满则丢弃并计数，产生线程零阻塞；容量检查与 pendingEvents 用 `AtomicInteger` 镜像计数，O(1)），core 只 emit 从不回调下游；`LodWorld`/`LodWorldEngine`/`LodWorldServer` 暴露 `eventBus()`/`hooks()`/`drainAllEvents(sink)`，由平台在游戏主线程 tick 边界 drain 派发。可取消拦截走同步 Hook（三类）：`SimlibHooks.onWeaponResolve` 注册 `WeaponResolveHook`（武器结算前内联派发，`setCanceled(true)` 否决结算且不产事件；另可 `setOutcome` 在终态间改写结算——如 IMPACT 降为 MISS，非终态拒绝——并 `attachPayload` 把下游数据带进 `WeaponResolveEvent.payload`，旧五参构造器保留、payload 为 null）；`onRadarLock` 注册 `RadarLockHook`（火控/主动导引头锁定 ACQUIRED/SWITCHED 提交前否决：否决即控制器 clear 强制重获、不产锁定事件、不上行数据链、发射记录为非锁定照射，返回结果剥离为无锁——mode 退 SEARCH/SEEKER_SEARCH、track/direction/targetId 置空、status 追加 "lock vetoed"；LOST 不可否决；否决不防重捕，每次重获都会重发 Hook，监听器应按 (radarId, targetId) 判决而非计数）；`onRadarLaunch` 注册 `RadarLaunchHook`（发射入链前的权限点，`cancel(reason)` 否决则武器不入链、返回带原因的拒绝结果，内建 locked/IFF 校验对放行的发射仍生效）。派发护栏：逐监听器 try/catch fail-open（异常不视为否决、不阻断跃迁），单监听器超 `simlib.hooks.slowWarnNanos`（默认 1ms）记 warn 带类名；监听器契约：快速、不阻塞、不回调 core 写路径/传感器查询。SARH/被动导引头不经 lockMap 锁定体系，不走锁定 Hook。边沿检测状态随 `clearGameplayRadar(s)`/`clearRadarWeapons`/世界 `clear()` 清理，事件总线随世界清空。`RadarEventAndIffTest` 与 `RadarHookExtensionsTest` 守住全部行为。
- **IFF 策略化**：二值友/敌判定从静态枚举逻辑抽为可注入 `IffPolicy`（`isLockable` 锁定/发射门、`isFriendlyEmitter` RWR 敌我、`isThreatEmitter` 反辐射目标）；默认 `FactionIffPolicy` 完全复现旧 `TargetFaction` 枚举行为，`RadarIff` 静态入口保留并委托默认策略。`LodWorld.setIffPolicy(policy)` 每世界安装：火控/主动/SARH/反辐射四个控制器构造时注入 `Supplier<IffPolicy>` 逐次更新查询（换装即时生效），武器链与 RWR 传感器同步切换；多方联盟/动态声望由下游实现接口表达。
- 发射源闭环驱动 RWR：`updateSearchRadar` / `updateFireControlRadar` / `updateActiveRadarSeeker` 每次更新都向世界写入一条 `RadarEmission`，火控进入 `SINGLE_TARGET_TRACK`、导引头已锁定时置 `lockIllumination`；`radarEmissions(referenceNanos)` 按 3 秒 TTL 相对最新发射时间戳老化（不使用 `nanoTime`，逻辑时钟世界同样正确过期），`updateRadarWarnings(receiverId, ...)` 按接收机分别求解并可排除自身雷达 ID。
- 每条 `RadarEmission` 还携带当前波束指向、波束半角、发射方阵营与源实体 ID：搜索用 `RadarBeamPointing.of(forward, up, scanAzimuth, scanElevation)` 记录扫描指向，火控与导引头按航迹指向记录，锁定时用 track 波束半角、否则用捕获波束半角，阵营取自 `radarTargetAttributes` 中源实体的身份。因此发射源足以判定「某次扫描是否真的扫到某个点」。
- **RWR 接收方块标记链路**：平台可用 `putRadarRwrReceiverMarker(RadarRwrReceiverMarker)` 把船只上的某个方块或空气单元标记为接收天线。标记以 body-local 坐标保存（`hostEntityId` 为 null 时即世界锚定绝对坐标），`radarRwrReceivers()` 用宿主实体当前位姿（`rotationMatrix` 与 `bounds().center()`）解析为 `RadarRwrReceiver` 世界坐标，宿主消失或标记 inactive 时自动不再接收。`updateRadarRwrAlerts(receiverId, ts)` / `updateRadarRwrAlerts(ts)` 走 `RadarRwrSensor.evaluate`，按 **波束命中 → 视线 → 敌我 → 功率 → 波段** 顺序判定并产出 `RadarRwrAlert`（verdict 为 `ALERTED`/`NOT_ILLUMINATED`/`OCCLUDED`/`FRIENDLY_EMITTER`/`BELOW_SENSITIVITY`/`OUT_OF_BAND`，仅 `ALERTED` 携带 `RadarRwrWarning`）。命中判定用 `beamHalfAngleRadians` 加 1.5° 边缘容差；视线判定按 `RadarRwrFootprint` 的天线方块足迹采样：以标记方块为中心的六个面各取 5 个探针（四角加中心共 30 个，随船体旋转），每个探针向发射源连一条 `tracePropagation` 射线，被遮挡的探针剔除，任一探针可见即判定波束物理到达（细杆或地形边缘只遮住方块中轴时不再误杀整个天线）；判定仍忽略发射方与接收方各自的船体，否则天线永远被自身船壳遮挡；emitter 与天线同属一条船时不产生评估。`RadarRwrSensor` 同时保留全向旧入口（`update(...)`）供 HUD 与 viewer 的粗显示使用，两条入口互不影响。

### 9.3 客户端显示边界

服务端除原始回波、检测和 range profile 外，还回传四组权威显示字段：`instantaneousField` 把通过处理门限的直达、诱饵和多径检测投影回真实扩展单元（逐格诊断与旧帧兼容路径），`targetField` 按 sourceId 聚合出每个目标当前帧的连续跨度（min/max 方位、俯仰、距离、功率、SNR），`persistentField` 是后端已完成空间量化与衰减的 PPI 残影、**只含环境与杂波、不含任何目标**，`clutterField` 是后端最终 96×64 杂波栅格的 u8 Base64 编码；`displayGrid` 同步给出方位、俯仰与距离单元尺寸。`targetField` 的绘制跨度是**整船轮廓**（`RadarEcho.HullExtent`，由全部散射单元几何量出），所以一旦检测到船体就直接出整条线而不随扫描逐步展开；后端 `RadarTargetSpanRetention` 使每个元素在最后一次检测后**保持 3 秒**（新检测替换并重置计时，超时一步消失，期间不变暗也不拖尾）。**船只是独立于余晖层之外的矢量元素**：Web viewer 的 `drawRadarTargetVectorLayer` 把每条 `targetField` 跨度画成一整条矢量绿色横线，游戏 HUD 用 `HudLayer.RADAR_TARGET` 层消费 `SearchRadarFrame.targetSpans()` 发出 `HudLineCommand`；两端都不给目标加衰减或拖尾，目标随检测出现和消失。`clutterField` 的后端缓存身份只由 `worldId` 与取整 `maxRange` 组成，**不随平台位移重置**，仅 key 或 `terrainVersion` 变化才置 `clutterReset`，因此移动中的杂波与静止时同样平滑衰减。Web viewer 只做坐标到像素和颜色映射，不从聚合检测画横线、不重建扩展目标，也不在 JavaScript 中复刻杂波、单元尺寸或持久化算法；雷达内部模型变化统一收口到服务端显示字段。

网页调试端除单帧雷达 API 外还提供面板与写入入口：`/api/radar/world-tracks`、`/api/radar/rwr`、`/api/radar/rwr-receivers`、`/api/radar/rwr-alerts`、`/api/radar/weapons`、`/api/radar/weapon/launch|guide|finish`、`/api/put/radar-jammer`、`/api/remove/radar-jammer`、`/api/put/rwr-receiver`、`/api/remove/rwr-receiver`；`/api/radar/frame` 与 `/api/radar/fire-control` 接受 `mode`、`pattern`、`pulseMode`、`cfar` 等参数并回传后端实际生效值。viewer 雷达选项卡对应提供 PRF、CFAR、IFF、干扰、发射与 `rwr block` 控件（在相机处标记一个世界锚定接收方块），HUD 叠加 `RWR-BLK` 行直接渲染后端 verdict、接收功率与波长，模式相关的速度门限、杂波抑制和模式文字全部读后端 `operatingMode` 而非本地下拉框状态。

权威字段、衰减口径、`clutterReset`、签名校验和"虚空通道"约束详见 [雷达客户端显示契约](docs/radar-client-display-contract.md)。Web viewer 是该契约的参考实现。

## 10. 共享传感器帧与并行

`LodWorld.querySensorFrame` 在一个捕获点创建统一上下文，再依次批量计算雷达和红外：

```text
captureNanos
  -> 捕获实体姿态与轨迹
  -> 构建/复用 terrain、dynamic、signal、radar 索引
indexReadyNanos
  -> 批量雷达
radarCompletedNanos
  -> 批量红外与延迟预测
irCompletedNanos / outputNanos
```

雷达和红外批量查询都使用 `LodParallelism.mapOrdered`，并行分段数由 `SimlibThreadBudget.queryWorkers()` 决定（总量 `simlib.lod.totalThreads` 默认 8 扣除更新/落盘/web 份额后的剩余，仍受 CPU headroom 上限钳制；`simlib.lod.parallelWorkers` 可直接固定），并保持输入输出顺序。共享帧保证两类传感器看到相同的世界、地形和动态版本，也避免为每个 seeker 重复构建索引。

`SensorFrameBatchResult` 返回两个有序结果列表和 `SensorFrameTiming`；后者可直接拆分索引、雷达、红外与全链路耗时。

## 11. 平台接入与调试

### 11.1 Forge 1.20.1

- `SimlibForgeMod` 管理 core 启停、服务器 tick、实体帧、区块装载和方块变化；worldId 按维度派生（`SimlibWorldIds.of(level)`，如 `minecraft_overworld`），主世界与下界不互相覆盖；`ServerStartedEvent` 对每维度经 worker 队列提交一次持久地形启动回读（方案 A，见 §5.5），服务器停止时调用 `SimlibCore.clearWorldStates()` 并清理 terrain bridge 的 level-bound 待办；IR 录制器按维度分开。实体差分哈希/玩家集按 worldId 分桶。普通实体由 `EntityJoinLevelEvent`/`EntityLeaveLevelEvent` 注册表维护：join 后逐 tick 刷新在区实体位姿，任何 leave（包括 `UNLOADED_TO_CHUNK`/`UNLOADED_WITH_PLAYER`）都在下一 LOD 帧删除，区块重载再由 join 重新注册，因此 LOD 不长期保留脱离游戏加载区的冻结实体；`/simlibtick` 重开后一次 reseed 兜底，停服清表。VS 舰船走独立物理注册表。
- `MinecraftTerrainLodBridge` 负责已加载 chunk 快照与增量 cell 更新，worldId 全部由 `ServerLevel` 现场派生。游戏运行时直接在主线程按 4ms/最多 4 chunk 的预算复制 `LevelChunk` 中立快照，worker 只发布内存状态并异步持久化；pending 每次选离本维度玩家最近的 chunk，视距 32 一次登记约 5000 chunk 时也先让当前画面就绪，再后台补远区。不为每个 chunk 排队读取 MCA 或遍历 region；离线/预烘焙 API 保留。
- 设备方块：`simlib:radar_antenna`（搜索）、`simlib:fire_control_radar`（火控）、`simlib:rwr_antenna`（RWR 接收天线，已加入 `simlib:rwr_receiver` 方块 tag，自动接入 VS 告警链路）。`SimlibRadarBlockEntity` 用 `saveAdditional/loadAdditional` 持久化 `radarId/profileId/powered/operatingMode`；`radarId` 默认 `block:<worldId>:<x,y,z>` 跨存档稳定；方块加载/卸载/破坏时注册或移除 RWR 接收标记，方块本身即 marker 的存档，控制器与航迹等瞬态不存档。
- `VsShipSurfaceTracker` 同步 Valkyrien Skies 舰船表面、位姿、IFF 与 RWR 标记。实时源是 VS `loadedShips`，每 4 tick（约 200ms）发现一次；连续 5 次缺席后约 1s 回收。初始导入按全局 4ms/最多 8192 块预算、多船轮转扫描。每 tick 按 `(level,chunk)` 缓存 chunk：先 `getChunkNow`，仅当 VS `getShipObjectManagingPos` 确认 loaded 船拥有该 chunk 时允许一次 `getChunk` 回退，后续方块/邻居全部直读缓存 `LevelChunk`（VS 已加载船坞 chunk 可能不出现在原版 `getChunkNow`）。事件去重、必要 upsert、优先补丁、latest-only 批量位姿和真实速度保持不变；逐面 JSON 仅 `ir-record` 开启。
- **平台事件派发**：`SimlibEvents.register(事件类型, 监听器)` 是下游模组订阅 core 世界事件的门面（CopyOnWrite 注册表，返回 AutoCloseable 注销句柄）；服务端 tick END 阶段在 `VsShipSurfaceTracker.tick` 之后调用 `lodServer().drainAllEvents(SimlibEvents::dispatch)`，**保证全部监听器运行在服务器主线程 tick 边界、无 core 锁持有**，可直接调语音/粒子/记分等 Minecraft API。**注册分两层**：`register` 为持久注册，同 JVM 跨存档存活（mod 初始化注册的推荐选择）；`registerSession` 为会话级注册，服务器停止时自动移除（适合捕获单存档状态的监听器）；`onServerStopping` 调 `SimlibEvents.clearSession()`，`clear()` 保留为全清（测试/手动）。
- `IrDebugRecorder` 记录游戏侧 IR 调试帧。
- `LevelChunkMixin` 捕获需要的区块变化入口。
- 客户端摄像头镜头功能（纯客户端渲染层覆写，无服务端状态与网络）：`camera` 包的 `CameraController` 客户端单例保存绑定状态、锁定点、滚转角速度与 old/current 插帧对。**绑定泛化为任意 `Entity`**：除 `ARROW_SPEED`/`ARROW_LOCK`（角度覆写=速度方向/锁定点）外有两种玩家视角模式——`ENTITY_RIDE`（`bindEntityRide(entity, forwardOffset)`：机位随实体插帧位置 + 沿速度前移，朝向**不覆写**，玩家鼠标继续控制视角，供弹载 FPV）；`PLAYER_ANCHOR`（`bindPlayerAnchor(forward, right, up)`：机位 = 玩家插帧眼位 + 视线系偏移（右 = 视线×世界上），朝向不覆写，供举筒/瞄具机位）。`overridesRotation()` 告诉 `ViewportEvent.ComputeCameraAngles` 仅箭矢模式覆写 yaw/pitch，roll 与手部抑制（`renderItemInHand` HEAD）对所有绑定模式生效；实体移除/离开客户端等级时自动解绑回玩家。`SpeedCameraArrow`/`LockCameraArrow` 自定义箭矢实体（配套 `CameraArrowItem`：既是 `ArrowItem` 子类可被原版弓作弹药直接发射，也支持手持右键直接投掷发射（生存耗箭、10 tick 冷却），镜头链路不依赖弓的弹药识别；按实体类型区分、不用 NBT）在客户端 `EntityJoinLevelEvent` 绑定摄像头，落地（`inGround`）、被移除或离开当前客户端等级时自动解绑回玩家。摄像头位置用箭矢 `xOld→x` tickDelta 插帧（与 `LevelRenderer` 实体渲染位置同式），朝向为箭矢速度方向（箭1）或指向锁定点方块中心（箭2，无锁定点退化为速度方向），roll 与最终角度经 Forge `ViewportEvent.ComputeCameraAngles`（LOWEST 优先级）写入；客户端另经 `EntityRenderersEvent.RegisterRenderers` 注册 `CameraArrowRenderer`（继承抽象的 `ArrowRenderer`，速度箭用原版箭贴图、锁定箭用光灵箭金色贴图以便区分）——实体类型缺渲染器会使 `EntityRenderDispatcher.getRenderer` 返回 null 并在 `LevelRenderer` 渲染时 NPE 崩溃。注入点仅三处：`Camera.setup` TAIL 覆写位置、`renderItemInHand` HEAD 抑制手部、`Camera` protected setter 的 Invoker。玩家实体移动/旋转/瞄准（`pick` 走相机实体而非 Camera 对象）完全不受影响。锁定标记器为带 `simlib_lock_marker` NBT 的原版木棍：主手右键方块锁定方块中心、右键空气取消锁定（双端取消交互，防止误开箱子等）；锁定点只存客户端内存，切物品/退出重登保留，关游戏清空。客户端指令 `/cameraroll <度/秒>` 仅在摄像头未绑定箭矢时可设绕视线轴持续滚转角速度，0 立即停止并复位 roll；`/cameraroll` 无参显示当前状态；`/simlib camera give`（需权限）与无权限门槛入口 `/simlibcamera give` 均可发放镜头箭与标记器（镜头套件是纯客户端功能，后者供未开作弊的存档使用）。客户端 Mixin 配置为独立的 `simlib.client.mixins.json`（client 段，专用服务器不加载）。**Mixin 配置注册机制**：Forge 47 的 FML 不解析 mods.toml 的 `[[mixins]]` 段；Sponge Mixin 的 `MixinPlatformAgentDefault` 从 MOD 容器 MANIFEST.MF 读 `MixinConfigs` 属性，dev 环境 SecureJar 的 manifest 来自 `src/main/resources/META-INF/MANIFEST.MF`，打包 jar 来自 jar task 的 manifest 属性（两处均已配置）；缺该属性时全部 Mixin 会静默不生效。镜头箭物品附 `item/generated` 模型、程序生成的占位贴图（青色=速度箭、橙色=锁定箭）与中英文 lang。
- Forge 平台约定：`@Mod` 主类只支持无参或 `FMLModLoadingContext` 构造器（`FMLModContainer.constructMod` 源码口径），`IEventBus` 构造器注入是 NeoForge 约定；`SimlibForgeMod` 为无参构造 + `FMLJavaModLoadingContext.get().getModEventBus()`。
- **导引头导弹实体**：`forge.missile` 包的 `SimlibMissileEntity`——服务端 per-tick 由核心导引头驱动（`KIND_IR/RADAR/DATALINK/SARH/PASSIVE`），飞行轨迹由导引头逐帧转向、碰撞检测（地形射线+实体扫掠）与爆炸结算；SARH/DATALINK 导弹每帧补一次发射方火控锁保持照明/数据链存活；`MissileRenderer` 是最小渲染器（防 EntityRenderDispatcher NPE，尾焰由发射粒子供）。指令 `/simlib missile launch <ir|radar|datalink|sarh|passive> [targetId]` 从玩家视线发射，目标缺省时在 30° 视锥内自动指定最近非友方航迹。
- 诊断开关：`SimlibForgeMod.serverWorkEnabled` + 客户端指令 `/simlibtick on|off`（无作弊存档可用）：关闭时跳过 SimLib 全部服务端逐 tick/事件数据接入（地形接入、实体同步、舰船表面扫描、高度场同步），用于同 JVM 内 A/B 判定服务端线程卡顿是否与 SimLib 相关；默认开，关闭期间缺失的数据重进世界补齐。

### 11.2 NeoForge 1.21.1

`SimlibNeoForgeMod` 与 `MinecraftTerrainLodBridge` 提供对应版本的 core 生命周期、实体和地形桥接：同样按维度派生 worldId、`ServerStartedEvent` 对每维度提交持久地形启动回读（方案 A，见 §5.5）、服务器停止时 `clearWorldStates()`、`SableBridge.reset()` 并清 terrain bridge 待办；注册同套设备方块。实体差分哈希/玩家集按 worldId 分桶，`EntityJoinLevelEvent`/`EntityLeaveLevelEvent` 注册表与 Forge 同构：任何 leave 都从 LOD 删除，首 tick reseed 兜底，停服清空。该模块使用 Java 21，但共享 core 仍按 Java 17 API/字节码约束。导弹实体与 `/simlib missile launch` 指令同 Forge。
- **孪生支持面**：core 提供两个公开设施供外部数据孪生（如下游导弹孪生模组）使用。① `world/ExternalMirrorClaims`：外部镜像认领登记表——下游模组认领某 MC 实体的 (worldId, uuid) 后，双平台实体注册表（join 处理器跳过注册、同步桶自愈清除预存镜像、停服与 `clearWorldStates` 一同清空）完全让位，认领方成为该 `mc:<uuid>` 在 LOD 世界（热源/物理体/位姿）的唯一写者，避免"实体卸载→孪生同 id 接管→平台 leave 删除打架"的双写问题；② `LodWorld.nearestDynamicEntity(position, maxRange, excludeIds)`（`NeighborHit`：实体 id + 点到包围盒距离）：物理体（有效位姿速度外推后变换到世界 AABB）与体热源两路取最近的纯几何查询，engine/server 同步转发，供孪生独立近炸引信类用途（不消耗传感器射线预算）。`ExternalMirrorAndNearestEntityTest` 守认领作用域/幂等/清空、两路最近邻/排除/半径。

Sable 船只导入仿照 Forge 的 VS 链路：`SableShipSurfaceTracker` 每 20 tick 经 `SubLevelContainer.getAllSubLevels()` 发现子层，以 plot 方块包围盒（inclusive 转 exclusive）为初始边界分批扫描外露面（每 tick 最多 768 块/2048 面），变更队列每 tick 最多处理 256 条；位姿取 `subLevel.logicalPose()`：`transformPosition` 把 bounds 中心从场院区映射到世界，旋转取 `orientation()` 四元数（joml m<列><行> 约定转 core 行主序，与 Forge 一致），线速度/角速度取 `ServerSubLevel.latestLinearVelocity/latestAngularVelocity`；IFF 属性每 20 tick 经 `RadarTargetAttributeClassifier.forVessel` 同步；RWR 接收标记（方块 tag 自动 + 指令手动）与告警评估链路（每 4 tick）与 Forge 同构。方块变更来自两处：`LevelChunkMixin`（TAIL 注入 `setBlockState`，经 `SableBridge` 判定是否属于子层 plot，覆盖装配/拆分等不走事件的路径）与 NeoForge 方块事件的 `onPotentialBlockChanged`。Sable 未安装时 `SableBridge` 解析为 no-op，sable 类不会被类加载；`simlib rwr-receiver mark|clear|status` 与 `simlib lod-status`（含 `sableShips=...` 统计行）与 Forge 命令同构。**平台事件派发同 Forge**：`neoforge` 包同名 `SimlibEvents` 注册门面（持久/会话双层语义与 Forge 一致），`ServerTickEvent.Post` 中 drain 派发，服务器停止时清会话级监听器。编译依赖为本地构建的 `dev.ryanhcode.sable:sable-common-1.21.1`（`E:/mod/sable-main` 的 `gradlew :common:jar :common:publishToMavenLocal`，compileOnly、transitive=false）与 `maven.ryanhcode.dev` 的 sable-companion，运行时由已安装的 Sable 模组提供。

### 11.3 HUD 渲染底座

HUD 显示链路按"core 生成中立帧，平台只负责绘制"分层：

- `HudFrame` / `HudRenderCommand` 是不可变快照；命令包括矩形、线段、文本、图片和包围盒方框，`HudLayer` 提供背景、PPI、IR、世界方框、接触、武器、RWR 和覆盖层的 z-order。
- `WorldBoxProjector` 把世界 AABB 按相机位置、朝向和视口投影成屏幕矩形；任一角落在近平面后方时整框标记为不可见，避免出现镜像框。
- `HudFrameFactory` 从 `SearchRadarFrame` 持久场生成 PPI 图像、从 `IrSeekerFrameResult` 生成 IR 图像、从航迹/RWR/武器状态生成面板文字，并把投影后的世界方框加入帧。
- `HudFrameProvider` 是服务端按玩家相机/视口布局帧的助手（保留上一帧与当前帧快照）；客户端收到网络帧后写入 `HudFrameBuffer`（缓存最近两帧与未变化的图像），按渲染线程传入的 partialTick 调用 `HudFrameInterpolator` 插值绘制。
- `HudCommandDispatcher` 按图层排序并把命令转发给平台 sink，渲染线程不接触 core 锁或传感器状态。

Forge 1.20.1 通过 `RenderGuiEvent.Post` 接入，NeoForge 1.21.1 通过 `RegisterGuiLayersEvent` 注册 `simlib:hud` 上层。HUD 帧按玩家网络下发，不依赖同 JVM 静态实例：服务端 `SimlibHudRenderer` 每 tick 轮转最多 4 个在线玩家，每个玩家按自己维度生成 `hud-search:<uuid>` / `hud-ir:<uuid>` / `hud-rwr:<uuid>` 的传感器上下文，服务端布局成 `HudFrame` 后经 `SensorFrameNetwork` 发给对应玩家；客户端收到后插值绘制（缓存并复用 `DynamicTexture`），图像只重传像素变化的部分（RGBA 哈希 + `Deflater` 压缩，`HudFramePacket` 为 core 中立编解码，全部命令 rect/line/text/image/box 逐字段编解码）。渲染完成后客户端回发极小 ack（captureNanos、交付时刻与视口尺寸），服务端收到后调 `recordRadarOutputDelivery` / `recordIrOutputDelivery` 完成延迟回灌；玩家登出时移除其传感器状态并释放控制器，且对 `hud-search:<uuid>` 与 `hud-ir:<uuid>` 两个 seeker id 分别做 `clearSeekerState` 回收 per-seeker 计数/延迟估计/结果缓存，常驻服玩家轮换不累积死 id。**当前整条 HUD 链路由 `SimlibHudRenderer.hudEnabled = false` 总开关关闭**（调试覆盖层整理完成前保持关闭，恢复时改回 true；服务端帧生产与客户端渲染届时建议拆成两个类）。**专用服务器约束**：`SimlibForgeMod` 仅在 `FMLEnvironment.dist == CLIENT` 时持 `SimlibHudRenderer.INSTANCE`（该类字段/签名引用客户端类 `GuiGraphics` 等，DEDICATED_SERVER 上类加载即被 FML RuntimeDistCleaner 拒绝、整个模组构造失败），服务端持 null 并对 tick/登出调用做空保护。当前 HUD 是调试最小接入：FOV 暂按 70 度常量。RWR 面板由世界发射源驱动，服务端按玩家用接收机 ID `hud-rwr:<uuid>` 调用 `updateRadarWarnings` 并排除玩家自身搜索雷达；HUD 使用的是全向粗告警入口，与船上标记接收方块的判定链路互相独立。

假杂波与真实杂波分离：服务端继续用 `RadarQueryEngine` / `ClutterRasterCache` 计算权威真实杂波，不把大体积杂波栅格下发给 HUD；服务端只通过轻量网络包把每个 chunk 的 4m 高度场（每 chunk 16 个 short 高度 + 16 个 byte 标志，约 48 字节）同步给客户端，客户端用 `TerrainHeightmapStore` 缓存并由 `FakeClutterRasterizer` 本地生成 PPI 背景。Forge 使用 `SimpleChannel`，NeoForge 使用 `CustomPacketPayload`；chunk 加载、方块变化和玩家首次加入时都会推送高度场。`HeightfieldNetwork.extractHeightmap` 用 `LevelChunk.getBlockState` 直读 ChunkAccess section（在 `ChunkEvent.Load` chunk 晋升流水线内调用 `ServerChunkCache.getChunk(FULL, require=true)` 会阻塞服务端线程等待自身可见，绝不可用）。

### 11.4 Web 调试服务、viewer 与导引验证平台

**调试 Web 服务器**（`LodDebugWebServer`）默认绑定本机端口 19091（IPv4/IPv6 回环），提供世界、传感器、雷达、地形、调试射线和写入测试对象等 API。要点：

- **多世界发现**：只读端点 `GET /api/worlds` 返回引擎全部活跃 worldId 的排序数组；viewer 的 world 输入框挂 `datalist` 候选（启动拉取 + 每 5 秒刷新），`?world=` 启动直达。游戏内各维度 id（`minecraft_overworld` 等）无需手输。
- **跨源防护**：带非回环 Origin/Referer 的请求一律 403；全部写入端点（`/api/put/*`、`/api/remove/*`、`/api/clear*`、`/api/guidance/mode`、`/api/radar/weapon/*`、`/api/guidance/live/launch|launch-camera|carrier|fire-control`、`/api/terrain/compact` 与所有 POST）要求 `X-Simlib-Write: 1` 自定义头——跨源 img/script/表单无法携带自定义头，跨源 fetch 携带则触发本服务器不应答的 CORS 预检；响应只回显回环 Origin。curl/脚本调用写 API 必须显式带该头。viewer 在脚本入口全局包装 `window.fetch` 自动附加。
- 地形端点：`/api/terrain/index|chunk|snapshot|visual|mesh|manifest|tile` 等；manifest 在 26 万 chunk 规模下秒级返回；tile/manifest 磁盘流式，兼容 compact 后的世界（§5.6）。
- 雷达/导引端点见 §9.3 与下文；`/api/guidance/entity-trails?world=...` 为通用只读轨迹端点。

**3D viewer**（浏览器参考客户端）：

- 顶栏为选项卡布局（world/objects/IR/radar/rays/guidance/carrier），IR 与雷达画面为可拖动/缩放/关闭的浮动窗口；ships 浮动窗口以 DOM 实体表（每 500ms 从 `/api/world` 快照刷新）支持单击高亮、双击飞近；快捷键 B/M/L/R。
- **地形流式加载**：`terrain-streaming.js` 走 manifest→tile→上传→精化链路，粗块先行（全部未加载 tile 先按距离铺满最粗 lod，精化排后）、拉取并发 12、按帧预算上传；tile 按目标 LOD 就地替换（失效只标记 stale，新块到达才替换，不打洞）；最远层合并为超级桶共享 VBO；透视深度映射 + 按 LOD polygonOffset。`ViewerTerrainHeadlessTest` 以 DOM/Canvas/WebGL 桩在 Node 中驱动真实页面脚本，守地形全链路、实体管线、空桶零 GPU 缓冲与零粗细混绘。
- **实体层 GPU 常驻**：每实体一对 STATIC_DRAW VBO（局部坐标）+ shader 模型变换（`uModelPos`/`uModelRot`，含角速度外推），几何只在静态内容变化时重建，实体消失回收 GL buffer；包围球视锥剔除。
- **传感器轮询按可见消费者门控**：IR 帧只在 IR 浮窗打开时拉取（`?force` 除外），雷达帧只在雷达浮窗开/radar 页签活/有锁定/有在飞武器/fc 开启时拉取；`?viewerDebug=1` 显式开启逐实体面级诊断 POST。
- 默认世界自动切换：未带 `?world=` 且未手动改过输入框时，当前值不在活跃世界列表则自动切到第一个活跃世界（优先含 overworld 的 id）；相机出生点为首个玩家标记位置（+24m），无玩家时为建议位置。地形状态行自诊断：`manifestErr` / `manifest=EMPTY` / `tileFails=N` / `gl=OFF(cpu):原因` 全部可见。
- IR 显示：固定拐点压缩曲线 `1-exp(-excess/8e-6)`、目标层按 `scene+target×(1-scene)` 叠加合成（任何正对比严格亮过自身背景）、AGC 时间平滑；导引头追踪菱形标记（绿=跟踪/黄=外推）。
- 快照协议：`/api/world` 默认快照不带 `worldRawFaces`（`faces=world` 为保留入口）；`entityStaticVersion` 拆分静态/动态——静态版本未变时走 `/api/world/dynamic` 增量合并位姿，静态版本变化才全量重拉（66ms 节流）。

**离线工具**：`LodWebPreviewLauncher`（`runLodWebPreview`，无 Minecraft 的雷达/IR 预览）、`LodOfflineViewer`（`runOfflineLodViewer`，从 `.slod/.slor` 缓存启动离线世界）、`AnvilTerrainLodBaker`（MCA 直读烘焙）。

**导引验证仿真平台**（core 的 `debug.guidance` 包，无游戏依赖）：

- 导引头接口分立：`RadarSeekerPort`/`IrSeekerPort`/`DataLinkReceiverPort`——雷达口输出目标 ID、纯视线方向与原始方位测量（SNR/距离/径向速度，丢失短时记忆可配）；红外口只输出辐亮度点阵的质心方向（对比通道、相对温度检测，无目标 ID、无目标位置，遮挡物理参与导引）；数据链路接第三方平台基于火控数据链接收转发。`LodRadarSeeker`/`LodIrSeeker`/`LodDataLinkReceiver` 经注入的 WorldAccess 适配 `LodWorld.updateActiveRadarSeeker`/`queryIrSeekerFrame`/`radarDataLinkLatest`。无导引头导弹（`SeekerKind.DATALINK`）用惯性导航（`InertialNavigator`）+数据链；`SARH`/`PASSIVE` 半主动/反辐射弹以 `RadarSeekerPort` 接口接入同一飞行循环。
- `SimMissile` 恒速直飞（有目标时速度方向=导引头方向，扫掠线段 vs 目标 AABB 碰撞防隧穿，命中前先撞地形记 CRASHED/TERRAIN）；导弹制导方向一律取 `MissileSeekerFrame.targetDirection`，不读目标 ID/真值位置。导弹镜像实体置零速度（雷达/SARH/反辐射平台 `sourceEntityId` 设为镜像 id），避免镜像体自遮挡截断导引头。
- IR 导引头检测：中心-环绕相对温度双门（噪声感知余量 + 地面参考辐射下限）+ `AdaptiveIrBaseline` 三级动态底（背景矩阵中位数反演局部背景温度加 deltaTemperatureKelvin 默认 1K 为物理底；对比帧 P20 与 MAD 为帧底，按 SEARCH/ACQUIRE/TRACK/LOST 状态分速率平滑，TRACK 冻结统计底）；T_body/T_seed 双门限加四邻域连通域填充；TRACK 态世界锚定方向 + 门控检测（±4px 门内优先、无种子弱斑救援、track-before-detect）+ 预测基准方向低通；COASTING 输出世界锚点方向。导引头 FOV 与分辨率跟随相机 IR 窗口（`fovDegrees`/`seekerN` 参数，导引与显示分辨率解耦）。
- 靶标用 VS 船只导入链路的方块蓝图（`VesselBlueprint`）：船/机/坦克三种结构经 `PhysicalEntitySurfacePatchInput` 注册（外露面带材质与温度），移动走 `updatePhysicalEntityPose`，雷达 RCS 与 IR 辐射均出自真实面几何。仿真地形为游戏一致的海水结构（海面 `FLUID`+`WATER_ID`、海底 `SOLID`+`ROCK_ID`、岛顶 `SURFACE`+`SOIL_ID`），含跨海大桥与港口人工结构（`GuidanceStructures`），按 256 chunk 半径烘焙为 `.slor`（`BAKE_VERSION` 版本标记控制缓存失效）。
- 自动化入口（Gradle task）：`runGuidanceMatrix`（距离×速度×导引头×archetype 矩阵，report.json 汇总）、`runGuidanceScenarioSuite`（12 个命名实战场景）、`runGuidanceAutomation`（数据驱动：九种机动走廊探测与地形重合度断言、真实方块载舰发射矩阵、截获真实性双重验证、跟踪稳定性断言、逐帧性能计时与阈值）、`runGuidanceLivePreview`（实时导引世界 + 3D viewer 一键直达）。发射走廊经 `waterCorridorTarget`/`flyableLaunch` 保证水面有效与航线畅通；`LaunchConfig.excludedEntityId` 排除发射平台防误截获。
- 记录与回放：`MissileRunRecorder` 每次发射导出独立 JSON/CSV（逐帧导弹状态、导引头输出、目标真值、方块船包围盒真值、事件与结局）；相机手动发射自动保存可回放测试用例 `testcase-*.json`（format=test-case-1，含断言段）。端点 `/api/guidance/runs` 与 `/api/guidance/run`（拒绝路径遍历）；3D viewer guidance 选项卡提供回放控件（run 下拉、frame 进度条、play/pause）在三维地形上叠加真值航迹与导弹轨迹；实时世界经 `/api/guidance/live/launch|launch-camera|carrier|flights|vessels|trails` 驱动，`GuidanceSceneController` 提供运行时开关（`/api/guidance/mode?action=on|off`）。回放统一收口到 3D viewer，无独立二维页。
- **通用实体轨迹 API**：`GuidedEntityTrailStore` 把"锁定绿/失明黄、结束后淡出"导弹折线推广到普通游戏世界。平台或第三方武器经 `LodWorldServer.updateGuidedEntityTrail` 每 tick 上报位置与锁定状态，起爆/结束经 `finishGuidedEntityTrail` 收口；数据按 worldId 隔离，最多 256 条、每条 600 点，停止上报 1 秒自动转淡出、结束 10 秒回收，不递增 worldVersion，因而不会触发世界快照/地形重拉。只读端点 `/api/guidance/entity-trails?world=...` 在 guidance 测试模式关闭时也可用，viewer 100ms 轮询。双平台自带 IR/主动雷达/SARH/反辐射实体已接入，DATALINK/惯性弹因无导引头明确排除；第三方模组（如 mwr）的导引弹同样通过该公共 API 接入。
- 性能归因开关：`SIMLIB_SEEKER_TRACE=1` 输出控制器选段/子波束指向/引擎逐候选锥检/逐散射单元早退与遮挡物五层逐帧 trace（默认关）。

**压力与基准入口**（core Gradle task，均支持 `--parallel/--parallelWorkers` 覆盖）：`runOcclusionStressBenchmark`、`runRaycastComparisonBenchmark`、`runIrFrameStressBenchmark`、`runMissileSalvoStressBenchmark`、`runGameplaySensorSimulation`、`runRealBackendCeiling`、`runHudFrameBenchmark`、`runBlockShipIrActualCapture|TheoryCapture|Comparison`（26 视角 1024² 实际/理论/差异 IR 报告，`runBlockShipIrComparison` 面错配即失败）。诊断类：`runBedrockDiagnostic`、`runVoidBedrockDiagnostic`、`runSectionDiagnostic`。

## 12. 核心公共入口

平台或集成代码应优先通过 `SimlibCore.lodServer()` 获取入口，而不是直接操作 `LodWorld` 内部容器。**线程契约**（`LodWorld` 类级 Javadoc）：写入是多步非原子序列，其顺序与原子性来自 server worker 队列串行执行——并发平台的一切写操作必须经 `lodServer()` 队列入口，禁止从游戏/HTTP 线程直调 `LodWorld` 变异方法（会与排队写入交错、撕裂复合状态）；查询读取版本一致快照，任意线程安全；单线程驱动（测试、离线工具、导引 tick 线程）可直写。`LodWorldEngine.world()` 与 `SimlibCore.lodWorld()` 的 Javadoc 同步标明该边界；`updateVolumetricThermalSources` 有带 `entityIdPrefix` 的 server/engine 重载，非 MC 后端不必绕过队列。

| 类别 | 主要入口 |
|---|---|
| 世界更新 | `putBlock`、`putTerrainChunk`、`registerPhysicalEntityShape`、`applyPhysicalEntitySurfacePatch`、`updatePhysicalEntityPose` |
| 信号输入 | `putOmniThermalSource`、`updateVolumetricThermalSources`（含 `entityIdPrefix` 重载）、`putRadarSignature`、`putSensorMaterial`、雷达/IR 诱饵入口 |
| 几何 | `queryOcclusionBatch`、`tracePropagation`、`tracePropagationSurface`（后两者 miss 时透明地形回填重试，见 §5.5）、`traceSignalPath`、`backfillPersistedTerrainAlongSegment` |
| 地形生命周期 | `loadCachedTerrainChunks`（全量/半径）、`compactTerrainMemory`、`loadChunksSparse` |
| 红外 | `queryIrSeekerFrame(s)`、`searchSeeker`（接触携带 LOS/带符号角度，查询携带 `noiseFloorSignal`/`minimumSnr` 灵敏度门）、`recordIrOutputDelivery` |
| 雷达 | `queryRadar(s)`、`scanRadar`、`updateSearchRadar`、`updateFireControlRadar`、`updateActiveRadarSeeker` |
| 目标属性 | `putRadarTargetAttributes`、`removeRadarTargetAttributes`、`radarTargetState` |
| ECM | `putRadarJammerSource`、`removeRadarJammerSource` |
| 雷达记忆 | `radarTargetMemory`：全库共享的雷达目标绝对坐标轨迹记录；`pruneRadarTargetMemory(nowNanos)` 按 60 秒未观测老化 |
| 航迹交接 | `RadarTargetMemory.observe/handoff/worldTracks`：跨雷达共享 Track File 与交接事件 |
| 武器链 | `launchRadarWeapon`、`updateRadarWeapon`、`finishRadarWeapon`、`radarWeaponStatuses`、`pruneRadarWeapons(nowNanos)`（终态保留 10 秒后回收） |
| 数据链 | `radarDataLink()`、`radarDataLinkLatest(targetId, nowNanos)`、`pruneRadarDataLink(nowNanos)`（逻辑时钟清理）；调试端点 `GET /api/radar/datalink` |
| 半主动/反辐射导引头 | `updateSemiActiveRadarSeeker`（火控照明溅射）、`updatePassiveRadarSeeker`（被动发射源跟踪）；gameplay profile `semiActiveSeeker()`/`passiveSeeker()` |
| RWR | `radarRwrSensor`、`updateRadarWarnings`（全向粗告警）、`putRadarRwrReceiverMarker` / `removeRadarRwrReceiverMarker` / `radarRwrReceiverMarkers` / `radarRwrReceivers` / `radarRwrReceiver`（接收方块标记）、`updateRadarRwrAlerts` / `radarRwrAlerts`（命中→敌我→功率→波段判定链路） |
| 孪生支持 | `ExternalMirrorClaims`（外部镜像认领）、`nearestDynamicEntity(position, maxRange, excludeIds)`（最近动态实体） |
| 实体轨迹 | `updateGuidedEntityTrail`、`finishGuidedEntityTrail`（有界折线，见 §11.4） |
| 事件/Hook | `eventBus()`、`hooks()`（onWeaponResolve/onRadarLock/onRadarLaunch）、`drainAllEvents(sink)`；平台门面 `SimlibEvents.register/registerSession` |
| IFF | `setIffPolicy(policy)`（每世界注入，控制器/武器链/RWR 同步切换） |
| 延迟补偿 | `recordRadarOutputDelivery`、`predictRadarTargetForDelivery`（HUD 帧经 ack 回发服务端后记录） |
| 生命周期 | `LodWorldServer.ensureWorkerAlive()`（worker 自愈）、`SimlibCore.clearWorldStates()`（服务器停止清空静态单例）、`pruneExpiredDecoys(nowNanos)`（诱饵按写入时刻过期）、`clearSeekerState(worldId, seekerId)`（回收 per-seeker 计数/延迟估计/结果缓存） |
| 地形/显示 | terrain chunk 查询与加载、`renderSnapshot`、terrain page/chunk info、world/version 等待 |

所有输入 record 都应显式传入 profile 和预算。旧便利构造器仍为测试/兼容存在，但新生产代码不应依赖 legacy profile 的隐式默认值。

## 13. 代码结构导航

| 要做的事 | 首先检查 |
|---|---|
| 改世界状态、版本或共享帧 | `world/LodWorld.java`，再检查 engine/server 转发 |
| 改地形解析或缓存 | `LodTerrainSnapshotParser`、`LodTerrainFileStore`、`FlatHeightField` / `FlatHeightFieldRegion`（分块容器与单区重建）；回读链路见 §5.5（启动回读/查询侧回填/live 语义），内存压缩与 region 驻留见 §5.6 |
| 改遮挡和材质传播 | `GeometryPropagationService`、`HybridTerrainIndex`、`DynamicOcclusionIndex` |
| 改物理实体表面 | `SurfaceTextureMapper`、`FaceSignalTexture`、三个 PhysicalEntity 输入 record |
| 改 IR 图像 | `IrSeekerFrameQueryEngine`、`IrSensorProfile`、IR 结果与指标测试 |
| 改接触搜索 | `SeekerSearch`、`CandidateProvider`、`VisibilityEstimator` |
| 改雷达物理 | `RadarQueryEngine`、`RadarScatterCellBuilder`、`RadarPowerModel`、`RadarSensorProfile` |
| 改扫描/航迹/导引 | 三类 radar controller、`SingleTargetTrackCore`、`RadarPpiField`、`RadarTrackManager` |
| 改 RWR 告警判定 | `RadarRwrSensor`、`RadarRwrReceiverMarker`、`RadarRwrFootprint`、`RadarEmission`、`LodWorld` 的 `updateRadarRwrAlerts` 与三处 `recordRadarEmission` |
| 改网页协议或显示 | 先核对 core 结果，再改 `LodDebugWebServer` 与现行客户端契约 |
| 改 Minecraft 接入 | 对应平台 mod 与 terrain bridge；中立逻辑必须下沉 core |
| 改摄像头镜头、锁定标记或滚转指令 | `forge-1.20.1` 的 `camera` 包与 `mixin/client`，客户端配置 `simlib.client.mixins.json` |

## 14. 构建与验证

在 Windows 下使用 Gradle wrapper（构建、测试与平台任务必须经 Windows 侧 `gradlew.bat` 执行；WSL/其他 shell 环境经 `cmd.exe /c` 或 `powershell.exe -NoProfile -Command` 调用）：

```powershell
# core 全量单元与集成测试
.\gradlew.bat :core:test

# 两个平台编译
.\gradlew.bat :forge-1.20.1:compileJava :neoforge-1.21.1:compileJava

# 双平台 jar（Forge 含 reobfJar；processResources 缺 viewer 资源即失败）
.\gradlew.bat :forge-1.20.1:jar :neoforge-1.21.1:jar

# core API 文档（javadoc）
.\gradlew.bat :core:javadoc

# 后端中立的独立预览 / 离线 viewer
.\gradlew.bat :core:runLodWebPreview
.\gradlew.bat :core:runOfflineLodViewer

# 方块船 26 视角、1024² 的实际/理论/差异 IR 报告
.\gradlew.bat :core:runBlockShipIrComparison
```

验证基线：

- core：110 个测试套件、461 个测试，0 failure、0 error（`:core:test --offline --rerun-tasks` 全量确认）。
- Forge 1.20.1 与 NeoForge 1.21.1：`compileJava` 与 `jar` 成功；成品 jar 含 mods.toml/neoforge.mods.toml、mixin 配置与 `simlib-viewer/terrain-streaming.js`；Forge 的 `MixinConfigs` 经 jar manifest 注册。
- 内嵌 viewer JavaScript 与 `terrain-streaming.js` 经 Node `--check` 语法检查。

## 15. 已知限制

1. 地形文件根按清洗后 worldId 分区、跨存档共享（`simlib-lod/terrain/<worldId>`，相对游戏运行目录）：不同存档的同位维度持久地形写在同一目录。启动回读（§5.5 方案 A）会让上一存档的地形在新存档内存中显性化；live 重快照在玩家实际走到后逐块纠正（sameContent 零成本），同种子/同存档场景无影响。彻底按存档隔离地形根是后续候选。
2. 整条 HUD 链路当前由 `hudEnabled = false` 关闭（§11.3）；恢复需先把服务端帧生产与客户端渲染拆成两个类（专用服务器类加载约束）。
3. Gradle 输出提示使用了与 Gradle 9.0 不兼容的弃用特性，尚未逐项定位。
4. 平台编译仍有 Minecraft/NeoForge 弃用 API 提示；Forge 的 `VsShipSurfaceTracker` 另有 unchecked 操作提示。
5. core 全量测试不等于完整 Minecraft 客户端、网络、VS 物理和其他模组共同负载；集成性能需在目标整合包中复测。
6. `.slod` 旧后缀仍为兼容入口，当前二进制内部使用 `SLOB` 版本 5；读取器兼容版本 2–4 并把 v4 旧水单元自动迁移为 `FLUID`。修改格式必须保留兼容或提供迁移方案。
7. Web viewer 集中承担大量调试 API 与前端参考实现，修改时必须同时验证 Java JSON 输出和内嵌客户端行为。
8. 客户端假杂波只覆盖已同步的 4m 高度场 chunk；超出同步半径的远区暂为空白。
9. 平台侧 IFF 标注覆盖 Forge 的 Valkyrien Skies 舰船与 NeoForge 的 Sable 子层船只；两个平台的普通 Minecraft 实体仍未挂雷达签名，不会产生带身份的雷达目标。
10. RWR 接收方块的视线判定忽略发射方与接收方各自的船体（否则嵌在船壳里的天线永远被自身遮挡）；同一条船的外壳不会对自己的天线形成遮挡阴影，跨船遮挡与地形遮挡正常生效。
11. RWR 接收方块标记覆盖 VS/Sable 船只（方块 tag 或指令标记）；两平台都不装船模组时只能通过 core/网页接口写入世界锚定标记。Sable 跟踪器未复刻 Forge 侧的调试事件 JSON 环与 `SurfacePatchAudit`（neoforge 无 IR 录制器消费它们）。
12. 雷达船体自遮挡是角域 z-buffer 近似：仅在目标不超过 8192 个权威外露面且距离不超过 16 倍包围半径时直接使用原始面，否则使用纹理 LOD；单目标合并上限为 64 个散射单元，二阶反射只追踪最强 4 个单元。若需要离线电磁级精度，应另接更高保真求解器。
13. `FlatHeightField` 区序号上限 16384（约 8192 km 见方），超过后 `colIndex` 返回 -1 并记告警。
14. HUD 帧下发每 tick 最多轮转 4 个玩家，图像按像素变化增量 + `Deflater` 压缩；多玩家专用服的稳定字节率尚未在目标整合包复测。
15. `putIrDecoySource`/`putRadarDecoySource` 旧无参签名仍以 `System.nanoTime()` 记录写入时刻；若调用方每 tick 重 put 同一诱饵会使其永不过期（当前平台与测试不重 put，无实际影响）。
16. 手工指令标记的 RWR 天线（`simlib rwr-receiver mark`）属于调试功能，不持久化，重启失效；持久化只走设备方块本身。
17. 摄像头镜头功能是纯客户端渲染覆写：锁定点不做跨维度换算（重新右键可更新）；绑定箭矢时交互瞄准仍跟随玩家实体而非箭头摄像头；`/cameraroll` 在摄像头绑定箭矢期间不可设置；绑定状态下 F5 第三人称仍被覆写为箭头视角。
18. `runGuidanceMatrix` 固定 `withTerrainRadiusChunks(64)`（±1 km）作快速统计基线，长距离发射大部分航程飞在无地形 chunk 的虚空（矩阵的走廊/发射校验限定在烘焙窗口内，虚空段不作障碍）；`GuidanceScenarioSuite` 按距离自适应地形半径覆盖整条发射走廊。
19. 相机手动发射的首选目标是尽力而为：`ActiveRadarSeekerController` 只在检测到首选目标时才优先它，首选未被检测时可截获锥内其他候选；结构化地形中的桥梁/港口会形成真实碰撞障碍，跨桥走廊发射可能合理撞桥记 TERRAIN。
20. `terrainChunkInfoPage(x, z, radius, ...)` 的有限 radius 会按整数网格逐列枚举候选 chunk，传入巨大的有限值会空转近乎永久；全量枚举必须传 `Double.POSITIVE_INFINITY`（走直取全表快路径）。
21. IR 点源路径（omni/体积热源/诱饵的 receiveUnresolved/splatRect）保留总通量语义，在相对温度检测下等效表观对比度极低，导引头实际不远程截获此类点源；诱饵在近距（高像素覆盖）仍有效。`SimMissile` 恒速直飞模型对高速机可能出现 <1m 级擦身脱靶，属制导保真度限制。
22. `FLUID` 水块保留旧水单元的高度场/遮挡口径并以不透明蓝色 LOD 块渲染（雷达海杂波等既有行为不变）；半透明水面渲染与按材质透射的独立水面传播尚未实现。
23. IR 末段掠海：纯追踪攻击水线高度的低热信号目标时，导弹可能在末段数米内钻入海面/滩地。提前量/瞄准偏置属玩法模组制导律范畴，core 按设计只出原始测量与纯视线。
24. 导引验证基线（40Hz 时钟，dt=0.025）：场景套件 7/12 命中（残留均为末段掠海/贴岸近失 1–30m 或岛顶坦克地形遮蔽的合理物理）；距离×速度矩阵 RADAR 83%、IR 47%（远距对舰/坦受信号稀释物理限制）；自动化机动 9/9、发射矩阵 155/162（残 7：6 例交叉几何 IR 命中但跟踪保持率 53–76% 未达 85% 稳定门、1 例转弯载舰雷达未截获贴地 2m），性能 perfPass。
25. 性能量级参考（同机实测快照，非承诺）：全量环境（206k chunk + 5 实体）热态单查询 16² 约 1.75ms（实体发射占大头）、64² 约 7.5ms（地形射线占 94%）、雷达约 0.5ms——折合 40Hz 约 114/26/400 枚导引头上限；雷达比 IR 便宜一个量级是因为稀疏采样（约 46 条射线/查询）vs 稠密成像（16²=256、64²=4096 条）；16 worker 在该场景无增益（瓶颈为每查询工作量而非池大小）。
26. 杂波 CFAR 与距离/方位邻域竞争是多普勒盲的：快速目标漂入杂波所在距离单元邻域时，检测阶段的 CFAR 门限与杂波噪声仍按距离/方位泄漏计算，可将其 DIRECT 检测压没。修复方向是距离-多普勒二维 CFAR/邻域竞争。
27. 长耗时 JavaExec 任务（runGuidanceAutomation 约 6–7 分钟）在本机有约一半概率静默退出（exit 1，无 hs_err、无异常、零输出），重试可成功且结果一致；疑似环境级因素，未根治。
28. 调试 web 写入端点要求 `X-Simlib-Write: 1` 自定义头：curl/脚本调用写 API 必须显式携带该头，只读端点不受影响（见 §11.4）。
29. 探针共享点云版的 `samplePointsSpread` 4 参重载仍按 survivor 逐个分配 Vec3d/double[2]（密集批的剩余 GC 压力来源）；后续可换原始类型单遍选择。

## 16. 文档

- 本 `OVERVIEW.md`：项目总览、能力边界、公共入口、构建验证与已知限制。
- [雷达客户端显示契约](docs/radar-client-display-contract.md)：服务端雷达原始输出与客户端 PPI/杂波重建约定。
- `docs/api/`：core API javadoc（`gradlew :core:javadoc` 生成，发布仓库随源码同步）。
- [README.md](README.md)：简短入口。
