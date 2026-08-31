package com.verr1.simlib.core.lod;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarEcho;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarScattering;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarExtendedTargetCellTest {
    @Test
    void targetLocalDepthBufferKeepsOnlyFrontOverlappingSurface() {
        LodWorld frontOnly = new LodWorld("radar-self-front", 4.0, () -> {});
        LodWorld frontAndRear = new LodWorld("radar-self-layered", 4.0, () -> {});
        frontOnly.putPhysicalEntity(layeredTarget("layered", false));
        frontAndRear.putPhysicalEntity(layeredTarget("layered", true));

        RadarEcho front = echo(frontOnly.queryRadar(query(
                "self-front", new Vec3d(0.0, 0.0, 1.0), 500.0, 0.03
        )), "layered");
        RadarEcho layered = echo(frontAndRear.queryRadar(query(
                "self-layered", new Vec3d(0.0, 0.0, 1.0), 500.0, 0.03
        )), "layered");

        assertEquals(front.effectiveCrossSection(), layered.effectiveCrossSection(), 1.0e-6,
                "a rear surface on the same target-local sightline must be self-occluded");
        assertEquals(front.extentCells().size(), layered.extentCells().size());
    }

    @Test
    void localExternalBlockerRemovesOnlyPartOfContinuousHull() {
        LodWorld clearWorld = new LodWorld("radar-continuous-clear", 4.0, () -> {});
        LodWorld blockedWorld = new LodWorld("radar-continuous-blocked", 4.0, () -> {});
        clearWorld.putPhysicalEntity(continuousBroadsideHull("ship"));
        blockedWorld.putPhysicalEntity(continuousBroadsideHull("ship"));
        blockedWorld.putPhysicalEntity(blocker());
        RadarQuery query = query(
                "continuous-hull", new Vec3d(0.0, 0.0, 1.0), 500.0, 0.03
        );

        RadarEcho clear = echo(clearWorld.queryRadar(query), "ship");
        RadarEcho blocked = echo(blockedWorld.queryRadar(query), "ship");

        assertTrue(clear.extentCells().size() >= 4, clear.extentCells().toString());
        assertFalse(blocked.extentCells().isEmpty());
        assertTrue(blocked.receivedPower() < clear.receivedPower(),
                "the blocker must remove the covered hull cells");
        assertTrue(blocked.receivedPower() > 0.0,
                "uncovered hull cells must keep the vessel detectable");
        assertTrue(blocked.visibleFraction() > 0.0 && blocked.visibleFraction() < 1.0,
                "visibility must be partial rather than an entity-wide boolean");
    }

    @Test
    void centroidTwoPathNullDoesNotZeroTallExtendedTarget() {
        double wavelength = 3.0;
        double radarHeight = 10.0;
        double targetCenterHeight = 14.0;
        double nullRange = 2.0 * radarHeight * targetCenterHeight / wavelength;
        assertTrue(RadarScattering.twoPathFactor(
                radarHeight, targetCenterHeight, nullRange, wavelength, 0.55
        ) < 0.05, "fixture must place the target centroid near a two-path null");

        LodWorld world = new LodWorld("radar-cell-two-path", 4.0, () -> {});
        world.putPhysicalEntity(tallTarget("tall", nullRange, targetCenterHeight));
        loadGroundCell(world, "radar-cell-two-path", 0, -1, (int) Math.floor(nullRange / 4.0));
        RadarQuery query = query(
                "cell-two-path",
                normalize(new Vec3d(0.0, targetCenterHeight - radarHeight, nullRange)),
                300.0,
                wavelength,
                new Vec3d(0.5, radarHeight, 0.0)
        );

        RadarEcho echo = echo(world.queryRadar(query), "tall");
        assertTrue(echo.extentCells().size() >= 2, echo.extentCells().toString());
        assertTrue(echo.extentCells().stream().anyMatch(cell -> cell.directPower() > 0.0));
        assertTrue(echo.receivedPower() > 0.0,
                "different-height cells must not share the centroid's deep null");
    }

    private static PhysicalCubeEntity layeredTarget(String id, boolean includeRear) {
        List<ExposedGridFace> faces = new ArrayList<>();
        faces.add(face(0, 0, 0, SensorFace.NORTH));
        if (includeRear) {
            faces.add(face(0, 0, 10, SensorFace.NORTH));
        }
        BodyBounds bounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0), new Vec3d(1.0, 1.0, 11.0)
        );
        return physical(id, bounds, new Vec3d(0.0, 0.0, 100.0), faces, 16);
    }

    private static PhysicalCubeEntity continuousBroadsideHull(String id) {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int x = -30; x <= 30; x++) {
            faces.add(face(x, 0, 0, SensorFace.NORTH));
        }
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-30.0, 0.0, 0.0), new Vec3d(31.0, 1.0, 1.0)
        );
        return physical(id, bounds, new Vec3d(0.0, 5.0, 120.0), faces, 64);
    }

    private static PhysicalCubeEntity blocker() {
        return new PhysicalCubeEntity(
                "local-blocker", PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-8.0, -8.0, -1.0),
                        new Vec3d(8.0, 8.0, 1.0)
                ),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(-15.0, 5.0, 60.0), Matrix3d.IDENTITY,
                        Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1), List.of()
        );
    }

    private static PhysicalCubeEntity tallTarget(String id, double range, double centerHeight) {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int y = 0; y < 20; y++) {
            faces.add(face(0, y, 0, SensorFace.NORTH));
        }
        BodyBounds bounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0), new Vec3d(1.0, 20.0, 1.0)
        );
        return physical(id, bounds, new Vec3d(0.5, centerHeight, range), faces, 32);
    }

    private static PhysicalCubeEntity physical(
            String id,
            BodyBounds bounds,
            Vec3d worldCenter,
            List<ExposedGridFace> faces,
            int resolution
    ) {
        return new PhysicalCubeEntity(
                id, PhysicalCubeEntity.Type.PHYSICAL_BODY, bounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        worldCenter, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(resolution), faces
        );
    }

    private static ExposedGridFace face(int x, int y, int z, SensorFace face) {
        return new ExposedGridFace(
                x, y, z, face, 293.0, 0.0f, true,
                SensorMaterialProfile.METAL_ID
        );
    }

    private static RadarQuery query(
            String id,
            Vec3d forward,
            double maxRange,
            double wavelength
    ) {
        return query(id, forward, maxRange, wavelength, new Vec3d(0.0, 5.0, 0.0));
    }

    private static RadarQuery query(
            String id,
            Vec3d forward,
            double maxRange,
            double wavelength,
            Vec3d origin
    ) {
        RadarSensorProfile profile = new RadarSensorProfile(
                "extended-cell-test", true, 10_000_000.0, 0.0, 0.0,
                2.0, 0.0, 20.0, 0.18,
                512, 0, 0
        );
        return new RadarQuery(
                id, origin, normalize(forward), new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO,
                Math.toRadians(35.0), maxRange,
                100_000_000.0, 1.0, 1.0, wavelength,
                1.0e-12, 0.0, RadarWaveform.FMCW,
                8, 512, 3, "radar-platform", 0.5,
                profile, 0L,
                Math.toRadians(30.0), Math.toRadians(10.0)
        );
    }

    private static RadarEcho echo(RadarQueryResult result, String targetId) {
        return result.echoes().stream()
                .filter(candidate -> targetId.equals(candidate.targetId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(result));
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
                worldId, chunkX, chunkZ, LodTerrainChunk.DEFAULT_CELL_SIZE, 1L,
                List.of(new LodTerrainCell(
                        chunkX, chunkZ,
                        Math.floorMod(gridX, 4), gridY, Math.floorMod(gridZ, 4),
                        LodTerrainCell.Type.SOLID,
                        1.0f, 1.0f, 1.0f,
                        gridY * LodTerrainChunk.DEFAULT_CELL_SIZE,
                        (gridY + 1) * LodTerrainChunk.DEFAULT_CELL_SIZE,
                        0.0f
                ))
        )));
    }

    private static Vec3d normalize(Vec3d value) {
        double length = Math.sqrt(value.x() * value.x()
                + value.y() * value.y() + value.z() * value.z());
        return new Vec3d(value.x() / length, value.y() / length, value.z() / length);
    }
}
