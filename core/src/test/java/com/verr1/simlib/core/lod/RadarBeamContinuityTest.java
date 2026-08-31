package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarEcho;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.radar.RadarDisplayProjection;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarScanRequest;
import com.verr1.simlib.core.radar.RadarScanResult;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetSpan;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Backend-driven verification of the beam-constrained radar pipeline. Every test opens the
 * LodWorld engine directly, fires real radar queries, and compares the returned data with the
 * theory the pipeline is supposed to implement (Gaussian beam pattern, budget floor, Doppler
 * exemption, cache reuse, raster elevation coverage, range profile and PPI persistence).
 */
class RadarBeamContinuityTest {

    @Test
    void movingRadarKeepsEchoesAcrossOriginSteps() {
        LodWorld world = new LodWorld("moving-radar-keep", 4.0, () -> {});
        putTarget(world, "ship", new Vec3d(0.0, 0.0, 500.0), Vec3d.ZERO);

        for (int step = 1; step <= 15; step++) {
            Vec3d origin = new Vec3d(step * 20.0, 0.0, 0.0);
            Vec3d forward = normalize(new Vec3d(-origin.x(), 0.0, 500.0));
            RadarQuery query = balancedQuery(
                    "moving-radar-" + step, origin, forward, 64, 32
            );
            RadarQueryResult result = world.queryRadar(query);
            assertTrue(result.echoes().stream().anyMatch(echo -> "ship".equals(echo.targetId())),
                    "echo lost at origin " + origin + " echoes=" + result.echoes());
        }
    }

    @Test
    void budgetFloorProducesEchoesForAllFarTargets() {
        LodWorld world = new LodWorld("budget-floor", 4.0, () -> {});
        for (int index = 0; index < 25; index++) {
            putTarget(world, "t-" + index, new Vec3d(-240.0 + index * 20.0, 0.0, 1_000.0), Vec3d.ZERO);
        }
        RadarQuery query = balancedQuery(
                "floor-radar", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 40, 32
        );

        RadarQueryResult result = world.queryRadar(query);

        assertEquals(25, result.echoes().size(), result.echoes().toString());
        assertEquals(25, result.targetsEvaluated());
        assertTrue(result.occlusionRaysUsed() <= query.maxOcclusionRays());
    }

    @Test
    void fastTargetIsNotMaskedByTerrainClutter() {
        LodWorld world = new LodWorld("clutter-fast", 4.0, () -> {});
        // Pin poses at their sampled instant: this scenario parks the target almost
        // exactly on the clutter cell's range, and pose extrapolation would drift it
        // into the clutter CFAR neighbourhood non-deterministically (the range/azimuth
        // clutter model is Doppler-blind — a separate known limitation).
        world.setPoseExtrapolationCapNanosForSimulation(0L);
        // Radial velocity 30 m/s towards the radar, well outside the 20 m/s Doppler notch.
        putTarget(world, "ship", new Vec3d(2.0, 20.0, 102.0), new Vec3d(0.0, 0.0, -30.0));
        RadarQuery query = clutterQuery(300.0, 3L, 224);

        RadarQueryResult clear = world.queryRadar(query);
        assertTrue(hasDirect(clear));

        loadGroundCell(world, "clutter-fast", 0, 0, 25);
        RadarQueryResult cluttered = world.queryRadar(query);

        assertTrue(hasClutter(cluttered));
        // MTI-style exemption: fast moving target stays visible over stationary clutter.
        assertTrue(hasDirect(cluttered), cluttered.detections().toString());
        assertTrue(cluttered.echoes().stream().anyMatch(echo ->
                "ship".equals(echo.targetId()) && !echo.clutterMasked()));
    }

    @Test
    void cacheQuantizationReusesVisibilityWithinOriginCell() {
        LodWorld world = new LodWorld("cache-quant", 4.0, () -> {});
        putTarget(world, "ship", new Vec3d(0.0, 0.0, 200.0), Vec3d.ZERO);

        RadarQueryResult first = world.queryRadar(balancedQuery(
                "quant-radar", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 128, 8
        ));
        // 10 m within the same 32 m quantization cell.
        RadarQueryResult second = world.queryRadar(balancedQuery(
                "quant-radar", new Vec3d(10.0, 0.0, 0.0), normalize(new Vec3d(-10.0, 0.0, 200.0)), 128, 8
        ));

        assertFalse(first.echoes().isEmpty());
        assertTrue(second.visibilityCacheHits() > 0);
        assertTrue(second.echoes().stream().anyMatch(echo -> "ship".equals(echo.targetId())));
    }

