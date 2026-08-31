package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationHit;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.radar.RadarEcho;
import com.verr1.simlib.core.radar.RadarDetection;
import com.verr1.simlib.core.radar.RadarDetectionKind;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarReferenceFrame;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarScanRequest;
import com.verr1.simlib.core.radar.RadarScanResult;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarQueryTest {
    private static final BodyBounds TARGET_BOUNDS = new BodyBounds(
            new Vec3d(-2.0, -2.0, -2.0),
            new Vec3d(2.0, 2.0, 2.0)
    );

    @Test
    void detectsPhysicalEntityWithoutThermalSignal() {
        LodWorld world = new LodWorld("radar", 4.0, () -> {});
        world.putPhysicalEntity(body("cold-target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO));
        world.putRadarSignature("cold-target", RadarSignature.uniform(10.0));

        RadarQueryResult result = world.queryRadar(query(RadarWaveform.FMCW));

        assertEquals(1, result.echoes().size());
        RadarEcho echo = result.echoes().get(0);
        assertEquals("cold-target", echo.targetId());
        assertEquals(98.0, echo.geometricRange(), 1.0e-6);
        assertEquals(98.0, echo.measuredRange(), 1.0e-6);
        assertTrue(echo.receivedPower() > 0.0);
        assertTrue(echo.visibleFraction() > 0.9);
        assertTrue(result.occlusionRaysUsed() <= query(RadarWaveform.FMCW).maxOcclusionRays());
    }

    @Test
    void reportsContinuousEntityBearingAndElevation() {
        LodWorld world = new LodWorld("radar-angle", 4.0, () -> {});
        double azimuth = Math.toRadians(10.0);
        double elevation = Math.toRadians(5.0);
        double z = 100.0;
        double x = Math.tan(azimuth) * z;
        double y = Math.tan(elevation) * Math.sqrt(x * x + z * z);
        world.putPhysicalEntity(body(
                "angled-target", TARGET_BOUNDS, new Vec3d(x, y, z), Vec3d.ZERO
        ));
        world.putRadarSignature("angled-target", RadarSignature.uniform(10.0));

        RadarQueryResult result = world.queryRadar(
                query(RadarWaveform.FMCW).withSensorProfile(RadarSensorProfile.gameplayBalanced(), 0L)
        );
        RadarEcho echo = result.echoes().get(0);
        RadarDetection detection = result.detections().stream()
                .filter(item -> item.kind() == RadarDetectionKind.DIRECT)
                .findFirst()
                .orElseThrow();

        double angularRadius = Math.asin(TARGET_BOUNDS.sizeX() * 0.5 / 100.0);
        assertEquals(echo.signedAzimuthRadians(), detection.signedAzimuthRadians(), 1.0e-4);
        assertEquals(echo.signedElevationRadians(), detection.signedElevationRadians(), 1.0e-4);
        assertTrue(Math.abs(echo.signedAzimuthRadians() - azimuth) < angularRadius);
        assertTrue(Math.abs(echo.signedElevationRadians() - elevation) < angularRadius);
    }

    @Test
    void blockerRemovesMonostaticEcho() {
        LodWorld world = new LodWorld("radar", 4.0, () -> {});
        world.putPhysicalEntity(body("target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO));
        world.putPhysicalEntity(body(
                "blocker",
                new BodyBounds(new Vec3d(-10.0, -10.0, -1.0), new Vec3d(10.0, 10.0, 1.0)),
                new Vec3d(0.0, 0.0, 50.0),
                Vec3d.ZERO
        ));
        world.putRadarSignature("target", RadarSignature.uniform(10.0));

        RadarQueryResult result = world.queryRadar(query(RadarWaveform.FMCW));

        assertTrue(result.echoes().isEmpty());
    }

    @Test
    void radarVisibilityAimsAtTheDepthMappedBlockSurfaceInsteadOfTheBoxShell() {
        LodWorld world = new LodWorld("radar-surface-depth", 4.0, () -> {});
        BodyBounds mappedBounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0),
                new Vec3d(4.0, 4.0, 4.0)
        );
        world.applyPhysicalEntitySurfacePatch(
                new PhysicalEntitySurfacePatchInput(
                        "mapped-target", mappedBounds,
                        List.of(new ExposedGridFace(
                                1, 0, 0, SensorFace.EAST, 300.0, 0.0f, true,
                                SensorMaterialProfile.METAL_ID
                        )),
                        List.of(), 4
                ),
                new PhysicalEntityPoseInput(
                        "mapped-target", mappedBounds.center(), Matrix3d.IDENTITY
                )
        );
        RadarQuery sideQuery = new RadarQuery(
                "depth-radar",
                new Vec3d(10.0, 0.5, 0.5),
                new Vec3d(-1.0, 0.0, 0.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                Math.toRadians(30.0),
                100.0,
                100_000_000.0,
                1.0,
                1.0,
                0.03,
                1.0e-12,
                0.0,
                RadarWaveform.FMCW,
                8,
                128,
                3,
                "radar-platform",
                0.5
        );

        RadarQueryResult clear = world.queryRadar(sideQuery);
        assertEquals(1, clear.echoes().size());
        assertEquals(8.0, clear.echoes().get(0).geometricRange(), 1.0e-6);

        world.putPhysicalEntity(body(
                "between-shell-and-surface",
                new BodyBounds(
                        new Vec3d(-0.05, -4.0, -4.0),
                        new Vec3d(0.05, 4.0, 4.0)
                ),
                new Vec3d(3.0, 0.5, 0.5),
                Vec3d.ZERO
        ));

        PropagationHit directSurfaceRay = world.tracePropagation(new PropagationRay(
                "depth-check",
                sideQuery.origin(),
                new Vec3d(2.0, 0.5, 0.5),
                PropagationFilter.ignoring(
                        sideQuery.sourceEntityId(), "mapped-target", sideQuery.opaqueThreshold()
                )
        ));
        assertEquals("between-shell-and-surface", directSurfaceRay.occluderId());
        RadarQueryResult blocked = world.queryRadar(sideQuery);
        assertTrue(blocked.echoes().isEmpty(), blocked.echoes().toString());
    }

    @Test
    void receivedPowerFollowsFourthPowerRangeLaw() {
        LodWorld world = new LodWorld("radar", 4.0, () -> {});
        world.putPhysicalEntity(body("target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO));
        world.putRadarSignature("target", RadarSignature.uniform(10.0));
        RadarEcho near = world.queryRadar(query(RadarWaveform.FMCW)).echoes().get(0);

        world.putPhysicalEntity(body("target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 200.0), Vec3d.ZERO));
        RadarEcho far = world.queryRadar(query(RadarWaveform.FMCW)).echoes().get(0);

        assertEquals(
                Math.pow(far.geometricRange() / near.geometricRange(), 4.0),
                near.receivedPower() / far.receivedPower(),
                0.05
        );
    }

    @Test
    void cwReportsDopplerButDoesNotInventMeasuredRange() {
        LodWorld world = new LodWorld("radar", 4.0, () -> {});
        world.putPhysicalEntity(body(
                "closing-target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 100.0), new Vec3d(0.0, 0.0, -30.0)
        ));
        world.putRadarSignature("closing-target", RadarSignature.uniform(10.0));

        RadarEcho echo = world.queryRadar(query(RadarWaveform.CW)).echoes().get(0);

        assertTrue(Double.isNaN(echo.measuredRange()));
        assertEquals(30.0, echo.radialVelocity(), 1.0e-6);
        assertEquals(2000.0, echo.dopplerHz(), 1.0e-6);
    }

    @Test
    void unchangedSceneReusesAdaptiveVisibilityAndContinuousCadence() {
        LodWorld world = new LodWorld("radar", 4.0, () -> {});
        world.putPhysicalEntity(body("target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO));
        world.putRadarSignature("target", RadarSignature.uniform(10.0));
        RadarQuery query = query(RadarWaveform.FMCW);

        RadarScanResult first = world.scanRadar(new RadarScanRequest(query, 1_000L, 1_000L, 0.5));
        RadarScanResult held = world.scanRadar(new RadarScanRequest(query, 1_500L, 1_000L, 0.5));
        RadarScanResult second = world.scanRadar(new RadarScanRequest(query, 2_000L, 1_000L, 0.5));

        assertTrue(first.updated());
        assertFalse(held.updated());
        assertEquals(first.sequence(), held.sequence());
        assertTrue(second.updated());
        assertEquals(2L, second.sequence());
        // Warm visibility is free; the only per-scan rays left are the small beam range
        // profile (subBeams x elevationSteps = 12).
        assertTrue(second.queryResult().occlusionRaysUsed() <= 12,
                "rays=" + second.queryResult().occlusionRaysUsed());
        assertTrue(second.queryResult().visibilityCacheHits() > 0);
    }

    @Test
    void budgetLimitedRadarVisibilityContinuesAcrossQueries() {
        LodWorld world = new LodWorld("radar", 4.0, () -> {});
        world.putPhysicalEntity(body("target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO));
        world.putPhysicalEntity(body(
                "half-blocker",
                new BodyBounds(new Vec3d(-3.0, -5.0, -1.0), new Vec3d(0.0, 5.0, 1.0)),
                new Vec3d(-1.5, 0.0, 50.0),
                Vec3d.ZERO
        ));
        world.putRadarSignature("target", RadarSignature.uniform(10.0));
        RadarQuery lowBudget = query(RadarWaveform.FMCW, 5);

        RadarQueryResult first = world.queryRadar(lowBudget);
        RadarQueryResult second = world.queryRadar(lowBudget);

        // The coarse floor spends one representative ray per candidate, so the exact total
        // is no longer fixed at the ray limit; it must stay within budget either way.
        assertTrue(first.occlusionRaysUsed() >= 1, "floor ray must be spent");
        assertTrue(first.occlusionRaysUsed() <= lowBudget.maxOcclusionRays());
        assertTrue(second.occlusionRaysUsed() > 0);
        assertTrue(second.visibilityCacheHits() > 0);
    }

    @Test
    void rotatingTargetDoesNotReuseVisibilityAcrossPoseChanges() {
        LodWorld world = new LodWorld("moving-radar-cache", 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "rotating-target",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                TARGET_BOUNDS,
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 100.0),
                        Matrix3d.IDENTITY,
                        Vec3d.ZERO,
                        new Vec3d(0.0, 1.0, 0.0)
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature("rotating-target", RadarSignature.uniform(10.0));
        RadarQuery query = query(RadarWaveform.FMCW);

        RadarQueryResult first = world.queryRadar(query);
        RadarQueryResult second = world.queryRadar(query);

        assertTrue(first.occlusionRaysUsed() > 0);
        assertTrue(second.occlusionRaysUsed() > 0);
    }

    @Test
    void sceneChangesDoNotResetRadarCadenceOrIntegrationSequence() {
        LodWorld world = new LodWorld("radar", 4.0, () -> {});
        world.putPhysicalEntity(body("target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO));
        world.putRadarSignature("target", RadarSignature.uniform(10.0));
        RadarQuery query = query(RadarWaveform.FMCW);

        RadarScanResult first = world.scanRadar(new RadarScanRequest(query, 1_000L, 1_000L, 0.5));
        world.putPhysicalEntity(body("target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 200.0), Vec3d.ZERO));
        RadarScanResult held = world.scanRadar(new RadarScanRequest(query, 1_500L, 1_000L, 0.5));
        RadarScanResult second = world.scanRadar(new RadarScanRequest(query, 2_000L, 1_000L, 0.5));

        assertFalse(held.updated());
        assertEquals(first.sequence(), held.sequence());
        assertTrue(second.updated());
        assertEquals(2L, second.sequence());
        assertEquals(198.0, second.queryResult().echoes().get(0).geometricRange(), 1.0e-6);
        assertTrue(second.queryResult().occlusionRaysUsed() > 0);
    }

    @Test
    void radarBatchPreservesInputOrderThroughParallelQueryPath() {
        LodWorld world = new LodWorld("radar-batch", 4.0, () -> {});
        world.putPhysicalEntity(body("target", TARGET_BOUNDS, new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO));
        world.putRadarSignature("target", RadarSignature.uniform(10.0));
        List<RadarQuery> queries = java.util.stream.IntStream.range(0, 16)
                .mapToObj(index -> {
                    RadarQuery base = query(RadarWaveform.FMCW);
                    return new RadarQuery(
                            "batch-" + index,
                            base.origin(), base.forward(), base.up(), base.platformVelocity(),
                            base.halfAngleRadians(), base.maxRange(), base.transmitPower(),
                            base.transmitGain(), base.receiveGain(), base.wavelength(),
                            base.receiverNoisePower(), base.minimumSnr(), base.waveform(),
                            base.maxTargets(), base.maxOcclusionRays(), base.adaptiveMaxDepth(),
                            "platform-" + index, base.opaqueThreshold()
                    );
                })
                .toList();

        List<RadarQueryResult> results = world.queryRadars(queries);

        assertEquals(16, results.size());
        for (int index = 0; index < results.size(); index++) {
            assertEquals("batch-" + index, results.get(index).radarId());
            assertEquals(1, results.get(index).echoes().size());
        }
    }

    @Test
    void boundedCandidateSelectionKeepsBestScoresAndEntityIdTieBreak() {
        LodWorld world = new LodWorld("radar-top-k", 4.0, () -> {});
        double z = Math.sqrt(100.0 * 100.0 - 10.0 * 10.0);
        world.putPhysicalEntity(body(
                "target-c", TARGET_BOUNDS, new Vec3d(10.0, 0.0, z), Vec3d.ZERO
        ));
        world.putPhysicalEntity(body(
                "target-a", TARGET_BOUNDS, new Vec3d(-10.0, 0.0, z), Vec3d.ZERO
        ));
        world.putPhysicalEntity(body(
                "target-b", TARGET_BOUNDS, new Vec3d(0.0, 10.0, z), Vec3d.ZERO
        ));
        world.putRadarSignature("target-a", RadarSignature.uniform(10.0));
        world.putRadarSignature("target-b", RadarSignature.uniform(10.0));
        world.putRadarSignature("target-c", RadarSignature.uniform(10.0));
        RadarQuery base = query(RadarWaveform.FMCW);
        RadarQuery limited = new RadarQuery(
                base.radarId(), base.origin(), base.forward(), base.up(), base.platformVelocity(),
                base.halfAngleRadians(), base.maxRange(), base.transmitPower(),
                base.transmitGain(), base.receiveGain(), base.wavelength(),
                base.receiverNoisePower(), base.minimumSnr(), base.waveform(),
                2, base.maxOcclusionRays(), base.adaptiveMaxDepth(),
                base.sourceEntityId(), base.opaqueThreshold()
        );

        RadarQueryResult result = world.queryRadar(limited);

        assertEquals(3, result.candidateCount());
        assertEquals(
                List.of("target-a", "target-b"),
                result.echoes().stream().map(RadarEcho::targetId).sorted().toList()
        );
    }

    @Test
    void keepsEchoWhileTargetVolumeStillIntersectsBeamEdge() {
        LodWorld world = new LodWorld("radar-edge", 4.0, () -> {});
        BodyBounds largeBounds = new BodyBounds(
                new Vec3d(-12.0, -6.0, -12.0),
                new Vec3d(12.0, 6.0, 12.0)
        );
        world.putPhysicalEntity(body(
                "edge-target", largeBounds, new Vec3d(40.0, 0.0, 100.0), Vec3d.ZERO
        ));
        world.putRadarSignature("edge-target", RadarSignature.uniform(80.0));

        RadarQueryResult result = world.queryRadar(query(RadarWaveform.FMCW));

        assertEquals(1, result.echoes().size());
        assertEquals("edge-target", result.echoes().get(0).targetId());
    }

    @Test
    void radarEchoIncludesBoundedSecondOrderReflection() {
        LodWorld world = new LodWorld("radar-reflection", 4.0, () -> {});
        double diagonal = Math.sqrt(0.5);
        Matrix3d targetRotation = new Matrix3d(
                diagonal, 0.0, diagonal,
                0.0, 1.0, 0.0,
                -diagonal, 0.0, diagonal
        );
        BodyBounds smallTarget = new BodyBounds(
                new Vec3d(-0.01, -0.01, -0.01),
                new Vec3d(0.01, 0.01, 0.01)
        );
        world.putPhysicalEntity(body(
                "target", smallTarget, new Vec3d(0.0, 0.0, 10.0), Vec3d.ZERO, targetRotation
        ));
        world.putPhysicalEntity(body(
                "reflector",
                new BodyBounds(new Vec3d(-0.05, -2.0, -2.0), new Vec3d(0.05, 2.0, 2.0)),
                new Vec3d(-5.0, 0.0, 10.0),
                Vec3d.ZERO,
                new Matrix3d(
                        0.8506508084, 0.0, 0.5257311121,
                        0.0, 1.0, 0.0,
                        -0.5257311121, 0.0, 0.8506508084
                )
        ));
        world.putRadarSignature("target", RadarSignature.uniform(10.0));

        RadarEcho echo = world.queryRadar(query(RadarWaveform.FMCW)).echoes().get(0);

        assertTrue(echo.reflectedPower() > 0.0);
        assertTrue(echo.directPower() > 0.0);
        assertEquals(2, echo.reflectionOrder());
        assertTrue(echo.reflectedRange() > echo.geometricRange());
        assertEquals(echo.directPower() + echo.reflectedPower(), echo.receivedPower(), 1.0e-18);
    }

    @Test
    void movingPlatformEchoIsCorrectedToReferenceFrame() {
        LodWorld world = new LodWorld("radar-motion-reference", 4.0, () -> {});
        world.putPhysicalEntity(body(
                "stationary-target",
                new BodyBounds(new Vec3d(-0.1, -0.1, -0.1), new Vec3d(0.1, 0.1, 0.1)),
                new Vec3d(0.0, 0.0, 900.0), Vec3d.ZERO
        ));
        world.putRadarSignature("stationary-target", RadarSignature.uniform(10.0));

        Vec3d forward = new Vec3d(0.0, 0.0, 1.0);
        Vec3d up = new Vec3d(0.0, 1.0, 0.0);
        RadarQuery movingQuery = new RadarQuery(
                "radar-motion", new Vec3d(80.0, 0.0, 0.0), forward, up,
                new Vec3d(40.0, 0.0, 0.0),
                Math.toRadians(20.0), 1_000.0, 100_000_000.0,
                1.0, 1.0, 0.03, 1.0e-12, 1.0,
                RadarWaveform.FMCW, 8, 128, 3, "radar-platform", 0.5,
                RadarSensorProfile.gameplayBalanced(), 0L,
                Math.toRadians(20.0), Math.toRadians(20.0)
        ).withReferenceFrame(RadarReferenceFrame.of(Vec3d.ZERO, forward, up));

        RadarEcho echo = world.queryRadar(movingQuery).echoes().get(0);

        assertEquals(900.0, echo.geometricRange(), 1.0);
        assertEquals(0.0, echo.signedAzimuthRadians(), 1.0e-6);
    }

    private static RadarQuery query(RadarWaveform waveform) {
        return query(waveform, 128);
    }

    private static RadarQuery query(RadarWaveform waveform, int maxOcclusionRays) {
        return new RadarQuery(
                "radar-1",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                Math.toRadians(20.0),
                1000.0,
                100_000_000.0,
                1.0,
                1.0,
                0.03,
                1.0e-12,
                1.0,
                waveform,
                8,
                maxOcclusionRays,
                3,
                "radar-platform",
                0.5
        );
    }

    private static PhysicalCubeEntity body(
            String id,
            BodyBounds bounds,
            Vec3d position,
            Vec3d velocity
    ) {
        return body(id, bounds, position, velocity, Matrix3d.IDENTITY);
    }

    private static PhysicalCubeEntity body(
            String id,
            BodyBounds bounds,
            Vec3d position,
            Vec3d velocity,
            Matrix3d rotation
    ) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.fromRotationMatrix(position, rotation, velocity, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
    }
}
