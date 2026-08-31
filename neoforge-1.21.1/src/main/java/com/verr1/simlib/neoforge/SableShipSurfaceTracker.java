package com.verr1.simlib.neoforge;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarRwrAlert;
import com.verr1.simlib.core.radar.RadarRwrReceiverMarker;
import com.verr1.simlib.core.radar.RadarTargetAttributeClassifier;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.ExposedGridFaceKey;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sable (NeoForge VS successor) ship import, mirroring the Forge 1.20.1 VsShipSurfaceTracker
 * chain: discover sub-levels, batch-scan their exposed block faces, submit surface patches and
 * poses to the LOD world, sync IFF attributes and RWR receiver markers. A Sable sub-level keeps
 * its blocks in a distant "plotyard" region of the same ServerLevel, so every coordinate handed
 * to core is a plotyard block coordinate and the pose maps that space into world space.
 */
public final class SableShipSurfaceTracker {
    private static final String ENTITY_PREFIX = "sable:sublevel:";
    private static final String RWR_RECEIVER_INFIX = ":rwr:";
    private static final int RWR_ALERT_TICK_INTERVAL = 4;
    /*
     * A block carrying this tag is an RWR antenna as soon as it is scanned or changed, so a
     * datapack can declare receiver blocks without any Java hook. Air cells cannot be tagged
     * and are marked through markRwrReceiverCell instead.
     */
    private static final TagKey<Block> RWR_RECEIVER_TAG =
            TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("simlib", "rwr_receiver"));
    private static final int TEXTURE_RESOLUTION = 64;
    private static final int MAX_CHANGES_PER_TICK = 256;
    private static final int MAX_SCAN_BLOCKS_PER_TICK = 768;
    private static final int MAX_SCAN_FACES_PER_PATCH = 2048;
    /*
     * 船只移除宽限（2026-08-21，与 Forge VS tracker 同构）：discover 扫描的瞬时缺席
     * （容器重载、子层状态切换）不再立即把船从 LOD 世界删除，只有连续多次缺席才判真移除。
     */
    private static final int SHIP_REMOVAL_GRACE_DISCOVERIES = 5;

    private static final ConcurrentLinkedQueue<BlockChange> CHANGES = new ConcurrentLinkedQueue<>();
    private static final Map<UUID, ShipSurfaceState> STATES = new LinkedHashMap<>();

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
    private static final AtomicLong BOUNDS_EXPANSIONS = new AtomicLong();

    private static int discoverTicks = 0;
    private static int rwrTicks = 0;
    private static volatile List<RadarRwrAlert> lastRwrAlerts = List.of();

    private SableShipSurfaceTracker() {
    }

    /** Queued by the LevelChunk mixin when a block inside a sub-level plot changes. */
    public static void onSableBlockStateChanged(Level level, BlockPos pos, BlockState previousState, BlockState newState, SubLevel subLevel) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        CHANGES.offer(new BlockChange(serverLevel, pos.immutable(), previousState, newState, subLevel.getUniqueId()));
        QUEUED_CHANGES.incrementAndGet();
    }

    /** Queued by vanilla block events; resolves the owning sub-level through Sable itself. */
    public static void onPotentialSableBlockChanged(LevelAccessor level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        SubLevel subLevel = Sable.HELPER.getContaining(serverLevel, pos);
        if (subLevel == null) {
            return;
        }
        CHANGES.offer(new BlockChange(serverLevel, pos.immutable(), null, null, subLevel.getUniqueId()));
        QUEUED_CHANGES.incrementAndGet();
    }

    public static void tick(MinecraftServer server) {
        if (++discoverTicks >= 20) {
            discoverTicks = 0;
            discoverShips(server);
            syncTargetAttributes(server);
        }
        processChanges();
        processScans();
        syncPoses();
        syncRwrReceivers(server);
        if (++rwrTicks >= RWR_ALERT_TICK_INTERVAL) {
            rwrTicks = 0;
            evaluateRwrAlerts();
        }
    }

    /** Drops all tracker state and queued changes; called when the server stops. */
    public static void reset() {
        CHANGES.clear();
        STATES.clear();
        discoverTicks = 0;
        rwrTicks = 0;
        lastRwrAlerts = List.of();
    }

    public static Stats stats() {
        return new Stats(
                STATES.size(), scanningShipCount(), CHANGES.size(),
                DISCOVERED_SHIPS.get(), QUEUED_CHANGES.get(), PROCESSED_CHANGES.get(),
                SCANNED_BLOCKS.get(), SCANNED_NON_AIR_BLOCKS.get(), SCANNED_SURFACE_BLOCKS.get(),
                SUBMITTED_PATCHES.get(), SUBMITTED_UPSERTS.get(), SUBMITTED_REMOVES.get(),
                REJECTED_PATCHES.get(), REMOVED_SHIPS.get(), BOUNDS_EXPANSIONS.get(),
                SUBMITTED_ATTRIBUTES.get(), SUBMITTED_RWR_RECEIVERS.get(), REMOVED_RWR_RECEIVERS.get(),
                RWR_ALERTS.get(), markedRwrCellCount(), trackedFaceCount(), averageFaceTemperatureKelvin()
        );
    }

    public static String formatDebugLine() {
        Stats stats = stats();
        return "sableShips=" + stats.trackedShips()
                + " scanning=" + stats.scanningShips()
                + " queuedSableChanges=" + stats.queuedChanges()
                + " discoveredSableShips=" + stats.discoveredShips()
                + " processedSableChanges=" + stats.processedChanges()
                + " sableScanned=" + stats.scannedBlocks()
                + " sableNonAir=" + stats.scannedNonAirBlocks()
                + " sableSurfaceBlocks=" + stats.scannedSurfaceBlocks()
                + " sablePatches=" + stats.submittedPatches()
                + " sableUpserts=" + stats.submittedUpserts()
                + " sableRemoves=" + stats.submittedRemoves()
                + " rejectedSablePatches=" + stats.rejectedPatches()
                + " removedSableShips=" + stats.removedShips()
                + " sableBoundsExpansions=" + stats.boundsExpansions()
                + " sableAttributes=" + stats.submittedAttributes()
                + " sableRwrReceivers=" + stats.submittedRwrReceivers()
                + " sableRwrRemoved=" + stats.removedRwrReceivers()
                + " sableRwrCells=" + stats.markedRwrCells()
                + " sableRwrAlerts=" + stats.rwrAlerts()
                + " sableTrackedFaces=" + stats.trackedFaces()
                + " sableAverageFaceTemperatureKelvin=" + stats.averageFaceTemperatureKelvin();
    }

    private static void discoverShips(MinecraftServer server) {
        LinkedHashSet<UUID> activeShipIds = new LinkedHashSet<>();
        for (ServerLevel level : server.getAllLevels()) {
            SubLevelContainer container = SubLevelContainer.getContainer(level);
            if (container == null) {
                continue;
            }
            for (SubLevel subLevel : container.getAllSubLevels()) {
                if (subLevel.isRemoved() || !shipInLevel(level, subLevel)) {
                    continue;
                }
                BoundingBox3ic plotBounds = subLevel.getPlot().getBoundingBox();
                if (!boundsValid(plotBounds)) {
                    // 子层存在但边界暂不可解析：已在跟踪的船保留冻结，不计缺席。
                    if (STATES.containsKey(subLevel.getUniqueId())) {
                        activeShipIds.add(subLevel.getUniqueId());
                    }
                    continue;
                }
                activeShipIds.add(subLevel.getUniqueId());
                boolean discovered = !STATES.containsKey(subLevel.getUniqueId());
                if (discovered) {
                    DISCOVERED_SHIPS.incrementAndGet();
                }
                stateFor(level, subLevel.getUniqueId(), plotBounds);
            }
        }
        removeMissingShips(activeShipIds);
    }

    private static void removeMissingShips(Set<UUID> activeShipIds) {
        Iterator<Map.Entry<UUID, ShipSurfaceState>> iterator = STATES.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, ShipSurfaceState> entry = iterator.next();
            if (activeShipIds.contains(entry.getKey())) {
                entry.getValue().markSeen();
                continue;
            }
            if (entry.getValue().absentDiscoveries() < SHIP_REMOVAL_GRACE_DISCOVERIES) {
                entry.getValue().markAbsent();
                continue;
            }
            iterator.remove();
            String worldId = SimlibWorldIds.of(entry.getValue().level());
            CHANGES.removeIf(change -> change.shipId().equals(entry.getKey()));
            SimlibCore.lodServer().removeRadarTargetAttributes(worldId, entry.getValue().entityId());
            for (String receiverId : entry.getValue().submittedRwrReceiverIds()) {
                if (SimlibCore.lodServer().removeRadarRwrReceiverMarker(worldId, receiverId)) {
                    REMOVED_RWR_RECEIVERS.incrementAndGet();
                }
            }
            if (SimlibCore.lodServer().removePhysicalEntity(worldId, entry.getValue().entityId())) {
                REMOVED_SHIPS.incrementAndGet();
            }
        }
    }

    /*
     * Radar identity is derived from neutral vessel facts only: a hull that currently carries a
     * player is reported as friendly so the core IFF rule refuses fire-control locks on it, while
     * hull volume drives the reported threat level. The mapping itself lives in the core so other
     * platforms cannot drift from these semantics.
     */
    private static void syncTargetAttributes(MinecraftServer server) {
        for (ShipSurfaceState state : new ArrayList<>(STATES.values())) {
            String worldId = SimlibWorldIds.of(state.level());
            SubLevel subLevel = subLevelById(state.level(), state.shipId());
            if (subLevel == null || !shipInLevel(state.level(), subLevel)) {
                continue;
            }
            RadarTargetAttributes attributes = RadarTargetAttributeClassifier.forVessel(
                    hasPlayerAboard(server, subLevel),
                    hullVolumeBlocks(subLevel),
                    ENTITY_PREFIX + state.shipId()
            );
            if (attributes.equals(state.lastAttributes())) {
                continue;
            }
            if (SimlibCore.lodServer().putRadarTargetAttributes(worldId, state.entityId(), attributes)) {
                state.recordAttributes(attributes);
                SUBMITTED_ATTRIBUTES.incrementAndGet();
            }
        }
    }

    /*
     * Marks one cell of a Sable sub-level as an RWR receiver antenna. The cell may be air: the
     * marker is an identity attached to a plotyard coordinate, not a surface face, so a gameplay
     * layer can place a receiver inside a hull cavity. Returns false when the position is not
     * managed by a sub-level, because a world-anchored marker belongs to a different call.
     */
    public static boolean markRwrReceiverCell(ServerLevel level, BlockPos pos) {
        SubLevel subLevel = Sable.HELPER.getContaining(level, pos);
        if (subLevel == null || !boundsValid(subLevel.getPlot().getBoundingBox())) {
            return false;
        }
        ShipSurfaceState state = stateFor(level, subLevel.getUniqueId(), subLevel.getPlot().getBoundingBox());
        if (state.includeBlock(pos)) {
            BOUNDS_EXPANSIONS.incrementAndGet();
        }
        state.markRwrCell(pos, true);
        return true;
    }

    /** Drops a manual receiver marker. Tag-derived markers come back on the next block scan. */
    public static boolean clearRwrReceiverCell(ServerLevel level, BlockPos pos) {
        SubLevel subLevel = Sable.HELPER.getContaining(level, pos);
        if (subLevel == null) {
            return false;
        }
        ShipSurfaceState state = STATES.get(subLevel.getUniqueId());
        return state != null && state.clearRwrCell(pos);
    }

    /** Latest alert events produced by the marked-block RWR chain, newest evaluation first. */
    public static List<RadarRwrAlert> lastRwrAlerts() {
        return lastRwrAlerts;
    }

    /*
     * Pushes every marked cell into the LOD world in plotyard-local coordinates. The world keeps
     * the marker body-local, so the antenna follows the hull without this tracker resubmitting
     * on every pose change; only identity, band or faction changes need a resubmit.
     */
    private static void syncRwrReceivers(MinecraftServer server) {
        for (ShipSurfaceState state : new ArrayList<>(STATES.values())) {
            String worldId = SimlibWorldIds.of(state.level());
            SubLevel subLevel = subLevelById(state.level(), state.shipId());
            if (subLevel == null || !shipInLevel(state.level(), subLevel)) {
                continue;
            }
            TargetFaction faction = hasPlayerAboard(server, subLevel) ? TargetFaction.FRIEND : TargetFaction.UNKNOWN;
            for (String staleId : state.staleRwrReceiverIds()) {
                if (SimlibCore.lodServer().removeRadarRwrReceiverMarker(worldId, staleId)) {
                    state.forgetSubmittedRwrReceiver(staleId);
                    REMOVED_RWR_RECEIVERS.incrementAndGet();
                }
            }
            for (BlockPos pos : state.rwrCells()) {
                RadarRwrReceiverMarker marker = rwrMarker(state, pos, faction);
                if (marker.equals(state.submittedRwrReceiver(marker.receiverId()))) {
                    continue;
                }
                if (SimlibCore.lodServer().putRadarRwrReceiverMarker(worldId, marker)) {
                    state.recordSubmittedRwrReceiver(marker);
                    SUBMITTED_RWR_RECEIVERS.incrementAndGet();
                }
            }
        }
    }

    /*
     * The marker position is a raw plotyard block coordinate because that is the same space the
     * submitted BodyBounds use; the world subtracts the bounds center itself before rotating.
     */
    private static RadarRwrReceiverMarker rwrMarker(ShipSurfaceState state, BlockPos pos, TargetFaction faction) {
        return RadarRwrReceiverMarker.onBody(
                rwrReceiverId(state, pos),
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
        LinkedHashSet<String> worldIds = new LinkedHashSet<>();
        for (ShipSurfaceState state : STATES.values()) {
            worldIds.add(SimlibWorldIds.of(state.level()));
        }
        List<RadarRwrAlert> alerts = new ArrayList<>();
        for (String worldId : worldIds) {
            alerts.addAll(SimlibCore.lodServer().updateRadarRwrAlerts(worldId, System.nanoTime()));
        }
        lastRwrAlerts = alerts;
        for (RadarRwrAlert alert : alerts) {
            if (alert.alerted()) {
                RWR_ALERTS.incrementAndGet();
            }
        }
    }

    private static boolean isRwrReceiverBlock(BlockState state) {
        return !state.isAir() && state.is(RWR_RECEIVER_TAG);
    }

    private static boolean hasPlayerAboard(MinecraftServer server, SubLevel subLevel) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            SubLevel containing = Sable.HELPER.getContaining((Entity) player);
            if (containing != null && containing.getUniqueId().equals(subLevel.getUniqueId())) {
                return true;
            }
            dev.ryanhcode.sable.companion.math.BoundingBox3dc worldAabb = subLevel.boundingBox();
            if (worldAabb != null
                    && player.getX() >= worldAabb.minX() && player.getX() <= worldAabb.maxX()
                    && player.getY() >= worldAabb.minY() && player.getY() <= worldAabb.maxY()
                    && player.getZ() >= worldAabb.minZ() && player.getZ() <= worldAabb.maxZ()) {
                return true;
            }
        }
        return false;
    }

    private static double hullVolumeBlocks(SubLevel subLevel) {
        BoundingBox3ic bounds = subLevel.getPlot().getBoundingBox();
        if (!boundsValid(bounds)) {
            return 0.0;
        }
        double sizeX = bounds.maxX() - bounds.minX() + 1.0;
        double sizeY = bounds.maxY() - bounds.minY() + 1.0;
        double sizeZ = bounds.maxZ() - bounds.minZ() + 1.0;
        return Math.max(0.0, sizeX * sizeY * sizeZ);
    }

    private static int scanningShipCount() {
        int count = 0;
        for (ShipSurfaceState state : STATES.values()) {
            if (state.scanning()) {
                count++;
            }
        }
        return count;
    }

    private static int markedRwrCellCount() {
        int total = 0;
        for (ShipSurfaceState state : STATES.values()) {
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
        int processed = 0;
        BlockChange change;
        while (processed < MAX_CHANGES_PER_TICK && (change = CHANGES.poll()) != null) {
            processed++;
            PROCESSED_CHANGES.incrementAndGet();
            SubLevel subLevel = Sable.HELPER.getContaining(change.level(), change.pos());
            if (subLevel == null) {
                subLevel = subLevelById(change.level(), change.shipId());
            }
            if (subLevel == null && STATES.containsKey(change.shipId())) {
                // 宽限期内暂时不可解析：变更不丢，回队下 tick 重试。
                CHANGES.offer(change);
                break;
            }
            if (subLevel == null || !shipInLevel(change.level(), subLevel)) {
                continue;
            }
            BoundingBox3ic plotBounds = subLevel.getPlot().getBoundingBox();
            if (!boundsValid(plotBounds)) {
                continue;
            }
            ShipSurfaceState state = stateFor(change.level(), subLevel.getUniqueId(), plotBounds);
            if (state.includeBlock(change.pos())) {
                BOUNDS_EXPANSIONS.incrementAndGet();
            }
            SurfacePatch patch = new SurfacePatch(state.bounds());
            appendAffectedBlockPatch(change.level(), change.pos(), patch, state);
            for (Direction direction : Direction.values()) {
                appendAffectedBlockPatch(change.level(), change.pos().relative(direction), patch, state);
            }
            if (!submitPatch(SimlibWorldIds.of(change.level()), state, patch, poseInput(state, subLevel))) {
                // 队列满：变更回队重试，不丢面。
                CHANGES.offer(change);
                break;
            }
        }
    }

    private static void processScans() {
        int remainingBlocks = MAX_SCAN_BLOCKS_PER_TICK;
        for (ShipSurfaceState state : new ArrayList<>(STATES.values())) {
            if (remainingBlocks <= 0) {
                break;
            }
            if (!state.scanning()) {
                continue;
            }
            SubLevel subLevel = subLevelById(state.level(), state.shipId());
            if (subLevel == null || !shipInLevel(state.level(), subLevel)
                    || !boundsValid(subLevel.getPlot().getBoundingBox())) {
                continue;
            }
            SurfacePatch patch = new SurfacePatch(state.bounds());
            List<BlockPos> scannedPositions = new ArrayList<>();
            int used = state.scanStep(patch, remainingBlocks, scannedPositions);
            remainingBlocks -= used;
            if (patch.upserts().isEmpty()) {
                continue;
            }
            if (!submitPatch(SimlibWorldIds.of(state.level()), state, patch, poseInput(state, subLevel))) {
                // 队列满：扫描游标已推进，把这些方块重新入队重做，否则面永久丢失。
                for (BlockPos pos : scannedPositions) {
                    CHANGES.offer(new BlockChange(state.level(), pos, null, null, state.shipId()));
                }
                break;
            }
        }
    }

    private static void syncPoses() {
        for (ShipSurfaceState state : new ArrayList<>(STATES.values())) {
            SubLevel subLevel = subLevelById(state.level(), state.shipId());
            if (subLevel == null || !shipInLevel(state.level(), subLevel)
                    || !boundsValid(subLevel.getPlot().getBoundingBox())) {
                continue;
            }
            SimlibCore.lodServer().updatePhysicalEntityPose(
                    SimlibWorldIds.of(state.level()), poseInput(state, subLevel));
        }
    }

    private static SubLevel subLevelById(ServerLevel level, UUID shipId) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        return container == null ? null : container.getSubLevel(shipId);
    }

    private static boolean shipInLevel(ServerLevel level, SubLevel subLevel) {
        return subLevel != null && subLevel.getLevel() == level;
    }

    /*
     * Sable plot bounds are inclusive block coordinates; the tracker keeps exclusive max
     * coordinates internally, the same convention the VS ship AABB used.
     */
    private static boolean boundsValid(BoundingBox3ic bounds) {
        return bounds != null
                && bounds != BoundingBox3i.EMPTY
                && bounds.maxX() >= bounds.minX()
                && bounds.maxY() >= bounds.minY()
                && bounds.maxZ() >= bounds.minZ();
    }

    private static ShipSurfaceState stateFor(ServerLevel level, UUID shipId, BoundingBox3ic plotBounds) {
        ShipSurfaceState state = STATES.get(shipId);
        if (state == null) {
            state = new ShipSurfaceState(level, shipId, plotBounds);
            STATES.put(shipId, state);
        } else {
            state.updateLevel(level);
        }
        return state;
    }

    private static boolean submitPatch(String worldId, ShipSurfaceState state, SurfacePatch patch, PhysicalEntityPoseInput pose) {
        if (patch.upserts().isEmpty() && patch.removes().isEmpty()) {
            return true;
        }
        PhysicalEntitySurfacePatchInput patchInput = new PhysicalEntitySurfacePatchInput(
                state.entityId(), patch.bounds(), patch.upserts(), patch.removes(), TEXTURE_RESOLUTION);
        boolean accepted = SimlibCore.lodServer().submit(
                engine -> engine.applyPhysicalEntitySurfacePatch(worldId, patchInput, pose));
        if (accepted) {
            SUBMITTED_PATCHES.incrementAndGet();
            SUBMITTED_UPSERTS.addAndGet(patch.upserts().size());
            SUBMITTED_REMOVES.addAndGet(patch.removes().size());
            state.applyPatch(patch);
        } else {
            // 队列满：调用方必须重试本补丁（回队重做），否则扫描游标推进后面永久丢失。
            REJECTED_PATCHES.incrementAndGet();
        }
        return accepted;
    }

    /*
     * The logical pose maps plotyard coordinates into world coordinates, including the
     * rotation-point offset; the rotation matrix is the orientation quaternion alone, which is
     * the whole rotation part of the transform.
     */
    private static PhysicalEntityPoseInput poseInput(ShipSurfaceState state, SubLevel subLevel) {
        // Stamp the sampling instant (wall clock, the same domain the world's sensor
        // capture uses) so the library anchors the pose at the tick-internal read moment
        // instead of the update-queue arrival time.
        long sampledNanos = System.nanoTime();
        Pose3d pose = subLevel.logicalPose();
        Vec3d center = state.bounds().center();
        Vector3d worldCenter = pose.transformPosition(
                new Vector3d(center.x(), center.y(), center.z()), new Vector3d());
        // joml getter naming is m<column><row>; feed the core row-major record the same way the
        // Forge VS tracker feeds its shipToWorld submatrix.
        Quaterniondc orientation = pose.orientation();
        org.joml.Matrix3d jomlRotation = new org.joml.Matrix3d().set(orientation);
        Matrix3d rotation = new Matrix3d(
                jomlRotation.m00(), jomlRotation.m10(), jomlRotation.m20(),
                jomlRotation.m01(), jomlRotation.m11(), jomlRotation.m21(),
                jomlRotation.m02(), jomlRotation.m12(), jomlRotation.m22()
        );
        Vec3d linearVelocity = Vec3d.ZERO;
        Vec3d angularVelocity = Vec3d.ZERO;
        if (subLevel instanceof ServerSubLevel serverSubLevel) {
            linearVelocity = new Vec3d(
                    serverSubLevel.latestLinearVelocity.x,
                    serverSubLevel.latestLinearVelocity.y,
                    serverSubLevel.latestLinearVelocity.z
            );
            angularVelocity = new Vec3d(
                    serverSubLevel.latestAngularVelocity.x,
                    serverSubLevel.latestAngularVelocity.y,
                    serverSubLevel.latestAngularVelocity.z
            );
        }
        return new PhysicalEntityPoseInput(
                state.entityId(),
                new Vec3d(worldCenter.x, worldCenter.y, worldCenter.z),
                rotation,
                linearVelocity,
                angularVelocity,
                sampledNanos
        );
    }

    private static void appendAffectedBlockPatch(ServerLevel level, BlockPos pos, SurfacePatch patch, ShipSurfaceState owner) {
        for (Direction direction : Direction.values()) {
            patch.remove(new ExposedGridFaceKey(pos.getX(), pos.getY(), pos.getZ(), sensorFace(direction)));
        }
        BlockState state = level.getBlockState(pos);
        if (owner != null) {
            owner.refreshTaggedRwrCell(pos, isRwrReceiverBlock(state));
        }
        SCANNED_BLOCKS.incrementAndGet();
        if (!state.isAir()) {
            SCANNED_NON_AIR_BLOCKS.incrementAndGet();
        }
        if (!isSurfaceSolid(state)) {
            return;
        }
        SCANNED_SURFACE_BLOCKS.incrementAndGet();
        for (Direction direction : Direction.values()) {
            BlockPos neighbor = pos.relative(direction);
            if (isSurfaceSolid(level.getBlockState(neighbor))) {
                continue;
            }
            patch.upsert(new ExposedGridFace(
                    pos.getX(), pos.getY(), pos.getZ(), sensorFace(direction),
                    InfraredThermalModel.blockLightToKelvin(state.getLightEmission()),
                    0.0f, true, sensorMaterialId(state)
            ));
        }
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
            case NORTH -> SensorFace.NORTH;
            case SOUTH -> SensorFace.SOUTH;
            case EAST -> SensorFace.EAST;
            case WEST -> SensorFace.WEST;
            case UP -> SensorFace.UP;
            case DOWN -> SensorFace.DOWN;
        };
    }

    private record BlockChange(ServerLevel level, BlockPos pos, BlockState previousState, BlockState newState, UUID shipId) {
    }

    public record Stats(
            int trackedShips, int scanningShips, int queuedChanges,
            long discoveredShips, long queuedBlockChanges, long processedChanges,
            long scannedBlocks, long scannedNonAirBlocks, long scannedSurfaceBlocks,
            long submittedPatches, long submittedUpserts, long submittedRemoves,
            long rejectedPatches, long removedShips, long boundsExpansions,
            long submittedAttributes, long submittedRwrReceivers, long removedRwrReceivers,
            long rwrAlerts, int markedRwrCells, int trackedFaces, double averageFaceTemperatureKelvin
    ) {
    }

    private static final class ShipSurfaceState {
        private ServerLevel level;
        private final UUID shipId;
        private final String entityId;
        private int minX, minY, minZ, maxX, maxY, maxZ;
        private BodyBounds bounds;
        private int scanX, scanY, scanZ;
        private boolean scanning = true;
        private final Map<ExposedGridFaceKey, ExposedGridFace> knownFaces = new LinkedHashMap<>();
        private RadarTargetAttributes lastAttributes;
        private final Set<BlockPos> manualRwrCells = new LinkedHashSet<>();
        private final Set<BlockPos> taggedRwrCells = new LinkedHashSet<>();
        private final Map<String, RadarRwrReceiverMarker> submittedRwrReceivers = new LinkedHashMap<>();
        private long rwrVersion;
        private int absentDiscoveries = 0;

        private ShipSurfaceState(ServerLevel level, UUID shipId, BoundingBox3ic plotBounds) {
            this.level = level;
            this.shipId = shipId;
            this.entityId = ENTITY_PREFIX + shipId;
            this.setBounds(plotBounds.minX(), plotBounds.minY(), plotBounds.minZ(),
                    plotBounds.maxX() + 1, plotBounds.maxY() + 1, plotBounds.maxZ() + 1);
            this.resetScan();
        }

        private ServerLevel level() {
            return level;
        }

        private UUID shipId() {
            return shipId;
        }

        private String entityId() {
            return entityId;
        }

        private BodyBounds bounds() {
            return bounds;
        }

        private RadarTargetAttributes lastAttributes() {
            return lastAttributes;
        }

        private void recordAttributes(RadarTargetAttributes attributes) {
            this.lastAttributes = attributes;
        }

        private long rwrVersion() {
            return rwrVersion;
        }

        /*
         * Manual markers and tag-derived markers are tracked apart so re-scanning a hull cannot
         * silently drop an antenna a gameplay layer placed on an air cell.
         */
        private void markRwrCell(BlockPos pos, boolean manual) {
            Set<BlockPos> target = manual ? manualRwrCells : taggedRwrCells;
            if (target.add(pos.immutable())) {
                rwrVersion++;
            }
        }

        private boolean clearRwrCell(BlockPos pos) {
            BlockPos key = pos.immutable();
            boolean removed = manualRwrCells.remove(key) | taggedRwrCells.remove(key);
            if (removed) {
                rwrVersion++;
            }
            return removed;
        }

        /** Re-derives the tag-based marker for one cell after its block state changed. */
        private void refreshTaggedRwrCell(BlockPos pos, boolean tagged) {
            BlockPos key = pos.immutable();
            boolean changed = tagged ? taggedRwrCells.add(key) : taggedRwrCells.remove(key);
            if (changed) {
                rwrVersion++;
            }
        }

        private List<BlockPos> rwrCells() {
            LinkedHashSet<BlockPos> merged = new LinkedHashSet<>(manualRwrCells);
            merged.addAll(taggedRwrCells);
            return new ArrayList<>(merged);
        }

        private RadarRwrReceiverMarker submittedRwrReceiver(String receiverId) {
            return submittedRwrReceivers.get(receiverId);
        }

        private void recordSubmittedRwrReceiver(RadarRwrReceiverMarker marker) {
            submittedRwrReceivers.put(marker.receiverId(), marker);
        }

        private void forgetSubmittedRwrReceiver(String receiverId) {
            submittedRwrReceivers.remove(receiverId);
        }

        private List<String> submittedRwrReceiverIds() {
            return new ArrayList<>(submittedRwrReceivers.keySet());
        }

        /** Receiver ids the world still holds for cells this ship no longer marks. */
        private List<String> staleRwrReceiverIds() {
            if (submittedRwrReceivers.isEmpty()) {
                return List.of();
            }
            LinkedHashSet<String> expected = new LinkedHashSet<>();
            for (BlockPos pos : rwrCells()) {
                expected.add(rwrReceiverId(this, pos));
            }
            List<String> stale = new ArrayList<>();
            for (String receiverId : submittedRwrReceivers.keySet()) {
                if (!expected.contains(receiverId)) {
                    stale.add(receiverId);
                }
            }
            return stale;
        }

        private boolean scanning() {
            return scanning;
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
            return absentDiscoveries;
        }

        private void updateLevel(ServerLevel level) {
            this.level = level;
        }

        private boolean includeBlock(BlockPos pos) {
            if (pos.getX() >= minX && pos.getY() >= minY && pos.getZ() >= minZ
                    && pos.getX() < maxX && pos.getY() < maxY && pos.getZ() < maxZ) {
                return false;
            }
            setBounds(
                    Math.min(minX, pos.getX()), Math.min(minY, pos.getY()), Math.min(minZ, pos.getZ()),
                    Math.max(maxX, pos.getX() + 1), Math.max(maxY, pos.getY() + 1), Math.max(maxZ, pos.getZ() + 1)
            );
            return true;
        }

        private void setBounds(int newMinX, int newMinY, int newMinZ, int newMaxX, int newMaxY, int newMaxZ) {
            this.minX = newMinX;
            this.minY = newMinY;
            this.minZ = newMinZ;
            this.maxX = newMaxX;
            this.maxY = newMaxY;
            this.maxZ = newMaxZ;
            this.bounds = new BodyBounds(new Vec3d(newMinX, newMinY, newMinZ), new Vec3d(newMaxX, newMaxY, newMaxZ));
        }

        private void resetScan() {
            scanX = minX;
            scanY = minY;
            scanZ = minZ;
            scanning = true;
        }

        private int scanStep(SurfacePatch patch, int maxBlocks, List<BlockPos> scannedPositions) {
            int used;
            for (used = 0; scanning && used < maxBlocks && patch.upserts().size() < MAX_SCAN_FACES_PER_PATCH; used++) {
                BlockPos pos = new BlockPos(scanX, scanY, scanZ);
                scannedPositions.add(pos);
                appendAffectedBlockPatch(level, pos, patch, this);
                advanceScan();
            }
            return used;
        }

        private void applyPatch(SurfacePatch patch) {
            for (ExposedGridFaceKey key : patch.removes()) {
                knownFaces.remove(key);
            }
            for (ExposedGridFace face : patch.upserts()) {
                knownFaces.put(ExposedGridFaceKey.of(face), face);
            }
        }

        private int trackedFaces() {
            return knownFaces.size();
        }

        private double totalFaceTemperatureKelvin() {
            double temperatureTotal = 0.0;
            for (ExposedGridFace face : knownFaces.values()) {
                temperatureTotal += Math.max(0.0, face.temperatureKelvin());
            }
            return temperatureTotal;
        }

        private void advanceScan() {
            scanX++;
            if (scanX < maxX) {
                return;
            }
            scanX = minX;
            scanZ++;
            if (scanZ < maxZ) {
                return;
            }
            scanZ = minZ;
            scanY++;
            if (scanY < maxY) {
                return;
            }
            scanning = false;
        }
    }

    private static final class SurfacePatch {
        private final BodyBounds bounds;
        private final List<ExposedGridFace> upserts = new ArrayList<>();
        private final List<ExposedGridFaceKey> removes = new ArrayList<>();

        private SurfacePatch(BodyBounds bounds) {
            this.bounds = bounds;
        }

        private BodyBounds bounds() {
            return bounds;
        }

        private List<ExposedGridFace> upserts() {
            return upserts;
        }

        private List<ExposedGridFaceKey> removes() {
            return removes;
        }

        private void upsert(ExposedGridFace face) {
            upserts.add(face);
        }

        private void remove(ExposedGridFaceKey key) {
            removes.add(key);
        }
    }
}
