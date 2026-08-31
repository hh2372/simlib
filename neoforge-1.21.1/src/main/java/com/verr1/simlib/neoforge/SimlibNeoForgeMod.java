package com.verr1.simlib.neoforge;

import com.mojang.brigadier.Command;
import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.world.LodEntityFrame;
import com.verr1.simlib.core.world.LodEntityTripleBuffer;
import com.verr1.simlib.core.world.ExternalMirrorClaims;
import com.verr1.simlib.core.world.LodPlayerMarker;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.radar.RadarRwrAlert;
import com.verr1.simlib.neoforge.block.SimlibRadarBlocks;
import com.verr1.simlib.neoforge.hud.SimlibHudRenderer;
import com.verr1.simlib.neoforge.network.HeightfieldNetwork;
import com.verr1.simlib.neoforge.network.SensorFrameNetwork;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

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

@Mod(SimlibNeoForgeMod.MOD_ID)
public final class SimlibNeoForgeMod {
    public static final String MOD_ID = "simlib";
    private static final String MINECRAFT_ENTITY_PREFIX = "mc:";
    private static final boolean STARTUP_TERRAIN_LOAD = Boolean.parseBoolean(
            System.getProperty("simlib.lod.startupTerrainLoad", "true"));
    private static final int STARTUP_TERRAIN_LOAD_BLOCK_RADIUS = Integer.parseInt(
            System.getProperty("simlib.lod.startupTerrainLoadBlockRadius", "-1"));
    private static final System.Logger STARTUP_LOAD_LOG = System.getLogger("simlib.startup.terrain");
    private final MinecraftTerrainLodBridge terrainLodBridge = new MinecraftTerrainLodBridge();
    private final SimlibHudRenderer hudRenderer = SimlibHudRenderer.INSTANCE;
    private final LodEntityTripleBuffer entityTripleBuffer = new LodEntityTripleBuffer();
    // 实体差分状态按维度 worldId 分桶（2026-08-18 修复）：此前两张表全维度共享，每个维度的
    // “未见即移除”扫描会把其他维度实体的哈希互相清空，差分每 tick 失效、全部实体全量重捕。
    // 分桶后移除判定只在同维度键集上进行；实体跨维度旅行天然表现为旧维度移除 + 新维度新增。
    private final Map<String, Map<UUID, Long>> entityStateHashes = new ConcurrentHashMap<>();
    private final Map<String, Set<UUID>> playerEntityIds = new ConcurrentHashMap<>();
    /*
     * 事件驱动实体注册表（2026-08-21，与 Forge 同构，替代 level.getAllEntities() 每 tick 轮询）：
     * getAllEntities 只返回区块可见实体，受视距/模拟距离限制，矿车/船/导弹等 MC 实体超出后
     * 不再进入 LOD 世界。EntityJoinLevelEvent 注册（持强引用）；任何 leave（包括区块卸载）
     * 都先从 LOD 世界删除，重载时由 join 重新注册。每 tick 仍轮询在区实体刷新位姿/哈希。
     */
    private final Map<String, Map<UUID, TrackedEntity>> trackedEntities = new ConcurrentHashMap<>();
    private volatile boolean entityRegistryNeedsReseed = true;
    private final ConcurrentLinkedQueue<EntityFrameUpdate> pendingEntityFrames = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean entityFrameDispatchScheduled = new AtomicBoolean(false);
    private final Set<UUID> heightfieldSyncedPlayers = ConcurrentHashMap.newKeySet();

    public SimlibNeoForgeMod(IEventBus modEventBus) {
        SimlibRadarBlocks.BLOCKS.register(modEventBus);
        SimlibRadarBlocks.ITEMS.register(modEventBus);
        SimlibRadarBlocks.BLOCK_ENTITIES.register(modEventBus);
        com.verr1.simlib.neoforge.missile.SimlibMissileRegistry.ENTITY_TYPES.register(modEventBus);
        NeoForge.EVENT_BUS.register(this);
        modEventBus.addListener(hudRenderer::onRegisterGuiLayers);
        modEventBus.addListener(this::onRegisterPayloads);
    }

