package com.verr1.simlib.core.world;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.body.PhysicalEntityBlockPatchInput;
import com.verr1.simlib.core.body.BodyBlockGrid;
import com.verr1.simlib.core.infrared.IrDecoySource;
import com.verr1.simlib.core.infrared.IrFrameTiming;
import com.verr1.simlib.core.infrared.IrLatencyCompensation;
import com.verr1.simlib.core.infrared.IrProbeCloudCache;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameQueryEngine;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.OmniThermalSource;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerResultCache;
import com.verr1.simlib.core.infrared.SeekerSearch;
import com.verr1.simlib.core.infrared.SeekerSearchResult;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.propagation.DynamicOcclusionIndex;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.propagation.OcclusionBatchResult;
import com.verr1.simlib.core.propagation.OcclusionRayResult;
import com.verr1.simlib.core.propagation.PropagationBatchResult;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationHit;
import com.verr1.simlib.core.propagation.PropagationPathResult;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.radar.RadarDecoySource;
import com.verr1.simlib.core.radar.RadarJammerSource;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryEngine;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarScanRequest;
import com.verr1.simlib.core.radar.RadarScanResult;
import com.verr1.simlib.core.radar.RadarScanScheduler;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetIndex;
import com.verr1.simlib.core.radar.RadarTrack;
import com.verr1.simlib.core.radar.RadarTargetMemory;
import com.verr1.simlib.core.radar.RadarLaunchRequest;
import com.verr1.simlib.core.radar.RadarLaunchResult;
import com.verr1.simlib.core.radar.RadarLatencyCompensation;
import com.verr1.simlib.core.radar.RadarEmission;
import com.verr1.simlib.core.radar.RadarBeamPointing;
import com.verr1.simlib.core.radar.RadarRwrAlert;
import com.verr1.simlib.core.radar.RadarRwrFootprint;
import com.verr1.simlib.core.radar.RadarRwrReceiver;
import com.verr1.simlib.core.radar.RadarRwrReceiverMarker;
import com.verr1.simlib.core.radar.RadarRwrSensor;
import com.verr1.simlib.core.radar.RadarRwrWarning;
import com.verr1.simlib.core.radar.RadarWeaponChain;
import com.verr1.simlib.core.radar.RadarWeaponGuidanceUpdate;
import com.verr1.simlib.core.radar.RadarWeaponState;
import com.verr1.simlib.core.radar.RadarWeaponStatus;
import com.verr1.simlib.core.radar.RadarVisibilityCache;
import com.verr1.simlib.core.radar.DataLinkMessage;
import com.verr1.simlib.core.radar.RadarDataLink;
import com.verr1.simlib.core.radar.ActiveRadarSeekerController;
import com.verr1.simlib.core.radar.ActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.ActiveRadarSeekerResult;
import com.verr1.simlib.core.radar.PassiveRadarSeekerController;
import com.verr1.simlib.core.radar.PassiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.PassiveRadarSeekerResult;
import com.verr1.simlib.core.radar.PassiveSensorAccess;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerController;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerResult;
import com.verr1.simlib.core.radar.FireControlRadarController;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.RadarTargetState;
import com.verr1.simlib.core.radar.SearchRadarController;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.radar.IffPolicy;
import com.verr1.simlib.core.radar.FactionIffPolicy;
import com.verr1.simlib.core.event.SimlibEventBus;
import com.verr1.simlib.core.event.SimlibHooks;
import com.verr1.simlib.core.event.RadarLaunchHook;
import com.verr1.simlib.core.event.RadarLockEvent;
import com.verr1.simlib.core.event.RadarLockHook;
import com.verr1.simlib.core.event.RwrAlertEvent;
import com.verr1.simlib.core.event.WeaponResolveEvent;
import com.verr1.simlib.core.event.WeaponResolveHook;
import com.verr1.simlib.core.sensor.SensorBand;
import com.verr1.simlib.core.sensor.SensorFrameBatchResult;
import com.verr1.simlib.core.sensor.SensorFrameTiming;
import com.verr1.simlib.core.sensor.SensorLatencyTracker;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.ExposedGridFaceKey;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * State of one LOD world: terrain, physical entities, thermal/radar sources, gameplay
 * controllers, versioned caches and the per-world event bus.
 *
 * <p><b>Threading contract.</b> State <i>mutations</i> (put/remove/update methods) are
 * multi-step sequences over concurrent containers plus version counters; their atomicity
 * and ordering come from being executed serially on the {@link LodWorldServer} worker
 * thread. Concurrent platforms (Minecraft, multi-threaded drivers) must therefore submit
 * every write through {@code LodWorldServer} queue entries and must not call mutation
 * methods directly from game/HTTP threads — doing so interleaves with queued writes and
 * can tear compound state (e.g. bounds updated before faces arrive). <i>Queries</i> are
 * the opposite: they read version-consistent immutable snapshots and are safe to call
 * from any thread at any time. Single-threaded drivers that own the whole loop (tests,
 * offline tools, the guidance tick thread) may call mutations directly, because no second
 * writer exists.</p>
 */
public final class LodWorld {
    private static final int SIGNAL_TEXTURE_RESOLUTION = 8;
    private static final double ANGULAR_VELOCITY_EPSILON = 1.0e-9;
    private static final double LINEAR_VELOCITY_EPSILON = 1.0e-9;
    /** Ops gate for cost-aware batch parallelization (A/B validation and rollback). */
    private static final boolean COST_AWARE_PARALLEL = Boolean.parseBoolean(
            System.getProperty("simlib.lod.costAwareParallel", "true"));
    /** Debug-only capture-phase timing (default off; -Dsimlib.capture.debugTiming=true). */
    private static final boolean CAPTURE_DEBUG_TIMING = Boolean.parseBoolean(
            System.getProperty("simlib.capture.debugTiming", "false"));
    /**
     * Upper bound for velocity extrapolation from the last sampled pose (default 250 ms,
     * same horizon as the trajectory-history prediction). A stopped or unloaded entity
     * stops receiving pose updates and must freeze at this horizon instead of running
     * away. Ops-tunable via {@code simlib.entity.maxExtrapolateMs}.
     */
    private static final long MAX_EXTRAPOLATE_NANOS = maxExtrapolateNanos();
    /**
     * Per-world test/simulation override of the extrapolation cap; negative means the
     * default ops cap. Zero pins every entity at its sampled pose so deterministic
     * simulations can assert exact sensor readings without wall-clock jitter.
     */
    private volatile long maxExtrapolateNanosOverride = -1L;

    private final String worldId;
    private final double cellSize;
    private final AtomicLong version = new AtomicLong();
    private final AtomicLong terrainVersion = new AtomicLong();
    private final AtomicLong dynamicVersion = new AtomicLong();
    private final AtomicLong radarVersion = new AtomicLong();
    // Bumped only when an entity's static content (shape/bounds/faces/texture) or the
    // entity set changes — never on pose-only updates. Debug clients use it to refetch
    // heavy static entity data once and stream lightweight pose updates otherwise.
    private final AtomicLong entityStaticVersion = new AtomicLong();
    private volatile long sensorNoiseSeed;
    private final ConcurrentMap<LodBlockPos, LodBlock> blocks = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, GlowingCollisionBox> glowingBoxes = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, PhysicalCubeEntity> physicalEntities = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, VolumetricThermalSource> volumetricThermalSources = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, OmniThermalSource> omniThermalSources = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, RadarSignature> radarSignatures = new ConcurrentHashMap<>();
    private final Set<String> radarSignatureProxyEntities = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<String, RadarDecoySource> radarDecoySources = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Long> radarDecoyWriteNanos = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, RadarJammerSource> radarJammers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, RadarTargetAttributes> radarTargetAttributes =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<String, IrDecoySource> irDecoySources = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Long> irDecoyWriteNanos = new ConcurrentHashMap<>();
    private final SensorMaterialRegistry sensorMaterials = new SensorMaterialRegistry();
    private final ConcurrentMap<String, PhysicalEntityShapeInput> physicalEntityShapes = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, PhysicalEntitySurfaceState> physicalEntitySurfaceStates = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Long> physicalEntityPoseNanos = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, AtomicLong> seekerTicks = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, LodPlayerMarker> playerMarkers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, LodTerrainChunk> terrainChunks = new ConcurrentHashMap<>();
    /**
     * Chunks confirmed by a live game snapshot or live cell edit (as opposed to disk backfill).
     * The platform terrain bridge uses this to decide whether a fresh LevelChunk snapshot is
     * still required; disk-backfilled chunks alone do not suppress live re-snapshotting.
     */
    private final Set<String> terrainLiveChunks = ConcurrentHashMap.newKeySet();
    /** Bounded negative cache: chunks with no persisted data, so void rays don't re-stat disk. */
    private final Set<Long> terrainDiskAbsenceCache = ConcurrentHashMap.newKeySet();
    private static final int MAX_TERRAIN_DISK_ABSENCE_ENTRIES = 65536;
    /** Upper bound of chunk cells visited by one backfill segment walk (≈65 km straight line). */
    private static final int MAX_BACKFILL_CHUNKS_PER_SEGMENT = 4096;
    /** Chunks per terrain region side (matches the .slor region file layout). */
    private static final int TERRAIN_REGION_CHUNKS = 32;
    /**
     * Region keys whose in-memory chunk coverage is a superset of the region file
     * (memory ⊇ disk). Height-field region rebuilds collect cells from memory only, so
     * rebuilding a region that is NOT resident here would replace the region's height
     * field with data for just the resident fraction of its chunks — every mutation path
     * therefore calls {@link #ensureRegionResident} before rebuilding. Cleared by
     * {@link #clear()} and {@link #compactTerrainMemory}.
     */
    private final Set<Long> terrainRegionsResident = ConcurrentHashMap.newKeySet();
    /** Serializes region-resident backfill (disk IO) across worker and query threads. */
    private final Object regionResidentLock = new Object();
    private volatile TerrainStore terrainPages;

    public TerrainStore terrainPages() { return terrainPages; }

    synchronized TerrainStore openPages(LodTerrainFileStore files, java.nio.file.Path source) {
        if (terrainPages == null) {
            terrainPages = new TerrainStore(worldId,files,this::pagesChanged);
            pagesChanged();
            terrainPages.start(source);
        } else terrainPages.startBaker(source);
        return terrainPages;
    }

    private void pagesChanged() {
        terrainOcclusionCache = null;
        markTerrainChanged();
    }

    private volatile FlatHeightField terrainHeightField = FlatHeightField.empty();
    private final ConcurrentMap<String, Long> terrainChunkChangeVersions = new ConcurrentHashMap<>();
    private final Runnable onChanged;
    private final SeekerResultCache seekerResultCache = new SeekerResultCache();
    private final RadarVisibilityCache radarVisibilityCache = new RadarVisibilityCache();
    private final RadarScanScheduler radarScanScheduler = new RadarScanScheduler();
    private final ConcurrentMap<String, SearchRadarController> searchRadarControllers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, FireControlRadarController> fireControlRadarControllers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, ActiveRadarSeekerController> activeRadarSeekerControllers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, SemiActiveRadarSeekerController> semiActiveRadarSeekerControllers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, PassiveRadarSeekerController> passiveRadarSeekerControllers = new ConcurrentHashMap<>();
    private final EntityTrajectoryHistory trajectoryHistory = new EntityTrajectoryHistory();
    /** Per-world static-item cache for dynamic occlusion index rebuilds (see ItemCache). */
    private final DynamicOcclusionIndex.ItemCache dynamicIndexItemCache =
            new DynamicOcclusionIndex.ItemCache();
    private final RadarTargetMemory radarTargetMemory = new RadarTargetMemory();
    private final RadarWeaponChain radarWeaponChain = new RadarWeaponChain(radarTargetMemory);
    private final RadarDataLink radarDataLink = new RadarDataLink();
    private final RadarRwrSensor radarRwrSensor = new RadarRwrSensor();
    /**
     * Emissions radiated by this world's radars. Every gameplay controller update records
     * where it pointed and how hard it transmitted, so any RWR receiver can be evaluated
     * against real emitters instead of an externally supplied list.
     */
    private final ConcurrentMap<String, RadarEmission> radarEmissions = new ConcurrentHashMap<>();
    private static final long RADAR_EMISSION_TTL_NANOS = 3_000_000_000L;

    /**
     * RWR antennas the platform layer marked on bodies. Stored in body-local coordinates so the
     * antenna follows its hull; {@link #radarRwrReceivers()} resolves them to world space with
     * the host body's current pose.
     */
    private final ConcurrentMap<String, RadarRwrReceiverMarker> radarRwrReceiverMarkers =
            new ConcurrentHashMap<>();
    private final SensorLatencyTracker sensorLatencyTracker = new SensorLatencyTracker();
    /**
     * Per-world event queue: domain transitions (lock/RWR alert/weapon settlement) are
     * captured here fire-and-forget; the platform layer drains it on the game main thread.
     */
    private final SimlibEventBus eventBus = new SimlibEventBus();
    /** Synchronous cancellable interception hooks (caller-thread dispatch). */
    private final SimlibHooks hooks = new SimlibHooks();
    /** Pluggable IFF; defaults to the fixed TargetFaction enum behavior. */
    private volatile IffPolicy iffPolicy = FactionIffPolicy.INSTANCE;
    /** radarId -> currently locked target id, for lock-transition edge events. */
    private final ConcurrentMap<String, String> fireControlLockTargets = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, String> activeSeekerLockTargets = new ConcurrentHashMap<>();
    /** receiverId -> emitter radar ids currently ALERTED, for RWR alert edge events. */
    private final ConcurrentMap<String, Set<String>> rwrAlertedEmitters = new ConcurrentHashMap<>();
    private volatile HybridTerrainCache terrainOcclusionCache;
    private volatile DynamicOcclusionCache dynamicOcclusionCache;
    private volatile SignalTargetCache signalTargetCache;
    private volatile RadarTargetCache radarTargetCache;
    private volatile PhysicalEntitySnapshotCache physicalEntitySnapshotCache;

    public LodWorld(String worldId, double cellSize, Runnable onChanged) {
        this.worldId = Objects.requireNonNull(worldId, "worldId");
        if (cellSize <= 0.0) {
            throw new IllegalArgumentException("cellSize must be positive");
        }
        this.cellSize = cellSize;
        this.sensorNoiseSeed = Integer.toUnsignedLong(worldId.hashCode());
        this.onChanged = Objects.requireNonNull(onChanged, "onChanged");
    }

    public String worldId() {
        return worldId;
    }

    public double cellSize() {
        return cellSize;
    }

    public long version() {
        return version.get();
    }

    public long terrainVersion() {
        return terrainVersion.get();
    }

    public long dynamicVersion() {
        return dynamicVersion.get();
    }

    /** Version of entity static content (shape/bounds/faces/texture/set), not poses. */
    public long entityStaticVersion() {
        return entityStaticVersion.get();
    }

    private void markEntityStaticChanged() {
        entityStaticVersion.incrementAndGet();
    }

    public long radarVersion() {
        return radarVersion.get();
    }

    public long sensorNoiseSeed() {
        return sensorNoiseSeed;
    }

    public void setSensorNoiseSeed(long nextSeed) {
        if (sensorNoiseSeed != nextSeed) {
            sensorNoiseSeed = nextSeed;
            version.incrementAndGet();
            onChanged.run();
        }
    }

    public void putBlock(LodBlockPos position, LodBlock block) {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(block, "block");
        if (block.isEmpty()) {
            blocks.remove(position);
        } else {
            blocks.put(position, block);
        }
        markDynamicChanged();
    }

    public void removeBlock(LodBlockPos position) {
        if (blocks.remove(position) != null) {
            markDynamicChanged();
        }
    }

    public void putGlowingBox(GlowingCollisionBox box) {
        glowingBoxes.put(box.entityId(), box);
        markDynamicChanged();
    }

    public void removeGlowingBox(String entityId) {
        if (glowingBoxes.remove(entityId) != null) {
            markDynamicChanged();
        }
    }

    public void putOmniThermalSource(OmniThermalSource source) {
        Objects.requireNonNull(source, "source");
        if (!source.equals(omniThermalSources.put(source.entityId(), source))) {
            markDynamicChanged();
        }
    }

    public void removeOmniThermalSource(String entityId) {
        if (omniThermalSources.remove(entityId) != null) {
            markDynamicChanged();
        }
    }

    public void putRadarSignature(String entityId, RadarSignature signature) {
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(signature, "signature");
        RadarSignature previous = radarSignatures.put(entityId, signature);
        if (!signature.equals(previous)) {
            PhysicalCubeEntity entity = physicalEntities.get(entityId);
            boolean existingProxy = radarSignatureProxyEntities.contains(entityId);
            if (entity != null
                    && (existingProxy || entity.texture().totalRadarCrossSection() <= 0.0)) {
                PhysicalCubeEntity base = existingProxy
                        ? SurfaceTextureMapper.withoutRadarProxy(entity)
                        : entity;
                physicalEntities.put(entityId, SurfaceTextureMapper.withRadarProxy(base, signature));
                radarSignatureProxyEntities.add(entityId);
                physicalEntitySnapshotCache = null;
            }
            markRadarChanged();
        }
    }

    public void removeRadarSignature(String entityId) {
        if (radarSignatures.remove(entityId) != null) {
            if (radarSignatureProxyEntities.remove(entityId)) {
                PhysicalCubeEntity entity = physicalEntities.get(entityId);
                if (entity != null) {
                    physicalEntities.put(
                            entityId, SurfaceTextureMapper.withoutRadarProxy(entity)
                    );
                    physicalEntitySnapshotCache = null;
                }
            }
            markRadarChanged();
        }
    }

    public void putRadarDecoySource(RadarDecoySource source) {
        putRadarDecoySource(source, System.nanoTime());
    }

    /** Records the write timestamp so {@link #pruneExpiredDecoys} can age the source. */
    public void putRadarDecoySource(RadarDecoySource source, long nowNanos) {
        Objects.requireNonNull(source, "source");
        if (!source.equals(radarDecoySources.put(source.sourceId(), source))) {
            radarDecoyWriteNanos.put(source.sourceId(), nowNanos);
            markDynamicChanged();
            markRadarChanged();
        }
    }

    public void removeRadarDecoySource(String sourceId) {
        if (radarDecoySources.remove(sourceId) != null) {
            radarDecoyWriteNanos.remove(sourceId);
            markDynamicChanged();
            markRadarChanged();
        }
    }

    public void putRadarTargetAttributes(String entityId, RadarTargetAttributes attributes) {
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(attributes, "attributes");
        if (!attributes.equals(radarTargetAttributes.put(entityId, attributes))) {
            markRadarChanged();
        }
    }

    public void removeRadarTargetAttributes(String entityId) {
        if (radarTargetAttributes.remove(entityId) != null) {
            markRadarChanged();
        }
    }

    /** Records one radar emission for RWR evaluation; stale entries expire automatically. */
    public void recordRadarEmission(RadarEmission emission) {
        Objects.requireNonNull(emission, "emission");
        radarEmissions.put(emission.radarId(), emission);
    }

    /**
     * Emissions newer than the emission TTL, ordered by radar id. Expiry is evaluated against
     * the caller's timestamp and the newest recorded emission rather than {@code nanoTime}, so
     * a world driven by a logical simulation clock ages emissions on that same clock.
     */
    public List<RadarEmission> radarEmissions(long referenceNanos) {
        long newest = referenceNanos;
        for (RadarEmission emission : radarEmissions.values()) {
            newest = Math.max(newest, emission.timestampNanos());
        }
        long horizon = newest;
        List<RadarEmission> active = new java.util.ArrayList<>(radarEmissions.size());
        radarEmissions.forEach((radarId, emission) -> {
            if (horizon - emission.timestampNanos() <= RADAR_EMISSION_TTL_NANOS) {
                active.add(emission);
            } else {
                radarEmissions.remove(radarId, emission);
            }
        });
        active.sort(java.util.Comparator.comparing(RadarEmission::radarId));
        return List.copyOf(active);
    }

    /** Emissions aged against the newest recorded emission only. */
    public List<RadarEmission> radarEmissions() {
        return radarEmissions(Long.MIN_VALUE);
    }

    /**
     * Recomputes one receiver's RWR threat list from the world's live emissions. The receiver's
     * own radar ids are excluded so a platform never warns about itself.
     */
    public List<RadarRwrWarning> updateRadarWarnings(
            String receiverId,
            Vec3d receiverPosition,
            Vec3d forward,
            Vec3d up,
            java.util.Set<String> ownRadarIds,
            long timestampNanos
    ) {
        Objects.requireNonNull(receiverId, "receiverId");
        Objects.requireNonNull(receiverPosition, "receiverPosition");
        return radarRwrSensor.update(
                receiverId, radarEmissions(timestampNanos), receiverPosition, forward, up,
                ownRadarIds, timestampNanos
        );
    }

    /**
     * Marks one block or air cell on a body as an RWR receiver antenna. The platform layer only
     * reports neutral facts (host entity, local cell position, own faction, band); the world
     * keeps the marker in body-local space so it follows the hull, and the RWR chain decides
     * whether an emission actually alerts it.
     */
    public void putRadarRwrReceiverMarker(RadarRwrReceiverMarker marker) {
        Objects.requireNonNull(marker, "marker");
        radarRwrReceiverMarkers.put(marker.receiverId(), marker);
    }

