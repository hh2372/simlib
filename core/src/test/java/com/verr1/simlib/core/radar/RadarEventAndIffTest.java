package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.event.RwrAlertEvent;
import com.verr1.simlib.core.event.SimlibEvent;
import com.verr1.simlib.core.event.SimlibEventBus;
import com.verr1.simlib.core.event.WeaponResolveEvent;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Event bus, cancellable weapon hook and pluggable IFF policy tests. The bus tests pin the
 * capture-now/drain-later contract; the world-level tests pin edge semantics (events fire on
 * transitions, not per evaluation) and the custom-policy injection path.
 */
class RadarEventAndIffTest {

    private static LodWorld newWorld() {
        return new LodWorld("event-test", 4.0, () -> {
        });
    }

    private static RadarTargetState hostileTarget(String id) {
        return new RadarTargetState(
                id, new Vec3d(100.0, 0.0, 0.0), Vec3d.ZERO, 10.0, 50.0, false,
                RadarTargetAttributes.of(TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.5)
        );
    }

    private static RadarTargetState friendlyTarget(String id) {
        return new RadarTargetState(
                id, new Vec3d(100.0, 0.0, 0.0), Vec3d.ZERO, 10.0, 50.0, false,
                RadarTargetAttributes.of(TargetFaction.FRIEND, RadarTargetType.SHIP, 0.0)
        );
    }

    private static RadarPlatformState platform(String radarId, long now) {
        return new RadarPlatformState(
                radarId, null, Vec3d.ZERO, new Vec3d(1.0, 0.0, 0.0),
                new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO, now, 0L
        );
    }

    // ---------------------------------------------------------------- event bus

    @Test
    void busDeliversInFifoOrderAndClears() {
        SimlibEventBus bus = new SimlibEventBus();
        WeaponResolveEvent first = new WeaponResolveEvent(
                "w", 1L, "a", "t", RadarWeaponState.IMPACT);
        WeaponResolveEvent second = new WeaponResolveEvent(
                "w", 2L, "b", "t", RadarWeaponState.MISS);
        assertTrue(bus.emit(first));
        assertTrue(bus.emit(second));
        assertEquals(2, bus.pendingEvents());

        List<SimlibEvent> drained = new ArrayList<>();
        assertEquals(2, bus.drain(drained::add));
        assertEquals(List.of(first, second), drained);
        assertEquals(0, bus.pendingEvents());
        assertEquals(0, bus.drain(event -> {
        }));
    }

    @Test
    void busDropsAndCountsWhenFull() {
        SimlibEventBus bus = new SimlibEventBus(2);
        bus.emit(new WeaponResolveEvent("w", 1L, "a", null, RadarWeaponState.IMPACT));
        bus.emit(new WeaponResolveEvent("w", 2L, "b", null, RadarWeaponState.IMPACT));
        assertFalse(bus.emit(new WeaponResolveEvent(
                "w", 3L, "c", null, RadarWeaponState.IMPACT)));
        assertEquals(1, bus.droppedEvents());
        assertEquals(2, bus.drain(event -> {
        }));
    }

    // ---------------------------------------------------------------- weapon events + hook

    private static RadarLaunchRequest launchRequest(String weaponId, RadarTargetState target) {
        return new RadarLaunchRequest(
                weaponId, "fc-1", target.targetId(), target, true, 5.0);
    }

    @Test
    void finishEmitsWeaponResolveEvent() {
        LodWorld world = newWorld();
        world.launchRadarWeapon(launchRequest("w1", hostileTarget("ship-1")));
        world.finishRadarWeapon("w1", RadarWeaponState.IMPACT);

        List<SimlibEvent> events = new ArrayList<>();
        world.eventBus().drain(events::add);
        assertEquals(1, events.size());
        WeaponResolveEvent event = assertInstanceOf(
                WeaponResolveEvent.class, events.get(0));
        assertEquals("w1", event.weaponId());
        assertEquals("ship-1", event.targetId());
        assertEquals(RadarWeaponState.IMPACT, event.outcome());
    }

