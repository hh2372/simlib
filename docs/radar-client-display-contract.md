# 雷达客户端权威显示契约

> 状态：**当前有效**  
> 最近核对：2026-08-12  
> 总览入口：[SimLib 项目概览](../OVERVIEW.md)
>
> 目标：网页与游戏客户端直接消费服务端生成的**权威显示字段**；客户端只做像素映射，
> 不重建目标、杂波、多径或时间持久化。以后内部雷达模型变化统一在服务端投影层收口，
> 客户端显示协议保持稳定。

## 1. 服务端原始输出契约

所有雷达 API（`/api/radar/frame`、`/api/radar/fire-control`、`/api/radar/seeker`、
`/api/world` 内嵌 radar）同时输出诊断原始值和以下权威显示字段：

| 字段 | 含义 | 来源 |
|---|---|---|
| `echoes[]` / `detections[]` | 原始回波与检测（含 kind、snr、signedAzimuth/Elevation、measuredRange、radialVelocity） | `RadarQueryResult` |
| `track` / `targetDirection`（fire-control 与 seeker 端点） | 锁定航迹的原始测量；`targetDirection` 是指向目标当前位置的纯视线单位向量，**不含预测/提前量**，coast 与未锁定时为 null | 控制器原始测量输出 |
| `echoes[]` / `detections[]` / `tracks[]` / `targetField[]` | IFF 与目标属性：`faction`、`targetType`、`threatLevel`、`displayName` | `RadarTargetAttributes` |
| `echoes[].extentCells[]` | 扩展目标的空间回波单元；每格含 `azimuthRadians`、`elevationRadians`、`rangeMeters`、`power`、`directPower`、`reflectedPower`、`reflectedRangeMeters`、`clutterMasked` | `RadarEcho.ExtentCell` |
| `instantaneousField[]` | 当前帧应绘制的直达、诱饵和多径单元；含 source/kind、绝对方位俯仰、距离、功率、SNR、速度和置信度 | 服务端统一显示投影 |
| `targetField[]` | 每个检测目标一个权威显示元素（独立于余晖层的矢量元素）；绘制跨度是**整船轮廓**，且最后一次检测后**保持 3 秒**（新检测替换并重置计时，超时一步消失）；含 source/kind、中心与 min/max 方位俯仰、min/max 距离、功率、SNR、速度和单元数 | `RadarDisplayProjection.spans` + `RadarTargetSpanRetention` |
| `persistentField[]` | PPI 残影场，每格 `azimuth/elevation/range/power/ageMs`；**只含环境与杂波残影，永不包含目标** | `RadarPpiField.snapshot()`，后端权威 |
| `rangeProfile[]` | 当前波束的逐射线距离-功率样本（azimuth、range、receivedPower、occluderType、occluderId） | `RadarQueryResult.beamRangeProfile()` |
| `clutterField` | 精确杂波栅格：columns、rows、halfAngle、maxRange、encoding、dataBase64 | 服务端权威 `ClutterRasterCache` |
| `receiverNoisePower` | 有效接收机噪声功率（`receiverNoisePower × 10^(noiseFigure/10)`），供客户端把 receivedPower 换算 SNR | 原始查询参数 |
| `rangeResolutionMeters` | 处理 profile 的距离分辨率 | 原始查询参数 |
| `beamAzimuthHalfWidthRadians` / `beamElevationHalfWidthRadians` | 波束张角 | 原始查询参数 |
| `operatingMode` / `scanPattern` | 后端权威的 SRC/PD/HDN/ACM 模式与扫描图案；网页可用 `mode=`、`pattern=` 请求，返回值一律是后端实际生效值 | `RadarQuery` |
| `pulseMode` | HPRF/MPRF/LPRF 脉冲模式，用于解释距离/速度模糊；网页可用 `pulseMode=` 请求 | `RadarSensorProfile` |
| `echoes[]` / `detections[]` 干扰字段 | `jammingPower`、`jammed`、`rangeGatePullMeters`、`velocityGatePullMetersPerSecond` | `RadarQueryEngine` ECM |
| `handoff` | 火控/导引头的 `targetId/sourceRadarId/targetRadarId/status/timestampNanos/continuityConfirmed` 交接事件 | `RadarTargetMemory.handoff` |
| `displayGrid` | 即时场和 PPI 共用的方位、俯仰与距离单元尺寸 | 服务端显示投影 |
| `sectorAzimuth` / `sweepElevationRadians` | 扫描线方位/俯仰 | `SearchRadarController` |
| `timestampNanos` | 服务端帧时间戳，供排序与诊断；客户端不得据此另算显示衰减 | 服务端 |
| `updated` | 是否新帧（held 帧为 false） | `SearchRadarFrame.updated` |
| `clutterReset` | 仅当栅格缓存身份（`worldId` + 取整后的 `maxRange`）或 `terrainVersion` 变化时置 true；**平台平移不再重置栅格**，移动与静止走同一条逐格衰减路径 | 服务器权威栅格缓存 |
| `clutterSignature` | 权威栅格摘要 `{nonZero,max,sum,crc}`（CRC-32 over cells），客户端解码后比对 | 服务器权威栅格 |