    public void removeRadarRwrReceiverMarker(String receiverId) {
        if (receiverId != null) {
            radarRwrReceiverMarkers.remove(receiverId);
        }
    }

    /** Every marked antenna, active or not, ordered by receiver id. */
    public List<RadarRwrReceiverMarker> radarRwrReceiverMarkers() {
        List<RadarRwrReceiverMarker> markers =
                new java.util.ArrayList<>(radarRwrReceiverMarkers.values());
        markers.sort(java.util.Comparator.comparing(RadarRwrReceiverMarker::receiverId));
        return List.copyOf(markers);
    }

    /**
     * Active antennas resolved into world coordinates with their host body's current pose. A
     * marker whose host body is gone is skipped, so a destroyed ship stops receiving.
     */
    public List<RadarRwrReceiver> radarRwrReceivers() {
        if (radarRwrReceiverMarkers.isEmpty()) {
            return List.of();
        }
        long now = System.nanoTime();
        List<RadarRwrReceiver> resolved =
                new java.util.ArrayList<>(radarRwrReceiverMarkers.size());
        for (RadarRwrReceiverMarker marker : radarRwrReceiverMarkers.values()) {
            RadarRwrReceiver receiver = resolveRadarRwrReceiver(marker, now);
            if (receiver != null) {
                resolved.add(receiver);
            }
        }
        resolved.sort(java.util.Comparator.comparing(RadarRwrReceiver::receiverId));
        return List.copyOf(resolved);
    }

    /** One resolved antenna, or {@code null} when it is inactive or its host body is gone. */
    public RadarRwrReceiver radarRwrReceiver(String receiverId) {
        RadarRwrReceiverMarker marker = receiverId == null
                ? null : radarRwrReceiverMarkers.get(receiverId);
        return marker == null ? null : resolveRadarRwrReceiver(marker, System.nanoTime());
    }

    private RadarRwrReceiver resolveRadarRwrReceiver(RadarRwrReceiverMarker marker, long nowNanos) {
        if (!marker.active()) {
            return null;
        }
        if (marker.worldAnchored()) {
            return new RadarRwrReceiver(
                    marker.receiverId(), null, marker.localPosition(),
                    marker.localForward(), marker.localUp(),
                    marker.sensitivityPower(),
                    marker.minimumWavelength(), marker.maximumWavelength(),
                    marker.ownFaction()
            );
        }
        PhysicalCubeEntity host = physicalEntities.get(marker.hostEntityId());
        if (host == null) {
            return null;
        }
        PhysicalCubeEntity effective = effectivePhysicalEntity(host, nowNanos);
        Matrix3d rotation = effective.transform().rotationMatrix();
        Vec3d center = effective.bounds().center();
        Vec3d relative = new Vec3d(
                marker.localPosition().x() - center.x(),
                marker.localPosition().y() - center.y(),
                marker.localPosition().z() - center.z()
        );
        Vec3d world = addVectors(effective.transform().position(), rotate(rotation, relative));
        return new RadarRwrReceiver(
                marker.receiverId(),
                marker.hostEntityId(),
                world,
                rotate(rotation, marker.localForward()),
                rotate(rotation, marker.localUp()),
                marker.sensitivityPower(),
                marker.minimumWavelength(), marker.maximumWavelength(),
                marker.ownFaction()
        );
    }

    /**
     * Runs the marked-block RWR chain for one antenna: the emission must sweep across the
     * antenna, reach it through the world geometry, then pass IFF, power and band gates.
     */
    public List<RadarRwrAlert> updateRadarRwrAlerts(String receiverId, long timestampNanos) {
        RadarRwrReceiver receiver = radarRwrReceiver(receiverId);
        if (receiver == null) {
            // Antenna gone: every previously alerting emitter clears at once.
            emitRwrTransitions(receiverId, List.of(), timestampNanos);
            return List.of();
        }
        List<RadarRwrAlert> alerts = radarRwrSensor.evaluate(
                receiver, radarEmissions(timestampNanos),
                this::emissionReachesReceiver, timestampNanos
        );
        emitRwrTransitions(receiverId, alerts, timestampNanos);
        return alerts;
    }

    /** Runs the marked-block RWR chain for every active antenna in this world. */
    public List<RadarRwrAlert> updateRadarRwrAlerts(long timestampNanos) {
        List<RadarRwrReceiver> receivers = radarRwrReceivers();
        if (receivers.isEmpty()) {
            return List.of();
        }
        List<RadarEmission> emissions = radarEmissions(timestampNanos);
        List<RadarRwrAlert> all = new java.util.ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (RadarRwrReceiver receiver : receivers) {
            List<RadarRwrAlert> alerts = radarRwrSensor.evaluate(
                    receiver, emissions, this::emissionReachesReceiver, timestampNanos
            );
            emitRwrTransitions(receiver.receiverId(), alerts, timestampNanos);
            seen.add(receiver.receiverId());
            all.addAll(alerts);
        }
        // Receivers that vanished since the last sweep clear their pending alerts.
        rwrAlertedEmitters.keySet().removeIf(receiverId -> {
            if (seen.contains(receiverId)) {
                return false;
            }
            emitRwrTransitions(receiverId, List.of(), timestampNanos);
            return true;
        });
        return List.copyOf(all);
    }

    /**
     * Diffs the ALERTED emitter set of one receiver against the previous evaluation and
     * emits RAISED/CLEARED edge events. Sustained illumination re-evaluates silently.
     */
    private void emitRwrTransitions(
            String receiverId,
            List<RadarRwrAlert> alerts,
            long timestampNanos
    ) {
        Set<String> nowAlerted = new HashSet<>();
        for (RadarRwrAlert alert : alerts) {
            if (alert.alerted()) {
                nowAlerted.add(alert.radarId());
            }
        }
        Set<String> previous = rwrAlertedEmitters.get(receiverId);
        Set<String> before = previous == null ? Set.of() : previous;
        for (RadarRwrAlert alert : alerts) {
            if (alert.alerted() && !before.contains(alert.radarId())) {
                eventBus.emit(new RwrAlertEvent(
                        worldId, timestampNanos, receiverId, alert.hostEntityId(),
                        alert.radarId(), RwrAlertEvent.Phase.RAISED, alert
                ));
            }
        }
        for (String emitterId : before) {
            if (!nowAlerted.contains(emitterId)) {
                eventBus.emit(new RwrAlertEvent(
                        worldId, timestampNanos, receiverId, null,
                        emitterId, RwrAlertEvent.Phase.CLEARED, null
                ));
            }
        }
        if (nowAlerted.isEmpty()) {
            rwrAlertedEmitters.remove(receiverId);
        } else {
            rwrAlertedEmitters.put(receiverId, nowAlerted);
        }
    }

    /** Latest alert events recorded for one marked antenna, including rejected evaluations. */
    public List<RadarRwrAlert> radarRwrAlerts(String receiverId) {
        return radarRwrSensor.alerts(receiverId);
    }

    /*
     * The emitter's own hull and the antenna's own hull are ignored: a radar is mounted on the
     * outside of its ship and an antenna block is embedded in its own hull, so testing against
     * either body would report every beam as occluded. Occlusion against everything else is
     * sampled over the antenna block footprint (six faces x five probes): one ray per probe,
     * occluded probes are dropped, and the beam counts as reaching the antenna as soon as any
     * probe stays visible.
     */
    private boolean emissionReachesReceiver(RadarEmission emission, RadarRwrReceiver receiver) {
        PropagationFilter filter = PropagationFilter.ignoring(
                emission.sourceEntityId(),
                receiver.hostEntityId(),
                OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD
        );
        String rayName = "rwr:" + receiver.receiverId() + ":" + emission.radarId();
        for (Vec3d probe : RadarRwrFootprint.samplePoints(receiver)) {
            PropagationHit hit = tracePropagation(new PropagationRay(
                    rayName, emission.origin(), probe, filter
            ));
            if (!hit.blocked()) {
                return true;
            }
        }
        return false;
    }

    /** Faction of the body carrying an emitter, used for RWR IFF filtering. */
    private TargetFaction emitterFaction(String sourceEntityId) {
        if (sourceEntityId == null) {
            return TargetFaction.UNKNOWN;
        }
        return radarTargetAttributes
                .getOrDefault(sourceEntityId, RadarTargetAttributes.UNKNOWN)
                .faction();
    }

    /** Beam pointing toward a live track, falling back to the platform nose when unlocked. */
    private static Vec3d trackPointing(RadarPlatformState platform, RadarTrack track) {
        if (track == null) {
            return platform.forward();
        }
        return RadarBeamPointing.of(
                platform.forward(), platform.up(),
                track.signedAzimuthRadians(), track.signedElevationRadians()
        );
    }

    private static Vec3d addVectors(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d rotate(Matrix3d rotation, Vec3d value) {
        return new Vec3d(
                rotation.m00() * value.x() + rotation.m01() * value.y() + rotation.m02() * value.z(),
                rotation.m10() * value.x() + rotation.m11() * value.y() + rotation.m12() * value.z(),
                rotation.m20() * value.x() + rotation.m21() * value.y() + rotation.m22() * value.z()
        );
    }

    public void putRadarJammerSource(RadarJammerSource source) {
        Objects.requireNonNull(source, "source");
        if (!source.equals(radarJammers.put(source.sourceId(), source))) {
            markDynamicChanged();
            markRadarChanged();
        }
    }

    public void removeRadarJammerSource(String sourceId) {
        if (radarJammers.remove(sourceId) != null) {
            markDynamicChanged();
            markRadarChanged();
        }
    }

    public void putIrDecoySource(IrDecoySource source) {
        putIrDecoySource(source, System.nanoTime());
    }

    /** Records the write timestamp so {@link #pruneExpiredDecoys} can age the source. */
    public void putIrDecoySource(IrDecoySource source, long nowNanos) {
        Objects.requireNonNull(source, "source");
        if (!source.equals(irDecoySources.put(source.sourceId(), source))) {
            irDecoyWriteNanos.put(source.sourceId(), nowNanos);
            markDynamicChanged();
        }
    }

    public void removeIrDecoySource(String sourceId) {
        if (irDecoySources.remove(sourceId) != null) {
            irDecoyWriteNanos.remove(sourceId);
            markDynamicChanged();
        }
    }

    /**
     * Ages every decoy against its recorded write timestamp and removes the expired ones,
     * bumping the same versions the matching remove methods bump. Sources written without a
     * timestamp (legacy callers) are left untouched and behave like before.
     */
    public int pruneExpiredDecoys(long nowNanos) {
        int removed = 0;
        for (IrDecoySource source : irDecoySources.values()) {
            Long written = irDecoyWriteNanos.get(source.sourceId());
            if (written == null || !decoyExpired(source.ageSeconds(), source.lifetimeSeconds(), written, nowNanos)) {
                continue;
            }
            if (irDecoySources.remove(source.sourceId(), source)) {
                irDecoyWriteNanos.remove(source.sourceId());
                markDynamicChanged();
                removed++;
            }
        }
        for (RadarDecoySource source : radarDecoySources.values()) {
            Long written = radarDecoyWriteNanos.get(source.sourceId());
            if (written == null || !decoyExpired(source.ageSeconds(), source.lifetimeSeconds(), written, nowNanos)) {
                continue;
            }
            if (radarDecoySources.remove(source.sourceId(), source)) {
                radarDecoyWriteNanos.remove(source.sourceId());
                markDynamicChanged();
                markRadarChanged();
                removed++;
            }
        }
        return removed;
    }

    private static boolean decoyExpired(
            double ageSeconds,
            double lifetimeSeconds,
            long writtenNanos,
            long nowNanos
    ) {
        double elapsed = Math.max(0.0, (nowNanos - writtenNanos) * 1.0e-9);
        return ageSeconds + elapsed >= lifetimeSeconds;
    }

    public void putSensorMaterial(SensorMaterialProfile profile) {
        Objects.requireNonNull(profile, "profile");
        SensorMaterialProfile previous = sensorMaterials.put(profile);
        if (!profile.equals(previous)) {
            remapPhysicalSurfaceData();
            markRadarChanged();
            markDynamicChanged();
        }
    }

    public SensorMaterialProfile sensorMaterial(String id) {
        return sensorMaterials.get(id);
    }

    private void forgetBlockInput(String id) {
        var state = physicalEntitySurfaceStates.get(id);
        if (state != null && state.grid != null) physicalEntitySurfaceStates.remove(id, state);
    }

    public void putPhysicalEntity(PhysicalCubeEntity entity) {
        Objects.requireNonNull(entity, "entity");
        PhysicalCubeEntity mappedEntity = mapPhysicalInput(entity);
        forgetBlockInput(entity.entityId());
        PhysicalCubeEntity previous = physicalEntities.get(entity.entityId());
        if (!samePhysicalEntity(mappedEntity, previous)) {
            long poseNanos = System.nanoTime();
            PhysicalCubeEntity owned = mappedEntity.copy();
            physicalEntities.put(entity.entityId(), owned);
            physicalEntityPoseNanos.put(entity.entityId(), poseNanos);
            trajectoryHistory.record(owned, poseNanos);
            if (!samePhysicalEntityStatic(mappedEntity, previous)) {
                markEntityStaticChanged();
            }
            markDynamicChanged();
        }
    }

    public void putVolumetricThermalSource(VolumetricThermalSource source) {
        Objects.requireNonNull(source, "source");
        if (!source.equals(volumetricThermalSources.put(source.entityId(), source))) {
            markDynamicChanged();
        }
    }

    public void registerPhysicalEntityShape(PhysicalEntityShapeInput input) {
        Objects.requireNonNull(input, "input");
        physicalEntitySurfaceStates.remove(input.entityId());
        PhysicalCubeEntity previous = physicalEntities.get(input.entityId());
        PhysicalEntityShapeInput previousShape = physicalEntityShapes.get(input.entityId());
        BodyTransformSnapshot transform = previous == null
                ? BodyTransformSnapshot.identity(input.localBounds().center())
                : previous.transform();
        PhysicalCubeEntity next = physicalEntityFromInput(input, transform);
        radarSignatureProxyEntities.remove(input.entityId());
        physicalEntityShapes.put(input.entityId(), input);
        if (!input.equals(previousShape) || !samePhysicalEntity(next, previous)) {
            physicalEntities.put(input.entityId(), next);
            long poseNanos = physicalEntityPoseNanos.computeIfAbsent(input.entityId(), ignored -> System.nanoTime());
            trajectoryHistory.record(next, poseNanos);
            markEntityStaticChanged();
            markDynamicChanged();
        }
    }

    /** Immutable local geometry. Poses never change the coordinate system of the grid. */
    public Optional<BodyBlockGrid> physicalEntityBlocks(String entityId) {
        var state = physicalEntitySurfaceStates.get(entityId);
        return state == null ? Optional.empty() : Optional.ofNullable(state.grid);
    }

    /** Apply on the world writer. Returns the immutable derived face list for diagnostics. */
    public List<ExposedGridFace> applyPhysicalEntityBlockPatch(PhysicalEntityBlockPatchInput input,
                                                              PhysicalEntityPoseInput pose) {
        String id = input.entityId();
        if (pose != null && !id.equals(pose.entityId()))
            throw new IllegalArgumentException("block patch and pose entity ids must match");
        var state = physicalEntitySurfaceStates.get(id);
        var previous = state == null || state.grid == null ? BodyBlockGrid.EMPTY : state.grid;
        var update = previous.apply(input);
        if (update.grid().size() == 0) {
            if (previous.size() != 0) removePhysicalEntity(id);
            return List.of();
        }
        // A face-only entity has no recoverable interior. Start a fresh block model.
        if (state != null && state.grid == null) physicalEntitySurfaceStates.remove(id);
        applySurfaceDelta(update.surface(), pose, update.grid());
        PhysicalCubeEntity entity = physicalEntities.get(id);
        return entity == null ? List.of() : entity.rawFaces();
    }

    public void applyPhysicalEntitySurfacePatch(PhysicalEntitySurfacePatchInput input) {
        applyPhysicalEntitySurfacePatch(input, null);
    }

    public void applyPhysicalEntitySurfacePatch(PhysicalEntitySurfacePatchInput input, PhysicalEntityPoseInput pose) {
        applySurfaceDelta(input, pose, null);
    }

    private void applySurfaceDelta(PhysicalEntitySurfacePatchInput input, PhysicalEntityPoseInput pose,
                                   BodyBlockGrid grid) {
        Objects.requireNonNull(input, "input");
        if (pose != null && !input.entityId().equals(pose.entityId())) {
            throw new IllegalArgumentException("surface patch and pose entity ids must match");
        }
        PhysicalEntitySurfaceState state = physicalEntitySurfaceStates.computeIfAbsent(
                input.entityId(),
                ignored -> new PhysicalEntitySurfaceState(
                        input.localBounds(),
                        input.textureResolution(),
                        input.textureLodResolutions(),
                        sensorMaterials
                )
        );
        boolean rebuild = state.reconfigure(
                input.localBounds(),
                input.textureResolution(),
                input.textureLodResolutions()
        );
        // A scan frontier can hide thousands of faces together. Recompute each LOD once
        // instead of replaying the same shared texels once per removed face.
        boolean changed = rebuild;
        if (rebuild || (grid != null && input.removeFaces().size() >= 64)) {
            for (ExposedGridFaceKey key : input.removeFaces()) {
                changed |= state.removeFaceOnly(key);
            }
            for (ExposedGridFace face : input.upsertFaces()) {
                changed |= state.upsertFaceOnly(face);
            }
            state.rebuildTextures();
        } else {
            for (ExposedGridFaceKey key : input.removeFaces()) {
                changed |= state.remove(key);
            }
            for (ExposedGridFace face : input.upsertFaces()) {
                changed |= state.upsert(face);
            }
        }
        boolean gridChanged = state.grid != grid;
        state.grid = grid;
        if (grid != null && state.faces.isEmpty()) {
            // A grid of decorations may exist without a solid surface. Never emit a box for it.
            if (physicalEntities.remove(input.entityId()) != null) {
                physicalEntityPoseNanos.remove(input.entityId());
                trajectoryHistory.remove(input.entityId());
                markEntityStaticChanged();
                markDynamicChanged();
            } else if (gridChanged) markChanged();
            return;
        }
        if (!changed) {
            if (gridChanged) markChanged();
            if (grid != null && pose != null) updatePhysicalEntityPose(pose);
            return;
        }
        PhysicalCubeEntity previous = physicalEntities.get(input.entityId());
        BodyTransformSnapshot transform = pose != null
                ? BodyTransformSnapshot.fromRotationMatrix(
                        pose.position(),
                        pose.rotationMatrix(),
                        pose.linearVelocity(),
                        pose.angularVelocity()
                )
                : previous == null
                ? BodyTransformSnapshot.identity(input.localBounds().center())
                : previous.transform();
        List<SixFaceSignalTexture> textureSnapshots = state.textureSnapshots();
        SixFaceSignalTexture primaryTexture = textureSnapshots.get(0);
        PhysicalCubeEntity next = new PhysicalCubeEntity(
                input.entityId(),
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                input.localBounds(),
                transform,
                primaryTexture,
                state.rawFaces(),
                textureSnapshots
        );
        radarSignatureProxyEntities.remove(input.entityId());
        physicalEntityShapes.remove(input.entityId());
        physicalEntities.put(input.entityId(), next);
        long nowNanos = System.nanoTime();
        if (pose == null) {
            physicalEntityPoseNanos.putIfAbsent(input.entityId(), nowNanos);
        } else {
            physicalEntityPoseNanos.put(
                    input.entityId(),
                    pose.timestampNanos() != null ? pose.timestampNanos() : nowNanos);
        }
        markEntityStaticChanged();
        markDynamicChanged();
    }

    public void updatePhysicalEntityPose(PhysicalEntityPoseInput input) {
        if (applyPhysicalEntityPose(input, System.nanoTime())) {
            markDynamicChanged();
        }
    }

    /**
     * Applies one coherent platform pose frame and invalidates dynamic snapshots once.
     * High-rate integrations (VS/Sable) should use this instead of enqueueing one world
     * mutation per vessel, which otherwise exposes partial frames and multiplies version
     * churn by the vessel count.
     */
    public void updatePhysicalEntityPoses(Collection<PhysicalEntityPoseInput> inputs) {
        Objects.requireNonNull(inputs, "inputs");
        long arrivalNanos = System.nanoTime();
        boolean changed = false;
        for (PhysicalEntityPoseInput input : inputs) {
            changed |= applyPhysicalEntityPose(input, arrivalNanos);
        }
        if (changed) {
            markDynamicChanged();
        }
    }

    private boolean applyPhysicalEntityPose(PhysicalEntityPoseInput input, long arrivalNanos) {
        Objects.requireNonNull(input, "input");
        PhysicalEntityShapeInput shape = physicalEntityShapes.get(input.entityId());
        PhysicalCubeEntity previous = physicalEntities.get(input.entityId());
        if (shape == null && previous == null) {
            return false;
        }
        BodyTransformSnapshot transform = BodyTransformSnapshot.fromRotationMatrix(
                input.position(),
                input.rotationMatrix(),
                input.linearVelocity(),
                input.angularVelocity()
        );
        // putPhysicalEntity owns a defensive texture snapshot. Pose-only updates keep that
        // immutable world-owned snapshot instead of copying all six faces every simulation tick.
        PhysicalCubeEntity next = previous == null
                ? physicalEntityFromInput(shape, transform)
                : new PhysicalCubeEntity(
                        previous.entityId(),
                        previous.type(),
                        previous.bounds(),
                        transform,
                        previous.texture(),
                        previous.rawFaces(),
                        previous.textureLods()
                );
        if (!samePhysicalEntity(next, previous)) {
            // Prefer the platform-stamped sampling instant over the queue-arrival time:
            // the anchor feeds both capture-time velocity extrapolation and the
            // trajectory history, and the queue can sit behind hundreds of updates.
            long poseNanos = input.timestampNanos() != null
                    ? input.timestampNanos()
                    : arrivalNanos;
            physicalEntities.put(input.entityId(), next);
            physicalEntityPoseNanos.put(input.entityId(), poseNanos);
            trajectoryHistory.record(next, poseNanos);
            return true;
        }
        return false;
    }

    public void replacePhysicalEntities(String entityIdPrefix, Collection<PhysicalCubeEntity> entities) {
        Objects.requireNonNull(entityIdPrefix, "entityIdPrefix");
        Objects.requireNonNull(entities, "entities");
        Map<String, PhysicalCubeEntity> nextEntities = new LinkedHashMap<>();
        for (PhysicalCubeEntity entity : entities) {
            if (entity.entityId().startsWith(entityIdPrefix)) {
                nextEntities.put(
                        entity.entityId(),
                        mapPhysicalInput(entity)
                );
            }
        }

        boolean changed = false;
        boolean staticChanged = false;
        for (String entityId : new ArrayList<>(physicalEntities.keySet())) {
            if (entityId.startsWith(entityIdPrefix)
                    && !nextEntities.containsKey(entityId)
                    && physicalEntities.remove(entityId) != null) {
                forgetBlockInput(entityId);
                physicalEntityPoseNanos.remove(entityId);
                trajectoryHistory.remove(entityId);
                radarSignatureProxyEntities.remove(entityId);
                changed = true;
                staticChanged = true;
            }
        }
        for (Map.Entry<String, PhysicalCubeEntity> entry : nextEntities.entrySet()) {
            forgetBlockInput(entry.getKey());
            PhysicalCubeEntity previous = physicalEntities.get(entry.getKey());
            if (!samePhysicalEntity(entry.getValue(), previous)) {
                physicalEntities.put(entry.getKey(), entry.getValue().copy());
                physicalEntityPoseNanos.put(entry.getKey(), System.nanoTime());
                changed = true;
                staticChanged |= !samePhysicalEntityStatic(entry.getValue(), previous);
            }
        }
        if (staticChanged) {
            markEntityStaticChanged();
        }
        if (changed) {
            markDynamicChanged();
        }
    }

    public void updatePhysicalEntities(
            String entityIdPrefix,
            Collection<PhysicalCubeEntity> entities,
            Collection<String> removedEntityIds
    ) {
        Objects.requireNonNull(entityIdPrefix, "entityIdPrefix");
        Objects.requireNonNull(entities, "entities");
        Objects.requireNonNull(removedEntityIds, "removedEntityIds");
        boolean changed = false;
        boolean staticChanged = false;
        for (String entityId : removedEntityIds) {
            if (entityId != null
                    && entityId.startsWith(entityIdPrefix)
                    && physicalEntities.remove(entityId) != null) {
                forgetBlockInput(entityId);
                physicalEntityPoseNanos.remove(entityId);
                trajectoryHistory.remove(entityId);
                radarSignatureProxyEntities.remove(entityId);
                changed = true;
                staticChanged = true;
            }
        }
        for (PhysicalCubeEntity entity : entities) {
            if (!entity.entityId().startsWith(entityIdPrefix)) {
                continue;
            }
            forgetBlockInput(entity.entityId());
            PhysicalCubeEntity mappedEntity = mapPhysicalInput(entity);
            PhysicalCubeEntity previous = physicalEntities.get(mappedEntity.entityId());
            if (!samePhysicalEntity(mappedEntity, previous)) {
                physicalEntities.put(mappedEntity.entityId(), mappedEntity.copy());
                physicalEntityPoseNanos.put(entity.entityId(), System.nanoTime());
                changed = true;
                staticChanged |= !samePhysicalEntityStatic(mappedEntity, previous);
            }
        }
        if (staticChanged) {
            markEntityStaticChanged();
        }
        if (changed) {
            markDynamicChanged();
        }
    }

    public void updateVolumetricThermalSources(
            String entityIdPrefix,
            Collection<VolumetricThermalSource> sources,
            Collection<String> removedEntityIds
    ) {
        Objects.requireNonNull(entityIdPrefix, "entityIdPrefix");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(removedEntityIds, "removedEntityIds");
        boolean changed = false;
        for (String entityId : removedEntityIds) {
            if (entityId != null
                    && entityId.startsWith(entityIdPrefix)
                    && volumetricThermalSources.remove(entityId) != null) {
                changed = true;
            }
        }
        for (VolumetricThermalSource source : sources) {
            if (!source.entityId().startsWith(entityIdPrefix)) {
                continue;
            }
            VolumetricThermalSource previous = volumetricThermalSources.put(
                    source.entityId(), source
            );
            if (!source.equals(previous)) {
                changed = true;
            }
        }
        if (changed) {
            markDynamicChanged();
        }
    }

    public void removePhysicalEntity(String entityId) {
        physicalEntityShapes.remove(entityId);
        physicalEntitySurfaceStates.remove(entityId);
        physicalEntityPoseNanos.remove(entityId);
        trajectoryHistory.remove(entityId);
        radarSignatureProxyEntities.remove(entityId);
        boolean removedSignature = radarSignatures.remove(entityId) != null;
        if (physicalEntities.remove(entityId) != null) {
            markEntityStaticChanged();
            markDynamicChanged();
        }
        if (removedSignature) {
            markRadarChanged();
        }
    }

    public void removeVolumetricThermalSource(String entityId) {
        if (volumetricThermalSources.remove(entityId) != null) {
            markDynamicChanged();
        }
    }

    /** 最近邻查询结果：实体 id 与点到其包围盒的最近距离（格）。 */
    public record NeighborHit(String entityId, double distance) {
    }

    /**
     * 点到最近动态实体的查询（物理体 + 体热源两路取最近，距离按点到世界包围盒的
     * 欧氏距离）。供外部数据孪生的独立近炸引信类用途：不是传感器，不消耗射线
     * 预算，纯几何扫描。物理体按当前有效位姿（速度外推后）变换到世界包围盒。
     *
     * @param position 查询点（世界坐标）
     * @param maxRange 最大查询距离；范围内无实体返回 null
     * @param excludeEntityIds 需要排除的实体 id（如查询者自身/owner）
     */
    public NeighborHit nearestDynamicEntity(
            Vec3d position, double maxRange, Set<String> excludeEntityIds) {
        Objects.requireNonNull(position, "position");
        Set<String> excluded = excludeEntityIds == null ? Set.of() : excludeEntityIds;
        double maxRangeSqr = Math.max(0.0, maxRange) * Math.max(0.0, maxRange);
        String bestId = null;
        double bestDistanceSqr = maxRangeSqr;
        long nowNanos = System.nanoTime();
        for (Map.Entry<String, PhysicalCubeEntity> entry : physicalEntities.entrySet()) {
            if (excluded.contains(entry.getKey())) {
                continue;
            }
            PhysicalCubeEntity entity = effectivePhysicalEntity(entry.getValue(), nowNanos);
            double distanceSqr = distanceToBoundsSqr(position, worldBounds(entity));
            if (distanceSqr <= bestDistanceSqr) {
                bestDistanceSqr = distanceSqr;
                bestId = entry.getKey();
            }
        }
        for (Map.Entry<String, VolumetricThermalSource> entry : volumetricThermalSources.entrySet()) {
            if (excluded.contains(entry.getKey())) {
                continue;
            }
            double distanceSqr = distanceToBoundsSqr(position, entry.getValue().worldBounds());
            if (distanceSqr <= bestDistanceSqr) {
                bestDistanceSqr = distanceSqr;
                bestId = entry.getKey();
            }
        }
        return bestId == null ? null : new NeighborHit(bestId, Math.sqrt(bestDistanceSqr));
    }

    /** 物理体局部包围盒经当前位姿变换后的世界轴对齐包围盒（8 角点取 min/max）。 */
    private BodyBounds worldBounds(PhysicalCubeEntity entity) {
        BodyBounds bounds = entity.bounds();
        BodyTransformSnapshot transform = entity.transform();
        Vec3d position = transform.position();
        Matrix3d rotation = transform.rotationMatrix();
        Vec3d center = bounds.center();
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            double lx = (corner & 1) == 0 ? bounds.min().x() : bounds.max().x();
            double ly = (corner & 2) == 0 ? bounds.min().y() : bounds.max().y();
            double lz = (corner & 4) == 0 ? bounds.min().z() : bounds.max().z();
            double rx = lx - center.x();
            double ry = ly - center.y();
            double rz = lz - center.z();
            double wx = position.x() + rotation.m00() * rx + rotation.m01() * ry + rotation.m02() * rz;
            double wy = position.y() + rotation.m10() * rx + rotation.m11() * ry + rotation.m12() * rz;
            double wz = position.z() + rotation.m20() * rx + rotation.m21() * ry + rotation.m22() * rz;
            minX = Math.min(minX, wx);
            minY = Math.min(minY, wy);
            minZ = Math.min(minZ, wz);
            maxX = Math.max(maxX, wx);
            maxY = Math.max(maxY, wy);
            maxZ = Math.max(maxZ, wz);
        }
        return new BodyBounds(new Vec3d(minX, minY, minZ), new Vec3d(maxX, maxY, maxZ));
    }