    @Test
    void beamPatternDropsPowerToHalfAtThreeDbHalfWidth() {
        LodWorld world = new LodWorld("beam-pattern", 4.0, () -> {});
        double theta = Math.toRadians(3.0);
        double z = 1_000.0;
        double x = Math.tan(theta) * z;
        putTarget(world, "ship", new Vec3d(x, 0.0, z), Vec3d.ZERO);

        // Edge case: forward straight ahead, target sits at exactly one 3dB half-width.
        RadarQuery edgeQuery = beamQuery(
                new Vec3d(0.0, 0.0, 1.0), theta, theta, 256
        );
        // Center case: forward aimed directly at the target; identical geometry.
        RadarQuery centerQuery = beamQuery(
                normalize(new Vec3d(x, 0.0, z)), theta, theta, 256
        );

        RadarEchoView edge = firstEcho(world.queryRadar(edgeQuery));
        RadarEchoView center = firstEcho(world.queryRadar(centerQuery));

        assertEquals(0.5, edge.power() / center.power(), 0.1,
                "two-way-included monostatic pattern at one 3dB half-width should be 0.5");
    }

    @Test
    void searchRadarStepsElevationAcrossRasterRows() {
        LodWorld world = new LodWorld("el-raster", 4.0, () -> {});
        putTarget(world, "ship", new Vec3d(0.0, 0.0, 1_000.0), Vec3d.ZERO);
        GameplayRadarProfile profile = GameplayRadarProfile.navalSearch();
        TreeSet<Double> elevations = new TreeSet<>();
        long start = 1_000_000_000L;
        for (int step = 0; step < 300; step++) {
            long timestamp = start + step * profile.updateIntervalNanos();
            SearchRadarFrame frame = world.updateSearchRadar(new SearchRadarRequest(
                    platform("el-scan-radar", timestamp), profile
            ));
            if (frame.updated()) {
                elevations.add(frame.scanElevationRadians());
            }
        }
        assertTrue(elevations.size() >= profile.elevationRows(),
                "rows=" + profile.elevationRows() + " observed=" + elevations);
        assertTrue(elevations.first() >= profile.elevationMinRadians() - 1.0e-6);
        assertTrue(elevations.last() <= profile.elevationMaxRadians() + 1.0e-6);
    }

    @Test
    void occluderBecomesItsOwnRangeReturn() {
        LodWorld world = new LodWorld("profile-occluder", 4.0, () -> {});
        putTarget(world, "ship", new Vec3d(0.0, 0.0, 300.0), Vec3d.ZERO);
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ridge",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-16.0, -4.0, 96.0), new Vec3d(16.0, 4.0, 104.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 100.0), Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        RadarQuery query = clutterQuery(600.0, 9L, 128);

        RadarQueryResult result = world.queryRadar(query);

        long terrainReturns = result.beamRangeProfile().stream()
                .filter(sample -> sample.occluderType() == OccluderType.PHYSICAL_ENTITY)
                .filter(sample -> sample.rangeMeters() > 90.0 && sample.rangeMeters() < 130.0)
                .count();
        assertTrue(terrainReturns >= 2, result.beamRangeProfile().toString());
    }

