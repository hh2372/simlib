package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetType;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Closed-loop SARH and anti-radiation guidance: the missile flies SimMissile physics and
 * homes purely on its seeker output, proving the full chain end-to-end.
 */
class SarhAndPassiveGuidanceTest {
    private static final BodyBounds SHIP_BOUNDS = new BodyBounds(
            new Vec3d(-12.0, -4.0, -45.0),
            new Vec3d(12.0, 4.0, 45.0)
    );

    @Test
    void sarhMissileHitsIlluminatedShip() {
        LodWorld world = worldWithShip("sarh-guidance", new Vec3d(0.0, 0.0, 5_000.0));
        LodSarhSeeker seeker = new LodSarhSeeker(
                "m-sarh-seeker", RadarSeekerConfig.semiActive(), world::updateSemiActiveRadarSeeker);
        seeker.setDesignatedTargetId("ship");
        SimMissile missile = new SimMissile(
                "m-sarh", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 300.0, 120.0);
        VesselSnapshot vessel = vesselSnapshot("ship", 5_000.0);

        long now = 0L;
        double dt = 0.1;
        long fcInterval = 300_000_000L;
        long nextFc = 0L;
        while (missile.state() == MissileState.FLYING && now < 60_000_000_000L) {
            // The launcher keeps its fire-control lock on the ship (the illumination leg).
            if (now >= nextFc) {
                world.updateFireControlRadar(new FireControlRadarRequest(
                        new RadarPlatformState("illuminator", "ownship", Vec3d.ZERO,
                                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                                Vec3d.ZERO, now, now / 1_000_000L),
                        GameplayRadarProfile.navalFireControl(), "ship"));
                nextFc = now + fcInterval;
            }
            RadarPlatformState platform = new RadarPlatformState(
                    "m-sarh-seeker", null, missile.position(), missile.direction(),
                    new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO, now, now / 1_000_000L);
            MissileSeekerFrame frame = seeker.toMissileFrame(
                    seeker.update(platform, now), SeekerKind.SARH);
            missile.step(now, dt, frame, List.of(vessel), null);
            now += (long) (dt * 1_000_000_000L);
        }

        assertEquals(MissileState.HIT, missile.state());
        assertEquals("ship", missile.hitVesselId());
    }

    @Test
    void passiveMissileHitsEmittingRadarShip() {
        // The "ship" is the emitter's host: its radar antenna emits, so the anti-radiation
        // missile homes onto the ship itself (host resolution), not a separate target.
        LodWorld world = new LodWorld("passive-guidance", 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "radar-ship", PhysicalCubeEntity.Type.PHYSICAL_BODY,
                SHIP_BOUNDS,
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 5_000.0), Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1), List.of()));
        world.putRadarSignature("radar-ship", RadarSignature.uniform(800.0));
        world.putRadarTargetAttributes("radar-ship", RadarTargetAttributes.of(
                TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.7));

        LodPassiveRadarSeeker seeker = new LodPassiveRadarSeeker(
                "m-harm-seeker", RadarSeekerConfig.passive(), world::updatePassiveRadarSeeker);
        SimMissile missile = new SimMissile(
                "m-harm", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 300.0, 120.0);
        VesselSnapshot vessel = vesselSnapshot("radar-ship", 5_000.0);

        long now = 0L;
        double dt = 0.1;
        long fcInterval = 300_000_000L;
        long nextFc = 0L;
        while (missile.state() == MissileState.FLYING && now < 60_000_000_000L) {
            // The hostile ship's own fire-control radar keeps pinging (it's the beacon);
            // for the test it locks a distant decoy target so lockIllumination stays set.
            if (now >= nextFc) {
                world.putRadarSignature("far-decoy", RadarSignature.uniform(50.0));
                world.putPhysicalEntity(new PhysicalCubeEntity(
                        "far-decoy", PhysicalCubeEntity.Type.PHYSICAL_BODY,
                        SHIP_BOUNDS,
                        BodyTransformSnapshot.fromRotationMatrix(
                                new Vec3d(0.0, 0.0, 8_000.0), Matrix3d.IDENTITY,
                                Vec3d.ZERO, Vec3d.ZERO),
                        SixFaceSignalTexture.blank(1), List.of()));
                world.updateFireControlRadar(new FireControlRadarRequest(
                        new RadarPlatformState("radar-ship-fc", "radar-ship",
                                new Vec3d(0.0, 0.0, 5_000.0),
                                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                                Vec3d.ZERO, now, now / 1_000_000L),
                        GameplayRadarProfile.navalFireControl(), "far-decoy"));
                nextFc = now + fcInterval;
            }
            RadarPlatformState platform = new RadarPlatformState(
                    "m-harm-seeker", null, missile.position(), missile.direction(),
                    new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO, now, now / 1_000_000L);
            MissileSeekerFrame frame = seeker.toMissileFrame(
                    seeker.update(platform, now), SeekerKind.PASSIVE);
            missile.step(now, dt, frame, List.of(vessel), null);
            now += (long) (dt * 1_000_000_000L);
        }

        assertEquals(MissileState.HIT, missile.state());
        assertEquals("radar-ship", missile.hitVesselId());
    }

    @Test
    void radarSeekerNoiseIsDeterministicAndNonZero() {
        Vec3d base = new Vec3d(0.0, 0.0, 1.0);
        Vec3d noisy1 = SeekerAngleNoise.apply(base, "s-1", 1_000_000L, SeekerAngleNoise.DEFAULT_AMPLITUDE_RADIANS);
        Vec3d noisy2 = SeekerAngleNoise.apply(base, "s-1", 1_000_000L, SeekerAngleNoise.DEFAULT_AMPLITUDE_RADIANS);
        Vec3d noisy3 = SeekerAngleNoise.apply(base, "s-1", 2_000_000L, SeekerAngleNoise.DEFAULT_AMPLITUDE_RADIANS);

        assertEquals(noisy1, noisy2, "same tick must reproduce the same noise");
        assertTrue(Math.abs(noisy1.x()) + Math.abs(noisy1.y()) > 1.0e-9,
                "noise must be nonzero: " + noisy1);
        // Successive ticks decorrelate.
        assertTrue(!noisy1.equals(noisy3), "different ticks must decorrelate");
        // Amplitude is small (well under a degree).
        double angle = Math.acos(Math.min(1.0, noisy1.z()));
        assertTrue(angle < Math.toRadians(0.5), "noise must stay small: " + angle);
    }

    private static LodWorld worldWithShip(String worldId, Vec3d position) {
        LodWorld world = new LodWorld(worldId, 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship", PhysicalCubeEntity.Type.PHYSICAL_BODY, SHIP_BOUNDS,
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1), List.of()));
        world.putRadarSignature("ship", RadarSignature.uniform(800.0));
        world.putRadarTargetAttributes("ship", RadarTargetAttributes.of(
                TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.7));
        return world;
    }

    private static VesselSnapshot vesselSnapshot(String id, double zCenter) {
        return new VesselSnapshot(
                id,
                new Vec3d(-12.0, -4.0, zCenter - 45.0),
                new Vec3d(12.0, 4.0, zCenter + 45.0));
    }
}