### 1.1 面板类端点

除单帧雷达 API 外，以下端点提供权威面板数据，客户端同样只做映射：

| 端点 | 输出 | 来源 |
|---|---|---|
| `/api/radar/world-tracks` | `worldTracks[]`：`targetId`、绝对 `position`/`velocity`、`lastRadarId`、`firstSeenNanos`、`lastSeenNanos`、`confidence`、`coasting` 与 `faction`/`targetType`/`threatLevel`/`displayName` | `RadarTargetMemory.worldTracks` |
| `/api/radar/rwr` | `emitterCount` 与 `warnings[]`：`radarId`、`estimatedRangeMeters`、`azimuthRadians`、`elevationRadians`、`threatLevel`、`operatingMode`、`lockSignal`、`timestampNanos`；`receiverId` 区分接收机，`includeOwn=true` 才包含自身雷达 | `LodWorld.updateRadarWarnings` + `RadarRwrSensor` |
| `/api/radar/weapons` | `weapons[]`：`weaponId`、`state`、`targetId`、`handoff`、`launchedNanos`、`lastUpdateNanos` | `radarWeaponStatuses` |
| `/api/radar/weapon/launch` | `allowed`、`reason`、`state`、`fireControlMode` 与 `weapons[]`；许可条件是火控已锁定（`SINGLE_TARGET_TRACK`）且目标非友军，**不含解算/提前量** | `launchRadarWeapon` |
| `/api/radar/weapon/guide` | `weapon` 与 `weapons[]`；需要 `targetId`，后端只推进 MID_COURSE/TERMINAL 状态机与末制导交接，不计算制导量 | `updateRadarWeapon` |
| `/api/radar/weapon/finish` | 结算后的 `weapon` 与 `weapons[]` | `finishRadarWeapon` |
| `/api/put/radar-jammer`、`/api/remove/radar-jammer` | ECM 源写入/移除，回 `accepted` | `putRadarJammerSource` / `removeRadarJammerSource` |
| `/api/put/radar-target-attributes` | 中立 IFF 标注写入，回 `accepted` 与生效属性 | `putRadarTargetAttributes` |
| `/api/put/rwr-receiver`、`/api/remove/rwr-receiver` | RWR 接收方块标记写入/移除，回 `accepted` 与 `marker`（`receiverId`、`hostEntityId`、`localPosition`、`localForward`、`sensitivityPower`、`minimumWavelength`、`maximumWavelength`、`ownFaction`、`worldAnchored`、`active`、`version`）；写入走世界队列，解析结果下一 tick 才可读 | `putRadarRwrReceiverMarker` / `removeRadarRwrReceiverMarker` |
| `/api/radar/rwr-receivers` | `markers[]` 与按宿主位姿解析出的 `resolved[]`（`worldPosition`、`forward`、灵敏度与波段、`ownFaction`） | `radarRwrReceiverMarkers` / `radarRwrReceivers` |
| `/api/radar/rwr-alerts` | `receiverCount`、`emitterCount`、`alertedCount` 与 `alerts[]`：`receiverId`、`hostEntityId`、`radarId`、`verdict`、`alerted`、`beamIlluminated`、`receivedPower`、`wavelength`、`emitterFaction`、`timestampNanos`、`warning`（仅 `ALERTED` 时非 null）；`id` 为空则评估全部天线 | `LodWorld.updateRadarRwrAlerts` + `RadarRwrSensor.evaluate` |