    @Test
    void targetsAreNeverPaintedIntoThePpiAfterglow() {
        // A ship must appear and disappear with its detection instead of lingering as slowly
        // fading phosphor, so target echoes are deliberately kept out of the persistent field.
        LodWorld world = new LodWorld("ppi", 4.0, () -> {});
        putTarget(world, "ship", new Vec3d(0.0, 0.0, 200.0), Vec3d.ZERO);
        RadarQuery onBeam = balancedQuery("ppi-radar", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 128, 8);
        Vec3d off = normalize(new Vec3d(Math.sin(1.2), 0.0, Math.cos(1.2)));
        RadarQuery offBeam = balancedQuery("ppi-radar", Vec3d.ZERO, off, 128, 8);

        RadarScanResult first = world.scanRadar(new RadarScanRequest(
                onBeam, 1_000_000_000L, 1_000_000_000L, 0.5
        ));
        assertTrue(first.queryResult().echoes().stream()
                        .anyMatch(echo -> "ship".equals(echo.targetId())),
                first.queryResult().echoes().toString());
        assertTrue(first.persistentField().isEmpty(),
                "targets must not enter the afterglow: " + first.persistentField());

        // The authoritative display element exists only while the target is detected.
        List<RadarTargetSpan> onBeamSpans = RadarDisplayProjection.spans(
                onBeam, first.queryResult(), 0.0, 0.0
        );
        assertTrue(onBeamSpans.stream().anyMatch(span -> "ship".equals(span.sourceId())),
                onBeamSpans.toString());

        RadarScanResult away = world.scanRadar(new RadarScanRequest(
                offBeam, 2_000_000_000L, 1_000_000_000L, 0.5
        ));
        assertTrue(away.persistentField().isEmpty(),
                "beam moved away, no target residue may remain: " + away.persistentField());
    }

    @Test
    void extendedHullPaintsRangeStreakInPpi() {
        LodWorld world = new LodWorld("extent-streak", 4.0, () -> {});
        // Two 1x1x1 hull blocks separated in cross-range as well as range (z~88 m and
        // z~108 m). Both are physically visible, so the echo must decompose into distinct
        // range cells instead of one centroid point ("the single horizontal line" artifact).
        world.putPhysicalEntity(shipBlocks("extent-ship", new Vec3d(0.0, 0.0, 98.0),
                new int[][]{{-8, 0, -10}, {8, 0, 10}}));
        RadarQuery query = balancedQuery(
                "extent-radar", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 256, 8
        );

        RadarQueryResult result = world.queryRadar(query);
        RadarEcho echo = result.echoes().stream()
                .filter(candidate -> "extent-ship".equals(candidate.targetId()))
                .findFirst().orElseThrow();
        assertFalse(echo.extentCells().isEmpty(), echo.extentCells().toString());
        long distinctBins = echo.extentCells().stream()
                .map(cell -> (int) Math.floor(cell.rangeMeters()
                        / query.sensorProfile().rangeResolutionMeters()))
                .distinct().count();
        assertTrue(distinctBins >= 2,
                "two hull blocks must resolve into distinct range cells: " + echo.extentCells());

        // The authoritative display span must keep that resolved extent: it spans several
        // range cells and a finite azimuth width, which is what the client draws as one line.
        List<RadarTargetSpan> spans = RadarDisplayProjection.spans(query, result, 0.0, 0.0);
        RadarTargetSpan ship = spans.stream()
                .filter(span -> "extent-ship".equals(span.sourceId()))
                .findFirst().orElseThrow(() -> new AssertionError("no ship span: " + spans));
        assertTrue(ship.cellCount() >= 2, "span must aggregate several cells: " + ship);
        assertTrue(ship.rangeMaxMeters() - ship.rangeMinMeters()
                        >= query.sensorProfile().rangeResolutionMeters(),
                "span must cover the ship's range streak: " + ship);
        assertTrue(ship.azimuthWidthRadians() > 0.0,
                "resolved hull must have a finite drawn width: " + ship);
    }