    @Test
    void canceledHookVetoesSettlementAndEvent() {
        LodWorld world = newWorld();
        world.launchRadarWeapon(launchRequest("w1", hostileTarget("ship-1")));
        AutoCloseable registration = world.hooks().onWeaponResolve(
                hook -> hook.setCanceled(true));

        RadarWeaponStatus status = world.finishRadarWeapon("w1", RadarWeaponState.IMPACT);
        assertEquals(RadarWeaponState.LAUNCHING, status.state());
        assertEquals(0, world.eventBus().drain(event -> {
        }));

        // A later uncanceled finish settles normally.
        try {
            registration.close();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        status = world.finishRadarWeapon("w1", RadarWeaponState.IMPACT);
        assertEquals(RadarWeaponState.IMPACT, status.state());
        assertEquals(1, world.eventBus().drain(event -> {
        }));
    }

    @Test
    void fuelExhaustionInsideGuidanceEmitsEvent() {
        LodWorld world = newWorld();
        RadarTargetState target = new RadarTargetState(
                "ship-1", new Vec3d(5_000.0, 0.0, 0.0), Vec3d.ZERO, 10.0, 50.0, false,
                RadarTargetAttributes.of(TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.5)
        );
        world.launchRadarWeapon(launchRequest("w1", target));
        // maximumFlightSeconds = 5: a guidance update 10 wall-clock seconds later exhausts
        // the weapon before any terminal-handoff distance check can fire.
        long later = System.nanoTime() + 10_000_000_000L;
        RadarWeaponStatus status = world.updateRadarWeapon(new RadarWeaponGuidanceUpdate(
                "w1", platform("fc-1", later), target, false, later));
        assertEquals(RadarWeaponState.FUEL_EXHAUSTED, status.state());

        List<SimlibEvent> events = new ArrayList<>();
        world.eventBus().drain(events::add);
        assertEquals(1, events.size());
        WeaponResolveEvent event = assertInstanceOf(
                WeaponResolveEvent.class, events.get(0));
        assertEquals(RadarWeaponState.FUEL_EXHAUSTED, event.outcome());
    }

    // ---------------------------------------------------------------- IFF policy

    @Test
    void defaultPolicyRejectsFriendlyLaunch() {
        LodWorld world = newWorld();
        RadarLaunchResult result = world.launchRadarWeapon(
                launchRequest("w1", friendlyTarget("ally-1")));
        assertFalse(result.allowed());
    }

    /** Allow-all policy: every target lockable, no emitter friendly, every emitter a threat. */
    private static final IffPolicy ALLOW_ALL = new IffPolicy() {
        @Override
        public boolean isLockable(RadarTargetState target) {
            return target != null;
        }

        @Override
        public boolean isFriendlyEmitter(TargetFaction receiver, TargetFaction emitter) {
            return false;
        }

        @Override
        public boolean isThreatEmitter(RadarEmission emission) {
            return true;
        }
    };

    @Test
    void customPolicyPermitsFriendlyLaunch() {
        LodWorld world = newWorld();
        world.setIffPolicy(ALLOW_ALL);
        RadarLaunchResult result = world.launchRadarWeapon(
                launchRequest("w1", friendlyTarget("ally-1")));
        assertTrue(result.allowed());
    }

    // ---------------------------------------------------------------- RWR alert edges

    private static void putReceiver(LodWorld world, String receiverId) {
        world.putRadarRwrReceiverMarker(new RadarRwrReceiverMarker(
                receiverId, null,
                new Vec3d(100.0, 0.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                RadarRwrReceiverMarker.DEFAULT_SENSITIVITY_POWER,
                RadarRwrReceiverMarker.DEFAULT_MIN_WAVELENGTH,
                RadarRwrReceiverMarker.DEFAULT_MAX_WAVELENGTH,
                TargetFaction.HOSTILE, true, 0L
        ));
    }

    private static RadarEmission hostileEmission(String radarId, long now) {
        return new RadarEmission(
                radarId, Vec3d.ZERO, new Vec3d(1.0, 0.0, 0.0),
                1.0, 0.03, RadarOperatingMode.SRC, false,
                RadarEmission.DEFAULT_BEAM_HALF_ANGLE_RADIANS,
                TargetFaction.UNKNOWN, null, now
        );
    }

    @Test
    void rwrAlertFiresOnEdgesOnly() {
        LodWorld world = newWorld();
        putReceiver(world, "ant-1");
        long now = 1_000_000_000L;
        world.recordRadarEmission(hostileEmission("radar-1", now));

        // First evaluation: one RAISED edge.
        List<RadarRwrAlert> alerts = world.updateRadarRwrAlerts("ant-1", now);
        assertEquals(1, alerts.size());
        assertTrue(alerts.get(0).alerted());
        List<SimlibEvent> events = new ArrayList<>();
        world.eventBus().drain(events::add);
        assertEquals(1, events.size());
        RwrAlertEvent raised = assertInstanceOf(RwrAlertEvent.class, events.get(0));
        assertEquals(RwrAlertEvent.Phase.RAISED, raised.phase());
        assertEquals("radar-1", raised.emitterRadarId());
        assertEquals("ant-1", raised.receiverId());

        // Sustained illumination: still ALERTED, no new event.
        world.updateRadarRwrAlerts("ant-1", now);
        assertEquals(0, world.eventBus().drain(event -> {
        }));

        // Antenna removed: one CLEARED edge.
        world.removeRadarRwrReceiverMarker("ant-1");
        world.updateRadarRwrAlerts("ant-1", now);
        events.clear();
        world.eventBus().drain(events::add);
        assertEquals(1, events.size());
        RwrAlertEvent cleared = assertInstanceOf(RwrAlertEvent.class, events.get(0));
        assertEquals(RwrAlertEvent.Phase.CLEARED, cleared.phase());
        assertEquals("radar-1", cleared.emitterRadarId());
    }

    @Test
    void customIffPolicySuppressesFriendlyRwrVerdict() {
        LodWorld world = newWorld();
        putReceiver(world, "ant-1");
        long now = 1_000_000_000L;
        // Same non-UNKNOWN faction on both sides: default policy -> FRIENDLY_EMITTER.
        world.recordRadarEmission(new RadarEmission(
                "radar-1", Vec3d.ZERO, new Vec3d(1.0, 0.0, 0.0),
                1.0, 0.03, RadarOperatingMode.SRC, false,
                RadarEmission.DEFAULT_BEAM_HALF_ANGLE_RADIANS,
                TargetFaction.HOSTILE, null, now
        ));
        List<RadarRwrAlert> alerts = world.updateRadarRwrAlerts("ant-1", now);
        assertEquals(RadarRwrAlert.Verdict.FRIENDLY_EMITTER, alerts.get(0).verdict());

        // A policy declaring everyone hostile lets the same emission alert.
        world.setIffPolicy(ALLOW_ALL);
        alerts = world.updateRadarRwrAlerts("ant-1", now);
        assertEquals(RadarRwrAlert.Verdict.ALERTED, alerts.get(0).verdict());
    }
}
