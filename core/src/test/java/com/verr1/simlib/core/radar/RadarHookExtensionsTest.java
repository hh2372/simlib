package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.event.RadarLockEvent;
import com.verr1.simlib.core.event.SimlibEvent;
import com.verr1.simlib.core.event.WeaponResolveEvent;
import com.verr1.simlib.core.event.WeaponResolveHook;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Extended interception-hook tests: the cancellable pre-commit lock hook (fire control and
 * active seeker), the pre-launch permission hook, fail-open dispatch for throwing
 * listeners, and the weapon-resolve outcome rewrite + event payload propagation.
 */
class RadarHookExtensionsTest {

    private static LodWorld newWorld(String worldId) {
        return new LodWorld(worldId, 4.0, () -> {
        });
    }

    private static void putShip(LodWorld world, Vec3d position, Vec3d velocity) {
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-12.0, -4.0, -45.0),
                        new Vec3d(12.0, 4.0, 45.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, velocity, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                List.of()));
        world.putRadarSignature("ship", RadarSignature.uniform(800.0));
    }

    private static RadarPlatformState platform(String radarId, long timestamp, Vec3d velocity) {
        return new RadarPlatformState(
                radarId, "ownship", Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                velocity, timestamp, timestamp / 1_000_000L);
    }

    private static FireControlRadarRequest fireControlRequest(String radarId, long now) {
        return new FireControlRadarRequest(
                platform(radarId, now, Vec3d.ZERO),
                GameplayRadarProfile.navalFireControl(), "ship");
    }

    private static ActiveRadarSeekerRequest seekerRequest(String seekerId, long now) {
        return new ActiveRadarSeekerRequest(
                platform(seekerId, now, new Vec3d(0.0, 0.0, 400.0)),
                GameplayRadarProfile.activeMissileSeeker(), "ship");
    }

    private static RadarTargetState hostileTarget(String id) {
        return new RadarTargetState(
                id, new Vec3d(100.0, 0.0, 0.0), Vec3d.ZERO, 10.0, 50.0, false,
                RadarTargetAttributes.of(TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.5));
    }

    private static RadarLaunchRequest launchRequest(String weaponId, RadarTargetState target) {
        return new RadarLaunchRequest(
                weaponId, "fc-1", target.targetId(), target, true, 5.0);
    }

    private static void close(AutoCloseable registration) {
        try {
            registration.close();
        } catch (Exception error) {
            throw new RuntimeException(error);
        }
    }

    private static List<SimlibEvent> drain(LodWorld world) {
        List<SimlibEvent> events = new ArrayList<>();
        world.eventBus().drain(events::add);
        return events;
    }

    // ---------------------------------------------------------------- lock veto

    @Test
    void fireControlLockVetoSuppressesCommitEventAndUplink() {
        LodWorld world = newWorld("fc-veto-world");
        putShip(world, new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);
        AutoCloseable registration = world.hooks().onRadarLock(hook -> hook.setCanceled(true));

        FireControlRadarResult vetoed = world.updateFireControlRadar(
                fireControlRequest("fc-1", 1_000_000_000L));
        assertEquals(GameplayRadarMode.SEARCH, vetoed.mode());
        assertNull(vetoed.targetId());
        assertNull(vetoed.track());
        assertNull(vetoed.targetDirection());
        assertTrue(vetoed.status().contains("lock vetoed"));
        // No lock edge event, no data-link uplink, emission recorded as non-locking.
        assertEquals(0, drain(world).size());
        assertTrue(world.radarDataLinkLatest("ship", 2_000_000_000L).isEmpty());
        List<RadarEmission> emissions = world.radarEmissions(2_000_000_000L);
        assertEquals(1, emissions.size());
        assertFalse(emissions.get(0).lockIllumination());

        // Once the veto is removed the next update locks normally and fires ACQUIRED.
        close(registration);
        FireControlRadarResult locked = world.updateFireControlRadar(
                fireControlRequest("fc-1", 1_100_000_000L));
        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, locked.mode());
        List<SimlibEvent> events = drain(world);
        assertEquals(1, events.size());
        RadarLockEvent lock = assertInstanceOf(RadarLockEvent.class, events.get(0));
        assertEquals(RadarLockEvent.Phase.ACQUIRED, lock.phase());
        assertEquals("ship", lock.targetId());
        assertEquals("fc-1", lock.radarId());
    }

    @Test
    void activeSeekerLockVetoStripsDirectionAndEvent() {
        LodWorld world = newWorld("seeker-veto-world");
        putShip(world, new Vec3d(250.0, 0.0, 5_000.0), new Vec3d(10.0, 0.0, -15.0));
        AutoCloseable registration = world.hooks().onRadarLock(hook -> hook.setCanceled(true));

        ActiveRadarSeekerResult vetoed = world.updateActiveRadarSeeker(
                seekerRequest("seeker-1", 1_000_000_000L));
        assertEquals(GameplayRadarMode.SEEKER_SEARCH, vetoed.mode());
        assertNull(vetoed.lockedTargetId());
        assertNull(vetoed.track());
        assertNull(vetoed.targetDirection());
        assertEquals(0, drain(world).size());
        List<RadarEmission> emissions = world.radarEmissions(2_000_000_000L);
        assertEquals(1, emissions.size());
        assertFalse(emissions.get(0).lockIllumination());

        close(registration);
        ActiveRadarSeekerResult locked = world.updateActiveRadarSeeker(
                seekerRequest("seeker-1", 1_100_000_000L));
        assertEquals(GameplayRadarMode.SEEKER_TRACK, locked.mode());
        assertEquals("ship", locked.lockedTargetId());
        assertEquals(1, drain(world).size());
    }

    @Test
    void vetoedLockDoesNotOscillateEvents() {
        LodWorld world = newWorld("fc-veto-quiet-world");
        putShip(world, new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);
        world.hooks().onRadarLock(hook -> hook.setCanceled(true));

        // Two consecutive vetoed updates: the controller re-acquires each time but no
        // ACQUIRED/LOST edge pair may ever reach the bus.
        world.updateFireControlRadar(fireControlRequest("fc-1", 1_000_000_000L));
        world.updateFireControlRadar(fireControlRequest("fc-1", 1_100_000_000L));
        assertEquals(0, drain(world).size());
    }

    // ---------------------------------------------------------------- launch hook

    @Test
    void launchHookVetoesAdmissionWithReason() {
        LodWorld world = newWorld("launch-veto-world");
        AutoCloseable registration = world.hooks().onRadarLaunch(
                hook -> hook.cancel("protected target"));

        RadarLaunchResult denied = world.launchRadarWeapon(
                launchRequest("w1", hostileTarget("ship-1")));
        assertFalse(denied.allowed());
        assertEquals("protected target", denied.reason());
        assertTrue(world.radarWeaponStatuses().isEmpty());

        close(registration);
        RadarLaunchResult allowed = world.launchRadarWeapon(
                launchRequest("w1", hostileTarget("ship-1")));
        assertTrue(allowed.allowed());
        assertEquals(1, world.radarWeaponStatuses().size());
    }

    // ---------------------------------------------------------------- fail-open dispatch

    @Test
    void throwingHookListenersFailOpen() {
        LodWorld world = newWorld("fail-open-world");
        putShip(world, new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);
        world.hooks().onRadarLaunch(hook -> {
            throw new RuntimeException("boom");
        });
        world.hooks().onRadarLock(hook -> {
            throw new RuntimeException("boom");
        });

        // A throwing launch listener never vetoes; the built-in chain admits the launch.
        RadarLaunchResult allowed = world.launchRadarWeapon(
                launchRequest("w1", hostileTarget("ship-1")));
        assertTrue(allowed.allowed());

        // A throwing lock listener never vetoes; the lock commits and the event fires.
        FireControlRadarResult locked = world.updateFireControlRadar(
                fireControlRequest("fc-1", 1_000_000_000L));
        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, locked.mode());
        assertEquals(1, drain(world).size());
    }

    // ---------------------------------------------------------------- resolve rewrite + payload

    @Test
    void weaponResolveHookRewritesOutcomeAndPropagatesPayload() {
        LodWorld world = newWorld("rewrite-world");
        world.launchRadarWeapon(launchRequest("w1", hostileTarget("ship-1")));
        Object payload = new Object();
        world.hooks().onWeaponResolve(hook -> {
            hook.setOutcome(RadarWeaponState.MISS);
            hook.attachPayload(payload);
        });

        RadarWeaponStatus status = world.finishRadarWeapon("w1", RadarWeaponState.IMPACT);
        assertEquals(RadarWeaponState.MISS, status.state());

        List<SimlibEvent> events = drain(world);
        assertEquals(1, events.size());
        WeaponResolveEvent event = assertInstanceOf(WeaponResolveEvent.class, events.get(0));
        assertEquals(RadarWeaponState.MISS, event.outcome());
        assertSame(payload, event.payload());
    }

    @Test
    void weaponResolveEventLegacyConstructorHasNullPayload() {
        WeaponResolveEvent event = new WeaponResolveEvent(
                "w", 1L, "a", "t", RadarWeaponState.IMPACT);
        assertNull(event.payload());
    }

    @Test
    void resolveHookRejectsNonTerminalRewrite() {
        WeaponResolveHook hook = new WeaponResolveHook(
                "w", "w1", "t", RadarWeaponState.IMPACT, 0L);
        assertThrows(IllegalArgumentException.class,
                () -> hook.setOutcome(RadarWeaponState.LAUNCHING));
        assertThrows(IllegalArgumentException.class,
                () -> hook.setOutcome(RadarWeaponState.TERMINAL));
    }
}
