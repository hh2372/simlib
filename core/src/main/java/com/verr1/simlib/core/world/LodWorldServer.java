package com.verr1.simlib.core.world;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.body.PhysicalEntityBlockPatchInput;
import com.verr1.simlib.core.body.BodyBlockGrid;
import com.verr1.simlib.core.infrared.IrDecoySource;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.OmniThermalSource;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerSearchResult;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.propagation.OcclusionBatchResult;
import com.verr1.simlib.core.propagation.PropagationHit;
import com.verr1.simlib.core.propagation.PropagationPathResult;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.radar.RadarDecoySource;
import com.verr1.simlib.core.radar.RadarJammerSource;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarLaunchRequest;
import com.verr1.simlib.core.radar.RadarLaunchResult;
import com.verr1.simlib.core.radar.RadarLatencyCompensation;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarEmission;
import com.verr1.simlib.core.radar.RadarRwrAlert;
import com.verr1.simlib.core.radar.RadarRwrReceiver;
import com.verr1.simlib.core.radar.RadarRwrReceiverMarker;
import com.verr1.simlib.core.radar.RadarRwrSensor;
import com.verr1.simlib.core.radar.RadarRwrWarning;
import com.verr1.simlib.core.radar.RadarScanRequest;
import com.verr1.simlib.core.radar.RadarScanResult;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetMemory;
import com.verr1.simlib.core.radar.RadarWeaponGuidanceUpdate;
import com.verr1.simlib.core.radar.RadarWeaponState;
import com.verr1.simlib.core.radar.RadarWeaponStatus;
import com.verr1.simlib.core.radar.ActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.ActiveRadarSeekerResult;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.RadarTargetState;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.sensor.SensorBand;
import com.verr1.simlib.core.sensor.SensorFrameBatchResult;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

public final class LodWorldServer implements AutoCloseable {
    private static final int DEFAULT_QUEUE_SIZE = 4096;
    private static final int DEFAULT_MAX_UPDATES_PER_TICK = 2048;
    private static final long DEFAULT_TICK_NANOS = TimeUnit.MILLISECONDS.toNanos(50);

    private volatile LodWorldEngine engine;
    private final Object dispatch = new Object();
    private boolean accepting = true;

    /** The engine identity is the generation token. Queue entries never cross a save boundary. */
    public void beginSession(Path root) {
        endSession();
        synchronized (this) {
            engine = LodWorldEngine.create(root);
            accepting = true;
        }
    }

    public void endSession() {
        synchronized (this) {
            if (!accepting) return;
            accepting = false;
        }
        synchronized (dispatch) {
            while (!priorityUpdateQueue.isEmpty() || !updateQueue.isEmpty()) drainOnce();
            engine.close();
        }
    }

    private final BlockingQueue<Consumer<LodWorldEngine>> priorityUpdateQueue;
    private final BlockingQueue<Consumer<LodWorldEngine>> updateQueue;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong acceptedUpdates = new AtomicLong();
    private final AtomicLong processedUpdates = new AtomicLong();
    private final AtomicLong droppedUpdates = new AtomicLong();
    private final AtomicLong failedUpdates = new AtomicLong();
    private final AtomicLong ticks = new AtomicLong();
    private final int maxUpdatesPerTick;
    private final long tickNanos;

    private volatile Thread worker;
    private volatile String lastFailure = "";
    private volatile long lastFailureNanos = 0L;
    private final AtomicLong workerRestarts = new AtomicLong();

    private static final boolean TERRAIN_BACKFILL_ENABLED = Boolean.parseBoolean(
            System.getProperty("simlib.lod.terrainBackfill", "true")
    );

