/*
 * Decompiled with CFR 0.152.
 */
package com.verr1.simlib.forge;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.ExposedGridFaceKey;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.radar.RadarRwrAlert;
import com.verr1.simlib.core.radar.RadarRwrReceiver;
import com.verr1.simlib.core.radar.RadarRwrReceiverMarker;
import com.verr1.simlib.core.radar.RadarTargetAttributeClassifier;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.surface.SurfaceFacePatchBuilder;
import com.verr1.simlib.core.surface.SurfacePatchAudit;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBi;
import org.joml.primitives.AABBdc;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

public final class VsShipSurfaceTracker {
    private static final String ENTITY_PREFIX = "vs:ship:";
    private static final String RWR_RECEIVER_INFIX = ":rwr:";
    private static final int RWR_ALERT_TICK_INTERVAL = 4;
    private static final int SHIP_DISCOVERY_TICK_INTERVAL = 4;
    /*
     * A block carrying this tag is an RWR antenna as soon as it is scanned or changed, so a
     * datapack can declare receiver blocks without any Java hook. Air cells cannot be tagged
     * and are marked through markRwrReceiverCell instead.
     */
    private static final TagKey<Block> RWR_RECEIVER_TAG = TagKey.create(Registries.BLOCK, new ResourceLocation("simlib", "rwr_receiver"));
    private static final int TEXTURE_RESOLUTION = 64;
    private static final int MAX_CHANGES_PER_TICK = 256;
    private static final int MAX_SCAN_BLOCKS_PER_TICK = 8192;
    private static final int MAX_SCAN_FACES_PER_PATCH = 8192;
    private static final long MAX_SCAN_NANOS_PER_TICK = TimeUnit.MILLISECONDS.toNanos(4);
    private static final int DEBUG_EVENT_LIMIT = 8192;
    private static final ConcurrentLinkedQueue<BlockChange> CHANGES = new ConcurrentLinkedQueue();
    /** Deduplicates the Mixin + Forge-event reports for the same shipyard block. */
    private static final Set<BlockChangeKey> QUEUED_CHANGE_KEYS = ConcurrentHashMap.newKeySet();
    private static final Map<Long, ShipSurfaceState> STATES = new LinkedHashMap<Long, ShipSurfaceState>();
    /** Per-server-tick shipyard chunk cache; VS-loaded chunks may be absent from getChunkNow. */
    private static final Map<ChunkReadKey, LevelChunk> SHIPYARD_CHUNKS = new LinkedHashMap<>();
    private static final Set<ChunkReadKey> MISSING_SHIPYARD_CHUNKS = new LinkedHashSet<>();
    private static final Object DEBUG_EVENT_LOCK = new Object();
    private static final ArrayDeque<String> DEBUG_EVENTS = new ArrayDeque();
    private static final AtomicLong DISCOVERED_SHIPS = new AtomicLong();
    private static final AtomicLong QUEUED_CHANGES = new AtomicLong();
    private static final AtomicLong PROCESSED_CHANGES = new AtomicLong();
    private static final AtomicLong SCANNED_BLOCKS = new AtomicLong();
    private static final AtomicLong SCANNED_NON_AIR_BLOCKS = new AtomicLong();
    private static final AtomicLong SCANNED_SURFACE_BLOCKS = new AtomicLong();
    private static final AtomicLong SUBMITTED_PATCHES = new AtomicLong();
    private static final AtomicLong SUBMITTED_UPSERTS = new AtomicLong();
    private static final AtomicLong SUBMITTED_REMOVES = new AtomicLong();
    private static final AtomicLong SUBMITTED_ATTRIBUTES = new AtomicLong();
    private static final AtomicLong SUBMITTED_RWR_RECEIVERS = new AtomicLong();
    private static final AtomicLong REMOVED_RWR_RECEIVERS = new AtomicLong();
    private static final AtomicLong RWR_ALERTS = new AtomicLong();
    private static final AtomicLong REJECTED_PATCHES = new AtomicLong();
    private static final AtomicLong REMOVED_SHIPS = new AtomicLong();
    private static final AtomicLong SURFACE_RESETS = new AtomicLong();
    private static final AtomicLong BOUNDS_EXPANSIONS = new AtomicLong();
    /** Latest-only pose mailbox: a slow worker skips stale frames instead of replaying them. */
    private static final AtomicReference<List<PoseUpdate>> LATEST_POSES = new AtomicReference<>();
    private static final AtomicBoolean POSE_DISPATCH_SCHEDULED = new AtomicBoolean(false);
    /** Heavy per-face JSON tracing is opt-in while an IR recorder is active. */
    private static final AtomicInteger DEBUG_CAPTURE_USERS = new AtomicInteger();
    private static int discoverTicks = 0;
    private static int rwrTicks = 0;
    private static int scanRoundRobinOffset = 0;
    private static volatile List<RadarRwrAlert> lastRwrAlerts = List.of();
    private static long debugEventSequence = 0L;
    /*
     * LOD only mirrors VS loadedShips, not allShips (which includes offline persisted hulls).
     * Five consecutive 200ms discovery misses absorb a transient VS reload but remove a ship
     * that actually left the loaded set after about one second.
     */
    private static final int SHIP_REMOVAL_GRACE_DISCOVERIES = 5;

    private VsShipSurfaceTracker() {
    }

    /** Drops all tracker state and queued changes; called when the server stops. */
    public static void reset() {
        CHANGES.clear();
        QUEUED_CHANGE_KEYS.clear();
        STATES.clear();
        SHIPYARD_CHUNKS.clear();
        MISSING_SHIPYARD_CHUNKS.clear();
        LATEST_POSES.set(null);
        POSE_DISPATCH_SCHEDULED.set(false);
        DEBUG_CAPTURE_USERS.set(0);
        synchronized (DEBUG_EVENT_LOCK) {
            DEBUG_EVENTS.clear();
        }
        discoverTicks = 0;
        rwrTicks = 0;
        scanRoundRobinOffset = 0;
        lastRwrAlerts = List.of();
    }

    static void beginDebugCapture() {
        DEBUG_CAPTURE_USERS.incrementAndGet();
    }

    static void endDebugCapture() {
        DEBUG_CAPTURE_USERS.updateAndGet(value -> Math.max(0, value - 1));
    }

    private static boolean debugCaptureEnabled() {
        return DEBUG_CAPTURE_USERS.get() > 0;
    }

    public static void onVsBlockStateChanged(Level level, BlockPos pos, BlockState previousState, BlockState newState, Ship ship) {
        if (!(level instanceof ServerLevel)) {
            return;
        }
        ServerLevel serverLevel = (ServerLevel)level;
        if (enqueueChange(serverLevel, pos, previousState, newState, ship.getId())) {
            VsShipSurfaceTracker.recordBlockEvent("vsBlockStateChangedQueued", serverLevel, pos, ship.getId(), previousState, newState, newState);
        }
    }

    public static void onPotentialVsBlockChanged(LevelAccessor level, BlockPos pos) {
        if (!(level instanceof ServerLevel)) {
            return;
        }
        ServerLevel serverLevel = (ServerLevel)level;
        Ship ship = VSGameUtilsKt.getShipManagingPos((ServerLevel)serverLevel, (BlockPos)pos);
        if (ship == null) {
            return;
        }
        if (enqueueChange(serverLevel, pos, null, null, ship.getId())) {
            VsShipSurfaceTracker.recordBlockEvent("potentialVsBlockChangedQueued", serverLevel, pos, ship.getId(), null, null, null);
        }
    }

    private static boolean enqueueChange(
            ServerLevel level,
            BlockPos pos,
            BlockState previousState,
            BlockState newState,
            long shipId
    ) {
        BlockChange change = new BlockChange(level, pos.immutable(), previousState, newState, shipId);
        if (!QUEUED_CHANGE_KEYS.add(change.key())) {
            return false;
        }
        CHANGES.offer(change);
        QUEUED_CHANGES.incrementAndGet();
        return true;
    }

    public static void tick(MinecraftServer server) {
        SHIPYARD_CHUNKS.clear();
        MISSING_SHIPYARD_CHUNKS.clear();
        if (++discoverTicks >= SHIP_DISCOVERY_TICK_INTERVAL) {
            discoverTicks = 0;
            VsShipSurfaceTracker.discoverShips(server);
            VsShipSurfaceTracker.syncTargetAttributes(server);
        }
        VsShipSurfaceTracker.processChanges();
        VsShipSurfaceTracker.processScans();
        VsShipSurfaceTracker.syncPoses();
        VsShipSurfaceTracker.syncRwrReceivers(server);
        if (++rwrTicks >= RWR_ALERT_TICK_INTERVAL) {
            rwrTicks = 0;
            VsShipSurfaceTracker.evaluateRwrAlerts();
        }
    }

