package com.verr1.simlib.core.propagation;


import com.verr1.simlib.core.sensor.SensorBand;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.LodParallelism;
import com.verr1.simlib.core.math.Vec3d;

import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Objects;

/**
 * Immutable, sensor-independent view of terrain and dynamic geometry for one world snapshot.
 * Signal emission, reflection and receiver behavior deliberately live outside this class.
 */
public final class GeometryPropagationService {
    private final HybridTerrainIndex terrainIndex;
    private volatile boolean incompleteTerrain;

    /** A new quality accumulator, sharing the same immutable geometry. */
    public GeometryPropagationService queryScope() {
        return terrainIndex.paged() ? new GeometryPropagationService(terrainIndex,dynamicIndex,worldVersion,
                terrainVersion,dynamicVersion,sensorMaterials,sensorNoiseSeed) : this;
    }

    public boolean pagedTerrain() { return terrainIndex.paged(); }

    public boolean terrainComplete() { return !incompleteTerrain; }

    private final DynamicOcclusionIndex dynamicIndex;
    private final long worldVersion;
    private final long terrainVersion;
    private final long dynamicVersion;
    private final long sensorNoiseSeed;
    private final SensorMaterialRegistry sensorMaterials;

    public GeometryPropagationService(
            HybridTerrainIndex terrainIndex,
            DynamicOcclusionIndex dynamicIndex,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion
    ) {
        this(
                terrainIndex, dynamicIndex, worldVersion, terrainVersion, dynamicVersion,
                new SensorMaterialRegistry(), 0L
        );
    }

    public GeometryPropagationService(
            HybridTerrainIndex terrainIndex,
            DynamicOcclusionIndex dynamicIndex,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion,
            SensorMaterialRegistry sensorMaterials
    ) {
        this(
                terrainIndex, dynamicIndex, worldVersion, terrainVersion, dynamicVersion,
                sensorMaterials, 0L
        );
    }

    public GeometryPropagationService(
            HybridTerrainIndex terrainIndex,
            DynamicOcclusionIndex dynamicIndex,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion,
            SensorMaterialRegistry sensorMaterials,
            long sensorNoiseSeed
    ) {
        this.terrainIndex = Objects.requireNonNull(terrainIndex, "terrainIndex");
        this.dynamicIndex = Objects.requireNonNull(dynamicIndex, "dynamicIndex");
        this.worldVersion = worldVersion;
        this.terrainVersion = terrainVersion;
        this.dynamicVersion = dynamicVersion;
        this.sensorNoiseSeed = sensorNoiseSeed;
        this.sensorMaterials = Objects.requireNonNull(sensorMaterials, "sensorMaterials");
    }

    public long worldVersion() {
        return worldVersion;
    }

    public long terrainVersion() {
        return terrainVersion;
    }

    public long dynamicVersion() {
        return dynamicVersion;
    }

    public long sensorNoiseSeed() {
        return sensorNoiseSeed;
    }

    public SensorMaterialProfile material(String materialId) {
        return sensorMaterials.get(materialId);
    }

    public SensorMaterialRegistry materials() {
        return sensorMaterials;
    }

    public boolean visible(PropagationRay ray) {
        return !traceFirstOcclusion(ray).blocked();
    }

    /**
     * Low-allocation compatibility path for the legacy occlusion API. Unlike routing the
     * request through {@link PropagationRay}, this creates only the public result object:
     * filters, detailed hit positions and intermediate propagation hits are unnecessary for
     * callers that only request the first blocker and its distance.
     */
    public OcclusionBatchResult traceOcclusionBatch(
            List<OcclusionRayInput> rays,
            double opaqueThreshold
    ) {
        Objects.requireNonNull(rays, "rays");
        double effectiveOpaqueThreshold =
                !Double.isFinite(opaqueThreshold) || opaqueThreshold < 0.0
                        ? OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD
                        : opaqueThreshold;
        List<OcclusionRayResult> results = LodParallelism.mapOrdered(
                rays,
                64,
                (index, ray) -> traceOcclusion(ray, effectiveOpaqueThreshold)
        );
        return new OcclusionBatchResult(results, worldVersion, terrainVersion);
    }

    private OcclusionRayResult traceOcclusion(
            OcclusionRayInput ray,
            double opaqueThreshold
    ) {
        Objects.requireNonNull(ray, "ray");
        Vec3d origin = ray.origin();
        Vec3d target = ray.target();
        if (!OcclusionMath.finite(origin)
                || !OcclusionMath.finite(target)
                || OcclusionMath.length(origin, target) <= OcclusionMath.EPSILON) {
            return new OcclusionRayResult(
                    ray.rayId(), false, OccluderType.NONE, null, Double.POSITIVE_INFINITY
            );
        }

        OcclusionHit terrainHit = terrainIndex.hitSegment(origin, target, opaqueThreshold);
        OcclusionHit dynamicHit = dynamicIndex.hitSegment(
                origin, target, ray.sourceEntityId(), ray.targetEntityId()
        );
        OcclusionHit best = closest(terrainHit, dynamicHit);
        return new OcclusionRayResult(
                ray.rayId(),
                best.blocked(),
                best.occluderType(),
                best.occluderId(),
                best.hitDistance(), best.terrainComplete()
        );
    }

