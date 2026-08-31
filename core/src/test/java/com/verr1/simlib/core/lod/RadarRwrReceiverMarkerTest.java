package com.verr1.simlib.core.lod;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarEmission;
import com.verr1.simlib.core.radar.RadarOperatingMode;
import com.verr1.simlib.core.radar.RadarRwrAlert;
import com.verr1.simlib.core.radar.RadarRwrReceiver;
import com.verr1.simlib.core.radar.RadarRwrReceiverMarker;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetType;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the marked-receiver-block RWR chain: a platform marks a cell on a body, the world
 * resolves it through the host pose, and an emission only raises an alert after passing beam
 * illumination, line of sight, IFF, received power and band gates in that order.
 */
class RadarRwrReceiverMarkerTest {
    private static final long TIMESTAMP_NANOS = 1_000_000_000L;
    private static final double WAVELENGTH = 0.03;

    @Test
    void markedCellFollowsHostBodyRotation() {
        LodWorld world = new LodWorld("rwr-marker-pose", 4.0, () -> {});
        putHull(world, "host-ship", new Vec3d(100.0, 20.0, 0.0), Matrix3d.IDENTITY);
        world.putRadarRwrReceiverMarker(RadarRwrReceiverMarker.onBody(
                "antenna", "host-ship", new Vec3d(4.0, 0.0, 0.0), TargetFaction.FRIEND, 1L
        ));

        RadarRwrReceiver unrotated = world.radarRwrReceiver("antenna");
        assertNotNull(unrotated);
        assertEquals(104.0, unrotated.worldPosition().x(), 1.0e-6);
        assertEquals(0.0, unrotated.worldPosition().z(), 1.0e-6);

        putHull(world, "host-ship", new Vec3d(100.0, 20.0, 0.0), yawQuarterTurn());
        RadarRwrReceiver rotated = world.radarRwrReceiver("antenna");
        assertNotNull(rotated);
        assertEquals(100.0, rotated.worldPosition().x(), 1.0e-6);
        assertEquals(-4.0, rotated.worldPosition().z(), 1.0e-6);
    }

    @Test
    void inactiveOrHostlessMarkerResolvesToNothing() {
        LodWorld world = new LodWorld("rwr-marker-missing", 4.0, () -> {});
        world.putRadarRwrReceiverMarker(RadarRwrReceiverMarker
                .onBody("orphan", "absent-ship", Vec3d.ZERO, TargetFaction.FRIEND, 1L));
        assertNull(world.radarRwrReceiver("orphan"));

        world.putRadarRwrReceiverMarker(RadarRwrReceiverMarker
                .atWorldPosition("parked", new Vec3d(0.0, 30.0, 0.0), TargetFaction.FRIEND, 1L)
                .withActive(false));
        assertNull(world.radarRwrReceiver("parked"));
        assertEquals(2, world.radarRwrReceiverMarkers().size());
        assertTrue(world.radarRwrReceivers().isEmpty());
    }

    @Test
    void beamMustSweepAcrossAntennaBeforeChainRuns() {
        LodWorld world = markedWorld();
        world.recordRadarEmission(emission(
                new Vec3d(200.0, 30.0, 0.0), TargetFaction.HOSTILE, 1.0e12, WAVELENGTH
        ));
        assertEquals(
                RadarRwrAlert.Verdict.NOT_ILLUMINATED,
                only(world.updateRadarRwrAlerts("antenna", TIMESTAMP_NANOS)).verdict()
        );

        LodWorld hit = markedWorld();
        hit.recordRadarEmission(emission(
                new Vec3d(0.0, 30.0, 0.0), TargetFaction.HOSTILE, 1.0e12, WAVELENGTH
        ));
        RadarRwrAlert alert = only(hit.updateRadarRwrAlerts("antenna", TIMESTAMP_NANOS));
        assertEquals(RadarRwrAlert.Verdict.ALERTED, alert.verdict());
        assertTrue(alert.alerted());
        assertTrue(alert.beamIlluminated());
        assertNotNull(alert.warning());
        assertEquals("threat-radar", alert.warning().radarId());
        assertEquals(alert.warning().radarId(), alert.radarId());
        assertEquals(
                List.of(alert),
                hit.radarRwrAlerts("antenna")
        );
    }

