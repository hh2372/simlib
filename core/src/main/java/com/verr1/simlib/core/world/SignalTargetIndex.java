package com.verr1.simlib.core.world;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.InfraredRadianceLut;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrDecoySource;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.infrared.OmniThermalSource;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.sensor.SignalType;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SignalTargetIndex {
    private static final double GRID_SIZE = 64.0;

    private static final Map<String, SensorMaterialProfile> DEFAULT_MATERIALS =
            new SensorMaterialRegistry().snapshot();
    private static final SignalTargetIndex EMPTY = new SignalTargetIndex(
            List.of(), Map.of(), Map.of(), DEFAULT_MATERIALS
    );

    private final List<Target> targets;
    private final Map<String, Target> targetsById;
    private final Map<Long, List<Target>> buckets;
    private final Map<String, SensorMaterialProfile> materials;

    private SignalTargetIndex(
            List<Target> targets,
            Map<String, Target> targetsById,
            Map<Long, List<Target>> buckets,
            Map<String, SensorMaterialProfile> materials
    ) {
        this.targets = targets;
        this.targetsById = targetsById;
        this.buckets = buckets;
        this.materials = materials;
    }

    public static SignalTargetIndex empty() {
        return EMPTY;
    }

    public boolean isEmpty() {
        return targets.isEmpty();
    }

    public static SignalTargetIndex build(
            Collection<PhysicalCubeEntity> physicalEntities,
            Collection<VolumetricThermalSource> volumetricThermalSources,
            Collection<OmniThermalSource> omniThermalSources,
            long dynamicVersion
    ) {
        return build(
                physicalEntities, volumetricThermalSources, omniThermalSources,
                List.of(), dynamicVersion, null
        );
    }

    public static SignalTargetIndex build(
            Collection<PhysicalCubeEntity> physicalEntities,
            Collection<VolumetricThermalSource> volumetricThermalSources,
            Collection<OmniThermalSource> omniThermalSources,
            Collection<IrDecoySource> irDecoySources,
            long dynamicVersion
    ) {
        return build(
                physicalEntities, volumetricThermalSources, omniThermalSources,
                irDecoySources, dynamicVersion, null
        );
    }

    public static SignalTargetIndex build(
            Collection<PhysicalCubeEntity> physicalEntities,
            Collection<VolumetricThermalSource> volumetricThermalSources,
            Collection<OmniThermalSource> omniThermalSources,
            Collection<IrDecoySource> irDecoySources,
            long dynamicVersion,
            SensorMaterialRegistry materialRegistry
    ) {
        List<Target> targets = new ArrayList<>();
        for (PhysicalCubeEntity entity : physicalEntities) {
            if (!isSignalTarget(entity)) {
                continue;
            }
            Target target = Target.fromPhysical(entity, dynamicVersion);
            if (target.mwirRadiance() > 0.0f || target.lwirRadiance() > 0.0f) {
                targets.add(target);
            }
        }
        for (VolumetricThermalSource source : volumetricThermalSources) {
            if (source.temperatureKelvin() <= 0.0) {
                continue;
            }
            targets.add(Target.fromVolumetricThermal(source));
        }
        for (OmniThermalSource source : omniThermalSources) {
            if (source.temperatureKelvin() <= 0.0) {
                continue;
            }
            targets.add(Target.fromOmni(source));
        }
        for (IrDecoySource source : irDecoySources) {
            if (source != null && source.active()) {
                targets.add(Target.fromIrDecoy(source));
            }
        }
        if (targets.isEmpty()) {
            return EMPTY;
        }

        Map<String, Target> byId = new LinkedHashMap<>();
        Map<Long, List<Target>> buckets = new HashMap<>();
        for (Target target : targets) {
            byId.put(target.targetId(), target);
            int minX = bucket(target.minX());
            int minY = bucket(target.minY());
            int minZ = bucket(target.minZ());
            int maxX = bucket(target.maxX());
            int maxY = bucket(target.maxY());
            int maxZ = bucket(target.maxZ());
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        buckets.computeIfAbsent(pack(x, y, z), ignored -> new ArrayList<>()).add(target);
                    }
                }
            }
        }
        Map<String, SensorMaterialProfile> materialSnapshot = materialRegistry == null
                ? DEFAULT_MATERIALS
                : materialRegistry.snapshot();
        return new SignalTargetIndex(
                List.copyOf(targets), Map.copyOf(byId), copyBuckets(buckets), materialSnapshot
        );
    }

    public SensorMaterialProfile material(String materialId) {
        SensorMaterialProfile fallback = materials.get(SensorMaterialProfile.DEFAULT_ID);
        return materials.getOrDefault(materialId, fallback);
    }

    private static boolean isSignalTarget(PhysicalCubeEntity entity) {
        return switch (entity.type()) {
            case PHYSICAL_BODY, GLOWING_COLLISION_BOX, LOD_BLOCK,
                    VOLUMETRIC_THERMAL_SOURCE -> true;
        };
    }

    public Target target(String targetId) {
        return targetId == null ? null : targetsById.get(targetId);
    }

    public List<Target> candidates(Vec3d origin, double radius) {
        if (targets.isEmpty()) {
            return List.of();
        }
        int minX = bucket(origin.x() - radius);
        int minY = bucket(origin.y() - radius);
        int minZ = bucket(origin.z() - radius);
        int maxX = bucket(origin.x() + radius);
        int maxY = bucket(origin.y() + radius);
        int maxZ = bucket(origin.z() + radius);
        long bucketCount = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        if (bucketCount > Math.max(1, targets.size()) * 4L) {
            return targets;
        }
        Map<String, Target> selected = new LinkedHashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    List<Target> bucket = buckets.get(pack(x, y, z));
                    if (bucket == null) {
                        continue;
                    }
                    for (Target target : bucket) {
                        selected.put(target.targetId(), target);
                    }
                }
            }
        }
        return List.copyOf(selected.values());
    }

    private static Map<Long, List<Target>> copyBuckets(Map<Long, List<Target>> buckets) {
        Map<Long, List<Target>> copied = new HashMap<>();
        for (Map.Entry<Long, List<Target>> entry : buckets.entrySet()) {
            copied.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Map.copyOf(copied);
    }

    private static int bucket(double value) {
        return (int) Math.floor(value / GRID_SIZE);
    }

    private static long pack(int x, int y, int z) {
        return (((long) x) & 0x1fffffL) << 42
                | ((((long) y) & 0x1fffffL) << 21)
                | (((long) z) & 0x1fffffL);
    }

    public record Target(
            String targetId,
            SignalType signalType,
            Vec3d center,
            double boundingRadius,
            float thermalSignal,
            float peakThermalSignal,
            float mwirRadiance,
            float lwirRadiance,
            float mwirEmissiveArea,
            float lwirEmissiveArea,
            long targetVersion,
            PhysicalCubeEntity physicalEntity,
            VolumetricThermalSource volumetricThermalSource,
            OmniThermalSource omniThermalSource,
            IrDecoySource irDecoySource,
            double minX,
            double minY,
            double minZ,
            double maxX,
            double maxY,
            double maxZ
    ) {
        static Target fromPhysical(PhysicalCubeEntity entity, long dynamicVersion) {
            BodyBounds bounds = entity.bounds();
            BodyTransformSnapshot transform = entity.transform();
            Aabb aabb = worldAabb(bounds, transform);
            double radius = entity.boundingRadius();
            return new Target(
                    entity.entityId(),
                    signalType(entity),
                    transform.position(),
                    radius,
                    entity.totalThermalSignal(),
                    entity.peakThermalSignal(),
                    entity.texture().totalBandRadiance(IrBand.MWIR),
                    entity.texture().totalBandRadiance(IrBand.LWIR),
                    entity.texture().totalBandEmissiveArea(IrBand.MWIR),
                    entity.texture().totalBandEmissiveArea(IrBand.LWIR),
                    dynamicVersion,
                    entity,
                    null,
                    null,
                    null,
                    aabb.minX,
                    aabb.minY,
                    aabb.minZ,
                    aabb.maxX,
                    aabb.maxY,
                    aabb.maxZ
            );
        }

        private static SignalType signalType(PhysicalCubeEntity entity) {
            return switch (entity.type()) {
                case PHYSICAL_BODY -> SignalType.PHYSICAL_SURFACE;
                case VOLUMETRIC_THERMAL_SOURCE -> SignalType.OMNI_THERMAL;
                case GLOWING_COLLISION_BOX, LOD_BLOCK -> SignalType.BLOCK_THERMAL;
            };
        }

        static Target fromVolumetricThermal(VolumetricThermalSource source) {
            BodyBounds bounds = source.worldBounds();
            float signal = InfraredThermalModel.thermalSignal(
                    source.temperatureKelvin(), 4.0 * Math.PI
                            * source.boundingRadius() * source.boundingRadius()
            );
            return new Target(
                    source.entityId(),
                    SignalType.OMNI_THERMAL,
                    source.center(),
                    source.boundingRadius(),
                    signal,
                    signal,
                    0.0f,
                    0.0f,
                    0.0f,
                    0.0f,
                    source.signalVersion(),
                    null,
                    source,
                    null,
                    null,
                    bounds.min().x(),
                    bounds.min().y(),
                    bounds.min().z(),
                    bounds.max().x(),
                    bounds.max().y(),
                    bounds.max().z()
            );
        }

        static Target fromOmni(OmniThermalSource source) {
            double radius = source.radius();
            Vec3d position = source.position();
            float signal = InfraredThermalModel.thermalSignal(
                    source.temperatureKelvin(), Math.max(1.0, 4.0 * Math.PI * radius * radius)
            );
            return new Target(
                    source.entityId(),
                    SignalType.OMNI_THERMAL,
                    position,
                    radius,
                    signal,
                    signal,
                    0.0f,
                    0.0f,
                    0.0f,
                    0.0f,
                    source.signalVersion(),
                    null,
                    null,
                    source,
                    null,
                    position.x() - radius,
                    position.y() - radius,
                    position.z() - radius,
                    position.x() + radius,
                    position.y() + radius,
                    position.z() + radius
            );
        }

        static Target fromIrDecoy(IrDecoySource source) {
            double radius = Math.max(0.1, source.radius());
            Vec3d position = source.position();
            double temperature = source.effectiveTemperatureKelvin();
            double radiance = Math.max(
                    InfraredRadianceLut.relativeRadiance(temperature, IrBand.MWIR),
                    InfraredRadianceLut.relativeRadiance(temperature, IrBand.LWIR)
            );
            float signal = (float) Math.min(Float.MAX_VALUE,
                    radiance * source.radiatingArea() * source.lifeFraction());
            return new Target(
                    source.sourceId(),
                    SignalType.OMNI_THERMAL,
                    position,
                    radius,
                    signal,
                    signal,
                    0.0f,
                    0.0f,
                    0.0f,
                    0.0f,
                    source.version(),
                    null,
                    null,
                    null,
                    source,
                    position.x() - radius,
                    position.y() - radius,
                    position.z() - radius,
                    position.x() + radius,
                    position.y() + radius,
                    position.z() + radius
            );
        }

        public float physicalBandContrast(IrSensorProfile profile) {
            IrBand band = profile.band();
            double radiance = band == IrBand.MWIR ? mwirRadiance : lwirRadiance;
            double emissiveArea = band == IrBand.MWIR ? mwirEmissiveArea : lwirEmissiveArea;
            double reference = InfraredThermalModel.relativeRadiance(
                    profile.groundTemperatureKelvin(), band
            );
            double contrast = radiance - reference * emissiveArea;
            if (!Double.isFinite(contrast) || contrast <= 0.0) {
                return 0.0f;
            }
            return (float) Math.min(Float.MAX_VALUE, contrast);
        }

        private static Aabb worldAabb(BodyBounds bounds, BodyTransformSnapshot transform) {
            Vec3d center = bounds.center();
            AabbBuilder builder = new AabbBuilder();
            for (int xi = 0; xi < 2; xi++) {
                double x = xi == 0 ? bounds.min().x() : bounds.max().x();
                for (int yi = 0; yi < 2; yi++) {
                    double y = yi == 0 ? bounds.min().y() : bounds.max().y();
                    for (int zi = 0; zi < 2; zi++) {
                        double z = zi == 0 ? bounds.min().z() : bounds.max().z();
                        Vec3d relative = new Vec3d(x - center.x(), y - center.y(), z - center.z());
                        Vec3d rotated = transform.rotationMatrix().transform(relative);
                        builder.add(new Vec3d(
                                transform.position().x() + rotated.x(),
                                transform.position().y() + rotated.y(),
                                transform.position().z() + rotated.z()
                        ));
                    }
                }
            }
            return builder.build();
        }
    }

    private record Aabb(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
    }

    private static final class AabbBuilder {
        private double minX = Double.POSITIVE_INFINITY;
        private double minY = Double.POSITIVE_INFINITY;
        private double minZ = Double.POSITIVE_INFINITY;
        private double maxX = Double.NEGATIVE_INFINITY;
        private double maxY = Double.NEGATIVE_INFINITY;
        private double maxZ = Double.NEGATIVE_INFINITY;

        void add(Vec3d point) {
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            minZ = Math.min(minZ, point.z());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
            maxZ = Math.max(maxZ, point.z());
        }

        Aabb build() {
            return new Aabb(minX, minY, minZ, maxX, maxY, maxZ);
        }
    }
}
