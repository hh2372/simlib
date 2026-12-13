package com.verr1.simlib.forge;

import com.verr1.simlib.minecraft.SimlibFeedback;
import com.verr1.simlib.minecraft.SimlibSync;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.world.LodEntityFrame;
import com.verr1.simlib.core.world.LodEntityTripleBuffer;
import com.verr1.simlib.core.world.ExternalMirrorClaims;
import com.verr1.simlib.core.world.LodPlayerMarker;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.radar.RadarRwrAlert;
import com.verr1.simlib.forge.block.SimlibRadarBlocks;
import com.verr1.simlib.forge.camera.CameraInteractionHandler;
import com.verr1.simlib.forge.camera.LockMarkers;
import com.verr1.simlib.forge.camera.SimlibCameraRegistry;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

@Mod(SimlibForgeMod.MOD_ID)
public final class SimlibForgeMod {
    public static final String MOD_ID = "simlib";
    private static final String MINECRAFT_ENTITY_PREFIX = "mc:";
    private static final boolean STARTUP_TERRAIN_LOAD = Boolean.parseBoolean(
            System.getProperty("simlib.lod.startupTerrainLoad", "true"));
    private static final int STARTUP_TERRAIN_LOAD_BLOCK_RADIUS = Integer.parseInt(
            System.getProperty("simlib.lod.startupTerrainLoadBlockRadius", "-1"));
    private static final System.Logger STARTUP_LOAD_LOG = System.getLogger("simlib.startup.terrain");
    private static volatile MinecraftTerrainLodBridge activeTerrainLodBridge;
    private final MinecraftTerrainLodBridge terrainLodBridge = new MinecraftTerrainLodBridge();
    private final Map<String, IrDebugRecorder> irDebugRecorders = new ConcurrentHashMap<>();
    private final LodEntityTripleBuffer entityTripleBuffer = new LodEntityTripleBuffer();
    // 实体状态按维度分桶，跨维度移动对应旧维度移除和新维度添加。
    private final Map<String, Map<UUID, Long>> entityStateHashes = new ConcurrentHashMap<>();
    private final Map<String, Set<UUID>> playerEntityIds = new ConcurrentHashMap<>();
    /*
     * 事件驱动实体注册表：
     * getAllEntities 只返回区块可见实体，玩家局受视距/模拟距离限制（默认 12 区块 =
     * 192 格），矿车/船/导弹等 MC 实体超出后不再进入 LOD 世界。
     * 现在 EntityJoinLevelEvent 注册（持强引用）；任何 EntityLeaveLevelEvent（包括区块
     * 卸载）都先从 LOD 世界移除，区块重载时由新的 join 事件重新注册。这样 LOD 只保留
     * 当前游戏加载区的实体，不会让远区冻结实体长期占据传感器索引。
     */
    private final Map<String, Map<UUID, TrackedEntity>> trackedEntities = new ConcurrentHashMap<>();
    private volatile boolean entityRegistryNeedsReseed = true;
    private final ConcurrentLinkedQueue<EntityFrameUpdate> pendingEntityFrames = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean entityFrameDispatchScheduled = new AtomicBoolean(false);

    /**
     * 诊断总开关：false 时跳过 SimLib 全部服务端逐 tick 与事件侧数据接入，
     * 用于 A/B 判断服务端线程卡顿（如 VS 物理队列告警、退出卡保存）是否由 SimLib 引起。
     * 单人游戏与整合服务端同 JVM，客户端指令 {@code /simlibtick on|off} 可实时切换；默认 true。
     * 关闭期间已加载的 chunk 不会重新触发装载事件，重新开启后建议重进世界补齐数据。
     */
    public static volatile boolean serverWorkEnabled = true;

