package com.verr1.simlib.core.world;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Velocity extrapolation of physical-entity poses: a sensor capture at time T must see
 * {@code pose(t_sample) + v × (T − t_sample)} instead of the staircase-frozen stored pose.
 * The elapsed delta is clamped to {@code [0, 250ms]} so future-stamped (mixed clock
 * domain) anchors never extrapolate backwards and stopped/unloaded entities freeze
 * instead of running away. A null {@code timestampNanos} keeps the legacy behaviour of
 * anchoring at queue-arrival time.
 */
class LodWorldEntityExtrapolationTest {

    private static final double TOLERANCE = 1.0e-9;

    private static PhysicalCubeEntity box(String id, Vec3d position) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
    }

    private static LodWorld worldWithMovingEntity(String id, Vec3d position, Vec3d velocity, long anchorNanos) {
        LodWorld world = new LodWorld("extrapolation-world", 4.0, () -> {});
        world.putPhysicalEntity(box(id, position));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                id, position, Matrix3d.IDENTITY, velocity, Vec3d.ZERO, anchorNanos));
        return world;
    }

    @Test
    void linearVelocityExtrapolatesPositionAtCapture() {
        long anchor = System.nanoTime();
        LodWorld world = worldWithMovingEntity(
                "ship", new Vec3d(0.0, 66.0, 800.0), new Vec3d(300.0, 0.0, 0.0), anchor);

        BodyTransformSnapshot effective =
                world.effectivePhysicalEntityTransform("ship", anchor + 25_000_000L);

        assertNotNull(effective);
        assertEquals(7.5, effective.position().x() - 0.0, TOLERANCE,
                "25 ms after sampling a 300 m/s entity must read +v×0.025 ahead");
        assertEquals(66.0, effective.position().y(), TOLERANCE);
        assertEquals(800.0, effective.position().z(), TOLERANCE);
        assertEquals(Matrix3d.IDENTITY, effective.rotationMatrix(),
                "pure translation must leave the rotation untouched");
        assertEquals(300.0, effective.linearVelocity().x(), TOLERANCE,
                "the velocity itself is carried through unchanged");
    }

    @Test
    void extrapolationIsCappedAtTheMaxHorizon() {
        long anchor = System.nanoTime();
        LodWorld world = worldWithMovingEntity(
                "ship", new Vec3d(0.0, 66.0, 800.0), new Vec3d(300.0, 0.0, 0.0), anchor);

        BodyTransformSnapshot effective =
                world.effectivePhysicalEntityTransform("ship", anchor + 10_000_000_000L);

        assertNotNull(effective);
        assertEquals(75.0, effective.position().x() - 0.0, TOLERANCE,
                "a stale pose extrapolates only to the 250 ms cap, not the full 10 s");
    }

    @Test
    void futureAnchorNeverExtrapolatesBackwards() {
        long anchor = System.nanoTime();
        LodWorld world = worldWithMovingEntity(
                "ship", new Vec3d(0.0, 66.0, 800.0), new Vec3d(300.0, 0.0, 0.0), anchor);

        BodyTransformSnapshot effective =
                world.effectivePhysicalEntityTransform("ship", anchor - 1_000_000_000L);

        assertNotNull(effective);
        assertEquals(0.0, effective.position().x(), TOLERANCE,
                        "a capture before the sampling instant clamps the delta to zero");
        assertEquals(66.0, effective.position().y(), TOLERANCE);
        assertEquals(800.0, effective.position().z(), TOLERANCE);
    }

    @Test
    void nullTimestampAnchorsAtArrivalTime() {
        LodWorld world = new LodWorld("extrapolation-world-null-anchor", 4.0, () -> {});
        world.putPhysicalEntity(box("ship", new Vec3d(0.0, 66.0, 800.0)));
        long before = System.nanoTime();
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "ship", new Vec3d(0.0, 66.0, 800.0), Matrix3d.IDENTITY,
                new Vec3d(300.0, 0.0, 0.0), Vec3d.ZERO));
        long after = System.nanoTime();

        // The arrival-time anchor is >= before, so querying at "before" must clamp the
        // (negative) delta to zero and return the written pose exactly.
        BodyTransformSnapshot atWrite = world.effectivePhysicalEntityTransform("ship", before);
        assertNotNull(atWrite);
        assertEquals(0.0, atWrite.position().x(), TOLERANCE,
                "null timestamp keeps the legacy arrival-time anchor");

        // The anchor is <= after, so 25 ms after "after" the pose leads by roughly
        // v×0.025 — proving the anchor really is the wall-clock arrival instant (the
        // millisecond-scale tolerance absorbs scheduling jitter, not the clock domain).
        BodyTransformSnapshot later =
                world.effectivePhysicalEntityTransform("ship", after + 25_000_000L);
        assertNotNull(later);
        assertEquals(7.5, later.position().x(), 3.0,
                "arrival-anchored extrapolation stays in the wall-clock domain");
    }

    @Test
    void linearVelocityAloneCountsAsMoving() {
        LodWorld world = new LodWorld("extrapolation-world-moving", 4.0, () -> {});
        assertFalse(world.hasMovingPhysicalEntities());

        world.putPhysicalEntity(box("ship", new Vec3d(0.0, 66.0, 800.0)));
        assertFalse(world.hasMovingPhysicalEntities(),
                "a stationary entity must stay on the cached snapshot path");

        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "ship", new Vec3d(0.0, 66.0, 800.0), Matrix3d.IDENTITY,
                new Vec3d(300.0, 0.0, 0.0), Vec3d.ZERO));
        assertTrue(world.hasMovingPhysicalEntities(),
                "linear velocity alone must switch the entity to the per-capture path, "
                        + "otherwise the extrapolation would be frozen by the cache");

        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "ship", new Vec3d(10.0, 66.0, 800.0), Matrix3d.IDENTITY,
                Vec3d.ZERO, Vec3d.ZERO));
        assertFalse(world.hasMovingPhysicalEntities(),
                "a stopped entity returns to the cached path");
    }

    @Test
    void angularVelocityExtrapolationStillApplies() {
        long anchor = System.nanoTime();
        LodWorld world = new LodWorld("extrapolation-world-angular", 4.0, () -> {});
        world.putPhysicalEntity(box("ship", new Vec3d(0.0, 66.0, 800.0)));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "ship", new Vec3d(0.0, 66.0, 800.0), Matrix3d.IDENTITY,
                Vec3d.ZERO, new Vec3d(0.0, 1.0, 0.0), anchor));

        BodyTransformSnapshot effective =
                world.effectivePhysicalEntityTransform("ship", anchor + 100_000_000L);

        assertNotNull(effective);
        assertEquals(0.0, effective.position().x(), TOLERANCE,
                "pure rotation must leave the position untouched");
        double cos = Math.cos(0.1);
        double sin = Math.sin(0.1);
        assertEquals(cos, effective.rotationMatrix().m00(), 1.0e-9);
        assertEquals(sin, effective.rotationMatrix().m02(), 1.0e-9);
        assertEquals(-sin, effective.rotationMatrix().m20(), 1.0e-9);
        assertEquals(cos, effective.rotationMatrix().m22(), 1.0e-9);
    }

    /**
     * The staircase probe: a 300 m/s crossing target sampled at 20 TPS. Between samples a
     * frozen world (cap 0, the legacy behaviour) holds the direction constant and jumps
     * the whole per-tick displacement at the update boundary; the extrapolated world
     * spreads the same displacement continuously, so the boundary jump shrinks by the
     * ratio of the query spacing to the tick period.
     */
    @Test
    void extrapolationSmoothsDirectionAcrossSampleBoundaries() {
        long t0 = System.nanoTime();
        long t1 = t0 + 50_000_000L; // one 20 TPS tick later
        Vec3d velocity = new Vec3d(300.0, 0.0, 0.0);

        double frozenJump = directionJumpAcrossResample("staircase-frozen", t0, t1, velocity, true);
        double smoothedJump = directionJumpAcrossResample("staircase-smoothed", t0, t1, velocity, false);

        assertEquals(Math.atan2(15.0, 1000.0), frozenJump, 1.0e-6,
                "the frozen world jumps the full per-tick displacement at the boundary");
        assertTrue(smoothedJump < frozenJump / 10.0,
                "extrapolated boundary jump " + smoothedJump
                        + " must be a small fraction of the staircase jump " + frozenJump);
    }

    /**
     * Replays one 20 TPS resample: pose P0 stamped t0 is live until pose P1 stamped t1
     * replaces it. Returns the seeker-direction jump across the boundary, measured 1 ms
     * to each side.
     */
    private static double directionJumpAcrossResample(
            String worldId, long t0, long t1, Vec3d velocity, boolean freeze) {
        LodWorld world = new LodWorld(worldId, 4.0, () -> {});
        if (freeze) {
            world.setPoseExtrapolationCapNanosForSimulation(0L);
        }
        world.putPhysicalEntity(box("target", new Vec3d(0.0, 20.0, 1000.0)));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "target", new Vec3d(0.0, 20.0, 1000.0), Matrix3d.IDENTITY,
                velocity, Vec3d.ZERO, t0));
        BodyTransformSnapshot before =
                world.effectivePhysicalEntityTransform("target", t1 - 1_000_000L);
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "target", new Vec3d(15.0, 20.0, 1000.0), Matrix3d.IDENTITY,
                velocity, Vec3d.ZERO, t1));
        BodyTransformSnapshot after =
                world.effectivePhysicalEntityTransform("target", t1 + 1_000_000L);
        assertNotNull(before);
        assertNotNull(after);
        double thetaBefore = Math.atan2(before.position().x(), before.position().z());
        double thetaAfter = Math.atan2(after.position().x(), after.position().z());
        if (!freeze) {
            // Mid-interval the smoothed world already reads the continuously advancing
            // pose instead of the flat staircase segment.
            assertEquals(14.7, before.position().x(), 1.0e-9);
        }
        return thetaAfter - thetaBefore;
    }

    @Test
    void surfacePatchPoseTimestampIsHonoured() {
        long anchor = System.nanoTime();
        LodWorld world = new LodWorld("extrapolation-world-patch", 4.0, () -> {});
        world.applyPhysicalEntitySurfacePatch(
                new PhysicalEntitySurfacePatchInput(
                        "ship",
                        new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                        List.of(new ExposedGridFace(0, 0, -1, SensorFace.NORTH, 443.0, 0.0f, true)),
                        List.of(), 1),
                new PhysicalEntityPoseInput(
                        "ship", new Vec3d(0.0, 66.0, 800.0), Matrix3d.IDENTITY,
                        new Vec3d(300.0, 0.0, 0.0), Vec3d.ZERO, anchor));

        BodyTransformSnapshot effective =
                world.effectivePhysicalEntityTransform("ship", anchor + 25_000_000L);

        assertNotNull(effective);
        assertEquals(7.5, effective.position().x() - 0.0, TOLERANCE,
                "the patch+pose path anchors at the stamped sampling instant too");
    }

    @Test
    void batchPoseFramePublishesAllShipsWithOneDynamicVersionChange() {
        long anchor = System.nanoTime();
        LodWorld world = new LodWorld("pose-batch", 4.0, () -> {});
        world.putPhysicalEntity(box("ship-a", Vec3d.ZERO));
        world.putPhysicalEntity(box("ship-b", Vec3d.ZERO));
        long before = world.dynamicVersion();

        world.updatePhysicalEntityPoses(List.of(
                new PhysicalEntityPoseInput(
                        "ship-a", new Vec3d(10.0, 20.0, 30.0), Matrix3d.IDENTITY,
                        new Vec3d(4.0, 0.0, 0.0), Vec3d.ZERO, anchor),
                new PhysicalEntityPoseInput(
                        "ship-b", new Vec3d(-10.0, 25.0, 35.0), Matrix3d.IDENTITY,
                        new Vec3d(-3.0, 0.0, 0.0), Vec3d.ZERO, anchor)
        ));

        assertEquals(before + 1L, world.dynamicVersion(),
                "one VS pose frame should invalidate dynamic snapshots only once");
        assertEquals(10.0,
                world.effectivePhysicalEntityTransform("ship-a", anchor).position().x(),
                TOLERANCE);
        assertEquals(-10.0,
                world.effectivePhysicalEntityTransform("ship-b", anchor).position().x(),
                TOLERANCE);
    }
}