    public static Stats stats() {
        return new Stats(STATES.size(), VsShipSurfaceTracker.scanningShipCount(), CHANGES.size(), DISCOVERED_SHIPS.get(), QUEUED_CHANGES.get(), PROCESSED_CHANGES.get(), SCANNED_BLOCKS.get(), SCANNED_NON_AIR_BLOCKS.get(), SCANNED_SURFACE_BLOCKS.get(), SUBMITTED_PATCHES.get(), SUBMITTED_UPSERTS.get(), SUBMITTED_REMOVES.get(), REJECTED_PATCHES.get(), REMOVED_SHIPS.get(), SURFACE_RESETS.get(), BOUNDS_EXPANSIONS.get(), SUBMITTED_ATTRIBUTES.get(), SUBMITTED_RWR_RECEIVERS.get(), REMOVED_RWR_RECEIVERS.get(), RWR_ALERTS.get(), VsShipSurfaceTracker.markedRwrCellCount(), VsShipSurfaceTracker.trackedFaceCount(), VsShipSurfaceTracker.averageFaceTemperatureKelvin());
    }

    public static String formatDebugLine() {
        Stats stats = VsShipSurfaceTracker.stats();
        return "vsSync=loaded/latest/chunk-cache vsShips=" + stats.trackedShips() + " scanning=" + stats.scanningShips() + " queuedVsChanges=" + stats.queuedChanges() + " discoveredVsShips=" + stats.discoveredShips() + " processedVsChanges=" + stats.processedChanges() + " vsScanned=" + stats.scannedBlocks() + " vsNonAir=" + stats.scannedNonAirBlocks() + " vsSurfaceBlocks=" + stats.scannedSurfaceBlocks() + " vsPatches=" + stats.submittedPatches() + " vsUpserts=" + stats.submittedUpserts() + " vsRemoves=" + stats.submittedRemoves() + " rejectedVsPatches=" + stats.rejectedPatches() + " removedVsShips=" + stats.removedShips() + " vsSurfaceResets=" + stats.surfaceResets() + " vsBoundsExpansions=" + stats.boundsExpansions() + " vsAttributes=" + stats.submittedAttributes() + " vsRwrReceivers=" + stats.submittedRwrReceivers() + " vsRwrRemoved=" + stats.removedRwrReceivers() + " vsRwrCells=" + stats.markedRwrCells() + " vsRwrAlerts=" + stats.rwrAlerts() + " vsTrackedFaces=" + stats.trackedFaces() + " vsAverageFaceTemperatureKelvin=" + stats.averageFaceTemperatureKelvin();
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static String drainDebugEventsJson() {
        Object object = DEBUG_EVENT_LOCK;
        synchronized (object) {
            StringBuilder builder = new StringBuilder(Math.max(2, DEBUG_EVENTS.size() * 256));
            builder.append('[');
            boolean first = true;
            while (!DEBUG_EVENTS.isEmpty()) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                builder.append(DEBUG_EVENTS.removeFirst());
            }
            builder.append(']');
            return builder.toString();
        }
    }

    public static String debugSnapshotJson() {
        StringBuilder builder = new StringBuilder(4096 + VsShipSurfaceTracker.trackedFaceCount() * 96);
        builder.append('{');
        builder.append("\"stats\":");
        VsShipSurfaceTracker.appendStats(builder, VsShipSurfaceTracker.stats());
        builder.append(",\"queuedChanges\":[");
        int queuedIndex = 0;
        for (BlockChange change : CHANGES) {
            if (queuedIndex++ > 0) {
                builder.append(',');
            }
            VsShipSurfaceTracker.appendBlockChange(builder, change);
        }
        builder.append("],\"states\":[");
        int stateIndex = 0;
        for (ShipSurfaceState state : STATES.values()) {
            if (stateIndex++ > 0) {
                builder.append(',');
            }
            VsShipSurfaceTracker.appendState(builder, state);
        }
        builder.append("]}");
        return builder.toString();
    }