RWR 由世界内记录的雷达发射源驱动：`updateSearchRadar` / `updateFireControlRadar` /
`updateActiveRadarSeeker` 每次更新都会写入一条 `RadarEmission`（火控进入
`SINGLE_TARGET_TRACK`、导引头已锁定时 `lockIllumination=true`），发射源按 3 秒 TTL 相对
**最新发射时间戳**老化，因此纯逻辑时钟驱动的世界也能正确过期。每条发射源还携带当前波束
指向（搜索用扫描方位/仰角，火控与导引头用航迹指向）、波束半角（锁定时用 track 波束、否则
用捕获波束）、发射方阵营与源实体 id。

RWR 有两条入口，客户端不得混用：

- **全向入口**（`/api/radar/rwr`、HUD）：只按距离与最小可测功率产生威胁列表，不做波束命中
  判定，用于「平台整体是否被照射」的粗显示。
- **标记接收方块入口**（`/api/radar/rwr-alerts`）：平台把船只上的某个方块/空气标记为接收
  方块，世界按宿主位姿解析成世界坐标，命中该点的扫描才依次过 视线 → 敌我 → 功率 → 波段
  四道门限；`verdict` 取值为 `ALERTED`、`NOT_ILLUMINATED`、`OCCLUDED`、`FRIENDLY_EMITTER`、
  `BELOW_SENSITIVITY`、`OUT_OF_BAND`，被拒绝的评估同样返回，客户端不得据此自行判定告警。
  发射方与接收方自身船体在视线判定中被忽略，emitter 与接收方同属一条船时不产生评估。

`clutterField.encoding` 当前固定为 `u8-base64-column-major-near-to-far`。解码后每格正好
一个 0–255 强度字节，索引为 `column * rows + nearToFarRow`；画布只需转置并翻转距离轴。
`clutterSignature` 继续校验传输和解码结果，但客户端不再用它验证另一套本地物理算法。

扩展目标的即时显示由服务端以处理后的 detection 为门限，再把功率分配回对应
`extentCells`；同距离单元反射并入直达单元，独立反射距离输出 `MULTIPATH` 单元。
**目标不使用余晖**：目标回波永不写入 PPI 持久场，`RadarPpiField` 只剩下
`decayTo(nowNanos)` 衰减入口，向该场写入回波的接口已彻底删除，后端 PPI 只保留环境与
杂波残影。客户端不得从 `echoes[]` 或 `detections[]` 再生成质心、横线或目标形状；这两组
字段只用于诊断、航迹和旧帧兼容。需要连续目标线条时，客户端只消费服务端聚合的
`targetField` 跨度，不再自行把单元拼线。

`targetField` 的绘制跨度是目标的**整船轮廓**（`RadarEcho.HullExtent`），由服务端按目标全部
散射单元几何量出，不仅限于本次驻留照亮的部分；功率、SNR、测量距离与质心仍只来自被
照亮单元。只聚合被照亮单元会使横线随波束扫过长船逐步展开，而不是一旦检测到就整条
出现。多径（`MULTIPATH`）元素不套用轮廓。

每个目标元素在最后一次检测后由服务端 `RadarTargetSpanRetention` **保持 3 秒**：新检测直接
替换旧元素并重置保持计时，超时后一步删除。**保持不是余晖**：期间几何与功率字段逐字
不变，客户端不得据帧龄、`timestampNanos` 或任何本地时钟给它叠加变暗、拖尾或渐隐。

`targetField` 跨度不按波束半宽做角度门限：单元角度本身就是扫描锚定参考系的绝对角
（可达 ±45°），把它当成 boresight 相对角过滤会在波束偏离中心时删掉整条船，并使屏上
横坐标角度与实际扫描几何不一致。
服务端输出的距离、方位、俯仰和 `targetField` 跨度都以雷达参考系为基准。搜索雷达在扫描
起点锚定参考系，火控与主动导引头在锁定建立时锚定；客户端不需要也不允许再叠加
`sectorAzimuth`，该字段只用于绘制扫描线。

## 2. 客户端绘制方法

客户端只允许执行以下显示映射：

