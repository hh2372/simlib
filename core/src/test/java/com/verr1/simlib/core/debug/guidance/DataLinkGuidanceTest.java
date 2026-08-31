package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.DataLinkMessage;
import com.verr1.simlib.core.radar.RadarDataLink;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Seekerless datalink missile: guidance by the shared fire-control data link plus the
 * missile's own inertial navigator — it never reads world truth or owns a seeker.
 */
class DataLinkGuidanceTest {

    @Test
    void datalinkMissileHomesOnSharedTargetInformation() {
        RadarDataLink link = new RadarDataLink();
        LodDataLinkReceiver receiver = new LodDataLinkReceiver(
                "m-dl", new LodDataLinkReceiver.WorldAccess() {
                    @Override
                    public java.util.Optional<DataLinkMessage> latest(String targetId, long now) {
                        return link.latest(targetId, now);
                    }

                    @Override
                    public java.util.Optional<DataLinkMessage> latestAny(long now) {
                        return link.latestAny(now);
                    }
                });
        SimMissile missile = new SimMissile(
                "m-dl", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 300.0, 120.0);
        InertialNavigator ins = new InertialNavigator(Vec3d.ZERO);
        MissileRunRecorder recorder = new MissileRunRecorder(
                "m-dl", SeekerKind.DATALINK, Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 0L);
        VesselSnapshot vessel = new VesselSnapshot(
                "ship",
                new Vec3d(-12.0, -4.0, 5_000.0 - 45.0),
                new Vec3d(12.0, 4.0, 5_000.0 + 45.0));

        long now = 0L;
        double dt = 0.1;
        while (missile.state() == MissileState.FLYING && now < 60_000_000_000L) {
            // The publishing fire-control radar uplinks the ship's track every frame.
            link.publish(new DataLinkMessage(
                    "fc-test", "ship", new Vec3d(0.0, 0.0, 5_000.0), Vec3d.ZERO, 0.8, now));
            ins.step(missile.direction(), 300.0, dt);
            DataLinkReceiverOutput poll = receiver.update("ship", now);
            MissileSeekerFrame frame = receiver.toMissileFrame(poll, ins.position(), now);
            recorder.recordFrame(
                    now, missile.position(), missile.direction(), frame,
                    Map.of("ship", new Vec3d(0.0, 0.0, 5_000.0)));
            missile.step(now, dt, frame, List.of(vessel), recorder::recordEvent);
            now += (long) (dt * 1_000_000_000L);
        }

        assertEquals(MissileState.HIT, missile.state());
        assertEquals("ship", missile.hitVesselId());
        assertNotNull(missile.hitPoint());
        // The recorder tags the missile as a seekerless datalink build.
        assertTrue(recorder.toJson().contains("\"seekerKind\":\"DATALINK\""));
    }

    @Test
    void noUplinkMeansPureInertialFlight() {
        RadarDataLink link = new RadarDataLink();
        LodDataLinkReceiver receiver = new LodDataLinkReceiver(
                "m-lonely",
                new LodDataLinkReceiver.WorldAccess() {
                    @Override
                    public java.util.Optional<DataLinkMessage> latest(String targetId, long now) {
                        return link.latest(targetId, now);
                    }

                    @Override
                    public java.util.Optional<DataLinkMessage> latestAny(long now) {
                        return link.latestAny(now);
                    }
                });
        SimMissile missile = new SimMissile(
                "m-lonely", Vec3d.ZERO, new Vec3d(1.0, 0.0, 0.0), 100.0, 30.0);
        InertialNavigator ins = new InertialNavigator(Vec3d.ZERO);

        long now = 0L;
        double dt = 0.1;
        while (missile.state() == MissileState.FLYING && now < 60_000_000_000L) {
            ins.step(missile.direction(), 100.0, dt);
            DataLinkReceiverOutput poll = receiver.update("ship", now);
            MissileSeekerFrame frame = receiver.toMissileFrame(poll, ins.position(), now);
            missile.step(now, dt, frame, List.of(), null);
            now += (long) (dt * 1_000_000_000L);
        }

        // With no uplink the seekerless missile simply continues inertially and misses.
        assertEquals(MissileState.MISS_TIMEOUT, missile.state());
        assertEquals(1.0, missile.direction().x(), 1.0e-9);
        assertFalse(receiver.update("ship", now).hasMessage());
    }

    @Test
    void receiverReportsTargetIdAndQualityFromUplink() {
        RadarDataLink link = new RadarDataLink();
        link.publish(new DataLinkMessage(
                "fc-x", "ship-2", new Vec3d(0.0, 4.0, 900.0),
                new Vec3d(2.0, 0.0, 0.0), 0.7, 50_000L));
        LodDataLinkReceiver receiver = new LodDataLinkReceiver(
                "m-qual",
                new LodDataLinkReceiver.WorldAccess() {
                    @Override
                    public java.util.Optional<DataLinkMessage> latest(String targetId, long now) {
                        return link.latest(targetId, now);
                    }

                    @Override
                    public java.util.Optional<DataLinkMessage> latestAny(long now) {
                        return link.latestAny(now);
                    }
                });
        DataLinkReceiverOutput poll = receiver.update("ship-2", 50_000L);
        assertTrue(poll.hasMessage());
        assertEquals("ship-2", poll.message().targetId());
        assertEquals(0.7, poll.message().quality(), 1.0e-9);
        Vec3d direction = receiver.toMissileFrame(
                poll, new Vec3d(0.0, 0.0, 0.0), 50_000L).targetDirection();
        assertTrue(direction.z() > 0.9, "the datalink frame must point at the ship");
    }
}
