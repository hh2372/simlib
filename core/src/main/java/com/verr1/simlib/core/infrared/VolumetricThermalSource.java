package com.verr1.simlib.core.infrared;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

public record VolumetricThermalSource(
        String entityId,
        BodyBounds worldBounds,
        Vec3d velocity,
        double temperatureKelvin,
        long signalVersion
) {
    public VolumetricThermalSource {
        Objects.requireNonNull(entityId, "entityId");
        if (entityId.isBlank()) {
            throw new IllegalArgumentException("entityId must not be blank");
        }
        Objects.requireNonNull(worldBounds, "worldBounds");
        Objects.requireNonNull(velocity, "velocity");
        temperatureKelvin = Double.isFinite(temperatureKelvin)
                ? Math.max(0.0, temperatureKelvin) : 0.0;
        signalVersion = Math.max(0L, signalVersion);
    }

    public Vec3d center() {
        return worldBounds.center();
    }

    public double boundingRadius() {
        return Math.sqrt(
                worldBounds.sizeX() * worldBounds.sizeX()
                        + worldBounds.sizeY() * worldBounds.sizeY()
                        + worldBounds.sizeZ() * worldBounds.sizeZ()
        ) * 0.5;
    }

    public PhysicalCubeEntity toRenderEntity(int resolution) {
        Vec3d center = center();
        BodyBounds localBounds = new BodyBounds(
                new Vec3d(
                        worldBounds.min().x() - center.x(),
                        worldBounds.min().y() - center.y(),
                        worldBounds.min().z() - center.z()
                ),
                new Vec3d(
                        worldBounds.max().x() - center.x(),
                        worldBounds.max().y() - center.y(),
                        worldBounds.max().z() - center.z()
                )
        );
        SixFaceSignalTexture texture = SixFaceSignalTexture.dynamic(localBounds, resolution);
        texture.fillUniformTemperature(temperatureKelvin, 0.0f, true);
        return new PhysicalCubeEntity(
                entityId,
                PhysicalCubeEntity.Type.VOLUMETRIC_THERMAL_SOURCE,
                localBounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        center, Matrix3d.IDENTITY, velocity, Vec3d.ZERO
                ),
                texture
        );
    }
}