    private static void discoverShips(MinecraftServer server) {
        // present = 船对象仍在 VS 注册表里（任何 AABB 状态）；resolvable = AABB 有效可同步。
        // 只有“彻底缺席”才计入移除宽限；AABB 无效只冻结同步。
        LinkedHashSet<Long> presentShipIds = new LinkedHashSet<Long>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Ship ship : VSGameUtilsKt.getShipObjectWorld(level).getLoadedShips()) {
                AABBic aabb;
                if (!VsShipSurfaceTracker.shipInLevel(level, ship)) continue;
                presentShipIds.add(ship.getId());
                if ((aabb = ship.getShipAABB()) == null || !aabb.isValid()) continue;
                boolean discovered = !STATES.containsKey(ship.getId());
                if (discovered) {
                    DISCOVERED_SHIPS.incrementAndGet();
                }
                VsShipSurfaceTracker.stateFor(level, ship.getId(), aabb);
                if (!discovered) continue;
                VsShipSurfaceTracker.recordShipEvent("shipDiscovered", level, ship, aabb);
            }
        }
        VsShipSurfaceTracker.removeMissingShips(presentShipIds);
    }

    private static void removeMissingShips(Set<Long> presentShipIds) {
        Iterator<Map.Entry<Long, ShipSurfaceState>> iterator = STATES.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Long, ShipSurfaceState> entry = iterator.next();
            if (presentShipIds.contains(entry.getKey())) {
                entry.getValue().markSeen();
                continue;
            }
            entry.getValue().markAbsent();
            if (entry.getValue().absentDiscoveries() < SHIP_REMOVAL_GRACE_DISCOVERIES) {
                continue;
            }
            String worldId = SimlibWorldIds.of(entry.getValue().level());
            ShipSurfaceState state = entry.getValue();
            List<String> receiverIds = state.submittedRwrReceiverIds();
            boolean accepted = SimlibCore.lodServer().submitPriority(engine -> {
                engine.removeRadarTargetAttributes(worldId, state.entityId());
                for (String receiverId : receiverIds) {
                    engine.removeRadarRwrReceiverMarker(worldId, receiverId);
                }
                engine.removePhysicalEntity(worldId, state.entityId());
            });
            if (!accepted) {
                // Keep tracker state and retry next discovery; never orphan a stale core ship.
                continue;
            }
            iterator.remove();
            CHANGES.removeIf(change -> change.shipId() == entry.getKey());
            QUEUED_CHANGE_KEYS.removeIf(key -> key.shipId() == entry.getKey());
            REMOVED_RWR_RECEIVERS.addAndGet(receiverIds.size());
            REMOVED_SHIPS.incrementAndGet();
            VsShipSurfaceTracker.recordStateEvent("shipRemoved", state);
        }
    }

    /*
     * Radar identity is derived from neutral vessel facts only: a hull that currently carries a
     * player is reported as friendly so the core IFF rule refuses fire-control locks on it, while
     * hull volume drives the reported threat level. The mapping itself lives in the core so other
     * platforms cannot drift from these semantics.
     */
    private static void syncTargetAttributes(MinecraftServer server) {
        for (ShipSurfaceState state : new ArrayList<ShipSurfaceState>(STATES.values())) {
            String worldId = SimlibWorldIds.of(state.level());
            Ship ship = VSGameUtilsKt.getShipObjectWorld(state.level()).getLoadedShips().getById(state.shipId());
            if (ship == null || !VsShipSurfaceTracker.shipInLevel(state.level(), ship)) continue;
            RadarTargetAttributes attributes = RadarTargetAttributeClassifier.forVessel(VsShipSurfaceTracker.hasPlayerAboard(server, ship), VsShipSurfaceTracker.hullVolumeBlocks(ship), ENTITY_PREFIX + state.shipId());
            if (attributes.equals(state.lastAttributes())) continue;
            if (!SimlibCore.lodServer().putRadarTargetAttributes(worldId, state.entityId(), attributes)) continue;
            state.recordAttributes(attributes);
            SUBMITTED_ATTRIBUTES.incrementAndGet();
        }
    }

    /*
     * Marks one cell of a Valkyrien Skies ship as an RWR receiver antenna. The cell may be air:
     * the marker is an identity attached to a shipyard coordinate, not a surface face, so a
     * gameplay layer can place a receiver inside a hull cavity. Returns false when the position
     * is not managed by a ship, because a world-anchored marker belongs to a different call.
     */
    public static boolean markRwrReceiverCell(ServerLevel level, BlockPos pos) {
        Ship ship = VSGameUtilsKt.getShipManagingPos((ServerLevel)level, (BlockPos)pos);
        if (ship == null || ship.getShipAABB() == null || !ship.getShipAABB().isValid()) {
            return false;
        }
        ShipSurfaceState state = VsShipSurfaceTracker.stateFor(level, ship.getId(), ship.getShipAABB());
        if (state.includeBlock(pos)) {
            BOUNDS_EXPANSIONS.incrementAndGet();
        }
        state.markRwrCell(pos, true);
        VsShipSurfaceTracker.recordBlockEvent("rwrReceiverMarked", level, pos, ship.getId(), null, null, null);
        return true;
    }

    /** Drops a manual receiver marker. Tag-derived markers come back on the next block scan. */
    public static boolean clearRwrReceiverCell(ServerLevel level, BlockPos pos) {
        Ship ship = VSGameUtilsKt.getShipManagingPos((ServerLevel)level, (BlockPos)pos);
        if (ship == null) {
            return false;
        }
        ShipSurfaceState state = STATES.get(ship.getId());
        if (state == null || !state.clearRwrCell(pos)) {
            return false;
        }
        VsShipSurfaceTracker.recordBlockEvent("rwrReceiverCleared", level, pos, ship.getId(), null, null, null);
        return true;
    }

    /** Latest alert events produced by the marked-block RWR chain, newest evaluation first. */
    public static List<RadarRwrAlert> lastRwrAlerts() {
        return lastRwrAlerts;
    }

    /*
     * Pushes every marked cell into the LOD world in shipyard-local coordinates. The world keeps
     * the marker body-local, so the antenna follows the hull without this tracker resubmitting
     * on every pose change; only identity, band or faction changes need a resubmit.
     */
    private static void syncRwrReceivers(MinecraftServer server) {
        for (ShipSurfaceState state : new ArrayList<ShipSurfaceState>(STATES.values())) {
            String worldId = SimlibWorldIds.of(state.level());
            Ship ship = VSGameUtilsKt.getShipObjectWorld(state.level()).getLoadedShips().getById(state.shipId());
            if (ship == null || !VsShipSurfaceTracker.shipInLevel(state.level(), ship)) continue;
            TargetFaction faction = VsShipSurfaceTracker.hasPlayerAboard(server, ship) ? TargetFaction.FRIEND : TargetFaction.UNKNOWN;
            for (String staleId : state.staleRwrReceiverIds()) {
                if (!SimlibCore.lodServer().removeRadarRwrReceiverMarker(worldId, staleId)) continue;
                state.forgetSubmittedRwrReceiver(staleId);
                REMOVED_RWR_RECEIVERS.incrementAndGet();
            }
            for (BlockPos pos : state.rwrCells()) {
                RadarRwrReceiverMarker marker = VsShipSurfaceTracker.rwrMarker(state, pos, faction);
                if (marker.equals(state.submittedRwrReceiver(marker.receiverId()))) continue;
                if (!SimlibCore.lodServer().putRadarRwrReceiverMarker(worldId, marker)) continue;
                state.recordSubmittedRwrReceiver(marker);
                SUBMITTED_RWR_RECEIVERS.incrementAndGet();
            }
        }
    }

    /*
     * The marker position is a raw shipyard block coordinate because that is the same space the
     * submitted BodyBounds use; the world subtracts the bounds center itself before rotating.
     */
    private static RadarRwrReceiverMarker rwrMarker(ShipSurfaceState state, BlockPos pos, TargetFaction faction) {
        return RadarRwrReceiverMarker.onBody(
                VsShipSurfaceTracker.rwrReceiverId(state, pos),
                state.entityId(),
                new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5),
                faction,
                state.rwrVersion()
        );
    }

    private static String rwrReceiverId(ShipSurfaceState state, BlockPos pos) {
        return state.entityId() + RWR_RECEIVER_INFIX + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    /*
     * Runs the world-side chain (beam hit, line of sight, IFF, power, band) for every marked
     * antenna. The verdicts are kept for the debug endpoints so a rejected sweep stays visible.
     */
    private static void evaluateRwrAlerts() {
        LinkedHashSet<String> worldIds = new LinkedHashSet<String>();
        for (ShipSurfaceState state : STATES.values()) {
            worldIds.add(SimlibWorldIds.of(state.level()));
        }
        List<RadarRwrAlert> alerts = new ArrayList<RadarRwrAlert>();
        for (String worldId : worldIds) {
            alerts.addAll(SimlibCore.lodServer().updateRadarRwrAlerts(worldId, System.nanoTime()));
        }
        lastRwrAlerts = alerts;
        for (RadarRwrAlert alert : alerts) {
            if (!alert.alerted()) continue;
            RWR_ALERTS.incrementAndGet();
        }
    }

    private static boolean isRwrReceiverBlock(BlockState state) {
        return !state.isAir() && state.is(RWR_RECEIVER_TAG);
    }

    private static boolean hasPlayerAboard(MinecraftServer server, Ship ship) {
        AABBdc worldAabb = ship.getWorldAABB();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Ship mountedTo = VSGameUtilsKt.getShipMountedTo((Entity)player);
            if (mountedTo != null && mountedTo.getId() == ship.getId()) {
                return true;
            }
            if (worldAabb != null && worldAabb.isValid() && worldAabb.containsPoint(player.getX(), player.getY(), player.getZ())) {
                return true;
            }
        }
        return false;
    }

    private static double hullVolumeBlocks(Ship ship) {
        AABBic aabb = ship.getShipAABB();
        if (aabb == null || !aabb.isValid()) {
            return 0.0;
        }
        double sizeX = aabb.maxX() - aabb.minX();
        double sizeY = aabb.maxY() - aabb.minY();
        double sizeZ = aabb.maxZ() - aabb.minZ();
        return Math.max(0.0, sizeX * sizeY * sizeZ);
    }

    private static int scanningShipCount() {
        int count = 0;
        for (ShipSurfaceState state : STATES.values()) {
            if (!state.scanning()) continue;
            ++count;
        }
        return count;
    }

    private static int markedRwrCellCount() {
        int total = 0;
        for (ShipSurfaceState state : new ArrayList<ShipSurfaceState>(STATES.values())) {
            total += state.rwrCells().size();
        }
        return total;
    }

    private static int trackedFaceCount() {
        int count = 0;
        for (ShipSurfaceState state : STATES.values()) {
            count += state.trackedFaces();
        }
        return count;
    }

    private static double averageFaceTemperatureKelvin() {
        double temperatureTotal = 0.0;
        int faceCount = 0;
        for (ShipSurfaceState state : STATES.values()) {
            temperatureTotal += state.totalFaceTemperatureKelvin();
            faceCount += state.trackedFaces();
        }
        return faceCount == 0 ? 0.0 : temperatureTotal / faceCount;
    }

    private static void processChanges() {
        BlockChange change;
        int processed = 0;
        while (processed < MAX_CHANGES_PER_TICK && (change = CHANGES.poll()) != null) {
            ++processed;
            PROCESSED_CHANGES.incrementAndGet();
            if (!processChange(change)) {
                // Ship temporarily unresolved or priority queue full: keep the same unique
                // key pending and retry next tick without manufacturing duplicate entries.
                CHANGES.offer(change);
                break;
            }
            QUEUED_CHANGE_KEYS.remove(change.key());
        }
    }

    private static boolean processChange(BlockChange change) {
        Ship ship = VSGameUtilsKt.getShipManagingPos(change.level(), change.pos());
        if (ship == null) {
            ship = VSGameUtilsKt.getShipObjectWorld(change.level()).getLoadedShips().getById(change.shipId());
        }
        boolean tracked = STATES.containsKey(change.shipId());
        if (ship == null || !VsShipSurfaceTracker.shipInLevel(change.level(), ship)
                || ship.getShipAABB() == null || !ship.getShipAABB().isValid()) {
            if (tracked) {
                return false;
            }
            VsShipSurfaceTracker.recordBlockEvent(
                    "vsBlockChangeSkipped", change.level(), change.pos(), change.shipId(),
                    change.previousState(), change.newState(), null);
            return true;
        }
        VsShipSurfaceTracker.recordShipEvent(
                "vsBlockChangeProcessing", change.level(), ship, ship.getShipAABB());
        ShipSurfaceState state = VsShipSurfaceTracker.stateFor(
                change.level(), ship.getId(), ship.getShipAABB());
        if (state.includeBlock(change.pos())) {
            BOUNDS_EXPANSIONS.incrementAndGet();
        }
        SurfacePatch patch = new SurfacePatch(state.bounds());
        VsShipSurfaceTracker.appendAffectedBlockPatch(
                change.level(), change.pos(), patch, state, true);
        for (Direction direction : Direction.values()) {
            VsShipSurfaceTracker.appendAffectedBlockPatch(
                    change.level(), change.pos().relative(direction), patch, state, true);
        }
        return VsShipSurfaceTracker.submitPatch(
                SimlibWorldIds.of(change.level()), state, patch,
                VsShipSurfaceTracker.poseInput(state, ship));
    }

    private static void processScans() {
        List<ShipSurfaceState> states = new ArrayList<ShipSurfaceState>(STATES.values());
        if (states.isEmpty()) {
            return;
        }
        int remainingBlocks = MAX_SCAN_BLOCKS_PER_TICK;
        long deadline = System.nanoTime() + MAX_SCAN_NANOS_PER_TICK;
        int start = Math.floorMod(scanRoundRobinOffset, states.size());
        for (int visited = 0; visited < states.size(); visited++) {
            ShipSurfaceState state = states.get((start + visited) % states.size());
            Ship ship;
            if (remainingBlocks <= 0 || System.nanoTime() >= deadline) break;
            if (!state.scanning() || (ship = VSGameUtilsKt.getShipObjectWorld(state.level()).getLoadedShips().getById(state.shipId())) == null || !VsShipSurfaceTracker.shipInLevel(state.level(), ship) || ship.getShipAABB() == null || !ship.getShipAABB().isValid()) continue;
            SurfacePatch patch = new SurfacePatch(state.bounds());
            List<BlockPos> scannedPositions = new ArrayList<BlockPos>();
            int shipsRemaining = states.size() - visited;
            int fairShare = Math.max(1, remainingBlocks / shipsRemaining);
            int used = state.scanStep(patch, fairShare, scannedPositions, deadline);
            remainingBlocks -= used;
            if (patch.upserts().isEmpty()) continue;
            if (!VsShipSurfaceTracker.submitPatch(SimlibWorldIds.of(state.level()), state, patch, VsShipSurfaceTracker.poseInput(state, ship))) {
                // 队列满：扫描游标已经推进，必须把这些方块重新入队重做，否则面永久丢失。
                for (BlockPos pos : scannedPositions) {
                    enqueueChange(state.level(), pos, null, null, state.shipId());
                }
                // 队列已满，后续扫描本 tick 也注定被拒，直接停本帧扫描。
                break;
            }
        }
        scanRoundRobinOffset = (start + 1) % states.size();
    }

    private static void syncPoses() {
        List<PoseUpdate> poses = new ArrayList<>();
        for (ShipSurfaceState state : new ArrayList<ShipSurfaceState>(STATES.values())) {
            Ship ship = VSGameUtilsKt.getShipObjectWorld(state.level()).getLoadedShips().getById(state.shipId());
            if (ship == null || !VsShipSurfaceTracker.shipInLevel(state.level(), ship) || ship.getShipAABB() == null || !ship.getShipAABB().isValid()) continue;
            poses.add(new PoseUpdate(
                    SimlibWorldIds.of(state.level()), VsShipSurfaceTracker.poseInput(state, ship)));
        }
        if (poses.isEmpty()) {
            return;
        }
        LATEST_POSES.set(List.copyOf(poses));
        schedulePoseDispatch();
    }

    private static void schedulePoseDispatch() {
        if (!POSE_DISPATCH_SCHEDULED.compareAndSet(false, true)) {
            return;
        }
        if (!SimlibCore.lodServer().submitPriority(VsShipSurfaceTracker::drainLatestPoses)) {
            POSE_DISPATCH_SCHEDULED.set(false);
        }
    }

    private static void drainLatestPoses(LodWorldEngine engine) {
        try {
            List<PoseUpdate> poses = LATEST_POSES.getAndSet(null);
            if (poses == null || poses.isEmpty()) {
                return;
            }
            Map<String, List<PhysicalEntityPoseInput>> byWorld = new LinkedHashMap<>();
            for (PoseUpdate update : poses) {
                byWorld.computeIfAbsent(update.worldId(), ignored -> new ArrayList<>())
                        .add(update.pose());
            }
            for (Map.Entry<String, List<PhysicalEntityPoseInput>> entry : byWorld.entrySet()) {
                engine.updatePhysicalEntityPoses(entry.getKey(), entry.getValue());
            }
        } finally {
            POSE_DISPATCH_SCHEDULED.set(false);
            if (LATEST_POSES.get() != null) {
                schedulePoseDispatch();
            }
        }
    }

    private static ShipSurfaceState stateFor(ServerLevel level, long shipId, AABBic aabb) {
        ShipSurfaceState state = STATES.get(shipId);
        if (state == null) {
            state = new ShipSurfaceState(level, shipId, aabb);
            STATES.put(shipId, state);
        } else {
            state.updateLevel(level);
        }
        return state;
    }

    private static boolean shipInLevel(ServerLevel level, Ship ship) {
        return ship != null && VSGameUtilsKt.getDimensionId((Level)level).equals(ship.getChunkClaimDimension());
    }

    private static boolean submitPatch(String worldId, ShipSurfaceState state, SurfacePatch patch, PhysicalEntityPoseInput pose) {
        if (patch.upserts().isEmpty() && patch.removes().isEmpty()) {
            return true;
        }
        PhysicalEntitySurfacePatchInput patchInput = new PhysicalEntitySurfacePatchInput(state.entityId(), patch.bounds(), patch.upserts(), patch.removes(), 64);
        // Ship construction/destruction is live gameplay state. It must bypass bulk terrain
        // loading so a block edit is not delayed behind thousands of cache/bake jobs.
        boolean accepted = SimlibCore.lodServer().submitPriority(
                engine -> engine.applyPhysicalEntitySurfacePatch(worldId, patchInput, pose));
        if (accepted) {
            SUBMITTED_PATCHES.incrementAndGet();
            SUBMITTED_UPSERTS.addAndGet(patch.upserts().size());
            SUBMITTED_REMOVES.addAndGet(patch.removes().size());
            state.applyPatch(patch);
            VsShipSurfaceTracker.recordPatchEvent("surfacePatchSubmitted", state, patch, pose, true);
        } else {
            // 更新队列满（地形加载风暴与船表面补丁共享同一有界队列）：调用方必须重试本补丁，
            // 否则扫描游标已推进却丢面——船导入不完整/“后面的船导不进来”的直接根因之一。
            REJECTED_PATCHES.incrementAndGet();
            VsShipSurfaceTracker.recordPatchEvent("surfacePatchRejected", state, patch, pose, false);
        }
        return accepted;
    }

    private static void recordBlockEvent(String kind, ServerLevel level, BlockPos pos, long shipId, BlockState previousState, BlockState newState, BlockState actualState) {
        if (!debugCaptureEnabled()) {
            return;
        }
        StringBuilder builder = new StringBuilder(512);
        VsShipSurfaceTracker.appendEventPrefix(builder, kind);
        builder.append(",\"level\":\"").append(VsShipSurfaceTracker.json(level.dimension().location().toString())).append("\",");
        builder.append("\"pos\":[").append(pos.getX()).append(',').append(pos.getY()).append(',').append(pos.getZ()).append("],");
        builder.append("\"shipId\":").append(shipId).append(',');
        builder.append("\"previousState\":");
        VsShipSurfaceTracker.appendBlockState(builder, previousState);
        builder.append(",\"newState\":");
        VsShipSurfaceTracker.appendBlockState(builder, newState);
        builder.append(",\"actualState\":");
        VsShipSurfaceTracker.appendBlockState(builder, actualState);
        builder.append('}');
        VsShipSurfaceTracker.recordDebugEvent(builder.toString());
    }

    private static void recordShipEvent(String kind, ServerLevel level, Ship ship, AABBic aabb) {
        if (!debugCaptureEnabled()) {
            return;
        }
        StringBuilder builder = new StringBuilder(768);
        VsShipSurfaceTracker.appendEventPrefix(builder, kind);
        builder.append(",\"level\":\"").append(VsShipSurfaceTracker.json(level.dimension().location().toString())).append("\",");
        builder.append("\"shipId\":").append(ship.getId()).append(',');
        builder.append("\"chunkClaimDimension\":\"").append(VsShipSurfaceTracker.json(String.valueOf(ship.getChunkClaimDimension()))).append("\",");
        builder.append("\"shipAabb\":");
        VsShipSurfaceTracker.appendAabb(builder, aabb);
        builder.append(",\"shipToWorld\":");
        VsShipSurfaceTracker.appendMatrix4(builder, ship.getTransform().getShipToWorld());
        builder.append('}');
        VsShipSurfaceTracker.recordDebugEvent(builder.toString());
    }

    private static void recordStateEvent(String kind, ShipSurfaceState state) {
        if (!debugCaptureEnabled()) {
            return;
        }
        StringBuilder builder = new StringBuilder(512);
        VsShipSurfaceTracker.appendEventPrefix(builder, kind);
        builder.append(",\"shipId\":").append(state.shipId()).append(',');
        builder.append("\"entityId\":\"").append(VsShipSurfaceTracker.json(state.entityId())).append("\",");
        builder.append("\"level\":\"").append(VsShipSurfaceTracker.json(state.level().dimension().location().toString())).append("\"");
        builder.append('}');
        VsShipSurfaceTracker.recordDebugEvent(builder.toString());
    }

    private static void recordPatchEvent(String kind, ShipSurfaceState state, SurfacePatch patch, PhysicalEntityPoseInput pose, boolean accepted) {
        if (!debugCaptureEnabled()) {
            return;
        }
        int i;
        StringBuilder builder = new StringBuilder(1024 + patch.upserts().size() * 64 + patch.removes().size() * 48);
        VsShipSurfaceTracker.appendEventPrefix(builder, kind);
        builder.append(",\"accepted\":").append(accepted).append(',');
        builder.append("\"shipId\":").append(state.shipId()).append(',');
        builder.append("\"entityId\":\"").append(VsShipSurfaceTracker.json(state.entityId())).append("\",");
        builder.append("\"bounds\":");
        VsShipSurfaceTracker.appendBounds(builder, patch.bounds());
        builder.append(",\"pose\":");
        VsShipSurfaceTracker.appendPose(builder, pose);
        builder.append(",\"upserts\":[");
        for (i = 0; i < patch.upserts().size(); ++i) {
            if (i > 0) {
                builder.append(',');
            }
            VsShipSurfaceTracker.appendRawFace(builder, patch.upserts().get(i));
        }
        builder.append("],\"removes\":[");
        for (i = 0; i < patch.removes().size(); ++i) {
            if (i > 0) {
                builder.append(',');
            }
            VsShipSurfaceTracker.appendFaceKey(builder, patch.removes().get(i));
        }
        builder.append("]}");
        VsShipSurfaceTracker.recordDebugEvent(builder.toString());
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void appendEventPrefix(StringBuilder builder, String kind) {
        builder.append('{');
        Object object = DEBUG_EVENT_LOCK;
        synchronized (object) {
            builder.append("\"sequence\":").append(++debugEventSequence).append(',');
        }
        builder.append("\"epochMillis\":").append(System.currentTimeMillis()).append(',');
        builder.append("\"kind\":\"").append(VsShipSurfaceTracker.json(kind)).append('\"');
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void recordDebugEvent(String json) {
        Object object = DEBUG_EVENT_LOCK;
        synchronized (object) {
            DEBUG_EVENTS.addLast(json);
            while (DEBUG_EVENTS.size() > 8192) {
                DEBUG_EVENTS.removeFirst();
            }
        }
    }

    private static void appendStats(StringBuilder builder, Stats stats) {
        builder.append('{');
        builder.append("\"trackedShips\":").append(stats.trackedShips()).append(',');
        builder.append("\"scanningShips\":").append(stats.scanningShips()).append(',');
        builder.append("\"queuedChanges\":").append(stats.queuedChanges()).append(',');
        builder.append("\"discoveredShips\":").append(stats.discoveredShips()).append(',');
        builder.append("\"queuedBlockChanges\":").append(stats.queuedBlockChanges()).append(',');
        builder.append("\"processedChanges\":").append(stats.processedChanges()).append(',');
        builder.append("\"scannedBlocks\":").append(stats.scannedBlocks()).append(',');
        builder.append("\"scannedNonAirBlocks\":").append(stats.scannedNonAirBlocks()).append(',');
        builder.append("\"scannedSurfaceBlocks\":").append(stats.scannedSurfaceBlocks()).append(',');
        builder.append("\"submittedPatches\":").append(stats.submittedPatches()).append(',');
        builder.append("\"submittedUpserts\":").append(stats.submittedUpserts()).append(',');
        builder.append("\"submittedRemoves\":").append(stats.submittedRemoves()).append(',');
        builder.append("\"rejectedPatches\":").append(stats.rejectedPatches()).append(',');
        builder.append("\"removedShips\":").append(stats.removedShips()).append(',');
        builder.append("\"surfaceResets\":").append(stats.surfaceResets()).append(',');
        builder.append("\"boundsExpansions\":").append(stats.boundsExpansions()).append(',');
        builder.append("\"submittedAttributes\":").append(stats.submittedAttributes()).append(',');
        builder.append("\"submittedRwrReceivers\":").append(stats.submittedRwrReceivers()).append(',');
        builder.append("\"removedRwrReceivers\":").append(stats.removedRwrReceivers()).append(',');
        builder.append("\"rwrAlerts\":").append(stats.rwrAlerts()).append(',');
        builder.append("\"markedRwrCells\":").append(stats.markedRwrCells()).append(',');
        builder.append("\"trackedFaces\":").append(stats.trackedFaces()).append(',');
        builder.append("\"averageFaceTemperatureKelvin\":").append(VsShipSurfaceTracker.jsonNumber(stats.averageFaceTemperatureKelvin()));
        builder.append('}');
    }

    private static void appendBlockChange(StringBuilder builder, BlockChange change) {
        builder.append('{');
        builder.append("\"level\":\"").append(VsShipSurfaceTracker.json(change.level().dimension().location().toString())).append("\",");
        builder.append("\"pos\":[").append(change.pos().getX()).append(',').append(change.pos().getY()).append(',').append(change.pos().getZ()).append("],");
        builder.append("\"shipId\":").append(change.shipId()).append(',');
        builder.append("\"previousState\":");
        VsShipSurfaceTracker.appendBlockState(builder, change.previousState());
        builder.append(",\"newState\":");
        VsShipSurfaceTracker.appendBlockState(builder, change.newState());
        builder.append('}');
    }

    private static void appendState(StringBuilder builder, ShipSurfaceState state) {
        builder.append('{');
        builder.append("\"shipId\":").append(state.shipId()).append(',');
        builder.append("\"entityId\":\"").append(VsShipSurfaceTracker.json(state.entityId())).append("\",");
        builder.append("\"level\":\"").append(VsShipSurfaceTracker.json(state.level().dimension().location().toString())).append("\",");
        builder.append("\"aabb\":");
        VsShipSurfaceTracker.appendAabb(builder, state.aabb);
        builder.append(",\"bounds\":");
        VsShipSurfaceTracker.appendBounds(builder, state.bounds());
        builder.append(",\"scan\":{");
        builder.append("\"x\":").append(state.scanX).append(',');
        builder.append("\"y\":").append(state.scanY).append(',');
        builder.append("\"z\":").append(state.scanZ).append(',');
        builder.append("\"scanning\":").append(state.scanning()).append("},");
        builder.append("\"trackedFaces\":").append(state.trackedFaces()).append(',');
        builder.append("\"averageFaceTemperatureKelvin\":").append(VsShipSurfaceTracker.jsonNumber(state.averageFaceTemperatureKelvin())).append(',');
        builder.append("\"rwrReceiverCells\":[");
        int rwrIndex = 0;
        for (BlockPos cell : state.rwrCells()) {
            if (rwrIndex++ > 0) {
                builder.append(',');
            }
            builder.append('[').append(cell.getX()).append(',').append(cell.getY()).append(',').append(cell.getZ()).append(']');
        }
        builder.append("],");
        builder.append("\"rwrVersion\":").append(state.rwrVersion()).append(',');
        SurfacePatchAudit.Result surfaceAudit = state.surfaceAudit();
        builder.append("\"surfaceAudit\":");
        if (surfaceAudit == null) {
            builder.append("null,");
        } else {
            builder.append('{');
            builder.append("\"theoreticalFaces\":").append(surfaceAudit.theoreticalFaces()).append(',');
            builder.append("\"submittedFaces\":").append(surfaceAudit.submittedFaces()).append(',');
            builder.append("\"duplicateFaces\":").append(surfaceAudit.duplicateFaces()).append(',');
            builder.append("\"missingFaces\":").append(surfaceAudit.missingFaces().size()).append(',');
            builder.append("\"extraFaces\":").append(surfaceAudit.extraFaces().size()).append(',');
            builder.append("\"positionMismatches\":").append(surfaceAudit.positionMismatches().size()).append(',');
            builder.append("\"matches\":").append(surfaceAudit.matches());
            builder.append("},");
        }
        SurfacePatchAudit.PatchResult patchAudit = state.patchAudit();
        builder.append("\"patchAudit\":");
        if (patchAudit == null) {
            builder.append("null,");
        } else {
            builder.append('{');
            builder.append("\"submittedFaces\":").append(patchAudit.submittedFaces()).append(',');
            builder.append("\"patchedFaces\":").append(patchAudit.patchedFaces()).append(',');
            builder.append("\"patchCount\":").append(patchAudit.patchCount()).append(',');
            builder.append("\"duplicateFaces\":").append(patchAudit.duplicateFaces()).append(',');
            builder.append("\"missingFaces\":").append(patchAudit.missingFaces().size()).append(',');
            builder.append("\"extraFaces\":").append(patchAudit.extraFaces().size()).append(',');
            builder.append("\"phantomCells\":").append(patchAudit.phantomCells()).append(',');
            builder.append("\"outOfRectangleFaces\":").append(patchAudit.outOfRectangleFaces()).append(',');
            builder.append("\"positionMismatches\":").append(patchAudit.positionMismatchFaces()).append(',');
            builder.append("\"attributeMismatches\":").append(patchAudit.attributeMismatchFaces()).append(',');
            builder.append("\"matches\":").append(patchAudit.matches());
            builder.append("},");
        }
        Ship ship = VSGameUtilsKt.getShipObjectWorld(state.level()).getLoadedShips().getById(state.shipId());
        builder.append("\"ship\":");
        if (ship == null) {
            builder.append("null");
        } else {
            builder.append('{');
            builder.append("\"chunkClaimDimension\":\"").append(VsShipSurfaceTracker.json(String.valueOf(ship.getChunkClaimDimension()))).append("\",");
            builder.append("\"shipAabb\":");
            VsShipSurfaceTracker.appendAabb(builder, ship.getShipAABB());
            builder.append(",\"shipToWorld\":");
            VsShipSurfaceTracker.appendMatrix4(builder, ship.getTransform().getShipToWorld());
            builder.append('}');
        }
        builder.append(",\"knownFaces\":[");
        int faceIndex = 0;
        for (ExposedGridFace face : state.knownFaces.values()) {
            if (faceIndex++ > 0) {
                builder.append(',');
            }
            VsShipSurfaceTracker.appendRawFace(builder, face);
        }
        builder.append("]}");
    }

    private static void appendBlockState(StringBuilder builder, BlockState state) {
        if (state == null) {
            builder.append("null");
            return;
        }
        builder.append('{');
        builder.append("\"block\":\"").append(VsShipSurfaceTracker.json(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())).append("\",");
        builder.append("\"state\":\"").append(VsShipSurfaceTracker.json(state.toString())).append("\",");
        builder.append("\"air\":").append(state.isAir()).append(',');
        builder.append("\"blocksMotion\":").append(state.blocksMotion());
        builder.append('}');
    }

    private static void appendAabb(StringBuilder builder, AABBic aabb) {
        if (aabb == null || !aabb.isValid()) {
            builder.append("null");
            return;
        }
        builder.append('{');
        builder.append("\"min\":[").append(aabb.minX()).append(',').append(aabb.minY()).append(',').append(aabb.minZ()).append("],");
        builder.append("\"max\":[").append(aabb.maxX()).append(',').append(aabb.maxY()).append(',').append(aabb.maxZ()).append(']');
        builder.append('}');
    }

    private static void appendBounds(StringBuilder builder, BodyBounds bounds) {
        builder.append('{');
        builder.append("\"min\":");
        VsShipSurfaceTracker.appendVec(builder, bounds.min());
        builder.append(",\"max\":");
        VsShipSurfaceTracker.appendVec(builder, bounds.max());
        builder.append('}');
    }

    private static void appendPose(StringBuilder builder, PhysicalEntityPoseInput pose) {
        builder.append('{');
        builder.append("\"entityId\":\"").append(VsShipSurfaceTracker.json(pose.entityId())).append("\",");
        builder.append("\"position\":");
        VsShipSurfaceTracker.appendVec(builder, pose.position());
        builder.append(",\"rotationMatrix\":");
        VsShipSurfaceTracker.appendMatrix3(builder, pose.rotationMatrix());
        builder.append(",\"linearVelocity\":");
        VsShipSurfaceTracker.appendVec(builder, pose.linearVelocity());
        builder.append(",\"angularVelocity\":");
        VsShipSurfaceTracker.appendVec(builder, pose.angularVelocity());
        builder.append('}');
    }

    private static void appendRawFace(StringBuilder builder, ExposedGridFace face) {
        builder.append('{');
        builder.append("\"x\":").append(face.blockX()).append(',');
        builder.append("\"y\":").append(face.blockY()).append(',');
        builder.append("\"z\":").append(face.blockZ()).append(',');
        builder.append("\"face\":\"").append(face.face().name()).append("\",");
        builder.append("\"temperatureKelvin\":").append(VsShipSurfaceTracker.jsonNumber(face.temperatureKelvin())).append(',');
        builder.append("\"depth\":").append(VsShipSurfaceTracker.jsonNumber(face.depth())).append(',');
        builder.append("\"exposed\":").append(face.exposed());
        builder.append('}');
    }

    private static void appendFaceKey(StringBuilder builder, ExposedGridFaceKey key) {
        builder.append('{');
        builder.append("\"x\":").append(key.blockX()).append(',');
        builder.append("\"y\":").append(key.blockY()).append(',');
        builder.append("\"z\":").append(key.blockZ()).append(',');
        builder.append("\"face\":\"").append(key.face().name()).append("\"");
        builder.append('}');
    }

    private static void appendVec(StringBuilder builder, Vec3d vector) {
        builder.append('[').append(VsShipSurfaceTracker.jsonNumber(vector.x())).append(',').append(VsShipSurfaceTracker.jsonNumber(vector.y())).append(',').append(VsShipSurfaceTracker.jsonNumber(vector.z())).append(']');
    }

    private static void appendMatrix3(StringBuilder builder, Matrix3d matrix) {
        builder.append('[').append(VsShipSurfaceTracker.jsonNumber(matrix.m00())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m01())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m02())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m10())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m11())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m12())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m20())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m21())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m22())).append(']');
    }

    private static void appendMatrix4(StringBuilder builder, Matrix4dc matrix) {
        builder.append('[').append(VsShipSurfaceTracker.jsonNumber(matrix.m00())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m01())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m02())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m03())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m10())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m11())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m12())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m13())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m20())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m21())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m22())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m23())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m30())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m31())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m32())).append(',').append(VsShipSurfaceTracker.jsonNumber(matrix.m33())).append(']');
    }

    private static String json(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String jsonNumber(double value) {
        return Double.isFinite(value) ? Double.toString(value) : "0.0";
    }

    private static PhysicalEntityPoseInput poseInput(ShipSurfaceState state, Ship ship) {
        // Stamp the sampling instant (wall clock, the same domain the world's sensor
        // capture uses) so the library anchors the pose at the tick-internal read moment
        // instead of the update-queue arrival time.
        long sampledNanos = System.nanoTime();
        Matrix4dc shipToWorld = ship.getTransform().getShipToWorld();
        Vector3d worldCenter = shipToWorld.transformPosition(state.bounds().center().x(), state.bounds().center().y(), state.bounds().center().z(), new Vector3d());
        Matrix3d rotation = new Matrix3d(shipToWorld.m00(), shipToWorld.m10(), shipToWorld.m20(), shipToWorld.m01(), shipToWorld.m11(), shipToWorld.m21(), shipToWorld.m02(), shipToWorld.m12(), shipToWorld.m22());
        Vector3dc shipVelocity = ship.getVelocity();
        Vector3dc shipOmega = ship.getOmega();
        // Ship.velocity is the transform-origin velocity. The mirrored entity is anchored
        // at the hull-bounds centre, so add omega x radius for the correct point velocity.
        Vector3d radius = worldCenter.sub(ship.getTransform().getPositionInWorld(), new Vector3d());
        Vector3d centreVelocity = new Vector3d(shipOmega).cross(radius).add(shipVelocity);
        return new PhysicalEntityPoseInput(
                state.entityId(), new Vec3d(worldCenter.x, worldCenter.y, worldCenter.z), rotation,
                new Vec3d(centreVelocity.x, centreVelocity.y, centreVelocity.z),
                new Vec3d(shipOmega.x(), shipOmega.y(), shipOmega.z()), sampledNanos);
    }

    private static void appendAffectedBlockPatch(
            ServerLevel level,
            BlockPos pos,
            SurfacePatch patch,
            ShipSurfaceState owner,
            boolean includeRemovals
    ) {
        if (includeRemovals) {
            for (Direction direction : Direction.values()) {
                patch.remove(new ExposedGridFaceKey(
                        pos.getX(), pos.getY(), pos.getZ(),
                        VsShipSurfaceTracker.sensorFace(direction)));
            }
        }
        BlockState state = blockStateNow(level, pos);
        if (owner != null) {
            owner.refreshTaggedRwrCell(pos, VsShipSurfaceTracker.isRwrReceiverBlock(state));
        }
        SCANNED_BLOCKS.incrementAndGet();
        if (!state.isAir()) {
            SCANNED_NON_AIR_BLOCKS.incrementAndGet();
        }
        if (!VsShipSurfaceTracker.isSurfaceSolid(state)) {
            return;
        }
        SCANNED_SURFACE_BLOCKS.incrementAndGet();
        for (Direction direction : Direction.values()) {
            BlockPos neighbor = pos.relative(direction);
            if (VsShipSurfaceTracker.isSurfaceSolid(blockStateNow(level, neighbor))) continue;
            patch.upsert(new ExposedGridFace(
                    pos.getX(), pos.getY(), pos.getZ(), VsShipSurfaceTracker.sensorFace(direction),
                    InfraredThermalModel.blockLightToKelvin(state.getLightEmission()),
                    0.0f, true, VsShipSurfaceTracker.sensorMaterialId(state)
            ));
        }
    }

    /**
     * Reads a shipyard block through a per-tick chunk cache. VS loadedShips can own chunks
     * that ServerChunkCache#getChunkNow does not expose; in that case one fallback getChunk
     * is allowed only when VS confirms a loaded ship owns the chunk. Subsequent block and
     * neighbour reads are direct LevelChunk accesses.
     */
    private static BlockState blockStateNow(ServerLevel level, BlockPos pos) {
        int chunkX = Math.floorDiv(pos.getX(), 16);
        int chunkZ = Math.floorDiv(pos.getZ(), 16);
        ChunkReadKey key = new ChunkReadKey(level, chunkX, chunkZ);
        LevelChunk chunk = SHIPYARD_CHUNKS.get(key);
        if (chunk == null && !MISSING_SHIPYARD_CHUNKS.contains(key)) {
            chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
            if (chunk == null
                    && VSGameUtilsKt.getShipObjectManagingPos(level, chunkX, chunkZ) != null) {
                chunk = level.getChunk(chunkX, chunkZ);
            }
            if (chunk == null) {
                MISSING_SHIPYARD_CHUNKS.add(key);
            } else {
                SHIPYARD_CHUNKS.put(key, chunk);
            }
        }
        return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos);
    }

    private static boolean isSurfaceSolid(BlockState state) {
        return !state.isAir() && state.blocksMotion();
    }

    private static String sensorMaterialId(BlockState state) {
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (path.contains("glass") || path.contains("ice")) {
            return SensorMaterialProfile.GLASS_ID;
        }
        if (path.contains("leaves") || path.contains("log") || path.contains("wood") || path.contains("planks")) {
            return SensorMaterialProfile.VEGETATION_ID;
        }
        if (path.contains("dirt") || path.contains("sand") || path.contains("gravel") || path.contains("clay")) {
            return SensorMaterialProfile.SOIL_ID;
        }
        if (path.contains("stone") || path.contains("cobble") || path.contains("deepslate") || path.contains("ore")) {
            return SensorMaterialProfile.ROCK_ID;
        }
        if (path.contains("iron") || path.contains("gold") || path.contains("copper")
                || path.contains("steel") || path.contains("anvil")) {
            return SensorMaterialProfile.METAL_ID;
        }
        return SensorMaterialProfile.COMPOSITE_ID;
    }

    private static SensorFace sensorFace(Direction direction) {
        return switch (direction) {
            default -> throw new IncompatibleClassChangeError();
            case NORTH -> SensorFace.NORTH;
            case SOUTH -> SensorFace.SOUTH;
            case EAST -> SensorFace.EAST;
            case WEST -> SensorFace.WEST;
            case UP -> SensorFace.UP;
            case DOWN -> SensorFace.DOWN;
        };
    }

    private record BlockChange(ServerLevel level, BlockPos pos, BlockState previousState, BlockState newState, long shipId) {
        private BlockChangeKey key() {
            return new BlockChangeKey(SimlibWorldIds.of(level), shipId, pos);
        }
    }

    private record BlockChangeKey(String worldId, long shipId, BlockPos pos) {
    }

    private record PoseUpdate(String worldId, PhysicalEntityPoseInput pose) {
    }

    private record ChunkReadKey(ServerLevel level, int chunkX, int chunkZ) {
    }

    public record Stats(int trackedShips, int scanningShips, int queuedChanges, long discoveredShips, long queuedBlockChanges, long processedChanges, long scannedBlocks, long scannedNonAirBlocks, long scannedSurfaceBlocks, long submittedPatches, long submittedUpserts, long submittedRemoves, long rejectedPatches, long removedShips, long surfaceResets, long boundsExpansions, long submittedAttributes, long submittedRwrReceivers, long removedRwrReceivers, long rwrAlerts, int markedRwrCells, int trackedFaces, double averageFaceTemperatureKelvin) {
    }

    private static final class ShipSurfaceState {
        private ServerLevel level;
        private final long shipId;
        private final String entityId;
        private AABBic aabb;
        private BodyBounds bounds;
        private int scanX;
        private int scanY;
        private int scanZ;
        private boolean scanning = true;
        private final Map<ExposedGridFaceKey, ExposedGridFace> knownFaces = new LinkedHashMap<ExposedGridFaceKey, ExposedGridFace>();
        private SurfacePatchAudit.Result lastSurfaceAudit;
        private SurfacePatchAudit.PatchResult lastPatchAudit;
        private boolean surfaceAuditDirty = true;
        private RadarTargetAttributes lastAttributes;
        private final Set<BlockPos> manualRwrCells = new LinkedHashSet<BlockPos>();
        private final Set<BlockPos> taggedRwrCells = new LinkedHashSet<BlockPos>();
        private final Map<String, RadarRwrReceiverMarker> submittedRwrReceivers = new LinkedHashMap<String, RadarRwrReceiverMarker>();
        private long rwrVersion;
        private int absentDiscoveries = 0;

        private ShipSurfaceState(ServerLevel level, long shipId, AABBic aabb) {
            this.level = level;
            this.shipId = shipId;
            this.entityId = VsShipSurfaceTracker.ENTITY_PREFIX + shipId;
            this.setBounds(aabb);
            this.resetScan();
        }

        private ServerLevel level() {
            return this.level;
        }

        private long shipId() {
            return this.shipId;
        }

        private String entityId() {
            return this.entityId;
        }

        private BodyBounds bounds() {
            return this.bounds;
        }

        private RadarTargetAttributes lastAttributes() {
            return this.lastAttributes;
        }

        private void recordAttributes(RadarTargetAttributes attributes) {
            this.lastAttributes = attributes;
        }

        private long rwrVersion() {
            return this.rwrVersion;
        }

        /*
         * Manual markers and tag-derived markers are tracked apart so re-scanning a hull cannot
         * silently drop an antenna a gameplay layer placed on an air cell.
         */
        private void markRwrCell(BlockPos pos, boolean manual) {
            Set<BlockPos> target = manual ? this.manualRwrCells : this.taggedRwrCells;
            if (target.add(pos.immutable())) {
                ++this.rwrVersion;
            }
        }

        private boolean clearRwrCell(BlockPos pos) {
            BlockPos key = pos.immutable();
            boolean removed = this.manualRwrCells.remove(key) | this.taggedRwrCells.remove(key);
            if (removed) {
                ++this.rwrVersion;
            }
            return removed;
        }

        /** Re-derives the tag-based marker for one cell after its block state changed. */
        private void refreshTaggedRwrCell(BlockPos pos, boolean tagged) {
            BlockPos key = pos.immutable();
            boolean changed = tagged ? this.taggedRwrCells.add(key) : this.taggedRwrCells.remove(key);
            if (changed) {
                ++this.rwrVersion;
            }
        }

        private List<BlockPos> rwrCells() {
            LinkedHashSet<BlockPos> merged = new LinkedHashSet<BlockPos>(this.manualRwrCells);
            merged.addAll(this.taggedRwrCells);
            return new ArrayList<BlockPos>(merged);
        }

        private RadarRwrReceiverMarker submittedRwrReceiver(String receiverId) {
            return this.submittedRwrReceivers.get(receiverId);
        }

        private void recordSubmittedRwrReceiver(RadarRwrReceiverMarker marker) {
            this.submittedRwrReceivers.put(marker.receiverId(), marker);
        }

        private void forgetSubmittedRwrReceiver(String receiverId) {
            this.submittedRwrReceivers.remove(receiverId);
        }

        private List<String> submittedRwrReceiverIds() {
            return new ArrayList<String>(this.submittedRwrReceivers.keySet());
        }

        /** Receiver ids the world still holds for cells this ship no longer marks. */
        private List<String> staleRwrReceiverIds() {
            if (this.submittedRwrReceivers.isEmpty()) {
                return List.of();
            }
            LinkedHashSet<String> expected = new LinkedHashSet<String>();
            for (BlockPos pos : this.rwrCells()) {
                expected.add(VsShipSurfaceTracker.rwrReceiverId(this, pos));
            }
            List<String> stale = new ArrayList<String>();
            for (String receiverId : this.submittedRwrReceivers.keySet()) {
                if (expected.contains(receiverId)) continue;
                stale.add(receiverId);
            }
            return stale;
        }

        private boolean scanning() {
            return this.scanning;
        }

        /** Ship was seen in the last discovery pass: reset the removal grace counter. */
        private void markSeen() {
            this.absentDiscoveries = 0;
        }

        /** Ship missed one discovery pass; removal only after the grace budget is spent. */
        private void markAbsent() {
            ++this.absentDiscoveries;
        }

        private int absentDiscoveries() {
            return this.absentDiscoveries;
        }

        private void updateLevel(ServerLevel level) {
            this.level = level;
        }

        private boolean includeBlock(BlockPos pos) {
            if (pos.getX() >= this.aabb.minX() && pos.getY() >= this.aabb.minY() && pos.getZ() >= this.aabb.minZ() && pos.getX() < this.aabb.maxX() && pos.getY() < this.aabb.maxY() && pos.getZ() < this.aabb.maxZ()) {
                return false;
            }
            this.setBounds((AABBic)new AABBi(Math.min(this.aabb.minX(), pos.getX()), Math.min(this.aabb.minY(), pos.getY()), Math.min(this.aabb.minZ(), pos.getZ()), Math.max(this.aabb.maxX(), pos.getX() + 1), Math.max(this.aabb.maxY(), pos.getY() + 1), Math.max(this.aabb.maxZ(), pos.getZ() + 1)));
            return true;
        }

        private void setBounds(AABBic aabb) {
            this.aabb = new AABBi(aabb.minX(), aabb.minY(), aabb.minZ(), aabb.maxX(), aabb.maxY(), aabb.maxZ());
            this.bounds = new BodyBounds(new Vec3d(aabb.minX(), aabb.minY(), aabb.minZ()), new Vec3d(aabb.maxX(), aabb.maxY(), aabb.maxZ()));
        }

        private void resetScan() {
            this.scanX = this.aabb.minX();
            this.scanY = this.aabb.minY();
            this.scanZ = this.aabb.minZ();
            this.scanning = true;
        }

        private int scanStep(
                SurfacePatch patch,
                int maxBlocks,
                List<BlockPos> scannedPositions,
                long deadlineNanos
        ) {
            int used;
            for (used = 0;
                 this.scanning && used < maxBlocks
                         && patch.upserts().size() < MAX_SCAN_FACES_PER_PATCH;
                 ++used) {
                if ((used & 63) == 0 && System.nanoTime() >= deadlineNanos) {
                    break;
                }
                BlockPos pos = new BlockPos(this.scanX, this.scanY, this.scanZ);
                scannedPositions.add(pos);
                // Initial import has no prior core faces to remove. Avoid manufacturing six
                // removal keys per scanned voxel; only exposed upserts are required.
                VsShipSurfaceTracker.appendAffectedBlockPatch(
                        this.level, pos, patch, this, false);
                this.advanceScan();
            }
            return used;
        }

        private void applyPatch(SurfacePatch patch) {
            for (ExposedGridFaceKey key : patch.removes()) {
                this.knownFaces.remove(key);
            }
            for (ExposedGridFace face : patch.upserts()) {
                this.knownFaces.put(ExposedGridFaceKey.of(face), face);
            }
            this.surfaceAuditDirty = true;
        }

        private SurfacePatchAudit.Result surfaceAudit() {
            if (this.scanning) {
                return null;
            }
            if (!this.surfaceAuditDirty && this.lastSurfaceAudit != null) {
                return this.lastSurfaceAudit;
            }
            this.lastSurfaceAudit = SurfacePatchAudit.compare(
                    this.bounds,
                    (x, y, z) -> VsShipSurfaceTracker.isSurfaceSolid(
                            this.level.getBlockState(new BlockPos(x, y, z))
                    ),
                    this.knownFaces.values()
            );
            this.lastPatchAudit = SurfacePatchAudit.comparePatches(
                    this.bounds,
                    this.knownFaces.values(),
                    SurfaceFacePatchBuilder.build(this.bounds, List.copyOf(this.knownFaces.values()))
            );
            this.surfaceAuditDirty = false;
            return this.lastSurfaceAudit;
        }

        private SurfacePatchAudit.PatchResult patchAudit() {
            if (this.scanning) {
                return null;
            }
            this.surfaceAudit();
            return this.lastPatchAudit;
        }

        private int trackedFaces() {
            return this.knownFaces.size();
        }

        private double totalFaceTemperatureKelvin() {
            double temperatureTotal = 0.0;
            for (ExposedGridFace face : this.knownFaces.values()) {
                temperatureTotal += Math.max(0.0, face.temperatureKelvin());
            }
            return temperatureTotal;
        }

        private double averageFaceTemperatureKelvin() {
            return this.knownFaces.isEmpty()
                    ? 0.0 : this.totalFaceTemperatureKelvin() / this.knownFaces.size();
        }

        private void recomputeBounds() {
            if (this.knownFaces.isEmpty()) {
                return;
            }
            int newMinX = Integer.MAX_VALUE, newMinY = Integer.MAX_VALUE, newMinZ = Integer.MAX_VALUE;
            int newMaxX = Integer.MIN_VALUE, newMaxY = Integer.MIN_VALUE, newMaxZ = Integer.MIN_VALUE;
            for (ExposedGridFace face : this.knownFaces.values()) {
                int bx = face.blockX(), by = face.blockY(), bz = face.blockZ();
                if (bx < newMinX) newMinX = bx;
                if (by < newMinY) newMinY = by;
                if (bz < newMinZ) newMinZ = bz;
                if (bx + 1 > newMaxX) newMaxX = bx + 1;
                if (by + 1 > newMaxY) newMaxY = by + 1;
                if (bz + 1 > newMaxZ) newMaxZ = bz + 1;
            }
            if (newMinX < newMaxX && newMinY < newMaxY && newMinZ < newMaxZ) {
                setBounds(new AABBi(newMinX, newMinY, newMinZ, newMaxX, newMaxY, newMaxZ));
            }
        }

        private void advanceScan() {
            ++this.scanX;
            if (this.scanX < this.aabb.maxX()) {
                return;
            }
            this.scanX = this.aabb.minX();
            ++this.scanZ;
            if (this.scanZ < this.aabb.maxZ()) {
                return;
            }
            this.scanZ = this.aabb.minZ();
            ++this.scanY;
            if (this.scanY < this.aabb.maxY()) {
                return;
            }
            this.scanning = false;
        }
    }

    private static final class SurfacePatch {
        private final BodyBounds bounds;
        private final List<ExposedGridFace> upserts = new ArrayList<ExposedGridFace>();
        private final List<ExposedGridFaceKey> removes = new ArrayList<ExposedGridFaceKey>();

        private SurfacePatch(BodyBounds bounds) {
            this.bounds = bounds;
        }

        private BodyBounds bounds() {
            return this.bounds;
        }

        private List<ExposedGridFace> upserts() {
            return this.upserts;
        }

        private List<ExposedGridFaceKey> removes() {
            return this.removes;
        }

        private void upsert(ExposedGridFace face) {
            this.upserts.add(face);
        }

        private void remove(ExposedGridFaceKey key) {
            this.removes.add(key);
        }
    }
}
