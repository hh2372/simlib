package com.verr1.simlib.core.world;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.Objects;

public record GlowingCollisionBox(
        String entityId,
        BodyBounds bounds,
        BodyTransformSnapshot transform,
        double temperatureKelvin,
        float glowStrength,
        float coreDepth
) {
    public GlowingCollisionBox {
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(bounds, "bounds");
        Objects.requireNonNull(transform, "transform");
        temperatureKelvin = Double.isFinite(temperatureKelvin)
                ? Math.max(0.0, temperatureKelvin) : 0.0;
        glowStrength = clamp01(glowStrength);
        coreDepth = clamp01(coreDepth);
    }

    public static GlowingCollisionBox at(String entityId, BodyBounds bounds, double temperatureKelvin) {
        return new GlowingCollisionBox(
                entityId,
                bounds,
                BodyTransformSnapshot.identity(bounds.center()),
                temperatureKelvin,
                1.0f,
                0.5f
        );
    }

    public PhysicalCubeEntity toPhysicalCube(int resolution) {
        SixFaceSignalTexture texture = SixFaceSignalTexture.blank(resolution);
        double reference = InfraredThermalModel.REFERENCE_GROUND_KELVIN;
        double temperatureRise = Math.max(0.0, temperatureKelvin - reference);
        double surfaceTemperature = reference + temperatureRise * glowStrength;
        double innerTemperature = reference + temperatureRise * (1.0f - glowStrength * 0.5f);
        for (SensorFace face : SensorFace.values()) {
            FaceSignalTexture faceTexture = texture.face(face);
            faceTexture.fillUniformTemperature(surfaceTemperature, 0.0f, true);
            faceTexture.fillUniformTemperature(innerTemperature, coreDepth, false);
        }
        return new PhysicalCubeEntity(
                entityId,
                PhysicalCubeEntity.Type.GLOWING_COLLISION_BOX,
                bounds,
                transform,
                texture
        );
    }

    private static float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }
}