    @Test
    void iffPowerAndBandGatesRunAfterIllumination() {
        Map<RadarRwrAlert.Verdict, RadarRwrAlert> byVerdict = verdicts();
        assertTrue(byVerdict.containsKey(RadarRwrAlert.Verdict.FRIENDLY_EMITTER));
        assertTrue(byVerdict.containsKey(RadarRwrAlert.Verdict.BELOW_SENSITIVITY));
        assertTrue(byVerdict.containsKey(RadarRwrAlert.Verdict.OUT_OF_BAND));

        RadarRwrAlert friendly = byVerdict.get(RadarRwrAlert.Verdict.FRIENDLY_EMITTER);
        assertTrue(friendly.beamIlluminated());
        assertNull(friendly.warning());
        assertEquals(TargetFaction.FRIEND, friendly.emitterFaction());

        RadarRwrAlert weak = byVerdict.get(RadarRwrAlert.Verdict.BELOW_SENSITIVITY);
        assertTrue(weak.beamIlluminated());
        assertTrue(weak.receivedPower() > 0.0);

        RadarRwrAlert offBand = byVerdict.get(RadarRwrAlert.Verdict.OUT_OF_BAND);
        assertTrue(offBand.beamIlluminated());
        assertTrue(offBand.wavelength() > 1.0);
    }

    @Test
    void hullBetweenEmitterAndAntennaBlocksTheAlert() {
        LodWorld world = markedWorld();
        putHull(world, "blocker", new Vec3d(0.0, 30.0, 100.0), Matrix3d.IDENTITY, 40.0);
        world.recordRadarEmission(emission(
                new Vec3d(0.0, 30.0, 0.0), TargetFaction.HOSTILE, 1.0e12, WAVELENGTH
        ));
        RadarRwrAlert alert = only(world.updateRadarRwrAlerts("antenna", TIMESTAMP_NANOS));
        assertEquals(RadarRwrAlert.Verdict.OCCLUDED, alert.verdict());
        assertTrue(alert.beamIlluminated());
        assertFalse(alert.alerted());
    }
    @Test
    void mastCoveringOnlyBlockCentreStillAlertsThroughVisibleProbes() {
        LodWorld world = markedWorld();
        // A sub-metre mast two metres ahead of the antenna shadows the centre axis only:
        // corner and side-face probes still see the emitter past its edges.
        putHull(world, "mast", new Vec3d(0.0, 30.0, 198.0), Matrix3d.IDENTITY, 0.3);
        world.recordRadarEmission(emission(
                new Vec3d(0.0, 30.0, 0.0), TargetFaction.HOSTILE, 1.0e12, WAVELENGTH
        ));
        RadarRwrAlert alert = only(world.updateRadarRwrAlerts("antenna", TIMESTAMP_NANOS));
        assertEquals(RadarRwrAlert.Verdict.ALERTED, alert.verdict());
        assertTrue(alert.alerted());
        assertNotNull(alert.warning());
    }

    @Test
    void worldAnchoredAntennaAlsoUsesFootprintProbes() {
        LodWorld world = new LodWorld("rwr-footprint-world", 4.0, () -> {});
        world.putRadarRwrReceiverMarker(RadarRwrReceiverMarker.atWorldPosition(
                "shore-antenna", new Vec3d(0.0, 30.0, 200.0), TargetFaction.FRIEND, 1L
        ));
        putHull(world, "mast", new Vec3d(0.0, 30.0, 198.0), Matrix3d.IDENTITY, 0.3);
        world.recordRadarEmission(emission(
                new Vec3d(0.0, 30.0, 0.0), TargetFaction.HOSTILE, 1.0e12, WAVELENGTH
        ));
        RadarRwrAlert alert = only(world.updateRadarRwrAlerts("shore-antenna", TIMESTAMP_NANOS));
        assertEquals(RadarRwrAlert.Verdict.ALERTED, alert.verdict());
        assertTrue(alert.alerted());
    }

