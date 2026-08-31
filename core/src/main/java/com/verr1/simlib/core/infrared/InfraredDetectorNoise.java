package com.verr1.simlib.core.infrared;

/** Deterministic per-scan detector noise applied after the physical thermal image is formed. */
public final class InfraredDetectorNoise {
    private InfraredDetectorNoise() {
    }

    public static double sample(IrSeekerFrameQuery query, long sensorNoiseSeed, int pixelIndex) {
        double amplitude = query.sensorProfile().detectorNoise();
        if (amplitude <= 0.0) {
            return 0.0;
        }
        long baseSeed = mix64(
                Integer.toUnsignedLong(query.seekerId().hashCode())
                        ^ query.noiseEpoch()
                        ^ sensorNoiseSeed
        );
        long seed = mix64(baseSeed ^ Integer.toUnsignedLong(pixelIndex));
        double unit = (seed >>> 11) * 0x1.0p-53;
        return (unit * 2.0 - 1.0) * amplitude;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }
}
