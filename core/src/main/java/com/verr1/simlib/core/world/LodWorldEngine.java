package com.verr1.simlib.core.world;

import com.verr1.simlib.core.math.Vec3d;


import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.body.PhysicalEntityBlockPatchInput;
import com.verr1.simlib.core.body.BodyBlockGrid;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.debug.GuidedEntityTrailStore;
import com.verr1.simlib.core.debug.IrDebugTraceRecorder;
import com.verr1.simlib.core.infrared.IrDecoySource;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.OmniThermalSource;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerSearchResult;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.propagation.OcclusionBatchResult;
import com.verr1.simlib.core.propagation.OcclusionRayInput;
import com.verr1.simlib.core.propagation.OcclusionRayResult;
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
import com.verr1.simlib.core.radar.PassiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.PassiveRadarSeekerResult;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerResult;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.RadarTargetState;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.sensor.SensorBand;
import com.verr1.simlib.core.sensor.SensorFrameBatchResult;
import com.verr1.simlib.core.sensor.SensorFrameTiming;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

public final class LodWorldEngine implements AutoCloseable {
    private final ConcurrentMap<String, LodWorld> worlds = new ConcurrentHashMap<>();
    private volatile boolean closed;
    private final AtomicLong version = new AtomicLong();
    private final Object versionMonitor = new Object();
    private final double defaultCellSize;
    private final LodTerrainFileStore terrainFileStore;
    private final GuidedEntityTrailStore guidedEntityTrails = new GuidedEntityTrailStore();
    private final ConcurrentMap<String, RegionBakeCursor> terrainRegionBakeCursors = new ConcurrentHashMap<>();

    private LodWorldEngine(double defaultCellSize, LodTerrainFileStore terrainFileStore) {
        if (defaultCellSize <= 0.0) {
            throw new IllegalArgumentException("defaultCellSize must be positive");
        }
        this.defaultCellSize = defaultCellSize;
        this.terrainFileStore = Objects.requireNonNull(terrainFileStore, "terrainFileStore");
    }

    public static LodWorldEngine createDefault() {
        return new LodWorldEngine(4.0, LodTerrainFileStore.createDefault());
    }

    public static LodWorldEngine create(Path terrainRoot) {
        return new LodWorldEngine(4.0, new LodTerrainFileStore(terrainRoot));
    }

    /** The engine-wide terrain persistence store (bake/load .slor files). */
    public LodTerrainFileStore terrainStore() {
        return terrainFileStore;
    }

    /** Opens the 1m directory asynchronously. A null source disables MCA ingestion. */
    public TerrainStore openTerrain(String worldId, Path source) {
        return world(worldId).openPages(terrainFileStore,source);
    }

    public TerrainStore terrainPages(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? null : world.terrainPages();
    }

    public Path terrainRoot() {
        return terrainFileStore.root();
    }

    /**
     * Returns the world for {@code worldId}, creating it on demand. Query methods are
     * thread-safe; concurrent platforms must route state mutations through the
     * {@code LodWorldServer} queue instead of calling mutation methods on the returned
     * world directly (see {@link LodWorld}'s threading contract).
     */
    public LodWorld world(String worldId) {
        Objects.requireNonNull(worldId, "worldId");
        var existing=worlds.get(worldId);
        if (existing!=null && !closed) return existing;
        synchronized (this) {
            if (closed) throw new IllegalStateException("Closed world session");
            return worlds.computeIfAbsent(worldId, id -> new LodWorld(id, defaultCellSize, this::markChanged));
        }
    }

    public void removeWorld(String worldId) {
        guidedEntityTrails.clearWorld(worldId);
        LodWorld removed = worlds.remove(worldId);
        if (removed != null) {
            if (removed.terrainPages() != null) removed.terrainPages().close();
            markChanged();
        }
    }

    /** Live world ids (for draining every world's event bus at a tick boundary). */
    public java.util.Set<String> worldIds() {
        return java.util.Set.copyOf(worlds.keySet());
    }

    /**
     * Appends one real guided-entity trajectory point. This bounded debug stream is
     * thread-safe and intentionally does not increment the LOD world version.
     */
    public void updateGuidedEntityTrail(
            String worldId,
            String entityId,
            String seekerKind,
            com.verr1.simlib.core.math.Vec3d position,
            boolean seekerLocked
    ) {
        guidedEntityTrails.update(worldId, entityId, seekerKind, position, seekerLocked);
    }

    /** Marks a guided trajectory complete so the viewer keeps it as a short faded trail. */
    public void finishGuidedEntityTrail(
            String worldId,
            String entityId,
            String seekerKind,
            com.verr1.simlib.core.math.Vec3d position,
            boolean seekerLocked,
            boolean hit,
            String reason
    ) {
        guidedEntityTrails.finish(
                worldId, entityId, seekerKind, position, seekerLocked, hit, reason);
    }

    /** Immutable active/finished trails for one viewer world. */
    public GuidedEntityTrailStore.Snapshot guidedEntityTrails(String worldId) {
        return guidedEntityTrails.snapshot(worldId);
    }

    public void clearGuidedEntityTrails(String worldId) {
        guidedEntityTrails.clearWorld(worldId);
    }

    /** Per-world event bus (created with the world). */
    public com.verr1.simlib.core.event.SimlibEventBus eventBus(String worldId) {
        return world(worldId).eventBus();
    }

    /** Per-world cancellable hook registry. */
    public com.verr1.simlib.core.event.SimlibHooks hooks(String worldId) {
        return world(worldId).hooks();
    }

    /** Drains one world's queued events into {@code sink}; returns delivered count. */
    public int drainEvents(String worldId, java.util.function.Consumer<com.verr1.simlib.core.event.SimlibEvent> sink) {
        LodWorld world = worlds.get(worldId);
        return world == null ? 0 : world.eventBus().drain(sink);
    }

