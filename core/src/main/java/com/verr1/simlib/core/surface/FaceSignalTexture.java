package com.verr1.simlib.core.surface;


import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import java.util.Arrays;

public final class FaceSignalTexture {
    private static final float EPSILON = 1.0e-6f;
    private static final float DEPTH_LAYER_EPSILON = 1.0e-6f;
    private static final SensorMaterialProfile DEFAULT_MATERIAL = new SensorMaterialProfile(
            SensorMaterialProfile.DEFAULT_ID, 0.5, 1.5, 0.05,
            0.85, 0.90, 0.0
    );

    private final int width;
    private final int height;
    private final float[] minDepth;
    private final float[] maxDepth;
    private final float[] coverage;
    private final float[] surfaceArea;
    private final float[] temperatureAreaNumerator;
    private final float[] visibleMwirRadiance;
    private final float[] visibleLwirRadiance;
    private final float[] visibleMwirEmissiveArea;
    private final float[] visibleLwirEmissiveArea;
    private final float[] visibleRadarCrossSection;
    private final float[] visibleRadarSpecularNumerator;
    private final String[] materialIds;
    private final float[] dominantMaterialArea;
    private volatile long dataVersion;
    private final Object bandContrastLock = new Object();
    private long contrastVersion = -1L;
    private IrBand contrastBand;
    private double contrastGroundTemp;
    private FaceContrastGrid contrastGrid;
    private final Object radarDerivedLock = new Object();
    private volatile RadarDerived radarDerived;

    private FaceSignalTexture(
            int width,
            int height,
            float[] minDepth,
            float[] maxDepth,
            float[] coverage,
            float[] surfaceArea,
            float[] temperatureAreaNumerator,
            float[] visibleMwirRadiance,
            float[] visibleLwirRadiance,
            float[] visibleMwirEmissiveArea,
            float[] visibleLwirEmissiveArea,
            float[] visibleRadarCrossSection,
            float[] visibleRadarSpecularNumerator,
            String[] materialIds,
            float[] dominantMaterialArea
    ) {
        this.width = width;
        this.height = height;
        this.minDepth = minDepth;
        this.maxDepth = maxDepth;
        this.coverage = coverage;
        this.surfaceArea = surfaceArea;
        this.temperatureAreaNumerator = temperatureAreaNumerator;
        this.visibleMwirRadiance = visibleMwirRadiance;
        this.visibleLwirRadiance = visibleLwirRadiance;
        this.visibleMwirEmissiveArea = visibleMwirEmissiveArea;
        this.visibleLwirEmissiveArea = visibleLwirEmissiveArea;
        this.visibleRadarCrossSection = visibleRadarCrossSection;
        this.visibleRadarSpecularNumerator = visibleRadarSpecularNumerator;
        this.materialIds = materialIds;
        this.dominantMaterialArea = dominantMaterialArea;
    }

    public static FaceSignalTexture blank(int resolution) {
        return blank(resolution, resolution);
    }

