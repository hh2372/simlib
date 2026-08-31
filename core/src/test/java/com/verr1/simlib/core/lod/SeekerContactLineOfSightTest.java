package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.infrared.SeekerBudget;
import com.verr1.simlib.core.infrared.SeekerContact;
import com.verr1.simlib.core.infrared.SeekerMode;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerSearchResult;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contact-level line of sight (2026-08-21): every produced SeekerContact carries the unit
 * vector seeker→target and its signed azimuth/elevation in the radar-side attitude
 * convention, so downstream seekers stop re-deriving sight lines from snapshots.
 */
class SeekerContactLineOfSightTest {
    private static final BodyBounds BOX = new BodyBounds(
            new Vec3d(-1.0, -1.0, -1.0),
            new Vec3d(1.0, 1.0, 1.0)
    );
    private static final Vec3d ORIGIN = new Vec3d(0.0, 2.0, 0.0);
    private static final Vec3d FORWARD = new Vec3d(0.0, 0.0, 1.0);
    private static final Vec3d UP = new Vec3d(0.0, 1.0, 0.0);

    @Test
    void straightAheadContactHasZeroAnglesAndForwardLineOfSight() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0));

        SeekerContact contact = search(world).contacts().get(0);

        assertNotNull(contact.lineOfSight());
        assertEquals(0.0, contact.lineOfSight().x(), 1.0e-9);
        assertEquals(0.0, contact.lineOfSight().y(), 1.0e-9);
        assertEquals(1.0, contact.lineOfSight().z(), 1.0e-9);
        assertEquals(0.0, contact.signedAzimuthRadians(), 1.0e-9);
        assertEquals(0.0, contact.signedElevationRadians(), 1.0e-9);
    }

    @Test
    void rightSideTargetHasPositiveAzimuth() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(6.0, 2.0, 20.0));

        SeekerContact contact = search(world).contacts().get(0);

        double expectedAzimuth = Math.atan2(6.0, 20.0);
        assertEquals(expectedAzimuth, contact.signedAzimuthRadians(), 1.0e-9);
        assertEquals(0.0, contact.signedElevationRadians(), 1.0e-9);
        assertUnitLineOfSight(contact);
        assertEquals(6.0 / Math.hypot(6.0, 20.0), contact.lineOfSight().x(), 1.0e-9);
        assertEquals(20.0 / Math.hypot(6.0, 20.0), contact.lineOfSight().z(), 1.0e-9);
    }

    @Test
    void leftAndAboveTargetHasNegativeAzimuthAndPositiveElevation() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(-6.0, 5.0, 20.0));

        SeekerContact contact = search(world).contacts().get(0);

        assertTrue(contact.signedAzimuthRadians() < 0.0);
        assertTrue(contact.signedElevationRadians() > 0.0);
        double horizontal = Math.hypot(-6.0, 20.0);
        assertEquals(Math.atan2(-6.0, 20.0), contact.signedAzimuthRadians(), 1.0e-9);
        assertEquals(Math.atan2(3.0, horizontal), contact.signedElevationRadians(), 1.0e-9);
        assertUnitLineOfSight(contact);
    }

    @Test
    void anglesReconstructTheLineOfSightVector() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(4.0, 6.0, 18.0));

        SeekerContact contact = search(world).contacts().get(0);
        double az = contact.signedAzimuthRadians();
        double el = contact.signedElevationRadians();

        // Radar convention: right = up x forward; dir = forward*cos(el)cos(az)
        // + right*sin(az)cos(el) + up*sin(el).
        Vec3d right = cross(UP, FORWARD);
        double cosEl = Math.cos(el);
        Vec3d reconstructed = new Vec3d(
                FORWARD.x() * Math.cos(az) * cosEl + right.x() * Math.sin(az) * cosEl + UP.x() * Math.sin(el),
                FORWARD.y() * Math.cos(az) * cosEl + right.y() * Math.sin(az) * cosEl + UP.y() * Math.sin(el),
                FORWARD.z() * Math.cos(az) * cosEl + right.z() * Math.sin(az) * cosEl + UP.z() * Math.sin(el)
        );
        assertEquals(contact.lineOfSight().x(), reconstructed.x(), 1.0e-9);
        assertEquals(contact.lineOfSight().y(), reconstructed.y(), 1.0e-9);
        assertEquals(contact.lineOfSight().z(), reconstructed.z(), 1.0e-9);
    }

    @Test
    void agedContactKeepsLineOfSightAndAngles() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(6.0, 5.0, 20.0));

        SeekerContact contact = search(world).contacts().get(0);
        SeekerContact aged = contact.aged(3);

        assertEquals(contact.lineOfSight(), aged.lineOfSight());
        assertEquals(contact.signedAzimuthRadians(), aged.signedAzimuthRadians(), 0.0);
        assertEquals(contact.signedElevationRadians(), aged.signedElevationRadians(), 0.0);
        assertTrue(aged.ageTicks() > 0);
    }

    @Test
    void legacyConstructorLeavesLineOfSightAbsent() {
        SeekerContact legacy = new SeekerContact(
                "legacy", com.verr1.simlib.core.sensor.SignalType.OMNI_THERMAL,
                10.0, 0.1, 1.0f, 1.0f, 1.0f, 1.0f, 1.0, 1.0, 0, 0
        );

        assertNull(legacy.lineOfSight());
        assertTrue(Double.isNaN(legacy.signedAzimuthRadians()));
        assertTrue(Double.isNaN(legacy.signedElevationRadians()));
        assertTrue(!legacy.hasLineOfSight());
    }

    private static SeekerSearchResult search(LodWorld world) {
        return world.searchSeeker(new SeekerQuery(
                "seeker", ORIGIN, FORWARD, UP, Math.toRadians(25.0), 100.0,
                SeekerMode.ACQUIRE, new SeekerBudget(8, 1, 8, 4, 0), null, "seeker-body", 0.5
        ));
    }

    private static void assertUnitLineOfSight(SeekerContact contact) {
        Vec3d los = contact.lineOfSight();
        assertEquals(1.0, Math.sqrt(los.x() * los.x() + los.y() * los.y() + los.z() * los.z()), 1.0e-9);
    }

    private static Vec3d cross(Vec3d a, Vec3d b) {
        return new Vec3d(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x()
        );
    }

    private static void registerSignalBox(LodWorld world, String entityId, Vec3d position) {
        List<ExposedGridFace> faces = List.of(new ExposedGridFace(
                0, 0, -1, SensorFace.NORTH, 388.0, 0.0f, true
        ));
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(entityId, BOX, faces, 1));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(entityId, position, Matrix3d.IDENTITY));
    }
}