    /**
     * Drains every world's event bus. Platform layers call this once per tick on the game
     * main thread and dispatch the events to their listener registries.
     *
     * @return total delivered events across all worlds
     */
    public int drainAllEvents(java.util.function.Consumer<com.verr1.simlib.core.event.SimlibEvent> sink) {
        int delivered = 0;
        for (LodWorld world : worlds.values()) {
            delivered += world.eventBus().drain(sink);
        }
        return delivered;
    }

    /** Installs a custom IFF policy for one world (created on demand). */
    public void setIffPolicy(String worldId, com.verr1.simlib.core.radar.IffPolicy policy) {
        world(worldId).setIffPolicy(policy);
    }

    /** Current IFF policy of one world (faction-based default when absent). */
    public com.verr1.simlib.core.radar.IffPolicy iffPolicy(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null
                ? com.verr1.simlib.core.radar.FactionIffPolicy.INSTANCE : world.iffPolicy();
    }

    public void clear() {
        for (var world : worlds.values()) if (world.terrainPages()!=null) world.terrainPages().close();
        worlds.clear();
        terrainRegionBakeCursors.clear();
        guidedEntityTrails.clear();
        markChanged();
    }

    public long worldVersion(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? 0L : world.version();
    }

    public long terrainVersion(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? 0L : world.terrainVersion();
    }

    /** Entity static-content version (shape/bounds/faces/texture/set), not poses. */
    public long entityStaticVersion(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? 0L : world.entityStaticVersion();
    }

    public long sensorNoiseSeed(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? Integer.toUnsignedLong(worldId.hashCode()) : world.sensorNoiseSeed();
    }

    public double terrainTopY(String worldId, double worldX, double worldZ, double searchRadius) {
        LodWorld world = worlds.get(worldId);
        return world == null ? Double.NaN : world.terrainTopY(worldX, worldZ, searchRadius);
    }

