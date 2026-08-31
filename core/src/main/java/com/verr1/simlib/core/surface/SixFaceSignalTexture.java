package com.verr1.simlib.core.surface;


import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

public final class SixFaceSignalTexture {
    private final int resolution;
    private final EnumMap<SensorFace, FaceSignalTexture> faces;

    private SixFaceSignalTexture(int resolution, EnumMap<SensorFace, FaceSignalTexture> faces) {
        this.resolution = resolution;
        this.faces = faces;
    }

    public static SixFaceSignalTexture blank(int resolution) {
        EnumMap<SensorFace, FaceSignalTexture> faces = new EnumMap<>(SensorFace.class);
        for (SensorFace face : SensorFace.values()) {
            faces.put(face, FaceSignalTexture.blank(resolution));
        }
        return new SixFaceSignalTexture(resolution, faces);
    }

    public static SixFaceSignalTexture dynamic(BodyBounds bounds, int maxResolution) {
        if (maxResolution <= 0) {
            throw new IllegalArgumentException("maxResolution must be positive");
        }
        EnumMap<SensorFace, FaceSignalTexture> faces = new EnumMap<>(SensorFace.class);
        for (SensorFace face : SensorFace.values()) {
            FaceDimensions dimensions = dimensionsFor(bounds, face, maxResolution);
            faces.put(face, FaceSignalTexture.blank(dimensions.width(), dimensions.height()));
        }
        return new SixFaceSignalTexture(maxResolution, faces);
    }

    public int resolution() {
        return resolution;
    }

    public FaceSignalTexture face(SensorFace face) {
        return faces.get(face);
    }

    public Map<SensorFace, FaceSignalTexture> faces() {
        return Collections.unmodifiableMap(faces);
    }

    public void fillUniformTemperature(double temperatureKelvin, float depth, boolean exposed) {
        for (FaceSignalTexture face : faces.values()) {
            face.fillUniformTemperature(temperatureKelvin, depth, exposed);
        }
    }

    public float totalThermalSignal() {
        float total = 0.0f;
        for (FaceSignalTexture face : faces.values()) {
            total += face.totalThermalSignal();
        }
        return total;
    }

    public float peakThermalSignal() {
        float peak = 0.0f;
        for (FaceSignalTexture face : faces.values()) {
            peak = Math.max(peak, face.peakThermalSignal());
        }
        return peak;
    }

    public float totalBandRadiance(IrBand band) {
        float total = 0.0f;
        for (FaceSignalTexture face : faces.values()) {
            total += face.totalBandRadiance(band);
        }
        return total;
    }

    public float totalBandEmissiveArea(IrBand band) {
        float total = 0.0f;
        for (FaceSignalTexture face : faces.values()) {
            total += face.totalBandEmissiveArea(band);
        }
        return total;
    }

    public float totalBandContrast(IrSensorProfile profile) {
        float total = 0.0f;
        for (FaceSignalTexture face : faces.values()) {
            total += face.totalBandContrast(profile);
        }
        return total;
    }

    public double totalRadarCrossSection() {
        double total = 0.0;
        for (FaceSignalTexture face : faces.values()) {
            total += face.totalRadarCrossSection();
        }
        return total;
    }

    public double totalSurfaceArea() {
        double total = 0.0;
        for (FaceSignalTexture face : faces.values()) {
            for (int v = 0; v < face.height(); v++) {
                for (int u = 0; u < face.width(); u++) {
                    total += face.surfaceAreaAt(u, v);
                }
            }
        }
        return total;
    }

    public SixFaceSignalTexture copy() {
        EnumMap<SensorFace, FaceSignalTexture> copied = new EnumMap<>(SensorFace.class);
        for (Map.Entry<SensorFace, FaceSignalTexture> entry : faces.entrySet()) {
            copied.put(entry.getKey(), entry.getValue().copy());
        }
        return new SixFaceSignalTexture(resolution, copied);
    }

    public boolean contentEquals(SixFaceSignalTexture other) {
        if (this == other) {
            return true;
        }
        if (other == null || resolution != other.resolution) {
            return false;
        }
        for (SensorFace face : SensorFace.values()) {
            if (!this.face(face).contentEquals(other.face(face))) {
                return false;
            }
        }
        return true;
    }

    private static FaceDimensions dimensionsFor(BodyBounds bounds, SensorFace face, int maxResolution) {
        double widthMeters;
        double heightMeters;
        switch (face) {
            case EAST, WEST -> {
                widthMeters = bounds.sizeZ();
                heightMeters = bounds.sizeY();
            }
            case UP, DOWN -> {
                widthMeters = bounds.sizeX();
                heightMeters = bounds.sizeZ();
            }
            case SOUTH, NORTH -> {
                widthMeters = bounds.sizeX();
                heightMeters = bounds.sizeY();
            }
            default -> throw new IllegalStateException("Unexpected face: " + face);
        }
        double longest = Math.max(widthMeters, heightMeters);
        double scale = longest > maxResolution ? maxResolution / longest : 1.0;
        int width = Math.max(1, Math.min(maxResolution, (int) Math.ceil(widthMeters * scale)));
        int height = Math.max(1, Math.min(maxResolution, (int) Math.ceil(heightMeters * scale)));
        return new FaceDimensions(width, height);
    }

    private record FaceDimensions(int width, int height) {
    }
}
