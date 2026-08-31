package com.verr1.simlib.core.lod;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.PassiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.PassiveRadarSeekerResult;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerResult;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetType;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Semi-active and passive (anti-radiation) seeker end-to-end tests over a LodWorld. */
class PassiveSeekerTest {
    private static final BodyBounds SHIP_BOUNDS = new BodyBounds(
            new Vec3d(-12.0, -4.0, -45.0),
            new Vec3d(12.0, 4.0, 45.0)
    );

    @Test
    void semiActiveHomesOnFireControlIllumination() {
        LodWorld world = worldWithShip("sarh-world",
                new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);

        // Fire control locks the ship first (produces the lockIllumination emission).
        var fc = world.updateFireControlRadar(new FireControlRadarRequest(
                platform("illuminator", 1_000_000_000L, Vec3d.ZERO),
                GameplayRadarProfile.navalFireControl(), "ship"));
        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, fc.mode());

        // SARH missile 800 m ahead of the illuminator, looking at the ship.
        RadarPlatformState seekerPlatform = platformAt(
                "sarh-1", new Vec3d(0.0, 0.0, 800.0), 1_100_000_000L);
        SemiActiveRadarSeekerResult tracked = world.updateSemiActiveRadarSeeker(
                new SemiActiveRadarSeekerRequest(
                        seekerPlatform, GameplayRadarProfile.semiActiveSeeker(), "ship"));

        assertEquals(GameplayRadarMode.SEEKER_TRACK, tracked.mode());
        assertEquals("ship", tracked.targetId());
        assertNotNull(tracked.targetDirection());
        assertTrue(tracked.targetDirection().z() > 0.9);
        assertEquals("illuminator", tracked.illuminatorRadarId());
    }

    @Test
    void semiActiveStaysBlindWithoutIlluminator() {
        LodWorld world = worldWithShip("sarh-dark-world",
                new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);

        // No fire-control lock: no illumination, SARH must not track.
        SemiActiveRadarSeekerResult result = world.updateSemiActiveRadarSeeker(
                new SemiActiveRadarSeekerRequest(
                        platform("sarh-dark", 1_000_000_000L, Vec3d.ZERO),
                        GameplayRadarProfile.semiActiveSeeker(), "ship"));

        assertEquals(GameplayRadarMode.LOST, result.mode());
        assertEquals("no illuminator", result.status());
        assertNull(result.track());
    }

    @Test
    void passiveSeekerHomesOntoEmitter() {
        LodWorld world = worldWithShip("passive-world",
                new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);

        // A fire-control radar illuminates the ship — that emission is the beacon.
        var fc = world.updateFireControlRadar(new FireControlRadarRequest(
                platform("hostile-radar", 1_000_000_000L, Vec3d.ZERO),
                GameplayRadarProfile.navalFireControl(), "ship"));
        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, fc.mode());

        // Anti-radiation missile 5 km out on the opposite side, pointing at the emitter.
        PassiveRadarSeekerResult result = world.updatePassiveRadarSeeker(
                new PassiveRadarSeekerRequest(
                        platformAt("harm-1", new Vec3d(0.0, 0.0, -5_000.0), 1_100_000_000L, "missile-1"),
                        GameplayRadarProfile.passiveSeeker(), "harm-1"));

        assertEquals(GameplayRadarMode.SEEKER_TRACK, result.mode());
        assertEquals("hostile-radar", result.emitterId());
        assertNotNull(result.targetDirection());
        // The missile homes onto the emitter origin (0,0,0), not the ship at (0,0,1200):
        // from the seeker at (0,0,-5000) the emitter is exactly +Z, the ship is slightly
        // off because of the emitter-ship separation — the direction must match +Z.
        assertTrue(Math.abs(result.targetDirection().x()) < 1.0e-9
                        && Math.abs(result.targetDirection().y()) < 1.0e-9
                        && result.targetDirection().z() > 0.99,
                "anti-radiation seeker must home onto the emitter: " + result.targetDirection());
    }

    @Test
    void passiveSeekerIgnoresFriendlyEmitters() {
        // A FRIEND-faction fire-control radar locks a hostile ship. Its illumination
        // emission carries faction FRIEND, so an anti-radiation missile must ignore it.
        LodWorld world = worldWithShip("passive-iff-world",
                new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);
        world.putRadarTargetAttributes("ownship", RadarTargetAttributes.of(
                TargetFaction.FRIEND, RadarTargetType.SHIP, 0.0));

        var fc = world.updateFireControlRadar(new FireControlRadarRequest(
                platformAt("friendly-radar", Vec3d.ZERO, 1_000_000_000L),
                GameplayRadarProfile.navalFireControl(), "ship"));
        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, fc.mode());

        PassiveRadarSeekerResult result = world.updatePassiveRadarSeeker(
                new PassiveRadarSeekerRequest(
                        platformAt("harm-iff", new Vec3d(0.0, 0.0, -5_000.0), 1_100_000_000L, "missile-iff"),
                        GameplayRadarProfile.passiveSeeker(), "harm-iff"));

        assertEquals(GameplayRadarMode.LOST, result.mode());
        assertEquals("no emitter in cone", result.status());
        assertNull(result.emitterId());
    }

    @Test
    void semiActiveCoastsWhenIlluminationDrops() {
        LodWorld world = worldWithShip("sarh-coast-world",
                new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);

        world.updateFireControlRadar(new FireControlRadarRequest(
                platform("illuminator", 1_000_000_000L, Vec3d.ZERO),
                GameplayRadarProfile.navalFireControl(), "ship"));

        RadarPlatformState seekerPlatform = platformAt(
                "sarh-coast", new Vec3d(0.0, 0.0, 800.0), 1_100_000_000L);
        SemiActiveRadarSeekerResult tracked = world.updateSemiActiveRadarSeeker(
                new SemiActiveRadarSeekerRequest(
                        seekerPlatform, GameplayRadarProfile.semiActiveSeeker(), "ship"));
        assertEquals(GameplayRadarMode.SEEKER_TRACK, tracked.mode());

        // Remove the target so the fire control breaks lock (no more illumination).
        world.removePhysicalEntity("ship");
        SemiActiveRadarSeekerResult coast = world.updateSemiActiveRadarSeeker(
                new SemiActiveRadarSeekerRequest(
                        platformAt("sarh-coast", new Vec3d(0.0, 0.0, 800.0), 1_200_000_000L),
                        GameplayRadarProfile.semiActiveSeeker(), "ship"));

        assertEquals(GameplayRadarMode.COAST, coast.mode());
        assertTrue(coast.track().coasting());
    }

    private static LodWorld worldWithShip(String worldId, Vec3d position, Vec3d velocity) {
        LodWorld world = new LodWorld(worldId, 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                SHIP_BOUNDS,
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, velocity, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature("ship", RadarSignature.uniform(800.0));
        world.putRadarTargetAttributes("ship", RadarTargetAttributes.of(
                TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.7));
        return world;
    }

    private static RadarPlatformState platform(String radarId, long timestamp, Vec3d velocity) {
        return platformAt(radarId, Vec3d.ZERO, timestamp);
    }

    private static RadarPlatformState platformAt(String radarId, Vec3d origin, long timestamp) {
        return platformAt(radarId, origin, timestamp, "ownship");
    }

    private static RadarPlatformState platformAt(
            String radarId, Vec3d origin, long timestamp, String sourceEntityId) {
        return new RadarPlatformState(
                radarId, sourceEntityId, origin,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO, timestamp, timestamp / 1_000_000L
        );
    }
}