    public static FaceSignalTexture blank(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("texture dimensions must be positive");
        }
        int size = width * height;
        float[] minDepth = new float[size];
        float[] maxDepth = new float[size];
        Arrays.fill(minDepth, Float.POSITIVE_INFINITY);
        Arrays.fill(maxDepth, Float.NEGATIVE_INFINITY);
        return new FaceSignalTexture(
                width,
                height,
                minDepth,
                maxDepth,
                new float[size],
                new float[size],
                new float[size],
                new float[size],
                new float[size],
                new float[size],
                new float[size],
                new float[size],
                new float[size],
                new String[size],
                new float[size]
        );
    }

    public int resolution() {
        return Math.max(width, height);
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public void addTemperatureSample(
            int u, int v, double temperatureKelvin, float depth, boolean exposed
    ) {
        if (!Double.isFinite(temperatureKelvin) || temperatureKelvin <= 0.0) {
            return;
        }
        int index = index(u, v);
        float clampedDepth = clamp01(depth);
        minDepth[index] = Math.min(minDepth[index], clampedDepth);
        maxDepth[index] = Math.max(maxDepth[index], clampedDepth);
        coverage[index] += 1.0f;
        surfaceArea[index] += 1.0f;
        temperatureAreaNumerator[index] += finiteFloat(temperatureKelvin);
        if (exposed) {
            float mwirEmissivity = (float) DEFAULT_MATERIAL.mwirEmissivity();
            float lwirEmissivity = (float) DEFAULT_MATERIAL.lwirEmissivity();
            visibleMwirRadiance[index] += finiteFloat(
                    InfraredThermalModel.relativeRadiance(temperatureKelvin, IrBand.MWIR)
                            * mwirEmissivity
            );
            visibleLwirRadiance[index] += finiteFloat(
                    InfraredThermalModel.relativeRadiance(temperatureKelvin, IrBand.LWIR)
                            * lwirEmissivity
            );
            visibleMwirEmissiveArea[index] += mwirEmissivity;
            visibleLwirEmissiveArea[index] += lwirEmissivity;
        }
        if (materialIds[index] == null) {
            materialIds[index] = SensorMaterialProfile.DEFAULT_ID;
            dominantMaterialArea[index] = 1.0f;
        }
        dataVersion++;
    }

    public void addTemperatureSampleNormalized(
            double u, double v, double temperatureKelvin, float depth, boolean exposed
    ) {
        addTemperatureSample(
                toCell(u, width), toCell(v, height), temperatureKelvin, depth, exposed
        );
    }

    /**
     * Maps one authoritative physical face into this bounding-box texel.
     * Depth is the inward distance from the named bounding-box face. When several
     * surface layers project into one texel, only the nearest layer is visible;
     * co-planar samples still accumulate. Thermal and radar queries consume these
     * front-surface channels.
     */
    public void addSurfaceSample(
            int u,
            int v,
            double temperatureKelvin,
            float depth,
            boolean exposed,
            SensorMaterialProfile material,
            double areaSquareMeters
    ) {
        SensorMaterialProfile effectiveMaterial = material == null
                ? DEFAULT_MATERIAL
                : material;
        float area = finiteFloat(areaSquareMeters);
        if (area <= 0.0f) {
            return;
        }
        int index = index(u, v);
        if (!Double.isFinite(temperatureKelvin) || temperatureKelvin <= 0.0) {
            return;
        }
        float clampedDepth = clamp01(depth);
        if (!acceptFrontSurfaceLayer(index, clampedDepth)) {
            return;
        }
        surfaceArea[index] += area;
        temperatureAreaNumerator[index] += finiteFloat(temperatureKelvin * area);
        minDepth[index] = Math.min(minDepth[index], clampedDepth);
        maxDepth[index] = Math.max(maxDepth[index], clampedDepth);
        coverage[index] += 1.0f;
        if (exposed) {
            float mwirEmissiveArea = area * (float) effectiveMaterial.mwirEmissivity();
            float lwirEmissiveArea = area * (float) effectiveMaterial.lwirEmissivity();
            visibleMwirRadiance[index] += finiteFloat(
                    InfraredThermalModel.relativeRadiance(temperatureKelvin, IrBand.MWIR)
                            * mwirEmissiveArea
            );
            visibleLwirRadiance[index] += finiteFloat(
                    InfraredThermalModel.relativeRadiance(temperatureKelvin, IrBand.LWIR)
                            * lwirEmissiveArea
            );
            visibleMwirEmissiveArea[index] += mwirEmissiveArea;
            visibleLwirEmissiveArea[index] += lwirEmissiveArea;
            float radarCrossSection = area * (float) effectiveMaterial.radarReflectivity();
            visibleRadarCrossSection[index] += radarCrossSection;
            visibleRadarSpecularNumerator[index] += radarCrossSection
                    * (float) effectiveMaterial.radarSpecularExponent();
        }
        if (materialIds[index] == null || area > dominantMaterialArea[index]) {
            materialIds[index] = effectiveMaterial.id();
            dominantMaterialArea[index] = area;
        }
        dataVersion++;
    }

    public void addSurfaceSampleNormalized(
            double u,
            double v,
            double temperatureKelvin,
            float depth,
            boolean exposed,
            SensorMaterialProfile material,
            double areaSquareMeters
    ) {
        addSurfaceSample(
                toCell(u, width), toCell(v, height), temperatureKelvin, depth, exposed,
                material, areaSquareMeters
        );
    }

    /**
     * Rasterizes the full normalized footprint of one block face into every texel it
     * overlaps, with the face area distributed by the overlap fraction. Uncovered texels
     * remain blank/transparent; a face straddling several texels no longer marks only its
     * center cell.
     */
    public void addSurfaceSampleRect(
            double u0,
            double v0,
            double u1,
            double v1,
            double temperatureKelvin,
            float depth,
            boolean exposed,
            SensorMaterialProfile material,
            double areaSquareMeters
    ) {
        if (!Double.isFinite(u0) || !Double.isFinite(v0)
                || !Double.isFinite(u1) || !Double.isFinite(v1)) {
            return;
        }
        double minU = Math.max(0.0, Math.min(1.0, Math.min(u0, u1)));
        double minV = Math.max(0.0, Math.min(1.0, Math.min(v0, v1)));
        double maxU = Math.max(0.0, Math.min(1.0, Math.max(u0, u1)));
        double maxV = Math.max(0.0, Math.min(1.0, Math.max(v0, v1)));
        double rectWidth = maxU - minU;
        double rectHeight = maxV - minV;
        if (!(rectWidth > 1.0e-12) || !(rectHeight > 1.0e-12)) {
            return;
        }
        int cellU0 = Math.max(0, Math.min(width - 1, (int) Math.floor(minU * width)));
        int cellU1 = Math.max(0, Math.min(width - 1, (int) Math.ceil(maxU * width) - 1));
        int cellV0 = Math.max(0, Math.min(height - 1, (int) Math.floor(minV * height)));
        int cellV1 = Math.max(0, Math.min(height - 1, (int) Math.ceil(maxV * height) - 1));
        for (int v = cellV0; v <= cellV1; v++) {
            double overlapV = Math.max(0.0, Math.min((v + 1.0) / height, maxV)
                    - Math.max(v / (double) height, minV));
            if (!(overlapV > 0.0)) {
                continue;
            }
            for (int u = cellU0; u <= cellU1; u++) {
                double overlapU = Math.max(0.0, Math.min((u + 1.0) / width, maxU)
                        - Math.max(u / (double) width, minU));
                if (!(overlapU > 0.0)) {
                    continue;
                }
                double areaShare = areaSquareMeters
                        * (overlapU / rectWidth) * (overlapV / rectHeight);
                addSurfaceSample(
                        u, v, temperatureKelvin, depth, exposed, material, areaShare
                );
            }
        }
    }

    /** Adds a compatibility RCS as a proxy surface when no mapped ship surface exists. */
    public void addRadarSampleNormalized(
            double u,
            double v,
            double crossSection,
            double specularExponent,
            float depth
    ) {
        float rcs = finiteFloat(crossSection);
        if (rcs <= 0.0f) {
            return;
        }
        int index = index(toCell(u, width), toCell(v, height));
        visibleRadarCrossSection[index] += rcs;
        visibleRadarSpecularNumerator[index] += rcs
                * finiteFloat(Math.max(0.0, specularExponent));
        dataVersion++;
    }

    public void clearSample(int u, int v) {
        resetSample(index(u, v));
        dataVersion++;
    }

    private boolean acceptFrontSurfaceLayer(int index, float depth) {
        if (coverage[index] <= 0.0f) {
            return true;
        }
        float frontDepth = minDepth[index];
        if (depth > frontDepth + DEPTH_LAYER_EPSILON) {
            return false;
        }
        if (depth < frontDepth - DEPTH_LAYER_EPSILON) {
            resetSample(index);
        }
        return true;
    }

    private void resetSample(int index) {
        minDepth[index] = Float.POSITIVE_INFINITY;
        maxDepth[index] = Float.NEGATIVE_INFINITY;
        coverage[index] = 0.0f;
        surfaceArea[index] = 0.0f;
        temperatureAreaNumerator[index] = 0.0f;
        visibleMwirRadiance[index] = 0.0f;
        visibleLwirRadiance[index] = 0.0f;
        visibleMwirEmissiveArea[index] = 0.0f;
        visibleLwirEmissiveArea[index] = 0.0f;
        visibleRadarCrossSection[index] = 0.0f;
        visibleRadarSpecularNumerator[index] = 0.0f;
        materialIds[index] = null;
        dominantMaterialArea[index] = 0.0f;
    }

    public void clearRadar() {
        Arrays.fill(visibleRadarCrossSection, 0.0f);
        Arrays.fill(visibleRadarSpecularNumerator, 0.0f);
        dataVersion++;
    }

    public void fillUniformTemperature(double temperatureKelvin, float depth, boolean exposed) {
        for (int v = 0; v < height; v++) {
            for (int u = 0; u < width; u++) {
                addTemperatureSample(u, v, temperatureKelvin, depth, exposed);
            }
        }
    }

    public Texel texelAt(int u, int v) {
        return new Texel(
                thermalSignalAt(u, v),
                visibleThermalSignalAt(u, v),
                minDepthAt(u, v),
                maxDepthAt(u, v),
                visibleDepthAt(u, v),
                coverageAt(u, v)
        );
    }

    public float thermalSignalAt(int u, int v) {
        return visibleThermalSignalAt(u, v);
    }

    public float visibleThermalSignalAt(int u, int v) {
        int index = index(u, v);
        double referenceRadiance = InfraredThermalModel.relativeRadiance(
                InfraredThermalModel.REFERENCE_GROUND_KELVIN, IrBand.LWIR
        );
        return finiteFloat(visibleLwirRadiance[index]
                - referenceRadiance * visibleLwirEmissiveArea[index]);
    }

    public float minDepthAt(int u, int v) {
        int index = index(u, v);
        return coverage[index] > 0.0f ? minDepth[index] : 0.0f;
    }

    public float maxDepthAt(int u, int v) {
        int index = index(u, v);
        return coverage[index] > 0.0f ? maxDepth[index] : 0.0f;
    }

    public float weightedDepthAt(int u, int v) {
        return visibleDepthAt(u, v);
    }

    /** The front-surface depth. Temperature and signal values never affect this choice. */
    public float visibleDepthAt(int u, int v) {
        return minDepthAt(u, v);
    }

    public float coverageAt(int u, int v) {
        return coverage[index(u, v)];
    }

    public float visibleBandRadianceAt(int u, int v, IrBand band) {
        int index = index(u, v);
        return band == IrBand.MWIR ? visibleMwirRadiance[index] : visibleLwirRadiance[index];
    }

    public float visibleBandEmissiveAreaAt(int u, int v, IrBand band) {
        int index = index(u, v);
        return band == IrBand.MWIR
                ? visibleMwirEmissiveArea[index]
                : visibleLwirEmissiveArea[index];
    }

    /**
     * Front-layer radiance per mapped surface area. This preserves the nonlinear
     * temperature-to-radiance response instead of converting an averaged Kelvin value.
     */
    public float visibleBandRadianceDensityAt(int u, int v, IrBand band) {
        int index = index(u, v);
        float area = surfaceArea[index];
        return area > EPSILON ? visibleBandRadianceAt(u, v, band) / area : 0.0f;
    }

    public float visibleBandContrastAt(int u, int v, IrSensorProfile profile) {
        IrBand band = profile.band();
        double referenceRadiance = InfraredThermalModel.relativeRadiance(
                profile.groundTemperatureKelvin(), band
        );
        return finiteFloat(visibleBandRadianceAt(u, v, band)
                - referenceRadiance * visibleBandEmissiveAreaAt(u, v, band));
    }

    /**
     * Per-texel positive contrast grid plus its zeroth/first moments for one band and ground
     * temperature. Computed once per texture mutation and reused by every seeker query, so
     * frame engines never re-iterate the texture per query. Positive-only weights keep the
     * first moments stable (no signed denominator) and match the clamped contrast readout.
     */
    public FaceContrastGrid bandContrastGrid(IrSensorProfile profile) {
        IrBand band = profile.band();
        double groundTemp = profile.groundTemperatureKelvin();
        long version = dataVersion;
        FaceContrastGrid grid = contrastGrid;
        if (grid != null && version == contrastVersion
                && band == contrastBand && groundTemp == contrastGroundTemp) {
            return grid;
        }
        synchronized (bandContrastLock) {
            version = dataVersion;
            grid = contrastGrid;
            if (grid != null && version == contrastVersion
                    && band == contrastBand && groundTemp == contrastGroundTemp) {
                return grid;
            }
            FaceContrastGrid computed = computeBandContrastGrid(band, groundTemp);
            contrastGrid = computed;
            contrastBand = band;
            contrastGroundTemp = groundTemp;
            contrastVersion = version;
            return computed;
        }
    }

    private FaceContrastGrid computeBandContrastGrid(IrBand band, double groundTemp) {
        double reference = InfraredThermalModel.relativeRadiance(groundTemp, band);
        float[] contrast = new float[width * height];
        double total = 0.0;
        double momentU = 0.0;
        double momentV = 0.0;
        double momentDepth = 0.0;
        int minU = width;
        int minV = height;
        int maxU = -1;
        int maxV = -1;
        for (int v = 0; v < height; v++) {
            for (int u = 0; u < width; u++) {
                double texelContrast = visibleBandRadianceAt(u, v, band)
                        - reference * visibleBandEmissiveAreaAt(u, v, band);
                if (!(texelContrast > 0.0)) {
                    continue;
                }
                int index = v * width + u;
                contrast[index] = (float) texelContrast;
                total += texelContrast;
                momentU += texelContrast * ((u + 0.5) / width);
                momentV += texelContrast * ((v + 0.5) / height);
                momentDepth += texelContrast * visibleDepthAt(u, v);
                minU = Math.min(minU, u);
                minV = Math.min(minV, v);
                maxU = Math.max(maxU, u);
                maxV = Math.max(maxV, v);
            }
        }
        double activeMinU = maxU >= 0 ? minU / (double) width : 0.0;
        double activeMinV = maxV >= 0 ? minV / (double) height : 0.0;
        double activeMaxU = maxU >= 0 ? (maxU + 1.0) / width : 1.0;
        double activeMaxV = maxV >= 0 ? (maxV + 1.0) / height : 1.0;
        return new FaceContrastGrid(
                contrast, total, momentU, momentV, momentDepth,
                activeMinU, activeMinV, activeMaxU, activeMaxV
        );
    }

    /**
     * Positive contrast per texel plus its contrast-weighted moments (raw sums).
     * {@code minU/minV/maxU/maxV} bound the contrast-carrying texels as normalized
     * sub-quad edges, so projectors can footprint the actual hot region instead of
     * the whole bounding-box face.
     */
    public record FaceContrastGrid(
            float[] contrast,
            double totalContrast,
            double momentU,
            double momentV,
            double momentDepth,
            double minU,
            double minV,
            double maxU,
            double maxV
    ) {
    }

    /** Area-weighted physical temperature of the visible surface layer in this texel. */
    public double temperatureKelvinAt(int u, int v) {
        int index = index(u, v);
        return surfaceArea[index] > EPSILON
                ? temperatureAreaNumerator[index] / surfaceArea[index]
                : Double.NaN;
    }

    public float surfaceAreaAt(int u, int v) {
        return surfaceArea[index(u, v)];
    }

    public float radarCrossSectionAt(int u, int v) {
        return visibleRadarCrossSection[index(u, v)];
    }

    public String materialIdAt(int u, int v) {
        String id = materialIds[index(u, v)];
        return id == null ? SensorMaterialProfile.DEFAULT_ID : id;
    }

    public float totalBandRadiance(IrBand band) {
        float total = 0.0f;
        float[] values = band == IrBand.MWIR ? visibleMwirRadiance : visibleLwirRadiance;
        for (float value : values) {
            total += value;
        }
        return total;
    }

    public float totalBandEmissiveArea(IrBand band) {
        float total = 0.0f;
        float[] values = band == IrBand.MWIR
                ? visibleMwirEmissiveArea
                : visibleLwirEmissiveArea;
        for (float value : values) {
            total += value;
        }
        return total;
    }

    public float totalBandContrast(IrSensorProfile profile) {
        float total = 0.0f;
        for (int v = 0; v < height; v++) {
            for (int u = 0; u < width; u++) {
                total += visibleBandContrastAt(u, v, profile);
            }
        }
        return total;
    }

    public double totalRadarCrossSection() {
        return radarDerived().totalCrossSection();
    }

    public double radarSpecularExponent() {
        return radarDerived().specularExponent();
    }

    public RadarFootprint radarFootprint() {
        return radarDerived().footprint();
    }

    public String dominantMaterialId() {
        return radarDerived().dominantMaterialId();
    }

    private RadarDerived radarDerived() {
        long version = dataVersion;
        RadarDerived cached = radarDerived;
        if (cached != null && cached.dataVersion() == version) {
            return cached;
        }
        synchronized (radarDerivedLock) {
            version = dataVersion;
            cached = radarDerived;
            if (cached != null && cached.dataVersion() == version) {
                return cached;
            }
            RadarDerived computed = computeRadarDerived(version);
            radarDerived = computed;
            return computed;
        }
    }

    private RadarDerived computeRadarDerived(long version) {
        double total = 0.0;
        double specularNumerator = 0.0;
        double weightedU = 0.0;
        double weightedV = 0.0;
        double weightedDepth = 0.0;
        int minU = width;
        int minV = height;
        int maxU = -1;
        int maxV = -1;
        java.util.HashMap<String, Double> materialWeights = null;
        for (int v = 0; v < height; v++) {
            for (int u = 0; u < width; u++) {
                int index = index(u, v);
                double weight = visibleRadarCrossSection[index];
                specularNumerator += visibleRadarSpecularNumerator[index];
                if (weight > 0.0) {
                    total += weight;
                    weightedU += ((u + 0.5) / width) * weight;
                    weightedV += ((v + 0.5) / height) * weight;
                    weightedDepth += (coverage[index] > 0.0f ? minDepth[index] : 0.0f) * weight;
                    minU = Math.min(minU, u);
                    minV = Math.min(minV, v);
                    maxU = Math.max(maxU, u);
                    maxV = Math.max(maxV, v);
                }
                String materialId = materialIds[index];
                if (materialId != null && surfaceArea[index] > 0.0f) {
                    if (materialWeights == null) {
                        materialWeights = new java.util.HashMap<>();
                    }
                    materialWeights.merge(
                            materialId, (double) surfaceArea[index], Double::sum
                    );
                }
            }
        }

        RadarFootprint footprint = total <= EPSILON
                ? RadarFootprint.EMPTY
                : new RadarFootprint(
                        total,
                        weightedU / total,
                        weightedV / total,
                        weightedDepth / total,
                        minU / (double) width,
                        minV / (double) height,
                        (maxU + 1.0) / width,
                        (maxV + 1.0) / height
                );
        String dominantMaterialId = SensorMaterialProfile.DEFAULT_ID;
        double dominantMaterialWeight = Double.NEGATIVE_INFINITY;
        if (materialWeights != null) {
            for (java.util.Map.Entry<String, Double> entry : materialWeights.entrySet()) {
                int weightComparison = Double.compare(entry.getValue(), dominantMaterialWeight);
                if (weightComparison > 0
                        || (weightComparison == 0
                        && entry.getKey().compareTo(dominantMaterialId) > 0)) {
                    dominantMaterialId = entry.getKey();
                    dominantMaterialWeight = entry.getValue();
                }
            }
        }
        return new RadarDerived(
                version,
                total,
                total > EPSILON ? specularNumerator / total : 1.0,
                footprint,
                dominantMaterialId
        );
    }

    public float totalThermalSignal() {
        float total = 0.0f;
        for (int v = 0; v < height; v++) {
            for (int u = 0; u < width; u++) {
                total += thermalSignalAt(u, v);
            }
        }
        return total;
    }

    public float peakThermalSignal() {
        float peak = 0.0f;
        for (int v = 0; v < height; v++) {
            for (int u = 0; u < width; u++) {
                peak = Math.max(peak, thermalSignalAt(u, v));
            }
        }
        return peak;
    }

    public FaceSignalTexture copy() {
        return new FaceSignalTexture(
                width,
                height,
                Arrays.copyOf(minDepth, minDepth.length),
                Arrays.copyOf(maxDepth, maxDepth.length),
                Arrays.copyOf(coverage, coverage.length),
                Arrays.copyOf(surfaceArea, surfaceArea.length),
                Arrays.copyOf(temperatureAreaNumerator, temperatureAreaNumerator.length),
                Arrays.copyOf(visibleMwirRadiance, visibleMwirRadiance.length),
                Arrays.copyOf(visibleLwirRadiance, visibleLwirRadiance.length),
                Arrays.copyOf(visibleMwirEmissiveArea, visibleMwirEmissiveArea.length),
                Arrays.copyOf(visibleLwirEmissiveArea, visibleLwirEmissiveArea.length),
                Arrays.copyOf(visibleRadarCrossSection, visibleRadarCrossSection.length),
                Arrays.copyOf(visibleRadarSpecularNumerator, visibleRadarSpecularNumerator.length),
                Arrays.copyOf(materialIds, materialIds.length),
                Arrays.copyOf(dominantMaterialArea, dominantMaterialArea.length)
        );
    }

    public boolean contentEquals(FaceSignalTexture other) {
        return this == other || other != null
                && width == other.width
                && height == other.height
                && Arrays.equals(minDepth, other.minDepth)
                && Arrays.equals(maxDepth, other.maxDepth)
                && Arrays.equals(coverage, other.coverage)
                && Arrays.equals(surfaceArea, other.surfaceArea)
                && Arrays.equals(temperatureAreaNumerator, other.temperatureAreaNumerator)
                && Arrays.equals(visibleMwirRadiance, other.visibleMwirRadiance)
                && Arrays.equals(visibleLwirRadiance, other.visibleLwirRadiance)
                && Arrays.equals(visibleMwirEmissiveArea, other.visibleMwirEmissiveArea)
                && Arrays.equals(visibleLwirEmissiveArea, other.visibleLwirEmissiveArea)
                && Arrays.equals(visibleRadarCrossSection, other.visibleRadarCrossSection)
                && Arrays.equals(visibleRadarSpecularNumerator, other.visibleRadarSpecularNumerator)
                && Arrays.equals(materialIds, other.materialIds)
                && Arrays.equals(dominantMaterialArea, other.dominantMaterialArea);
    }

    private int index(int u, int v) {
        if (u < 0 || u >= width || v < 0 || v >= height) {
            throw new IndexOutOfBoundsException("texel out of bounds: " + u + ", " + v);
        }
        return v * width + u;
    }

    private static int toCell(double value, int cells) {
        double clamped = Math.max(0.0, Math.min(0.999999, value));
        return (int) Math.floor(clamped * cells);
    }

    private static float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private static float finiteFloat(double value) {
        if (!Double.isFinite(value) || value <= 0.0) {
            return 0.0f;
        }
        return (float) Math.min(Float.MAX_VALUE, value);
    }

    public record RadarFootprint(
            double crossSection,
            double centroidU,
            double centroidV,
            double centroidDepth,
            double minU,
            double minV,
            double maxU,
            double maxV
    ) {
        private static final RadarFootprint EMPTY = new RadarFootprint(
                0.0, 0.5, 0.5, 0.0, 0.0, 0.0, 1.0, 1.0
        );

        public double mapU(double value) {
            return minU + Math.max(0.0, Math.min(1.0, value)) * (maxU - minU);
        }

        public double mapV(double value) {
            return minV + Math.max(0.0, Math.min(1.0, value)) * (maxV - minV);
        }
    }

    private record RadarDerived(
            long dataVersion,
            double totalCrossSection,
            double specularExponent,
            RadarFootprint footprint,
            String dominantMaterialId
    ) {
    }

    public record Texel(
            float thermalSignal,
            float visibleThermalSignal,
            float minDepth,
            float maxDepth,
            float weightedDepth,
            float coverage
    ) {
    }
}
