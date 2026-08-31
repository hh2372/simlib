package com.verr1.simlib.core.radar;

import java.util.List;

/**
 * Beam-steering pattern for continuous-illumination fire-control and seeker radars. The
 * pattern is independent of search-radar scanning: it is a high-rate narrow sub-beam pattern
 * around the predicted line of sight, and can later be replaced by phased-array steering.
 */
final class TrackIlluminationPattern {
    private static final double HALF_WIDTH_FACTOR = 0.35;

    private TrackIlluminationPattern() {
    }

    static List<BeamOffset> conical4(GameplayRadarProfile profile) {
        double half = Math.max(1.0e-9, profile.trackBeamHalfAngleRadians() * HALF_WIDTH_FACTOR);
        return List.of(
                new BeamOffset(-half, 0.0, 1.0),
                new BeamOffset(half, 0.0, 1.0),
                new BeamOffset(0.0, -half, 1.0),
                new BeamOffset(0.0, half, 1.0)
        );
    }

    record BeamOffset(
            double azimuthRadians,
            double elevationRadians,
            double weight
    ) {
        BeamOffset {
            azimuthRadians = Double.isFinite(azimuthRadians) ? azimuthRadians : 0.0;
            elevationRadians = Double.isFinite(elevationRadians) ? elevationRadians : 0.0;
            weight = Double.isFinite(weight) && weight > 0.0 ? weight : 1.0;
        }
    }
}