    private void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        HeightfieldNetwork.register(registrar);
        SensorFrameNetwork.register(registrar);
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        ensureTerrainCacheLoaded();
        event.getDispatcher().register(
                Commands.literal(MOD_ID)
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("stats")
                                .executes(context -> {
                                    String line = SimlibCore.lodServer().stats().formatDebugLine();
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
                        .then(com.verr1.simlib.neoforge.missile.MissileCommands.build())
                        .then(Commands.literal("rwr-receiver")
                                .then(Commands.literal("mark")
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(context -> {
                                                    BlockPos pos = BlockPosArgument.getLoadedBlockPos(context, "pos");
                                                    boolean marked = SableBridge.markRwrReceiverCell(
                                                            context.getSource().getLevel(), pos);
                                                    String line = marked
                                                            ? "simlib rwr-receiver: marked " + pos.toShortString()
                                                            : "simlib rwr-receiver: " + pos.toShortString()
                                                                    + " is not on a Sable sub-level";
                                                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                                                    return Command.SINGLE_SUCCESS;
                                                })))
                                .then(Commands.literal("clear")
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(context -> {
                                                    BlockPos pos = BlockPosArgument.getLoadedBlockPos(context, "pos");
                                                    boolean cleared = SableBridge.clearRwrReceiverCell(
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
        );
    }

    /*
     * Reports the marked-antenna RWR chain the way the core resolved it, so an operator can see
     * whether a sweep was rejected for IFF, power or band instead of only seeing no warning.
     */
    private static String rwrReceiverStatusLine(ServerLevel level) {
        String worldId = SimlibWorldIds.of(level);
        List<RadarRwrAlert> alerts = SableBridge.lastRwrAlerts();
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

    private String lodStatusLine() {
        return SimlibCore.lodServer().stats().formatDebugLine()
                + " "
                + SimlibCore.lodDebugWeb().formatDebugLine()
                + " "
                + terrainLodBridge.formatDebugLine()
                + " "
                + SableBridge.formatDebugLine();
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        ensureCoreStarted();
        SimlibCore.lodServer().ensureWorkerAlive();
        ensureTerrainCacheLoaded();
        SableBridge.tick(event.getServer());
        // Drain queued core world events and dispatch to platform listeners on the main
        // thread (tick boundary, no core locks held).
        SimlibCore.lodServer().drainAllEvents(SimlibEvents::dispatch);
        syncEntities(event.getServer());
        terrainLodBridge.flushDirtyCells();
        hudRenderer.tick(event.getServer());
        syncHeightfieldClients(event.getServer());
    }

    /**
     * Startup terrain readback (plan A): after a restart the in-memory LOD world is empty and
     * only re-streams chunks players walk into (4/tick). Persisted .slor data is submitted to
     * the worker queue once per dimension so rays/sensors see the whole previously explored
     * world immediately. Live snapshots still refresh any chunk the game loads afterwards
     * (bridge keys off terrainChunkLiveSnapshotted). Disable with
     * {@code -Dsimlib.lod.startupTerrainLoad=false}; cap by origin radius (blocks) with
     * {@code -Dsimlib.lod.startupTerrainLoadBlockRadius=N}.
     */
    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        if (!STARTUP_TERRAIN_LOAD) {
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
        SimlibCore.clearWorldStates();
        // External twin drivers die with the server: their claims must not leak into the
        // next session's auto-mirror (a stale claim would silently hide that entity).
        ExternalMirrorClaims.clear();
        // Only session-scoped listeners are dropped; persistent SimlibEvents.register
        // subscriptions (the normal mod-init pattern) survive a world exit/rejoin.
        SimlibEvents.clearSession();
        SableBridge.reset();
        terrainLodBridge.reset();
        // Event-driven entity registry is level-bound; a stopped server's levels are dead.
        trackedEntities.clear();
        entityStateHashes.clear();
        playerEntityIds.clear();
        entityRegistryNeedsReseed = true;
    }

    @SubscribeEvent
    public void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = event.getEntity();
        if (!shouldTrackEntity(entity)) {
            return;
        }
        // Externally claimed entities (e.g. mwr missile twins owning mc:<uuid>) are fully
        // managed by their claimer: no auto mirror, no leave-side removal either.
        if (ExternalMirrorClaims.isClaimed(SimlibWorldIds.of(level), entity.getUUID())) {
            return;
        }
        registerTrackedEntity(level, entity);
    }

    @SubscribeEvent
    public void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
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
        tracked.markDead();
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            heightfieldSyncedPlayers.remove(player.getUUID());
            hudRenderer.onPlayerLoggedOut(player);
        }
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        ensureCoreStarted();
        ensureTerrainCacheLoaded();
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            terrainLodBridge.ensureChunk(level, chunk);
            sendHeightfield(level, chunk);
        }
    }

    @SubscribeEvent
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        ensureCoreStarted();
        ensureTerrainCacheLoaded();
        terrainLodBridge.markDirty(event.getLevel(), event.getPos());
        SableBridge.onPotentialBlockChanged(event.getLevel(), event.getPos());
        if (event.getLevel() instanceof ServerLevel level) {
            sendHeightfieldForPos(level, event.getPos());
        }
    }

    @SubscribeEvent
    public void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        ensureCoreStarted();
        ensureTerrainCacheLoaded();
        terrainLodBridge.markDirty(event.getLevel(), event.getPos());
        SableBridge.onPotentialBlockChanged(event.getLevel(), event.getPos());
        if (event.getLevel() instanceof ServerLevel level) {
            sendHeightfieldForPos(level, event.getPos());
        }
    }

