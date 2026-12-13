package com.verr1.simlib.core.propagation;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.SeekerBudget;
import com.verr1.simlib.core.infrared.SeekerContact;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.sensor.RayBudget;
import com.verr1.simlib.core.sensor.SignalType;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.CandidateProvider;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.SignalTargetIndex;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.math.Vec3dMut;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class VisibilityEstimator {
    private static final double EPSILON = 1.0e-6;

    private VisibilityEstimator() {
    }

    public static Evaluation evaluate(
            SeekerQuery query,
            SeekerBudget budget,
            List<CandidateProvider.Candidate> candidates,
            HybridTerrainIndex terrainIndex,
            DynamicOcclusionIndex dynamicIndex
    ) {
        List<ContactDraft> estimated = new ArrayList<>(candidates.size());
        RayBudget representativeBudget = new RayBudget(budget.maxRepresentativeRays());
        estimated.addAll(estimate(query, terrainIndex, dynamicIndex, candidates, representativeBudget));

        List<ContactDraft> ranked = estimated.stream()
                .sorted(Comparator.comparing(ContactDraft::score).reversed()
                        .thenComparing(draft -> draft.candidate().target().targetId()))
                .toList();
        List<CandidateProvider.Candidate> refineCandidates = ranked.stream()
                .filter(draft -> draft.score() > 0.0 || draft.candidate().lockedPriority() > 0)
                .limit(budget.maxRefinedTargets())
                .map(ContactDraft::candidate)
                .toList();

        RayBudget patchBudget = new RayBudget(budget.maxPatchRays());
        List<SeekerContact> contacts = new ArrayList<>(estimated.size());
        int refined = 0;
        for (ContactDraft draft : estimated) {
            CandidateProvider.Candidate candidate = draft.candidate();
            if (refineCandidates.contains(candidate) && patchBudget.remaining() > 0) {
                ContactDraft refinedDraft = refine(query, terrainIndex, dynamicIndex, candidate, patchBudget);
                if (refinedDraft != null) {
                    contacts.add(refinedDraft.toContact(0));
                    refined++;
                    continue;
                }
            }
            contacts.add(draft.toContact(0));
        }

        contacts = contacts.stream()
                .filter(contact -> contact.score() > 0.0)
                .sorted(Comparator.comparing(SeekerContact::score).reversed()
                        .thenComparing(SeekerContact::targetId))
                .toList();
        return new Evaluation(
                contacts,
                refined,
                representativeBudget.used() + patchBudget.used(), representativeBudget.complete && patchBudget.complete
        );
    }

    private static List<ContactDraft> estimate(
            SeekerQuery query,
            HybridTerrainIndex terrainIndex,
            DynamicOcclusionIndex dynamicIndex,
            List<CandidateProvider.Candidate> candidates,
            RayBudget rayBudget
    ) {
        List<VisibilityRay> rays = new ArrayList<>();
        for (CandidateProvider.Candidate candidate : candidates) {
            if (rayBudget.tryUse()) {
                SignalTargetIndex.Target target = candidate.target();
                rays.add(new VisibilityRay(candidate, target.center()));
            }
        }
        boolean[] visible = batchVisible(query, terrainIndex, dynamicIndex, rays,rayBudget);
        List<ContactDraft> drafts = new ArrayList<>(candidates.size());
        int rayIndex = 0;
        for (CandidateProvider.Candidate candidate : candidates) {
            SignalTargetIndex.Target target = candidate.target();
            double visibility = 0.75;
            double confidence = 0.35;
            int raysUsed = 0;
            if (rayIndex < rays.size() && rays.get(rayIndex).candidate() == candidate) {
                visibility = visible[rayIndex] ? 1.0 : 0.0;
                confidence = 0.55;
                raysUsed = 1;
                rayIndex++;
            }
            double received = target.thermalSignal() * candidate.angleWeight() * visibility
                    / Math.max(1.0, candidate.distance() * candidate.distance());
            float visibleThermalSignal = (float) (target.thermalSignal() * visibility);
            drafts.add(new ContactDraft(
                    candidate,
                    target.thermalSignal(),
                    visibleThermalSignal,
                    0.0f,
                    (float) received,
                    confidence,
                    received * confidence,
                    raysUsed
            ));
        }
        return drafts;
    }

    private static ContactDraft refine(
            SeekerQuery query,
            HybridTerrainIndex terrainIndex,
            DynamicOcclusionIndex dynamicIndex,
            CandidateProvider.Candidate candidate,
            RayBudget rayBudget
    ) {
        SignalTargetIndex.Target target = candidate.target();
        if (target.signalType() == SignalType.OMNI_THERMAL
                || target.volumetricThermalSource() != null) {
            if (!rayBudget.tryUse()) {
                return null;
            }
            boolean visible = batchVisible(
                    query,
                    terrainIndex,
                    dynamicIndex,
                    List.of(new VisibilityRay(candidate, target.center())),rayBudget
            )[0];
            double visibility = visible ? 1.0 : 0.0;
            double received = target.thermalSignal() * candidate.angleWeight() * visibility
                    / Math.max(1.0, candidate.distance() * candidate.distance());
            return new ContactDraft(
                    candidate,
                    target.thermalSignal(),
                    (float) (target.thermalSignal() * visibility),
                    (float) (target.thermalSignal() * visibility),
                    (float) received,
                    1.0,
                    received,
                    1
            );
        }

        List<SurfaceSample> samples = surfaceSamples(query, candidate, rayBudget.remaining());
        if (samples.isEmpty() || rayBudget.remaining() <= 0) {
            return null;
        }
        float rawThermalSignal = 0.0f;
        for (SurfaceSample sample : samples) {
            rawThermalSignal += sample.thermalSignal();
        }

        List<WeightedSurfaceSample> selected = weightedSamples(samples, rayBudget.remaining());
        List<WeightedSurfaceSample> budgetedSamples = new ArrayList<>(selected.size());
        for (WeightedSurfaceSample selectedSample : selected) {
            if (!rayBudget.tryUse()) {
                break;
            }
            budgetedSamples.add(selectedSample);
        }
        float refinedVisibleThermalSignal = 0.0f;
        double received = 0.0;
        List<VisibilityRay> rays = new ArrayList<>(budgetedSamples.size());
        for (WeightedSurfaceSample selectedSample : budgetedSamples) {
            rays.add(new VisibilityRay(candidate, selectedSample.sample().position()));
        }
        boolean[] visible = batchVisible(query, terrainIndex, dynamicIndex, rays,rayBudget);
        for (int i = 0; i < budgetedSamples.size(); i++) {
            WeightedSurfaceSample selectedSample = budgetedSamples.get(i);
            SurfaceSample sample = selectedSample.sample();
            if (!visible[i]) {
                continue;
            }
            refinedVisibleThermalSignal += selectedSample.weightedThermalSignal();
            double distanceSq = Math.max(1.0, lengthSq(subtract(sample.position(), query.origin())));
            double cosAngle = dot(normalize(subtract(sample.position(), query.origin())), normalize(query.forward()));
            double angleWeight = CandidateProvider.angleWeight(cosAngle, Math.cos(query.halfAngleRadians()));
            double facingWeight = facingWeight(query.origin(), sample.position(), sample.normal());
            received += selectedSample.weightedThermalSignal() * facingWeight * angleWeight / distanceSq;
        }
        if (budgetedSamples.isEmpty()) {
            return null;
        }
        return new ContactDraft(
                candidate,
                rawThermalSignal,
                refinedVisibleThermalSignal,
                refinedVisibleThermalSignal,
                (float) received,
                1.0,
                received,
                budgetedSamples.size()
        );
    }

    private static List<SurfaceSample> surfaceSamples(
            SeekerQuery query,
            CandidateProvider.Candidate candidate,
            int maxSamples
    ) {
        PhysicalCubeEntity entity = candidate.target().physicalEntity();
        SixFaceSignalTexture selectedTexture = entity.textureForDistance(candidate.distance());
        int positiveTexels = positiveTexelCount(selectedTexture);
        int preSampleLimit = Math.max(maxSamples, maxSamples * 8);
        if (positiveTexels > preSampleLimit && preSampleLimit > 0) {
            return preSampledSurfaceSamples(query, entity, selectedTexture, positiveTexels, preSampleLimit);
        }
        List<SurfaceSample> samples = new ArrayList<>();
        for (SensorFace face : SensorFace.values()) {
            FaceSignalTexture texture = selectedTexture.face(face);
            for (int v = 0; v < texture.height(); v++) {
                for (int u = 0; u < texture.width(); u++) {
                    float thermalSignal = Math.max(0.0f, texture.visibleThermalSignalAt(u, v));
                    if (thermalSignal <= 0.0f) {
                        continue;
                    }
                    SurfaceSample sample = surfaceSample(
                            entity, face, u, v, texture.width(), texture.height(), thermalSignal
                    );
                    if (facingWeight(query.origin(), sample.position(), sample.normal()) <= 0.0) {
                        continue;
                    }
                    Vec3d offset = subtract(sample.position(), query.origin());
                    double distance = Math.sqrt(lengthSq(offset));
                    if (distance <= EPSILON || distance > query.maxRange()) {
                        continue;
                    }
                    double cosAngle = dot(normalize(offset), normalize(query.forward()));
                    if (cosAngle < Math.cos(query.halfAngleRadians())) {
                        continue;
                    }
                    samples.add(sample);
                }
            }
        }
        return samples;
    }

    private static List<SurfaceSample> preSampledSurfaceSamples(
            SeekerQuery query,
            PhysicalCubeEntity entity,
            SixFaceSignalTexture selectedTexture,
            int positiveTexels,
            int sampleLimit
    ) {
        float[] thermalSignalBySample = new float[sampleLimit];
        SurfaceTexel[] representativeBySample = new SurfaceTexel[sampleLimit];
        int[] representativeIndexes = new int[sampleLimit];
        for (int i = 0; i < sampleLimit; i++) {
            int start = (int) ((long) i * positiveTexels / sampleLimit);
            int end = (int) ((long) (i + 1) * positiveTexels / sampleLimit);
            if (end <= start) {
                end = Math.min(positiveTexels, start + 1);
            }
            representativeIndexes[i] = (start + end - 1) >>> 1;
        }

        int positiveIndex = 0;
        for (SensorFace face : SensorFace.values()) {
            FaceSignalTexture texture = selectedTexture.face(face);
            for (int v = 0; v < texture.height(); v++) {
                for (int u = 0; u < texture.width(); u++) {
                    float thermalSignal = Math.max(0.0f, texture.visibleThermalSignalAt(u, v));
                    if (thermalSignal <= 0.0f) {
                        continue;
                    }
                    int sampleIndex = Math.min(sampleLimit - 1, (int) ((long) positiveIndex * sampleLimit / positiveTexels));
                    thermalSignalBySample[sampleIndex] += thermalSignal;
                    if (positiveIndex == representativeIndexes[sampleIndex]) {
                        representativeBySample[sampleIndex] = new SurfaceTexel(face, u, v, texture.width(), texture.height());
                    }
                    positiveIndex++;
                }
            }
        }

        List<SurfaceSample> samples = new ArrayList<>(sampleLimit);
        for (int i = 0; i < sampleLimit; i++) {
            SurfaceTexel texel = representativeBySample[i];
            if (texel == null || thermalSignalBySample[i] <= 0.0f) {
                continue;
            }
            SurfaceSample sample = surfaceSample(
                    entity,
                    texel.face(),
                    texel.u(),
                    texel.v(),
                    texel.width(),
                    texel.height(),
                    thermalSignalBySample[i]
            );
            if (sampleVisibleToQuery(query, sample)) {
                samples.add(sample);
            }
        }
        return samples;
    }

    private static int positiveTexelCount(SixFaceSignalTexture texture) {
        int count = 0;
        for (SensorFace face : SensorFace.values()) {
            FaceSignalTexture faceTexture = texture.face(face);
            for (int v = 0; v < faceTexture.height(); v++) {
                for (int u = 0; u < faceTexture.width(); u++) {
                    if (faceTexture.visibleThermalSignalAt(u, v) > 0.0f) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static boolean sampleVisibleToQuery(SeekerQuery query, SurfaceSample sample) {
        if (facingWeight(query.origin(), sample.position(), sample.normal()) <= 0.0) {
            return false;
        }
        Vec3d offset = subtract(sample.position(), query.origin());
        double distance = Math.sqrt(lengthSq(offset));
        if (distance <= EPSILON || distance > query.maxRange()) {
            return false;
        }
        double cosAngle = dot(normalize(offset), normalize(query.forward()));
        return cosAngle >= Math.cos(query.halfAngleRadians());
    }

    public static List<WeightedSurfaceSample> weightedSamples(List<SurfaceSample> samples, int maxSamples) {
        if (samples.isEmpty() || maxSamples <= 0) {
            return List.of();
        }
        return samples.stream()
                .map(sample -> new WeightedSurfaceSample(sample, sample.thermalSignal()))
                .toList();
    }

    public static SurfaceSample surfaceSample(
            PhysicalCubeEntity entity, SensorFace face, int u, int v,
            int width, int height, float thermalSignal
    ) {
        BodyBounds bounds = entity.bounds();
        double fu = (u + 0.5) / width;
        double fv = (v + 0.5) / height;
        LocalPatch local = localPatch(bounds, face, fu, fv);
        BodyTransformSnapshot transform = entity.transform();
        Vec3d center = bounds.center();
        Vec3d relative = subtract(local.position(), center);
        Vec3d rotated = transform.rotationMatrix().transform(relative);
        Vec3d worldPosition = add(transform.position(), rotated);
        Vec3d worldNormal = normalize(transform.rotationMatrix().transform(local.normal()));
        return new SurfaceSample(face, u, v, worldPosition, worldNormal, thermalSignal);
    }

    private static LocalPatch localPatch(BodyBounds bounds, SensorFace face, double u, double v) {
        double x = lerp(bounds.min().x(), bounds.max().x(), u);
        double y = lerp(bounds.min().y(), bounds.max().y(), v);
        return switch (face) {
            case EAST -> new LocalPatch(
                    new Vec3d(bounds.max().x(), y, lerp(bounds.min().z(), bounds.max().z(), u)),
                    new Vec3d(1.0, 0.0, 0.0)
            );
            case WEST -> new LocalPatch(
                    new Vec3d(bounds.min().x(), y, lerp(bounds.min().z(), bounds.max().z(), u)),
                    new Vec3d(-1.0, 0.0, 0.0)
            );
            case UP -> new LocalPatch(
                    new Vec3d(x, bounds.max().y(), lerp(bounds.min().z(), bounds.max().z(), v)),
                    new Vec3d(0.0, 1.0, 0.0)
            );
            case DOWN -> new LocalPatch(
                    new Vec3d(x, bounds.min().y(), lerp(bounds.min().z(), bounds.max().z(), v)),
                    new Vec3d(0.0, -1.0, 0.0)
            );
            case SOUTH -> new LocalPatch(
                    new Vec3d(x, y, bounds.max().z()),
                    new Vec3d(0.0, 0.0, 1.0)
            );
            case NORTH -> new LocalPatch(
                    new Vec3d(x, y, bounds.min().z()),
                    new Vec3d(0.0, 0.0, -1.0)
            );
        };
    }

    /** Writes surface-relative position into p1 and normal into p2. */
    private static void localPatchInto(BodyBounds bounds, SensorFace face, double u, double v, Vec3dMut p1, Vec3dMut p2) {
        double x = lerp(bounds.min().x(), bounds.max().x(), u);
        double y = lerp(bounds.min().y(), bounds.max().y(), v);
        switch (face) {
            case EAST -> {
                p1.set(bounds.max().x(), y, lerp(bounds.min().z(), bounds.max().z(), u));
                p2.set(1.0, 0.0, 0.0);
            }
            case WEST -> {
                p1.set(bounds.min().x(), y, lerp(bounds.min().z(), bounds.max().z(), u));
                p2.set(-1.0, 0.0, 0.0);
            }
            case UP -> {
                p1.set(x, bounds.max().y(), lerp(bounds.min().z(), bounds.max().z(), v));
                p2.set(0.0, 1.0, 0.0);
            }
            case DOWN -> {
                p1.set(x, bounds.min().y(), lerp(bounds.min().z(), bounds.max().z(), v));
                p2.set(0.0, -1.0, 0.0);
            }
            case SOUTH -> {
                p1.set(x, y, bounds.max().z());
                p2.set(0.0, 0.0, 1.0);
            }
            case NORTH -> {
                p1.set(x, y, bounds.min().z());
                p2.set(0.0, 0.0, -1.0);
            }
        };
    }

    private static boolean[] batchVisible(
            SeekerQuery query,
            HybridTerrainIndex terrainIndex,
            DynamicOcclusionIndex dynamicIndex,
            List<VisibilityRay> rays, RayBudget budget
    ) {
        boolean[] visible = new boolean[rays.size()];
        if (rays.isEmpty()) {
            return visible;
        }
        List<OcclusionSegment> segments = new ArrayList<>(rays.size());
        for (VisibilityRay ray : rays) {
            segments.add(new OcclusionSegment(
                    query.origin(),
                    ray.targetPosition(),
                    query.sourceEntityId(),
                    ray.candidate().target().targetId()
            ));
        }
        List<OcclusionHit> terrainHits = terrainIndex.hitSegments(segments, query.opaqueThreshold());
        List<OcclusionSegment> dynamicSegments = new ArrayList<>();
        List<Integer> dynamicIndexes = new ArrayList<>();
        for (int i = 0; i < terrainHits.size(); i++) {
            budget.complete &= terrainHits.get(i).terrainComplete();
            if (terrainHits.get(i).blocked()) {
                visible[i] = false;
                continue;
            }
            dynamicIndexes.add(i);
            dynamicSegments.add(segments.get(i));
        }
        List<OcclusionHit> dynamicHits = dynamicIndex.hitSegments(dynamicSegments);
        for (int i = 0; i < dynamicHits.size(); i++) {
            visible[dynamicIndexes.get(i)] = !dynamicHits.get(i).blocked();
        }
        return visible;
    }

    private static double facingWeight(Vec3d origin, Vec3d position, Vec3d normal) {
        return Math.max(0.0, dot(normal, normalize(subtract(origin, position))));
    }

    private static double lerp(double min, double max, double t) {
        return min + (max - min) * t;
    }

    private static Vec3d add(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    private static Vec3d subtract(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() - b.x(), a.y() - b.y(), a.z() - b.z());
    }

    private static Vec3d scale(Vec3d vector, double factor) {
        return new Vec3d(vector.x() * factor, vector.y() * factor, vector.z() * factor);
    }

    private static double dot(Vec3d a, Vec3d b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    private static double lengthSq(Vec3d vector) {
        return dot(vector, vector);
    }

    private static Vec3d normalize(Vec3d vector) {
        double length = Math.sqrt(dot(vector, vector));
        if (length <= EPSILON) {
            throw new IllegalArgumentException("zero-length vector");
        }
        return scale(vector, 1.0 / length);
    }

    public record Evaluation(List<SeekerContact> contacts, int refinedCount, int occlusionRaysUsed, boolean terrainComplete) {
        public Evaluation(List<SeekerContact> contacts,int refinedCount,int rays) {
            this(contacts,refinedCount,rays,true);
        }
    }

    public record SurfaceSample(
            SensorFace face, int u, int v, Vec3d position, Vec3d normal, float thermalSignal
    ) {
    }

    public record WeightedSurfaceSample(SurfaceSample sample, float weightedThermalSignal) {
    }

    private record SurfaceTexel(SensorFace face, int u, int v, int width, int height) {
    }

    private record VisibilityRay(CandidateProvider.Candidate candidate, Vec3d targetPosition) {
    }

    private record LocalPatch(Vec3d position, Vec3d normal) {
    }

    private record ContactDraft(
            CandidateProvider.Candidate candidate,
            float rawThermalSignal,
            float estimatedVisibleThermalSignal,
            float refinedVisibleThermalSignal,
            float receivedThermalSignal,
            double confidence,
            double score,
            int rays
    ) {
        SeekerContact toContact(int ageTicks) {
            return new SeekerContact(
                    candidate.target().targetId(),
                    candidate.target().signalType(),
                    candidate.distance(),
                    candidate.angleError(),
                    rawThermalSignal,
                    estimatedVisibleThermalSignal,
                    refinedVisibleThermalSignal,
                    receivedThermalSignal,
                    score,
                    confidence,
                    ageTicks,
                    rays,
                    candidate.direction(),
                    candidate.signedAzimuthRadians(),
                    candidate.signedElevationRadians()
            );
        }
    }

    private static final class RayBudget {
        private final int limit;
        private int used;
        private boolean complete = true;

        RayBudget(int limit) {
            this.limit = Math.max(0, limit);
        }

        boolean tryUse() {
            if (used >= limit) {
                return false;
            }
            used++;
            return true;
        }

        int used() {
            return used;
        }

        int remaining() {
            return Math.max(0, limit - used);
        }
    }
}
