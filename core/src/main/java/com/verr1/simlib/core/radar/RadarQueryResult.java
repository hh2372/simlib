package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.sensor.SensorMeasurementQuality;
import java.util.List;
import java.util.Objects;

public record RadarQueryResult(
        String radarId,
        List<RadarEcho> echoes,
        int candidateCount,
        int targetsEvaluated,
        int occlusionRaysUsed,
        int visibilityCacheHits,
        long worldVersion,
        long terrainVersion,
        long dynamicVersion,
        long radarVersion,
        List<RadarDetection> detections,
        SensorMeasurementQuality quality,
        List<BeamRangeSample> beamRangeProfile
) {
    public RadarQueryResult(
            String radarId,
            List<RadarEcho> echoes,
            int candidateCount,
            int targetsEvaluated,
            int occlusionRaysUsed,
            int visibilityCacheHits,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion,
            long radarVersion
    ) {
        this(
                radarId, echoes, candidateCount, targetsEvaluated,
                occlusionRaysUsed, visibilityCacheHits,
                worldVersion, terrainVersion, dynamicVersion, radarVersion,
                List.of(),
                SensorMeasurementQuality.legacy(occlusionRaysUsed),
                List.of()
        );
    }

    public RadarQueryResult(
            String radarId,
            List<RadarEcho> echoes,
            int candidateCount,
            int targetsEvaluated,
            int occlusionRaysUsed,
            int visibilityCacheHits,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion,
            long radarVersion,
            SensorMeasurementQuality quality
    ) {
        this(
                radarId, echoes, candidateCount, targetsEvaluated,
                occlusionRaysUsed, visibilityCacheHits,
                worldVersion, terrainVersion, dynamicVersion, radarVersion,
                List.of(), quality, List.of()
        );
    }

    public RadarQueryResult(
            String radarId,
            List<RadarEcho> echoes,
            int candidateCount,
            int targetsEvaluated,
            int occlusionRaysUsed,
            int visibilityCacheHits,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion,
            long radarVersion,
            List<RadarDetection> detections,
            SensorMeasurementQuality quality
    ) {
        this(
                radarId, echoes, candidateCount, targetsEvaluated,
                occlusionRaysUsed, visibilityCacheHits,
                worldVersion, terrainVersion, dynamicVersion, radarVersion,
                detections, quality, List.of()
        );
    }

    public RadarQueryResult {
        Objects.requireNonNull(radarId, "radarId");
        echoes = List.copyOf(Objects.requireNonNull(echoes, "echoes"));
        detections = List.copyOf(Objects.requireNonNull(detections, "detections"));
        beamRangeProfile = List.copyOf(Objects.requireNonNull(beamRangeProfile, "beamRangeProfile"));
        candidateCount = Math.max(0, candidateCount);
        targetsEvaluated = Math.max(0, targetsEvaluated);
        occlusionRaysUsed = Math.max(0, occlusionRaysUsed);
        visibilityCacheHits = Math.max(0, visibilityCacheHits);
        quality = quality == null ? SensorMeasurementQuality.legacy(occlusionRaysUsed) : quality;
    }

    /**
     * One illuminated range cell of the current beam footprint. Each sample is the first-hit
     * return along one sub-beam/elevation ray: the occluder itself becomes the echo source, so
     * a masking ridge appears as a return at its own range instead of blanking the scan.
     */
    public record BeamRangeSample(
            double azimuthRadians,
            double elevationRadians,
            double rangeMeters,
            int rangeBin,
            double receivedPower,
            OccluderType occluderType,
            String occluderId,
            double grazingCosine
    ) {
        public BeamRangeSample {
            azimuthRadians = finiteOrZero(azimuthRadians);
            elevationRadians = finiteOrZero(elevationRadians);
            rangeMeters = finiteNonNegative(rangeMeters);
            rangeBin = Math.max(0, rangeBin);
            receivedPower = finiteNonNegative(receivedPower);
            grazingCosine = finiteNonNegative(grazingCosine);
        }

        private static double finiteNonNegative(double value) {
            return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
        }

        private static double finiteOrZero(double value) {
            return Double.isFinite(value) ? value : 0.0;
        }
    }
}
