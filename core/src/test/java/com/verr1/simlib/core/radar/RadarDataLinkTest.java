package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarDataLinkTest {
    @Test
    void publishAndLatestByTargetId() {
        RadarDataLink link = new RadarDataLink();
        DataLinkMessage message = new DataLinkMessage(
                "fc-1", "ship", new Vec3d(1_000.0, 66.0, 800.0),
                new Vec3d(10.0, 0.0, 0.0), 0.6, 1_000_000_000L);
        link.publish(message);

        DataLinkMessage latest = link.latest("ship", 1_500_000_000L).orElseThrow();
        assertEquals("fc-1", latest.radarId());
        assertEquals("ship", latest.targetId());
        assertEquals(new Vec3d(1_000.0, 66.0, 800.0), latest.position());
        assertEquals(0.6, latest.quality(), 1.0e-9);

        // Extrapolation bridges the uplink gap along the reported velocity.
        Vec3d extrapolated = latest.extrapolatedPosition(3_000_000_000L);
        assertEquals(1_020.0, extrapolated.x(), 1.0e-9);
        assertEquals(66.0, extrapolated.y(), 1.0e-9);
        assertEquals(800.0, extrapolated.z(), 1.0e-9);
    }

    @Test
    void twoRadarsTrackSameTargetReceiverTakesFreshest() {
        RadarDataLink link = new RadarDataLink();
        link.publish(new DataLinkMessage(
                "fc-a", "ship", new Vec3d(0.0, 0.0, 800.0), Vec3d.ZERO, 0.2, 1_000_000_000L));
        link.publish(new DataLinkMessage(
                "fc-b", "ship", new Vec3d(0.0, 0.0, 810.0), Vec3d.ZERO, 0.9, 2_000_000_000L));

        DataLinkMessage latest = link.latest("ship", 2_500_000_000L).orElseThrow();
        assertEquals("fc-b", latest.radarId());
        assertEquals(0.9, latest.quality(), 1.0e-9);
    }

    @Test
    void staleReportsAreIgnoredAndPruned() {
        RadarDataLink link = new RadarDataLink();
        link.publish(new DataLinkMessage(
                "fc-1", "ship", new Vec3d(0.0, 0.0, 800.0), Vec3d.ZERO, 1.0, 1_000_000_000L));

        long now = 1_000_000_000L + 4_000_000_001L;
        assertTrue(link.latest("ship", now).isEmpty());
        assertTrue(link.latestAny(now).isEmpty());
        assertEquals(1, link.pruneStale(now));
        assertEquals(0, link.messages(now).size());
    }

    @Test
    void clearResetsTheInformationPlatform() {
        RadarDataLink link = new RadarDataLink();
        link.publish(new DataLinkMessage(
                "fc-1", "ship", Vec3d.ZERO, Vec3d.ZERO, 1.0, 0L));
        link.clear();
        assertTrue(link.latestAny(0L).isEmpty());
    }
}
