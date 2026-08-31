package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.signal.RadarSurfaceMap;

import java.util.Objects;

/** Directional radar cross-section parameters independent from thermal emission. */
public record RadarSignature(
        RadarSurfaceMap surfaceMap,
        double reflectivity,
        double specularExponent,
        long version
) {
    public RadarSignature {
        Objects.requireNonNull(surfaceMap, "surfaceMap");
        if (!Double.isFinite(reflectivity)) {
            reflectivity = 1.0;
        }
        if (!Double.isFinite(specularExponent)) {
            specularExponent = 1.0;
        }
        reflectivity = Math.max(0.0, reflectivity);
        specularExponent = Math.max(0.0, specularExponent);
    }

    public RadarSignature(RadarSurfaceMap surfaceMap, double reflectivity, double specularExponent) {
        this(surfaceMap, reflectivity, specularExponent, 0L);
    }

    public static RadarSignature uniform(double crossSection) {
        com.verr1.simlib.core.signal.RadarSurfaceMap.Builder builder = RadarSurfaceMap.builder();
        for (com.verr1.simlib.core.signal.SensorFace face : com.verr1.simlib.core.signal.SensorFace.values()) {
            builder.put(face, Math.max(0.0, crossSection));
        }
        return new RadarSignature(builder.build(), 1.0, 1.0);
    }

    public double totalCrossSection() {
        return reflectivity * surfaceMap.totalCrossSection();
    }
}