1. 解码 `clutterField.dataBase64`，按服务端给出的 rows/columns 绘制背景。
2. 逐格绘制 `persistentField`；`power` 已包含后端衰减，不得再按帧间隔、到达时间或 `ageMs` 衰减、截断或归一化。
3. 在**独立于余晖层之外的目标层**逐目标绘制 `targetField`：每个目标一整条矢量绿色
   横线（整船轮廓一次成形，不得按到达顺序逐段绘制或动画展开），长度与距离位置直接来自服务端 min/max 字段，颜色可按 kind 区分，PD/普通模式
   可依据服务端速度字段选择显示。不得把目标画入 PPI 残影层，也不得给目标加衰减或
   拖尾；目标随检测出现和消失。只有旧后端兼容路径才逐格绘制 `instantaneousField`。
   目标角度已是服务端参考系下的绝对角度，不要再叠加扫描角。
4. 使用 `clutterSignature` 对解码后的字节做 CRC/nonZero/max/sum 校验；不匹配视为传输或解码错误。
5. 扫描线直接使用服务端方位并保持到下一包，不插值运动，也不叠加前端随机噪点。
6. 模式相关显示（PD/HDN 速度门限、杂波抑制强度、模式文字）必须读后端 `operatingMode`、
   `scanPattern`、`pulseMode`，不得按客户端自己的下拉框状态推断。
7. ECM、融合航迹、RWR 与武器状态直接显示面板端点返回的字段，不在客户端重算威胁度、
   拖引量或发射许可。
8. 标记接收方块的 RWR 显示直接渲染 `alerts[]` 的 `verdict`、`receivedPower`、`wavelength`
   与可选 `warning`；客户端不得自行按几何或距离推断某次扫描是否命中天线。

单元宽高必须来自 `displayGrid`，不能从波束宽度和硬编码分格数反推。客户端不再拥有雷达
物理副本；除颜色、缩放和坐标映射外，显示单元与服务端逐格一致。

## 3. “虚空通道”架构约束（两世界解耦）

游戏主线程只向 LOD 世界推数据，LOD 世界通过进出通道异步回传，客户端收到的
数据“从虚空中来”。因此雷达帧必须是**自包含数据包**：

- 客户端完全不计算衰减；丢帧、突发或排队期间保持最近一包的权威场，下一包到达时整体替换。
- 每雷达只可缓存已解码的 `clutterField` 画布；`radarId` 变化或断线时清空缓存。
- held 帧（`updated=false`）不修改后端状态；客户端原样绘制其中的权威功率。
- 客户端不保留杂波、目标或 PPI 物理历史，崩溃或重连后从下一帧即可完整恢复。

## 4. 搬到游戏时需处理的网页特解

| 特解 | 位置 | 游戏侧处理 |
|---|---|---|
| 相机当雷达平台（origin/forward/up 来自观察相机） | `LodDebugWebServer.radarPlatformState` | 平台位姿来自实体 transform |
| `scanSequence` 噪声按扫描周期量化 | `radarPlatformState` 内 | 游戏 tick 驱动，用真实噪声 epoch |
| `sweepAzimuth` 墙钟驱动 + 调试覆盖 | `serverSweepAzimuth`/`effectiveSweepAzimuth` | 扫描相位来自控制器 `scanAzimuth(timestampNanos)` |
| 权威杂波栅格缓存 | `clutterRaster()` | 游戏服务端生成同一 `clutterField`；客户端只解码，不维护物理状态 |
| `viewerSearch/viewerFireControl/viewerActiveSeeker` 调参 profile | 已从 core 迁入 web 层：`LodDebugWebServer` 内 `VIEWER_*_PROFILE` | 游戏只用 core 的 `navalSearch/navalFireControl/activeMissileSeeker` |

## 5. 参考实现

网页调试器已按本契约实现：`authoritativeClutterCanvas` 解码精确杂波场，
`authoritativeTargetField` 只消费后端目标跨度（已含整船轮廓与服务端保持），`drawRadarTargetVectorLayer` 把每条跨度画成
一整条独立的矢量绿色横线（日志层名 `target-vector-line`，不属于余晖层），
`authoritativeInstantaneousField` 保留为逐格诊断/旧帧兼容，PPI 直接消费不含目标的
`persistentField`。游戏 HUD 同样用独立的 `HudLayer.RADAR_TARGET` 层消费
`SearchRadarFrame.targetSpans()`。
`TerrainStreamingWebIntegrationTest` 同时验证三类雷达 API 都携带权威字段、扩展船体保留多个
即时显示单元、杂波 Base64 可无损解码到正确距离行，并禁止旧的前端重建、二次衰减和由检测
聚合自行连线路径回归。