    @Test
    void ownRadarOnTheSameHullProducesNoEvaluation() {
        LodWorld world = markedWorld();
        world.recordRadarEmission(new RadarEmission(
                "own-radar",
                new Vec3d(0.0, 30.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                1.0e12,
                WAVELENGTH,
                RadarOperatingMode.SRC,
                false,
                Math.toRadians(10.0),
                TargetFaction.HOSTILE,
                "antenna-ship",
                TIMESTAMP_NANOS
        ));
        assertTrue(world.updateRadarRwrAlerts("antenna", TIMESTAMP_NANOS).isEmpty());
        assertTrue(world.updateRadarRwrAlerts(TIMESTAMP_NANOS).isEmpty());
    }

    private static Map<RadarRwrAlert.Verdict, RadarRwrAlert> verdicts() {
        LodWorld world = markedWorld();
        world.recordRadarEmission(emissionWithId(
                "friendly-radar", new Vec3d(0.0, 30.0, 0.0),
                TargetFaction.FRIEND, 1.0e12, WAVELENGTH
        ));
        world.recordRadarEmission(emissionWithId(
                "weak-radar", new Vec3d(0.0, 30.0, 0.0),
                TargetFaction.HOSTILE, 1.0e-6, WAVELENGTH
        ));
        world.recordRadarEmission(emissionWithId(
                "long-wave-radar", new Vec3d(0.0, 30.0, 0.0),
                TargetFaction.HOSTILE, 1.0e12, 40.0
        ));
        List<RadarRwrAlert> alerts = world.updateRadarRwrAlerts("antenna", TIMESTAMP_NANOS);
        assertEquals(3, alerts.size());
        return alerts.stream().collect(Collectors.toMap(
                RadarRwrAlert::verdict, Function.identity()
        ));
    }

    /** World with one friendly hull 100 m down the +Z axis carrying a marked antenna cell. */
    private static LodWorld markedWorld() {
        LodWorld world = new LodWorld("rwr-marker-chain", 4.0, () -> {});
        putHull(world, "antenna-ship", new Vec3d(0.0, 30.0, 200.0), Matrix3d.IDENTITY);
        world.putRadarTargetAttributes(
                "antenna-ship",
                RadarTargetAttributes.of(TargetFaction.FRIEND, RadarTargetType.SHIP, 0.4)
        );
        world.putRadarRwrReceiverMarker(RadarRwrReceiverMarker.onBody(
                "antenna", "antenna-ship", Vec3d.ZERO, TargetFaction.FRIEND, 1L
        ));
        return world;
    }

    private static RadarRwrAlert only(List<RadarRwrAlert> alerts) {
        assertEquals(1, alerts.size());
        return alerts.get(0);
    }

    private static RadarEmission emission(
            Vec3d origin, TargetFaction faction, double transmitPower, double wavelength
    ) {
        return emissionWithId("threat-radar", origin, faction, transmitPower, wavelength);
    }

    private static RadarEmission emissionWithId(
            String radarId,
            Vec3d origin,
            TargetFaction faction,
            double transmitPower,
            double wavelength
    ) {
        return new RadarEmission(
                radarId,
                origin,
                new Vec3d(0.0, 0.0, 1.0),
                transmitPower,
                wavelength,
                RadarOperatingMode.SRC,
                false,
                Math.toRadians(10.0),
                faction,
                "threat-ship",
                TIMESTAMP_NANOS
        );
    }

    private static Matrix3d yawQuarterTurn() {
        return new Matrix3d(
                0.0, 0.0, 1.0,
                0.0, 1.0, 0.0,
                -1.0, 0.0, 0.0
        );
    }

    private static void putHull(
            LodWorld world, String id, Vec3d position, Matrix3d rotation
    ) {
        putHull(world, id, position, rotation, 4.0);
    }

    private static void putHull(
            LodWorld world, String id, Vec3d position, Matrix3d rotation, double halfSize
    ) {
        world.putPhysicalEntity(new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-halfSize, -halfSize, -halfSize),
                        new Vec3d(halfSize, halfSize, halfSize)
                ),
                BodyTransformSnapshot.fromRotationMatrix(
                        position, rotation, Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature(id, RadarSignature.uniform(120.0));
    }
}