    @Test
    void extendedHullSurvivesClutterThatBlanksPointTarget() {
        // Strong terrain clutter under the middle hull range cell (z 116..120 m). The
        // radar and hull are elevated, so the ground return competes in signal processing
        // without becoming a geometric wall through the ship.
        LodWorld world = new LodWorld("extent-clutter", 4.0, () -> {});
        world.putPhysicalEntity(shipBlocks("extent-ship", new Vec3d(0.0, 20.0, 118.0),
                new int[][]{{-12, 0, -30}, {0, 0, 0}, {12, 0, 30}}));
        loadGroundCell(world, "extent-clutter", -1, 0, 29);
        RadarQuery query = heavyClutterQuery();

        RadarQueryResult result = world.queryRadar(query);
        RadarEcho ship = result.echoes().stream()
                .filter(candidate -> "extent-ship".equals(candidate.targetId()))
                .findFirst().orElseThrow();
        assertFalse(ship.clutterMasked(),
                "extended hull must survive local clutter: " + ship);
        assertTrue(ship.extentCells().stream().anyMatch(RadarEcho.ExtentCell::clutterMasked),
                "the near hull cell should still record its local clutter loss: "
                        + ship.extentCells() + "; detections=" + result.detections());
        assertTrue(ship.extentCells().stream().anyMatch(cell -> !cell.clutterMasked()),
                "a separate clear hull cell must survive");
        assertTrue(result.detections().stream().anyMatch(detection ->
                        detection.kind() == com.verr1.simlib.core.radar.RadarDetectionKind.DIRECT
                                && "extent-ship".equals(detection.sourceId())),
                "track-facing detection must aggregate the surviving cells");

        // A point target at the same range bin as the clutter has no clear extent cell and
        // is fully blanked by the same scene.
        LodWorld pointWorld = new LodWorld("extent-clutter-point", 4.0, () -> {});
        putTarget(pointWorld, "point-ship", new Vec3d(-0.5, 20.0, 117.5), Vec3d.ZERO);
        loadGroundCell(pointWorld, "extent-clutter-point", -1, 0, 29);
        RadarQueryResult pointResult = pointWorld.queryRadar(heavyClutterQuery());
        RadarEcho point = pointResult.echoes().stream()
                .filter(candidate -> "point-ship".equals(candidate.targetId()))
                .findFirst().orElseThrow();
        assertTrue(point.clutterMasked(),
                "point target in the clutter cell should be masked: " + point);
    }



    private record RadarEchoView(double power) {
    }

    private static RadarEchoView firstEcho(RadarQueryResult result) {
        assertFalse(result.echoes().isEmpty(), result.echoes().toString());
        return new RadarEchoView(result.echoes().get(0).receivedPower());
    }

    private static boolean hasDirect(RadarQueryResult result) {
        return result.detections().stream().anyMatch(detection ->
                detection.kind() == com.verr1.simlib.core.radar.RadarDetectionKind.DIRECT);
    }

    private static boolean hasClutter(RadarQueryResult result) {
        return result.detections().stream().anyMatch(detection ->
                detection.kind() == com.verr1.simlib.core.radar.RadarDetectionKind.CLUTTER);
    }