    private static double distanceToBoundsSqr(Vec3d position, BodyBounds bounds) {
        double dx = Math.max(bounds.min().x() - position.x(), Math.max(0.0, position.x() - bounds.max().x()));
        double dy = Math.max(bounds.min().y() - position.y(), Math.max(0.0, position.y() - bounds.max().y()));
        double dz = Math.max(bounds.min().z() - position.z(), Math.max(0.0, position.z() - bounds.max().z()));
        return dx * dx + dy * dy + dz * dz;
    }

    public void putPlayerMarker(LodPlayerMarker player) {
        if (!player.equals(playerMarkers.put(player.playerId(), player))) {
            markChanged();
        }
    }

    public void removePlayerMarker(String playerId) {
        if (playerMarkers.remove(playerId) != null) {
            markChanged();
        }
    }

    public void replacePlayerMarkers(Collection<LodPlayerMarker> players) {
        Objects.requireNonNull(players, "players");
        Map<String, LodPlayerMarker> nextPlayers = new LinkedHashMap<>();
        for (LodPlayerMarker player : players) {
            nextPlayers.put(player.playerId(), player);
        }
        boolean changed = false;
        for (String playerId : new ArrayList<>(playerMarkers.keySet())) {
            if (!nextPlayers.containsKey(playerId) && playerMarkers.remove(playerId) != null) {
                changed = true;
            }
        }
        for (Map.Entry<String, LodPlayerMarker> entry : nextPlayers.entrySet()) {
            LodPlayerMarker previous = playerMarkers.put(entry.getKey(), entry.getValue());
            if (!entry.getValue().equals(previous)) {
                changed = true;
            }
        }
        if (changed) {
            markChanged();
        }
    }

    public void updatePlayerMarkers(Collection<LodPlayerMarker> players, Collection<String> removedPlayerIds) {
        Objects.requireNonNull(players, "players");
        Objects.requireNonNull(removedPlayerIds, "removedPlayerIds");
        boolean changed = false;
        for (String playerId : removedPlayerIds) {
            if (playerId != null && playerMarkers.remove(playerId) != null) {
                changed = true;
            }
        }
        for (LodPlayerMarker player : players) {
            LodPlayerMarker previous = playerMarkers.put(player.playerId(), player);
            if (!player.equals(previous)) {
                changed = true;
            }
        }
        if (changed) {
            markChanged();
        }
    }

    public boolean hasTerrainChunk(int chunkX, int chunkZ, LodTerrainFileStore store) {
        String key = terrainChunkKey(chunkX, chunkZ);
        if (terrainChunks.containsKey(key)) {
            return true;
        }
        return store.load(worldId, chunkX, chunkZ)
                .map(chunk -> {
                    putTerrainShellInMemory(chunk, store);
                    markTerrainChunkChanged(chunkX, chunkZ);
                    return true;
                })
                .orElse(false);
    }

    public boolean terrainChunkLoaded(int chunkX, int chunkZ) {
        if (terrainPages != null) return terrainPages.resident(chunkX,chunkZ);
        return terrainChunks.containsKey(terrainChunkKey(chunkX, chunkZ));
    }

    public boolean terrainChunkDataExists(int chunkX, int chunkZ, LodTerrainFileStore store) {
        if (terrainPages!=null) return terrainPages.recorded(chunkX,chunkZ);
        return terrainChunkLoaded(chunkX, chunkZ) || store.exists(worldId, chunkX, chunkZ);
    }

    public boolean loadTerrainChunk(int chunkX, int chunkZ, LodTerrainFileStore store) {
        if (terrainPages != null) return terrainPages.resident(chunkX,chunkZ) || terrainPages.prefetch(chunkX,chunkZ);
        if (terrainChunkLoaded(chunkX, chunkZ)) {
            return true;
        }
        return store.load(worldId, chunkX, chunkZ)
                .map(chunk -> {
                    putTerrainShellInMemory(chunk, store);
                    markTerrainChunkChanged(chunkX, chunkZ);
                    return true;
                })
                .orElse(false);
    }

    /**
     * Chunks confirmed by a live game snapshot or live cell edit (vs disk backfill). The
     * platform terrain bridge keys its LevelChunk snapshot scheduling off this, so a chunk
     * that only came from disk backfill is still re-snapshotted once the game loads it.
     */
    public boolean terrainChunkLiveSnapshotted(int chunkX, int chunkZ) {
        if (terrainPages != null) return terrainPages.live(chunkX,chunkZ);
        return terrainLiveChunks.contains(terrainChunkKey(chunkX, chunkZ));
    }

    /** Result of {@link #compactTerrainMemory}. */
    public record TerrainCompactResult(int evictedChunks, int persistedChunks) {
    }

    /**
     * Evicts the in-memory terrain chunk working set (shell chunks, per-chunk change
     * versions and the live-snapshot markers) while keeping the flat height field — the
     * occlusion/IR/radar query index — fully intact, so ray queries are unaffected.
     *
     * <p>Before evicting, every in-memory chunk whose region-file entry is missing is
     * persisted via {@link LodTerrainFileStore#saveAll} (region-grouped, one write per
     * region): in-memory-generated worlds — e.g. benchmark {@code buildTerrain()} worlds
     * — would otherwise become unrecoverable, and legacy standalone chunks are migrated
     * into region files. Persisting is verified; if a chunk still has no region entry the
     * call refuses to evict instead of dropping the only copy. Chunks already stored are
     * not rewritten.
     *
     * <p>After compaction:
     * <ul>
     *   <li>queries read the retained height field (unchanged speed and results);</li>
     *   <li>the viewer keeps streaming tiles from disk (manifest/tile never read memory
     *       chunks);</li>
     *   <li>cold edits ({@code putTerrainCell}/{@code putTerrainChunk}) transparently
     *       reload the edited region from disk via region-resident backfill, so the
     *       height-field rebuild after an edit sees the region's complete cell set, and
     *       the merge base of a cold cell edit comes from disk instead of an empty chunk
     *       (which used to drop the chunk's other persisted cells);</li>
     *   <li>debug surfaces that read memory chunks only (terrainCells, memory
     *       terrainChunkInfoPage changeVersion) come back empty until regions are touched
     *       again.</li>
     * </ul>
     *
     * <p>Concurrent platforms must route this through the server's worker queue
     * ({@link LodWorldServer#compactTerrainMemory}); single-threaded drivers (tests,
     * benchmarks) may call directly. Measured shape on a 500-chunk-radius world
     * (~1M chunks): ~8.5 GB resident shells drop to the ~2.5 GB height field; the first
     * edit of each region pays one region-file read (~0.9 MB) plus a sparse boundary-ring
     * read, then stays resident.
     */
    public TerrainCompactResult compactTerrainMemory(LodTerrainFileStore store) {
        if (terrainPages != null) return new TerrainCompactResult(terrainPages.compact(),0);
        Objects.requireNonNull(store, "store");
        // Group memory chunks by region so each region header is read once, then persist
        // the chunks with no region-file entry.
        Map<Long, List<LodTerrainChunk>> byRegion = new LinkedHashMap<>();
        for (LodTerrainChunk chunk : terrainChunks.values()) {
            byRegion.computeIfAbsent(regionKeyOf(chunk.chunkX(), chunk.chunkZ()),
                    ignored -> new ArrayList<>()).add(chunk);
        }
        int persisted = 0;
        for (Map.Entry<Long, List<LodTerrainChunk>> entry : byRegion.entrySet()) {
            List<LodTerrainChunk> regionChunks = entry.getValue();
            if (regionChunks.isEmpty()) {
                continue;
            }
            int regionX = (int) (entry.getKey() >>> 32);
            int regionZ = (int) (long) entry.getKey();
            Set<Long> stored = store.regionChunkCoords(worldId, regionX, regionZ);
            List<LodTerrainChunk> missing = new ArrayList<>();
            for (LodTerrainChunk chunk : regionChunks) {
                if (!stored.contains(packChunkKey(chunk.chunkX(), chunk.chunkZ()))) {
                    missing.add(chunk);
                }
            }
            if (missing.isEmpty()) {
                continue;
            }
            store.saveAll(worldId, missing);
            // saveAll swallows IO errors; verify before evicting, or we would drop the
            // only copy of in-memory-generated terrain.
            Set<Long> storedAfter = store.regionChunkCoords(worldId, regionX, regionZ);
            for (LodTerrainChunk chunk : missing) {
                if (!storedAfter.contains(packChunkKey(chunk.chunkX(), chunk.chunkZ()))) {
                    throw new IllegalStateException(
                            "terrain compact: persisting chunk " + chunk.chunkX() + "," + chunk.chunkZ()
                                    + " failed; refusing to evict memory terrain");
                }
            }
            persisted += missing.size();
        }
        int evicted = terrainChunks.size();
        terrainChunks.clear();
        terrainLiveChunks.clear();
        terrainChunkChangeVersions.clear();
        terrainRegionsResident.clear();
        // The height field (query index) and the disk-absence negative cache stay: queries
        // keep serving from the field, and disk presence did not change.
        markTerrainChanged();
        return new TerrainCompactResult(evicted, persisted);
    }

