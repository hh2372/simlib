package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.radar.RadarDecoySource;
import com.verr1.simlib.core.radar.RadarDetection;
import com.verr1.simlib.core.radar.RadarDetectionKind;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameplayRadarProcessingTest {
    @Test
    void fmcwUsesRangeDopplerCellsAndNoiseIsDeterministic() {
        LodWorld world = targetWorld();
        RadarQuery query = balancedQuery(RadarWaveform.FMCW, 192, 42L);

        RadarQueryResult first = world.queryRadar(query);
        RadarQueryResult replay = world.queryRadar(query);
        RadarQueryResult nextScan = world.queryRadar(balancedQuery(RadarWaveform.FMCW, 192, 43L));

        RadarDetection detection = direct(first);
        assertEquals((int) Math.floor(100.0 / query.sensorProfile().rangeResolutionMeters()), detection.rangeBin());
        assertEquals(
                (detection.rangeBin() + 0.5) * query.sensorProfile().rangeResolutionMeters(),
                detection.measuredRange(), 1.0e-9
        );
        assertEquals(first.detections(), replay.detections());
        assertNotEquals(detection.snr(), direct(nextScan).snr());
        assertTrue(first.occlusionRaysUsed() <= query.maxOcclusionRays());
    }

    @Test
    void cwHasAmplitudeAndDopplerButNoRangeCell() {
        LodWorld world = targetWorld();

        RadarDetection detection = direct(world.queryRadar(
                balancedQuery(RadarWaveform.CW, 192, 1L)
        ));

        assertEquals(-1, detection.rangeBin());
        assertTrue(Double.isNaN(detection.measuredRange()));
        assertEquals(15, detection.dopplerBin());
    }

    @Test
    void unusedSecondaryReservationReturnsToVisibilityWithinSameScan() {
        LodWorld world = targetWorld();
        RadarSensorProfile returnHeavy = new RadarSensorProfile(
                "return-test", true, 10_000_000.0, 0.0, 0.0,
                2.0, 0.1, 0.0, 1.0,
                0, 192, 0
        );
        RadarQuery query = withProfile(balancedQuery(RadarWaveform.FMCW, 32, 0L), returnHeavy, 0L);

        RadarQueryResult result = world.queryRadar(query);

        assertFalse(result.echoes().isEmpty());
        assertTrue(result.occlusionRaysUsed() > 1);
        assertTrue(result.occlusionRaysUsed() <= 32);
    }

    @Test
    void returnedSecondaryBudgetKeepsAnOtherwiseCoarseContact() {
        LodWorld world = new LodWorld("radar-return-visible-face", 4.0, () -> {});
        double diagonal = Math.sqrt(0.5);
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "angled-target",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-2.0, -2.0, -2.0),
                        new Vec3d(2.0, 2.0, 2.0)
                ),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 100.0),
                        new com.verr1.simlib.core.math.Matrix3d(
                                diagonal, 0.0, diagonal,
                                0.0, 1.0, 0.0,
                                -diagonal, 0.0, diagonal
                        ),
                        Vec3d.ZERO,
                        Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature("angled-target", RadarSignature.uniform(80.0));
        RadarSensorProfile exactReturn = new RadarSensorProfile(
                "return-visible-face", true, 10_000_000.0, 0.0, 0.0,
                2.0, 0.0, 0.0, 1.0,
                5, 1, 0
        );
        RadarQuery query = withProfile(
                balancedQuery(RadarWaveform.FMCW, 6, 0L), exactReturn, 0L
        );

        RadarQueryResult result = world.queryRadar(query);

        assertFalse(result.echoes().isEmpty());
        assertTrue(result.occlusionRaysUsed() > 1);
        assertTrue(result.occlusionRaysUsed() <= 6);
    }

    @Test
    void returnedSecondaryBudgetDoesNotDiscardEarlierMovingTargetEchoes() {
        LodWorld world = new LodWorld("radar-return-merge", 4.0, () -> {});
        for (int index = 0; index < 8; index++) {
            putMovingTarget(
                    world, "target-" + index,
                    new Vec3d(-28.0 + index * 8.0, 0.0, 100.0)
            );
        }
        RadarQuery query = balancedQuery(RadarWaveform.FMCW, 128, 5L);

        RadarQueryResult result = world.queryRadar(query);

        assertEquals(8, result.echoes().size(), result.echoes().toString());
        assertEquals(
                8,
                result.detections().stream()
                        .filter(detection -> detection.kind() == RadarDetectionKind.DIRECT)
                        .count(),
                result.detections().toString()
        );
    }

    @Test
    void terrainClutterInShipRangeCellSuppressesSlowDirectDetection() {
        String worldId = "radar-clutter-mask";
        LodWorld world = new LodWorld(worldId, 4.0, () -> {});
        Vec3d targetPosition = new Vec3d(2.0, 20.0, 102.0);
        putTarget(world, "ship", targetPosition, Vec3d.ZERO);
        RadarQuery query = clutterQuery(300.0, 3L);

        RadarQueryResult clear = world.queryRadar(query);
        assertTrue(hasDetection(clear, RadarDetectionKind.DIRECT));

        loadGroundCell(world, worldId, 0, 0, 25);
        RadarQueryResult cluttered = world.queryRadar(query);

        assertTrue(hasDetection(cluttered, RadarDetectionKind.CLUTTER));
        assertFalse(hasDetection(cluttered, RadarDetectionKind.DIRECT));
        assertTrue(cluttered.echoes().stream().anyMatch(echo -> "ship".equals(echo.targetId())));
    }

    @Test
    void candidateAlignedRangeGateReceivesFarTerrainClutter() {
        String worldId = "radar-far-clutter";
        LodWorld world = new LodWorld(worldId, 4.0, () -> {});
        putTarget(world, "far-ship", new Vec3d(2.0, 20.0, 902.0), Vec3d.ZERO);
        loadGroundCell(world, worldId, 0, 0, 225);

        RadarQueryResult result = world.queryRadar(clutterQuery(1_200.0, 4L));

        assertTrue(result.detections().stream().anyMatch(detection ->
                detection.kind() == RadarDetectionKind.CLUTTER
                        && detection.measuredRange() > 800.0
        ), result.detections().toString());
    }

    @Test
    void scanBeamPowerIsNotDividedAmongNumericalClutterRays() {
        String worldId = "radar-clutter-power";
        LodWorld world = new LodWorld(worldId, 4.0, () -> {});
        putTarget(world, "ship", new Vec3d(2.0, 20.0, 102.0), Vec3d.ZERO);
        loadGroundCell(world, worldId, 0, 0, 25);

        double sparsePower = clutterPower(world.queryRadar(clutterQuery(300.0, 7L, 112)));
        double densePower = clutterPower(world.queryRadar(clutterQuery(300.0, 7L, 224)));

        assertEquals(sparsePower, densePower, sparsePower * 1.0e-9);
    }

    @Test
    void chaffParticipatesAsAThresholdedRadarDetection() {
        LodWorld world = new LodWorld("radar-decoy", 4.0, () -> {});
        world.putRadarDecoySource(new RadarDecoySource(
                "chaff", new Vec3d(0.0, 0.0, 120.0), new Vec3d(0.0, 0.0, -5.0),
                5.0, 500.0, 12.0, 0.5, 10.0, 1L
        ));

        RadarQueryResult result = world.queryRadar(balancedQuery(RadarWaveform.FMCW, 192, 7L));

        assertTrue(result.detections().stream().anyMatch(detection ->
                detection.kind() == RadarDetectionKind.DECOY
                        && "chaff".equals(detection.sourceId())));
    }

    @Test
    void qualityReportsIncompleteSamplingWithoutExceedingBudget() {
        LodWorld world = targetWorld();
        RadarQuery query = balancedQuery(RadarWaveform.FMCW, 2, 0L);

        RadarQueryResult result = world.queryRadar(query);

        assertTrue(result.quality().budgetExhausted());
        assertTrue(result.quality().sampledCoverage() < 1.0);
        assertTrue(result.occlusionRaysUsed() <= query.maxOcclusionRays());
    }

    private static RadarDetection direct(RadarQueryResult result) {
        return result.detections().stream()
                .filter(detection -> detection.kind() == RadarDetectionKind.DIRECT)
                .findFirst()
                .orElseThrow();
    }

    private static LodWorld targetWorld() {
        LodWorld world = new LodWorld("radar-processing", 4.0, () -> {});
        // Exact detection records / deterministic replay cannot tolerate the wall-clock
        // pose extrapolation of the moving target: pin poses at their sampled instant.
        world.setPoseExtrapolationCapNanosForSimulation(0L);
        putMovingTarget(world, "target", new Vec3d(0.0, 0.0, 100.0));
        return world;
    }

    private static void putMovingTarget(LodWorld world, String targetId, Vec3d position) {
        putTarget(world, targetId, position, new Vec3d(0.0, 0.0, -30.0));
    }

    private static void putTarget(
            LodWorld world,
            String targetId,
            Vec3d position,
            Vec3d velocity
    ) {
        world.putPhysicalEntity(new PhysicalCubeEntity(
                targetId, PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -2.0), new Vec3d(2.0, 2.0, 2.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        position,
                        com.verr1.simlib.core.math.Matrix3d.IDENTITY,
                        velocity, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1), List.of()
        ));
        world.putRadarSignature(targetId, RadarSignature.uniform(80.0));
    }

    private static boolean hasDetection(RadarQueryResult result, RadarDetectionKind kind) {
        return result.detections().stream().anyMatch(detection -> detection.kind() == kind);
    }

    private static double clutterPower(RadarQueryResult result) {
        return result.detections().stream()
                .filter(detection -> detection.kind() == RadarDetectionKind.CLUTTER)
                .mapToDouble(RadarDetection::receivedPower)
                .sum();
    }

    private static RadarQuery clutterQuery(double maxRange, long epoch) {
        return clutterQuery(maxRange, epoch, 224);
    }

    private static RadarQuery clutterQuery(double maxRange, long epoch, int rays) {
        RadarSensorProfile profile = new RadarSensorProfile(
                "clutter-regression", true, 10_000_000.0, 0.0, 1.0,
                2.0, 1.0, 20.0, 0.18,
                160, 0, 64
        );
        return new RadarQuery(
                "clutter-radar",
                new Vec3d(2.0, 20.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                Math.toRadians(20.0),
                maxRange,
                100_000_000.0,
                1.0,
                1.0,
                0.03,
                1.0e-12,
                0.0,
                RadarWaveform.FMCW,
                8,
                rays,
                3,
                "radar-platform",
                0.5,
                profile,
                epoch
        );
    }

    private static void loadGroundCell(
            LodWorld world,
            String worldId,
            int gridX,
            int gridY,
            int gridZ
    ) {
        int chunkX = Math.floorDiv(gridX, 4);
        int chunkZ = Math.floorDiv(gridZ, 4);
        world.loadTerrainChunks(List.of(new LodTerrainChunk(
                worldId,
                chunkX,
                chunkZ,
                LodTerrainChunk.DEFAULT_CELL_SIZE,
                1L,
                List.of(new LodTerrainCell(
                        chunkX,
                        chunkZ,
                        Math.floorMod(gridX, 4),
                        gridY,
                        Math.floorMod(gridZ, 4),
                        LodTerrainCell.Type.SOLID,
                        1.0f,
                        1.0f,
                        1.0f,
                        gridY * LodTerrainChunk.DEFAULT_CELL_SIZE,
                        (gridY + 1) * LodTerrainChunk.DEFAULT_CELL_SIZE,
                        0.0f
                ))
        )));
    }

    private static RadarQuery balancedQuery(RadarWaveform waveform, int rays, long epoch) {
        RadarQuery base = new RadarQuery(
                "gameplay-radar", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO,
                Math.toRadians(20.0), 1_000.0,
                100_000_000.0, 1.0, 1.0, 0.03,
                1.0e-12, 0.0, waveform, 8, rays, 3,
                "radar-platform", 0.5,
                RadarSensorProfile.gameplayBalanced(), epoch
        );
        return base;
    }

    private static RadarQuery withProfile(RadarQuery query, RadarSensorProfile profile, long epoch) {
        return new RadarQuery(
                query.radarId(), query.origin(), query.forward(), query.up(), query.platformVelocity(),
                query.halfAngleRadians(), query.maxRange(), query.transmitPower(),
                query.transmitGain(), query.receiveGain(), query.wavelength(),
                query.receiverNoisePower(), query.minimumSnr(), query.waveform(),
                query.maxTargets(), query.maxOcclusionRays(), query.adaptiveMaxDepth(),
                query.sourceEntityId(), query.opaqueThreshold(), profile, epoch
        );
    }
}