    private LodWorldServer(LodWorldEngine engine, int queueSize, int maxUpdatesPerTick, long tickNanos) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.priorityUpdateQueue = new ArrayBlockingQueue<>(Math.max(16, queueSize / 4));
        this.updateQueue = new ArrayBlockingQueue<>(queueSize);
        this.maxUpdatesPerTick = maxUpdatesPerTick;
        this.tickNanos = tickNanos;
    }

    public static LodWorldServer createDefault() {
        return new LodWorldServer(
                LodWorldEngine.createDefault(),
                DEFAULT_QUEUE_SIZE,
                DEFAULT_MAX_UPDATES_PER_TICK,
                DEFAULT_TICK_NANOS
        );
    }

    public static LodWorldServer createForTerrainRoot(Path terrainRoot) {
        return new LodWorldServer(
                LodWorldEngine.create(terrainRoot),
                DEFAULT_QUEUE_SIZE,
                DEFAULT_MAX_UPDATES_PER_TICK,
                DEFAULT_TICK_NANOS
        );
    }

    public LodWorldEngine engine() {
        return engine;
    }

    public java.nio.file.Path terrainRoot() {
        return engine.terrainRoot();
    }

    /** Direct thread-safe append to the bounded web trajectory stream (no world-version churn). */
    public void updateGuidedEntityTrail(
            String worldId,
            String entityId,
            String seekerKind,
            com.verr1.simlib.core.math.Vec3d position,
            boolean seekerLocked
    ) {
        engine.updateGuidedEntityTrail(worldId, entityId, seekerKind, position, seekerLocked);
    }

    public void finishGuidedEntityTrail(
            String worldId,
            String entityId,
            String seekerKind,
            com.verr1.simlib.core.math.Vec3d position,
            boolean seekerLocked,
            boolean hit,
            String reason
    ) {
        engine.finishGuidedEntityTrail(
                worldId, entityId, seekerKind, position, seekerLocked, hit, reason);
    }

    public com.verr1.simlib.core.debug.GuidedEntityTrailStore.Snapshot guidedEntityTrails(
            String worldId
    ) {
        return engine.guidedEntityTrails(worldId);
    }

    public void start() {
        if (running.compareAndSet(false, true)) {
            Thread nextWorker = new Thread(this::runLoop, "simlib-lod-world-server");
            nextWorker.setDaemon(true);
            worker = nextWorker;
            nextWorker.start();
        }
    }

    public void stop() {
        if (running.compareAndSet(true, false)) {
            Thread currentWorker = worker;
            if (currentWorker != null) {
                currentWorker.interrupt();
            }
        }
    }

    /**
     * Restarts the worker when it died while the server is still marked running. Returns true
     * when a new worker thread was started, false when the server is stopped or still alive.
     */
    public synchronized boolean ensureWorkerAlive() {
        if (!running.get()) {
            return false;
        }
        Thread current = worker;
        if (current != null && current.isAlive()) {
            return false;
        }
        Thread next = new Thread(this::runLoop, "simlib-lod-world-server");
        next.setDaemon(true);
        worker = next;
        workerRestarts.incrementAndGet();
        next.start();
        return true;
    }

    public boolean isRunning() {
        return running.get();
    }

    public boolean submit(Consumer<LodWorldEngine> command) {
        return submit(command, false);
    }

    public boolean submitPriority(Consumer<LodWorldEngine> command) {
        return submit(command, true);
    }

    private synchronized boolean submit(Consumer<LodWorldEngine> command, boolean priority) {
        if (!accepting) return false;
        Objects.requireNonNull(command, "command");
        BlockingQueue<Consumer<LodWorldEngine>> queue = priority ? priorityUpdateQueue : updateQueue;
        boolean accepted = queue.offer(command);
        if (accepted) {
            acceptedUpdates.incrementAndGet();
        } else {
            droppedUpdates.incrementAndGet();
        }
        return accepted;
    }

    public boolean putBlock(String worldId, LodBlockPos position, LodBlock block) {
        return submit(engine -> engine.world(worldId).putBlock(position, block));
    }

    public boolean removeBlock(String worldId, LodBlockPos position) {
        return submit(engine -> engine.world(worldId).removeBlock(position));
    }

    public boolean putGlowingBox(String worldId, GlowingCollisionBox box) {
        return submit(engine -> engine.world(worldId).putGlowingBox(box));
    }

    public boolean removeGlowingBox(String worldId, String entityId) {
        return submit(engine -> engine.world(worldId).removeGlowingBox(entityId));
    }

    public boolean putPhysicalEntity(String worldId, PhysicalCubeEntity entity) {
        return submit(engine -> engine.world(worldId).putPhysicalEntity(entity));
    }

    public boolean registerPhysicalEntityShape(String worldId, PhysicalEntityShapeInput input) {
        return submit(engine -> engine.registerPhysicalEntityShape(worldId, input));
    }

    public boolean applyPhysicalEntityBlockPatch(String worldId, PhysicalEntityBlockPatchInput input,
                                                 PhysicalEntityPoseInput pose) {
        return submit(engine -> engine.applyPhysicalEntityBlockPatch(worldId, input, pose));
    }

    public java.util.Optional<BodyBlockGrid> physicalEntityBlocks(String worldId, String entityId) {
        return engine.physicalEntityBlocks(worldId, entityId);
    }

    public boolean applyPhysicalEntitySurfacePatch(String worldId, PhysicalEntitySurfacePatchInput input) {
        return submit(engine -> engine.applyPhysicalEntitySurfacePatch(worldId, input));
    }

    public boolean updatePhysicalEntityPose(String worldId, PhysicalEntityPoseInput input) {
        return submit(engine -> engine.updatePhysicalEntityPose(worldId, input));
    }

    public boolean updatePhysicalEntityPoses(
            String worldId,
            Collection<PhysicalEntityPoseInput> inputs
    ) {
        Collection<PhysicalEntityPoseInput> snapshot = java.util.List.copyOf(inputs);
        return submit(engine -> engine.updatePhysicalEntityPoses(worldId, snapshot));
    }

    public boolean removePhysicalEntity(String worldId, String entityId) {
        return submit(engine -> engine.removePhysicalEntity(worldId, entityId));
    }

    public boolean updateVolumetricThermalSources(
            String worldId,
            java.util.Collection<VolumetricThermalSource> sources,
            java.util.Collection<String> removedEntityIds
    ) {
        return updateVolumetricThermalSources(worldId, "mc:", sources, removedEntityIds);
    }

    /**
     * Queue-safe variant with an explicit entity-id namespace prefix: only sources and
     * removals under {@code entityIdPrefix} are applied. Non-Minecraft backends should use
     * this overload instead of reaching into {@code LodWorld} directly.
     */
    public boolean updateVolumetricThermalSources(
            String worldId,
            String entityIdPrefix,
            java.util.Collection<VolumetricThermalSource> sources,
            java.util.Collection<String> removedEntityIds
    ) {
        return submit(engine -> engine.world(worldId).updateVolumetricThermalSources(
                entityIdPrefix, sources, removedEntityIds
        ));
    }

    public boolean removeVolumetricThermalSource(String worldId, String entityId) {
        return submit(engine -> engine.removeVolumetricThermalSource(worldId, entityId));
    }

    public boolean putOmniThermalSource(String worldId, OmniThermalSource source) {
        return submit(engine -> engine.putOmniThermalSource(worldId, source));
    }

    public boolean removeOmniThermalSource(String worldId, String entityId) {
        return submit(engine -> engine.removeOmniThermalSource(worldId, entityId));
    }

    public boolean putRadarSignature(String worldId, String entityId, RadarSignature signature) {
        return submit(engine -> engine.putRadarSignature(worldId, entityId, signature));
    }

    public boolean removeRadarSignature(String worldId, String entityId) {
        return submit(engine -> engine.removeRadarSignature(worldId, entityId));
    }

    public boolean putSensorMaterial(String worldId, SensorMaterialProfile profile) {
        return submit(engine -> engine.putSensorMaterial(worldId, profile));
    }

    public boolean setSensorNoiseSeed(String worldId, long seed) {
        return submit(engine -> engine.setSensorNoiseSeed(worldId, seed));
    }

    public boolean putRadarDecoySource(String worldId, RadarDecoySource source) {
        return submit(engine -> engine.putRadarDecoySource(worldId, source));
    }

    public boolean putRadarDecoySource(String worldId, RadarDecoySource source, long nowNanos) {
        return submit(engine -> engine.putRadarDecoySource(worldId, source, nowNanos));
    }

    public boolean removeRadarDecoySource(String worldId, String sourceId) {
        return submit(engine -> engine.removeRadarDecoySource(worldId, sourceId));
    }

    public boolean putRadarTargetAttributes(
            String worldId,
            String entityId,
            RadarTargetAttributes attributes
    ) {
        return submit(engine -> engine.putRadarTargetAttributes(worldId, entityId, attributes));
    }

    public boolean removeRadarTargetAttributes(String worldId, String entityId) {
        return submit(engine -> engine.removeRadarTargetAttributes(worldId, entityId));
    }

    public boolean putRadarJammerSource(String worldId, RadarJammerSource source) {
        return submit(engine -> engine.putRadarJammerSource(worldId, source));
    }

    public boolean removeRadarJammerSource(String worldId, String sourceId) {
        return submit(engine -> engine.removeRadarJammerSource(worldId, sourceId));
    }

    public boolean putIrDecoySource(String worldId, IrDecoySource source) {
        return submit(engine -> engine.putIrDecoySource(worldId, source));
    }

    public boolean putIrDecoySource(String worldId, IrDecoySource source, long nowNanos) {
        return submit(engine -> engine.putIrDecoySource(worldId, source, nowNanos));
    }

    public boolean removeIrDecoySource(String worldId, String sourceId) {
        return submit(engine -> engine.removeIrDecoySource(worldId, sourceId));
    }

    public OcclusionBatchResult queryOcclusionBatch(String worldId, OcclusionBatchInput input) {
        return engine.queryOcclusionBatch(worldId, input);
    }

    /**
     * Single-segment propagation query with transparent terrain backfill: on a full miss the
     * chunks traversed by the segment are checked for persisted data, backfilled into memory
     * and the query retried once. Steady state is zero-cost (backfilled chunks stay resident;
     * confirmed void chunks sit in a bounded negative cache). Disable with
     * {@code -Dsimlib.lod.terrainBackfill=false}.
     */
    public PropagationHit tracePropagation(String worldId, PropagationRay ray) {
        PropagationHit hit = engine.tracePropagation(worldId, ray);
        if (!hit.blocked() && engine.terrainPages(worldId)==null && TERRAIN_BACKFILL_ENABLED
                && backfillPersistedTerrainAlongSegment(worldId, ray.origin(), ray.target()) > 0) {
            hit = engine.tracePropagation(worldId, ray);
        }
        return hit;
    }

    /** Surface variant of {@link #tracePropagation(String, PropagationRay)} with the same
     *  miss-triggered transparent terrain backfill. */
    public PropagationSurfaceHit tracePropagationSurface(String worldId, PropagationRay ray) {
        PropagationSurfaceHit hit = engine.tracePropagationSurface(worldId, ray);
        if (!hit.blocked() && engine.terrainPages(worldId)==null && TERRAIN_BACKFILL_ENABLED
                && backfillPersistedTerrainAlongSegment(worldId, ray.origin(), ray.target()) > 0) {
            hit = engine.tracePropagationSurface(worldId, ray);
        }
        return hit;
    }

    /**
     * Explicit query-side terrain backfill (see {@link LodWorld#backfillPersistedTerrainAlongSegment}).
     * Loads persisted chunks traversed by the segment into memory; returns chunks backfilled.
     * Safe to call from any thread; never overwrites live in-memory data.
     */
    public int backfillPersistedTerrainAlongSegment(
            String worldId,
            com.verr1.simlib.core.math.Vec3d origin,
            com.verr1.simlib.core.math.Vec3d target
    ) {
        return engine.backfillPersistedTerrainAlongSegment(worldId, origin, target);
    }

    /** Whether the chunk was confirmed by a live game snapshot/edit (vs disk backfill). */
    public boolean terrainChunkLiveSnapshotted(String worldId, int chunkX, int chunkZ) {
        return engine.terrainChunkLiveSnapshotted(worldId, chunkX, chunkZ);
    }

    /** 同步最近邻动态实体查询（见 {@link LodWorld#nearestDynamicEntity}）；供孪生独立近炸引信类用途。 */
    public LodWorld.NeighborHit nearestDynamicEntity(
            String worldId,
            com.verr1.simlib.core.math.Vec3d position,
            double maxRange,
            java.util.Set<String> excludeEntityIds
    ) {
        return engine.nearestDynamicEntity(worldId, position, maxRange, excludeEntityIds);
    }

    public java.util.List<PropagationSurfaceHit> querySurfaceBatch(
            String worldId,
            java.util.List<PropagationRay> rays
    ) {
        return engine.querySurfaceBatch(worldId, rays);
    }

    public PropagationPathResult traceSignalPath(
            String worldId,
            PropagationRay ray,
            SensorBand band,
            int maxTransmissionLayers
    ) {
        return engine.traceSignalPath(worldId, ray, band, maxTransmissionLayers);
    }

    public IrSeekerFrameResult queryIrSeekerFrame(String worldId, IrSeekerFrameQuery query) {
        return engine.queryIrSeekerFrame(worldId, query);
    }

    public java.util.List<IrSeekerFrameResult> queryIrSeekerFrames(String worldId, java.util.List<IrSeekerFrameQuery> queries) {
        return engine.queryIrSeekerFrames(worldId, queries);
    }

    public RadarQueryResult queryRadar(String worldId, RadarQuery query) {
        return engine.queryRadar(worldId, query);
    }

    public java.util.List<RadarQueryResult> queryRadars(String worldId, java.util.List<RadarQuery> queries) {
        return engine.queryRadars(worldId, queries);
    }

    public SensorFrameBatchResult querySensorFrame(
            String worldId,
            java.util.List<RadarQuery> radarQueries,
            java.util.List<IrSeekerFrameQuery> infraredQueries
    ) {
        return engine.querySensorFrame(worldId, radarQueries, infraredQueries);
    }

    public void recordIrOutputDelivery(
            String worldId,
            String seekerId,
            long captureNanos,
            long deliveredNanos
    ) {
        engine.recordIrOutputDelivery(worldId, seekerId, captureNanos, deliveredNanos);
    }

    public void recordRadarOutputDelivery(
            String worldId,
            String radarId,
            long captureNanos,
            long deliveredNanos
    ) {
        engine.recordRadarOutputDelivery(worldId, radarId, captureNanos, deliveredNanos);
    }

    public Optional<RadarTargetState> predictRadarTargetForDelivery(
            String worldId,
            String radarId,
            String targetId,
            long deliveredNanos
    ) {
        return engine.predictRadarTargetForDelivery(
                worldId, radarId, targetId, deliveredNanos
        );
    }

    public RadarScanResult scanRadar(String worldId, RadarScanRequest request) {
        return engine.scanRadar(worldId, request);
    }

    public Optional<RadarTargetState> radarTargetState(String worldId, String targetId) {
        return engine.radarTargetState(worldId, targetId);
    }

    public RadarTargetMemory radarTargetMemory(String worldId) {
        return engine.radarTargetMemory(worldId);
    }

    public com.verr1.simlib.core.radar.RadarDataLink radarDataLink(String worldId) {
        return engine.radarDataLink(worldId);
    }

    public Optional<com.verr1.simlib.core.radar.DataLinkMessage> radarDataLinkLatest(
            String worldId,
            String targetId,
            long nowNanos
    ) {
        return engine.radarDataLinkLatest(worldId, targetId, nowNanos);
    }

    public int pruneRadarDataLink(String worldId, long nowNanos) {
        return engine.pruneRadarDataLink(worldId, nowNanos);
    }

    public SearchRadarFrame updateSearchRadar(String worldId, SearchRadarRequest request) {
        return engine.updateSearchRadar(worldId, request);
    }

    public FireControlRadarResult updateFireControlRadar(
            String worldId,
            FireControlRadarRequest request
    ) {
        return engine.updateFireControlRadar(worldId, request);
    }

    public ActiveRadarSeekerResult updateActiveRadarSeeker(
            String worldId,
            ActiveRadarSeekerRequest request
    ) {
        return engine.updateActiveRadarSeeker(worldId, request);
    }

    public com.verr1.simlib.core.radar.SemiActiveRadarSeekerResult updateSemiActiveRadarSeeker(
            String worldId,
            com.verr1.simlib.core.radar.SemiActiveRadarSeekerRequest request
    ) {
        return engine.updateSemiActiveRadarSeeker(worldId, request);
    }

    public com.verr1.simlib.core.radar.PassiveRadarSeekerResult updatePassiveRadarSeeker(
            String worldId,
            com.verr1.simlib.core.radar.PassiveRadarSeekerRequest request
    ) {
        return engine.updatePassiveRadarSeeker(worldId, request);
    }

    public boolean clearGameplayRadar(String worldId, String radarId) {
        return submit(engine -> engine.clearGameplayRadar(worldId, radarId));
    }

    public boolean clearSeekerState(String worldId, String seekerId) {
        return submit(engine -> engine.clearSeekerState(worldId, seekerId));
    }

    public RadarLaunchResult launchRadarWeapon(String worldId, RadarLaunchRequest request) {
        return engine.launchRadarWeapon(worldId, request);
    }

    public RadarWeaponStatus updateRadarWeapon(
            String worldId,
            RadarWeaponGuidanceUpdate update
    ) {
        return engine.updateRadarWeapon(worldId, update);
    }

    public RadarWeaponStatus finishRadarWeapon(
            String worldId,
            String weaponId,
            RadarWeaponState outcome
    ) {
        return engine.finishRadarWeapon(worldId, weaponId, outcome);
    }

    public java.util.List<RadarWeaponStatus> radarWeaponStatuses(String worldId) {
        return engine.radarWeaponStatuses(worldId);
    }

    public int pruneRadarWeapons(String worldId, long nowNanos) {
        return engine.pruneRadarWeapons(worldId, nowNanos);
    }

    public int pruneRadarTargetMemory(String worldId, long nowNanos) {
        return engine.pruneRadarTargetMemory(worldId, nowNanos);
    }

    public int pruneExpiredDecoys(String worldId, long nowNanos) {
        return engine.pruneExpiredDecoys(worldId, nowNanos);
    }

    public RadarRwrSensor radarRwrSensor(String worldId) {
        return engine.radarRwrSensor(worldId);
    }

    /** Per-world event bus. */
    public com.verr1.simlib.core.event.SimlibEventBus eventBus(String worldId) {
        return engine.eventBus(worldId);
    }

    /** Per-world cancellable hook registry (caller-thread dispatch). */
    public com.verr1.simlib.core.event.SimlibHooks hooks(String worldId) {
        return engine.hooks(worldId);
    }

    /**
     * Drains every world's queued events into {@code sink}. Platform layers call this once
     * per tick on the game main thread and dispatch to their listener registries; core
     * never invokes downstream listeners itself.
     *
     * @return total delivered events across all worlds
     */
    public int drainAllEvents(java.util.function.Consumer<com.verr1.simlib.core.event.SimlibEvent> sink) {
        return engine.drainAllEvents(sink);
    }

    /** Installs a custom IFF policy for one world. */
    public void setIffPolicy(String worldId, com.verr1.simlib.core.radar.IffPolicy policy) {
        engine.setIffPolicy(worldId, policy);
    }

    /** Current IFF policy of one world. */
    public com.verr1.simlib.core.radar.IffPolicy iffPolicy(String worldId) {
        return engine.iffPolicy(worldId);
    }

    public void recordRadarEmission(String worldId, RadarEmission emission) {
        engine.recordRadarEmission(worldId, emission);
    }

    public java.util.List<RadarEmission> radarEmissions(String worldId) {
        return engine.radarEmissions(worldId);
    }

    /**
     * Recomputes one receiver's RWR threat list from the world's live emissions. Called from the
     * platform tick with the receiver pose; {@code ownRadarIds} suppresses self-warnings.
     */
    public java.util.List<RadarRwrWarning> updateRadarWarnings(
            String worldId,
            String receiverId,
            com.verr1.simlib.core.math.Vec3d receiverPosition,
            com.verr1.simlib.core.math.Vec3d forward,
            com.verr1.simlib.core.math.Vec3d up,
            java.util.Set<String> ownRadarIds,
            long timestampNanos
    ) {
        return engine.updateRadarWarnings(
                worldId, receiverId, receiverPosition, forward, up, ownRadarIds, timestampNanos
        );
    }

    public java.util.List<RadarRwrWarning> radarWarnings(String worldId, String receiverId) {
        return engine.radarWarnings(worldId, receiverId);
    }

    /**
     * Marks one block or air cell on a body as an RWR receiver antenna. Mutations go through the
     * engine queue so they stay ordered with the dynamic-body updates that move the host hull.
     */
    public boolean putRadarRwrReceiverMarker(String worldId, RadarRwrReceiverMarker marker) {
        return submit(engine -> engine.putRadarRwrReceiverMarker(worldId, marker));
    }

    public boolean removeRadarRwrReceiverMarker(String worldId, String receiverId) {
        return submit(engine -> engine.removeRadarRwrReceiverMarker(worldId, receiverId));
    }

    public java.util.List<RadarRwrReceiverMarker> radarRwrReceiverMarkers(String worldId) {
        return engine.radarRwrReceiverMarkers(worldId);
    }

    public java.util.List<RadarRwrReceiver> radarRwrReceivers(String worldId) {
        return engine.radarRwrReceivers(worldId);
    }

    public RadarRwrReceiver radarRwrReceiver(String worldId, String receiverId) {
        return engine.radarRwrReceiver(worldId, receiverId);
    }

    /**
     * Runs the marked-block RWR chain for one antenna: beam hit, line of sight, IFF, received
     * power, then band coverage. Returns every evaluation, alerted or rejected.
     */
    public java.util.List<RadarRwrAlert> updateRadarRwrAlerts(
            String worldId, String receiverId, long timestampNanos
    ) {
        return engine.updateRadarRwrAlerts(worldId, receiverId, timestampNanos);
    }

    public java.util.List<RadarRwrAlert> updateRadarRwrAlerts(String worldId, long timestampNanos) {
        return engine.updateRadarRwrAlerts(worldId, timestampNanos);
    }

    public java.util.List<RadarRwrAlert> radarRwrAlerts(String worldId, String receiverId) {
        return engine.radarRwrAlerts(worldId, receiverId);
    }

    public SeekerSearchResult searchSeeker(String worldId, SeekerQuery query) {
        return engine.searchSeeker(worldId, query);
    }

    public boolean putPlayerMarker(String worldId, LodPlayerMarker player) {
        return submit(engine -> engine.world(worldId).putPlayerMarker(player));
    }

    public boolean removePlayerMarker(String worldId, String playerId) {
        return submit(engine -> engine.world(worldId).removePlayerMarker(playerId));
    }

    public boolean replacePlayerMarkers(String worldId, Collection<LodPlayerMarker> players) {
        return submit(engine -> engine.world(worldId).replacePlayerMarkers(players));
    }

    public boolean hasTerrainChunk(String worldId, int chunkX, int chunkZ) {
        return engine.hasTerrainChunk(worldId, chunkX, chunkZ);
    }

    public boolean terrainChunkLoaded(String worldId, int chunkX, int chunkZ) {
        return engine.terrainChunkLoaded(worldId, chunkX, chunkZ);
    }

    public boolean terrainChunkDataExists(String worldId, int chunkX, int chunkZ) {
        return engine.terrainChunkDataExists(worldId, chunkX, chunkZ);
    }

    public boolean loadTerrainChunk(String worldId, int chunkX, int chunkZ) {
        return submit(engine -> engine.loadTerrainChunk(worldId, chunkX, chunkZ));
    }

    public boolean putTerrainChunk(String worldId, LodTerrainChunk chunk) {
        return submit(engine -> engine.putTerrainChunk(worldId, chunk));
    }

    public boolean putTerrainChunkSnapshot(LodTerrainSnapshot.Chunk snapshot) {
        return submit(engine -> engine.putTerrainChunkSnapshot(snapshot));
    }

    public boolean bakeTerrainChunkFromRegion(String worldId, Path regionDirectory, int chunkX, int chunkZ) {
        return submit(engine -> engine.bakeTerrainChunkFromRegion(worldId, regionDirectory, chunkX, chunkZ));
    }

    public boolean bakeTerrainChunksFromRegionDirectory(String worldId, Path regionDirectory, int maxChunks) {
        return submit(engine -> engine.bakeTerrainChunksFromRegionDirectory(worldId, regionDirectory, maxChunks));
    }

    public int loadCachedTerrainChunks(String worldId) {
        return engine.loadCachedTerrainChunks(worldId);
    }

    public int loadCachedTerrainChunksInRadius(String worldId, int chunkRadius) {
        return engine.loadCachedTerrainChunksInRadius(worldId, chunkRadius);
    }

    public int loadCachedTerrainChunksInBlockRadius(String worldId, int blockRadius) {
        return engine.loadCachedTerrainChunksInBlockRadius(worldId, blockRadius);
    }

    public boolean loadCachedTerrainChunksAsync(String worldId) {
        return submit(engine -> engine.loadCachedTerrainChunks(worldId));
    }

    public boolean putTerrainCell(String worldId, LodTerrainCell cell) {
        return submit(engine -> engine.putTerrainCell(worldId, cell));
    }

    /**
     * Evicts one world's in-memory terrain chunk working set while keeping the query
     * height field intact (see {@link LodWorld#compactTerrainMemory}). The eviction runs
     * on the worker queue (write-path thread contract, serialized with queued terrain
     * writes); this call blocks until it completes (bounded) and returns the result, or
     * {@code null} when the queue rejected the command.
     */
    public LodWorld.TerrainCompactResult compactTerrainMemory(String worldId) {
        java.util.concurrent.CompletableFuture<LodWorld.TerrainCompactResult> future =
                new java.util.concurrent.CompletableFuture<>();
        boolean accepted = submit(engine -> future.complete(engine.compactTerrainMemory(worldId)));
        if (!accepted) {
            return null;
        }
        try {
            return future.get(120, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException error) {
            throw new IllegalStateException("terrain compact failed", error.getCause());
        } catch (java.util.concurrent.TimeoutException timeout) {
            throw new IllegalStateException("terrain compact timed out", timeout);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("terrain compact interrupted", interrupted);
        }
    }

    public boolean putTerrainCellSnapshot(LodTerrainSnapshot.Cell snapshot) {
        return submit(engine -> engine.putTerrainCellSnapshot(snapshot));
    }

    public boolean clearWorld(String worldId) {
        return submit(engine -> {
            engine.world(worldId).clear();
            engine.clearGuidedEntityTrails(worldId);
        });
    }

    public boolean clearDynamic(String worldId) {
        return submit(engine -> {
            engine.world(worldId).clearDynamic();
            engine.clearGuidedEntityTrails(worldId);
        });
    }

    public RenderedLodWorldSnapshot renderSnapshot(String worldId, int faceResolution) {
        return engine.renderSnapshot(worldId, faceResolution);
    }

    public RenderedLodWorldSnapshot renderSnapshot(String worldId, int faceResolution, boolean includeTerrain) {
        return engine.renderSnapshot(worldId, faceResolution, includeTerrain);
    }

    public LodTerrainSnapshot.Page terrainCellsPage(String worldId, double x, double z, double radius, int maxCells) {
        return engine.terrainCellsPage(worldId, x, z, radius, maxCells);
    }

    public LodTerrainSnapshot.ChunkInfoPage terrainChunkInfoPage(String worldId, double x, double z, double radius, int maxChunks) {
        return engine.terrainChunkInfoPage(worldId, x, z, radius, maxChunks);
    }

    public LodTerrainSnapshot.ChunkInfoPage terrainChunkInfoPageIncludingStored(String worldId, double x, double z, double radius, int maxChunks) {
        return engine.terrainChunkInfoPageIncludingStored(worldId, x, z, radius, maxChunks);
    }

    public Optional<LodTerrainChunk> terrainChunk(String worldId, int chunkX, int chunkZ) {
        return engine.terrainChunk(worldId, chunkX, chunkZ);
    }

    public Optional<LodTerrainChunk> terrainChunk(String worldId, int chunkX, int chunkZ, boolean full) {
        return engine.terrainChunk(worldId, chunkX, chunkZ, full);
    }

    public java.util.List<LodTerrainChunk> terrainChunks(
            String worldId,
            java.util.List<LodTerrainSnapshot.ChunkInfo> requested
    ) {
        return engine.terrainChunks(worldId, requested);
    }

    public long worldVersion(String worldId) {
        return engine.worldVersion(worldId);
    }

    public long terrainVersion(String worldId) {
        return engine.terrainVersion(worldId);
    }

    /** Entity static-content version (shape/bounds/faces/texture/set), not poses. */
    public long entityStaticVersion(String worldId) {
        return engine.entityStaticVersion(worldId);
    }

    public long sensorNoiseSeed(String worldId) {
        return engine.sensorNoiseSeed(worldId);
    }

    public double terrainTopY(String worldId, double worldX, double worldZ, double searchRadius) {
        return engine.terrainTopY(worldId, worldX, worldZ, searchRadius);
    }

    public long awaitWorldVersion(String worldId, long sinceVersion, long timeoutMillis) {
        return engine.awaitWorldVersion(worldId, sinceVersion, timeoutMillis);
    }

    public Stats stats() {
        Thread currentWorker = worker;
        return new Stats(
                priorityUpdateQueue.size() + updateQueue.size(),
                priorityUpdateQueue.size(),
                acceptedUpdates.get(),
                processedUpdates.get(),
                droppedUpdates.get(),
                failedUpdates.get(),
                ticks.get(),
                running.get(),
                currentWorker != null && currentWorker.isAlive(),
                lastFailure,
                lastFailureNanos,
                workerRestarts.get(),
                engine.stats()
        );
    }

    private void runLoop() {
        while (running.get()) {
            long started = System.nanoTime();
            try {
                synchronized (dispatch) { drainOnce(); }
            } catch (Throwable error) {
                failedUpdates.incrementAndGet();
                recordFailure(error);
            }
            ticks.incrementAndGet();
            long elapsed = System.nanoTime() - started;
            long sleep = tickNanos - elapsed;
            if (sleep > 0L) {
                LockSupport.parkNanos(sleep);
            }
        }
    }

    private void drainOnce() {
        int processedThisTick = 0;
        Consumer<LodWorldEngine> command;
        while (processedThisTick < maxUpdatesPerTick && (command = pollNextCommand()) != null) {
            try {
                command.accept(engine);
                processedUpdates.incrementAndGet();
            } catch (Throwable error) {
                failedUpdates.incrementAndGet();
                recordFailure(error);
            }
            processedThisTick++;
        }
    }

    private void recordFailure(Throwable error) {
        String message = error.getClass().getSimpleName()
                + (error.getMessage() == null ? "" : ": " + error.getMessage());
        lastFailure = message;
        lastFailureNanos = System.nanoTime();
    }

    private Consumer<LodWorldEngine> pollNextCommand() {
        Consumer<LodWorldEngine> command = priorityUpdateQueue.poll();
        return command != null ? command : updateQueue.poll();
    }

    @Override
    public void close() {
        endSession();
        stop();
    }

    public record Stats(
            int queuedUpdates,
            int priorityQueuedUpdates,
            long acceptedUpdates,
            long processedUpdates,
            long droppedUpdates,
            long failedUpdates,
            long ticks,
            boolean running,
            boolean workerAlive,
            String lastFailure,
            long lastFailureNanos,
            long workerRestarts,
            LodWorldEngine.Stats engineStats
    ) {
        public String formatDebugLine() {
            return "simlib lod server: running=%s workerAlive=%s restarts=%d queue=%d priorityQueue=%d accepted=%d processed=%d dropped=%d failed=%d lastFailure=%s ticks=%d %s"
                    .formatted(
                            running,
                            workerAlive,
                            workerRestarts,
                            queuedUpdates,
                            priorityQueuedUpdates,
                            acceptedUpdates,
                            processedUpdates,
                            droppedUpdates,
                            failedUpdates,
                            lastFailure.isEmpty() ? "-" : lastFailure,
                            ticks,
                            engineStats.formatDebugLine()
                    );
        }
    }
}