    public SimlibForgeMod() {
        activeTerrainLodBridge = terrainLodBridge;
        // Forge 47 only supports no-arg or FMLModLoadingContext constructors (verified in
        // FMLModContainer.constructMod); IEventBus constructor injection is a NeoForge feature.
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();
        SyncNetwork.register();
        SimlibRadarBlocks.BLOCKS.register(modEventBus);
        SimlibRadarBlocks.ITEMS.register(modEventBus);
        SimlibRadarBlocks.BLOCK_ENTITIES.register(modEventBus);
        SimlibCameraRegistry.ENTITY_TYPES.register(modEventBus);
        SimlibCameraRegistry.ITEMS.register(modEventBus);
        com.verr1.simlib.forge.missile.SimlibMissileRegistry.ENTITY_TYPES.register(modEventBus);
        MinecraftForge.EVENT_BUS.register(this);
        MinecraftForge.EVENT_BUS.register(new CameraInteractionHandler());
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal(MOD_ID)
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("stats")
                                .executes(context -> {
                                    String line = SimlibCore.lodServer().stats().formatDebugLine() + " " + SimlibFeedback.status() + " " + SimlibSync.status();
                                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                                    return Command.SINGLE_SUCCESS;
                                }))
                        .then(Commands.literal("lod")
                                .executes(context -> {
                                    SimlibCore.startLodDebugWeb();
                                    String line = lodStatusLine();
                                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.literal("status")
                                        .executes(context -> {
                                            String line = lodStatusLine();
                                            context.getSource().sendSuccess(() -> Component.literal(line), false);
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                .then(Commands.literal("stop")
                                        .executes(context -> {
                                            SimlibCore.stopLodDebugWeb();
                                            String line = lodStatusLine();
                                            context.getSource().sendSuccess(() -> Component.literal(line), false);
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                .then(Commands.literal("start")
                                        .executes(context -> {
                                            SimlibCore.startLodDebugWeb();
                                            String line = lodStatusLine();
                                            context.getSource().sendSuccess(() -> Component.literal(line), false);
                                            return Command.SINGLE_SUCCESS;
                                        })))
                        .then(Commands.literal("lod-status")
                                .executes(context -> {
                                    String line = lodStatusLine();
                                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                                    return Command.SINGLE_SUCCESS;
                                }))
                        .then(Commands.literal("ir-record")
                                .executes(context -> {
                                    MinecraftServer server = context.getSource().getServer();
                                    IrDebugRecorder recorder = irRecorderFor(context.getSource().getLevel());
                                    String line = recorder.isRecording()
                                            ? stopIrRecording(server, recorder)
                                            : recorder.start(server);
                                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.literal("start")
                                        .executes(context -> {
                                            String line = irRecorderFor(context.getSource().getLevel())
                                                    .start(context.getSource().getServer());
                                            context.getSource().sendSuccess(() -> Component.literal(line), false);
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                .then(Commands.literal("stop")
                                        .executes(context -> {
                                            String line = stopIrRecording(
                                                    context.getSource().getServer(),
                                                    irRecorderFor(context.getSource().getLevel())
                                            );
                                            context.getSource().sendSuccess(() -> Component.literal(line), false);
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                .then(Commands.literal("status")
                                        .executes(context -> {
                                            String line = irRecorderFor(context.getSource().getLevel()).statusLine();
                                            context.getSource().sendSuccess(() -> Component.literal(line), false);
                                            return Command.SINGLE_SUCCESS;
                                        })))
                        .then(com.verr1.simlib.forge.missile.MissileCommands.build())
                        .then(Commands.literal("rwr-receiver")
                                .then(Commands.literal("mark")
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(context -> {
                                                    BlockPos pos = BlockPosArgument.getLoadedBlockPos(context, "pos");
                                                    boolean marked = VsShipSurfaceTracker.markRwrReceiverCell(
                                                            context.getSource().getLevel(), pos);
                                                    String line = marked
                                                            ? "simlib rwr-receiver: marked " + pos.toShortString()
                                                            : "simlib rwr-receiver: " + pos.toShortString()
                                                                    + " is not on a Valkyrien Skies ship";
                                                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                                                    return Command.SINGLE_SUCCESS;
                                                })))
                                .then(Commands.literal("clear")
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(context -> {
                                                    BlockPos pos = BlockPosArgument.getLoadedBlockPos(context, "pos");
                                                    boolean cleared = VsShipSurfaceTracker.clearRwrReceiverCell(
                                                            context.getSource().getLevel(), pos);
                                                    String line = cleared
                                                            ? "simlib rwr-receiver: cleared " + pos.toShortString()
                                                            : "simlib rwr-receiver: no marker at " + pos.toShortString();
                                                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                                                    return Command.SINGLE_SUCCESS;
                                                })))
                                .then(Commands.literal("status")
                                        .executes(context -> {
                                            String line = rwrReceiverStatusLine((ServerLevel) context.getSource().getLevel());
                                            context.getSource().sendSuccess(() -> Component.literal(line), false);
                                            return Command.SINGLE_SUCCESS;
                                        })))
                        .then(Commands.literal("camera")
                                .then(Commands.literal("give")
                                        .executes(SimlibForgeMod::executeCameraGive)))
        );
        // 镜头套件是纯客户端功能，另给一个无权限门槛的入口，未开作弊的存档也能取用。
        event.getDispatcher().register(
                Commands.literal("simlibcamera")
                        .then(Commands.literal("give")
                                .executes(SimlibForgeMod::executeCameraGive))
        );
    }

    private static int executeCameraGive(CommandContext<CommandSourceStack> context) {
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) {
            context.getSource().sendFailure(Component.literal(
                    "simlib camera give: 需要由玩家执行"));
            return 0;
        }
        player.getInventory().placeItemBackInInventory(
                new ItemStack(SimlibCameraRegistry.SPEED_CAMERA_ARROW_ITEM.get(), 16));
        player.getInventory().placeItemBackInInventory(
                new ItemStack(SimlibCameraRegistry.LOCK_CAMERA_ARROW_ITEM.get(), 16));
        player.getInventory().placeItemBackInInventory(
                LockMarkers.createMarkerStack());
        context.getSource().sendSuccess(() -> Component.literal(
                "simlib camera: 已发放速度镜头箭×16、锁定镜头箭×16与锁定标记器"), false);
        return Command.SINGLE_SUCCESS;
    }

    /*
     * Reports the marked-antenna RWR chain the way the core resolved it, so an operator can see
     * whether a sweep was rejected for IFF, power or band instead of only seeing no warning.
     */
    private static String rwrReceiverStatusLine(ServerLevel level) {
        String worldId = SimlibWorldIds.of(level);
        List<RadarRwrAlert> alerts = VsShipSurfaceTracker.lastRwrAlerts();
        StringBuilder builder = new StringBuilder(128);
        builder.append("simlib rwr-receiver: markers=")
                .append(SimlibCore.lodServer().radarRwrReceiverMarkers(worldId).size())
                .append(" resolved=")
                .append(SimlibCore.lodServer().radarRwrReceivers(worldId).size())
                .append(" evaluations=")
                .append(alerts.size());
        for (RadarRwrAlert alert : alerts) {
            builder.append(' ').append(alert.receiverId()).append('/').append(alert.radarId())
                    .append('=').append(alert.verdict());
        }
        return builder.toString();
    }

    private static String lodStatusLine() {
        return SimlibCore.lodServer().stats().formatDebugLine()
                + " "
                + SimlibCore.lodDebugWeb().formatDebugLine()
                + " "
                + activeTerrainLodBridge.formatDebugLine()
                + " "
                + VsShipSurfaceTracker.formatDebugLine();
    }

    private IrDebugRecorder irRecorderFor(Level level) {
        if (!(level instanceof ServerLevel serverLevel)) {
            throw new IllegalStateException("simlib ir-record requires a server level");
        }
        return irDebugRecorders.computeIfAbsent(SimlibWorldIds.of(serverLevel), IrDebugRecorder::new);
    }

    private String stopIrRecording(MinecraftServer server, IrDebugRecorder recorder) {
        try {
            IrDebugRecorder.StopResult result = recorder.stop(server);
            return result.message();
        } catch (IOException error) {
            return "simlib ir-record: failed to save recording: " + error.getClass().getSimpleName()
                    + " " + (error.getMessage() == null ? "" : error.getMessage());
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (!serverWorkEnabled) {
            // While the work switch is off, entity join events are ignored; arm the reseed
            // so re-enabling backfills the registry from loaded entities.
            entityRegistryNeedsReseed = true;
            return;
        }
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        ensureCoreStarted();
        SimlibCore.lodServer().ensureWorkerAlive();
        SimlibSync.tick(event.getServer());
        long remaining = terrainLodBridge.flushDirtyCells();
        terrainLodBridge.recordMovingCapture(VsShipSurfaceTracker.tick(event.getServer(), remaining));
        // Drain queued core world events and dispatch to platform listeners on the main
        // thread (tick boundary, no core locks held).
        SimlibCore.lodServer().drainAllEvents(SimlibEvents::dispatch);
        syncEntities(event.getServer());
        if (event.getServer().getTickCount() % 10 == 0) {
            for (ServerLevel level : event.getServer().getAllLevels()) {
                var pages = SimlibCore.lodServer().engine().terrainPages(SimlibWorldIds.of(level));
                if (pages != null) for (var player : level.players()) {
                    pages.nearby(player.getBlockX() >> 4, player.getBlockZ() >> 4);
                }
            }
        }
        for (IrDebugRecorder recorder : irDebugRecorders.values()) {
            recorder.tick(event.getServer());
        }
    }

    @SubscribeEvent
    public void onSaveOpen(net.minecraftforge.event.server.ServerAboutToStartEvent event) {
        var root = event.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        SimlibCore.lodServer().beginSession(root.resolve("simlib").resolve("terrain"));
        SimlibFeedback.start(event.getServer());
        SimlibSync.start(event.getServer(), new SyncNetwork());
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        boolean legacy = Boolean.getBoolean("simlib.terrain.legacy");
        var materials = MinecraftTerrainLodBridge.prepareMaterials(!legacy && STARTUP_TERRAIN_LOAD);
        if (!legacy) {
            var root = event.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
            for (ServerLevel level : event.getServer().getAllLevels()) {
                var directory = net.minecraft.world.level.dimension.DimensionType.getStorageFolder(
                        level.dimension(), root).resolve("region");
                var pages = SimlibCore.lodServer().engine().openTerrain(SimlibWorldIds.of(level),null);
                if (materials != null) pages.startBaker(directory,materials);
            }
            return;
        }
        if (!serverWorkEnabled || !STARTUP_TERRAIN_LOAD) {
            return;
        }
        ensureCoreStarted();
        List<String> worldIds = new ArrayList<>();
        for (ServerLevel level : event.getServer().getAllLevels()) {
            worldIds.add(SimlibWorldIds.of(level));
        }
        for (String worldId : worldIds) {
            SimlibCore.lodServer().submit(engine -> {
                int loaded = STARTUP_TERRAIN_LOAD_BLOCK_RADIUS > 0
                        ? engine.loadCachedTerrainChunksInBlockRadius(worldId, STARTUP_TERRAIN_LOAD_BLOCK_RADIUS)
                        : engine.loadCachedTerrainChunks(worldId);
                if (loaded > 0) {
                    STARTUP_LOAD_LOG.log(System.Logger.Level.INFO,
                            "startup terrain load: world=" + worldId + " loaded=" + loaded + " chunks");
                }
            });
        }
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        SimlibSync.stop(event.getServer());
        SimlibFeedback.stop(event.getServer());
        SimlibCore.clearWorldStates();
        // External twin drivers die with the server: their claims must not leak into the
        // next session's auto-mirror (a stale claim would silently hide that entity).
        ExternalMirrorClaims.clear();
        // Only session-scoped listeners are dropped; persistent SimlibEvents.register
        // subscriptions (the normal mod-init pattern) survive a world exit/rejoin.
        SimlibEvents.clearSession();
        VsShipSurfaceTracker.reset();
        terrainLodBridge.reset();
        irDebugRecorders.clear();
        // Event-driven entity registry is level-bound; a stopped server's levels are dead.
        // Clear it so a rejoin re-registers from the fresh server's join events.
        trackedEntities.clear();
        entityStateHashes.clear();
        playerEntityIds.clear();
        entityRegistryNeedsReseed = true;
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (!serverWorkEnabled) {
            return;
        }
        ensureCoreStarted();
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            if (isVsShipyardPosition(level, chunk.getPos().getWorldPosition())) {
                VsShipSurfaceTracker.chunkLoaded(level, chunk);
                return;
            }
            terrainLodBridge.ensureChunk(level, chunk);
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk)
            VsShipSurfaceTracker.chunkUnloaded(level, chunk);
    }

    @SubscribeEvent
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!serverWorkEnabled) {
            return;
        }
        ensureCoreStarted();
        boolean shipyard = isVsShipyardPosition(event.getLevel(), event.getPos());
        if (!shipyard) {
            terrainLodBridge.markDirty(event.getLevel(), event.getPos());
        } else {
            VsShipSurfaceTracker.onPotentialVsBlockChanged(event.getLevel(), event.getPos());
        }
    }

    @SubscribeEvent
    public void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (!serverWorkEnabled) {
            return;
        }
        ensureCoreStarted();
        boolean shipyard = isVsShipyardPosition(event.getLevel(), event.getPos());
        if (!shipyard) {
            terrainLodBridge.markDirty(event.getLevel(), event.getPos());
        } else {
            VsShipSurfaceTracker.onPotentialVsBlockChanged(event.getLevel(), event.getPos());
        }
    }

    @SubscribeEvent
    public void onFluidPlaceBlock(BlockEvent.FluidPlaceBlockEvent event) {
        if (!serverWorkEnabled) {
            return;
        }
        ensureCoreStarted();
        boolean shipyard = isVsShipyardPosition(event.getLevel(), event.getPos());
        if (!shipyard) {
            terrainLodBridge.markDirty(event.getLevel(), event.getPos());
        } else {
            VsShipSurfaceTracker.onPotentialVsBlockChanged(event.getLevel(), event.getPos());
        }
    }

    private static void ensureCoreStarted() {
        SimlibCore.start();
    }

    @SubscribeEvent
    public void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!serverWorkEnabled) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = event.getEntity();
        if (!shouldTrackEntity(entity)) {
            return;
        }
        // Externally claimed entities are fully
        // managed by their claimer: no auto mirror, no leave-side removal either.
        if (ExternalMirrorClaims.isClaimed(SimlibWorldIds.of(level), entity.getUUID())) {
            return;
        }
        registerTrackedEntity(level, entity);
    }

    @SubscribeEvent
    public void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (!serverWorkEnabled) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = event.getEntity();
        Map<UUID, TrackedEntity> bucket = trackedEntities.get(SimlibWorldIds.of(level));
        if (bucket == null) {
            return;
        }
        TrackedEntity tracked = bucket.get(entity.getUUID());
        if (tracked == null) {
            return;
        }
        // LOD mirrors the currently loaded game state. Chunk-unloaded entities must not
        // remain frozen in long-range sensor indexes; a later chunk join re-registers them.
        tracked.markDead();
    }

    private void syncEntities(MinecraftServer server) {
        if (entityRegistryNeedsReseed) {
            // First tick after startup or after /simlibtick re-enabled the work switch:
            // backfill the registry from loaded entities (joins that happened while the
            // switch was off fired no events).
            reseedEntityRegistry(server);
            entityRegistryNeedsReseed = false;
        }
        for (Map.Entry<String, Map<UUID, TrackedEntity>> entry : trackedEntities.entrySet()) {
            syncEntityBucket(entry.getKey(), entry.getValue());
        }
    }

    private void reseedEntityRegistry(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (shouldTrackEntity(entity)) {
                    registerTrackedEntity(level, entity);
                }
            }
        }
    }

    private void registerTrackedEntity(ServerLevel level, Entity entity) {
        UUID uuid = entity.getUUID();
        Map<UUID, TrackedEntity> bucket = trackedEntities.computeIfAbsent(
                SimlibWorldIds.of(level), key -> new ConcurrentHashMap<>());
        TrackedEntity tracked = bucket.get(uuid);
        if (tracked == null) {
            bucket.put(uuid, new TrackedEntity(uuid, entity));
        } else {
            // Rejoin after detach (chunk reload) or revive before the removal frame ran:
            // swap in the fresh reference and resume live updates.
            tracked.attach(entity);
        }
    }

    private void syncEntityBucket(String worldId, Map<UUID, TrackedEntity> bucket) {
        if (bucket.isEmpty()) {
            trackedEntities.remove(worldId, bucket);
            return;
        }
        LodEntityFrame frame = entityTripleBuffer.acquireWriteFrame();
        if (frame == null) {
            return;
        }
        List<String> removedEntityIds = new ArrayList<>();
        List<String> removedPlayerIds = new ArrayList<>();
        Set<UUID> removedEntityUuids = new HashSet<>();
        Map<UUID, Long> changedHashes = new HashMap<>();
        try {
            // Server thread only: translate Minecraft objects into SimLib-owned snapshots.
            Map<UUID, Long> levelHashes = entityStateHashes.computeIfAbsent(
                    worldId, key -> new ConcurrentHashMap<>());
            frame.begin(System.nanoTime());
            for (TrackedEntity tracked : bucket.values()) {
                Entity entity = tracked.entity();
                // Self-heal for a claim that arrived while the entity was already tracked:
                // drop the auto mirror once so the claimer owns mc:<uuid> from now on.
                if (ExternalMirrorClaims.isClaimed(worldId, tracked.uuid())) {
                    bucket.remove(tracked.uuid());
                    removedEntityIds.add(MINECRAFT_ENTITY_PREFIX + tracked.uuid());
                    removedEntityUuids.add(tracked.uuid());
                    if (entity instanceof ServerPlayer) {
                        removedPlayerIds.add(tracked.uuid().toString());
                    }
                    continue;
                }
                if (tracked.isDead()) {
                    bucket.remove(tracked.uuid());
                    removedEntityIds.add(MINECRAFT_ENTITY_PREFIX + tracked.uuid());
                    removedEntityUuids.add(tracked.uuid());
                    if (entity instanceof ServerPlayer) {
                        removedPlayerIds.add(tracked.uuid().toString());
                    }
                    continue;
                }
                boolean playerEntity = entity instanceof ServerPlayer;
                long stateHash = hashEntityState(entity, playerEntity);
                Long previousHash = levelHashes.get(tracked.uuid());
                if (previousHash == null || previousHash.longValue() != stateHash) {
                    captureEntity(frame, entity);
                    changedHashes.put(tracked.uuid(), stateHash);
                }
            }
            frame.publish();
        } catch (RuntimeException error) {
            entityTripleBuffer.release(frame);
            return;
        }
        if (frame.size() == 0 && removedEntityIds.isEmpty() && removedPlayerIds.isEmpty()) {
            entityTripleBuffer.release(frame);
            return;
        }
        pendingEntityFrames.add(new EntityFrameUpdate(
                worldId,
                frame,
                List.copyOf(removedEntityIds),
                List.copyOf(removedPlayerIds),
                Set.copyOf(removedEntityUuids),
                Map.copyOf(changedHashes)
        ));
        scheduleEntityFrameDispatch();
    }

    private void scheduleEntityFrameDispatch() {
        if (!entityFrameDispatchScheduled.compareAndSet(false, true)) {
            return;
        }
        boolean accepted = SimlibCore.lodServer().submitPriority(this::drainEntityFrames);
        if (!accepted) {
            entityFrameDispatchScheduled.set(false);
        }
    }

    private void drainEntityFrames(LodWorldEngine engine) {
        try {
            EntityFrameUpdate update;
            while ((update = pendingEntityFrames.poll()) != null) {
                try {
                    applyEntityFrame(engine, update);
                } finally {
                    releaseEntityFrameUpdate(update);
                }
            }
        } finally {
            entityFrameDispatchScheduled.set(false);
            if (!pendingEntityFrames.isEmpty()) {
                scheduleEntityFrameDispatch();
            }
        }
    }

    private void applyEntityFrame(LodWorldEngine engine, EntityFrameUpdate update) {
        LodEntityFrame frame = update.frame();
        List<VolumetricThermalSource> entities = new ArrayList<>(frame.size());
        List<LodPlayerMarker> players = new ArrayList<>();
        for (int index = 0; index < frame.size(); index++) {
            entities.add(frame.toVolumetricThermalSource(MINECRAFT_ENTITY_PREFIX, index));
            if (frame.isPlayer(index)) {
                players.add(frame.toPlayerMarker(index));
            }
        }
        engine.world(update.worldId()).updateVolumetricThermalSources(
                MINECRAFT_ENTITY_PREFIX, entities, update.removedEntityIds()
        );
        engine.world(update.worldId()).updatePlayerMarkers(players, update.removedPlayerIds());
        Map<UUID, Long> levelHashes = entityStateHashes.computeIfAbsent(
                update.worldId(), key -> new ConcurrentHashMap<>());
        Set<UUID> levelPlayers = playerEntityIds.computeIfAbsent(
                update.worldId(), key -> ConcurrentHashMap.newKeySet());
        for (UUID uuid : update.removedEntityUuids()) {
            levelHashes.remove(uuid);
            levelPlayers.remove(uuid);
        }
        for (int index = 0; index < frame.size(); index++) {
            UUID uuid = frame.uuid(index);
            Long hash = update.changedHashes().get(uuid);
            if (hash != null) {
                levelHashes.put(uuid, hash);
            }
            if (frame.isPlayer(index)) {
                levelPlayers.add(uuid);
            } else {
                levelPlayers.remove(uuid);
            }
        }
    }

    private void releaseEntityFrameUpdate(EntityFrameUpdate update) {
        if (update != null) {
            entityTripleBuffer.release(update.frame());
        }
    }

    private static boolean shouldTrackEntity(Entity entity) {
        return !entity.isRemoved()
                && (!(entity instanceof LivingEntity) || entity instanceof ServerPlayer)
                && !(entity instanceof ItemEntity)
                && !(entity instanceof ExperienceOrb);
    }

    private static void captureEntity(LodEntityFrame frame, Entity entity) {
        AABB bounds = entity.getBoundingBox();
        Vec3 velocity = entity.getDeltaMovement();
        boolean playerEntity = entity instanceof ServerPlayer;
        String displayName = entity instanceof ServerPlayer player
                ? player.getGameProfile().getName()
                : null;
        frame.add(
                entity.getUUID(),
                displayName,
                playerEntity,
                entity.getX(),
                entity.getY(),
                entity.getZ(),
                velocity.x,
                velocity.y,
                velocity.z,
                bounds.minX,
                bounds.minY,
                bounds.minZ,
                bounds.maxX,
                bounds.maxY,
                bounds.maxZ
        );
    }

    private static long hashEntityState(Entity entity, boolean playerEntity) {
        AABB bounds = entity.getBoundingBox();
        Vec3 velocity = entity.getDeltaMovement();
        long hash = 0xcbf29ce484222325L;
        hash = mix(hash, Double.doubleToLongBits(entity.getX()));
        hash = mix(hash, Double.doubleToLongBits(entity.getY()));
        hash = mix(hash, Double.doubleToLongBits(entity.getZ()));
        hash = mix(hash, Double.doubleToLongBits(velocity.x));
        hash = mix(hash, Double.doubleToLongBits(velocity.y));
        hash = mix(hash, Double.doubleToLongBits(velocity.z));
        hash = mix(hash, Double.doubleToLongBits(bounds.minX));
        hash = mix(hash, Double.doubleToLongBits(bounds.minY));
        hash = mix(hash, Double.doubleToLongBits(bounds.minZ));
        hash = mix(hash, Double.doubleToLongBits(bounds.maxX));
        hash = mix(hash, Double.doubleToLongBits(bounds.maxY));
        hash = mix(hash, Double.doubleToLongBits(bounds.maxZ));
        hash = mix(hash, playerEntity ? 1L : 0L);
        if (entity instanceof ServerPlayer player) {
            hash = mix(hash, player.getGameProfile().getName().hashCode());
        }
        return hash;
    }

    private static long mix(long hash, long value) {
        return (hash ^ value) * 0x100000001b3L;
    }

    private record EntityFrameUpdate(
            String worldId,
            LodEntityFrame frame,
            List<String> removedEntityIds,
            List<String> removedPlayerIds,
            Set<UUID> removedEntityUuids,
            Map<UUID, Long> changedHashes
    ) {
    }

    /**
     * Strongly referenced tracked entity. A leave event marks it dead for the next LOD frame;
     * a same-tick rejoin can still attach the fresh instance before that frame is published.
     */
    private static final class TrackedEntity {
        private final UUID uuid;
        private volatile Entity entity;
        private volatile boolean dead;

        private TrackedEntity(UUID uuid, Entity entity) {
            this.uuid = uuid;
            this.entity = entity;
        }

        private UUID uuid() {
            return uuid;
        }

        private Entity entity() {
            return entity;
        }

        private boolean isDead() {
            return dead;
        }

        private void attach(Entity fresh) {
            entity = fresh;
            dead = false;
        }

        private void markDead() {
            dead = true;
        }
    }

    /** Called by the LevelChunk mixin so non-Forge-event changes (pistons/mods/etc.) update LOD. */
    public static void onChunkBlockStateChanged(Level level, BlockPos pos) {
        if (!isVsShipyardPosition(level, pos)) onTerrainBlockChanged(level, pos);
    }

    public static void onTerrainBlockChanged(Level level, BlockPos pos) {
        MinecraftTerrainLodBridge bridge = activeTerrainLodBridge;
        if (serverWorkEnabled && bridge != null) {
            bridge.markDirty(level, pos);
        }
    }

    private static boolean isVsShipyardPosition(net.minecraft.world.level.LevelAccessor level, BlockPos pos) {
        return level instanceof ServerLevel serverLevel
                && VSGameUtilsKt.getShipManagingPos(serverLevel, pos) != null;
    }
}