    public PropagationHit traceFirst(PropagationRay ray) {
        OcclusionHit best = traceFirstOcclusion(ray);
        if (!best.blocked()) {
            return new PropagationHit(ray.rayId(), OccluderType.NONE, null, Double.POSITIVE_INFINITY, null, best.terrainComplete());
        }
        return new PropagationHit(
                ray.rayId(),
                best.occluderType(),
                best.occluderId(),
                best.hitDistance(),
                positionAtDistance(ray.origin(), ray.target(), best.hitDistance()), best.terrainComplete()
        );
    }

    /**
     * Returns the first geometric blocker without constructing a world-space hit position.
     * Adaptive visibility and other high-volume callers need identity and depth only.
     */
    public OcclusionHit traceFirstOcclusion(PropagationRay ray) {
        Objects.requireNonNull(ray, "ray");
        if (!OcclusionMath.finite(ray.origin())
                || !OcclusionMath.finite(ray.target())
                || OcclusionMath.length(ray.origin(), ray.target()) <= OcclusionMath.EPSILON) {
            return OcclusionHit.NONE;
        }

        PropagationFilter filter = ray.filter();
        OcclusionHit terrainHit = filter.testTerrain()
                ? terrainIndex.hitSegment(ray.origin(), ray.target(), filter.terrainOpaqueThreshold())
                : OcclusionHit.NONE;
        OcclusionHit dynamicHit = filter.testDynamicEntities()
                ? dynamicIndex.hitSegment(ray.origin(), ray.target(), filter.ignoredEntityIds())
                : OcclusionHit.NONE;
        return closest(terrainHit, dynamicHit);
    }

    /**
     * Batched {@link #traceFirstOcclusion} for high-volume callers that need identity and
     * depth only (IR maintenance probes, early-out sampling). Unlike
     * {@link #traceSurfaceBatch} this skips hit-position construction, material lookup and
     * per-entity surface data: each ray runs the exact same terrain and dynamic segment
     * tests and returns the raw {@link OcclusionHit}, so blocked state, occluder identity
     * and hit distance are identical to the surface path by construction.
     */
    public List<OcclusionHit> traceFirstOcclusionBatch(List<PropagationRay> rays) {
        Objects.requireNonNull(rays, "rays");
        return LodParallelism.mapOrdered(
                rays,
                64,
                (index, ray) -> traceFirstOcclusion(ray)
        );
    }

    /**
     * Detailed first hit for the small subset of sensor paths that need a reflection normal.
     * Normal extraction is deliberately kept out of {@link #traceFirst(PropagationRay)} so the
     * high-volume visibility path retains its current allocation and intersection cost.
     */
    public PropagationSurfaceHit traceFirstSurface(PropagationRay ray) {
        return traceFirstSurface(ray, true);
    }

    private PropagationSurfaceHit traceFirstSurface(
            PropagationRay ray,
            boolean includeTerrainNormal
    ) {
        PropagationHit hit = traceFirst(ray);
        if (!hit.blocked() || hit.hitPosition() == null) {
            return new PropagationSurfaceHit(hit, null);
        }
        Vec3d rayDirection = subtract(ray.target(), ray.origin());
        if (hit.occluderType() == OccluderType.PHYSICAL_ENTITY) {
            DynamicOcclusionIndex.SurfaceData surface = dynamicIndex.surfaceData(
                    hit.occluderId(), hit.hitPosition(), rayDirection, hit.hitDistance()
            );
            if (surface != null) {
                SensorMaterialProfile material = sensorMaterials.get(surface.materialId());
                return new PropagationSurfaceHit(
                        hit, surface.normal(), material, surface.temperatureKelvin()
                );
            }
        }
        String materialId = hit.occluderType() == OccluderType.TERRAIN
                ? terrainIndex.surfaceMaterialId(hit.hitPosition(), rayDirection)
                : SensorMaterialProfile.DEFAULT_ID;
        SensorMaterialProfile material = sensorMaterials.get(materialId);
        Vec3d normal = includeTerrainNormal && hit.occluderType() == OccluderType.TERRAIN
                ? terrainIndex.surfaceNormal(ray.origin(), ray.target(), hit.hitDistance())
                : null;
        double temperatureKelvin = hit.occluderType() == OccluderType.TERRAIN
                ? material.defaultSurfaceTemperatureKelvin()
                : Double.NaN;
        return new PropagationSurfaceHit(hit, normal, material, temperatureKelvin);
    }

    /**
     * Batched thermal hits for image sensors. Terrain normals are deliberately omitted because
     * the receiver needs material and temperature only; reflection paths keep using the detailed
     * single-ray entry point above.
     */
    public List<PropagationSurfaceHit> traceSurfaceBatch(List<PropagationRay> rays) {
        return traceSurfaceBatch(rays, null);
    }