    public long awaitWorldVersion(String worldId, long sinceVersion, long timeoutMillis) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMillis);
        synchronized (versionMonitor) {
            long current = worldVersion(worldId);
            while (current <= sinceVersion) {
                long waitMillis = deadline - System.currentTimeMillis();
                if (waitMillis <= 0L) {
                    break;
                }
                try {
                    versionMonitor.wait(waitMillis);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
                current = worldVersion(worldId);
            }
            return current;
        }
    }

    public boolean hasTerrainChunk(String worldId, int chunkX, int chunkZ) {
        return world(worldId).hasTerrainChunk(chunkX, chunkZ, terrainFileStore);
    }

    public boolean terrainChunkLoaded(String worldId, int chunkX, int chunkZ) {
        return world(worldId).terrainChunkLoaded(chunkX, chunkZ);
    }

    public boolean terrainChunkDataExists(String worldId, int chunkX, int chunkZ) {
        return world(worldId).terrainChunkDataExists(chunkX, chunkZ, terrainFileStore);
    }

    public boolean loadTerrainChunk(String worldId, int chunkX, int chunkZ) {
        return world(worldId).loadTerrainChunk(chunkX, chunkZ, terrainFileStore);
    }

    /**
     * Whether the chunk was confirmed by a live game snapshot/edit (vs disk backfill).
     * Platform terrain bridges key LevelChunk snapshot scheduling off this.
     */
    public boolean terrainChunkLiveSnapshotted(String worldId, int chunkX, int chunkZ) {
        return world(worldId).terrainChunkLiveSnapshotted(chunkX, chunkZ);
    }

    /**
     * Query-side terrain backfill: loads persisted chunks traversed by the segment that are
     * absent in memory. Returns chunks backfilled; when positive, terrainVersion advanced and
     * immutable query snapshots should be rebuilt and the query retried once.
     */
    public int backfillPersistedTerrainAlongSegment(String worldId, Vec3d origin, Vec3d target) {
        if (terrainPages(worldId) != null) return 0;
        return world(worldId).backfillPersistedTerrainAlongSegment(origin, target, terrainFileStore);
    }

    /** See {@link LodWorld#compactTerrainMemory}: evicts one world's in-memory terrain
     *  chunk working set while keeping the query height field intact. */
    public LodWorld.TerrainCompactResult compactTerrainMemory(String worldId) {
        return world(worldId).compactTerrainMemory(terrainFileStore);
    }

    public void putTerrainChunk(String worldId, LodTerrainChunk chunk) {
        world(worldId).putTerrainChunk(chunk, terrainFileStore);
    }

    public void putTerrainChunkSnapshot(LodTerrainSnapshot.Chunk snapshot) {
        world(snapshot.worldId()).putTerrainChunkSnapshot(snapshot, terrainFileStore);
    }

    public boolean bakeTerrainChunkFromRegion(String worldId, Path regionDirectory, int chunkX, int chunkZ) {
        if (!Boolean.getBoolean("simlib.terrain.legacy")) {
            var page=AnvilTerrainLodBaker.snapshot(worldId,regionDirectory,chunkX,chunkZ,true);
            page.ifPresent(this::putTerrainChunkSnapshot);
            return page.isPresent();
        }
        Optional<LodTerrainChunk> chunk = AnvilTerrainLodBaker.bakeChunk(worldId, regionDirectory, chunkX, chunkZ);
        chunk.ifPresent(value -> world(worldId).putTerrainChunk(value, terrainFileStore));
        return chunk.isPresent();
    }

    public RegionBakeResult bakeTerrainChunksFromRegionDirectory(String worldId, Path regionDirectory, int maxChunks) {
        if (maxChunks <= 0) {
            return new RegionBakeResult(0, false);
        }
        LodWorld world = world(worldId);
        String cursorKey = worldId + ":" + regionDirectory.toAbsolutePath().normalize();
        RegionBakeCursor cursor = terrainRegionBakeCursors.computeIfAbsent(
                cursorKey,
                ignored -> new RegionBakeCursor(AnvilTerrainLodBaker.listRegionChunks(regionDirectory))
        );
        if (cursor.isEmpty()) {
            terrainRegionBakeCursors.remove(cursorKey, cursor);
            return new RegionBakeResult(0, false);
        }
        int baked = 0;
        int inspected = 0;
        int maxInspected = Math.max(maxChunks * 8, 64);
        List<AnvilTerrainLodBaker.ChunkPos> candidates = new ArrayList<>();
        while (candidates.size() < maxChunks && inspected < maxInspected && cursor.hasNext()) {
            AnvilTerrainLodBaker.ChunkPos chunk = cursor.next();
            inspected++;
            if (world.terrainChunkDataExists(chunk.chunkX(), chunk.chunkZ(), terrainFileStore)) {
                continue;
            }
            candidates.add(chunk);
        }
        if (!Boolean.getBoolean("simlib.terrain.legacy")) {
            for (var chunk:candidates)
                if (bakeTerrainChunkFromRegion(worldId,regionDirectory,chunk.chunkX(),chunk.chunkZ())) baked++;
            return new RegionBakeResult(baked,!cursor.hasNext());
        }
        List<Optional<LodTerrainChunk>> bakedChunks = LodParallelism.mapOrdered(
                candidates,
                2,
                (index, chunk) -> AnvilTerrainLodBaker.bakeChunk(
                        worldId,
                        regionDirectory,
                        chunk.chunkX(),
                        chunk.chunkZ()
                )
        );
        for (Optional<LodTerrainChunk> bakedChunk : bakedChunks) {
            if (bakedChunk.isPresent()) {
                terrainFileStore.saveAsync(bakedChunk.get());
                baked++;
            }
        }
        return new RegionBakeResult(baked, !cursor.hasNext());
    }

    private boolean usePages(String worldId) {
        return terrainPages(worldId)!=null || (!Boolean.getBoolean("simlib.terrain.legacy")
                && java.nio.file.Files.isDirectory(terrainRoot()
                .resolve(worldId.replaceAll("[^A-Za-z0-9_-]","_")).resolve("v3")));
    }

    private int openStoredPages(String worldId,int radius) {
        TerrainStore store=openTerrain(worldId,null);
        store.directoryReady().join();
        return store.count(radius,false);
    }

    public int loadCachedTerrainChunks(String worldId) {
        if (usePages(worldId)) return openStoredPages(worldId,Integer.MAX_VALUE);
        return world(worldId).loadTerrainChunks(terrainFileStore.loadWorld(worldId), terrainFileStore);
    }

    public int loadCachedTerrainChunksInRadius(String worldId, int chunkRadius) {
        if (usePages(worldId)) return openStoredPages(worldId,chunkRadius);
        List<LodTerrainChunk> allChunks = terrainFileStore.loadWorld(worldId);
        List<LodTerrainChunk> filtered = new ArrayList<>();
        for (LodTerrainChunk chunk : allChunks) {
            if (Math.abs(chunk.chunkX()) <= chunkRadius && Math.abs(chunk.chunkZ()) <= chunkRadius) {
                filtered.add(chunk);
            }
        }
        return world(worldId).loadTerrainChunks(filtered, terrainFileStore);
    }

    public int loadCachedTerrainChunksInBlockRadius(String worldId, int blockRadius) {
        if (usePages(worldId)) return openStoredPages(worldId,blockRadius/16);
        List<LodTerrainChunk> allChunks = terrainFileStore.loadWorld(worldId);
        List<LodTerrainChunk> filtered = new ArrayList<>();
        for (LodTerrainChunk chunk : allChunks) {
            int cx = chunk.chunkX();
            int cz = chunk.chunkZ();
            // minimum distance from origin to chunk bounding box
            double dx = 0, dz = 0;
            int xMin = cx * 16, xMax = cx * 16 + 15;
            int zMin = cz * 16, zMax = cz * 16 + 15;
            if (0 < xMin) dx = xMin;
            else if (0 > xMax) dx = -xMax;
            if (0 < zMin) dz = zMin;
            else if (0 > zMax) dz = -zMax;
            if (Math.sqrt(dx * dx + dz * dz) <= blockRadius) {
                filtered.add(chunk);
            }
        }
        return world(worldId).loadTerrainChunks(filtered, terrainFileStore);
    }

    public void putTerrainCell(String worldId, LodTerrainCell cell) {
        world(worldId).putTerrainCell(cell, terrainFileStore);
    }

    public void putTerrainCellSnapshot(LodTerrainSnapshot.Cell snapshot) {
        world(snapshot.worldId()).putTerrainCellSnapshot(snapshot, terrainFileStore);
    }

    public void registerPhysicalEntityShape(String worldId, PhysicalEntityShapeInput input) {
        world(worldId).registerPhysicalEntityShape(input);
    }

    public List<ExposedGridFace> applyPhysicalEntityBlockPatch(
            String worldId, PhysicalEntityBlockPatchInput input, PhysicalEntityPoseInput pose) {
        return world(worldId).applyPhysicalEntityBlockPatch(input, pose);
    }

    public Optional<BodyBlockGrid> physicalEntityBlocks(String worldId, String entityId) {
        var current = worlds.get(worldId);
        return current == null ? Optional.empty() : current.physicalEntityBlocks(entityId);
    }

    public void applyPhysicalEntitySurfacePatch(String worldId, PhysicalEntitySurfacePatchInput input) {
        world(worldId).applyPhysicalEntitySurfacePatch(input);
    }

    public void applyPhysicalEntitySurfacePatch(
            String worldId,
            PhysicalEntitySurfacePatchInput input,
            PhysicalEntityPoseInput pose
    ) {
        world(worldId).applyPhysicalEntitySurfacePatch(input, pose);
    }

    public void updatePhysicalEntityPose(String worldId, PhysicalEntityPoseInput input) {
        world(worldId).updatePhysicalEntityPose(input);
    }

    public void updatePhysicalEntityPoses(
            String worldId,
            java.util.Collection<PhysicalEntityPoseInput> inputs
    ) {
        world(worldId).updatePhysicalEntityPoses(inputs);
    }

    public void removePhysicalEntity(String worldId, String entityId) {
        world(worldId).removePhysicalEntity(entityId);
    }

    public void updateVolumetricThermalSources(
            String worldId,
            java.util.Collection<VolumetricThermalSource> sources,
            java.util.Collection<String> removedEntityIds
    ) {
        updateVolumetricThermalSources(worldId, "mc:", sources, removedEntityIds);
    }

    /**
     * Same as {@link #updateVolumetricThermalSources(String, java.util.Collection,
     * java.util.Collection)} but with an explicit entity-id namespace prefix, so
     * non-Minecraft backends do not have to bypass the queue to keep their ids apart.
     */
    public void updateVolumetricThermalSources(
            String worldId,
            String entityIdPrefix,
            java.util.Collection<VolumetricThermalSource> sources,
            java.util.Collection<String> removedEntityIds
    ) {
        world(worldId).updateVolumetricThermalSources(entityIdPrefix, sources, removedEntityIds);
    }

    public void removeVolumetricThermalSource(String worldId, String entityId) {
        world(worldId).removeVolumetricThermalSource(entityId);
    }

    /** See {@link LodWorld#nearestDynamicEntity}. */
    public LodWorld.NeighborHit nearestDynamicEntity(
            String worldId,
            com.verr1.simlib.core.math.Vec3d position,
            double maxRange,
            java.util.Set<String> excludeEntityIds
    ) {
        return world(worldId).nearestDynamicEntity(position, maxRange, excludeEntityIds);
    }

    public void putOmniThermalSource(String worldId, OmniThermalSource source) {
        world(worldId).putOmniThermalSource(source);
    }

    public void removeOmniThermalSource(String worldId, String entityId) {
        world(worldId).removeOmniThermalSource(entityId);
    }

    public void putRadarSignature(String worldId, String entityId, RadarSignature signature) {
        world(worldId).putRadarSignature(entityId, signature);
    }

    public void removeRadarSignature(String worldId, String entityId) {
        world(worldId).removeRadarSignature(entityId);
    }

    public void putSensorMaterial(String worldId, SensorMaterialProfile profile) {
        world(worldId).putSensorMaterial(profile);
    }

    public void setSensorNoiseSeed(String worldId, long seed) {
        world(worldId).setSensorNoiseSeed(seed);
    }

    public void putRadarDecoySource(String worldId, RadarDecoySource source) {
        world(worldId).putRadarDecoySource(source);
    }

    public void putRadarDecoySource(String worldId, RadarDecoySource source, long nowNanos) {
        world(worldId).putRadarDecoySource(source, nowNanos);
    }

    public void removeRadarDecoySource(String worldId, String sourceId) {
        world(worldId).removeRadarDecoySource(sourceId);
    }

    public void putRadarTargetAttributes(
            String worldId,
            String entityId,
            RadarTargetAttributes attributes
    ) {
        world(worldId).putRadarTargetAttributes(entityId, attributes);
    }

    public void removeRadarTargetAttributes(String worldId, String entityId) {
        world(worldId).removeRadarTargetAttributes(entityId);
    }

    public void putRadarJammerSource(String worldId, RadarJammerSource source) {
        world(worldId).putRadarJammerSource(source);
    }

    public void removeRadarJammerSource(String worldId, String sourceId) {
        world(worldId).removeRadarJammerSource(sourceId);
    }

    public void putIrDecoySource(String worldId, IrDecoySource source) {
        world(worldId).putIrDecoySource(source);
    }

    public void putIrDecoySource(String worldId, IrDecoySource source, long nowNanos) {
        world(worldId).putIrDecoySource(source, nowNanos);
    }

    public void removeIrDecoySource(String worldId, String sourceId) {
        world(worldId).removeIrDecoySource(sourceId);
    }

    public OcclusionBatchResult queryOcclusionBatch(String worldId, OcclusionBatchInput input) {
        Objects.requireNonNull(input, "input");
        LodWorld world = worlds.get(worldId);
        if (world == null) {
            java.util.List<OcclusionRayResult> results = new java.util.ArrayList<>(input.rays().size());
            for (OcclusionRayInput ray : input.rays()) {
                results.add(new OcclusionRayResult(ray.rayId(), false, OccluderType.NONE, null, Double.POSITIVE_INFINITY));
            }
            return new OcclusionBatchResult(results, 0L, 0L);
        }
        return world.queryOcclusionBatch(input);
    }

    public PropagationHit tracePropagation(String worldId, PropagationRay ray) {
        Objects.requireNonNull(ray, "ray");
        LodWorld world = worlds.get(worldId);
        return world == null ? PropagationHit.miss(ray.rayId()) : world.tracePropagation(ray);
    }

    public PropagationSurfaceHit tracePropagationSurface(String worldId, PropagationRay ray) {
        Objects.requireNonNull(ray, "ray");
        LodWorld world = worlds.get(worldId);
        return world == null
                ? new PropagationSurfaceHit(PropagationHit.miss(ray.rayId()), null)
                : world.tracePropagationSurface(ray);
    }

    public java.util.List<PropagationSurfaceHit> querySurfaceBatch(
            String worldId,
            java.util.List<PropagationRay> rays
    ) {
        Objects.requireNonNull(rays, "rays");
        LodWorld world = worlds.get(worldId);
        return world == null ? java.util.List.of() : world.querySurfaceBatch(rays);
    }

    public PropagationPathResult traceSignalPath(
            String worldId,
            PropagationRay ray,
            SensorBand band,
            int maxTransmissionLayers
    ) {
        Objects.requireNonNull(ray, "ray");
        LodWorld world = worlds.get(worldId);
        return world == null
                ? new PropagationPathResult(ray.rayId(), List.of(), 1.0, false, false)
                : world.traceSignalPath(ray, band, maxTransmissionLayers);
    }

    public IrSeekerFrameResult queryIrSeekerFrame(String worldId, IrSeekerFrameQuery query) {
        Objects.requireNonNull(query, "query");
        long startedNanos = System.nanoTime();
        LodWorld world = worlds.get(worldId);
        try {
            IrSeekerFrameResult result;
            if (world == null) {
                result = new IrSeekerFrameResult(
                        query.seekerId(),
                        query.width(),
                        query.height(),
                        new float[query.width() * query.height()],
                        0.0f,
                        0.0f,
                        0,
                        0,
                        0,
                        0L,
                        0L,
                        0L
                );
            } else {
                result = world.queryIrSeekerFrame(query);
            }
            IrDebugTraceRecorder.recordSuccess(worldId, query, result, elapsedMillis(startedNanos));
            return result;
        } catch (RuntimeException error) {
            IrDebugTraceRecorder.recordError(worldId, query, error, elapsedMillis(startedNanos));
            throw error;
        }
    }

    public List<IrSeekerFrameResult> queryIrSeekerFrames(String worldId, List<IrSeekerFrameQuery> queries) {
        Objects.requireNonNull(queries, "queries");
        if (queries.isEmpty()) {
            return List.of();
        }
        long startedNanos = System.nanoTime();
        LodWorld world = worlds.get(worldId);
        try {
            List<IrSeekerFrameResult> results;
            if (world == null) {
                results = LodParallelism.mapOrdered(
                        queries,
                        8,
                        (index, query) -> new IrSeekerFrameResult(
                                query.seekerId(),
                                query.width(),
                                query.height(),
                                new float[query.width() * query.height()],
                                0.0f,
                                0.0f,
                                0,
                                0,
                                0,
                                0L,
                                0L,
                                0L
                        )
                );
            } else {
                results = world.queryIrSeekerFrames(queries);
            }
            IrDebugTraceRecorder.recordBatchSuccess(worldId, queries, results, elapsedMillis(startedNanos));
            return results;
        } catch (RuntimeException error) {
            for (IrSeekerFrameQuery query : queries) {
                IrDebugTraceRecorder.recordError(worldId, query, error, elapsedMillis(startedNanos));
            }
            throw error;
        }
    }

    private static double elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000.0;
    }

    public SeekerSearchResult searchSeeker(String worldId, SeekerQuery query) {
        Objects.requireNonNull(query, "query");
        long startedNanos = System.nanoTime();
        LodWorld world = worlds.get(worldId);
        try {
            SeekerSearchResult result = world == null
                    ? new SeekerSearchResult(query.seekerId(), java.util.List.of(), 0, 0, 0, 0L, 0L, 0L)
                    : world.searchSeeker(query);
            IrDebugTraceRecorder.recordSeekerSearch(worldId, query, result, elapsedMillis(startedNanos));
            return result;
        } catch (RuntimeException error) {
            IrDebugTraceRecorder.recordSeekerSearchError(worldId, query, error, elapsedMillis(startedNanos));
            throw error;
        }
    }

    public RenderedLodWorldSnapshot renderSnapshot(String worldId, int faceResolution) {
        return renderSnapshot(worldId, faceResolution, true);
    }

    public RenderedLodWorldSnapshot renderSnapshot(String worldId, int faceResolution, boolean includeTerrain) {
        LodWorld world = worlds.get(worldId);
        if (world == null) {
            return RenderedLodWorldSnapshot.empty(worldId);
        }
        return world.renderSnapshot(faceResolution, includeTerrain);
    }

    public LodTerrainSnapshot.Page terrainCellsPage(String worldId, double x, double z, double radius, int maxCells) {
        LodWorld world = worlds.get(worldId);
        if (world == null) {
            return new LodTerrainSnapshot.Page(java.util.List.of(), false);
        }
        return world.terrainCellsPage(x, z, radius, maxCells);
    }

    public LodTerrainSnapshot.ChunkInfoPage terrainChunkInfoPage(String worldId, double x, double z, double radius, int maxChunks) {
        LodWorld world = worlds.get(worldId);
        if (world == null) {
            return new LodTerrainSnapshot.ChunkInfoPage(java.util.List.of(), false);
        }
        return world.terrainChunkInfoPage(x, z, radius, maxChunks);
    }

    public LodTerrainSnapshot.ChunkInfoPage terrainChunkInfoPageIncludingStored(String worldId, double x, double z, double radius, int maxChunks) {
        if (maxChunks <= 0) {
            return new LodTerrainSnapshot.ChunkInfoPage(java.util.List.of(), false);
        }
        TerrainStore pages = terrainPages(worldId);
        if (pages != null) {
            return pages.infos(x,z,radius,maxChunks,false);
        }
        Map<String, LodTerrainSnapshot.ChunkInfo> byKey = new LinkedHashMap<>();
        LodWorld world = worlds.get(worldId);
        if (world != null) {
            LodTerrainSnapshot.ChunkInfoPage memoryPage = world.terrainChunkInfoPage(x, z, Double.POSITIVE_INFINITY, Integer.MAX_VALUE);
            for (LodTerrainSnapshot.ChunkInfo info : memoryPage.chunks()) {
                byKey.put(terrainInfoKey(info), info);
            }
        }
        for (LodTerrainSnapshot.ChunkInfo info : terrainFileStore.listChunkInfos(worldId)) {
            byKey.putIfAbsent(terrainInfoKey(info), info);
        }
        List<LodTerrainSnapshot.ChunkInfo> selected = new ArrayList<>();
        for (LodTerrainSnapshot.ChunkInfo info : byKey.values()) {
            if (terrainChunkInfoInRange(info, x, z, radius)) {
                selected.add(info);
            }
        }
        selected.sort(Comparator
                .comparingDouble((LodTerrainSnapshot.ChunkInfo info) -> terrainChunkInfoDistanceSq(info, x, z))
                .thenComparingInt(LodTerrainSnapshot.ChunkInfo::chunkX)
                .thenComparingInt(LodTerrainSnapshot.ChunkInfo::chunkZ));
        boolean truncated = selected.size() > maxChunks;
        if (truncated) {
            selected = new ArrayList<>(selected.subList(0, maxChunks));
        }
        return new LodTerrainSnapshot.ChunkInfoPage(selected, truncated);
    }

    public Optional<LodTerrainChunk> terrainChunk(String worldId, int chunkX, int chunkZ) {
        LodWorld world = worlds.get(worldId);
        if (world == null) {
            return Optional.empty();
        }
        return world.terrainChunk(chunkX, chunkZ);
    }

    public Optional<LodTerrainChunk> terrainChunk(String worldId, int chunkX, int chunkZ, boolean full) {
        LodWorld world = full ? world(worldId) : worlds.get(worldId);
        if (world == null) {
            return Optional.empty();
        }
        return world.terrainChunk(chunkX, chunkZ, full, terrainFileStore);
    }

    public RadarQueryResult queryRadar(String worldId, RadarQuery query) {
        Objects.requireNonNull(query, "query");
        LodWorld world = worlds.get(worldId);
        return world == null
                ? new RadarQueryResult(query.radarId(), List.of(), 0, 0, 0, 0, 0L, 0L, 0L, 0L)
                : world.queryRadar(query);
    }

    public List<RadarQueryResult> queryRadars(String worldId, List<RadarQuery> queries) {
        Objects.requireNonNull(queries, "queries");
        LodWorld world = worlds.get(worldId);
        if (world != null) {
            return world.queryRadars(queries);
        }
        return queries.stream()
                .map(query -> {
                    Objects.requireNonNull(query, "query");
                    return new RadarQueryResult(
                            query.radarId(), List.of(), 0, 0, 0, 0, 0L, 0L, 0L, 0L
                    );
                })
                .toList();
    }

    public SensorFrameBatchResult querySensorFrame(
            String worldId,
            List<RadarQuery> radarQueries,
            List<IrSeekerFrameQuery> infraredQueries
    ) {
        Objects.requireNonNull(radarQueries, "radarQueries");
        Objects.requireNonNull(infraredQueries, "infraredQueries");
        LodWorld world = worlds.get(worldId);
        if (world != null) {
            return world.querySensorFrame(radarQueries, infraredQueries);
        }
        long now = System.nanoTime();
        List<RadarQueryResult> radar = radarQueries.stream()
                .map(query -> new RadarQueryResult(
                        query.radarId(), List.of(), 0, 0, 0, 0,
                        0L, 0L, 0L, 0L
                ))
                .toList();
        List<IrSeekerFrameResult> infrared = infraredQueries.stream()
                .map(query -> new IrSeekerFrameResult(
                        query.seekerId(), query.width(), query.height(),
                        new float[query.width() * query.height()],
                        0.0f, 0.0f, 0, 0, 0, 0L, 0L, 0L
                ))
                .toList();
        return new SensorFrameBatchResult(
                radar,
                infrared,
                new SensorFrameTiming(now, now, now, now, now)
        );
    }

    public void recordIrOutputDelivery(
            String worldId,
            String seekerId,
            long captureNanos,
            long deliveredNanos
    ) {
        LodWorld world = worlds.get(worldId);
        if (world != null) {
            world.recordIrOutputDelivery(seekerId, captureNanos, deliveredNanos);
        }
    }

    public void recordRadarOutputDelivery(
            String worldId,
            String radarId,
            long captureNanos,
            long deliveredNanos
    ) {
        LodWorld world = worlds.get(worldId);
        if (world != null) {
            world.recordRadarOutputDelivery(radarId, captureNanos, deliveredNanos);
        }
    }

    public Optional<RadarTargetState> predictRadarTargetForDelivery(
            String worldId,
            String radarId,
            String targetId,
            long deliveredNanos
    ) {
        LodWorld world = worlds.get(worldId);
        return world == null
                ? Optional.empty()
                : world.predictRadarTargetForDelivery(radarId, targetId, deliveredNanos);
    }

    public RadarScanResult scanRadar(String worldId, RadarScanRequest request) {
        Objects.requireNonNull(request, "request");
        LodWorld world = worlds.get(worldId);
        if (world == null) {
            RadarQuery query = request.query();
            RadarQueryResult empty = new RadarQueryResult(
                    query.radarId(), List.of(), 0, 0, 0, 0, 0L, 0L, 0L, 0L
            );
            long nextScan = Long.MAX_VALUE - request.timestampNanos() < request.scanIntervalNanos()
                    ? Long.MAX_VALUE
                    : request.timestampNanos() + request.scanIntervalNanos();
            return new RadarScanResult(
                    query.radarId(), true, 1L, request.timestampNanos(), nextScan, empty
            );
        }
        return world.scanRadar(request);
    }

    public Optional<RadarTargetState> radarTargetState(String worldId, String targetId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? Optional.empty() : world.radarTargetState(targetId);
    }

    public RadarTargetMemory radarTargetMemory(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? null : world.radarTargetMemory();
    }

    public com.verr1.simlib.core.radar.RadarDataLink radarDataLink(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? null : world.radarDataLink();
    }

    public Optional<com.verr1.simlib.core.radar.DataLinkMessage> radarDataLinkLatest(
            String worldId,
            String targetId,
            long nowNanos
    ) {
        LodWorld world = worlds.get(worldId);
        return world == null
                ? Optional.empty()
                : world.radarDataLinkLatest(targetId, nowNanos);
    }

    public int pruneRadarDataLink(String worldId, long nowNanos) {
        LodWorld world = worlds.get(worldId);
        return world == null ? 0 : world.pruneRadarDataLink(nowNanos);
    }

    public SearchRadarFrame updateSearchRadar(String worldId, SearchRadarRequest request) {
        return world(worldId).updateSearchRadar(request);
    }

    public FireControlRadarResult updateFireControlRadar(
            String worldId,
            FireControlRadarRequest request
    ) {
        return world(worldId).updateFireControlRadar(request);
    }

    public ActiveRadarSeekerResult updateActiveRadarSeeker(
            String worldId,
            ActiveRadarSeekerRequest request
    ) {
        return world(worldId).updateActiveRadarSeeker(request);
    }

    public SemiActiveRadarSeekerResult updateSemiActiveRadarSeeker(
            String worldId,
            SemiActiveRadarSeekerRequest request
    ) {
        return world(worldId).updateSemiActiveRadarSeeker(request);
    }

    public PassiveRadarSeekerResult updatePassiveRadarSeeker(
            String worldId,
            PassiveRadarSeekerRequest request
    ) {
        return world(worldId).updatePassiveRadarSeeker(request);
    }

    public void clearGameplayRadar(String worldId, String radarId) {
        LodWorld world = worlds.get(worldId);
        if (world != null) {
            world.clearGameplayRadar(radarId);
        }
    }

    public void clearSeekerState(String worldId, String seekerId) {
        LodWorld world = worlds.get(worldId);
        if (world != null) {
            world.clearSeekerState(seekerId);
        }
    }

    public RadarLaunchResult launchRadarWeapon(String worldId, RadarLaunchRequest request) {
        return world(worldId).launchRadarWeapon(request);
    }

    public RadarWeaponStatus updateRadarWeapon(
            String worldId,
            RadarWeaponGuidanceUpdate update
    ) {
        return world(worldId).updateRadarWeapon(update);
    }

    public RadarWeaponStatus finishRadarWeapon(
            String worldId,
            String weaponId,
            RadarWeaponState outcome
    ) {
        return world(worldId).finishRadarWeapon(weaponId, outcome);
    }

    public java.util.List<RadarWeaponStatus> radarWeaponStatuses(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? java.util.List.of() : world.radarWeaponStatuses();
    }

    public int pruneRadarWeapons(String worldId, long nowNanos) {
        LodWorld world = worlds.get(worldId);
        return world == null ? 0 : world.pruneRadarWeapons(nowNanos);
    }

    public int pruneRadarTargetMemory(String worldId, long nowNanos) {
        LodWorld world = worlds.get(worldId);
        return world == null ? 0 : world.pruneRadarTargetMemory(nowNanos);
    }

    public int pruneExpiredDecoys(String worldId, long nowNanos) {
        LodWorld world = worlds.get(worldId);
        return world == null ? 0 : world.pruneExpiredDecoys(nowNanos);
    }

    public RadarRwrSensor radarRwrSensor(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? null : world.radarRwrSensor();
    }

    public void recordRadarEmission(String worldId, RadarEmission emission) {
        world(worldId).recordRadarEmission(emission);
    }

    public List<RadarEmission> radarEmissions(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? List.of() : world.radarEmissions();
    }

    public List<RadarRwrWarning> updateRadarWarnings(
            String worldId,
            String receiverId,
            com.verr1.simlib.core.math.Vec3d receiverPosition,
            com.verr1.simlib.core.math.Vec3d forward,
            com.verr1.simlib.core.math.Vec3d up,
            java.util.Set<String> ownRadarIds,
            long timestampNanos
    ) {
        LodWorld world = worlds.get(worldId);
        return world == null
                ? List.of()
                : world.updateRadarWarnings(
                        receiverId, receiverPosition, forward, up, ownRadarIds, timestampNanos
                );
    }

    public List<RadarRwrWarning> radarWarnings(String worldId, String receiverId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? List.of() : world.radarRwrSensor().warnings(receiverId);
    }

    public void putRadarRwrReceiverMarker(String worldId, RadarRwrReceiverMarker marker) {
        world(worldId).putRadarRwrReceiverMarker(marker);
    }

    public void removeRadarRwrReceiverMarker(String worldId, String receiverId) {
        world(worldId).removeRadarRwrReceiverMarker(receiverId);
    }

    public List<RadarRwrReceiverMarker> radarRwrReceiverMarkers(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? List.of() : world.radarRwrReceiverMarkers();
    }

    public List<RadarRwrReceiver> radarRwrReceivers(String worldId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? List.of() : world.radarRwrReceivers();
    }

    public RadarRwrReceiver radarRwrReceiver(String worldId, String receiverId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? null : world.radarRwrReceiver(receiverId);
    }

    public List<RadarRwrAlert> updateRadarRwrAlerts(
            String worldId, String receiverId, long timestampNanos
    ) {
        LodWorld world = worlds.get(worldId);
        return world == null
                ? List.of()
                : world.updateRadarRwrAlerts(receiverId, timestampNanos);
    }

    public List<RadarRwrAlert> updateRadarRwrAlerts(String worldId, long timestampNanos) {
        LodWorld world = worlds.get(worldId);
        return world == null ? List.of() : world.updateRadarRwrAlerts(timestampNanos);
    }

    public List<RadarRwrAlert> radarRwrAlerts(String worldId, String receiverId) {
        LodWorld world = worlds.get(worldId);
        return world == null ? List.of() : world.radarRwrAlerts(receiverId);
    }

    public List<LodTerrainChunk> terrainChunks(
            String worldId,
            List<LodTerrainSnapshot.ChunkInfo> requested
    ) {
        if (requested.isEmpty()) {
            return List.of();
        }
        LodWorld world = world(worldId);
        if (world.terrainPages()!=null) {
            List<LodTerrainChunk> result=new ArrayList<>();
            for (var info:requested)
                world.terrainPages().legacyView(info.chunkX(),info.chunkZ(),true).ifPresent(result::add);
            return result;
        }
        Map<String, LodTerrainChunk> storedByKey = new LinkedHashMap<>();
        for (LodTerrainChunk chunk : terrainFileStore.loadMany(worldId, requested)) {
            storedByKey.put(chunk.chunkX() + "," + chunk.chunkZ(), chunk);
        }
        List<LodTerrainChunk> result = new ArrayList<>(requested.size());
        for (LodTerrainSnapshot.ChunkInfo info : requested) {
            LodTerrainChunk stored = storedByKey.get(terrainInfoKey(info));
            if (stored != null) {
                result.add(stored);
                continue;
            }
            world.terrainChunk(info.chunkX(), info.chunkZ()).ifPresent(result::add);
        }
        return result;
    }

    private static String terrainInfoKey(LodTerrainSnapshot.ChunkInfo info) {
        return info.chunkX() + "," + info.chunkZ();
    }

    private static boolean terrainChunkInfoInRange(LodTerrainSnapshot.ChunkInfo info, double x, double z, double radius) {
        if (Double.isNaN(x) || Double.isNaN(z)) {
            return true;
        }
        double minX = info.chunkX() * 16.0;
        double minZ = info.chunkZ() * 16.0;
        double maxX = minX + 16.0;
        double maxZ = minZ + 16.0;
        double dx = x < minX ? minX - x : Math.max(0.0, x - maxX);
        double dz = z < minZ ? minZ - z : Math.max(0.0, z - maxZ);
        return dx * dx + dz * dz <= radius * radius;
    }

    static double terrainChunkInfoDistanceSq(LodTerrainSnapshot.ChunkInfo info, double x, double z) {
        if (Double.isNaN(x) || Double.isNaN(z)) {
            return 0.0;
        }
        double centerX = info.chunkX() * 16.0 + 8.0;
        double centerZ = info.chunkZ() * 16.0 + 8.0;
        double dx = centerX - x;
        double dz = centerZ - z;
        return dx * dx + dz * dz;
    }

    public Stats stats() {
        int blockCount = 0;
        int glowingBoxCount = 0;
        int physicalEntityCount = 0;
        int zeroThermalSignalPhysicalEntityCount = 0;
        float physicalEntityTotalThermalSignal = 0.0f;
        int volumetricThermalSourceCount = 0;
        int playerMarkerCount = 0;
        int terrainChunkCount = 0;
        int terrainCellCount = 0;
        for (LodWorld world : worlds.values()) {
            blockCount += world.blockCount();
            glowingBoxCount += world.glowingBoxCount();
            physicalEntityCount += world.physicalEntityCount();
            zeroThermalSignalPhysicalEntityCount += world.zeroThermalSignalPhysicalEntityCount();
            physicalEntityTotalThermalSignal += world.physicalEntityTotalThermalSignal();
            volumetricThermalSourceCount += world.volumetricThermalSourceCount();
            playerMarkerCount += world.playerMarkerCount();
            terrainChunkCount += world.terrainChunkCount();
            terrainCellCount += world.terrainCellCount();
        }
        return new Stats(
                worlds.size(),
                blockCount,
                glowingBoxCount,
                physicalEntityCount,
                zeroThermalSignalPhysicalEntityCount,
                physicalEntityTotalThermalSignal,
                volumetricThermalSourceCount,
                playerMarkerCount,
                terrainChunkCount,
                terrainCellCount,
                version.get()
        );
    }

    private void markChanged() {
        synchronized (versionMonitor) {
            version.incrementAndGet();
            versionMonitor.notifyAll();
        }
    }

    @Override
    public void close() {
        synchronized (this) { closed=true; }
        try { clear(); } finally { terrainFileStore.close(); }
    }

    public record Stats(
            int worlds,
            int lodBlocks,
            int glowingBoxes,
            int physicalEntities,
            int zeroThermalSignalPhysicalEntities,
            float physicalEntityThermalSignal,
            int volumetricThermalSources,
            int playerMarkers,
            int terrainChunks,
            int terrainCells,
            long version
    ) {
        public String formatDebugLine() {
            return "simlib lod: worlds=%d lodBlocks=%d terrainChunks=%d terrainCells=%d glowingBoxes=%d physicalEntities=%d zeroThermalSignalPhysicalEntities=%d physicalEntityThermalSignal=%s volumetricThermalSources=%d players=%d version=%d"
                    .formatted(
                            worlds,
                            lodBlocks,
                            terrainChunks,
                            terrainCells,
                            glowingBoxes,
                            physicalEntities,
                            zeroThermalSignalPhysicalEntities,
                            physicalEntityThermalSignal,
                            volumetricThermalSources,
                            playerMarkers,
                            version
                    );
        }
    }

    public record RegionBakeResult(int bakedChunks, boolean complete) {
    }

    private static final class RegionBakeCursor {
        private final List<AnvilTerrainLodBaker.ChunkPos> chunks;
        private int index;

        RegionBakeCursor(List<AnvilTerrainLodBaker.ChunkPos> chunks) {
            this.chunks = List.copyOf(chunks);
        }

        boolean isEmpty() {
            return chunks.isEmpty();
        }

        boolean hasNext() {
            return index < chunks.size();
        }

        AnvilTerrainLodBaker.ChunkPos next() {
            return chunks.get(index++);
        }
    }
}
