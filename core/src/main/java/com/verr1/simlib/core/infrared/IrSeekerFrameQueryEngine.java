package com.verr1.simlib.core.infrared;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.OcclusionHit;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.radar.RadarHullLinkProbe;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMeasurementQuality;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceFacePatch;
import com.verr1.simlib.core.surface.SurfaceFacePatchBuilder;
import com.verr1.simlib.core.world.SignalTargetIndex;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds an infrared frame as one receiver screen.
 *
 * <p>Geometry rays (one per sampled pixel) only confirm surface visibility and background
 * radiance. Target signal is emitted exclusively by a conservative per-face projection with
 * fractional pixel coverage, so total received radiance and its first moments (the contrast
 * centroid) stay continuous as range, projected size and texture LOD change. Rays never
 * create, replace or suppress target signal; they only gate it.</p>
 */
public final class IrSeekerFrameQueryEngine {
    private static final double EPSILON = 1.0e-6;
    /** Ops gate for the ridge-occlusion early-out (A/B validation and rollback). */
    private static final boolean EARLY_OUT_ENABLED = Boolean.parseBoolean(
            System.getProperty("simlib.ir.earlyout", "true"));
    /** Camera-space near plane used before perspective division of physical faces. */
    private static final double NEAR_CLIP_DISTANCE = 1.0e-3;
    /** Minimum footprint side used when splatting a vanishingly small projection. */
    private static final double MIN_SPREAD_PIXELS = 0.25;
    /** Faces projecting smaller than this emit as one aggregate moment instead of blocks. */
    private static final double AGGREGATE_FACE_MAX_PIXELS = 3.0;
    /** World-space tolerance used when two projected raw faces meet on the same surface. */
    private static final double RAW_FACE_DEPTH_EPSILON_METERS = 1.0e-4;
    /**
     * Independent visibility samples along each pixel edge for exact raw faces. Each sample
     * retains only its nearest surface, so adjacent stepped faces and rear hot faces never
     * contaminate one another through coverage-alpha approximations.
     */
    private static final int RAW_FACE_SUBPIXEL_GRID = 4;
    /** Target screen size of one splat block in the near-field face subdivision. */
    private static final double BLOCK_TARGET_PIXELS = 1.5;
    /**
     * Upper bound on re-traces of one background ray through stacked bounding-box proxies.
     * Each pass resolves at least one proxy, so a small cap bounds cost while covering any
     * realistic lineup.
     */
    private static final int MAX_BACKGROUND_PROXY_PASSES = 4;


    private IrSeekerFrameQueryEngine() {
    }

    /**
     * Debug-only per-phase timing (default off; enable with -Dsimlib.ir.debugTiming=true).
     * Prints one line per query with wall-clock nanoseconds for each IR frame phase.
     */
    private static final boolean DEBUG_TIMING = Boolean.parseBoolean(
            System.getProperty("simlib.ir.debugTiming", "false")
    );
    private static final java.util.concurrent.atomic.LongAdder TIMING_QUERIES =
            new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAdder[] TIMING_NANOS = new java.util.concurrent.atomic.LongAdder[8];

    static {
        for (int i = 0; i < TIMING_NANOS.length; i++) {
            TIMING_NANOS[i] = new java.util.concurrent.atomic.LongAdder();
        }
    }

    private static void debugTiming(String phase, long startedNanos) {
        if (!DEBUG_TIMING) {
            return;
        }
        TIMING_NANOS[phaseIndex(phase)].add(System.nanoTime() - startedNanos);
    }

    private static int phaseIndex(String phase) {
        return switch (phase) {
            case "candidates" -> 0;
            case "pixel-rays" -> 1;
            case "occlusion-batch" -> 2;
            case "background-passes" -> 3;
            case "accumulate" -> 4;
            case "maintenance" -> 5;
            case "early-out" -> 6;
            case "project-synthesize" -> 7;
            default -> throw new IllegalArgumentException(phase);
        };
    }

    private static void printDebugTiming() {
        if (!DEBUG_TIMING) {
            return;
        }
        long queries = TIMING_QUERIES.sum();
        if (queries == 0) {
            return;
        }
        String[] names = {"candidates", "pixel-rays", "occlusion-batch", "background-passes",
                "accumulate", "maintenance", "early-out", "project-synthesize"};
        StringBuilder line = new StringBuilder("IR_DEBUG_TIMING queries=").append(queries);
        for (int i = 0; i < names.length; i++) {
            line.append(' ').append(names[i]).append("Ms=").append(
                    String.format(java.util.Locale.ROOT, "%.3f", TIMING_NANOS[i].sum() / 1_000_000.0 / queries)
            );
        }
        System.out.println(line);
    }

    public static IrSeekerFrameResult query(
            IrSeekerFrameQuery query,
            SignalTargetIndex targetIndex,
            GeometryPropagationService propagation
    ) {
        return query(query, targetIndex, propagation, IrLatencyCompensation.none());
    }

    public static IrSeekerFrameResult query(
            IrSeekerFrameQuery query,
            SignalTargetIndex targetIndex,
            GeometryPropagationService propagation,
            IrLatencyCompensation compensation
    ) {
        return query(query, targetIndex, propagation, compensation, null);
    }

    /**
     * Full engine entry with an optional per-batch probe-cloud cache. The cache only
     * avoids recomputing seeker-independent geometry (world face-centre clouds); every
     * seeker-dependent step and every numeric result is independent of it, so cached and
     * uncached runs produce bit-identical frames.
     */
    public static IrSeekerFrameResult query(
            IrSeekerFrameQuery query,
            SignalTargetIndex targetIndex,
            GeometryPropagationService sharedPropagation,
            IrLatencyCompensation compensation,
            IrProbeCloudCache probeClouds
    ) {
        GeometryPropagationService propagation = sharedPropagation.queryScope();
        IrSeekerFrameQuery effectiveQuery = compensation.predict(query);
        long phaseStart = System.nanoTime();
        if (DEBUG_TIMING) {
            TIMING_QUERIES.increment();
        }
        Frame frame = Frame.from(effectiveQuery);
        CandidateSelection selection = selectCandidates(
                effectiveQuery, frame, targetIndex, compensation
        );
        debugTiming("candidates", phaseStart);
        phaseStart = System.nanoTime();
        FrameAccumulator accumulator = new FrameAccumulator(
                effectiveQuery, propagation.sensorNoiseSeed(),
                mappedSurfaceEntities(selection.accepted()),
                rawSurfaceEntities(selection.accepted()),
                targetIndex
        );

        List<PixelRay> pixelRays = pixelRays(
                effectiveQuery, frame, selection.accepted(), probeClouds
        );
        List<PropagationRay> propagationRays = pixelRays.stream().map(PixelRay::ray).toList();
        IrRayDiagnostics.FrameTrace rayTrace = IrRayDiagnostics.begin(propagationRays);
        debugTiming("pixel-rays", phaseStart);
        phaseStart = System.nanoTime();
        List<PropagationSurfaceHit> occlusionHits = propagation.traceSurfaceBatch(
                propagationRays, rayTrace == null ? null : rayTrace.elapsedNanos);
        debugTiming("occlusion-batch", phaseStart);
        phaseStart = System.nanoTime();
        List<PropagationSurfaceHit> backgroundHits = traceBackgroundThroughProxyShells(
                propagation, propagationRays, occlusionHits,
                mappedSurfaceEntities(selection.accepted()),
                rawSurfaceEntities(selection.accepted()), rayTrace
        );
        if (rayTrace != null) {
            rayTrace.finish(occlusionHits, backgroundHits);
        }
        debugTiming("background-passes", phaseStart);
        phaseStart = System.nanoTime();
        for (int index = 0; index < pixelRays.size(); index++) {
            PixelRay pixelRay = pixelRays.get(index);
            accumulator.receiveSurface(
                    pixelRay.pixelIndex(), backgroundHits.get(index), occlusionHits.get(index),
                    pixelRay.maintenanceTargetId()
            );
        }
        debugTiming("accumulate", phaseStart);
        phaseStart = System.nanoTime();
        // Forced maintenance probes, separate from the image grid. They never repaint a
        // pixel, but their hit fraction gives every physical target a visibility-gated
        // maintenance channel even when the target is smaller than one pixel. This is the
        // "force-verdict ray" path: a distant ship therefore keeps a stable nonzero
        // maintenance fraction instead of blinking with sub-pixel sample hits.
        traceMaintenanceProbes(
                propagation, effectiveQuery, frame, selection.accepted(), accumulator, probeClouds
        );
        debugTiming("maintenance", phaseStart);
        phaseStart = System.nanoTime();
        // Geometric early-out for ridge-hidden raw-face targets (see the skip site in
        // receivePhysical): AABB corner+center rays and maintenance probes both failing
        // means the visibility blend would clamp the target to zero anyway.
        if (EARLY_OUT_ENABLED) {
            accumulator.fullyOccludedRawFaces = fullyOccludedRawFaceTargets(
                    propagation, effectiveQuery, frame, selection.accepted(), accumulator
            );
        }
        debugTiming("early-out", phaseStart);
        phaseStart = System.nanoTime();

        for (TargetCandidate candidate : selection.accepted()) {
            if (candidate.target().physicalEntity() == null) {
                accumulator.receiveUnresolved(frame, candidate);
            } else {
                accumulator.receivePhysical(frame, candidate);
            }
        }
        accumulator.finish();
        debugTiming("project-synthesize", phaseStart);
        printDebugTiming();

        int pixelCount = effectiveQuery.width() * effectiveQuery.height();
        double coverage = pixelCount == 0 ? 0.0 : pixelRays.size() / (double) pixelCount;
        boolean budgetExhausted = pixelRays.size() < pixelCount;
        int physicalTargets = (int) selection.accepted().stream()
                .filter(candidate -> candidate.target().physicalEntity() != null)
                .count();

        return new IrSeekerFrameResult(
                query.seekerId(),
                effectiveQuery.width(),
                effectiveQuery.height(),
                accumulator.radiance,
                accumulator.totalRadiance,
                accumulator.peakRadiance,
                selection.accepted().size(),
                accumulator.targetPixels,
                pixelRays.size(),
                propagation.worldVersion(),
                propagation.terrainVersion(),
                propagation.dynamicVersion(),
                new IrSeekerFrameDiagnostics(
                        selection.candidateCount(),
                        selection.rejectedSource(),
                        selection.rejectedView(),
                        selection.accepted().size(),
                        physicalTargets,
                        0,
                        accumulator.physicalSurfacePixels,
                        0,
                        0,
                        accumulator.occludedSourcePixels,
                        accumulator.maintenanceRays,
                        accumulator.maintenanceHits
                ),
                IrFrameTiming.empty(),
                accumulator.background,
                (float) effectiveQuery.sensorProfile().detectorNoise(),
                effectiveQuery.sensorProfile().band(),
                new SensorMeasurementQuality(
                        budgetExhausted,
                        coverage,
                        coverage,
                        pixelRays.size(),
                        effectiveQuery.maxOcclusionRays(), propagation.terrainComplete()
                )
        );
    }

    private static CandidateSelection selectCandidates(
            IrSeekerFrameQuery query,
            Frame frame,
            SignalTargetIndex targetIndex,
            IrLatencyCompensation compensation
    ) {
        int candidateCount = 0;
        int rejectedSource = 0;
        int rejectedView = 0;
        List<TargetCandidate> scored = new ArrayList<>();
        for (SignalTargetIndex.Target target : targetIndex.candidates(query.origin(), query.maxRange())) {
            candidateCount++;
            if (sameId(target.targetId(), query.sourceEntityId())) {
                rejectedSource++;
                continue;
            }
            PhysicalCubeEntity projectedEntity = target.physicalEntity() == null
                    ? null
                    : compensation.predict(target.physicalEntity());
            TargetCandidate candidate = score(query, frame, target, projectedEntity);
            if (candidate == null || candidate.score() <= 0.0) {
                rejectedView++;
                continue;
            }
            scored.add(candidate);
        }
        List<TargetCandidate> accepted = scored.stream()
                .sorted(Comparator.comparingDouble(TargetCandidate::score).reversed()
                        .thenComparing(candidate -> candidate.target().targetId()))
                .limit(query.maxTargets())
                .toList();
        return new CandidateSelection(candidateCount, rejectedSource, rejectedView, accepted);
    }