    private static void putTarget(LodWorld world, String id, Vec3d position, Vec3d velocity) {
        world.putPhysicalEntity(new PhysicalCubeEntity(
                id, PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -2.0), new Vec3d(2.0, 2.0, 2.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, velocity, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1), List.of()
        ));
        world.putRadarSignature(id, RadarSignature.uniform(80.0));
    }

    private static RadarQuery balancedQuery(
            String radarId, Vec3d origin, Vec3d forward, int rays, int maxTargets
    ) {
        return new RadarQuery(
                radarId, origin, forward, new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO,
                Math.toRadians(30.0), 1_200.0,
                100_000_000.0, 1.0, 1.0, 0.03,
                1.0e-12, 0.0, RadarWaveform.FMCW,
                maxTargets, rays, 3,
                "radar-platform", 0.5,
                RadarSensorProfile.gameplayBalanced(), 0L
        );
    }

    /** Beam-pattern query with explicit elliptical 3dB half-widths and a wide cone gate. */
    private static RadarQuery beamQuery(Vec3d forward, double beamAz, double beamEl, int rays) {
        return new RadarQuery(
                "beam-radar", Vec3d.ZERO, forward, new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO,
                Math.toRadians(20.0), 1_500.0,
                100_000_000.0, 1.0, 1.0, 0.03,
                1.0e-12, 0.0, RadarWaveform.FMCW,
                8, rays, 3,
                "radar-platform", 0.5,
                RadarSensorProfile.gameplayBalanced(), 0L,
                beamAz, beamEl
        );
    }

    private static RadarQuery clutterQuery(double maxRange, long epoch, int rays) {
        RadarSensorProfile profile = new RadarSensorProfile(
                "clutter-verify", true, 10_000_000.0, 0.0, 1.0,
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

    private static RadarQuery heavyClutterQuery() {
        RadarSensorProfile profile = new RadarSensorProfile(
                "extent-verify", true, 10_000_000.0, 0.0, 1.0,
                2.0, 80.0, 20.0, 0.18,
                160, 0, 64
        );
        return new RadarQuery(
                "extent-clutter-radar",
                new Vec3d(0.0, 20.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                Math.toRadians(20.0),
                600.0,
                100_000_000.0,
                1.0,
                1.0,
                0.03,
                1.0e-12,
                0.0,
                RadarWaveform.FMCW,
                8,
                224,
                3,
                "radar-platform",
                0.5,
                profile,
                3L
        );
    }

    /**
     * One extended hull entity from two 1x1x1 solid blocks in entity-local coordinates. The
     * bounding box is centered on the given world-space anchor so the radar target index
     * (which tracks the transform anchor, not the AABB centroid) sees the ship in place.
     */
    private static PhysicalCubeEntity shipBlocks(String id, Vec3d center, int[][] blocks) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int[] block : blocks) {
            minX = Math.min(minX, block[0]);
            maxX = Math.max(maxX, block[0] + 1);
            minY = Math.min(minY, block[1]);
            maxY = Math.max(maxY, block[1] + 1);
            minZ = Math.min(minZ, block[2]);
            maxZ = Math.max(maxZ, block[2] + 1);
            faces.addAll(sixFaces(block[0], block[1], block[2]));
        }
        BodyBounds bounds = new BodyBounds(
                new Vec3d(minX, minY, minZ), new Vec3d(maxX, maxY, maxZ)
        );
        Vec3d anchor = new Vec3d(
                center.x() - (minX + maxX) / 2.0,
                center.y() - (minY + maxY) / 2.0,
                center.z() - (minZ + maxZ) / 2.0
        );
        return new PhysicalCubeEntity(
                id, PhysicalCubeEntity.Type.PHYSICAL_BODY, bounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        anchor, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(4), faces
        );
    }

    private static List<ExposedGridFace> sixFaces(int x, int y, int z) {
        List<ExposedGridFace> faces = new ArrayList<>();
        faces.add(new ExposedGridFace(x, y, z, SensorFace.SOUTH, 293.0, 0.0f, true, SensorMaterialProfile.METAL_ID));
        faces.add(new ExposedGridFace(x, y, z, SensorFace.NORTH, 293.0, 0.0f, true, SensorMaterialProfile.METAL_ID));
        faces.add(new ExposedGridFace(x, y, z, SensorFace.EAST, 293.0, 0.0f, true, SensorMaterialProfile.METAL_ID));
        faces.add(new ExposedGridFace(x, y, z, SensorFace.WEST, 293.0, 0.0f, true, SensorMaterialProfile.METAL_ID));
        faces.add(new ExposedGridFace(x, y, z, SensorFace.UP, 293.0, 0.0f, true, SensorMaterialProfile.METAL_ID));
        faces.add(new ExposedGridFace(x, y, z, SensorFace.DOWN, 293.0, 0.0f, true, SensorMaterialProfile.METAL_ID));
        return faces;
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
        world.loadTerrainChunks(List.of(new com.verr1.simlib.core.world.LodTerrainChunk(
                worldId,
                chunkX,
                chunkZ,
                com.verr1.simlib.core.world.LodTerrainChunk.DEFAULT_CELL_SIZE,
                1L,
                List.of(new com.verr1.simlib.core.world.LodTerrainCell(
                        chunkX,
                        chunkZ,
                        Math.floorMod(gridX, 4),
                        gridY,
                        Math.floorMod(gridZ, 4),
                        com.verr1.simlib.core.world.LodTerrainCell.Type.SOLID,
                        1.0f,
                        1.0f,
                        1.0f,
                        gridY * com.verr1.simlib.core.world.LodTerrainChunk.DEFAULT_CELL_SIZE,
                        (gridY + 1) * com.verr1.simlib.core.world.LodTerrainChunk.DEFAULT_CELL_SIZE,
                        0.0f
                ))
        )));
    }

    private static com.verr1.simlib.core.radar.RadarPlatformState platform(String radarId, long timestamp) {
        return new com.verr1.simlib.core.radar.RadarPlatformState(
                radarId, "ownship", Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO, timestamp, timestamp / 1_000_000L
        );
    }

    private static Vec3d normalize(Vec3d value) {
        double length = Math.sqrt(value.x() * value.x() + value.y() * value.y() + value.z() * value.z());
        return new Vec3d(value.x() / length, value.y() / length, value.z() / length);
    }
}
