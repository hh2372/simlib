package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarWeaponChainTest {
    @Test
    void launchUpdateTerminalAndSettlementCloseTheLoop() {
        RadarTargetState target = hostileTarget();
        RadarWeaponChain chain = new RadarWeaponChain();

        RadarLaunchResult launch = chain.requestLaunch(new RadarLaunchRequest(
                "missile-1",
                "launcher-radar",
                target.targetId(),
                target,
                true,
                60.0
        ));

        assertTrue(launch.allowed());
        assertEquals(RadarWeaponState.LAUNCHING, launch.state());

        long now = System.nanoTime();
        RadarWeaponStatus mid = chain.updateGuidance(new RadarWeaponGuidanceUpdate(
                "missile-1",
                platform(),
                target,
                false,
                now + 1_000_000_000L
        ));
        assertEquals(RadarWeaponState.MID_COURSE, mid.state());

        RadarWeaponStatus terminal = chain.updateGuidance(new RadarWeaponGuidanceUpdate(
                "missile-1",
                platform(),
                target,
                true,
                now + 2_000_000_000L
        ));
        assertEquals(RadarWeaponState.TERMINAL, terminal.state());
        assertTrue(terminal.handoff() != null);
        assertEquals(RadarTrackHandoffStatus.COMPLETE, terminal.handoff().status());

        RadarWeaponStatus impact = chain.finish("missile-1", RadarWeaponState.IMPACT);
        assertEquals(RadarWeaponState.IMPACT, impact.state());
    }

    @Test
    void launchWithoutFireControlLockIsRejected() {
        RadarTargetState target = hostileTarget();
        RadarWeaponChain chain = new RadarWeaponChain();
        RadarLaunchResult denied = chain.requestLaunch(new RadarLaunchRequest(
                "missile-unlocked",
                "launcher-radar",
                target.targetId(),
                target,
                false,
                60.0
        ));
        assertFalse(denied.allowed());
        assertTrue(denied.reason().contains("lock"));
        assertEquals(RadarWeaponState.IDLE, denied.state());
    }

    @Test
    void friendlyTargetAndFuelExhaustionAreRejected() {
        RadarTargetState friendly = new RadarTargetState(
                "friendly-ship",
                new Vec3d(0.0, 0.0, 300.0),
                Vec3d.ZERO,
                10.0,
                500.0,
                false,
                RadarTargetAttributes.of(
                        TargetFaction.FRIEND, RadarTargetType.SHIP, 0.1
                )
        );
        RadarWeaponChain chain = new RadarWeaponChain();
        RadarLaunchResult denied = chain.requestLaunch(new RadarLaunchRequest(
                "missile-friendly",
                "launcher-radar",
                friendly.targetId(),
                friendly,
                true,
                60.0
        ));
        assertFalse(denied.allowed());
        assertTrue(denied.reason().contains("friendly"));

        RadarTargetState target = hostileTarget();
        RadarLaunchResult launched = chain.requestLaunch(new RadarLaunchRequest(
                "missile-fuel",
                "launcher-radar",
                target.targetId(),
                target,
                true,
                2.0
        ));
        assertTrue(launched.allowed());
        RadarWeaponStatus exhausted = chain.updateGuidance(new RadarWeaponGuidanceUpdate(
                "missile-fuel",
                platform(),
                target,
                false,
                System.nanoTime() + 3_000_000_000L
        ));
        assertEquals(RadarWeaponState.FUEL_EXHAUSTED, exhausted.state());
    }

    @Test
    void rwrRaisesThreatForLockingCloseEmitterAndIgnoresWeakFarOne() {
        RadarRwrSensor sensor = new RadarRwrSensor();
        List<RadarEmission> emissions = List.of(
                new RadarEmission(
                        "hostile-search",
                        new Vec3d(0.0, 0.0, 1_000.0),
                        new Vec3d(0.0, 0.0, -1.0),
                        1.0e12,
                        0.03,
                        RadarOperatingMode.SRC,
                        1_000_000_000L
                ),
                new RadarEmission(
                        "hostile-acm",
                        new Vec3d(0.0, 0.0, 2_000.0),
                        new Vec3d(0.0, 0.0, -1.0),
                        1.0e12,
                        0.03,
                        RadarOperatingMode.ACM,
                        1_000_000_000L
                ),
                new RadarEmission(
                        "far-weak",
                        new Vec3d(0.0, 0.0, 60_000.0),
                        new Vec3d(0.0, 0.0, -1.0),
                        1.0,
                        0.03,
                        RadarOperatingMode.SRC,
                        1_000_000_000L
                )
        );

        List<RadarRwrWarning> warnings = sensor.update(
                emissions,
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                2_000_000_000L
        );

        assertEquals(2, warnings.size());
        assertTrue(warnings.stream().anyMatch(warning -> warning.radarId().equals("hostile-acm")
                && warning.lockSignal()));
        assertTrue(warnings.stream().noneMatch(warning -> warning.radarId().equals("far-weak")));
    }

    @Test
    void settledWeaponsArePrunedAfterRetentionWindow() {
        RadarTargetState target = hostileTarget();
        RadarWeaponChain chain = new RadarWeaponChain();
        long launchedAt = 1_000_000_000L;
        RadarLaunchResult launch = chain.requestLaunch(new RadarLaunchRequest(
                "missile-1",
                "launcher-radar",
                target.targetId(),
                target,
                true,
                60.0
        ), launchedAt);
        assertTrue(launch.allowed());
        chain.finish("missile-1", RadarWeaponState.IMPACT, launchedAt + 1_000_000_000L);
        assertTrue(chain.statuses().stream().anyMatch(s -> s.weaponId().equals("missile-1")));

        assertEquals(0, chain.pruneCompleted(launchedAt + 5_000_000_000L));
        assertTrue(chain.statuses().stream().anyMatch(s -> s.weaponId().equals("missile-1")));

        assertEquals(1, chain.pruneCompleted(launchedAt + 12_000_000_000L));
        assertTrue(chain.statuses().stream().noneMatch(s -> s.weaponId().equals("missile-1")));
    }

    @Test
    void guidanceUpdateDrainsSettledWeaponsNaturally() {
        RadarTargetState target = hostileTarget();
        RadarWeaponChain chain = new RadarWeaponChain();
        long launchedAt = 1_000_000_000L;
        chain.requestLaunch(new RadarLaunchRequest(
                "missile-settled", "launcher-radar", target.targetId(), target, true, 60.0
        ), launchedAt);
        chain.finish("missile-settled", RadarWeaponState.MISS, launchedAt + 1_000_000_000L);
        chain.requestLaunch(new RadarLaunchRequest(
                "missile-active", "launcher-radar", target.targetId(), target, true, 60.0
        ), launchedAt + 1_000_000_000L);

        chain.updateGuidance(new RadarWeaponGuidanceUpdate(
                "missile-active",
                platform(),
                target,
                false,
                launchedAt + 13_000_000_000L
        ));
        assertTrue(chain.statuses().stream().noneMatch(s -> s.weaponId().equals("missile-settled")),
                "a normal guidance update must drain settled weapons past the retention window");
        assertTrue(chain.statuses().stream().anyMatch(s -> s.weaponId().equals("missile-active")));
    }

    private static RadarTargetState hostileTarget() {
        return new RadarTargetState(
                "hostile-ship",
                new Vec3d(0.0, 0.0, 2_000.0),
                Vec3d.ZERO,
                10.0,
                500.0,
                false,
                RadarTargetAttributes.of(
                        TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.8
                )
        );
    }

    private static RadarPlatformState platform() {
        return new RadarPlatformState(
                "launcher-radar",
                null,
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                1_000_000_000L,
                0L
        );
    }
}
