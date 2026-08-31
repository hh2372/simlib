package com.verr1.simlib.core.radar;

/**
 * Legacy static IFF entry kept for source compatibility. New code should consume the
 * per-world {@link IffPolicy} (see {@code LodWorld.iffPolicy()}); these methods delegate to
 * the default {@link FactionIffPolicy}.
 */
public final class RadarIff {
    private RadarIff() {
    }

    public static boolean isLockable(RadarTargetState target) {
        return FactionIffPolicy.INSTANCE.isLockable(target);
    }

}
