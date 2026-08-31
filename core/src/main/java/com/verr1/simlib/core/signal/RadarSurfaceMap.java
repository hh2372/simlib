package com.verr1.simlib.core.signal;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

public final class RadarSurfaceMap {
    private static final RadarSurfaceMap EMPTY = new RadarSurfaceMap(Map.of());

    private final EnumMap<SensorFace, Double> crossSectionByFace;
    private final double totalCrossSection;

    private RadarSurfaceMap(Map<SensorFace, Double> values) {
        crossSectionByFace = new EnumMap<>(SensorFace.class);
        values.forEach((face, value) -> {
            if (value > 0.0) {
                crossSectionByFace.put(face, value);
            }
        });
        double total = 0.0;
        for (double value : crossSectionByFace.values()) {
            total += value;
        }
        totalCrossSection = total;
    }

    public static RadarSurfaceMap empty() {
        return EMPTY;
    }

    public static Builder builder() {
        return new Builder();
    }

    public double crossSection(SensorFace face) {
        return crossSectionByFace.getOrDefault(face, 0.0);
    }

    public double totalCrossSection() {
        return totalCrossSection;
    }

    public Map<SensorFace, Double> asMap() {
        return Collections.unmodifiableMap(crossSectionByFace);
    }

    public static final class Builder {
        private final EnumMap<SensorFace, Double> values = new EnumMap<>(SensorFace.class);

        public Builder put(SensorFace face, double crossSection) {
            values.put(face, crossSection);
            return this;
        }

        public RadarSurfaceMap build() {
            return new RadarSurfaceMap(values);
        }
    }
}
