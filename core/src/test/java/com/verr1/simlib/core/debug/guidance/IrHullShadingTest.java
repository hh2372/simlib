package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Raw-face pixels carry coverage-blended absolute surface radiance: a 293 K hull
 * occluding 285 K sea must read slightly brighter than the sea, never black. The old
 * contrast-over-reference deposit made hulls paint as black silhouettes against the
 * brighter background.
 */
class IrHullShadingTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void hullNeverPaintsBlackAgainstBrighterBackground() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "hull-shading", 42L, 24, 0.1, temporaryDirectory, null, false
        );
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            Vessel vessel = scenario.addVessel(new VesselConfig(
                    "ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 800.0),
                    List.of(new Vec3d(0.0, 66.0, 800.0)), 0.0));
            scenario.world().putPhysicalEntity(new PhysicalCubeEntity(
                    "blank-box",
                    PhysicalCubeEntity.Type.PHYSICAL_BODY,
                    new BodyBounds(new Vec3d(-2.0, -2.0, -2.0), new Vec3d(2.0, 2.0, 2.0)),
                    BodyTransformSnapshot.fromRotationMatrix(
                            new Vec3d(20.0, 70.0, 800.0), Matrix3d.IDENTITY,
                            Vec3d.ZERO, Vec3d.ZERO),
                    SixFaceSignalTexture.blank(1),
                    List.of()
            ));
            scenario.tick();
            Vec3d ship = vessel.position();

            LodIrSeeker seeker = new LodIrSeeker(
                    "shade-seeker", IrSeekerConfig.defaults(), null,
                    scenario.world()::queryIrSeekerFrame);

            // Close side view: the hull covers many pixels over the sea background.
            Vec3d origin = new Vec3d(ship.x(), ship.y() + 12.0, ship.z() - 80.0);
            Vec3d dir = GuidanceMath.normalize(
                    GuidanceMath.subtract(ship, origin), new Vec3d(0.0, 0.0, 1.0));
            IrSeekerFrameResult frame = seeker.queryForProbe(origin, dir);
            float[] radiance = frame.radiance();
            float[] background = frame.background();
            int black = 0;
            float peak = 0.0f;
            for (int i = 0; i < radiance.length; i++) {
                peak = Math.max(peak, radiance[i]);
                // "black face" signature: far below the dim background while the
                // background there is the much brighter sea.
                if (radiance[i] < 1.0e-4 && background[i] > 5.0e-4) {
                    black++;
                }
            }
            assertEquals(0, black,
                    "no hull pixel may paint black against the brighter sea background");
            assertTrue(peak > 1.5e-3,
                    "hot engine/exhaust faces must be present and bright, peak=" + peak);

            // A blank-texture body (the mirrored missile) must not paint black either.
            IrSeekerFrameResult boxFrame = seeker.queryForProbe(
                    new Vec3d(20.0, 70.0, 740.0), new Vec3d(0.0, 0.0, 1.0));
            float[] boxRadiance = boxFrame.radiance();
            float[] boxBackground = boxFrame.background();
            int boxBlack = 0;
            for (int i = 0; i < boxRadiance.length; i++) {
                if (boxRadiance[i] < 1.0e-4 && boxBackground[i] > 5.0e-4) {
                    boxBlack++;
                }
            }
            assertEquals(0, boxBlack,
                    "a blank-texture body must not paint black faces");
        }
    }
}
