package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.infrared.InfraredSeeker;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InfraredSeekerTest {
    @Test
    void clampsResolutionToScreenLimits() {
        assertEquals(4, InfraredSeeker.clampResolution(1));
        assertEquals(16, InfraredSeeker.clampResolution(16));
        assertEquals(1024, InfraredSeeker.clampResolution(4096));
        assertEquals(4, new InfraredSeeker("s", 2, null).resolution());
        assertEquals(1000, new InfraredSeeker("s", 1000, null).resolution());
    }

    @Test
    void fullSamplingRayBudgetIsOneRayPerPixelCappedAt1024Square() {
        assertEquals(16, InfraredSeeker.fullSamplingRayBudget(4));
        assertEquals(256, InfraredSeeker.fullSamplingRayBudget(16));
        assertEquals(300 * 300, InfraredSeeker.fullSamplingRayBudget(300));
        assertEquals(512 * 512, InfraredSeeker.fullSamplingRayBudget(512));
        assertEquals(1024 * 1024, InfraredSeeker.fullSamplingRayBudget(1024));
        assertEquals(1024 * 1024, InfraredSeeker.fullSamplingRayBudget(4096));
    }

    @Test
    void queryCarriesSquareScreenAndFullSamplingBudget() {
        InfraredSeeker seeker = new InfraredSeeker("n-seeker", 64, IrSensorProfile.gameplayBalancedLwir());

        IrSeekerFrameQuery query = seeker.query(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                4800.0,
                8,
                16,
                "source",
                0.5,
                7L
        );

        assertEquals("n-seeker", query.seekerId());
        assertEquals(64, query.width());
        assertEquals(64, query.height());
        assertEquals(64 * 64, query.maxOcclusionRays());
        assertEquals(7L, query.noiseEpoch());
    }

    @Test
    void querySupports1024By1024FullSampling() {
        InfraredSeeker seeker = new InfraredSeeker(
                "max-n-seeker", 4096, IrSensorProfile.gameplayBalancedLwir()
        );

        IrSeekerFrameQuery query = seeker.query(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                4800.0,
                8,
                16,
                "source",
                0.5,
                7L
        );

        assertEquals(1024, query.width());
        assertEquals(1024, query.height());
        assertEquals(1024 * 1024, query.maxOcclusionRays());
        assertEquals(IrSensorProfile.gameplayBalancedLwir(), query.sensorProfile());
    }
}
