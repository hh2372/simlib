package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/**
 * IR seeker output derived purely from the sensor dot matrices: no target id and no
 * target position. Detection runs on the contrast matrix
 * {@code radiance - background}, so uniform scene radiance and detector noise cancel,
 * while the returned {@code peakRadiance} still carries the absolute radiance peak for
 * diagnostics and display. The direction is the excess-weighted centroid of the accepted
 * hot component, so occluding terrain participates in guidance by design.
 */
public record IrSeekerOutput(
        boolean hasTarget,
        Vec3d targetDirection,
        double signalStrength,
        double peakRadiance,
        double centroidPixelX,
        double centroidPixelY,
        String status
) {
    public IrSeekerOutput {
        signalStrength = Double.isFinite(signalStrength)
                ? Math.max(0.0, Math.min(1.0, signalStrength)) : 0.0;
        peakRadiance = Double.isFinite(peakRadiance) ? Math.max(0.0, peakRadiance) : 0.0;
        status = status == null ? "" : status;
    }

    public static IrSeekerOutput none(double peakRadiance, String status) {
        return new IrSeekerOutput(false, null, 0.0, peakRadiance, -1.0, -1.0, status);
    }
}