    @SubscribeEvent
    public void onFluidPlaceBlock(BlockEvent.FluidPlaceBlockEvent event) {
        ensureCoreStarted();
        ensureTerrainCacheLoaded();
        terrainLodBridge.markDirty(event.getLevel(), event.getPos());
        SableBridge.onPotentialBlockChanged(event.getLevel(), event.getPos());
        if (event.getLevel() instanceof ServerLevel level) {
            sendHeightfieldForPos(level, event.getPos());
        }
    }

    private static void ensureCoreStarted() {
        SimlibCore.start();
    }

    private static void sendHeightfield(ServerLevel level, LevelChunk chunk) {
        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
            HeightfieldNetwork.sendToPlayer(player, level, chunk, SimlibWorldIds.of(level));
        }
    }

    private static void sendHeightfieldForPos(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(
                Math.floorDiv(pos.getX(), 16),
                Math.floorDiv(pos.getZ(), 16)
        );
        if (chunk != null) {
            sendHeightfield(level, chunk);
        }
    }

    private void syncHeightfieldClients(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!heightfieldSyncedPlayers.add(player.getUUID())) {
                continue;
            }
            sendHeightfieldRadius(player);
        }
    }

    private static void sendHeightfieldRadius(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        int radius = 8;
        int centerX = player.blockPosition().getX() >> 4;
        int centerZ = player.blockPosition().getZ() >> 4;
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(centerX + dx, centerZ + dz);
                if (chunk != null) {
                    HeightfieldNetwork.sendToPlayer(player, level, chunk, SimlibWorldIds.of(level));
                }
            }
        }
    }

    private void ensureTerrainCacheLoaded() {
        ensureCoreStarted();
    }

    private void syncEntities(MinecraftServer server) {
        if (entityRegistryNeedsReseed) {
            // First tick after startup: backfill the registry from loaded entities
            // (protects against any join event fired before this mod registered).
            for (ServerLevel level : server.getAllLevels()) {
                for (Entity entity : level.getAllEntities()) {
                    if (shouldTrackEntity(entity)) {
                        registerTrackedEntity(level, entity);
                    }
                }
            }
            entityRegistryNeedsReseed = false;
        }
        for (Map.Entry<String, Map<UUID, TrackedEntity>> entry : trackedEntities.entrySet()) {
            syncEntityBucket(entry.getKey(), entry.getValue());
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
            // Rejoin after detach (chunk reload) or revive before the removal frame ran.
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

    /** Strongly referenced while loaded; a leave is removed on the next LOD frame. */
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
}
