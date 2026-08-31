package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * One RWR antenna the platform layer marked on a body. A platform tags a specific block or air
 * cell (for example an antenna block on a Valkyrien Skies ship); the marker is stored in the LOD
 * world in body-local coordinates so the antenna keeps following the hull as it moves and
 * rotates, and the world resolves it to an absolute position at query time.
 *
 * <p>{@code hostEntityId} is the physical entity the marker rides on. When it is {@code null} the
 * marker is world-anchored and {@code localPosition} is already an absolute position, which lets
 * a platform mark a static installation without registering a body.</p>
 *
 * <p>The marker carries only neutral facts. Deciding whether an emission actually warns this
 * antenna (IFF, received power, band) stays in {@link RadarRwrSensor}.</p>
 */
public record RadarRwrReceiverMarker(
        String receiverId,
        String hostEntityId,
        Vec3d localPosition,
        Vec3d localForward,
        Vec3d localUp,
        double sensitivityPower,
        double minimumWavelength,
        double maximumWavelength,
        TargetFaction ownFaction,
        boolean active,
        long version
) {
    /** Received power an antenna must see before it reports anything at all. */
    public static final double DEFAULT_SENSITIVITY_POWER = 1.0e-9;

    /** Default band edges accept every wavelength the radar models today. */
    public static final double DEFAULT_MIN_WAVELENGTH = 1.0e-4;
    public static final double DEFAULT_MAX_WAVELENGTH = 10.0;

    public RadarRwrReceiverMarker {
        Objects.requireNonNull(receiverId, "receiverId");
        if (receiverId.isBlank()) {
            throw new IllegalArgumentException("receiverId must not be blank");
        }
        hostEntityId = hostEntityId == null || hostEntityId.isBlank() ? null : hostEntityId;
        Objects.requireNonNull(localPosition, "localPosition");
        localForward = normalizedOr(localForward, new Vec3d(0.0, 0.0, 1.0));
        localUp = normalizedOr(localUp, new Vec3d(0.0, 1.0, 0.0));
        sensitivityPower = Double.isFinite(sensitivityPower) && sensitivityPower > 0.0
                ? sensitivityPower : DEFAULT_SENSITIVITY_POWER;
        minimumWavelength = Double.isFinite(minimumWavelength) && minimumWavelength > 0.0
                ? minimumWavelength : DEFAULT_MIN_WAVELENGTH;
        maximumWavelength = Double.isFinite(maximumWavelength) && maximumWavelength > 0.0
                ? maximumWavelength : DEFAULT_MAX_WAVELENGTH;
        if (maximumWavelength < minimumWavelength) {
            double swap = maximumWavelength;
            maximumWavelength = minimumWavelength;
            minimumWavelength = swap;
        }
        ownFaction = ownFaction == null ? TargetFaction.UNKNOWN : ownFaction;
    }

    /** Marker on a body block cell, using the platform's own faction and default band. */
    public static RadarRwrReceiverMarker onBody(
            String receiverId,
            String hostEntityId,
            Vec3d localPosition,
            TargetFaction ownFaction,
            long version
    ) {
        return new RadarRwrReceiverMarker(
                receiverId, hostEntityId, localPosition,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                DEFAULT_SENSITIVITY_POWER, DEFAULT_MIN_WAVELENGTH, DEFAULT_MAX_WAVELENGTH,
                ownFaction, true, version
        );
    }

    /** Marker at an absolute world position with no host body. */
    public static RadarRwrReceiverMarker atWorldPosition(
            String receiverId,
            Vec3d worldPosition,
            TargetFaction ownFaction,
            long version
    ) {
        return new RadarRwrReceiverMarker(
                receiverId, null, worldPosition,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                DEFAULT_SENSITIVITY_POWER, DEFAULT_MIN_WAVELENGTH, DEFAULT_MAX_WAVELENGTH,
                ownFaction, true, version
        );
    }

    public boolean worldAnchored() {
        return hostEntityId == null;
    }

    /** True when the emitter wavelength falls inside this antenna's band. */
    public boolean coversWavelength(double wavelength) {
        return Double.isFinite(wavelength)
                && wavelength >= minimumWavelength
                && wavelength <= maximumWavelength;
    }

    public RadarRwrReceiverMarker withActive(boolean value) {
        return new RadarRwrReceiverMarker(
                receiverId, hostEntityId, localPosition, localForward, localUp,
                sensitivityPower, minimumWavelength, maximumWavelength,
                ownFaction, value, version
        );
    }

    public RadarRwrReceiverMarker withBand(double minWavelength, double maxWavelength) {
        return new RadarRwrReceiverMarker(
                receiverId, hostEntityId, localPosition, localForward, localUp,
                sensitivityPower, minWavelength, maxWavelength,
                ownFaction, active, version
        );
    }

    public RadarRwrReceiverMarker withSensitivityPower(double power) {
        return new RadarRwrReceiverMarker(
                receiverId, hostEntityId, localPosition, localForward, localUp,
                power, minimumWavelength, maximumWavelength,
                ownFaction, active, version
        );
    }

    private static Vec3d normalizedOr(Vec3d value, Vec3d fallback) {
        if (value == null) {
            return fallback;
        }
        double length = Math.sqrt(
                value.x() * value.x() + value.y() * value.y() + value.z() * value.z()
        );
        if (!Double.isFinite(length) || length <= 1.0e-9) {
            return fallback;
        }
        return new Vec3d(value.x() / length, value.y() / length, value.z() / length);
    }
}