    /**
     * Query-side terrain backfill: walks the 16 m chunk cells traversed by the segment
     * (XZ-plane DDA) and loads every chunk that has persisted data but is absent in memory.
     * Returns the number of chunks backfilled (segment chunks plus their regions' siblings,
     * see below); when positive, terrainVersion has advanced and callers holding an
     * immutable query snapshot should rebuild it and retry once.
     *
     * <p>Each traversed region is first made region-resident (see
     * {@link #ensureRegionResident}): the region's stored chunks load with full extraction
     * context, so the height-field rebuild below sees the region's complete cell set —
     * rebuilding from just the segment's chunks would replace a complete region height
     * field with a partial one. Chunks that remain absent after that have no region-file
     * data; standalone legacy files still get a direct load chance, and chunks with no
     * persisted data anywhere are remembered in a bounded negative cache so repeated rays
     * into true void do not re-stat the filesystem on every miss. Backfill never overwrites
     * existing in-memory chunks (live data always wins).
     */
    public int backfillPersistedTerrainAlongSegment(Vec3d origin, Vec3d target, LodTerrainFileStore store) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(store, "store");
        List<Long> candidates = chunkKeysAlongSegment(origin.x(), origin.z(), target.x(), target.z());
        List<LodTerrainSnapshot.ChunkInfo> toLoad = new ArrayList<>();
        for (long packedKey : candidates) {
            int chunkX = (int) (packedKey >> 32);
            int chunkZ = (int) packedKey;
            if (terrainChunks.containsKey(terrainChunkKey(chunkX, chunkZ))
                    || terrainDiskAbsenceCache.contains(packedKey)) {
                continue;
            }
            toLoad.add(new LodTerrainSnapshot.ChunkInfo(chunkX, chunkZ, 0L, 0L, 0));
        }
        if (toLoad.isEmpty()) {
            return 0;
        }
        // Region-resident backfill first: complete regions enter memory (with boundary-ring
        // extraction context) before the segment's own load, so segment shells reuse the
        // resident coverage instead of a segment-only context.
        List<String> changedKeys = new ArrayList<>();
        Set<Long> dirtyRegionKeys = new HashSet<>();
        for (LodTerrainSnapshot.ChunkInfo info : toLoad) {
            dirtyRegionKeys.add(regionKeyOf(info.chunkX(), info.chunkZ()));
        }
        for (Long dirtyRegionKey : dirtyRegionKeys) {
            int regionX = (int) (dirtyRegionKey >>> 32);
            int regionZ = (int) (long) dirtyRegionKey;
            changedKeys.addAll(ensureRegionResident(regionX * TERRAIN_REGION_CHUNKS, regionZ * TERRAIN_REGION_CHUNKS, store));
        }
        // Whatever is still absent has no region-file data; standalone legacy files and
        // pending saves get one direct load chance per chunk.
        List<LodTerrainSnapshot.ChunkInfo> stillAbsent = new ArrayList<>();
        for (LodTerrainSnapshot.ChunkInfo info : toLoad) {
            if (!terrainChunks.containsKey(terrainChunkKey(info.chunkX(), info.chunkZ()))) {
                stillAbsent.add(info);
            }
        }
        Map<String, LodTerrainChunk> loadedByKey = new LinkedHashMap<>();
        if (!stillAbsent.isEmpty()) {
            for (LodTerrainChunk chunk : store.loadMany(worldId, stillAbsent)) {
                if (worldId.equals(chunk.worldId())) {
                    loadedByKey.put(terrainChunkKey(chunk.chunkX(), chunk.chunkZ()), chunk);
                }
            }
        }
        int backfilled = changedKeys.size();
        for (long packedKey : candidates) {
            int chunkX = (int) (packedKey >> 32);
            int chunkZ = (int) packedKey;
            String key = terrainChunkKey(chunkX, chunkZ);
            if (terrainChunks.containsKey(key) || terrainDiskAbsenceCache.contains(packedKey)) {
                continue;
            }
            LodTerrainChunk fullChunk = loadedByKey.get(key);
            if (fullChunk == null) {
                rememberTerrainDiskAbsence(packedKey);
                continue;
            }
            LodTerrainChunk shell = LodTerrainShell.extract(fullChunk, (nx, nz) -> {
                if (nx == fullChunk.chunkX() && nz == fullChunk.chunkZ()) {
                    return Optional.of(fullChunk);
                }
                LodTerrainChunk fromBatch = loadedByKey.get(terrainChunkKey(nx, nz));
                return fromBatch != null ? Optional.of(fromBatch) : terrainChunk(nx, nz);
            });
            if (terrainChunks.putIfAbsent(key, shell) == null) {
                terrainDiskAbsenceCache.remove(packedKey);
                changedKeys.add(key);
                dirtyRegionKeys.add(regionKeyOf(chunkX, chunkZ));
                backfilled++;
            }
        }
        if (!changedKeys.isEmpty()) {
            rebuildTerrainRegions(dirtyRegionKeys);
            markTerrainChunksChanged(changedKeys);
        }
        return backfilled;
    }

    private void rememberTerrainDiskAbsence(long packedKey) {
        if (terrainDiskAbsenceCache.size() >= MAX_TERRAIN_DISK_ABSENCE_ENTRIES) {
            terrainDiskAbsenceCache.clear();
        }
        terrainDiskAbsenceCache.add(packedKey);
    }

    private static long packChunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /** XZ-plane voxel DDA over the 16 m chunk grid: every chunk cell the segment passes through. */
    private static List<Long> chunkKeysAlongSegment(double x0, double z0, double x1, double z1) {
        int chunkX = Math.floorDiv((int) Math.floor(x0), 16);
        int chunkZ = Math.floorDiv((int) Math.floor(z0), 16);
        int endX = Math.floorDiv((int) Math.floor(x1), 16);
        int endZ = Math.floorDiv((int) Math.floor(z1), 16);
        List<Long> keys = new ArrayList<>();
        keys.add(packChunkKey(chunkX, chunkZ));
        if (chunkX == endX && chunkZ == endZ) {
            return keys;
        }
        double dx = x1 - x0;
        double dz = z1 - z0;
        int stepX = dx > 0 ? 1 : -1;
        int stepZ = dz > 0 ? 1 : -1;
        double tDeltaX = dx == 0.0 ? Double.POSITIVE_INFINITY : Math.abs(16.0 / dx);
        double tDeltaZ = dz == 0.0 ? Double.POSITIVE_INFINITY : Math.abs(16.0 / dz);
        double nextBoundaryX = dx > 0 ? (chunkX + 1) * 16.0 : chunkX * 16.0;
        double nextBoundaryZ = dz > 0 ? (chunkZ + 1) * 16.0 : chunkZ * 16.0;
        double tMaxX = dx == 0.0 ? Double.POSITIVE_INFINITY : (nextBoundaryX - x0) / dx;
        double tMaxZ = dz == 0.0 ? Double.POSITIVE_INFINITY : (nextBoundaryZ - z0) / dz;
        int guard = Math.min(
                Math.abs(endX - chunkX) + Math.abs(endZ - chunkZ) + 2,
                MAX_BACKFILL_CHUNKS_PER_SEGMENT
        );
        while ((chunkX != endX || chunkZ != endZ) && guard-- > 0) {
            if (tMaxX <= tMaxZ) {
                chunkX += stepX;
                tMaxX += tDeltaX;
            } else {
                chunkZ += stepZ;
                tMaxZ += tDeltaZ;
            }
            keys.add(packChunkKey(chunkX, chunkZ));
        }
        return keys;
    }

    public void putTerrainChunk(LodTerrainChunk chunk, LodTerrainFileStore store) {
        if (!worldId.equals(chunk.worldId())) {
            throw new IllegalArgumentException("chunk worldId does not match world");
        }
        if (terrainPages!=null) { terrainPages.putLegacy(chunk); return; }
        LodTerrainChunk shell = LodTerrainShell.extract(chunk, (chunkX, chunkZ) -> {
            if (chunkX == chunk.chunkX() && chunkZ == chunk.chunkZ()) {
                return Optional.of(chunk);
            }
            return Optional.empty();
        });
        LodTerrainChunk previous = terrainChunks.get(terrainChunkKey(shell.chunkX(), shell.chunkZ()));
        store.saveAsync(chunk);
        terrainLiveChunks.add(terrainChunkKey(shell.chunkX(), shell.chunkZ()));
        // The rebuild below collects cells from memory; make the region resident first so
        // the rebuild keeps the region's complete cell set (post-compact regions hold far
        // more chunks on disk than in memory).
        ensureRegionResident(shell.chunkX(), shell.chunkZ(), store);
        previous = terrainChunks.get(terrainChunkKey(shell.chunkX(), shell.chunkZ()));
        if (shell.sameContent(previous)) {
            return;
        }
        putTerrainShellChunkInMemory(shell, store);
        markTerrainChunkChanged(shell.chunkX(), shell.chunkZ());
    }

    public void putTerrainChunkSnapshot(LodTerrainSnapshot.Chunk snapshot, LodTerrainFileStore store) {
        if (!worldId.equals(snapshot.worldId())) {
            throw new IllegalArgumentException("snapshot worldId does not match world");
        }
        if (!Boolean.getBoolean("simlib.terrain.legacy")) {
            openPages(store,null).put(snapshot.chunkX(),snapshot.chunkZ(),TerrainChunkData.from(snapshot));
            return;
        }
        putTerrainChunk(LodTerrainSnapshotParser.parseChunk(snapshot), store);
    }

    public int loadTerrainChunks(Collection<LodTerrainChunk> chunks) {
        return loadTerrainChunks(chunks, null);
    }

    /**
     * Bulk load with an optional store: after loading, regions whose memory coverage is a
     * superset of the region file are marked resident, so later mutations skip the lazy
     * region backfill. Pass the store whenever the caller has one (engine loads, guidance
     * scenarios); store-less benchmark worlds simply stay unmarked and backfill lazily.
     */
    public int loadTerrainChunks(Collection<LodTerrainChunk> chunks, LodTerrainFileStore store) {
        int loaded = 0;
        List<String> changedKeys = new ArrayList<>();
        Map<String, LodTerrainChunk> loadedByKey = new LinkedHashMap<>();
        for (LodTerrainChunk chunk : chunks) {
            if (worldId.equals(chunk.worldId())) {
                loadedByKey.put(terrainChunkKey(chunk.chunkX(), chunk.chunkZ()), chunk);
            }
        }
        List<LodTerrainChunk> candidates = new ArrayList<>();
        for (LodTerrainChunk chunk : chunks) {
            if (!worldId.equals(chunk.worldId())) {
                continue;
            }
            candidates.add(chunk);
        }
        List<LodTerrainChunk> shells = LodParallelism.mapOrdered(
                candidates,
                8,
                (index, chunk) -> terrainShell(chunk, loadedByKey)
        );
        Set<Long> dirtyRegionKeys = new HashSet<>();
        for (LodTerrainChunk shell : shells) {
            String key = terrainChunkKey(shell.chunkX(), shell.chunkZ());
            LodTerrainChunk previous = terrainChunks.get(key);
            if (shell.sameContent(previous)) {
                continue;
            }
            terrainChunks.put(key, shell);
            terrainDiskAbsenceCache.remove(packChunkKey(shell.chunkX(), shell.chunkZ()));
            changedKeys.add(key);
            dirtyRegionKeys.add(regionKeyOf(shell.chunkX(), shell.chunkZ()));
            loaded++;
        }
        if (store != null) {
            for (Long dirtyRegionKey : dirtyRegionKeys) {
                markRegionResidentIfComplete(dirtyRegionKey, store);
            }
        }
        if (!changedKeys.isEmpty()) {
            rebuildTerrainRegions(dirtyRegionKeys);
            markTerrainChunksChanged(changedKeys);
        }
        return loaded;
    }

    public void putTerrainCell(LodTerrainCell cell, LodTerrainFileStore store) {
        if (terrainPages!=null) { terrainPages.putLegacy(cell); return; }
        String key = terrainChunkKey(cell.chunkX(), cell.chunkZ());
        LodTerrainChunk current = terrainChunks.get(key);
        if (current == null) {
            // Cold-chunk edit: the merge base must come from disk (an empty base would
            // silently drop the chunk's other persisted cells), and the region is made
            // resident so the height-field rebuild below sees the region's complete cell
            // set instead of only this chunk's.
            ensureRegionResident(cell.chunkX(), cell.chunkZ(), store);
            current = terrainChunks.get(key);
            if (current == null) {
                // Standalone legacy files are not part of region-resident backfill; give
                // the single edited chunk a direct disk chance before falling back to an
                // empty base (a genuinely new chunk in unmapped terrain).
                current = store.load(worldId, cell.chunkX(), cell.chunkZ()).orElse(null);
                if (current == null) {
                    current = new LodTerrainChunk(
                            worldId,
                            cell.chunkX(),
                            cell.chunkZ(),
                            LodTerrainChunk.DEFAULT_CELL_SIZE,
                            0L,
                            List.of()
                    );
                }
            }
        }
        Map<LodBlockPos, LodTerrainCell> chunkCells = new LinkedHashMap<>();
        for (LodTerrainCell currentCell : current.cells()) {
            chunkCells.put(currentCell.blockPosition(), currentCell);
        }
        LodBlockPos cellPosition = cell.blockPosition();
        boolean existingShellCell = chunkCells.containsKey(cellPosition);
        if (cell.isRenderable() && shouldKeepTerrainCellUpdate(cell, existingShellCell)) {
            chunkCells.put(cellPosition, cell);
        } else {
            chunkCells.remove(cellPosition);
        }
        List<LodTerrainCell> cells = chunkCells.values().stream()
                .sorted(Comparator
                        .comparingInt(LodTerrainCell::localCellX)
                        .thenComparingInt(LodTerrainCell::cellY)
                        .thenComparingInt(LodTerrainCell::localCellZ))
                .toList();
        LodTerrainChunk updated = new LodTerrainChunk(
                worldId,
                cell.chunkX(),
                cell.chunkZ(),
                current.cellSize(),
                0L,
                cells
        );
        terrainLiveChunks.add(terrainChunkKey(cell.chunkX(), cell.chunkZ()));
        if (updated.sameContent(current)) {
            return;
        }
        putTerrainShellChunkInMemory(updated, store);
        markTerrainChunkChanged(cell.chunkX(), cell.chunkZ());
        store.saveAsync(updated);
    }

    public void putTerrainCellSnapshot(LodTerrainSnapshot.Cell snapshot, LodTerrainFileStore store) {
        if (!worldId.equals(snapshot.worldId())) {
            throw new IllegalArgumentException("snapshot worldId does not match world");
        }
        if (terrainPages != null) {
            int sy = snapshot.cellY() >> 2;
            var section = snapshot.sections().stream().filter(s -> s.sectionY()==sy).findFirst()
                    .orElseGet(() -> new LodTerrainSnapshot.Section(sy,new byte[4096]));
            terrainPages.replace(snapshot.chunkX(),snapshot.chunkZ(),section);
            return;
        }
        putTerrainCell(LodTerrainSnapshotParser.parseCell(snapshot), store);
    }

    private static boolean shouldKeepTerrainCellUpdate(LodTerrainCell cell, boolean existingShellCell) {
        return existingShellCell
                || cell.surfaceCoverage() > 0.0f
                || cell.type() == LodTerrainCell.Type.CANOPY;
    }

    public void clear() {
        if (terrainPages != null) {
            terrainPages.close();
            terrainPages = null;
        }
        blocks.clear();
        glowingBoxes.clear();
        physicalEntities.clear();
        dynamicIndexItemCache.clear();
        volumetricThermalSources.clear();
        omniThermalSources.clear();
        radarSignatures.clear();
        radarSignatureProxyEntities.clear();
        radarDecoySources.clear();
        radarDecoyWriteNanos.clear();
        irDecoySources.clear();
        irDecoyWriteNanos.clear();
        physicalEntityShapes.clear();
        physicalEntityPoseNanos.clear();
        playerMarkers.clear();
        seekerTicks.clear();
        seekerResultCache.clear();
        physicalEntitySurfaceStates.clear();
        trajectoryHistory.clear();
        sensorLatencyTracker.clear();
        radarJammers.clear();
        radarTargetAttributes.clear();
        radarTargetMemory.clear();
        terrainChunks.clear();
        terrainLiveChunks.clear();
        terrainDiskAbsenceCache.clear();
        terrainRegionsResident.clear();
        terrainHeightField = FlatHeightField.empty();
        terrainChunkChangeVersions.clear();
        dynamicVersion.incrementAndGet();
        radarVersion.incrementAndGet();
        radarTargetCache = null;
        radarVisibilityCache.clear();
        radarScanScheduler.clear();
        clearGameplayRadars();
        radarDataLink.clear();
        eventBus.clear();
        markTerrainChanged();
    }

    public void clearDynamic() {
        boolean changed = !blocks.isEmpty()
                || !glowingBoxes.isEmpty()
                || !physicalEntities.isEmpty()
                || !volumetricThermalSources.isEmpty()
                || !omniThermalSources.isEmpty()
                || !radarSignatures.isEmpty()
                || !radarDecoySources.isEmpty()
                || !irDecoySources.isEmpty()
                || !physicalEntityShapes.isEmpty()
                || !physicalEntitySurfaceStates.isEmpty()
                || !playerMarkers.isEmpty();
        blocks.clear();
        glowingBoxes.clear();
        physicalEntities.clear();
        dynamicIndexItemCache.clear();
        volumetricThermalSources.clear();
        omniThermalSources.clear();
        boolean clearedRadar = !radarSignatures.isEmpty()
                || !radarJammers.isEmpty()
                || !radarTargetAttributes.isEmpty();
        radarSignatures.clear();
        radarSignatureProxyEntities.clear();
        radarDecoySources.clear();
        radarDecoyWriteNanos.clear();
        irDecoySources.clear();
        irDecoyWriteNanos.clear();
        physicalEntityShapes.clear();
        physicalEntityPoseNanos.clear();
        playerMarkers.clear();
        seekerTicks.clear();
        seekerResultCache.clear();
        physicalEntitySurfaceStates.clear();
        trajectoryHistory.clear();
        sensorLatencyTracker.clear();
        radarJammers.clear();
        radarTargetAttributes.clear();
        radarTargetMemory.clear();
        radarScanScheduler.clear();
        clearGameplayRadars();
        if (changed) {
            markDynamicChanged();
        }
        if (clearedRadar) {
            markRadarChanged();
        }
    }

    public OcclusionBatchResult queryOcclusionBatch(OcclusionBatchInput input) {
        Objects.requireNonNull(input, "input");
        return propagationServiceSnapshot().traceOcclusionBatch(
                input.rays(), input.opaqueThreshold()
        );
    }

    public PropagationBatchResult queryPropagationBatch(List<PropagationRay> rays) {
        Objects.requireNonNull(rays, "rays");
        return propagationServiceSnapshot().traceBatch(List.copyOf(rays));
    }

    public List<PropagationSurfaceHit> querySurfaceBatch(List<PropagationRay> rays) {
        Objects.requireNonNull(rays, "rays");
        return propagationServiceSnapshot().traceSurfaceBatch(List.copyOf(rays));
    }

    public PropagationHit tracePropagation(PropagationRay ray) {
        return propagationServiceSnapshot().traceFirst(Objects.requireNonNull(ray, "ray"));
    }

    public PropagationSurfaceHit tracePropagationSurface(PropagationRay ray) {
        return propagationServiceSnapshot().traceFirstSurface(
                Objects.requireNonNull(ray, "ray")
        );
    }

    public PropagationPathResult traceSignalPath(
            PropagationRay ray,
            SensorBand band,
            int maxTransmissionLayers
    ) {
        return propagationServiceSnapshot().traceSignalPath(
                Objects.requireNonNull(ray, "ray"), band, maxTransmissionLayers
        );
    }

    public IrSeekerFrameResult queryIrSeekerFrame(IrSeekerFrameQuery query) {
        Objects.requireNonNull(query, "query");
        return queryIrSeekerFrames(List.of(query)).get(0);
    }

    public List<IrSeekerFrameResult> queryIrSeekerFrames(List<IrSeekerFrameQuery> queries) {
        Objects.requireNonNull(queries, "queries");
        if (queries.isEmpty()) {
            return List.of();
        }
        long captureNanos = System.nanoTime();
        SensorFrameContext context = sensorFrameContext(captureNanos, true, false);
        long[] predictedLatency = predictedLatencies(queries);
        List<IrSeekerFrameResult> results = queryIrSeekerFrames(queries, context, predictedLatency);
        long completedNanos = System.nanoTime();
        return attachIrTiming(queries, results, captureNanos, completedNanos, predictedLatency);
    }

    private List<IrSeekerFrameResult> queryIrSeekerFrames(
            List<IrSeekerFrameQuery> queries,
            SensorFrameContext context,
            long[] predictedLatency
    ) {
        if (queries.isEmpty()) {
            return List.of();
        }
        // One probe-cloud cache per batch: every query in the batch shares this capture
        // snapshot, so each entity's seeker-independent probe geometry is computed once.
        IrProbeCloudCache probeClouds = new IrProbeCloudCache();
        // Divide seekers by the actual pool size; each worker processes its group in order.
        return LodParallelism.mapOrderedCostAwareByWorker(
                queries,
                8,
                COST_AWARE_PARALLEL ? query -> (query.width() * query.height() + 512) / 256 : null,
                LodParallelism.workerCount() * 2,
                (index, query) -> queryIrSeekerFrame(
                        query,
                        context.signalTargets(),
                        context.propagation(),
                        new IrLatencyCompensation(
                                trajectoryHistory,
                                context.captureNanos(),
                                predictedLatency[index]
                        ),
                        probeClouds
                )
        );
    }

    private static IrSeekerFrameResult queryIrSeekerFrame(
            IrSeekerFrameQuery query,
            SignalTargetIndex targetIndex,
            GeometryPropagationService propagation,
            IrLatencyCompensation compensation,
            IrProbeCloudCache probeClouds
    ) {
        return IrSeekerFrameQueryEngine.query(
                query,
                targetIndex,
                propagation,
                compensation,
                probeClouds
        );
    }

    public SeekerSearchResult searchSeeker(SeekerQuery query) {
        Objects.requireNonNull(query, "query");
        long tick = seekerTicks.computeIfAbsent(query.seekerId(), ignored -> new AtomicLong()).incrementAndGet();
        long queryWorldVersion = version.get();
        long queryTerrainVersion = terrainVersion.get();
        long queryDynamicVersion = dynamicVersion.get();
        if (hasMovingPhysicalEntities()) {
            seekerResultCache.clear();
        }
        return SeekerSearch.search(
                worldId,
                query,
                signalTargetIndex(),
                terrainOcclusionIndex(),
                dynamicOcclusionIndex(),
                seekerResultCache,
                tick,
                queryWorldVersion,
                queryTerrainVersion,
                queryDynamicVersion
        );
    }

    public RenderedLodWorldSnapshot renderSnapshot(int faceResolution) {
        return renderSnapshot(faceResolution, true);
    }

    public RenderedLodWorldSnapshot renderSnapshot(int faceResolution, boolean includeTerrain) {
        long nowNanos = System.nanoTime();
        List<PhysicalCubeEntity> rendered = new ArrayList<>(
                blocks.size() + glowingBoxes.size() + physicalEntities.size()
                        + volumetricThermalSources.size()
        );
        blocks.forEach((position, block) -> rendered.add(PhysicalCubeEntity.fromLodBlock(
                "lod:block:" + position.x() + ":" + position.y() + ":" + position.z(),
                blockBounds(position),
                block,
                faceResolution
        )));
        glowingBoxes.values().forEach(box -> rendered.add(box.toPhysicalCube(faceResolution)));
        physicalEntities.values().forEach(entity -> rendered.add(effectivePhysicalEntity(entity, nowNanos)));
        volumetricThermalSources.values().forEach(
                source -> rendered.add(source.toRenderEntity(faceResolution))
        );
        rendered.sort(Comparator
                .comparingInt(LodWorld::renderPriority)
                .thenComparing(PhysicalCubeEntity::entityId));
        List<LodTerrainCell> terrain = includeTerrain ? new ArrayList<>() : List.of();
        if (includeTerrain && terrainPages!=null) {
            terrain.addAll(terrainCellsPage(0,0,Double.POSITIVE_INFINITY,Integer.MAX_VALUE).cells());
        } else if (includeTerrain) {
            for (LodTerrainChunk chunk : terrainChunks.values()) {
                terrain.addAll(chunk.cells());
            }
        }
        if (includeTerrain) {
            terrain.sort(Comparator
                    .comparingInt(LodTerrainCell::chunkX)
                    .thenComparingInt(LodTerrainCell::chunkZ)
                    .thenComparingInt(LodTerrainCell::localCellX)
                    .thenComparingInt(LodTerrainCell::cellY)
                    .thenComparingInt(LodTerrainCell::localCellZ));
        }
        List<LodPlayerMarker> players = new ArrayList<>(playerMarkers.values());
        players.sort(Comparator.comparing(LodPlayerMarker::name).thenComparing(LodPlayerMarker::playerId));
        return new RenderedLodWorldSnapshot(
                worldId,
                version.get(),
                rendered,
                terrain,
                terrain.size(),
                players,
                blocks.size(),
                glowingBoxes.size(),
                physicalEntities.size(),
                volumetricThermalSources.size(),
                playerMarkers.size()
        );
    }

    public LodTerrainSnapshot.Page terrainCellsPage(double x, double z, double radius, int maxCells) {
        if (maxCells <= 0) {
            return new LodTerrainSnapshot.Page(List.of(), false);
        }
        List<LodTerrainCell> selected = new ArrayList<>(Math.min(4096,maxCells));
        if (terrainPages!=null) {
            var pages=terrainPages;
            boolean[] more={false};
            pages.capture().tree.visit((cx,cz,p) -> {
                if (more[0] || p.data()==null || p.min()>p.max()) return;
                if (Math.abs(cx*16.0+8-x)>radius+8 || Math.abs(cz*16.0+8-z)>radius+8) return;
                for (var cell : TerrainLegacy.reduce(worldId,cx,cz,p.data()).cells()) {
                    if (!terrainCellInRange(cell,x,z,radius)) continue;
                    if (selected.size()==maxCells) { more[0]=true; break; }
                    selected.add(cell);
                }
            });
            return new LodTerrainSnapshot.Page(selected,more[0]);
        }
        boolean truncated = false;
        Iterable<LodTerrainCell> candidates = terrainCellCandidates(x, z, radius);
        for (LodTerrainCell cell : candidates) {
            if (!terrainCellInRange(cell, x, z, radius)) {
                continue;
            }
            if (selected.size() >= maxCells) {
                truncated = true;
                break;
            }
            selected.add(cell);
        }
        selected.sort(Comparator
                .comparingInt(LodTerrainCell::chunkX)
                .thenComparingInt(LodTerrainCell::chunkZ)
                .thenComparingInt(LodTerrainCell::localCellX)
                .thenComparingInt(LodTerrainCell::cellY)
                .thenComparingInt(LodTerrainCell::localCellZ));
        return new LodTerrainSnapshot.Page(selected, truncated);
    }

    public LodTerrainSnapshot.ChunkInfoPage terrainChunkInfoPage(double x, double z, double radius, int maxChunks) {
        if (maxChunks <= 0) {
            return new LodTerrainSnapshot.ChunkInfoPage(List.of(), false);
        }
        if (terrainPages!=null) return terrainPages.infos(x,z,radius,maxChunks,true);
        List<LodTerrainSnapshot.ChunkInfo> selected = new ArrayList<>();
        Iterable<LodTerrainChunk> candidates = terrainChunkCandidates(x, z, radius);
        for (LodTerrainChunk chunk : candidates) {
            if (!terrainChunkInRange(chunk, x, z, radius)) {
                continue;
            }
            String key = terrainChunkKey(chunk.chunkX(), chunk.chunkZ());
            selected.add(new LodTerrainSnapshot.ChunkInfo(
                    chunk.chunkX(),
                    chunk.chunkZ(),
                    chunk.version(),
                    terrainChunkChangeVersions.getOrDefault(key, 0L),
                    chunk.cells().size()
            ));
        }
        selected.sort(Comparator
                .comparingDouble((LodTerrainSnapshot.ChunkInfo info) -> terrainChunkDistanceSq(info, x, z))
                .thenComparingInt(LodTerrainSnapshot.ChunkInfo::chunkX)
                .thenComparingInt(LodTerrainSnapshot.ChunkInfo::chunkZ));
        boolean truncated = selected.size() > maxChunks;
        if (truncated) {
            selected = new ArrayList<>(selected.subList(0, maxChunks));
        }
        return new LodTerrainSnapshot.ChunkInfoPage(selected, truncated);
    }

    public Optional<LodTerrainChunk> terrainChunk(int chunkX, int chunkZ) {
        if (terrainPages!=null) return terrainPages.legacyView(chunkX,chunkZ,false);
        return Optional.ofNullable(terrainChunks.get(terrainChunkKey(chunkX, chunkZ)));
    }

    public Optional<LodTerrainChunk> terrainChunk(int chunkX, int chunkZ, boolean full, LodTerrainFileStore store) {
        if (terrainPages!=null) {
            var reduced=terrainPages.legacyView(chunkX,chunkZ,true);
            return full ? reduced : reduced.map(c -> LodTerrainShell.extract(c,(x,z) -> Optional.empty()));
        }
        if (full) {
            return store.load(worldId, chunkX, chunkZ).or(() -> terrainChunk(chunkX, chunkZ));
        }
        return terrainChunk(chunkX, chunkZ).or(() -> store.load(worldId, chunkX, chunkZ)
                .map(chunk -> terrainShell(chunk, store)));
    }

    public int blockCount() {
        return blocks.size();
    }

    public int glowingBoxCount() {
        return glowingBoxes.size();
    }

    public int omniThermalSourceCount() {
        return omniThermalSources.size();
    }

    public int physicalEntityCount() {
        return physicalEntities.size();
    }

    public float physicalEntityTotalThermalSignal() {
        float signal = 0.0f;
        for (PhysicalCubeEntity entity : physicalEntities.values()) {
            signal += entity.totalThermalSignal();
        }
        return signal;
    }

    public int zeroThermalSignalPhysicalEntityCount() {
        int count = 0;
        for (PhysicalCubeEntity entity : physicalEntities.values()) {
            if (entity.totalThermalSignal() <= 0.0f) {
                count++;
            }
        }
        return count;
    }

    public int volumetricThermalSourceCount() {
        return volumetricThermalSources.size();
    }

    public int playerMarkerCount() {
        return playerMarkers.size();
    }

    public int terrainChunkCount() {
        return terrainPages==null ? terrainChunks.size() : terrainPages.count(Integer.MAX_VALUE,true);
    }

    public int terrainCellCount() {
        if (terrainPages!=null) return terrainPages.residentBricks();
        int count = 0;
        for (LodTerrainChunk chunk : terrainChunks.values()) {
            count += chunk.cells().size();
        }
        return count;
    }

    /** Highest occupied terrain surface near an XZ position, or NaN when no terrain is loaded there. */
    public double terrainTopY(double worldX, double worldZ, double searchRadius) {
        TerrainStore store = terrainPages;
        if (store != null) {
            var tree = store.capture().tree;
            int cx = (int)Math.floor(worldX), cz = (int)Math.floor(worldZ);
            int radius = (int)Math.ceil(Math.max(0,searchRadius));
            int highest = Integer.MIN_VALUE;
            for (int z=cz-radius;z<=cz+radius;z++) for (int x=cx-radius;x<=cx+radius;x++) {
                var p=tree.page(x>>4,z>>4);
                if (p==null || p.max()<=highest) continue;
                if (p.data()==null) { store.prefetch(x>>4,z>>4); continue; }
                for (int y=p.max();y>=p.min() && y>highest;y--) {
                    int m=p.data().material(x,y,z);
                    if (m>0 && m<=3) { highest=y; break; }
                }
            }
            return highest==Integer.MIN_VALUE ? Double.NaN : highest+1.0;
        }
        FlatHeightField field = terrainHeightField;
        if (field.isEmpty() || !Double.isFinite(worldX) || !Double.isFinite(worldZ)) {
            return Double.NaN;
        }
        int centerSubX = (int) Math.floor(worldX / 2.0);
        int centerSubZ = (int) Math.floor(worldZ / 2.0);
        int radiusSubcells = Math.max(0, (int) Math.ceil(Math.max(0.0, searchRadius) / 2.0));
        int highestSubY = Integer.MIN_VALUE;
        for (int subZ = centerSubZ - radiusSubcells; subZ <= centerSubZ + radiusSubcells; subZ++) {
            for (int subX = centerSubX - radiusSubcells; subX <= centerSubX + radiusSubcells; subX++) {
                int columnHandle = field.colIndex(subX, subZ);
                if (columnHandle < 0) {
                    continue;
                }
                short terrainMax = field.terrainYMaxAt(columnHandle);
                if (terrainMax != FlatHeightField.NO_TERRAIN) {
                    highestSubY = Math.max(highestSubY, terrainMax);
                }
                short overhangMax = field.overhangMaxAt(columnHandle);
                if (overhangMax != FlatHeightField.NO_OVERHANG_MAX) {
                    highestSubY = Math.max(highestSubY, overhangMax);
                }
            }
        }
        return highestSubY == Integer.MIN_VALUE ? Double.NaN : (highestSubY + 1) * 2.0;
    }

    /** Installs an already compacted field for large deterministic simulation benchmarks. */
    public void replaceTerrainHeightFieldForSimulation(FlatHeightField heightField) {
        terrainChunks.clear();
        terrainRegionsResident.clear();
        terrainHeightField = Objects.requireNonNull(heightField, "heightField");
        terrainOcclusionCache = null;
        terrainChunkChangeVersions.clear();
        markTerrainChanged();
    }

    private SensorFrameContext sensorFrameContext(
            long captureNanos,
            boolean includeSignalTargets,
            boolean includeRadarTargets
    ) {
        while (true) {
            long queryWorldVersion = version.get();
            long queryTerrainVersion = terrainVersion.get();
            long queryDynamicVersion = dynamicVersion.get();
            long queryRadarVersion = radarVersion.get();
            long querySensorNoiseSeed = sensorNoiseSeed;
            boolean movingPhysicalEntities = hasMovingPhysicalEntities();

            if (!movingPhysicalEntities) {
                List<PhysicalCubeEntity> physicalSnapshot = physicalEntitySnapshot();
                for (PhysicalCubeEntity entity : physicalSnapshot) {
                    trajectoryHistory.record(entity, captureNanos);
                }
                HybridTerrainIndex terrain = terrainOcclusionIndex();
                DynamicOcclusionIndex dynamic = dynamicOcclusionIndex();
                SignalTargetIndex signals = includeSignalTargets
                        ? signalTargetIndex()
                        : SignalTargetIndex.empty();
                RadarTargetIndex radar = includeRadarTargets
                        ? radarTargetIndex()
                        : RadarTargetIndex.empty();
                if (queryWorldVersion == version.get()
                        && queryTerrainVersion == terrainVersion.get()
                        && queryDynamicVersion == dynamicVersion.get()
                        && queryRadarVersion == radarVersion.get()
                        && querySensorNoiseSeed == sensorNoiseSeed) {
                    GeometryPropagationService propagation = new GeometryPropagationService(
                            terrain,
                            dynamic,
                            queryWorldVersion,
                            queryTerrainVersion,
                            queryDynamicVersion,
                            sensorMaterials,
                            querySensorNoiseSeed
                    );
                    return new SensorFrameContext(
                            captureNanos,
                            queryRadarVersion,
                            propagation,
                            signals,
                            radar,
                            true
                    );
                }
                captureNanos = System.nanoTime();
                continue;
            }

            List<PhysicalCubeEntity> physicalSnapshot = new ArrayList<>(physicalEntities.size());
            long phaseStart = CAPTURE_DEBUG_TIMING ? System.nanoTime() : 0L;
            for (PhysicalCubeEntity entity : physicalEntities.values()) {
                PhysicalCubeEntity effective = effectivePhysicalEntity(entity, captureNanos);
                physicalSnapshot.add(effective);
                trajectoryHistory.record(effective, captureNanos);
            }
            physicalSnapshot = List.copyOf(physicalSnapshot);
            long effectiveNanos = CAPTURE_DEBUG_TIMING ? System.nanoTime() : 0L;

            List<PhysicalCubeEntity> sceneSnapshot = new ArrayList<>(
                    blocks.size() + glowingBoxes.size() + physicalSnapshot.size()
            );
            addBlockEntities(sceneSnapshot);
            for (GlowingCollisionBox box : glowingBoxes.values()) {
                sceneSnapshot.add(box.toPhysicalCube(SIGNAL_TEXTURE_RESOLUTION));
            }
            sceneSnapshot.addAll(physicalSnapshot);
            sceneSnapshot = List.copyOf(sceneSnapshot);
            long sceneNanos = CAPTURE_DEBUG_TIMING ? System.nanoTime() : 0L;

            HybridTerrainIndex terrain = terrainOcclusionIndex();
            long terrainNanos = CAPTURE_DEBUG_TIMING ? System.nanoTime() : 0L;
            DynamicOcclusionIndex dynamic = sceneSnapshot.isEmpty()
                    ? DynamicOcclusionIndex.empty()
                    : DynamicOcclusionIndex.build(sceneSnapshot, dynamicIndexItemCache);
            long dynamicNanos = CAPTURE_DEBUG_TIMING ? System.nanoTime() : 0L;
            SignalTargetIndex signals;
            if (!includeSignalTargets) {
                signals = SignalTargetIndex.empty();
            } else {
                signals = sceneSnapshot.isEmpty()
                        && volumetricThermalSources.isEmpty()
                        && omniThermalSources.isEmpty()
                        && irDecoySources.isEmpty()
                        ? SignalTargetIndex.empty()
                        : SignalTargetIndex.build(
                                sceneSnapshot,
                                List.copyOf(volumetricThermalSources.values()),
                                List.copyOf(omniThermalSources.values()),
                                List.copyOf(irDecoySources.values()),
                                queryDynamicVersion,
                                sensorMaterials
                        );
            }
            long signalNanos = CAPTURE_DEBUG_TIMING ? System.nanoTime() : 0L;
            RadarTargetIndex radar;
            if (!includeRadarTargets) {
                radar = RadarTargetIndex.empty();
            } else {
                radar = physicalSnapshot.isEmpty() && radarDecoySources.isEmpty()
                        ? RadarTargetIndex.empty()
                        : RadarTargetIndex.build(
                                physicalSnapshot, Map.copyOf(radarSignatures), sensorMaterials,
                                List.copyOf(radarDecoySources.values()),
                                Map.copyOf(radarTargetAttributes),
                                List.copyOf(radarJammers.values())
                        );
            }
            long radarNanos = CAPTURE_DEBUG_TIMING ? System.nanoTime() : 0L;
            if (CAPTURE_DEBUG_TIMING) {
                System.out.printf(java.util.Locale.ROOT,
                        "CAPTURE_TIMING entities=%d effectiveMs=%.3f sceneMs=%.3f terrainMs=%.3f dynamicMs=%.3f signalMs=%.3f radarMs=%.3f%n",
                        sceneSnapshot.size(),
                        (effectiveNanos - phaseStart) / 1_000_000.0,
                        (sceneNanos - effectiveNanos) / 1_000_000.0,
                        (terrainNanos - sceneNanos) / 1_000_000.0,
                        (dynamicNanos - terrainNanos) / 1_000_000.0,
                        (signalNanos - dynamicNanos) / 1_000_000.0,
                        (radarNanos - signalNanos) / 1_000_000.0);
            }

            if (queryWorldVersion == version.get()
                    && queryTerrainVersion == terrainVersion.get()
                    && queryDynamicVersion == dynamicVersion.get()
                    && queryRadarVersion == radarVersion.get()
                    && querySensorNoiseSeed == sensorNoiseSeed) {
                GeometryPropagationService propagation = new GeometryPropagationService(
                        terrain,
                        dynamic,
                        queryWorldVersion,
                        queryTerrainVersion,
                        queryDynamicVersion,
                        sensorMaterials,
                        querySensorNoiseSeed
                );
                return new SensorFrameContext(
                        captureNanos,
                        queryRadarVersion,
                        propagation,
                        signals,
                        radar,
                        false
                );
            }
            captureNanos = System.nanoTime();
        }
    }

    private long[] predictedLatencies(List<IrSeekerFrameQuery> queries) {
        long[] predicted = new long[queries.size()];
        for (int i = 0; i < queries.size(); i++) {
            predicted[i] = sensorLatencyTracker.predicted(queries.get(i).seekerId());
        }
        return predicted;
    }

    private List<IrSeekerFrameResult> attachIrTiming(
            List<IrSeekerFrameQuery> queries,
            List<IrSeekerFrameResult> results,
            long captureNanos,
            long completedNanos,
            long[] predictedLatency
    ) {
        if (results.isEmpty()) {
            return List.of();
        }
        long fullLatency = Math.max(0L, completedNanos - captureNanos);
        List<IrSeekerFrameResult> timed = new ArrayList<>(results.size());
        for (int i = 0; i < results.size(); i++) {
            IrSeekerFrameQuery query = queries.get(i);
            sensorLatencyTracker.observe(query.seekerId(), fullLatency);
            timed.add(results.get(i).withTiming(new IrFrameTiming(
                    captureNanos,
                    completedNanos,
                    fullLatency,
                    predictedLatency[i]
            )));
        }
        return List.copyOf(timed);
    }

    private GeometryPropagationService propagationServiceSnapshot() {
        while (true) {
            long queryWorldVersion = version.get();
            long queryTerrainVersion = terrainVersion.get();
            long queryDynamicVersion = dynamicVersion.get();
            long querySensorNoiseSeed = sensorNoiseSeed;
            HybridTerrainIndex terrainIndex = terrainOcclusionIndex();
            DynamicOcclusionIndex dynamicIndex = dynamicOcclusionIndex();
            if (queryWorldVersion == version.get()
                    && queryTerrainVersion == terrainVersion.get()
                    && queryDynamicVersion == dynamicVersion.get()
                    && querySensorNoiseSeed == sensorNoiseSeed) {
                return new GeometryPropagationService(
                        terrainIndex,
                        dynamicIndex,
                        queryWorldVersion,
                        queryTerrainVersion,
                        queryDynamicVersion,
                        sensorMaterials,
                        querySensorNoiseSeed
                );
            }
        }
    }

    public RadarQueryResult queryRadar(RadarQuery query) {
        Objects.requireNonNull(query, "query");
        return queryRadars(List.of(query)).get(0);
    }

    public List<RadarQueryResult> queryRadars(List<RadarQuery> queries) {
        Objects.requireNonNull(queries, "queries");
        if (queries.isEmpty()) {
            return List.of();
        }
        return querySensorFrame(queries, List.of()).radarResults();
    }

    /** Executes radar and IR against one immutable geometry/target snapshot. */
    public SensorFrameBatchResult querySensorFrame(
            List<RadarQuery> radarQueries,
            List<IrSeekerFrameQuery> infraredQueries
    ) {
        Objects.requireNonNull(radarQueries, "radarQueries");
        Objects.requireNonNull(infraredQueries, "infraredQueries");
        long captureNanos = System.nanoTime();
        SensorFrameContext context = sensorFrameContext(
                captureNanos,
                !infraredQueries.isEmpty(),
                !radarQueries.isEmpty()
        );
        long indexReadyNanos = System.nanoTime();

        List<RadarQueryResult> radarResults = queryRadars(radarQueries, context);
        long radarCompletedNanos = System.nanoTime();

        long[] predictedLatency = predictedLatencies(infraredQueries);
        List<IrSeekerFrameResult> infraredResults = queryIrSeekerFrames(
                infraredQueries, context, predictedLatency
        );
        long irCompletedNanos = System.nanoTime();
        long outputNanos = irCompletedNanos;
        infraredResults = attachIrTiming(
                infraredQueries, infraredResults, captureNanos, outputNanos, predictedLatency
        );
        return new SensorFrameBatchResult(
                radarResults,
                infraredResults,
                new SensorFrameTiming(
                        captureNanos,
                        indexReadyNanos,
                        radarCompletedNanos,
                        irCompletedNanos,
                        outputNanos
                )
        );
    }

    /**
     * Feeds the real consumer/display delivery timestamp back into the next-frame predictor.
     * Callers should pass {@link IrFrameTiming#captureNanos()} from the delivered frame.
     */
    public void recordIrOutputDelivery(String seekerId, long captureNanos, long deliveredNanos) {
        Objects.requireNonNull(seekerId, "seekerId");
        if (captureNanos <= 0L || deliveredNanos < captureNanos) {
            return;
        }
        sensorLatencyTracker.observe(seekerId, deliveredNanos - captureNanos);
    }

    public void recordRadarOutputDelivery(String radarId, long captureNanos, long deliveredNanos) {
        Objects.requireNonNull(radarId, "radarId");
        if (captureNanos <= 0L || deliveredNanos < captureNanos) {
            return;
        }
        sensorLatencyTracker.observe(radarId, deliveredNanos - captureNanos);
    }

    public Optional<RadarTargetState> predictRadarTargetForDelivery(
            String radarId,
            String targetId,
            long deliveredNanos
    ) {
        return new RadarLatencyCompensation(sensorLatencyTracker, radarTargetMemory)
                .predictAtDelivery(radarId, targetId, deliveredNanos);
    }

    private List<RadarQueryResult> queryRadars(
            List<RadarQuery> queries,
            SensorFrameContext context
    ) {
        if (queries.isEmpty()) {
            return List.of();
        }
        List<RadarQuery> snapshot = List.copyOf(queries);
        return LodParallelism.mapOrderedCostAware(
                snapshot,
                8,
                8,
                COST_AWARE_PARALLEL ? query -> (query.maxOcclusionRays() + 512) / 256 : null,
                LodParallelism.workerCount() * 2,
                (index, query) -> RadarQueryEngine.query(
                        Objects.requireNonNull(query, "query"),
                        context.radarTargets(),
                        context.propagation(),
                        context.radarVersion(),
                        radarVisibilityCache,
                        context.progressiveRadarCache()
                )
        );
    }

    public RadarScanResult scanRadar(RadarScanRequest request) {
        Objects.requireNonNull(request, "request");
        return radarScanScheduler.scan(request, () -> queryRadar(request.query()));
    }

    public Optional<RadarTargetState> radarTargetState(String targetId) {
        Objects.requireNonNull(targetId, "targetId");
        return radarTargetIndex().target(targetId).map(target -> RadarTargetState.from(
                target, radarTargetAttributes.getOrDefault(
                        targetId, RadarTargetAttributes.UNKNOWN
                )
        ));
    }

    public RadarTargetMemory radarTargetMemory() {
        return radarTargetMemory;
    }

    public SearchRadarFrame updateSearchRadar(SearchRadarRequest request) {
        Objects.requireNonNull(request, "request");
        SearchRadarController controller = searchRadarControllers.compute(
                request.platform().radarId(),
                (ignored, existing) -> existing != null && existing.profile().equals(request.profile())
                        ? existing : new SearchRadarController(request.profile(), radarTargetMemory)
        );
        RadarFrameAccess frame = new RadarFrameAccess();
        SearchRadarFrame result = controller.update(request, frame::query);
        // A search sweep is a real emission: record it so RWR receivers see the sweep even
        // though the search radar never locks a single target. The recorded direction is the
        // current sweep pointing, not the platform nose, so a marked RWR antenna is only hit
        // while the beam is actually crossing it.
        recordRadarEmission(new RadarEmission(
                request.platform().radarId(),
                request.platform().origin(),
                RadarBeamPointing.of(
                        request.platform().forward(),
                        request.platform().up(),
                        result.scanAzimuthRadians(),
                        result.scanElevationRadians()
                ),
                request.profile().transmitPower(),
                request.profile().wavelength(),
                request.profile().operatingMode(),
                false,
                request.profile().acquisitionHalfAngleRadians(),
                emitterFaction(request.platform().sourceEntityId()),
                request.platform().sourceEntityId(),
                result.timestampNanos()
        ));
        return result;
    }

    public FireControlRadarResult updateFireControlRadar(FireControlRadarRequest request) {
        Objects.requireNonNull(request, "request");
        FireControlRadarController controller = fireControlRadarControllers.compute(
                request.platform().radarId(),
                (ignored, existing) -> existing != null && existing.profile().equals(request.profile())
                        ? existing : new FireControlRadarController(request.profile(), radarTargetMemory, this::iffPolicy)
        );
        RadarFrameAccess frame = new RadarFrameAccess();
        FireControlRadarResult result = controller.update(request, frame::target, frame::query);
        boolean locked = result.mode()
                == com.verr1.simlib.core.radar.GameplayRadarMode.SINGLE_TARGET_TRACK;
        String lockedTargetId = locked && result.track() != null
                ? result.track().targetId() : null;
        if (lockedTargetId != null
                && vetoRadarLock(fireControlLockTargets, request.platform().radarId(),
                        lockedTargetId, result.track(), result.timestampNanos())) {
            // Downstream lock veto: drop the controller's internal lock so it must
            // re-acquire, suppress the edge event and the data-link uplink, and hand the
            // caller a lock-free result; the emission below is then recorded non-locking.
            controller.clear();
            locked = false;
            lockedTargetId = null;
            result = lockVetoedFireControlResult(result);
        }
        emitLockTransition(
                fireControlLockTargets, request.platform().radarId(),
                lockedTargetId, result.track(), result.timestampNanos()
        );
        if (locked && result.track() != null) {
            // The fire-control data link: a closed lock uplinks the target's world-space
            // track onto the shared information platform, where seekerless missile data
            // terminals (and anything else interested) can tune in by target id. Stale
            // cleanup rides on the request's OWN clock (logical clocks stay consistent).
            radarDataLink.pruneStale(request.platform().timestampNanos());
            RadarTrack lockedTrack = result.track();
            RadarTargetState uplink = frame.target(lockedTrack.targetId()).orElse(null);
            if (uplink != null) {
                radarDataLink.publish(new DataLinkMessage(
                        request.platform().radarId(),
                        uplink.targetId(),
                        uplink.position(),
                        uplink.velocity(),
                        lockedTrack.confidence(),
                        result.timestampNanos()
                ));
            }
        }
        // The illumination flag reflects a live transmit beam on the track, not the
        // demodulated lock state: during a short fade the controller coasts but the
        // illumination pattern still beams the predicted LOS every update, so a SARH
        // seeker riding this beam must keep seeing the splash through brief eclipses
        // (e.g. its own missile body crossing the launcher's beam right after launch).
        boolean illuminating = result.track() != null && (locked
                || result.mode() == com.verr1.simlib.core.radar.GameplayRadarMode.COAST);
        recordRadarEmission(new RadarEmission(
                request.platform().radarId(),
                request.platform().origin(),
                trackPointing(request.platform(), result.track()),
                request.profile().transmitPower(),
                request.profile().wavelength(),
                request.profile().operatingMode(),
                illuminating,
                illuminating
                        ? request.profile().trackBeamHalfAngleRadians()
                        : request.profile().acquisitionHalfAngleRadians(),
                emitterFaction(request.platform().sourceEntityId()),
                request.platform().sourceEntityId(),
                result.timestampNanos()
        ));
        return result;
    }

    public SemiActiveRadarSeekerResult updateSemiActiveRadarSeeker(SemiActiveRadarSeekerRequest request) {
        Objects.requireNonNull(request, "request");
        SemiActiveRadarSeekerController controller = semiActiveRadarSeekerControllers.compute(
                request.platform().radarId(),
                (ignored, existing) -> existing != null && existing.profile().equals(request.profile())
                        ? existing : new SemiActiveRadarSeekerController(request.profile(), this::iffPolicy)
        );
        RadarFrameAccess frame = new RadarFrameAccess();
        SemiActiveRadarSeekerResult result = controller.update(request, frame.passiveAccess(request.platform()));
        // Semi-active reception is passive, but the illuminator it follows is an emission:
        // the SARH controller itself does not emit. The hosting fire-control radar's own
        // update already records its emission, so no separate record is needed here.
        return result;
    }

    public PassiveRadarSeekerResult updatePassiveRadarSeeker(PassiveRadarSeekerRequest request) {
        Objects.requireNonNull(request, "request");
        PassiveRadarSeekerController controller = passiveRadarSeekerControllers.compute(
                request.platform().radarId(),
                (ignored, existing) -> existing != null && existing.profile().equals(request.profile())
                        ? existing : new PassiveRadarSeekerController(request.profile(), this::iffPolicy)
        );
        RadarFrameAccess frame = new RadarFrameAccess();
        return controller.update(request, frame.passiveAccess(request.platform()));
    }

    public ActiveRadarSeekerResult updateActiveRadarSeeker(ActiveRadarSeekerRequest request) {
        Objects.requireNonNull(request, "request");
        ActiveRadarSeekerController controller = activeRadarSeekerControllers.compute(
                request.platform().radarId(),
                (ignored, existing) -> existing != null && existing.profile().equals(request.profile())
                        ? existing : new ActiveRadarSeekerController(request.profile(), radarTargetMemory, this::iffPolicy)
        );
        RadarFrameAccess frame = new RadarFrameAccess();
        ActiveRadarSeekerResult result = controller.update(request, frame::target, frame::query);
        if (result.lockedTargetId() != null
                && vetoRadarLock(activeSeekerLockTargets, request.platform().radarId(),
                        result.lockedTargetId(), result.track(), result.timestampNanos())) {
            // Lock veto: same semantics as the fire-control path (see updateFireControlRadar).
            controller.clear();
            result = lockVetoedSeekerResult(result);
        }
        emitLockTransition(
                activeSeekerLockTargets, request.platform().radarId(),
                result.lockedTargetId(), result.track(), result.timestampNanos()
        );
        recordRadarEmission(new RadarEmission(
                request.platform().radarId(),
                request.platform().origin(),
                trackPointing(request.platform(), result.track()),
                request.profile().transmitPower(),
                request.profile().wavelength(),
                request.profile().operatingMode(),
                result.lockedTargetId() != null,
                result.lockedTargetId() != null
                        ? request.profile().trackBeamHalfAngleRadians()
                        : request.profile().acquisitionHalfAngleRadians(),
                emitterFaction(request.platform().sourceEntityId()),
                request.platform().sourceEntityId(),
                result.timestampNanos()
        ));
        return result;
    }

    /**
     * Lazily captures one immutable radar frame for a gameplay-controller update. Target
     * lookups and the eventual radar query therefore observe the same poses and reuse the
     * same propagation/target indices instead of rebuilding them for every callback.
     */
    private final class RadarFrameAccess {
        private SensorFrameContext context;

        Optional<RadarTargetState> target(String targetId) {
            Objects.requireNonNull(targetId, "targetId");
            return context().radarTargets().target(targetId).map(target -> RadarTargetState.from(
                    target, radarTargetAttributes.getOrDefault(
                            targetId, RadarTargetAttributes.UNKNOWN
                    )
            ));
        }

        RadarQueryResult query(RadarQuery query) {
            Objects.requireNonNull(query, "query");
            return queryRadars(List.of(query), context()).get(0);
        }

        private SensorFrameContext context() {
            if (context == null) {
                // The controller serializes updates per radar. Capture only after that
                // lock is acquired so a queued update cannot extrapolate from a stale time.
                long captureNanos = System.nanoTime();
                pruneExpiredDecoys(captureNanos);
                context = sensorFrameContext(captureNanos, false, true);
                radarTargetMemory.pruneStale(context.captureNanos());
                for (RadarTargetIndex.Target target : context.radarTargets().targets()) {
                    radarTargetMemory.observe(
                            "world-capture",
                            RadarTargetState.from(
                                    target, radarTargetAttributes.getOrDefault(
                                            target.entity().entityId(),
                                            RadarTargetAttributes.UNKNOWN
                                    )
                            ),
                            context.captureNanos()
                    );
                }
            }
            return context;
        }

        /** Passive access bundle for SARH/anti-radiation seekers over this frame. */
        PassiveSensorAccess passiveAccess(RadarPlatformState platform) {
            return new PassiveSensorAccess() {
                @Override
                public List<RadarEmission> emissions(long nowNanos) {
                    return radarEmissions(nowNanos);
                }

                @Override
                public Optional<RadarTargetState> target(String targetId) {
                    return RadarFrameAccess.this.target(targetId);
                }

                @Override
                public boolean losClear(Vec3d from, Vec3d to, String ignoreEntityId) {
                    return losClear(from, to, ignoreEntityId, null);
                }

                @Override
                public boolean losClear(
                        Vec3d from, Vec3d to, String ignoreEntityId, String seekerSourceEntityId
                ) {
                    context();
                    return tracePropagation(new PropagationRay(
                            "passive-los", from, to,
                            PropagationFilter.ignoring(ignoreEntityId, seekerSourceEntityId,
                                    OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD)))
                            .occluderType() == OccluderType.NONE;
                }
            };
        }
    }

    public void clearGameplayRadar(String radarId) {
        Objects.requireNonNull(radarId, "radarId");
        SearchRadarController search = searchRadarControllers.remove(radarId);
        FireControlRadarController fireControl = fireControlRadarControllers.remove(radarId);
        ActiveRadarSeekerController seeker = activeRadarSeekerControllers.remove(radarId);
        SemiActiveRadarSeekerController semiActive = semiActiveRadarSeekerControllers.remove(radarId);
        PassiveRadarSeekerController passive = passiveRadarSeekerControllers.remove(radarId);
        if (search != null) search.clear();
        if (fireControl != null) fireControl.clear();
        if (seeker != null) seeker.clear();
        if (semiActive != null) semiActive.clear();
        if (passive != null) passive.clear();
        // Controller removal drops any lock: surface it as an edge event.
        String fireControlTarget = fireControlLockTargets.remove(radarId);
        if (fireControlTarget != null) {
            eventBus.emit(new RadarLockEvent(
                    worldId, System.nanoTime(), radarId, null, fireControlTarget,
                    RadarLockEvent.Phase.LOST, null
            ));
        }
        String seekerTarget = activeSeekerLockTargets.remove(radarId);
        if (seekerTarget != null && !seekerTarget.equals(fireControlTarget)) {
            eventBus.emit(new RadarLockEvent(
                    worldId, System.nanoTime(), radarId, null, seekerTarget,
                    RadarLockEvent.Phase.LOST, null
            ));
        }
        clearSeekerState(radarId);
    }

    /**
     * Drops all per-seeker bookkeeping for one seeker id (search tick counter, latency
     * estimate, cached search contacts). Called when a seeker context is torn down —
     * including controller removal – so long-lived worlds do not accumulate stale ids.
     */
    public void clearSeekerState(String seekerId) {
        Objects.requireNonNull(seekerId, "seekerId");
        seekerTicks.remove(seekerId);
        sensorLatencyTracker.forget(seekerId);
        seekerResultCache.forget(worldId, seekerId);
    }

    public RadarLaunchResult launchRadarWeapon(RadarLaunchRequest request) {
        if (hooks.hasRadarLaunchHooks()) {
            // Cancellable pre-launch permission hook: runs inline on the caller's thread
            // before the weapon enters the chain. The built-in locked/IFF validation in
            // the chain still applies to launches the hook lets through.
            RadarLaunchHook hook = new RadarLaunchHook(
                    worldId, request.weaponId(), request.launcherRadarId(), request.targetId(),
                    request.target(), request.locked(), System.nanoTime()
            );
            if (hooks.fireRadarLaunch(hook)) {
                return new RadarLaunchResult(
                        request.weaponId(), false,
                        hook.cancelReason().isEmpty()
                                ? "canceled by launch hook" : hook.cancelReason(),
                        RadarWeaponState.IDLE
                );
            }
        }
        return radarWeaponChain.requestLaunch(request);
    }

    public RadarWeaponStatus updateRadarWeapon(RadarWeaponGuidanceUpdate update) {
        RadarWeaponState before = radarWeaponChain.status(update.weaponId()).state();
        RadarWeaponStatus status = radarWeaponChain.updateGuidance(update);
        // The fuel-exhaustion settlement happens inside guidance update; surface it once.
        if (isTerminal(status.state()) && !isTerminal(before)) {
            eventBus.emit(new WeaponResolveEvent(
                    worldId, status.lastUpdateNanos(), status.weaponId(),
                    status.targetId(), status.state()
            ));
        }
        return status;
    }

    public RadarWeaponStatus finishRadarWeapon(String weaponId, RadarWeaponState outcome) {
        Object hookPayload = null;
        if (isTerminal(outcome)) {
            RadarWeaponStatus current = radarWeaponChain.status(weaponId);
            if (!isTerminal(current.state())) {
                // Cancellable pre-settlement hook: runs inline on the caller's thread.
                WeaponResolveHook hook = new WeaponResolveHook(
                        worldId, weaponId, current.targetId(), outcome, System.nanoTime()
                );
                if (hooks.fireWeaponResolve(hook)) {
                    return current;
                }
                // The hook may rewrite the terminal outcome and attach an event payload.
                outcome = hook.outcome();
                hookPayload = hook.payload();
            }
        }
        RadarWeaponStatus status = radarWeaponChain.finish(weaponId, outcome);
        if (isTerminal(outcome) && status.state() == outcome) {
            eventBus.emit(new WeaponResolveEvent(
                    worldId, status.lastUpdateNanos(), weaponId,
                    status.targetId(), outcome, hookPayload
            ));
        }
        return status;
    }

    private static boolean isTerminal(RadarWeaponState state) {
        return state == RadarWeaponState.IMPACT
                || state == RadarWeaponState.MISS
                || state == RadarWeaponState.FUEL_EXHAUSTED;
    }

    public java.util.List<RadarWeaponStatus> radarWeaponStatuses() {
        return radarWeaponChain.statuses();
    }

    /** Removes settled weapons whose retention window passed; returns the removed count. */
    public int pruneRadarWeapons(long nowNanos) {
        return radarWeaponChain.pruneCompleted(nowNanos);
    }

    /** Removes target tracks not observed within the retention window; returns the removed count. */
    public int pruneRadarTargetMemory(long nowNanos) {
        return radarTargetMemory.pruneStale(nowNanos);
    }

    /** Shared fire-control data link (information platform) hosted by this world. */
    public RadarDataLink radarDataLink() {
        return radarDataLink;
    }

    /** Freshest non-stale data-link report for one target on this world. */
    public java.util.Optional<DataLinkMessage> radarDataLinkLatest(
            String targetId,
            long nowNanos
    ) {
        return radarDataLink.latest(targetId, nowNanos);
    }

    /** Removes stale data-link reports (link-down entries); returns the removed count. */
    public int pruneRadarDataLink(long nowNanos) {
        return radarDataLink.pruneStale(nowNanos);
    }

    public RadarRwrSensor radarRwrSensor() {
        return radarRwrSensor;
    }

    /**
     * Per-world event bus. Producers inside core only emit; the platform layer drains this
     * bus on the game main thread (tick boundary) and dispatches to its own listeners.
     */
    public SimlibEventBus eventBus() {
        return eventBus;
    }

    /**
     * Synchronous cancellable hooks. Listeners run inline on the caller's thread and must
     * be fast, never block and never call back into core write paths or sensor queries.
     */
    public SimlibHooks hooks() {
        return hooks;
    }

    /** Current IFF policy (default: fixed {@link TargetFaction} enum behavior). */
    public IffPolicy iffPolicy() {
        return iffPolicy;
    }

    /**
     * Compares the radar's locked target with the previous update and emits edge events
     * (ACQUIRED / SWITCHED / LOST) on change. Continuous lock re-emits nothing.
     */
    /**
     * Fires the cancellable pre-commit lock hook when this update is about to commit an
     * ACQUIRED/SWITCHED edge on {@code lockMap}. Returns true when a listener vetoed the
     * commit; LOST edges and steady-state re-reports never fire the hook.
     */
    private boolean vetoRadarLock(
            ConcurrentMap<String, String> lockMap,
            String radarId,
            String lockedTargetId,
            RadarTrack track,
            long timestampNanos
    ) {
        if (!hooks.hasRadarLockHooks()) {
            return false;
        }
        String previous = lockMap.get(radarId);
        if (Objects.equals(previous, lockedTargetId)) {
            return false;
        }
        return hooks.fireRadarLock(new RadarLockHook(
                worldId, radarId, lockedTargetId, previous,
                previous == null ? RadarLockEvent.Phase.ACQUIRED : RadarLockEvent.Phase.SWITCHED,
                track, timestampNanos
        ));
    }

    private static FireControlRadarResult lockVetoedFireControlResult(FireControlRadarResult result) {
        return new FireControlRadarResult(
                result.radarId(),
                com.verr1.simlib.core.radar.GameplayRadarMode.SEARCH,
                result.timestampNanos(), result.updated(),
                null, null, null, result.queryResult(),
                appendStatus(result.status(), "lock vetoed"),
                result.persistentField(), null
        );
    }

    private static ActiveRadarSeekerResult lockVetoedSeekerResult(ActiveRadarSeekerResult result) {
        return new ActiveRadarSeekerResult(
                result.seekerId(),
                com.verr1.simlib.core.radar.GameplayRadarMode.SEEKER_SEARCH,
                result.timestampNanos(), result.updated(),
                null, null, null, result.queryResult(),
                appendStatus(result.status(), "lock vetoed"),
                result.persistentField(), null
        );
    }

    private static String appendStatus(String status, String suffix) {
        return status == null || status.isEmpty() ? suffix : status + " | " + suffix;
    }

    private void emitLockTransition(
            ConcurrentMap<String, String> lockMap,
            String radarId,
            String lockedTargetId,
            RadarTrack track,
            long timestampNanos
    ) {
        String previous = lockMap.get(radarId);
        if (Objects.equals(previous, lockedTargetId)) {
            return;
        }
        if (lockedTargetId == null) {
            lockMap.remove(radarId);
            if (previous != null) {
                eventBus.emit(new RadarLockEvent(
                        worldId, timestampNanos, radarId, null, previous,
                        RadarLockEvent.Phase.LOST, null
                ));
            }
            return;
        }
        lockMap.put(radarId, lockedTargetId);
        eventBus.emit(new RadarLockEvent(
                worldId, timestampNanos, radarId, lockedTargetId, previous,
                previous == null ? RadarLockEvent.Phase.ACQUIRED : RadarLockEvent.Phase.SWITCHED,
                track
        ));
    }

    /**
     * Installs a custom IFF policy for this world (multi-party alliances, dynamic
     * reputation...). Live gameplay controllers consult the policy per update, so the
     * change takes effect immediately; the weapon chain and RWR sensor are switched too.
     */
    public void setIffPolicy(IffPolicy policy) {
        iffPolicy = Objects.requireNonNull(policy, "policy");
        radarWeaponChain.setIffPolicy(policy);
        radarRwrSensor.setIffPolicy(policy);
    }

    public void clearRadarWeapons() {
        radarWeaponChain.clear();
        radarRwrSensor.clear();
        radarEmissions.clear();
        radarRwrReceiverMarkers.clear();
        rwrAlertedEmitters.clear();
    }

    private void clearGameplayRadars() {
        searchRadarControllers.values().forEach(SearchRadarController::clear);
        fireControlRadarControllers.values().forEach(FireControlRadarController::clear);
        activeRadarSeekerControllers.values().forEach(ActiveRadarSeekerController::clear);
        semiActiveRadarSeekerControllers.values().forEach(SemiActiveRadarSeekerController::clear);
        passiveRadarSeekerControllers.values().forEach(PassiveRadarSeekerController::clear);
        searchRadarControllers.clear();
        fireControlRadarControllers.clear();
        activeRadarSeekerControllers.clear();
        semiActiveRadarSeekerControllers.clear();
        passiveRadarSeekerControllers.clear();
        radarDataLink.clear();
        radarWeaponChain.clear();
        radarRwrSensor.clear();
        radarEmissions.clear();
        radarRwrReceiverMarkers.clear();
        fireControlLockTargets.clear();
        activeSeekerLockTargets.clear();
        rwrAlertedEmitters.clear();
    }

    private HybridTerrainIndex terrainOcclusionIndex() {
        long currentTerrainVersion = terrainVersion.get();
        HybridTerrainCache cache = terrainOcclusionCache;
        if (cache != null && cache.version() == currentTerrainVersion) {
            return cache.index();
        }
        synchronized (this) {
            cache = terrainOcclusionCache;
            if (cache != null && cache.version() == currentTerrainVersion) {
                return cache.index();
            }
            HybridTerrainIndex index = terrainPages != null
                    ? new HybridTerrainIndex(terrainPages.capture())
                    : terrainHeightField.isEmpty()
                    ? HybridTerrainIndex.empty()
                    : HybridTerrainIndex.buildFromField(terrainHeightField);
            terrainOcclusionCache = new HybridTerrainCache(currentTerrainVersion, index);
            return index;
        }
    }

    private DynamicOcclusionIndex dynamicOcclusionIndex() {
        long currentDynamicVersion = dynamicVersion.get();
        if (hasMovingPhysicalEntities()) {
            List<PhysicalCubeEntity> dynamicEntities = occludingEntitySnapshot();
            return dynamicEntities.isEmpty()
                    ? DynamicOcclusionIndex.empty()
                    : DynamicOcclusionIndex.build(dynamicEntities, dynamicIndexItemCache);
        }
        DynamicOcclusionCache cache = dynamicOcclusionCache;
        if (cache != null && cache.version() == currentDynamicVersion) {
            return cache.index();
        }
        synchronized (this) {
            cache = dynamicOcclusionCache;
            if (cache != null && cache.version() == currentDynamicVersion) {
                return cache.index();
            }
            List<PhysicalCubeEntity> dynamicEntities = occludingEntitySnapshot();
            DynamicOcclusionIndex index = dynamicEntities.isEmpty()
                    ? DynamicOcclusionIndex.empty()
                    : DynamicOcclusionIndex.build(dynamicEntities, dynamicIndexItemCache);
            dynamicOcclusionCache = new DynamicOcclusionCache(currentDynamicVersion, index);
            return index;
        }
    }

    private SignalTargetIndex signalTargetIndex() {
        long currentDynamicVersion = dynamicVersion.get();
        if (hasMovingPhysicalEntities()) {
            List<PhysicalCubeEntity> signalEntities = signalEntitySnapshot();
            return signalEntities.isEmpty() && volumetricThermalSources.isEmpty()
                    && omniThermalSources.isEmpty() && irDecoySources.isEmpty()
                    ? SignalTargetIndex.empty()
                    : SignalTargetIndex.build(
                            signalEntities,
                            new ArrayList<>(volumetricThermalSources.values()),
                             new ArrayList<>(omniThermalSources.values()),
                             new ArrayList<>(irDecoySources.values()),
                             currentDynamicVersion,
                             sensorMaterials
                    );
        }
        SignalTargetCache cache = signalTargetCache;
        if (cache != null && cache.version() == currentDynamicVersion) {
            return cache.index();
        }
        synchronized (this) {
            cache = signalTargetCache;
            if (cache != null && cache.version() == currentDynamicVersion) {
                return cache.index();
            }
            List<PhysicalCubeEntity> signalEntities = signalEntitySnapshot();
            SignalTargetIndex index = signalEntities.isEmpty()
                    && volumetricThermalSources.isEmpty()
                    && omniThermalSources.isEmpty() && irDecoySources.isEmpty()
                    ? SignalTargetIndex.empty()
                    : SignalTargetIndex.build(
                            signalEntities,
                            new ArrayList<>(volumetricThermalSources.values()),
                             new ArrayList<>(omniThermalSources.values()),
                             new ArrayList<>(irDecoySources.values()),
                             currentDynamicVersion,
                             sensorMaterials
                    );
            signalTargetCache = new SignalTargetCache(currentDynamicVersion, index);
            return index;
        }
    }

    private List<PhysicalCubeEntity> physicalEntitySnapshot() {
        long currentDynamicVersion = dynamicVersion.get();
        if (hasMovingPhysicalEntities()) {
            return movingPhysicalEntitySnapshot();
        }
        PhysicalEntitySnapshotCache cache = physicalEntitySnapshotCache;
        if (cache != null && cache.version() == currentDynamicVersion) {
            return cache.entities();
        }
        synchronized (this) {
            cache = physicalEntitySnapshotCache;
            if (cache != null && cache.version() == currentDynamicVersion) {
                return cache.entities();
            }
            List<PhysicalCubeEntity> snapshot = physicalEntities.isEmpty()
                    ? List.of()
                    : List.copyOf(physicalEntities.values());
            physicalEntitySnapshotCache = new PhysicalEntitySnapshotCache(currentDynamicVersion, snapshot);
            return snapshot;
        }
    }

    private List<PhysicalCubeEntity> signalEntitySnapshot() {
        long nowNanos = System.nanoTime();
        List<PhysicalCubeEntity> entities = new ArrayList<>(
                blocks.size() + glowingBoxes.size() + physicalEntities.size()
        );
        addBlockEntities(entities);
        glowingBoxes.values().forEach(box -> entities.add(box.toPhysicalCube(SIGNAL_TEXTURE_RESOLUTION)));
        physicalEntities.values().forEach(entity -> entities.add(effectivePhysicalEntity(entity, nowNanos)));
        return entities;
    }

    private List<PhysicalCubeEntity> occludingEntitySnapshot() {
        long nowNanos = System.nanoTime();
        List<PhysicalCubeEntity> entities = new ArrayList<>(
                blocks.size() + glowingBoxes.size() + physicalEntities.size()
        );
        addBlockEntities(entities);
        glowingBoxes.values().forEach(box -> entities.add(box.toPhysicalCube(SIGNAL_TEXTURE_RESOLUTION)));
        physicalEntities.values().forEach(entity -> entities.add(effectivePhysicalEntity(entity, nowNanos)));
        return entities;
    }

    private List<PhysicalCubeEntity> movingPhysicalEntitySnapshot() {
        if (physicalEntities.isEmpty()) {
            return List.of();
        }
        long nowNanos = System.nanoTime();
        return physicalEntities.values().stream()
                .map(entity -> effectivePhysicalEntity(entity, nowNanos))
                .toList();
    }

    // Package-private for tests: linear OR angular velocity both count as moving, so a
    // translating entity takes the per-capture extrapolated path instead of a frozen cache.
    boolean hasMovingPhysicalEntities() {
        for (PhysicalCubeEntity entity : physicalEntities.values()) {
            if (hasVelocity(entity.transform())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Test hook: the effective pose a sensor capture at {@code nowNanos} would use for
     * one entity (velocity extrapolation applied), or null when the entity is absent.
     */
    BodyTransformSnapshot effectivePhysicalEntityTransform(String entityId, long nowNanos) {
        PhysicalCubeEntity entity = physicalEntities.get(entityId);
        return entity == null ? null : effectivePhysicalEntity(entity, nowNanos).transform();
    }

    private PhysicalCubeEntity effectivePhysicalEntity(PhysicalCubeEntity entity, long nowNanos) {
        if (!hasVelocity(entity.transform())) {
            return entity;
        }
        BodyTransformSnapshot transform = effectiveTransform(entity, nowNanos);
        // Query snapshots are read-only, so an effective pose can share the world-owned texture.
        return new PhysicalCubeEntity(
                entity.entityId(),
                entity.type(),
                entity.bounds(),
                transform,
                entity.texture(),
                entity.rawFaces(),
                entity.textureLods()
        );
    }

    private BodyTransformSnapshot effectiveTransform(PhysicalCubeEntity entity, long nowNanos) {
        BodyTransformSnapshot transform = entity.transform();
        long poseNanos = physicalEntityPoseNanos.getOrDefault(entity.entityId(), nowNanos);
        // A negative delta means a mixed clock domain (or a future stamp): never
        // extrapolate backwards. An oversized delta means the entity stopped updating
        // (stopped/unloaded): freeze at the cap instead of running away.
        long capNanos = maxExtrapolateNanosOverride >= 0L
                ? maxExtrapolateNanosOverride
                : MAX_EXTRAPOLATE_NANOS;
        long elapsedNanos = Math.min(Math.max(nowNanos - poseNanos, 0L), capNanos);
        double elapsedSeconds = elapsedNanos / 1_000_000_000.0;
        Vec3d position = transform.position();
        if (elapsedSeconds > 0.0) {
            Vec3d linearVelocity = transform.linearVelocity();
            position = new Vec3d(
                    position.x() + linearVelocity.x() * elapsedSeconds,
                    position.y() + linearVelocity.y() * elapsedSeconds,
                    position.z() + linearVelocity.z() * elapsedSeconds
            );
        }
        Matrix3d delta = angularVelocityMatrix(transform.angularVelocity(), elapsedSeconds);
        return BodyTransformSnapshot.fromRotationMatrix(
                position,
                multiply(delta, transform.rotationMatrix()),
                transform.linearVelocity(),
                transform.angularVelocity()
        );
    }

    private static boolean hasVelocity(BodyTransformSnapshot transform) {
        return hasLinearVelocity(transform) || hasAngularVelocity(transform);
    }

    private static boolean hasLinearVelocity(BodyTransformSnapshot transform) {
        Vec3d velocity = transform.linearVelocity();
        return velocity.x() * velocity.x() + velocity.y() * velocity.y() + velocity.z() * velocity.z()
                > LINEAR_VELOCITY_EPSILON * LINEAR_VELOCITY_EPSILON;
    }

    private static boolean hasAngularVelocity(BodyTransformSnapshot transform) {
        Vec3d velocity = transform.angularVelocity();
        return velocity.x() * velocity.x() + velocity.y() * velocity.y() + velocity.z() * velocity.z()
                > ANGULAR_VELOCITY_EPSILON * ANGULAR_VELOCITY_EPSILON;
    }

    /**
     * Test/simulation hook: overrides this world's pose-extrapolation cap. Zero pins every
     * entity at its sampled pose (deterministic exact sensor readings); a negative value
     * restores the default ops cap ({@code simlib.entity.maxExtrapolateMs}, 250 ms).
     */
    public void setPoseExtrapolationCapNanosForSimulation(long capNanos) {
        maxExtrapolateNanosOverride = capNanos;
    }

    private static long maxExtrapolateNanos() {
        try {
            return Long.parseLong(System.getProperty("simlib.entity.maxExtrapolateMs", "250"))
                    * 1_000_000L;
        } catch (NumberFormatException invalid) {
            return 250_000_000L;
        }
    }

    private static Matrix3d angularVelocityMatrix(Vec3d angularVelocity, double elapsedSeconds) {
        double speed = Math.sqrt(
                angularVelocity.x() * angularVelocity.x()
                        + angularVelocity.y() * angularVelocity.y()
                        + angularVelocity.z() * angularVelocity.z()
        );
        if (speed <= ANGULAR_VELOCITY_EPSILON || elapsedSeconds <= 0.0) {
            return Matrix3d.IDENTITY;
        }
        double angle = speed * elapsedSeconds;
        double x = angularVelocity.x() / speed;
        double y = angularVelocity.y() / speed;
        double z = angularVelocity.z() / speed;
        double c = Math.cos(angle);
        double s = Math.sin(angle);
        double t = 1.0 - c;
        return new Matrix3d(
                t * x * x + c, t * x * y - s * z, t * x * z + s * y,
                t * y * x + s * z, t * y * y + c, t * y * z - s * x,
                t * z * x - s * y, t * z * y + s * x, t * z * z + c
        );
    }

    private static Matrix3d multiply(Matrix3d left, Matrix3d right) {
        return new Matrix3d(
                left.m00() * right.m00() + left.m01() * right.m10() + left.m02() * right.m20(),
                left.m00() * right.m01() + left.m01() * right.m11() + left.m02() * right.m21(),
                left.m00() * right.m02() + left.m01() * right.m12() + left.m02() * right.m22(),
                left.m10() * right.m00() + left.m11() * right.m10() + left.m12() * right.m20(),
                left.m10() * right.m01() + left.m11() * right.m11() + left.m12() * right.m21(),
                left.m10() * right.m02() + left.m11() * right.m12() + left.m12() * right.m22(),
                left.m20() * right.m00() + left.m21() * right.m10() + left.m22() * right.m20(),
                left.m20() * right.m01() + left.m21() * right.m11() + left.m22() * right.m21(),
                left.m20() * right.m02() + left.m21() * right.m12() + left.m22() * right.m22()
        );
    }

    private void addBlockEntities(List<PhysicalCubeEntity> entities) {
        blocks.forEach((position, block) -> entities.add(PhysicalCubeEntity.fromLodBlock(
                "lod:block:" + position.x() + ":" + position.y() + ":" + position.z(),
                blockBounds(position),
                block,
                SIGNAL_TEXTURE_RESOLUTION
        )));
    }

    private BodyBounds blockBounds(LodBlockPos position) {
        double minX = position.x() * cellSize;
        double minY = position.y() * cellSize;
        double minZ = position.z() * cellSize;
        return new BodyBounds(
                new Vec3d(minX, minY, minZ),
                new Vec3d(minX + cellSize, minY + cellSize, minZ + cellSize)
        );
    }

    private PhysicalCubeEntity physicalEntityFromInput(PhysicalEntityShapeInput input, BodyTransformSnapshot transform) {
        List<SixFaceSignalTexture> textureLods = textureLodsFromInput(input);
        SixFaceSignalTexture texture = textureLods.get(0);
        return new PhysicalCubeEntity(
                input.entityId(),
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                input.localBounds(),
                transform,
                texture,
                input.exposedFaces(),
                textureLods
        );
    }

    private List<SixFaceSignalTexture> textureLodsFromInput(PhysicalEntityShapeInput input) {
        return SurfaceTextureMapper.mapLods(
                input.localBounds(), input.exposedFaces(),
                input.textureLodResolutions(), sensorMaterials
        );
    }

    private static final class PhysicalEntitySurfaceState {
        private volatile BodyBlockGrid grid;
        private BodyBounds bounds;
        private int textureResolution;
        private List<Integer> textureLodResolutions;
        private final Map<ExposedGridFaceKey, ExposedGridFace> faces = new LinkedHashMap<>();
        private List<SixFaceSignalTexture> textures;
        private List<Map<ExposedGridFaceKey, Set<TexelKey>>> texelsByFace;
        private List<Map<TexelKey, Set<ExposedGridFaceKey>>> facesByTexel;
        private final SensorMaterialRegistry materials;

        private PhysicalEntitySurfaceState(
                BodyBounds bounds,
                int textureResolution,
                List<Integer> textureLodResolutions,
                SensorMaterialRegistry materials
        ) {
            this.bounds = bounds;
            this.textureResolution = textureResolution;
            this.textureLodResolutions = List.copyOf(textureLodResolutions);
            this.materials = materials;
            rebuildTextures();
        }

        private boolean reconfigure(BodyBounds nextBounds, int nextResolution, List<Integer> nextLodResolutions) {
            List<Integer> nextLods = List.copyOf(nextLodResolutions);
            if (bounds.equals(nextBounds)
                    && textureResolution == nextResolution
                    && textureLodResolutions.equals(nextLods)) {
                return false;
            }
            bounds = nextBounds;
            textureResolution = nextResolution;
            textureLodResolutions = nextLods;
            return true;
        }

        private boolean removeFaceOnly(ExposedGridFaceKey key) {
            return faces.remove(key) != null;
        }

        private boolean upsertFaceOnly(ExposedGridFace face) {
            ExposedGridFace previous = faces.put(ExposedGridFaceKey.of(face), face);
            return !face.equals(previous);
        }

        private boolean remove(ExposedGridFaceKey key) {
            ExposedGridFace previous = faces.remove(key);
            if (previous == null) {
                return false;
            }
            removeFromIndexes(previous);
            return true;
        }

        private boolean upsert(ExposedGridFace face) {
            ExposedGridFaceKey key = ExposedGridFaceKey.of(face);
            ExposedGridFace previous = faces.put(key, face);
            if (face.equals(previous)) {
                return false;
            }
            if (previous != null) {
                removeFromIndexes(previous);
            }
            addToIndexes(face);
            return true;
        }

        private void rebuildTextures() {
            List<SixFaceSignalTexture> nextTextures = new ArrayList<>(textureLodResolutions.size());
            List<Map<ExposedGridFaceKey, Set<TexelKey>>> nextTexelsByFace = new ArrayList<>(textureLodResolutions.size());
            List<Map<TexelKey, Set<ExposedGridFaceKey>>> nextFacesByTexel = new ArrayList<>(textureLodResolutions.size());
            for (int resolution : textureLodResolutions) {
                nextTextures.add(SixFaceSignalTexture.dynamic(bounds, resolution));
                nextTexelsByFace.add(new LinkedHashMap<>());
                nextFacesByTexel.add(new LinkedHashMap<>());
            }
            textures = nextTextures;
            texelsByFace = nextTexelsByFace;
            facesByTexel = nextFacesByTexel;
            for (ExposedGridFace face : faces.values()) {
                addToIndexes(face);
            }
        }

        private List<SixFaceSignalTexture> textures() {
            return textures;
        }

        private List<SixFaceSignalTexture> textureSnapshots() {
            return textures.stream().map(SixFaceSignalTexture::copy).toList();
        }

        private List<ExposedGridFace> rawFaces() {
            return List.copyOf(faces.values());
        }

        private void addToIndexes(ExposedGridFace face) {
            ExposedGridFaceKey faceKey = ExposedGridFaceKey.of(face);
            for (int lod = 0; lod < textures.size(); lod++) {
                SixFaceSignalTexture texture = textures.get(lod);
                FaceSignalTexture faceTexture = texture.face(face.face());
                SurfaceTextureMapper.FaceUvRect rect = SurfaceTextureMapper.mapGridFaceRect(bounds, face);
                Set<TexelKey> touched = texelKeys(faceTexture.width(), faceTexture.height(), face.face(), rect);
                texelsByFace.get(lod).put(faceKey, touched);
                Map<TexelKey, Set<ExposedGridFaceKey>> lodFaces = facesByTexel.get(lod);
                for (TexelKey texel : touched) {
                    lodFaces.computeIfAbsent(texel, ignored -> new LinkedHashSet<>()).add(faceKey);
                }
                faceTexture.addSurfaceSampleRect(
                        rect.u0(), rect.v0(), rect.u1(), rect.v1(),
                        face.temperatureKelvin(),
                        SurfaceTextureMapper.mappedDepth(bounds, face),
                        face.exposed(),
                        materials.get(face.materialId()),
                        face.areaSquareMeters()
                );
            }
        }

        private void removeFromIndexes(ExposedGridFace face) {
            ExposedGridFaceKey faceKey = ExposedGridFaceKey.of(face);
            for (int lod = 0; lod < textures.size(); lod++) {
                Set<TexelKey> touched = texelsByFace.get(lod).remove(faceKey);
                if (touched == null) {
                    continue;
                }
                Map<TexelKey, Set<ExposedGridFaceKey>> lodFaces = facesByTexel.get(lod);
                for (TexelKey texel : touched) {
                    Set<ExposedGridFaceKey> keys = lodFaces.get(texel);
                    if (keys == null) {
                        continue;
                    }
                    keys.remove(faceKey);
                    rebuildTexel(lod, texel, keys);
                    if (keys.isEmpty()) {
                        lodFaces.remove(texel);
                    }
                }
            }
        }

        private void rebuildTexel(int lod, TexelKey texel, Set<ExposedGridFaceKey> keys) {
            SixFaceSignalTexture texture = textures.get(lod);
            FaceSignalTexture faceTexture = texture.face(texel.face());
            faceTexture.clearSample(texel.u(), texel.v());
            for (ExposedGridFaceKey key : keys) {
                ExposedGridFace face = faces.get(key);
                if (face == null) {
                    continue;
                }
                SurfaceTextureMapper.FaceUvRect rect = SurfaceTextureMapper.mapGridFaceRect(bounds, face);
                double overlap = SurfaceTextureMapper.overlapAreaFraction(
                        rect, texel.u(), texel.v(), faceTexture.width(), faceTexture.height()
                );
                faceTexture.addSurfaceSample(
                        texel.u(),
                        texel.v(),
                        face.temperatureKelvin(),
                        SurfaceTextureMapper.mappedDepth(bounds, face),
                        face.exposed(),
                        materials.get(face.materialId()),
                        face.areaSquareMeters() * overlap
                );
            }
        }
    }

    private static Set<TexelKey> texelKeys(
            int width,
            int height,
            SensorFace face,
            SurfaceTextureMapper.FaceUvRect rect
    ) {
        if (!(rect.width() > 1.0e-12) || !(rect.height() > 1.0e-12)) {
            return Set.of();
        }
        int minU = Math.max(0, Math.min(width - 1, (int) Math.floor(rect.u0() * width)));
        int minV = Math.max(0, Math.min(height - 1, (int) Math.floor(rect.v0() * height)));
        int maxU = Math.max(0, Math.min(width - 1, (int) Math.ceil(rect.u1() * width) - 1));
        int maxV = Math.max(0, Math.min(height - 1, (int) Math.ceil(rect.v1() * height) - 1));
        Set<TexelKey> keys = new LinkedHashSet<>();
        for (int v = minV; v <= maxV; v++) {
            for (int u = minU; u <= maxU; u++) {
                if (SurfaceTextureMapper.overlapAreaFraction(rect, u, v, width, height) > 0.0) {
                    keys.add(new TexelKey(face, u, v));
                }
            }
        }
        return keys;
    }

    private record TexelKey(SensorFace face, int u, int v) {
    }

    private void putTerrainShellInMemory(LodTerrainChunk fullChunk, LodTerrainFileStore store) {
        putTerrainShellChunkInMemory(terrainShell(fullChunk, store), store);
    }

    private RadarTargetIndex radarTargetIndex() {
        long currentDynamicVersion = dynamicVersion.get();
        long currentRadarVersion = radarVersion.get();
        if (hasMovingPhysicalEntities()) {
            return RadarTargetIndex.build(
                    physicalEntitySnapshot(), Map.copyOf(radarSignatures), sensorMaterials,
                    List.copyOf(radarDecoySources.values()),
                    Map.copyOf(radarTargetAttributes),
                    List.copyOf(radarJammers.values())
            );
        }
        RadarTargetCache cache = radarTargetCache;
        if (cache != null
                && cache.dynamicVersion() == currentDynamicVersion
                && cache.radarVersion() == currentRadarVersion) {
            return cache.index();
        }
        synchronized (this) {
            cache = radarTargetCache;
            if (cache != null
                    && cache.dynamicVersion() == currentDynamicVersion
                    && cache.radarVersion() == currentRadarVersion) {
                return cache.index();
            }
            RadarTargetIndex index = RadarTargetIndex.build(
                    physicalEntitySnapshot(),
                    Map.copyOf(radarSignatures),
                    sensorMaterials,
                    List.copyOf(radarDecoySources.values()),
                    Map.copyOf(radarTargetAttributes),
                    List.copyOf(radarJammers.values())
            );
            radarTargetCache = new RadarTargetCache(currentDynamicVersion, currentRadarVersion, index);
            return index;
        }
    }

    private LodTerrainChunk terrainShell(LodTerrainChunk fullChunk, LodTerrainFileStore store) {
        return LodTerrainShell.extract(fullChunk, (chunkX, chunkZ) -> {
            if (chunkX == fullChunk.chunkX() && chunkZ == fullChunk.chunkZ()) {
                return Optional.of(fullChunk);
            }
            return store.load(worldId, chunkX, chunkZ).or(() -> terrainChunk(chunkX, chunkZ));
        });
    }

    private LodTerrainChunk terrainShell(LodTerrainChunk fullChunk, Map<String, LodTerrainChunk> loadedByKey) {
        return LodTerrainShell.extract(fullChunk, (chunkX, chunkZ) -> {
            if (chunkX == fullChunk.chunkX() && chunkZ == fullChunk.chunkZ()) {
                return Optional.of(fullChunk);
            }
            return Optional.ofNullable(loadedByKey.get(terrainChunkKey(chunkX, chunkZ)));
        });
    }

    private void putTerrainShellChunkInMemory(LodTerrainChunk chunk, LodTerrainFileStore store) {
        // The rebuild below collects cells from memory only; make the region resident first
        // so the rebuild keeps the region's complete cell set instead of replacing it with
        // data for just this chunk.
        ensureRegionResident(chunk.chunkX(), chunk.chunkZ(), store);
        String key = terrainChunkKey(chunk.chunkX(), chunk.chunkZ());
        terrainChunks.put(key, chunk);
        terrainDiskAbsenceCache.remove(packChunkKey(chunk.chunkX(), chunk.chunkZ()));
        rebuildTerrainRegions(Set.of(regionKeyOf(chunk.chunkX(), chunk.chunkZ())));
    }

    /**
     * Marks a region resident when every chunk stored in its region file is in memory.
     * Regions left unmarked backfill lazily on their first mutation
     * ({@link #ensureRegionResident}).
     */
    private void markRegionResidentIfComplete(long regionKey, LodTerrainFileStore store) {
        int regionX = (int) (regionKey >>> 32);
        int regionZ = (int) (long) regionKey;
        for (Long packed : store.regionChunkCoords(worldId, regionX, regionZ)) {
            int chunkX = (int) (packed >> 32);
            int chunkZ = (int) (long) packed;
            if (!terrainChunks.containsKey(terrainChunkKey(chunkX, chunkZ))) {
                return;
            }
        }
        terrainRegionsResident.add(regionKey);
    }

    /**
     * Makes the region containing {@code (chunkX, chunkZ)} resident: every chunk stored in
     * the region file is loaded as a shell into memory — with the region's boundary ring as
     * extraction context, so the shells match a full-batch load — so a subsequent
     * height-field rebuild of the region sees the region's complete cell set instead of a
     * partial one. No-op when the region is already resident. Never overwrites existing
     * in-memory chunks (live data always wins) and never rebuilds the height field;
     * callers rebuild after their own mutation.
     *
     * @return the keys inserted into memory by this call (empty when already resident).
     */
    private List<String> ensureRegionResident(int chunkX, int chunkZ, LodTerrainFileStore store) {
        long regionKey = regionKeyOf(chunkX, chunkZ);
        if (terrainRegionsResident.contains(regionKey)) {
            return List.of();
        }
        synchronized (regionResidentLock) {
            if (terrainRegionsResident.contains(regionKey)) {
                return List.of();
            }
            int regionX = (int) (regionKey >>> 32);
            int regionZ = (int) (long) regionKey;
            List<LodTerrainChunk> regionChunks = store.loadRegionChunks(worldId, regionX, regionZ);
            Map<String, LodTerrainChunk> context = new LinkedHashMap<>();
            for (LodTerrainChunk chunk : regionChunks) {
                context.put(terrainChunkKey(chunk.chunkX(), chunk.chunkZ()), chunk);
            }
            if (!regionChunks.isEmpty()) {
                // Boundary ring (the 132 chunks around the region): shell extraction only
                // consults the eight immediate chunk neighbors, so region + ring equals
                // full-batch extraction context. Sparse read keeps the IO bounded.
                for (LodTerrainChunk chunk : store.loadChunksSparse(worldId, regionRingInfos(regionX, regionZ))) {
                    context.putIfAbsent(terrainChunkKey(chunk.chunkX(), chunk.chunkZ()), chunk);
                }
            }
            List<String> inserted = new ArrayList<>();
            for (LodTerrainChunk fullChunk : regionChunks) {
                String key = terrainChunkKey(fullChunk.chunkX(), fullChunk.chunkZ());
                if (terrainChunks.containsKey(key)) {
                    continue;
                }
                LodTerrainChunk shell = LodTerrainShell.extract(fullChunk, (nx, nz) -> {
                    LodTerrainChunk fromContext = context.get(terrainChunkKey(nx, nz));
                    if (fromContext != null) {
                        return Optional.of(fromContext);
                    }
                    return Optional.ofNullable(terrainChunks.get(terrainChunkKey(nx, nz)));
                });
                if (terrainChunks.putIfAbsent(key, shell) == null) {
                    terrainDiskAbsenceCache.remove(packChunkKey(shell.chunkX(), shell.chunkZ()));
                    inserted.add(key);
                }
            }
            terrainRegionsResident.add(regionKey);
            return inserted;
        }
    }

    private static List<LodTerrainSnapshot.ChunkInfo> regionRingInfos(int regionX, int regionZ) {
        List<LodTerrainSnapshot.ChunkInfo> ring = new ArrayList<>(132);
        int minChunkX = regionX * TERRAIN_REGION_CHUNKS - 1;
        int minChunkZ = regionZ * TERRAIN_REGION_CHUNKS - 1;
        int maxChunkX = regionX * TERRAIN_REGION_CHUNKS + TERRAIN_REGION_CHUNKS;
        int maxChunkZ = regionZ * TERRAIN_REGION_CHUNKS + TERRAIN_REGION_CHUNKS;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                boolean insideRegion = cx >= regionX * TERRAIN_REGION_CHUNKS
                        && cx < regionX * TERRAIN_REGION_CHUNKS + TERRAIN_REGION_CHUNKS
                        && cz >= regionZ * TERRAIN_REGION_CHUNKS
                        && cz < regionZ * TERRAIN_REGION_CHUNKS + TERRAIN_REGION_CHUNKS;
                if (!insideRegion) {
                    ring.add(new LodTerrainSnapshot.ChunkInfo(cx, cz, 0L, 0L, 0));
                }
            }
        }
        return ring;
    }

    /**
     * Rebuilds only the regions touched by {@code dirtyRegionKeys} and publishes a new
     * immutable field copy-on-write, so a single chunk edit no longer rebuilds the whole world.
     */
    private synchronized void rebuildTerrainRegions(Set<Long> dirtyRegionKeys) {
        if (dirtyRegionKeys.isEmpty()) {
            return;
        }
        Map<Long, List<LodTerrainCell>> cellsByRegion = new HashMap<>();
        for (LodTerrainChunk chunk : terrainChunks.values()) {
            long key = regionKeyOf(chunk.chunkX(), chunk.chunkZ());
            if (dirtyRegionKeys.contains(key)) {
                cellsByRegion.computeIfAbsent(key, ignored -> new ArrayList<>()).addAll(chunk.cells());
            }
        }
        Map<Long, FlatHeightFieldRegion> nextRegions = terrainHeightField.regionSnapshot();
        // Iterate the requested dirty keys, not only buckets that still contain cells. If
        // the last cell in a region was removed, cellsByRegion has no entry for that key;
        // the old implementation then left the stale region (and stale IR terrain) alive.
        for (long key : dirtyRegionKeys) {
            List<LodTerrainCell> cells = cellsByRegion.getOrDefault(key, List.of());
            boolean renderable = false;
            for (LodTerrainCell cell : cells) {
                renderable |= cell.isRenderable();
            }
            if (!renderable) {
                nextRegions.remove(key);
                continue;
            }
            int regionX = (int) (key >>> 32);
            int regionZ = (int) key;
            nextRegions.put(key, FlatHeightFieldRegion.build(regionX, regionZ, cells));
        }
        terrainHeightField = terrainHeightField.withRegions(nextRegions);
        terrainOcclusionCache = null;
    }

    private static long regionKeyOf(int chunkX, int chunkZ) {
        int regionX = Math.floorDiv(chunkX, 32);
        int regionZ = Math.floorDiv(chunkZ, 32);
        return ((long) regionX << 32) | (regionZ & 0xFFFFFFFFL);
    }

    private static String terrainChunkKey(int chunkX, int chunkZ) {
        return chunkX + ":" + chunkZ;
    }

    private static boolean terrainCellInRange(LodTerrainCell cell, double x, double z, double radius) {
        if (Double.isNaN(x) || Double.isNaN(z)) {
            return true;
        }
        double centerX = (cell.minX() + cell.maxX()) * 0.5;
        double centerZ = (cell.minZ() + cell.maxZ()) * 0.5;
        double dx = centerX - x;
        double dz = centerZ - z;
        return dx * dx + dz * dz <= radius * radius;
    }

    private Iterable<LodTerrainCell> terrainCellCandidates(double x, double z, double radius) {
        if (Double.isNaN(x) || Double.isNaN(z) || !Double.isFinite(radius) || radius < 0.0) {
            List<LodTerrainCell> all = new ArrayList<>();
            for (LodTerrainChunk chunk : terrainChunks.values()) {
                all.addAll(chunk.cells());
            }
            return all;
        }
        List<LodTerrainCell> candidates = new ArrayList<>();
        int minChunkX = Math.floorDiv((int) Math.floor(x - radius), 16);
        int maxChunkX = Math.floorDiv((int) Math.floor(x + radius), 16);
        int minChunkZ = Math.floorDiv((int) Math.floor(z - radius), 16);
        int maxChunkZ = Math.floorDiv((int) Math.floor(z + radius), 16);
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                LodTerrainChunk chunk = terrainChunks.get(terrainChunkKey(chunkX, chunkZ));
                if (chunk != null) {
                    candidates.addAll(chunk.cells());
                }
            }
        }
        return candidates;
    }

    private Iterable<LodTerrainChunk> terrainChunkCandidates(double x, double z, double radius) {
        if (Double.isNaN(x) || Double.isNaN(z) || !Double.isFinite(radius) || radius < 0.0) {
            return terrainChunks.values();
        }
        List<LodTerrainChunk> candidates = new ArrayList<>();
        int minChunkX = Math.floorDiv((int) Math.floor(x - radius), 16);
        int maxChunkX = Math.floorDiv((int) Math.floor(x + radius), 16);
        int minChunkZ = Math.floorDiv((int) Math.floor(z - radius), 16);
        int maxChunkZ = Math.floorDiv((int) Math.floor(z + radius), 16);
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                LodTerrainChunk chunk = terrainChunks.get(terrainChunkKey(chunkX, chunkZ));
                if (chunk != null) {
                    candidates.add(chunk);
                }
            }
        }
        return candidates;
    }

    private static boolean terrainChunkInRange(LodTerrainChunk chunk, double x, double z, double radius) {
        if (Double.isNaN(x) || Double.isNaN(z)) {
            return true;
        }
        double minX = chunk.chunkX() * 16.0;
        double minZ = chunk.chunkZ() * 16.0;
        double maxX = minX + 16.0;
        double maxZ = minZ + 16.0;
        double dx = x < minX ? minX - x : Math.max(0.0, x - maxX);
        double dz = z < minZ ? minZ - z : Math.max(0.0, z - maxZ);
        return dx * dx + dz * dz <= radius * radius;
    }

    private static double terrainChunkDistanceSq(LodTerrainSnapshot.ChunkInfo info, double x, double z) {
        if (Double.isNaN(x) || Double.isNaN(z)) {
            return 0.0;
        }
        double centerX = info.chunkX() * 16.0 + 8.0;
        double centerZ = info.chunkZ() * 16.0 + 8.0;
        double dx = centerX - x;
        double dz = centerZ - z;
        return dx * dx + dz * dz;
    }

    private PhysicalCubeEntity mapPhysicalInput(PhysicalCubeEntity entity) {
        PhysicalCubeEntity mapped = SurfaceTextureMapper.mapAuthoritativeFaces(
                entity, sensorMaterials
        );
        if (!mapped.rawFaces().isEmpty() || mapped.texture().totalRadarCrossSection() > 0.0) {
            radarSignatureProxyEntities.remove(mapped.entityId());
            return mapped;
        }
        RadarSignature compatibilitySignature = radarSignatures.get(mapped.entityId());
        if (compatibilitySignature == null) {
            radarSignatureProxyEntities.remove(mapped.entityId());
            return mapped;
        }
        radarSignatureProxyEntities.add(mapped.entityId());
        return SurfaceTextureMapper.withRadarProxy(mapped, compatibilitySignature);
    }

    private static boolean samePhysicalEntity(PhysicalCubeEntity current, PhysicalCubeEntity previous) {
        return previous != null
                && current.entityId().equals(previous.entityId())
                && current.type() == previous.type()
                && current.bounds().equals(previous.bounds())
                && current.transform().equals(previous.transform())
                && current.rawFaces().equals(previous.rawFaces())
                && (!current.rawFaces().isEmpty()
                || sameTextures(current.textureLods(), previous.textureLods()));
    }

    /** Static-content equality: everything {@link #samePhysicalEntity} checks except the pose. */
    private static boolean samePhysicalEntityStatic(PhysicalCubeEntity current, PhysicalCubeEntity previous) {
        return previous != null
                && current.entityId().equals(previous.entityId())
                && current.type() == previous.type()
                && current.bounds().equals(previous.bounds())
                && current.rawFaces().equals(previous.rawFaces())
                && (!current.rawFaces().isEmpty()
                || sameTextures(current.textureLods(), previous.textureLods()));
    }

    private static boolean sameTextures(
            List<SixFaceSignalTexture> current,
            List<SixFaceSignalTexture> previous
    ) {
        if (current.size() != previous.size()) {
            return false;
        }
        for (int index = 0; index < current.size(); index++) {
            if (!current.get(index).contentEquals(previous.get(index))) {
                return false;
            }
        }
        return true;
    }

    private void remapPhysicalSurfaceData() {
        for (PhysicalEntitySurfaceState state : physicalEntitySurfaceStates.values()) {
            state.rebuildTextures();
        }
        for (Map.Entry<String, PhysicalCubeEntity> entry : physicalEntities.entrySet()) {
            PhysicalCubeEntity entity = entry.getValue();
            if (entity.rawFaces().isEmpty()) {
                continue;
            }
            List<Integer> resolutions = entity.textureLods().stream()
                    .map(SixFaceSignalTexture::resolution)
                    .distinct()
                    .toList();
            List<SixFaceSignalTexture> textures = SurfaceTextureMapper.mapLods(
                    entity.bounds(), entity.rawFaces(), resolutions, sensorMaterials
            );
            physicalEntities.put(entry.getKey(), new PhysicalCubeEntity(
                    entity.entityId(), entity.type(), entity.bounds(), entity.transform(),
                    textures.get(0), entity.rawFaces(), textures
            ));
        }
    }

    private static int renderPriority(PhysicalCubeEntity entity) {
        return switch (entity.type()) {
            case PHYSICAL_BODY -> 0;
            case GLOWING_COLLISION_BOX -> 1;
            case LOD_BLOCK -> 2;
            case VOLUMETRIC_THERMAL_SOURCE -> 3;
        };
    }

    private void markChanged() {
        version.incrementAndGet();
        onChanged.run();
    }

    private void markTerrainChanged() {
        terrainVersion.incrementAndGet();
        markChanged();
    }

    private void markDynamicChanged() {
        dynamicVersion.incrementAndGet();
        seekerResultCache.clear();
        physicalEntitySnapshotCache = null;
        radarTargetCache = null;
        markChanged();
    }

    private void markRadarChanged() {
        radarVersion.incrementAndGet();
        radarTargetCache = null;
        radarVisibilityCache.clear();
        markChanged();
    }

    private void markTerrainChunkChanged(int chunkX, int chunkZ) {
        long nextTerrainVersion = terrainVersion.incrementAndGet();
        terrainChunkChangeVersions.put(terrainChunkKey(chunkX, chunkZ), nextTerrainVersion);
        markChanged();
    }

    private void markTerrainChunksChanged(Collection<String> chunkKeys) {
        long nextTerrainVersion = terrainVersion.incrementAndGet();
        for (String chunkKey : chunkKeys) {
            terrainChunkChangeVersions.put(chunkKey, nextTerrainVersion);
        }
        markChanged();
    }

    private record HybridTerrainCache(long version, HybridTerrainIndex index) {
    }

    private record DynamicOcclusionCache(long version, DynamicOcclusionIndex index) {
    }

    private record SignalTargetCache(long version, SignalTargetIndex index) {
    }

    private record RadarTargetCache(long dynamicVersion, long radarVersion, RadarTargetIndex index) {
    }

    private record PhysicalEntitySnapshotCache(long version, List<PhysicalCubeEntity> entities) {
    }

    private record SensorFrameContext(
            long captureNanos,
            long radarVersion,
            GeometryPropagationService propagation,
            SignalTargetIndex signalTargets,
            RadarTargetIndex radarTargets,
            boolean progressiveRadarCache
    ) {
    }
}
