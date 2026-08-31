package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidanceSeekerAndMissileTest {
    private static final BodyBounds SHIP_BOUNDS = new BodyBounds(
            new Vec3d(-12.0, -4.0, -45.0),
            new Vec3d(12.0, 4.0, 45.0)
    );

    @Test
    void radarSeekerOutputsRawBearingAndMissileFliesIntoTarget(@TempDir Path tempDir) {
        LodWorld world = worldWithShip("guidance-radar-world", new Vec3d(0.0, 0.0, 5_000.0));
        LodRadarSeeker seeker = new LodRadarSeeker(
                "m-1-seeker", RadarSeekerConfig.defaults(), world::updateActiveRadarSeeker
        );
        SimMissile missile = new SimMissile(
                "m-1", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 300.0, 120.0
        );
        MissileRunRecorder recorder = new MissileRunRecorder(
                "m-1", SeekerKind.RADAR, Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 0L
        );
        VesselSnapshot vessel = new VesselSnapshot(
                "ship",
                new Vec3d(-12.0, -4.0, 5_000.0 - 45.0),
                new Vec3d(12.0, 4.0, 5_000.0 + 45.0)
        );

        long now = 0L;
        double dt = 0.1;
        while (missile.state() == MissileState.FLYING && now < 60_000_000_000L) {
            RadarPlatformState platform = new RadarPlatformState(
                    "m-1-seeker", null, missile.position(), missile.direction(),
                    new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO, now, now / 1_000_000L
            );
            RadarSeekerOutput output = seeker.update(platform, now);
            MissileSeekerFrame frame = seeker.toMissileFrame(output);
            recorder.recordFrame(now, missile.position(), missile.direction(), frame,
                    Map.of("ship", new Vec3d(0.0, 0.0, 5_000.0)));
            missile.step(now, dt, frame, List.of(vessel), recorder::recordEvent);
            now += (long) (dt * 1_000_000_000L);
        }

        assertEquals(MissileState.HIT, missile.state());
        assertEquals("ship", missile.hitVesselId());
        assertNotNull(missile.hitPoint());

        recorder.finish(new MissileOutcome(
                true, missile.hitVesselId(), missile.endNanos(), missile.hitPoint(),
                MissileOutcome.MissReason.NONE, missile.minApproachMeters(),
                missile.closestVesselId(), missile.endNanos(), 0
        ));
        Path file = recorder.writeJson(tempDir);
        assertTrue(Files.exists(file));
        String json = recorder.toJson();
        assertTrue(json.contains("\"hit\":true"));
        assertTrue(json.contains("\"hitVesselId\":\"ship\""));
        assertTrue(json.contains("\"seekerKind\":\"RADAR\""));
        assertTrue(json.contains("\"frames\":["));
    }

    @Test
    void missileSteersBySeekerDirectionNotTargetIdentity() {
        SimMissile missile = new SimMissile(
                "m-seeker-driven", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 100.0, 60.0
        );
        // The true target sits 1 km to +X, well off the missile's initial heading.
        VesselSnapshot target = new VesselSnapshot(
                "target", new Vec3d(990.0, -1.0, -1.0), new Vec3d(1010.0, 1.0, 1.0)
        );
        // The seeker reports a locked target but points +Z (its own measurement), not +X.
        MissileSeekerFrame frame = new MissileSeekerFrame(
                SeekerKind.RADAR, true, new Vec3d(0.0, 0.0, 1.0), "target", 0.9, "TRACKING"
        );
        missile.step(0L, 1.0, frame, List.of(target), null);
        // The missile must follow the seeker's direction, not the target's true position:
        // ID/truth tracking would turn toward +X; it must instead keep flying +Z.
        assertEquals(0.0, missile.direction().x(), 1.0e-9);
        assertEquals(1.0, missile.direction().z(), 1.0e-9);
        assertEquals(0.0, missile.position().x(), 1.0e-9);
        assertEquals(100.0, missile.position().z(), 1.0e-9);
        assertEquals(MissileState.FLYING, missile.state());
    }

    @Test
    void missileKeepsHeadingWhenSeekerHasNoTarget() {
        SimMissile missile = new SimMissile(
                "m-2", Vec3d.ZERO, new Vec3d(1.0, 0.0, 0.0), 100.0, 60.0
        );
        missile.step(0L, 1.0, MissileSeekerFrame.none(SeekerKind.RADAR, "LOST"),
                List.of(), null);
        assertEquals(1.0, missile.direction().x(), 1.0e-9);
        assertEquals(0.0, missile.direction().z(), 1.0e-9);
        assertEquals(100.0, missile.position().x(), 1.0e-9);
        assertEquals(MissileState.FLYING, missile.state());
    }

    @Test
    void sweptCollisionCatchesFastMissileWithoutTunneling() {
        SimMissile missile = new SimMissile(
                "m-3", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 500.0, 60.0
        );
        // 5 m thin wall 12 m ahead; one frame travels 25 m and must still register the hit.
        VesselSnapshot wall = new VesselSnapshot(
                "wall", new Vec3d(-5.0, -5.0, 12.0), new Vec3d(5.0, 5.0, 17.0)
        );
        missile.step(0L, 0.05, MissileSeekerFrame.none(SeekerKind.RADAR, "SEARCH"),
                List.of(wall), null);
        assertEquals(MissileState.HIT, missile.state());
        assertEquals("wall", missile.hitVesselId());
        assertTrue(missile.hitPoint().z() <= 17.0 + 1.0e-9);
    }

    @Test
    void timeoutSettlesMissWithMissDistance() {
        SimMissile missile = new SimMissile(
                "m-4", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 100.0, 2.0
        );
        VesselSnapshot far = new VesselSnapshot(
                "far", new Vec3d(-1.0, -1.0, 900.0), new Vec3d(1.0, 1.0, 902.0)
        );
        for (long t = 0L; t <= 30L; t++) {
            missile.step(t * 100_000_000L, 0.1,
                    MissileSeekerFrame.none(SeekerKind.IR, "NO_SIGNAL"), List.of(far), null);
        }
        assertEquals(MissileState.MISS_TIMEOUT, missile.state());
        assertEquals("far", missile.closestVesselId());
        assertTrue(missile.minApproachMeters() > 600.0);
    }

    @Test
    void irSeekerSteersByRawRadianceCentroid() {
        // A hot raw-face block panel (900 K metal) inside the 5° FOV: the absolute
        // temperature gate must pass it and the centroid must steer toward it.
        LodWorld world = new LodWorld("guidance-ir-world", 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "hot-panel", PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.identity(new Vec3d(3.0, 0.0, 60.0)),
                SixFaceSignalTexture.blank(4),
                List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, 900.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                ))
        ));
        LodIrSeeker seeker = new LodIrSeeker(
                "m-5-seeker",
                new IrSeekerConfig(
                        16, Math.toRadians(5.0), 15_000.0,
                        1.0e-6, NO_NOISE_PROFILE, 16, 16, 0.05
                ),
                null, world::queryIrSeekerFrame
        );
        IrSeekerOutput output = seeker.update(
                Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0), 0L
        );
        assertTrue(output.hasTarget(),
                "a 900 K block face above the lock gate must light up the contrast matrix");
        assertTrue(output.targetDirection().z() > 0.99);
        assertTrue(output.targetDirection().x() > 0.02,
                "centroid must pull the direction toward the off-axis source, got "
                        + output.targetDirection().x());
        assertEquals("TRACKING", output.status());
    }

    @Test
    void irSeekerReportsNoSignalOnColdSky() {
        LodWorld world = new LodWorld("guidance-ir-cold", 4.0, () -> {});
        LodIrSeeker seeker = new LodIrSeeker(
                "m-6-seeker",
                new IrSeekerConfig(
                        16, Math.toRadians(5.0), 15_000.0,
                        1.0e-6, NO_NOISE_PROFILE, 16, 16, 0.05
                ),
                null, world::queryIrSeekerFrame
        );
        IrSeekerOutput output = seeker.update(
                Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0), 0L
        );
        assertFalse(output.hasTarget());
    }

    private static final com.verr1.simlib.core.infrared.IrSensorProfile NO_NOISE_PROFILE =
            new com.verr1.simlib.core.infrared.IrSensorProfile(
                    "guidance-test-no-noise", true,
                    com.verr1.simlib.core.infrared.IrBand.LWIR,
                    0.0, 2.0e-5, 240.0, 288.0, 285.0, 1.0e-3
            );

    private static LodWorld worldWithShip(String worldId, Vec3d position) {
        LodWorld world = new LodWorld(worldId, 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                SHIP_BOUNDS,
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature("ship", RadarSignature.uniform(800.0));
        return world;
    }
}
