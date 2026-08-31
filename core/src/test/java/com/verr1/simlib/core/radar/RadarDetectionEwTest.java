package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorLatencyTracker;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarDetectionEwTest {
    @Test
    void cfarThresholdRisesNearClutterAndPrfResolvesAlias() {
        RadarSensorProfile cfar = new RadarSensorProfile(
                "cfar-test", true, 10_000_000.0, 0.0, 0.0,
                2.0, 1.0, 20.0, 0.18,
                160, 0, 64
        ).withCfar(true, 8, 2, 1.5);
        RadarQuery query = query(cfar);
        RadarDetection clutter = new RadarDetection(
                "clutter-cell", "ground", RadarDetectionKind.CLUTTER,
                100, 0, 1_500.0, 0.0,
                1.0e-9, 100.0, 1.0, 0.0, 0.0, 0.0
        );

        double clean = RadarQueryEngine.cfarThreshold(
                query, List.of(), 103, 0.0, 1.0e-12
        );
        double cluttered = RadarQueryEngine.cfarThreshold(
                query, List.of(clutter), 103, 0.0, 1.0e-12
        );

        assertEquals(0.0, clean, 1.0e-12);
        assertTrue(cluttered > 0.0);
        assertEquals(
                30_000.0,
                RadarQueryEngine.resolveRangeAmbiguity(6_000.0, 8_000.0, 30_000.0),
                1.0e-9
        );
    }

    @Test
    void hprfWrapsDopplerAndJammerDragsRangeGate() {
        LodWorld world = new LodWorld("ew-world", 4.0, () -> {});
        putTarget(world, "fast-target", new Vec3d(0.0, 0.0, 1_000.0), new Vec3d(0.0, 0.0, -250.0));
        world.putRadarJammerSource(new RadarJammerSource(
                "jammer-1",
                new Vec3d(0.0, 0.0, 1_100.0),
                Vec3d.ZERO,
                1.0e10,
                50.0,
                15.0,
                2.0,
                true,
                1L
        ));

        RadarSensorProfile profile = new RadarSensorProfile(
                "ew-processing", true, 10_000_000.0, 0.0, 0.0,
                2.0, 0.0, 0.0, 1.0,
                128, 0, 0
        ).withPulseMode(RadarPulseMode.HPRF).withJammingResistance(0.2);
        RadarQueryResult result = world.queryRadar(query(profile));
        RadarEcho echo = result.echoes().get(0);
        assertTrue(echo.jammed());
        assertTrue(echo.jammingPower() > 0.0);
        assertTrue(echo.rangeGatePullMeters() > 0.0);
        RadarDetection detection = result.detections().stream()
                .filter(candidate -> candidate.kind() == RadarDetectionKind.DIRECT)
                .findFirst()
                .orElseThrow();
        int maxDopplerBins = (int) Math.floor(
                RadarPulseMode.HPRF.maxUnambiguousVelocityMetersPerSecond() / 2.0
        );
        assertTrue(detection.dopplerBin() >= 0);
        assertTrue(detection.dopplerBin() < maxDopplerBins);
        assertTrue(detection.jammingPower() > 0.0);
    }

    @Test
    void latencyCompensationPredictsDeliveredTargetState() {
        RadarTargetMemory memory = new RadarTargetMemory();
        memory.observe(
                "latency-radar",
                new RadarTargetState(
                        "latency-ship",
                        new Vec3d(1_000.0, 0.0, 500.0),
                        new Vec3d(20.0, 0.0, 0.0),
                        10.0, 400.0, false
                ),
                1_000_000_000L
        );
        SensorLatencyTracker tracker = new SensorLatencyTracker();
        tracker.observe("latency-radar", 100_000_000L);
        RadarLatencyCompensation compensation =
                new RadarLatencyCompensation(tracker, memory);

        var predicted = compensation.predictAtDelivery(
                "latency-radar", "latency-ship", 1_100_000_000L
        ).orElseThrow();

        assertEquals(1_002.0, predicted.position().x(), 1.0e-9);
    }

    private static RadarQuery query(RadarSensorProfile profile) {
        return new RadarQuery(
                "ew-radar",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                Math.toRadians(20.0),
                5_000.0,
                100_000_000.0,
                1.0,
                1.0,
                0.03,
                1.0e-12,
                0.0,
                RadarWaveform.FMCW,
                8,
                128,
                2,
                null,
                0.5,
                profile,
                0L,
                Math.toRadians(4.0),
                Math.toRadians(4.0)
        );
    }

    private static void putTarget(
            LodWorld world,
            String id,
            Vec3d position,
            Vec3d velocity
    ) {
        world.putPhysicalEntity(new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-2.0, -2.0, -2.0),
                        new Vec3d(2.0, 2.0, 2.0)
                ),
                BodyTransformSnapshot.fromRotationMatrix(
                        position,
                        com.verr1.simlib.core.math.Matrix3d.IDENTITY,
                        velocity,
                        Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature(id, RadarSignature.uniform(120.0));
    }
}
