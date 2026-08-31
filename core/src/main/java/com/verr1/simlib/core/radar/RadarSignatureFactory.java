package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.signal.RadarSurfaceMap;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.EnumMap;

/** Builds a derived directional RCS cache from the mapped bounding-box surface. */
public final class RadarSignatureFactory {
    private RadarSignatureFactory() {
    }

    public static RadarSignature fromSurface(
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials
    ) {
        if (entity == null || entity.texture().totalRadarCrossSection() <= 0.0) {
            return null;
        }
        EnumMap<SensorFace, Double> crossSection = new EnumMap<>(SensorFace.class);
        double weightedExponent = 0.0;
        double totalWeight = 0.0;
        for (SensorFace face : SensorFace.values()) {
            FaceSignalTexture mappedFace = entity.texture().face(face);
            double contribution = mappedFace.totalRadarCrossSection();
            if (contribution <= 0.0) {
                continue;
            }
            crossSection.put(face, contribution);
            weightedExponent += mappedFace.radarSpecularExponent() * contribution;
            totalWeight += contribution;
        }
        RadarSurfaceMap.Builder builder = RadarSurfaceMap.builder();
        crossSection.forEach(builder::put);
        double exponent = totalWeight > 0.0 ? weightedExponent / totalWeight : 1.0;
        long version = 0xcbf29ce484222325L;
        for (SensorFace face : SensorFace.values()) {
            version ^= Double.doubleToLongBits(crossSection.getOrDefault(face, 0.0));
            version *= 0x100000001b3L;
        }
        version ^= Double.doubleToLongBits(exponent);
        RadarSignature signature = new RadarSignature(
                builder.build(), 1.0, exponent, version
        );
        return signature.totalCrossSection() > 0.0 ? signature : null;
    }
}