    /**
     * Optional diagnostic timing in input order. Each entry measures one complete surface
     * query on its executing thread, excluding dispatch, join and result-list construction.
     * Concurrent entries overlap in wall time; their sum is not batch latency. Passing null
     * uses the ordinary path without per-ray clocks. The caller owns the output array.
     */
    public List<PropagationSurfaceHit> traceSurfaceBatch(List<PropagationRay> rays, long[] elapsedNanos) {
        Objects.requireNonNull(rays, "rays");
        if (elapsedNanos != null && elapsedNanos.length != rays.size()) {
            throw new IllegalArgumentException("timing array must match ray count");
        }
        return List.copyOf(LodParallelism.mapOrdered(
                rays,
                64,
                (index, ray) -> {
                    if (elapsedNanos == null) {
                        return traceFirstSurface(ray, false);
                    }
                    long start = System.nanoTime();
                    PropagationSurfaceHit hit = traceFirstSurface(ray, false);
                    elapsedNanos[index] = System.nanoTime() - start;
                    return hit;
                }
        ));
    }

    public PropagationPathResult traceSignalPath(PropagationRay ray, SensorBand band, int maxLayers) {
        Objects.requireNonNull(ray, "ray");
        SensorBand effectiveBand = band == null ? SensorBand.RADAR : band;
        int limit = Math.max(1, Math.min(2, maxLayers));
        List<PropagationSurfaceHit> hits = new ArrayList<>(limit);
        LinkedHashSet<String> ignored = new LinkedHashSet<>(ray.filter().ignoredEntityIds());
        Vec3d currentOrigin = ray.origin();
        double transmission = 1.0;
        boolean blocked = false;
        boolean complete = true;
        for (int layer = 0; layer < limit; layer++) {
            PropagationFilter filter = new PropagationFilter(
                    ignored,
                    ray.filter().terrainOpaqueThreshold(),
                    ray.filter().testTerrain(),
                    ray.filter().testDynamicEntities()
            );
            PropagationSurfaceHit hit = traceFirstSurface(new PropagationRay(
                    ray.rayId() + ":layer:" + layer, currentOrigin, ray.target(), filter
            ));
            complete &= hit.hit().terrainComplete();
            if (!hit.blocked()) {
                return new PropagationPathResult(ray.rayId(), hits, transmission, false, false,complete);
            }
            hits.add(hit);
            double layerTransmission = materialTransmission(hit.material(), effectiveBand);
            transmission *= layerTransmission;
            if (layerTransmission <= 1.0e-6) {
                blocked = true;
                break;
            }
            if (hit.hit().occluderType() == OccluderType.PHYSICAL_ENTITY
                    && hit.hit().occluderId() != null) {
                ignored.add(hit.hit().occluderId());
            }
            Vec3d direction = normalize(subtract(ray.target(), currentOrigin));
            if (direction == null || hit.hit().hitPosition() == null) {
                blocked = true;
                break;
            }
            currentOrigin = add(hit.hit().hitPosition(), scale(direction, 2.001));
        }
        boolean limitReached = !blocked && hits.size() >= limit;
        return new PropagationPathResult(ray.rayId(), hits, transmission, blocked, limitReached);
    }

    public PropagationBatchResult traceBatch(List<PropagationRay> rays) {
        Objects.requireNonNull(rays, "rays");
        List<PropagationHit> hits = LodParallelism.mapOrdered(
                rays,
                64,
                (index, ray) -> traceFirst(ray)
        );
        return new PropagationBatchResult(hits, worldVersion, terrainVersion, dynamicVersion);
    }

    private OcclusionHit closest(OcclusionHit terrain, OcclusionHit dynamic) {
        OcclusionHit best = terrain.hitDistance() <= dynamic.hitDistance() ? terrain : dynamic;
        if (Double.isFinite(terrain.firstUnknownDistance()) && terrain.firstUnknownDistance() <= best.hitDistance()) {
            incompleteTerrain = true;
            if (best != terrain) return new OcclusionHit(best.occluderType(), best.occluderId(),
                    best.hitDistance(), terrain.firstUnknownDistance());
        }
        return best;
    }

    private static Vec3d positionAtDistance(Vec3d origin, Vec3d target, double distance) {
        double length = OcclusionMath.length(origin, target);
        if (!Double.isFinite(distance) || length <= OcclusionMath.EPSILON) {
            return null;
        }
        double t = Math.max(0.0, Math.min(1.0, distance / length));
        return new Vec3d(
                origin.x() + (target.x() - origin.x()) * t,
                origin.y() + (target.y() - origin.y()) * t,
                origin.z() + (target.z() - origin.z()) * t
        );
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    private static double materialTransmission(SensorMaterialProfile material, SensorBand band) {
        if (material == null) {
            return 0.0;
        }
        return switch (band) {
            case RADAR -> material.radarTransmission();
            case MWIR, LWIR -> material.infraredTransmission();
        };
    }

    private static Vec3d normalize(Vec3d value) {
        double length = Math.sqrt(value.x() * value.x() + value.y() * value.y() + value.z() * value.z());
        return !Double.isFinite(length) || length <= OcclusionMath.EPSILON
                ? null
                : scale(value, 1.0 / length);
    }

    private static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d scale(Vec3d value, double factor) {
        return new Vec3d(value.x() * factor, value.y() * factor, value.z() * factor);
    }
}