    /**
     * Ids of accepted physical targets that carry any mapped surface texels. For such
     * entities a bounding-box hit on an uncovered texel means the ray passed through an
     * empty grid column of the box, so the pixel behaves as if the entity were not there.
     * Entities with no mapped surface at all (plain collision boxes) stay fully occluding.
     */
    private static java.util.Set<String> mappedSurfaceEntities(List<TargetCandidate> candidates) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (TargetCandidate candidate : candidates) {
            PhysicalCubeEntity entity = candidate.projectedEntity() == null
                    ? candidate.target().physicalEntity()
                    : candidate.projectedEntity();
            if (entity != null && entity.texture().totalSurfaceArea() > 0.0) {
                ids.add(entity.entityId());
            }
        }
        return ids;
    }

    private static java.util.Set<String> rawSurfaceEntities(List<TargetCandidate> candidates) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (TargetCandidate candidate : candidates) {
            PhysicalCubeEntity entity = candidate.projectedEntity() == null
                    ? candidate.target().physicalEntity()
                    : candidate.projectedEntity();
            if (entity != null && !entity.rawFaces().isEmpty()) {
                ids.add(entity.entityId());
            }
        }
        return ids;
    }

    /**
     * Resolves the physical scene behind dynamic bounding-box proxies. An entity with
     * authoritative raw faces is visible only through those exact faces; its OBB is an
     * acceleration/occlusion proxy and must never replace terrain or sea with the sky
     * baseline. A texture-only structured entity is transparent only where its sampled
     * shell texel has no mapped surface. The original hit list remains separate for target
     * maintenance and occlusion gating, so following the ray for the background cannot make
     * the target disappear.
     *
     * <p>The shell is convex, so once a background ray enters through a proxy it cannot
     * re-enter the same entity. Ignoring that entity for the remainder of the segment is
     * exact for background lookup.</p>
     */
    private static List<PropagationSurfaceHit> traceBackgroundThroughProxyShells(
            GeometryPropagationService propagation,
            List<PropagationRay> rays,
            List<PropagationSurfaceHit> hits,
            java.util.Set<String> mappedSurfaceIds,
            java.util.Set<String> rawSurfaceIds,
            IrRayDiagnostics.FrameTrace rayTrace
    ) {
        List<PropagationSurfaceHit> resolved = null;
        List<PropagationRay> currentRays = null;
        for (int pass = 0; pass < MAX_BACKGROUND_PROXY_PASSES; pass++) {
            List<Integer> retryIndices = null;
            List<PropagationRay> retryRays = null;
            List<PropagationSurfaceHit> examined = resolved == null ? hits : resolved;
            for (int index = 0; index < examined.size(); index++) {
                String shellEntity = backgroundProxyEntity(
                        examined.get(index), mappedSurfaceIds, rawSurfaceIds
                );
                if (shellEntity == null) {
                    continue;
                }
                PropagationRay ray = currentRays == null ? rays.get(index) : currentRays.get(index);
                java.util.LinkedHashSet<String> ignored = new java.util.LinkedHashSet<>(
                        ray.filter().ignoredEntityIds()
                );
                if (!ignored.add(shellEntity)) {
                    continue;
                }
                if (retryIndices == null) {
                    retryIndices = new ArrayList<>();
                    retryRays = new ArrayList<>();
                }
                retryIndices.add(index);
                PropagationFilter filter = ray.filter();
                retryRays.add(new PropagationRay(
                        ray.rayId(), ray.origin(), ray.target(),
                        new PropagationFilter(
                                ignored, filter.terrainOpaqueThreshold(),
                                filter.testTerrain(), filter.testDynamicEntities()
                        )
                ));
            }
            if (retryRays == null) {
                return resolved == null ? hits : resolved;
            }
            if (resolved == null) {
                resolved = new ArrayList<>(hits);
                currentRays = new ArrayList<>(rays);
            }
            long[] retryNanos = rayTrace == null ? null : new long[retryRays.size()];
            List<PropagationSurfaceHit> retried = propagation.traceSurfaceBatch(retryRays, retryNanos);
            if (rayTrace != null) {
                rayTrace.addRetries(retryIndices, retryNanos);
            }
            for (int k = 0; k < retried.size(); k++) {
                resolved.set(retryIndices.get(k), retried.get(k));
                currentRays.set(retryIndices.get(k), retryRays.get(k));
            }
        }
        return resolved;
    }

    private static String backgroundProxyEntity(
            PropagationSurfaceHit surface,
            java.util.Set<String> mappedSurfaceIds,
            java.util.Set<String> rawSurfaceIds
    ) {
        if (surface == null
                || !surface.hit().blocked()
                || surface.hit().occluderType() != OccluderType.PHYSICAL_ENTITY) {
            return null;
        }
        String occluderId = surface.hit().occluderId();
        if (occluderId == null) {
            return null;
        }
        if (rawSurfaceIds.contains(occluderId)) {
            return occluderId;
        }
        return !Double.isFinite(surface.temperatureKelvin())
                && mappedSurfaceIds.contains(occluderId)
                ? occluderId
                : null;
    }

    private static List<PixelRay> pixelRays(
            IrSeekerFrameQuery query,
            Frame frame,
            List<TargetCandidate> candidates,
            IrProbeCloudCache probeClouds
    ) {
        int pixelCount = query.width() * query.height();
        int rayCount = Math.min(pixelCount, query.maxOcclusionRays());
        if (rayCount <= 0) {
            return List.of();
        }
        List<Integer> pixelIndices = samplePixelIndices(
                query.width(), query.height(), rayCount
        );
        TargetAim[] targetAimByPixel = assignTargetAims(
                query, frame, candidates, pixelIndices, probeClouds
        );
        List<PixelRay> result = new ArrayList<>(rayCount);
        PropagationFilter filter = PropagationFilter.ignoring(
                query.sourceEntityId(), null, query.opaqueThreshold()
        );
        String rayId = "ir-screen:" + query.seekerId();
        for (int pixelIndex : pixelIndices) {
            int x = pixelIndex % query.width();
            int y = pixelIndex / query.width();
            TargetAim targetAim = targetAimByPixel[pixelIndex];
            Vec3d rayTarget;
            if (targetAim == null) {
                Vec3d direction = frame.rayDirection(x, y, query.width(), query.height());
                rayTarget = add(query.origin(), scale(direction, query.maxRange()));
            } else {
                rayTarget = targetAim.position();
            }
            result.add(new PixelRay(pixelIndex, new PropagationRay(
                    rayId,
                    query.origin(),
                    rayTarget,
                    filter
            ), targetAim == null ? null : targetAim.targetId()));
        }
        return List.copyOf(result);
    }

    private static TargetAim[] assignTargetAims(
            IrSeekerFrameQuery query,
            Frame frame,
            List<TargetCandidate> candidates,
            List<Integer> sampledPixels,
            IrProbeCloudCache probeClouds
    ) {
        TargetAim[] assignments = new TargetAim[query.width() * query.height()];
        if (sampledPixels.isEmpty() || candidates.isEmpty()) {
            return assignments;
        }
        // Full-sampling frames keep their one-ray-per-pixel image grid intact and trace
        // forced maintenance probes separately (see traceMaintenanceProbes). Re-aiming
        // image pixels at OBB probe points made isolated background pixels sample the
        // wrong scene and painted sky holes through a contrasting backdrop.
        if (sampledPixels.size() == assignments.length) {
            return assignments;
        }
        List<TargetCandidate> maintenanceCandidates = candidates;
        List<TargetAim> aims = targetAims(
                query, maintenanceCandidates, sampledPixels.size(), 16, probeClouds
        );
        boolean[] assigned = new boolean[assignments.length];
        for (TargetAim aim : aims) {
            if (dot(subtract(aim.position(), frame.origin()), frame.forward()) <= EPSILON) {
                continue;
            }
            Projection projection = frame.project(aim.position(), query.maxRange());
            if (!Double.isFinite(projection.distance())) {
                continue;
            }
            double centerPixelX = projection.u() * query.width();
            double centerPixelY = projection.v() * query.height();
            int bestPixel = -1;
            double bestDistance = Double.POSITIVE_INFINITY;
            for (int pixelIndex : sampledPixels) {
                if (assigned[pixelIndex]) {
                    continue;
                }
                int x = pixelIndex % query.width();
                int y = pixelIndex / query.width();
                double dx = x + 0.5 - centerPixelX;
                double dy = y + 0.5 - centerPixelY;
                double distance = dx * dx + dy * dy;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestPixel = pixelIndex;
                }
            }
            if (bestPixel >= 0) {
                assigned[bestPixel] = true;
                assignments[bestPixel] = aim;
            }
        }
        return assignments;
    }

    private static List<TargetAim> targetAims(
            IrSeekerFrameQuery query,
            List<TargetCandidate> candidates,
            int rayCount,
            int maxTotal,
            IrProbeCloudCache probeClouds
    ) {
        List<TargetAimSet> aimSets = new ArrayList<>();
        for (TargetCandidate candidate : candidates) {
            PhysicalCubeEntity entity = candidate.target().physicalEntity();
            if (entity == null || containsWorldPoint(entity, query.origin())) {
                continue;
            }
            // Aim probes at the same authoritative surface geometry the emitter deposits
            // from (seeker-facing exposed face centres, depth inset included), never at
            // bounding-box interior points: a probe into empty box volume can be blocked
            // by terrain the visible superstructure actually clears, which used to erase
            // a partially visible ship. The silhouette-spread selection also covers the
            // superstructure top and bow/stern tips: a hull hidden behind a ridge with
            // only the mast poking over keeps probe hits. Plain box entities fall back
            // to box shell probes.
            // The world point cloud itself is seeker-independent: within one batch the
            // per-entity cloud is computed once (per-batch cache) and shared by every
            // seeker; only the cull, sort and silhouette binning stay per seeker.
            double[] cloud = probeClouds == null ? null : probeClouds.cloud(entity);
            List<Vec3d> points = RadarHullLinkProbe.samplePointsSpread(
                    entity, query.origin(), Math.min(9, query.maxSamplesPerTarget()), cloud
            );
            if (!points.isEmpty()) {
                aimSets.add(new TargetAimSet(entity.entityId(), points));
            }
        }
        if (aimSets.isEmpty()) {
            return List.of();
        }
        int desired = Math.max(aimSets.size(), rayCount / 16);
        int limit = Math.min(rayCount, Math.min(maxTotal, desired));
        List<TargetAim> result = new ArrayList<>(limit);
        for (int pointIndex = 0; result.size() < limit && pointIndex < 9; pointIndex++) {
            boolean added = false;
            for (TargetAimSet set : aimSets) {
                if (pointIndex >= set.positions().size()) {
                    continue;
                }
                result.add(new TargetAim(set.targetId(), set.positions().get(pointIndex)));
                added = true;
                if (result.size() >= limit) {
                    break;
                }
            }
            if (!added) {
                break;
            }
        }
        return List.copyOf(result);
    }

    /**
     * Conservative geometric early-out for ridge-hidden raw-face targets. A target is
     * only culled when two independent samplings agree it cannot be visible: all nine
     * maintenance probes (authoritative face-centre spread) missed AND every world-AABB
     * sample ray (8 corners + centre) hits terrain or foreign geometry before reaching
     * the target. The source and the target's own hull are both ignored so neither
     * self-occludes the verdict; corners behind the seeker or beyond maxRange never
     * count as occluding evidence. In that situation the visibility blend in
     * emitRawFaces would clamp to zero and deposit nothing, so skipping the whole
     * patch rasterization leaves the frame unchanged while saving the projection work.
     */
    private static java.util.Set<String> fullyOccludedRawFaceTargets(
            GeometryPropagationService propagation,
            IrSeekerFrameQuery query,
            Frame frame,
            List<TargetCandidate> candidates,
            FrameAccumulator accumulator
    ) {
        List<PhysicalCubeEntity> subjects = new ArrayList<>();
        for (TargetCandidate candidate : candidates) {
            PhysicalCubeEntity entity = candidate.target().physicalEntity();
            if (entity == null || entity.rawFaces().isEmpty()
                    || containsWorldPoint(entity, query.origin())
                    || accumulator.maintenanceSamples(entity.entityId()) <= 0
                    || accumulator.maintenanceHits(entity.entityId()) > 0) {
                continue;
            }
            subjects.add(entity);
        }
        if (subjects.isEmpty()) {
            return java.util.Set.of();
        }
        List<PropagationRay> rays = new ArrayList<>(subjects.size() * 9);
        for (PhysicalCubeEntity entity : subjects) {
            PropagationFilter filter = PropagationFilter.ignoring(
                    query.sourceEntityId(), entity.entityId(), query.opaqueThreshold());
            BodyBounds bounds = entity.bounds();
            Vec3d min = bounds.min();
            Vec3d max = bounds.max();
            for (int corner = 0; corner < 9; corner++) {
                Vec3d point = corner == 8
                        ? localToWorld(entity, bounds.center().x(), bounds.center().y(), bounds.center().z())
                        : localToWorld(entity,
                                (corner & 1) == 0 ? min.x() : max.x(),
                                (corner & 2) == 0 ? min.y() : max.y(),
                                (corner & 4) == 0 ? min.z() : max.z());
                rays.add(new PropagationRay(
                        "ir-earlyout:" + query.seekerId() + ':' + entity.entityId() + ':' + corner,
                        query.origin(), point, filter));
            }
        }
        // Early-out verdicts also consume identity and depth only: tier-1 batch, same
        // segment tests, no per-ray hit positions or material lookups.
        List<OcclusionHit> hits = propagation.traceFirstOcclusionBatch(rays);
        java.util.Set<String> occluded = new java.util.HashSet<>();
        for (int subject = 0; subject < subjects.size(); subject++) {
            boolean allBlocked = true;
            for (int corner = 0; corner < 9; corner++) {
                PropagationRay ray = rays.get(subject * 9 + corner);
                Vec3d offset = subtract(ray.target(), query.origin());
                double endpointDistance = Math.sqrt(dot(offset, offset));
                if (endpointDistance <= EPSILON || endpointDistance > query.maxRange()
                        || dot(offset, frame.forward()) <= EPSILON) {
                    allBlocked = false;
                    break;
                }
                OcclusionHit hit = hits.get(subject * 9 + corner);
                if (hit == null || !hit.blocked()
                        || hit.hitDistance() >= endpointDistance - 0.5) {
                    allBlocked = false;
                    break;
                }
            }
            if (allBlocked) {
                occluded.add(subjects.get(subject).entityId());
            }
        }
        return occluded;
    }

    /**
     * Traces dedicated maintenance probes against physical targets. These rays are
     * completely separate from the image pixel grid, so they can force a visibility
     * verdict for every accepted target without stealing a pixel's background ray and
     * painting a sky-coloured hole in a contrasting backdrop.
     */
    private static void traceMaintenanceProbes(
            GeometryPropagationService propagation,
            IrSeekerFrameQuery query,
            Frame frame,
            List<TargetCandidate> candidates,
            FrameAccumulator accumulator,
            IrProbeCloudCache probeClouds
    ) {
        // Every accepted physical target gets its full nine OBB probe points
        // (9 per target, previously 16 shared across ALL targets which starved every
        // ship down to ~3 probes and quantised each maintenance fraction into thirds).
        int perTarget = Math.min(9, query.maxSamplesPerTarget());
        List<TargetAim> aims = targetAims(
                query, candidates, Math.max(16, candidates.size() * 144),
                Math.max(16, candidates.size() * perTarget), probeClouds
        );
        if (aims.isEmpty()) {
            return;
        }
        PropagationFilter filter = PropagationFilter.ignoring(
                query.sourceEntityId(), null, query.opaqueThreshold()
        );
        List<PropagationRay> probes = new ArrayList<>(aims.size());
        List<String> probeTargetIds = new ArrayList<>(aims.size());
        for (int index = 0; index < aims.size(); index++) {
            TargetAim aim = aims.get(index);
            Vec3d offset = subtract(aim.position(), frame.origin());
            if (dot(offset, frame.forward()) <= EPSILON) {
                continue;
            }
            probes.add(new PropagationRay(
                    "ir-maintenance:" + query.seekerId() + ':' + index,
                    frame.origin(), aim.position(), filter
            ));
            probeTargetIds.add(aim.targetId());
        }
        if (probes.isEmpty()) {
            return;
        }
        // Maintenance verdicts consume blocked state, occluder identity and hit distance
        // only, so they run on the tier-1 batch (no hit positions, materials or surface
        // data) - identical verdicts by construction, at a fraction of the per-ray cost.
        List<OcclusionHit> hits = propagation.traceFirstOcclusionBatch(probes);
        for (int index = 0; index < hits.size(); index++) {
            accumulator.recordMaintenance(probeTargetIds.get(index), hits.get(index));
        }
    }

    private static boolean containsWorldPoint(PhysicalCubeEntity entity, Vec3d worldPoint) {
        BodyBounds bounds = entity.bounds();
        Vec3d center = bounds.center();
        Vec3d offset = subtract(worldPoint, entity.transform().position());
        var rotation = entity.transform().rotationMatrix();
        double localX = center.x()
                + rotation.m00() * offset.x()
                + rotation.m10() * offset.y()
                + rotation.m20() * offset.z();
        double localY = center.y()
                + rotation.m01() * offset.x()
                + rotation.m11() * offset.y()
                + rotation.m21() * offset.z();
        double localZ = center.z()
                + rotation.m02() * offset.x()
                + rotation.m12() * offset.y()
                + rotation.m22() * offset.z();
        return localX + EPSILON >= bounds.min().x() && localX - EPSILON <= bounds.max().x()
                && localY + EPSILON >= bounds.min().y() && localY - EPSILON <= bounds.max().y()
                && localZ + EPSILON >= bounds.min().z() && localZ - EPSILON <= bounds.max().z();
    }

    private static List<Integer> samplePixelIndices(int width, int height, int rayCount) {
        int pixelCount = width * height;
        if (rayCount >= pixelCount) {
            List<Integer> all = new ArrayList<>(pixelCount);
            for (int index = 0; index < pixelCount; index++) {
                all.add(index);
            }
            return all;
        }
        java.util.LinkedHashSet<Integer> selected = new java.util.LinkedHashSet<>(rayCount * 2);
        selected.add((height / 2) * width + width / 2);
        for (int sample = 0; selected.size() < rayCount && sample < rayCount * 2; sample++) {
            selected.add(Math.min(
                    pixelCount - 1,
                    (int) (((sample + 0.5) * pixelCount) / rayCount)
            ));
        }
        for (int index = 0; selected.size() < rayCount && index < pixelCount; index++) {
            selected.add(index);
        }
        return List.copyOf(selected);
    }

    private static TargetCandidate score(
            IrSeekerFrameQuery query,
            Frame frame,
            SignalTargetIndex.Target target,
            PhysicalCubeEntity projectedEntity
    ) {
        Vec3d center = projectedEntity == null ? target.center() : projectedEntity.transform().position();
        double radius = projectedEntity == null ? target.boundingRadius() : projectedEntity.boundingRadius();
        Vec3d offset = subtract(center, query.origin());
        double distance = Math.sqrt(dot(offset, offset));
        if (distance - radius > query.maxRange()) {
            return null;
        }
        double strength = projectedEntity == null
                ? sourceSignalStrength(target, query.sensorProfile())
                : target.physicalBandContrast(query.sensorProfile());
        if (distance <= EPSILON) {
            return new TargetCandidate(target, projectedEntity, 0.0, strength);
        }
        Vec3d direction = scale(offset, 1.0 / distance);
        double angularRadius = Math.asin(Math.min(1.0, radius / distance));
        if (dot(direction, frame.forward()) < Math.cos(query.halfAngleRadians() + angularRadius)) {
            return null;
        }
        return new TargetCandidate(
                target, projectedEntity, distance,
                strength / Math.max(1.0, distance * distance)
        );
    }

    private static double sourceSignalStrength(
            SignalTargetIndex.Target target,
            IrSensorProfile profile
    ) {
        IrDecoySource decoy = target.irDecoySource();
        if (decoy != null) {
            return InfraredThermalModel.positiveContrast(
                    decoy.effectiveTemperatureKelvin(), profile.skyTemperatureKelvin(), profile.band()
            ) * decoy.radiatingArea() * decoy.lifeFraction();
        }
        OmniThermalSource omni = target.omniThermalSource();
        if (omni != null) {
            return InfraredThermalModel.positiveContrast(
                    omni.temperatureKelvin(), profile.groundTemperatureKelvin(), profile.band()
            ) * effectiveRadiatingArea(omni.radius());
        }
        VolumetricThermalSource volume = target.volumetricThermalSource();
        if (volume != null) {
            return InfraredThermalModel.positiveContrast(
                    volume.temperatureKelvin(), profile.groundTemperatureKelvin(), profile.band()
            ) * effectiveRadiatingArea(volume.boundingRadius());
        }
        return target.thermalSignal();
    }

    private static double effectiveRadiatingArea(double radius) {
        double safeRadius = Double.isFinite(radius) ? Math.max(0.0, radius) : 0.0;
        return Math.max(1.0, 4.0 * Math.PI * safeRadius * safeRadius);
    }

    private static Vec3d localSurfacePoint(
            BodyBounds bounds,
            SensorFace face,
            double u,
            double v,
            float depth
    ) {
        double depth01 = Math.max(0.0, Math.min(1.0, depth));
        double x = bounds.min().x() + u * bounds.sizeX();
        double y = bounds.min().y() + v * bounds.sizeY();
        double z = bounds.min().z() + v * bounds.sizeZ();
        return switch (face) {
            case EAST -> new Vec3d(
                    bounds.max().x() - depth01 * bounds.sizeX(), y,
                    bounds.min().z() + u * bounds.sizeZ()
            );
            case WEST -> new Vec3d(
                    bounds.min().x() + depth01 * bounds.sizeX(), y,
                    bounds.min().z() + u * bounds.sizeZ()
            );
            case UP -> new Vec3d(x, bounds.max().y() - depth01 * bounds.sizeY(), z);
            case DOWN -> new Vec3d(x, bounds.min().y() + depth01 * bounds.sizeY(), z);
            case SOUTH -> new Vec3d(x, y, bounds.max().z() - depth01 * bounds.sizeZ());
            case NORTH -> new Vec3d(x, y, bounds.min().z() + depth01 * bounds.sizeZ());
        };
    }

    private static Vec3d worldSurfacePoint(
            PhysicalCubeEntity entity,
            BodyBounds bounds,
            SensorFace face,
            double u,
            double v,
            float depth
    ) {
        Vec3d local = localSurfacePoint(bounds, face, u, v, depth);
        Vec3d relative = subtract(local, bounds.center());
        return add(
                entity.transform().position(),
                entity.transform().rotationMatrix().transform(relative)
        );
    }

    private static Vec3d faceNormalWorld(PhysicalCubeEntity entity, SensorFace face) {
        Vec3d local = switch (face) {
            case EAST -> new Vec3d(1.0, 0.0, 0.0);
            case WEST -> new Vec3d(-1.0, 0.0, 0.0);
            case UP -> new Vec3d(0.0, 1.0, 0.0);
            case DOWN -> new Vec3d(0.0, -1.0, 0.0);
            case SOUTH -> new Vec3d(0.0, 0.0, 1.0);
            case NORTH -> new Vec3d(0.0, 0.0, -1.0);
        };
        return entity.transform().rotationMatrix().transform(local);
    }

    private static Vec3d localToWorld(
            PhysicalCubeEntity entity,
            double x,
            double y,
            double z
    ) {
        Vec3d center = entity.bounds().center();
        double relativeX = x - center.x();
        double relativeY = y - center.y();
        double relativeZ = z - center.z();
        Matrix3d rotation = entity.transform().rotationMatrix();
        Vec3d position = entity.transform().position();
        return new Vec3d(
                position.x() + (
                        rotation.m00() * relativeX
                                + rotation.m01() * relativeY
                                + rotation.m02() * relativeZ
                ),
                position.y() + (
                        rotation.m10() * relativeX
                                + rotation.m11() * relativeY
                                + rotation.m12() * relativeZ
                ),
                position.z() + (
                        rotation.m20() * relativeX
                                + rotation.m21() * relativeY
                                + rotation.m22() * relativeZ
                )
        );
    }

    /**
     * Four local/world corners of one aggregated coplanar face patch. The patch plane
     * already contains the authoritative face-depth offset, so projection and display
     * consumers never apply a second, possibly inconsistent offset.
     */
    private static Vec3d[] surfaceFacePatchCorners(
            PhysicalCubeEntity entity,
            SurfaceFacePatch patch
    ) {
        int u0 = patch.minU();
        int u1 = patch.maxU() + 1;
        int v0 = patch.minV();
        int v1 = patch.maxV() + 1;
        double plane = patch.plane();
        return switch (patch.face()) {
            case EAST -> new Vec3d[]{
                    localToWorld(entity, plane, v0, u0),
                    localToWorld(entity, plane, v1, u0),
                    localToWorld(entity, plane, v1, u1),
                    localToWorld(entity, plane, v0, u1)
            };
            case WEST -> new Vec3d[]{
                    localToWorld(entity, plane, v0, u0),
                    localToWorld(entity, plane, v0, u1),
                    localToWorld(entity, plane, v1, u1),
                    localToWorld(entity, plane, v1, u0)
            };
            case UP -> new Vec3d[]{
                    localToWorld(entity, u0, plane, v0),
                    localToWorld(entity, u1, plane, v0),
                    localToWorld(entity, u1, plane, v1),
                    localToWorld(entity, u0, plane, v1)
            };
            case DOWN -> new Vec3d[]{
                    localToWorld(entity, u0, plane, v0),
                    localToWorld(entity, u0, plane, v1),
                    localToWorld(entity, u1, plane, v1),
                    localToWorld(entity, u1, plane, v0)
            };
            case SOUTH -> new Vec3d[]{
                    localToWorld(entity, u0, v0, plane),
                    localToWorld(entity, u1, v0, plane),
                    localToWorld(entity, u1, v1, plane),
                    localToWorld(entity, u0, v1, plane)
            };
            case NORTH -> new Vec3d[]{
                    localToWorld(entity, u0, v0, plane),
                    localToWorld(entity, u0, v1, plane),
                    localToWorld(entity, u1, v1, plane),
                    localToWorld(entity, u1, v0, plane)
            };
        };
    }

    private static Vec3d quadCenter(Vec3d[] corners) {
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        for (Vec3d corner : corners) {
            x += corner.x();
            y += corner.y();
            z += corner.z();
        }
        double inverse = 1.0 / corners.length;
        return new Vec3d(x * inverse, y * inverse, z * inverse);
    }

    private static double emissivity(SensorMaterialProfile material, IrBand band) {
        if (material == null) {
            return 1.0;
        }
        return band == IrBand.MWIR ? material.mwirEmissivity() : material.lwirEmissivity();
    }

    private static double infraredTransmission(SensorMaterialProfile material) {
        return material == null ? 0.0 : material.infraredTransmission();
    }

    private static double surfaceRadiance(
            double temperatureKelvin,
            SensorMaterialProfile material,
            IrSensorProfile profile,
            double scale
    ) {
        if (!Double.isFinite(temperatureKelvin) || temperatureKelvin <= 0.0 || scale <= 0.0) {
            return 0.0;
        }
        return InfraredRadianceLut.relativeRadiance(temperatureKelvin, profile.band())
                * emissivity(material, profile.band())
                * scale;
    }

    private static boolean sameId(String left, String right) {
        return left != null && left.equals(right);
    }

    private static Vec3d add(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    private static Vec3d subtract(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() - b.x(), a.y() - b.y(), a.z() - b.z());
    }

    private static Vec3d scale(Vec3d value, double factor) {
        return new Vec3d(value.x() * factor, value.y() * factor, value.z() * factor);
    }

    private static double dot(Vec3d a, Vec3d b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    private static Vec3d cross(Vec3d a, Vec3d b) {
        return new Vec3d(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x()
        );
    }

    private static Vec3d normalize(Vec3d value) {
        double length = Math.sqrt(dot(value, value));
        if (!Double.isFinite(length) || length <= EPSILON) {
            throw new IllegalArgumentException("zero-length vector");
        }
        return scale(value, 1.0 / length);
    }

    private static Vec3d normalizeOrDefault(Vec3d value, Vec3d fallback) {
        double length = Math.sqrt(dot(value, value));
        return !Double.isFinite(length) || length <= EPSILON
                ? fallback
                : scale(value, 1.0 / length);
    }

    private record PixelRay(
            int pixelIndex,
            PropagationRay ray,
            String maintenanceTargetId
    ) {
    }

    private record TargetAim(String targetId, Vec3d position) {
    }

    private record TargetAimSet(String targetId, List<Vec3d> positions) {
    }

    private record TargetCandidate(
            SignalTargetIndex.Target target,
            PhysicalCubeEntity projectedEntity,
            double distance,
            double score
    ) {
    }

    private record CandidateSelection(
            int candidateCount,
            int rejectedSource,
            int rejectedView,
            List<TargetCandidate> accepted
    ) {
    }

    private record Projection(boolean inside, double u, double v, double distance) {
    }

    private record Frame(
            Vec3d origin,
            Vec3d forward,
            Vec3d right,
            Vec3d up,
            double halfAngle,
            double tanHalfAngle
    ) {
        static Frame from(IrSeekerFrameQuery query) {
            Vec3d forward = normalizeOrDefault(query.forward(), new Vec3d(0.0, 0.0, 1.0));
            Vec3d upHint = normalizeOrDefault(query.up(), new Vec3d(0.0, 1.0, 0.0));
            Vec3d right = cross(upHint, forward);
            if (dot(right, right) <= EPSILON) {
                upHint = Math.abs(forward.y()) < 0.95
                        ? new Vec3d(0.0, 1.0, 0.0)
                        : new Vec3d(1.0, 0.0, 0.0);
                right = cross(upHint, forward);
            }
            right = normalize(right);
            Vec3d up = normalize(cross(forward, right));
            return new Frame(
                    query.origin(), forward, right, up,
                    query.halfAngleRadians(), Math.tan(query.halfAngleRadians())
            );
        }

        Vec3d rayDirection(int x, int y, int width, int height) {
            return rayDirection(x + 0.5, y + 0.5, width, height);
        }

        Vec3d rayDirection(double pixelX, double pixelY, int width, int height) {
            double screenX = (pixelX / width * 2.0 - 1.0) * tanHalfAngle;
            double screenY = (1.0 - pixelY / height * 2.0) * tanHalfAngle;
            return normalize(add(forward, add(scale(right, screenX), scale(up, screenY))));
        }

        Projection project(Vec3d position, double maxRange) {
            double offsetX = position.x() - origin.x();
            double offsetY = position.y() - origin.y();
            double offsetZ = position.z() - origin.z();
            double distance = Math.sqrt(
                    offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ
            );
            if (distance <= EPSILON) {
                return new Projection(true, 0.5, 0.5, distance);
            }
            if (distance > maxRange) {
                return new Projection(false, Double.NaN, Double.NaN, distance);
            }
            double inverseDistance = 1.0 / distance;
            double directionX = offsetX * inverseDistance;
            double directionY = offsetY * inverseDistance;
            double directionZ = offsetZ * inverseDistance;
            double z = directionX * forward.x()
                    + directionY * forward.y()
                    + directionZ * forward.z();
            if (z <= EPSILON) {
                return new Projection(false, Double.NaN, Double.NaN, distance);
            }
            double rightProjection = directionX * right.x()
                    + directionY * right.y()
                    + directionZ * right.z();
            double upProjection = directionX * up.x()
                    + directionY * up.y()
                    + directionZ * up.z();
            double u = (rightProjection / z / tanHalfAngle + 1.0) * 0.5;
            double v = (1.0 - upProjection / z / tanHalfAngle) * 0.5;
            return new Projection(
                    u >= 0.0 && u < 1.0 && v >= 0.0 && v < 1.0,
                    u, v, distance
            );
        }
    }

    /** Projected convex face polygon in winding order, expressed in pixel-edge coordinates. */
    private static final class ScreenQuad {
        private final double[] x;
        private final double[] y;
        private final double minX;
        private final double minY;
        private final double maxX;
        private final double maxY;
        private final double area;

        ScreenQuad(double[] x, double[] y) {
            this.x = x;
            this.y = y;
            double nextMinX = Double.POSITIVE_INFINITY;
            double nextMinY = Double.POSITIVE_INFINITY;
            double nextMaxX = Double.NEGATIVE_INFINITY;
            double nextMaxY = Double.NEGATIVE_INFINITY;
            for (int index = 0; index < this.x.length; index++) {
                nextMinX = Math.min(nextMinX, this.x[index]);
                nextMinY = Math.min(nextMinY, this.y[index]);
                nextMaxX = Math.max(nextMaxX, this.x[index]);
                nextMaxY = Math.max(nextMaxY, this.y[index]);
            }
            minX = nextMinX;
            minY = nextMinY;
            maxX = nextMaxX;
            maxY = nextMaxY;
            area = polygonArea(this.x, this.y, this.x.length);
        }

        double minX() {
            return minX;
        }

        double minY() {
            return minY;
        }

        double maxX() {
            return maxX;
        }

        double maxY() {
            return maxY;
        }

        double width() {
            return maxX - minX;
        }

        double height() {
            return maxY - minY;
        }

        double area() {
            return area;
        }

        boolean overlaps(int width, int height) {
            return maxX > 0.0 && minX < width && maxY > 0.0 && minY < height;
        }

        boolean contains(double pointX, double pointY) {
            double sign = 0.0;
            for (int index = 0; index < x.length; index++) {
                int next = (index + 1) % x.length;
                double cross = (x[next] - x[index]) * (pointY - y[index])
                        - (y[next] - y[index]) * (pointX - x[index]);
                if (Math.abs(cross) <= EPSILON) {
                    continue;
                }
                if (sign == 0.0) {
                    sign = Math.signum(cross);
                } else if (Math.signum(cross) != sign) {
                    return false;
                }
            }
            return true;
        }

        double pixelIntersectionArea(
                double pixelX,
                double pixelY,
                double[] workX0,
                double[] workY0,
                double[] workX1,
                double[] workY1
        ) {
            System.arraycopy(x, 0, workX0, 0, x.length);
            System.arraycopy(y, 0, workY0, 0, y.length);
            int count = x.length;
            count = clip(workX0, workY0, count, workX1, workY1, 0, pixelX, true);
            count = clip(workX1, workY1, count, workX0, workY0, 0, pixelX + 1.0, false);
            count = clip(workX0, workY0, count, workX1, workY1, 1, pixelY, true);
            count = clip(workX1, workY1, count, workX0, workY0, 1, pixelY + 1.0, false);
            return count < 3 ? 0.0 : polygonArea(workX0, workY0, count);
        }

        private static int clip(
                double[] inputX,
                double[] inputY,
                int count,
                double[] outputX,
                double[] outputY,
                int axis,
                double boundary,
                boolean keepGreater
        ) {
            if (count <= 0) {
                return 0;
            }
            int outputCount = 0;
            double previousX = inputX[count - 1];
            double previousY = inputY[count - 1];
            double previousCoordinate = axis == 0 ? previousX : previousY;
            boolean previousInside = keepGreater
                    ? previousCoordinate >= boundary
                    : previousCoordinate <= boundary;
            for (int index = 0; index < count; index++) {
                double currentX = inputX[index];
                double currentY = inputY[index];
                double currentCoordinate = axis == 0 ? currentX : currentY;
                boolean currentInside = keepGreater
                        ? currentCoordinate >= boundary
                        : currentCoordinate <= boundary;
                if (currentInside != previousInside) {
                    double denominator = currentCoordinate - previousCoordinate;
                    double ratio = Math.abs(denominator) <= EPSILON
                            ? 0.0
                            : (boundary - previousCoordinate) / denominator;
                    outputX[outputCount] = previousX + (currentX - previousX) * ratio;
                    outputY[outputCount] = previousY + (currentY - previousY) * ratio;
                    outputCount++;
                }
                if (currentInside) {
                    outputX[outputCount] = currentX;
                    outputY[outputCount] = currentY;
                    outputCount++;
                }
                previousX = currentX;
                previousY = currentY;
                previousCoordinate = currentCoordinate;
                previousInside = currentInside;
            }
            return outputCount;
        }

        private static double polygonArea(double[] x, double[] y, int count) {
            double twiceArea = 0.0;
            for (int index = 0; index < count; index++) {
                int next = (index + 1) % count;
                twiceArea += x[index] * y[next] - x[next] * y[index];
            }
            return Math.abs(twiceArea) * 0.5;
        }
    }

    private static final class QuadClipScratch {
        private final double[] x0 = new double[12];
        private final double[] y0 = new double[12];
        private final double[] x1 = new double[12];
        private final double[] y1 = new double[12];
    }

    private static final class FrameAccumulator {
        private final IrSeekerFrameQuery query;
        private final long sensorNoiseSeed;
        private final java.util.Set<String> mappedSurfaceEntities;
        private final java.util.Set<String> rawSurfaceEntities;
        private final SignalTargetIndex targetIndex;
        private final QuadClipScratch quadClipScratch = new QuadClipScratch();
        private final float[] physicalRadiance;
        private final float[] physicalBackground;
        private final float[] radiance;
        private final float[] background;
        private final double[] surfaceDistances;
        private final String[] surfaceEntityIds;
        private final boolean[] sampled;
        private final boolean[] targetTouched;
        private final Map<String, Integer> maintenanceSamplesByTarget = new HashMap<>();
        private final Map<String, Integer> maintenanceHitsByTarget = new HashMap<>();
        private final RawFaceScratch rawFaceScratch = new RawFaceScratch();
        private java.util.Set<String> fullyOccludedRawFaces = java.util.Set.of();
        private float totalRadiance;

        int maintenanceSamples(String entityId) {
            return maintenanceSamplesByTarget.getOrDefault(entityId, 0);
        }

        int maintenanceHits(String entityId) {
            return maintenanceHitsByTarget.getOrDefault(entityId, 0);
        }
        private float peakRadiance;
        private int targetPixels;
        private int physicalSurfacePixels;
        private int occludedSourcePixels;
        private int maintenanceRays;
        private int maintenanceHits;
        private int sampledPixels;

        FrameAccumulator(
                IrSeekerFrameQuery query,
                long sensorNoiseSeed,
                java.util.Set<String> mappedSurfaceEntities,
                java.util.Set<String> rawSurfaceEntities,
                SignalTargetIndex targetIndex
        ) {
            this.query = query;
            this.sensorNoiseSeed = sensorNoiseSeed;
            this.mappedSurfaceEntities = mappedSurfaceEntities;
            this.rawSurfaceEntities = rawSurfaceEntities;
            this.targetIndex = targetIndex;
            int pixels = query.width() * query.height();
            this.physicalRadiance = new float[pixels];
            this.physicalBackground = new float[pixels];
            this.radiance = new float[pixels];
            this.background = new float[pixels];
            this.surfaceDistances = new double[pixels];
            this.surfaceEntityIds = new String[pixels];
            this.sampled = new boolean[pixels];
            this.targetTouched = new boolean[pixels];
            java.util.Arrays.fill(surfaceDistances, Double.POSITIVE_INFINITY);
        }

        void receiveSurface(
                int pixelIndex,
                PropagationSurfaceHit backgroundSurface,
                PropagationSurfaceHit occlusionSurface,
                String maintenanceTargetId
        ) {
            if (!sampled[pixelIndex]) {
                sampled[pixelIndex] = true;
                sampledPixels++;
            }
            boolean maintenanceOwnSurface = maintenanceTargetId != null
                    && occlusionSurface.blocked()
                    && occlusionSurface.hit().occluderType() == OccluderType.PHYSICAL_ENTITY
                    && maintenanceTargetId.equals(occlusionSurface.hit().occluderId());
            if (maintenanceTargetId != null) {
                maintenanceRays++;
                maintenanceSamplesByTarget.merge(maintenanceTargetId, 1, Integer::sum);
                if (maintenanceOwnSurface) {
                    maintenanceHits++;
                    maintenanceHitsByTarget.merge(maintenanceTargetId, 1, Integer::sum);
                }
            }
            // Keep the first geometric hit for target occlusion/maintenance, but obtain
            // absolute scene radiance from the independently resolved background hit. Raw
            // faces are composited later and are the only geometry allowed to make a raw
            // entity visible; its OBB must not punch a sky-coloured hole in terrain/sea.
            PropagationSurfaceHit gateSurface = occlusionSurface;
            String gateEntityId = gateSurface.blocked()
                    && gateSurface.hit().occluderType() == OccluderType.PHYSICAL_ENTITY
                    ? gateSurface.hit().occluderId()
                    : null;
            if (gateEntityId != null
                    && !rawSurfaceEntities.contains(gateEntityId)
                    && mappedSurfaceEntities.contains(gateEntityId)
                    && !Double.isFinite(gateSurface.temperatureKelvin())) {
                gateSurface = backgroundSurface;
            }
            if (gateSurface.blocked()) {
                surfaceDistances[pixelIndex] = gateSurface.hit().hitDistance();
                surfaceEntityIds[pixelIndex] = gateSurface.hit().occluderId();
            }
            PropagationSurfaceHit surface = backgroundSurface;
            boolean blocked = surface.blocked();
            if (blocked
                    && surface.hit().occluderType() == OccluderType.PHYSICAL_ENTITY
                    && !Double.isFinite(surface.temperatureKelvin())
                    && mappedSurfaceEntities.contains(surface.hit().occluderId())) {
                blocked = false;
            }
            IrSensorProfile profile = query.sensorProfile();
            double raw;
            double baseline;
            if (!blocked) {
                raw = InfraredRadianceLut.relativeRadiance(
                        profile.skyTemperatureKelvin(), profile.band()
                ) * profile.backgroundScale();
                baseline = raw;
            } else {
                SensorMaterialProfile material = surface.material();
                double atmosphere = profile.atmosphericTransmission(surface.hit().hitDistance());
                if (surface.hit().occluderType() == OccluderType.TERRAIN) {
                    raw = surfaceRadiance(
                            surface.temperatureKelvin(), material, profile, profile.backgroundScale()
                    ) * atmosphere;
                    baseline = raw;
                } else {
                    physicalSurfacePixels++;
                    if (rawSurfaceEntities.contains(surface.hit().occluderId())) {
                        // The OBB hit is only an acceleration/occlusion proxy. Painting its
                        // sampled six-face texel here leaks the bounding cube into the absolute
                        // scene layer, even though the target contrast is projected from exact
                        // authoritative block faces below. Keep the hit distance for occlusion,
                        // but leave scene radiance at the sky baseline; the exact face raster is
                        // the only path allowed to make this entity visible in the IR image.
                        raw = InfraredRadianceLut.relativeRadiance(
                                profile.skyTemperatureKelvin(), profile.band()
                        ) * profile.backgroundScale();
                        baseline = raw;
                    } else {
                        // Texture-only entities have no more exact surface representation.
                        double hit = surfaceRadiance(
                                surface.temperatureKelvin(), material, profile,
                                InfraredThermalModel.signalScale(profile)
                        ) * atmosphere;
                        double ambient = surfaceRadiance(
                                material == null ? Double.NaN : material.defaultSurfaceTemperatureKelvin(),
                                material, profile, InfraredThermalModel.signalScale(profile)
                        ) * atmosphere;
                        raw = Math.min(hit, ambient);
                        baseline = raw;
                    }
                }
            }
            physicalRadiance[pixelIndex] = finiteFloat(raw);
            physicalBackground[pixelIndex] = finiteFloat(baseline);
        }

        /**
         * Records a forced maintenance probe verdict without touching any image pixel.
         * Consumes blocked state, occluder type and id only - the tier-1 occlusion
         * result of the same segment test the surface path runs.
         */
        void recordMaintenance(String targetId, OcclusionHit hit) {
            if (targetId == null) {
                return;
            }
            maintenanceRays++;
            maintenanceSamplesByTarget.merge(targetId, 1, Integer::sum);
            boolean ownSurface = hit.blocked()
                    && hit.occluderType() == OccluderType.PHYSICAL_ENTITY
                    && targetId.equals(hit.occluderId());
            if (ownSurface) {
                maintenanceHits++;
                maintenanceHitsByTarget.merge(targetId, 1, Integer::sum);
            }
        }

        void receiveUnresolved(Frame frame, TargetCandidate candidate) {
            Projection projection = frame.project(candidate.target().center(), query.maxRange());
            if (!Double.isFinite(projection.distance()) || projection.distance() > query.maxRange()) {
                return;
            }
            double sourceSignal = sourceSignalStrength(candidate.target(), query.sensorProfile())
                    * InfraredThermalModel.signalScale(query.sensorProfile());
            double received = sourceSignal
                    * query.sensorProfile().atmosphericTransmission(projection.distance())
                    / Math.max(1.0, projection.distance() * projection.distance());
            if (!(received > 0.0) || !Double.isFinite(received)) {
                return;
            }
            double diameter = Math.max(0.1, candidate.target().boundingRadius() * 2.0);
            double widthPixels = diameter * query.width()
                    / (Math.max(EPSILON, projection.distance()) * 2.0 * frame.tanHalfAngle());
            double heightPixels = diameter * query.height()
                    / (Math.max(EPSILON, projection.distance()) * 2.0 * frame.tanHalfAngle());
            double centerPixelX = projection.u() * query.width();
            double centerPixelY = projection.v() * query.height();
            boolean added = splatRect(
                    centerPixelX, centerPixelY,
                    widthPixels, heightPixels, received,
                    candidate.target().targetId(), projection.distance(),
                    candidate.target().boundingRadius(), true
            );
            if (!added && rectOnScreen(centerPixelX, centerPixelY, widthPixels, heightPixels)) {
                splatFallback(
                        centerPixelX, centerPixelY, received,
                        candidate.target().targetId(), projection.distance(),
                        candidate.target().boundingRadius()
                );
            }
        }

        /**
         * Emits one accepted physical target through its six-face texture: every visible face
         * projects its positive band contrast onto the screen with fractional pixel coverage.
         * Each face contributes its total contrast at its contrast-weighted first-moment
         * position with the foreshortening (cosine) of its orientation, so the frame's total
         * radiance and centroid stay continuous as range, projected size and texture LOD
         * change. Faces projecting larger than a few pixels are subdivided into screen-sized
         * blocks so hot spots and recessed surfaces keep their shape and depth up close.
         * Maintenance rays only confirm the visible fraction (nine silhouette probes per
         * target); per-pixel rays gate occlusion for targets without maintenance samples.
         */
        void receivePhysical(Frame frame, TargetCandidate candidate) {
            PhysicalCubeEntity entity = candidate.projectedEntity() == null
                    ? candidate.target().physicalEntity()
                    : candidate.projectedEntity();
            IrSensorProfile profile = query.sensorProfile();
            double signalScale = InfraredThermalModel.signalScale(profile);
            String entityId = entity.entityId();
            int maintenanceSamples = maintenanceSamplesByTarget.getOrDefault(entityId, 0);
            double maintenanceFraction = maintenanceSamples > 0
                    ? maintenanceHitsByTarget.getOrDefault(entityId, 0) / (double) maintenanceSamples
                    : 1.0;
            boolean perPixelGate = maintenanceSamples <= 0;
            boolean originInside = containsWorldPoint(entity, query.origin());
            // Exact raw faces are the only geometry allowed to make a raw-face entity
            // visible in a fully sampled frame, at every range. Splatting them only when
            // the projected bounding box exceeded 3 pixels created a hard near/far model
            // switch: just outside that line the legacy six-face texture used
            // point-source 1/d² flux semantics, about four orders of magnitude dimmer
            // than the extended-source radiance used inside the line. Raw-face
            // rasterization already handles sub-pixel quads with fractional coverage, so
            // one continuous radiometric path is used from launch to impact.
            if (!entity.rawFaces().isEmpty()
                    && sampledPixels == sampled.length) {
                // Conservative geometric early-out: this target's AABB sample rays and
                // its maintenance probes all failed, so the visibility blend would
                // clamp it to zero. Skip the whole patch rasterization.
                if (fullyOccludedRawFaces.contains(entityId)) {
                    return;
                }
                emitRawFaces(
                        frame, entity, profile, signalScale,
                        maintenanceFraction, originInside
                );
                return;
            }
            BodyBounds bounds = entity.bounds();
            SixFaceSignalTexture texture = entity.texture();
            for (SensorFace face : SensorFace.values()) {
                emitFace(
                        frame, entity, bounds, face, texture.face(face),
                        profile, signalScale, maintenanceFraction, perPixelGate, originInside
                );
            }
        }

        /**
         * Near-field exact path for block entities. Authoritative faces are first merged
         * into maximal coplanar face patches (same direction, plane, material and
         * temperature), then each patch is projected as one world-space quad. Empty
         * bounding-box regions never receive a patch, so they stay transparent instead of
         * turning into black phantom faces. The patch plane already carries the
         * authoritative face-depth offset; projection applies no second offset.
         *
         * <p>Extended-face radiometry: a face patch is an extended source, so each covered
         * pixel receives the patch radiance weighted by its pixel coverage. The projected
         * quad area already shrinks with distance, so no extra 1/d² factor is applied —
         * that would be point-source flux semantics and shrank face pixels about four
         * orders of magnitude below background and detector noise.</p>
         */
        private void emitRawFaces(
                Frame frame,
                PhysicalCubeEntity entity,
                IrSensorProfile profile,
                double signalScale,
                double probeFraction,
                boolean originInside
        ) {
            int pixelCount = query.width() * query.height();
            RawFaceScratch scratch = rawFaceScratch;
            float[] entityRadiance;
            float[] entityCoverage;
            double[] entityDepth;
            // Exact projected coverage per pixel. The sub-sample grid resolves depth and
            // irradiance per slot, but the slot COUNT is not the coverage: a sub-pixel
            // sliver face occupies one slot while covering only a tiny fraction of the
            // pixel. Compositing with slot-count coverage subtracted far more background
            // than the face actually occluded and pushed distant ships below the
            // background (negative contrast, invisible hot signal). Coverage therefore
            // accumulates exact polygon/pixel areas: 1/samplesPerPixel per newly covered
            // grid slot, true intersection area for area-weighted sub-pixel quads.
            double[] entityArea;
            int samplesPerPixel = RAW_FACE_SUBPIXEL_GRID * RAW_FACE_SUBPIXEL_GRID;
            float[] sampleRadiance;
            double[] sampleDepth;
            SliverSink slivers = scratch.slivers;
            scratch.ensure(pixelCount, samplesPerPixel);
            slivers.count = 0;
            try {
                entityRadiance = scratch.entityRadiance;
                entityCoverage = scratch.entityCoverage;
                entityDepth = scratch.entityDepth;
                entityArea = scratch.entityArea;
                sampleRadiance = scratch.sampleRadiance;
                sampleDepth = scratch.sampleDepth;
                List<SurfaceFacePatch> patches = SurfaceFacePatchBuilder.build(
                        entity.bounds(), entity.rawFaces()
                );
            for (SurfaceFacePatch patch : patches) {
                SensorMaterialProfile material = targetIndex.material(patch.materialId());
                double faceEmissivity = emissivity(material, profile.band());
                double faceTransmission = infraredTransmission(material);
                double blackbodyRadiance = InfraredThermalModel.relativeRadiance(
                        patch.temperatureKelvin(), profile.band()
                ) * signalScale;
                if (!(blackbodyRadiance > 0.0) || !Double.isFinite(blackbodyRadiance)
                        || !Double.isFinite(faceEmissivity)
                        || !Double.isFinite(faceTransmission)) {
                    continue;
                }
                Vec3d[] corners = surfaceFacePatchCorners(entity, patch);
                Vec3d center = quadCenter(corners);
                Vec3d normal = faceNormalWorld(entity, patch.face());
                Vec3d toSeeker = subtract(query.origin(), center);
                double toSeekerDistance = Math.sqrt(dot(toSeeker, toSeeker));
                double foreshortening = 1.0;
                if (!originInside) {
                    if (toSeekerDistance <= EPSILON) {
                        continue;
                    }
                    foreshortening = dot(
                            normal,
                            scale(toSeeker, 1.0 / toSeekerDistance)
                    );
                    if (!(foreshortening > EPSILON)) {
                        continue;
                    }
                }
                Projection projection = frame.project(center, query.maxRange());
                if (!Double.isFinite(projection.distance())
                        || projection.distance() <= EPSILON
                        || projection.distance() > query.maxRange()) {
                    continue;
                }
                ScreenQuad quad = projectWorldQuad(frame, corners);
                if (quad == null || !quad.overlaps(query.width(), query.height())) {
                    continue;
                }
                double receivedBlackbody = blackbodyRadiance
                        * profile.atmosphericTransmission(projection.distance());
                double receivedEnvironment = InfraredThermalModel.relativeRadiance(
                        profile.groundTemperatureKelvin(), profile.band()
                ) * signalScale * profile.atmosphericTransmission(projection.distance());
                if (!(receivedBlackbody > 0.0) || !Double.isFinite(receivedBlackbody)) {
                    continue;
                }
                splatRawQuad(
                        frame, quad, center, normal,
                        receivedBlackbody, receivedEnvironment,
                        faceEmissivity, faceTransmission,
                        scratch
                );
            }
            for (int touched = 0; touched < scratch.touchedCount; touched++) {
                int pixelIndex = scratch.touchedPixels[touched];
                int sampleOffset = pixelIndex * samplesPerPixel;
                int coveredSamples = 0;
                double radianceSum = 0.0;
                double nearestDepth = Double.POSITIVE_INFINITY;
                for (int sample = 0; sample < samplesPerPixel; sample++) {
                    int sampleIndex = sampleOffset + sample;
                    if (!Double.isFinite(sampleDepth[sampleIndex])) {
                        continue;
                    }
                    coveredSamples++;
                    radianceSum += sampleRadiance[sampleIndex];
                    nearestDepth = Math.min(nearestDepth, sampleDepth[sampleIndex]);
                }
                if (coveredSamples > 0) {
                    entityRadiance[pixelIndex] = finiteFloat(radianceSum / samplesPerPixel);
                    entityCoverage[pixelIndex] = (float) Math.min(1.0, entityArea[pixelIndex]);
                    entityDepth[pixelIndex] = nearestDepth;
                }
            }
            // Resolve sub-pixel slivers per pixel in depth order. A sliver accepts only
            // the pixel area not already covered by NEARER geometry (grid slots or
            // nearer slivers); farther overlaps never remove anything. All arithmetic is
            // exact polygon area, so a sliver's contribution moves continuously with the
            // target instead of hopping between quantised sample slots.
            if (slivers.count > 0) {
                mergeSlivers(slivers, sampleDepth, entityRadiance, entityCoverage, entityDepth);
            }
            // Visibility referendum over the actual deposit pixels. Every deposit pixel
            // whose own image ray hit this entity votes VISIBLE (weighted by its exact
            // coverage); every deposit pixel whose ray first hit a closer foreign surface
            // votes OCCLUDED. A pixel-center ray that merely passed the sub-pixel proxy
            // abstains. The referendum is continuous in target/camera motion, unlike the
            // forced-probe count (which quantised a shared 3-probe fraction into thirds
            // and erased the whole target whenever its few probes missed). Only when NO
            // deposit pixel carries any evidence - the target is truly sub-pixel - does
            // the forced-probe fraction decide; that is exactly the case the probes exist
            // for (sub-pixel occluders like masts and pylons still gate it there).
            double visibleVote = 0.0;
            double occludedVote = 0.0;
            String entityId = entity.entityId();
            for (int touched = 0; touched < scratch.touchedCount; touched++) {
                int pixelIndex = scratch.touchedPixels[touched];
                double coverage = entityCoverage[pixelIndex];
                if (coverage <= 0.0) {
                    continue;
                }
                if (entityId.equals(surfaceEntityIds[pixelIndex])) {
                    visibleVote += coverage;
                } else if (surfaceDistances[pixelIndex] < entityDepth[pixelIndex]) {
                    occludedVote += coverage;
                }
            }
            // Blend the two visibility estimators by how much pixel evidence exists:
            // the coverage-weighted referendum is exact for pixel-resolved targets but
            // blind for slivers whose pixel rays all miss the proxy; the surface-aimed
            // forced probes are the only evidence there. A fully sub-pixel target
            // (totalVotes << half a pixel) follows the probes; a resolved target follows
            // the referendum; the blend is continuous between the two regimes.
            double totalVotes = visibleVote + occludedVote;
            double probeClamped = Math.max(0.0, Math.min(1.0, probeFraction));
            double visibleFraction;
            if (totalVotes > 0.0) {
                double referendum = visibleVote / totalVotes;
                double trust = Math.min(1.0, totalVotes / 0.5);
                visibleFraction = trust * referendum + (1.0 - trust) * probeClamped;
            } else {
                visibleFraction = probeClamped;
            }
            if (!(visibleFraction > 0.0)) {
                return;
            }
            for (int touched = 0; touched < scratch.touchedCount; touched++) {
                int pixelIndex = scratch.touchedPixels[touched];
                float value = entityRadiance[pixelIndex];
                if (!(value > 0.0f) || !sampled[pixelIndex]) {
                    continue;
                }
                // Coverage-weighted replacement of the scene baseline. entityRadiance is
                // premultiplied by coverage and already separates opaque surface exitance
                // from the material's explicitly declared transmission. The referendum
                // fraction scales both, exactly like the former probe fraction did.
                float coverage = (float) Math.min(1.0, entityCoverage[pixelIndex] * visibleFraction);
                physicalRadiance[pixelIndex] = physicalRadiance[pixelIndex]
                        * (1.0f - coverage) + (float) (value * visibleFraction);
                if (!targetTouched[pixelIndex]) {
                    targetTouched[pixelIndex] = true;
                    targetPixels++;
                }
            }
            } finally {
                scratch.end(samplesPerPixel);
            }
        }

        private ScreenQuad projectWorldQuad(Frame frame, Vec3d[] corners) {
            Vec3d[] camera = new Vec3d[corners.length];
            for (int index = 0; index < corners.length; index++) {
                Vec3d corner = corners[index];
                double offsetX = corner.x() - frame.origin().x();
                double offsetY = corner.y() - frame.origin().y();
                double offsetZ = corner.z() - frame.origin().z();
                double distance = Math.sqrt(
                        offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ
                );
                if (!Double.isFinite(distance)
                        || distance <= EPSILON
                        || distance > query.maxRange()) {
                    return null;
                }
                camera[index] = new Vec3d(
                        offsetX * frame.right().x()
                                + offsetY * frame.right().y()
                                + offsetZ * frame.right().z(),
                        offsetX * frame.up().x()
                                + offsetY * frame.up().y()
                                + offsetZ * frame.up().z(),
                        offsetX * frame.forward().x()
                                + offsetY * frame.forward().y()
                                + offsetZ * frame.forward().z()
                );
            }
            camera = clipNearPlane(camera);
            if (camera.length < 3) {
                return null;
            }
            double[] x = new double[camera.length];
            double[] y = new double[camera.length];
            for (int index = 0; index < camera.length; index++) {
                Vec3d corner = camera[index];
                double inverseDepth = 1.0 / corner.z();
                x[index] = (corner.x() * inverseDepth / frame.tanHalfAngle() + 1.0)
                        * 0.5 * query.width();
                y[index] = (1.0 - corner.y() * inverseDepth / frame.tanHalfAngle())
                        * 0.5 * query.height();
                if (!Double.isFinite(x[index]) || !Double.isFinite(y[index])) {
                    return null;
                }
            }
            ScreenQuad quad = new ScreenQuad(x, y);
            return quad.area() > EPSILON ? quad : null;
        }

        /**
         * Clips a convex camera-space face against the near plane before perspective
         * division. Treating a behind-camera projection's sentinel (0, 0) as a real screen
         * corner creates the long top-left spike seen when a seeker moves beside a long box.
         */
        private Vec3d[] clipNearPlane(Vec3d[] input) {
            if (input.length == 0) {
                return input;
            }
            boolean anyOutside = false;
            for (Vec3d point : input) {
                if (point.z() < NEAR_CLIP_DISTANCE) {
                    anyOutside = true;
                    break;
                }
            }
            if (!anyOutside) {
                return input;
            }
            Vec3d[] output = new Vec3d[input.length + 2];
            int outputCount = 0;
            Vec3d previous = input[input.length - 1];
            boolean previousInside = previous.z() >= NEAR_CLIP_DISTANCE;
            for (Vec3d current : input) {
                boolean currentInside = current.z() >= NEAR_CLIP_DISTANCE;
                if (currentInside != previousInside) {
                    double ratio = (NEAR_CLIP_DISTANCE - previous.z())
                            / (current.z() - previous.z());
                    output[outputCount++] = new Vec3d(
                            previous.x() + (current.x() - previous.x()) * ratio,
                            previous.y() + (current.y() - previous.y()) * ratio,
                            NEAR_CLIP_DISTANCE
                    );
                }
                if (currentInside) {
                    output[outputCount++] = current;
                }
                previous = current;
                previousInside = currentInside;
            }
            return java.util.Arrays.copyOf(output, outputCount);
        }

        private void splatRawQuad(
                Frame frame,
                ScreenQuad quad,
                Vec3d planePoint,
                Vec3d planeNormal,
                double blackbodyRadiance,
                double environmentRadiance,
                double surfaceEmissivity,
                double surfaceTransmission,
                RawFaceScratch scratch
        ) {
            float[] sampleRadiance = scratch.sampleRadiance;
            double[] sampleDepth = scratch.sampleDepth;
            double[] entityArea = scratch.entityArea;
            SliverSink slivers = scratch.slivers;
            // Extended-source rasterization. Every fixed subpixel sample keeps only the
            // nearest face hit by its own ray. A pixel-level depth plus accumulated alpha
            // cannot retract a hotter rear face when several adjacent front patches cover
            // different pieces of that pixel, which caused block-shaped color leaks.
            int px0 = Math.max(0, (int) Math.floor(quad.minX()));
            int py0 = Math.max(0, (int) Math.floor(quad.minY()));
            int px1 = Math.min(query.width() - 1, (int) Math.ceil(quad.maxX()) - 1);
            int py1 = Math.min(query.height() - 1, (int) Math.ceil(quad.maxY()) - 1);
            for (int py = py0; py <= py1; py++) {
                for (int px = px0; px <= px1; px++) {
                    int pixelIndex = py * query.width() + px;
                    double sceneBaseline = physicalRadiance[pixelIndex];
                    // An opaque grey surface must not copy the line-of-sight scene behind
                    // it. The opaque share emits epsilon*B(T) and diffusely reflects a
                    // profile-level local environment; only the material's explicit IR
                    // transmission may carry the rear scene through. Treating all
                    // (1-epsilon) energy as rear-scene transmission made zero-transmission
                    // metal display terrain contours through the hull.
                    double transmission = Math.max(0.0, Math.min(1.0, surfaceTransmission));
                    double opaqueSurface = surfaceEmissivity * blackbodyRadiance
                            + (1.0 - surfaceEmissivity) * environmentRadiance;
                    double apparentSurface = transmission * sceneBaseline
                            + (1.0 - transmission) * opaqueSurface;
                    float value = finiteFloat(apparentSurface);
                    int samplesPerPixel = RAW_FACE_SUBPIXEL_GRID * RAW_FACE_SUBPIXEL_GRID;
                    int sampleOffset = pixelIndex * samplesPerPixel;
                    // Sub-pixel quads are deposited by exact polygon coverage instead of the
                    // fixed sample grid: a quad narrower than one pixel can lie between
                    // every 4×4 sample point and vanish, which used to force the old
                    // far-field texture path. The area-weighted path keeps the pixel
                    // contribution equal to value × coverage at every range, removing the
                    // old near/far texture switch discontinuity.
                    if (quad.width() < 1.0 && quad.height() < 1.0) {
                        // Sub-pixel quads no longer fight over the 4x4 slot grid: the
                        // centre-biased slot assignment collided same-ship slivers and
                        // dropped whole deposits, and any sub-pixel motion reshuffled the
                        // winners - the fast flicker the user reported. Slivers are
                        // appended with their exact pixel-intersection area and resolved
                        // later per pixel in depth order.
                        double sliverArea = quad.pixelIntersectionArea(
                                px, py,
                                quadClipScratch.x0, quadClipScratch.y0,
                                quadClipScratch.x1, quadClipScratch.y1
                        );
                        double sliverDepth = rawFaceDepth(
                                frame,
                                Math.min(query.width(),
                                        Math.max(0.0,
                                                (quad.minX() + quad.maxX()) * 0.5)),
                                Math.min(query.height(),
                                        Math.max(0.0,
                                                (quad.minY() + quad.maxY()) * 0.5)),
                                planePoint, planeNormal
                        );
                        slivers.add(py * query.width() + px, sliverDepth, value, sliverArea);
                        scratch.touch(py * query.width() + px);
                        continue;
                    }
                    for (int sampleY = 0; sampleY < RAW_FACE_SUBPIXEL_GRID; sampleY++) {
                        double samplePixelY = py + (sampleY + 0.5) / RAW_FACE_SUBPIXEL_GRID;
                        for (int sampleX = 0; sampleX < RAW_FACE_SUBPIXEL_GRID; sampleX++) {
                            double samplePixelX = px + (sampleX + 0.5) / RAW_FACE_SUBPIXEL_GRID;
                            if (!quad.contains(samplePixelX, samplePixelY)) {
                                continue;
                            }
                            double faceDepth = rawFaceDepth(
                                    frame, samplePixelX, samplePixelY, planePoint, planeNormal
                            );
                            if (!Double.isFinite(faceDepth)
                                    || faceDepth <= NEAR_CLIP_DISTANCE
                                    || faceDepth > query.maxRange()) {
                                continue;
                            }
                            int sampleIndex = sampleOffset
                                    + sampleY * RAW_FACE_SUBPIXEL_GRID + sampleX;
                            if (faceDepth < sampleDepth[sampleIndex]
                                    - RAW_FACE_DEPTH_EPSILON_METERS) {
                                if (!Double.isFinite(sampleDepth[sampleIndex])) {
                                    // A grid slot that turns from empty to covered adds
                                    // its exact slot area to the pixel coverage.
                                    entityArea[pixelIndex] += 1.0 / samplesPerPixel;
                                    scratch.touch(pixelIndex);
                                }
                                sampleDepth[sampleIndex] = faceDepth;
                                sampleRadiance[sampleIndex] = value;
                            }
                        }
                    }
                }
            }
        }

        /**
         * Sub-pixel quad contributions: each entry is one exact polygon/pixel
         * intersection of one sliver face. Slivers never enter the 4x4 sample grid -
         * centre-biased slot competition dropped whole sliver deposits on collisions and
         * reshuffled them under any sub-pixel motion (the reported fast flicker).
         */
        /**
         * Reusable per-query scratch for the raw-face emission path. Allocating and
         * +INF-filling the pixel and 4x4-sample arrays per entity per frame was the
         * dominant dense-scene allocation cost (64^2: 13 万元素/实体); the arrays are
         * now grown once and only the pixels actually touched by an entity are reset
         * afterwards, so gather/referendum/composite loops also iterate deposits only.
         * Invariant between entities: untouched slots hold entityRadiance/Coverage/Area
         * = 0, entityDepth/sampleDepth = +INF, sampleRadiance = 0.
         */
        private static final class RawFaceScratch {
            float[] entityRadiance = new float[0];
            float[] entityCoverage = new float[0];
            double[] entityDepth = new double[0];
            double[] entityArea = new double[0];
            float[] sampleRadiance = new float[0];
            double[] sampleDepth = new double[0];
            byte[] pixelTouched = new byte[0];
            int[] touchedPixels = new int[256];
            int touchedCount;
            final SliverSink slivers = new SliverSink();

            void ensure(int pixelCount, int samplesPerPixel) {
                if (entityRadiance.length < pixelCount) {
                    entityRadiance = new float[pixelCount];
                    entityCoverage = new float[pixelCount];
                    entityArea = new double[pixelCount];
                    entityDepth = new double[pixelCount];
                    java.util.Arrays.fill(entityDepth, Double.POSITIVE_INFINITY);
                    pixelTouched = new byte[pixelCount];
                }
                int sampleValues = pixelCount * samplesPerPixel;
                if (sampleRadiance.length < sampleValues) {
                    sampleRadiance = new float[sampleValues];
                    sampleDepth = new double[sampleValues];
                    java.util.Arrays.fill(sampleDepth, Double.POSITIVE_INFINITY);
                }
                touchedCount = 0;
            }

            void touch(int pixelIndex) {
                if (pixelTouched[pixelIndex] != 0) {
                    return;
                }
                pixelTouched[pixelIndex] = 1;
                if (touchedCount == touchedPixels.length) {
                    touchedPixels = java.util.Arrays.copyOf(touchedPixels, touchedPixels.length * 2);
                }
                touchedPixels[touchedCount++] = pixelIndex;
            }

            /** Restores the clean-slot invariant for the next entity. */
            void end(int samplesPerPixel) {
                for (int i = 0; i < touchedCount; i++) {
                    int pixel = touchedPixels[i];
                    entityRadiance[pixel] = 0.0f;
                    entityCoverage[pixel] = 0.0f;
                    entityArea[pixel] = 0.0f;
                    entityDepth[pixel] = Double.POSITIVE_INFINITY;
                    pixelTouched[pixel] = 0;
                    int offset = pixel * samplesPerPixel;
                    for (int s = 0; s < samplesPerPixel; s++) {
                        sampleDepth[offset + s] = Double.POSITIVE_INFINITY;
                        sampleRadiance[offset + s] = 0.0f;
                    }
                }
                touchedCount = 0;
                slivers.count = 0;
            }
        }

        private static final class SliverSink {
            private int[] pixels = new int[64];
            private double[] depths = new double[64];
            private float[] values = new float[64];
            private double[] areas = new double[64];
            private int count;

            void add(int pixel, double depth, float value, double area) {
                if (!(value > 0.0f) || !Double.isFinite(depth)
                        || depth <= NEAR_CLIP_DISTANCE || !(area > EPSILON)) {
                    return;
                }
                if (count == pixels.length) {
                    pixels = java.util.Arrays.copyOf(pixels, count * 2);
                    depths = java.util.Arrays.copyOf(depths, count * 2);
                    values = java.util.Arrays.copyOf(values, count * 2);
                    areas = java.util.Arrays.copyOf(areas, count * 2);
                }
                pixels[count] = pixel;
                depths[count] = depth;
                values[count] = value;
                areas[count] = area;
                count++;
            }
        }

        /**
         * Resolves one pixel's sliver list in depth order: each sliver accepts only the
         * pixel area left by nearer grid slots and nearer slivers, so overlaps occlude by
         * exact area instead of whole-sliver winner-take-all. Runs once per pixel with a
         * counting pass over the (tiny) sliver buffer; pixels without slivers cost a
         * single bounds check.
         */
        private void mergeSlivers(
                SliverSink slivers,
                double[] sampleDepth,
                float[] entityRadiance,
                float[] entityCoverage,
                double[] entityDepth
        ) {
            int samplesPerPixel = RAW_FACE_SUBPIXEL_GRID * RAW_FACE_SUBPIXEL_GRID;
            Integer[] order = new Integer[slivers.count];
            for (int i = 0; i < slivers.count; i++) {
                order[i] = i;
            }
            java.util.Arrays.sort(order, java.util.Comparator
                    .comparingInt((Integer i) -> slivers.pixels[i])
                    .thenComparingDouble(i -> slivers.depths[i]));
            int cursor = 0;
            while (cursor < slivers.count) {
                int pixel = slivers.pixels[order[cursor]];
                int groupEnd = cursor;
                while (groupEnd < slivers.count && slivers.pixels[order[groupEnd]] == pixel) {
                    groupEnd++;
                }
                int sampleOffset = pixel * samplesPerPixel;
                double acceptedArea = 0.0;
                double irradiance = 0.0;
                double nearestAccepted = Double.POSITIVE_INFINITY;
                for (int i = cursor; i < groupEnd; i++) {
                    int sliver = order[i];
                    double depth = slivers.depths[sliver];
                    if (depth > query.maxRange()) {
                        continue;
                    }
                    int nearerSlots = 0;
                    for (int s = 0; s < samplesPerPixel; s++) {
                        double slotDepth = sampleDepth[sampleOffset + s];
                        if (Double.isFinite(slotDepth)
                                && slotDepth < depth - RAW_FACE_DEPTH_EPSILON_METERS) {
                            nearerSlots++;
                        }
                    }
                    double free = 1.0 - nearerSlots / (double) samplesPerPixel - acceptedArea;
                    double accept = Math.min(slivers.areas[sliver], Math.max(0.0, free));
                    if (accept > 0.0) {
                        acceptedArea += accept;
                        irradiance += slivers.values[sliver] * accept;
                        nearestAccepted = Math.min(nearestAccepted, depth);
                    }
                }
                if (acceptedArea > 0.0) {
                    entityRadiance[pixel] = finiteFloat(entityRadiance[pixel] + irradiance);
                    entityCoverage[pixel] = (float) Math.min(
                            1.0, entityCoverage[pixel] + acceptedArea
                    );
                    entityDepth[pixel] = Math.min(entityDepth[pixel], nearestAccepted);
                }
                cursor = groupEnd;
            }
        }

        private double rawFaceDepth(
                Frame frame,
                double pixelX,
                double pixelY,
                Vec3d planePoint,
                Vec3d planeNormal
        ) {
            Vec3d rayDirection = frame.rayDirection(
                    pixelX, pixelY, query.width(), query.height()
            );
            double denominator = dot(planeNormal, rayDirection);
            if (Math.abs(denominator) <= EPSILON) {
                return Double.POSITIVE_INFINITY;
            }
            return dot(planeNormal, subtract(planePoint, frame.origin())) / denominator;
        }

        private void emitFace(
                Frame frame,
                PhysicalCubeEntity entity,
                BodyBounds bounds,
                SensorFace face,
                FaceSignalTexture faceTexture,
                IrSensorProfile profile,
                double signalScale,
                double maintenanceFraction,
                boolean perPixelGate,
                boolean originInside
        ) {
            FaceSignalTexture.FaceContrastGrid grid = faceTexture.bandContrastGrid(profile);
            double contrast = grid.totalContrast();
            if (!(contrast > 0.0) || !Double.isFinite(contrast)) {
                return;
            }
            double fu = grid.momentU() / contrast;
            double fv = grid.momentV() / contrast;
            float fd = (float) (grid.momentDepth() / contrast);
            Vec3d facePoint = worldSurfacePoint(entity, bounds, face, fu, fv, 0.0f);
            Vec3d toSeeker = subtract(query.origin(), facePoint);
            double toSeekerDistance = Math.sqrt(dot(toSeeker, toSeeker));
            double foreshortening = 1.0;
            if (!originInside) {
                if (toSeekerDistance <= EPSILON) {
                    return;
                }
                foreshortening = dot(
                        faceNormalWorld(entity, face), scale(toSeeker, 1.0 / toSeekerDistance)
                );
                if (!(foreshortening > 0.0)) {
                    return;
                }
            }
            Vec3d signalWorld = worldSurfacePoint(entity, bounds, face, fu, fv, fd);
            Projection projection = frame.project(signalWorld, query.maxRange());
            if (!Double.isFinite(projection.distance())
                    || projection.distance() > query.maxRange()
                    || projection.distance() <= EPSILON) {
                return;
            }
            double received = contrast * foreshortening * signalScale
                    * profile.atmosphericTransmission(projection.distance())
                    / Math.max(1.0, projection.distance() * projection.distance())
                    * maintenanceFraction;
            if (!(received > 0.0) || !Double.isFinite(received)) {
                return;
            }
            double centerPixelX = projection.u() * query.width();
            double centerPixelY = projection.v() * query.height();
            // Footprint of the contrast-carrying texels at their own moment depth, so
            // recessed or partially mapped faces splat where the hot surface actually
            // sits instead of covering the whole bounding-box face at depth zero.
            ScreenQuad quad = faceScreenQuad(frame, entity, bounds, face, grid, fd);
            if (quad == null) {
                boolean added = splatRect(
                        centerPixelX, centerPixelY, 1.0, 1.0, received,
                        entity.entityId(), projection.distance(), 0.0, perPixelGate
                );
                if (!added && projection.inside()) {
                    splatFallback(
                            centerPixelX, centerPixelY, received,
                            entity.entityId(), projection.distance(), 0.0
                    );
                }
                return;
            }
            double rectWidth = quad.width();
            double rectHeight = quad.height();
            if (rectWidth <= AGGREGATE_FACE_MAX_PIXELS && rectHeight <= AGGREGATE_FACE_MAX_PIXELS) {
                boolean added = splatQuad(
                        quad, centerPixelX, centerPixelY, received,
                        entity.entityId(), projection.distance(), 0.0, perPixelGate
                );
                if (!added && quad.overlaps(query.width(), query.height())) {
                    splatFallback(
                            centerPixelX, centerPixelY, received,
                            entity.entityId(), projection.distance(), 0.0
                    );
                }
                return;
            }
            ScreenQuad faceQuad = faceScreenQuad(frame, entity, bounds, face);
            if (faceQuad == null) {
                boolean added = splatQuad(
                        quad, centerPixelX, centerPixelY, received,
                        entity.entityId(), projection.distance(), 0.0, perPixelGate
                );
                if (!added && quad.overlaps(query.width(), query.height())) {
                    splatFallback(
                            centerPixelX, centerPixelY, received,
                            entity.entityId(), projection.distance(), 0.0
                    );
                }
                return;
            }
            boolean added = splatFaceBlocks(
                    frame, entity, bounds, face, faceTexture, grid, faceQuad,
                    profile, signalScale, foreshortening, maintenanceFraction, perPixelGate
            );
            if (!added && quad.overlaps(query.width(), query.height())) {
                splatFallback(
                        centerPixelX, centerPixelY, received,
                        entity.entityId(), projection.distance(), 0.0
                );
            }
        }

        /**
         * Near-field path: subdivides the face into screen-sized blocks and splats each
         * block's positive-contrast moment at its own projection, so hot spots, cold plates
         * and recessed surfaces keep their shape and depth in the frame instead of collapsing
         * into one uniform box blob. Every block conserves its own share of the face's total
         * contrast and first moments, so the centroid stays exact and continuous.
         */
        private boolean splatFaceBlocks(
                Frame frame,
                PhysicalCubeEntity entity,
                BodyBounds bounds,
                SensorFace face,
                FaceSignalTexture faceTexture,
                FaceSignalTexture.FaceContrastGrid grid,
                ScreenQuad faceQuad,
                IrSensorProfile profile,
                double signalScale,
                double foreshortening,
                double maintenanceFraction,
                boolean perPixelGate
        ) {
            int texelWidth = faceTexture.width();
            int texelHeight = faceTexture.height();
            double rectWidth = faceQuad.width();
            double rectHeight = faceQuad.height();
            int blocksX = Math.max(1, Math.min(texelWidth,
                    (int) Math.ceil(rectWidth / BLOCK_TARGET_PIXELS)));
            int blocksY = Math.max(1, Math.min(texelHeight,
                    (int) Math.ceil(rectHeight / BLOCK_TARGET_PIXELS)));
            float[] contrastGrid = grid.contrast();
            boolean added = false;
            for (int by = 0; by < blocksY; by++) {
                int v0 = by * texelHeight / blocksY;
                int v1 = (by + 1) * texelHeight / blocksY;
                for (int bx = 0; bx < blocksX; bx++) {
                    int u0 = bx * texelWidth / blocksX;
                    int u1 = (bx + 1) * texelWidth / blocksX;
                    double blockContrast = 0.0;
                    double momentU = 0.0;
                    double momentV = 0.0;
                    double momentDepth = 0.0;
                    int activeMinU = texelWidth;
                    int activeMinV = texelHeight;
                    int activeMaxU = -1;
                    int activeMaxV = -1;
                    for (int v = v0; v < v1; v++) {
                        for (int u = u0; u < u1; u++) {
                            double texelContrast = contrastGrid[v * texelWidth + u];
                            if (!(texelContrast > 0.0)) {
                                continue;
                            }
                            blockContrast += texelContrast;
                            momentU += texelContrast * ((u + 0.5) / texelWidth);
                            momentV += texelContrast * ((v + 0.5) / texelHeight);
                            momentDepth += texelContrast * faceTexture.visibleDepthAt(u, v);
                            activeMinU = Math.min(activeMinU, u);
                            activeMinV = Math.min(activeMinV, v);
                            activeMaxU = Math.max(activeMaxU, u);
                            activeMaxV = Math.max(activeMaxV, v);
                        }
                    }
                    if (!(blockContrast > 0.0)) {
                        continue;
                    }
                    Vec3d world = worldSurfacePoint(
                            entity, bounds, face,
                            momentU / blockContrast, momentV / blockContrast,
                            (float) (momentDepth / blockContrast)
                    );
                    Projection projection = frame.project(world, query.maxRange());
                    if (!Double.isFinite(projection.distance())
                            || projection.distance() > query.maxRange()
                            || projection.distance() <= EPSILON) {
                        continue;
                    }
                    double received = blockContrast * foreshortening * signalScale
                            * profile.atmosphericTransmission(projection.distance())
                            / Math.max(1.0, projection.distance() * projection.distance())
                            * maintenanceFraction;
                    if (!(received > 0.0) || !Double.isFinite(received)) {
                        continue;
                    }
                    ScreenQuad blockQuad = faceScreenQuad(
                            frame, entity, bounds, face,
                            activeMinU / (double) texelWidth,
                            activeMinV / (double) texelHeight,
                            (activeMaxU + 1.0) / texelWidth,
                            (activeMaxV + 1.0) / texelHeight,
                            (float) (momentDepth / blockContrast)
                    );
                    if (blockQuad == null) {
                        continue;
                    }
                    added |= splatQuad(
                            blockQuad,
                            projection.u() * query.width(), projection.v() * query.height(), received,
                            entity.entityId(), projection.distance(), 0.0, perPixelGate
                    );
                }
            }
            return added;
        }

        /** Projects the four bounding-face corners, preserving their screen-space winding. */
        private ScreenQuad faceScreenQuad(
                Frame frame,
                PhysicalCubeEntity entity,
                BodyBounds bounds,
                SensorFace face
        ) {
            double[][] corners = {
                    {0.0, 0.0}, {1.0, 0.0}, {1.0, 1.0}, {0.0, 1.0}
            };
            return projectScreenQuad(frame, entity, bounds, face, corners, 0.0f);
        }

        /**
         * Projects the contrast-carrying sub-quad at its contrast-weighted moment depth, so
         * the aggregate footprint follows the recessed or partially mapped hot surface.
         */
        private ScreenQuad faceScreenQuad(
                Frame frame,
                PhysicalCubeEntity entity,
                BodyBounds bounds,
                SensorFace face,
                FaceSignalTexture.FaceContrastGrid grid,
                float depth
        ) {
            double[][] corners = {
                    {grid.minU(), grid.minV()}, {grid.maxU(), grid.minV()},
                    {grid.maxU(), grid.maxV()}, {grid.minU(), grid.maxV()}
            };
            return projectScreenQuad(frame, entity, bounds, face, corners, depth);
        }

        private ScreenQuad faceScreenQuad(
                Frame frame,
                PhysicalCubeEntity entity,
                BodyBounds bounds,
                SensorFace face,
                double minU,
                double minV,
                double maxU,
                double maxV,
                float depth
        ) {
            double[][] corners = {
                    {minU, minV}, {maxU, minV}, {maxU, maxV}, {minU, maxV}
            };
            return projectScreenQuad(frame, entity, bounds, face, corners, depth);
        }

        private ScreenQuad projectScreenQuad(
                Frame frame,
                PhysicalCubeEntity entity,
                BodyBounds bounds,
                SensorFace face,
                double[][] corners,
                float depth
        ) {
            Vec3d[] worldCorners = new Vec3d[corners.length];
            for (int index = 0; index < corners.length; index++) {
                double[] corner = corners[index];
                worldCorners[index] = worldSurfacePoint(
                        entity, bounds, face, corner[0], corner[1], depth
                );
            }
            return projectWorldQuad(frame, worldCorners);
        }

        /**
         * Conservatively distributes a face contribution over its actual projected quad.
         * Pixel weights are exact polygon/pixel intersection areas, so a rotated face keeps
         * its edges and angle instead of turning into its axis-aligned bounding rectangle.
         */
        private boolean splatQuad(
                ScreenQuad quad,
                double centerX,
                double centerY,
                double total,
                String sourceId,
                double sourceDistance,
                double occlusionRadius,
                boolean perPixelGate
        ) {
            double area = quad.area();
            if (!(area > EPSILON) || !Double.isFinite(area)) {
                return splatRect(
                        centerX, centerY, MIN_SPREAD_PIXELS, MIN_SPREAD_PIXELS, total,
                        sourceId, sourceDistance, occlusionRadius, perPixelGate
                );
            }
            if (quad.width() < MIN_SPREAD_PIXELS && quad.height() < MIN_SPREAD_PIXELS) {
                return splatRect(
                        centerX, centerY, MIN_SPREAD_PIXELS, MIN_SPREAD_PIXELS, total,
                        sourceId, sourceDistance, occlusionRadius, perPixelGate
                );
            }
            int px0 = Math.max(0, (int) Math.floor(quad.minX()));
            int py0 = Math.max(0, (int) Math.floor(quad.minY()));
            int px1 = Math.min(query.width() - 1, (int) Math.ceil(quad.maxX()) - 1);
            int py1 = Math.min(query.height() - 1, (int) Math.ceil(quad.maxY()) - 1);
            if (px0 > px1 || py0 > py1) {
                return false;
            }
            boolean added = false;
            for (int py = py0; py <= py1; py++) {
                for (int px = px0; px <= px1; px++) {
                    double coverage = quad.pixelIntersectionArea(
                            px, py,
                            quadClipScratch.x0, quadClipScratch.y0,
                            quadClipScratch.x1, quadClipScratch.y1
                    );
                    if (!(coverage > EPSILON)) {
                        continue;
                    }
                    int pixelIndex = py * query.width() + px;
                    if (!sampled[pixelIndex]) {
                        continue;
                    }
                    if (perPixelGate && occludedPixel(
                            pixelIndex, sourceDistance, occlusionRadius, sourceId
                    )) {
                        occludedSourcePixels++;
                        continue;
                    }
                    float value = finiteFloat(total * coverage / area);
                    if (value <= 0.0f) {
                        continue;
                    }
                    physicalRadiance[pixelIndex] += value;
                    if (!targetTouched[pixelIndex]) {
                        targetTouched[pixelIndex] = true;
                        targetPixels++;
                    }
                    added = true;
                }
            }
            return added;
        }

        /**
         * Distributes {@code total} over the continuous pixel rect centered at
         * ({@code centerX}, {@code centerY}) with box-filter coverage. Pixel-center weighted
         * moments of the resulting frame therefore equal the continuous first moment of the
         * source, giving sub-pixel centroid precision at any frame resolution.
         *
         * <p>When {@code perPixelGate} is set, sampled pixels are gated individually by
         * their own ray; otherwise visibility is left to the maintenance fraction that
         * already scaled the received total.</p>
         *
         * @return {@code true} when at least one sampled, visible pixel received radiance
         */
        private boolean splatRect(
                double centerX,
                double centerY,
                double widthPixels,
                double heightPixels,
                double total,
                String sourceId,
                double sourceDistance,
                double occlusionRadius,
                boolean perPixelGate
        ) {
            if (!(total > 0.0) || !Double.isFinite(total)) {
                return false;
            }
            double spreadX = Math.max(widthPixels, MIN_SPREAD_PIXELS);
            double spreadY = Math.max(heightPixels, MIN_SPREAD_PIXELS);
            double x0 = centerX - spreadX * 0.5;
            double x1 = centerX + spreadX * 0.5;
            double y0 = centerY - spreadY * 0.5;
            double y1 = centerY + spreadY * 0.5;
            int px0 = (int) Math.floor(x0);
            int px1 = (int) Math.ceil(x1) - 1;
            int py0 = (int) Math.floor(y0);
            int py1 = (int) Math.ceil(y1) - 1;
            if (px1 < 0 || py1 < 0 || px0 >= query.width() || py0 >= query.height()) {
                return false;
            }
            px0 = Math.max(0, px0);
            py0 = Math.max(0, py0);
            px1 = Math.min(query.width() - 1, px1);
            py1 = Math.min(query.height() - 1, py1);
            double area = spreadX * spreadY;
            boolean added = false;
            for (int py = py0; py <= py1; py++) {
                double coverageY = Math.min(y1, py + 1.0) - Math.max(y0, py);
                if (coverageY <= 0.0) {
                    continue;
                }
                for (int px = px0; px <= px1; px++) {
                    double coverageX = Math.min(x1, px + 1.0) - Math.max(x0, px);
                    double coverage = coverageX * coverageY;
                    if (coverage <= 0.0) {
                        continue;
                    }
                    int pixelIndex = py * query.width() + px;
                    if (!sampled[pixelIndex]) {
                        continue;
                    }
                    if (perPixelGate && occludedPixel(pixelIndex, sourceDistance, occlusionRadius, sourceId)) {
                        occludedSourcePixels++;
                        continue;
                    }
                    float value = finiteFloat(total * coverage / area);
                    if (value <= 0.0f) {
                        continue;
                    }
                    physicalRadiance[pixelIndex] += value;
                    if (!targetTouched[pixelIndex]) {
                        targetTouched[pixelIndex] = true;
                        targetPixels++;
                    }
                    added = true;
                }
            }
            return added;
        }

        /**
         * Last-resort placement for sparse ray budgets: when a target's whole footprint is
         * gated off, keep it detectable by dumping its received signal into the nearest
         * sampled, unoccluded pixel instead of dropping it. Never fires under full sampling.
         */
        private void splatFallback(
                double centerX,
                double centerY,
                double received,
                String sourceId,
                double sourceDistance,
                double occlusionRadius
        ) {
            int nearest = nearestVisibleSampledPixel(
                    centerX, centerY, sourceDistance, occlusionRadius, sourceId
            );
            if (nearest < 0) {
                return;
            }
            float value = finiteFloat(received);
            if (value <= 0.0f) {
                return;
            }
            physicalRadiance[nearest] += value;
            if (!targetTouched[nearest]) {
                targetTouched[nearest] = true;
                targetPixels++;
            }
        }

        private int nearestVisibleSampledPixel(
                double centerPixelX,
                double centerPixelY,
                double sourceDistance,
                double occlusionRadius,
                String sourceId
        ) {
            int nearest = -1;
            double bestDistanceSquared = Double.POSITIVE_INFINITY;
            for (int pixelIndex = 0; pixelIndex < sampled.length; pixelIndex++) {
                if (!sampled[pixelIndex]
                        || occludedPixel(pixelIndex, sourceDistance, occlusionRadius, sourceId)) {
                    continue;
                }
                int x = pixelIndex % query.width();
                int y = pixelIndex / query.width();
                double dx = x + 0.5 - centerPixelX;
                double dy = y + 0.5 - centerPixelY;
                double distanceSquared = dx * dx + dy * dy;
                if (distanceSquared < bestDistanceSquared) {
                    bestDistanceSquared = distanceSquared;
                    nearest = pixelIndex;
                }
            }
            return nearest;
        }

        private boolean rectOnScreen(
                double centerX,
                double centerY,
                double widthPixels,
                double heightPixels
        ) {
            double spreadX = Math.max(widthPixels, MIN_SPREAD_PIXELS);
            double spreadY = Math.max(heightPixels, MIN_SPREAD_PIXELS);
            return centerX + spreadX * 0.5 > 0.0
                    && centerX - spreadX * 0.5 < query.width()
                    && centerY + spreadY * 0.5 > 0.0
                    && centerY - spreadY * 0.5 < query.height();
        }

        private boolean occludedPixel(
                int pixelIndex,
                double sourceDistance,
                double boundingRadius,
                String sourceId
        ) {
            boolean ownSurface = sourceId != null && sourceId.equals(surfaceEntityIds[pixelIndex]);
            return !ownSurface && sourceDistance - boundingRadius >= surfaceDistances[pixelIndex];
        }

        void finish() {
            totalRadiance = 0.0f;
            peakRadiance = 0.0f;
            for (int pixelIndex = 0; pixelIndex < radiance.length; pixelIndex++) {
                if (!sampled[pixelIndex]) {
                    continue;
                }
                double noise = InfraredDetectorNoise.sample(query, sensorNoiseSeed, pixelIndex);
                radiance[pixelIndex] = finiteFloat(Math.max(0.0, physicalRadiance[pixelIndex] + noise));
                background[pixelIndex] = finiteFloat(Math.max(0.0, physicalBackground[pixelIndex] + noise));
                totalRadiance += radiance[pixelIndex];
                peakRadiance = Math.max(peakRadiance, radiance[pixelIndex]);
            }
        }

        private static float finiteFloat(double value) {
            return !Double.isFinite(value) || value <= 0.0
                    ? 0.0f
                    : (float) Math.min(Float.MAX_VALUE, value);
        }
    }
}
