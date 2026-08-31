package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * One RWR alert event for a marked receiver block. Unlike {@link RadarRwrWarning}, which is the
 * displayable threat list entry, an alert also records which receiver was illuminated, how the
 * emission was classified and the measured power/band that produced the decision. Rejected
 * evaluations are reported too, so a platform can tell "not illuminated" apart from "illuminated
 * but filtered as friendly or out of band".
 */
public record RadarRwrAlert(
        String receiverId,
        String hostEntityId,
        String radarId,
        Verdict verdict,
        RadarRwrWarning warning,
        double receivedPower,
        double wavelength,
        TargetFaction emitterFaction,
        boolean beamIlluminated,
        long timestampNanos
) {
    /** Why an emission did or did not raise an alert on this receiver. */
    public enum Verdict {
        /** Emission hit the receiver, passed IFF, power and band: a warning was raised. */
        ALERTED,
        /** Beam geometry never covered the receiver. */
        NOT_ILLUMINATED,
        /** Line of sight to the emitter is blocked by terrain or another body. */
        OCCLUDED,
        /** Emitter belongs to the receiver's own side. */
        FRIENDLY_EMITTER,
        /** Received power stayed below the antenna sensitivity. */
        BELOW_SENSITIVITY,
        /** Emitter wavelength falls outside the antenna band. */
        OUT_OF_BAND
    }

    public RadarRwrAlert {
        Objects.requireNonNull(receiverId, "receiverId");
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(verdict, "verdict");
        hostEntityId = hostEntityId == null || hostEntityId.isBlank() ? null : hostEntityId;
        receivedPower = Double.isFinite(receivedPower) ? Math.max(0.0, receivedPower) : 0.0;
        wavelength = Double.isFinite(wavelength) ? Math.max(0.0, wavelength) : 0.0;
        emitterFaction = emitterFaction == null ? TargetFaction.UNKNOWN : emitterFaction;
        timestampNanos = Math.max(0L, timestampNanos);
        if (verdict != Verdict.ALERTED) {
            warning = null;
        }
    }

    public boolean alerted() {
        return verdict == Verdict.ALERTED && warning != null;
    }
}
