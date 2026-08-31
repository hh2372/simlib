package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * A {@link RadarRwrReceiverMarker} resolved into absolute world coordinates for one query.
 * The LOD world produces this by applying the host body's current pose, so the RWR chain never
 * has to know how a platform stores its blocks.
 */
public record RadarRwrReceiver(
        String receiverId,
        String hostEntityId,
        Vec3d worldPosition,
        Vec3d forward,
        Vec3d up,
        double sensitivityPower,
        double minimumWavelength,
        double maximumWavelength,
        TargetFaction ownFaction
) {
    public RadarRwrReceiver {
        Objects.requireNonNull(receiverId, "receiverId");
        Objects.requireNonNull(worldPosition, "worldPosition");
        forward = forward == null ? new Vec3d(0.0, 0.0, 1.0) : forward;
        up = up == null ? new Vec3d(0.0, 1.0, 0.0) : up;
        sensitivityPower = Double.isFinite(sensitivityPower) && sensitivityPower > 0.0
                ? sensitivityPower : RadarRwrReceiverMarker.DEFAULT_SENSITIVITY_POWER;
        minimumWavelength = Double.isFinite(minimumWavelength) && minimumWavelength > 0.0
                ? minimumWavelength : RadarRwrReceiverMarker.DEFAULT_MIN_WAVELENGTH;
        maximumWavelength = Double.isFinite(maximumWavelength) && maximumWavelength > 0.0
                ? maximumWavelength : RadarRwrReceiverMarker.DEFAULT_MAX_WAVELENGTH;
        ownFaction = ownFaction == null ? TargetFaction.UNKNOWN : ownFaction;
    }

    public boolean coversWavelength(double wavelength) {
        return Double.isFinite(wavelength)
                && wavelength >= minimumWavelength
                && wavelength <= maximumWavelength;
    }
}
