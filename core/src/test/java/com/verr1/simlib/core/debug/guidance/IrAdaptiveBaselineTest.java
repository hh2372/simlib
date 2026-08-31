package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression suite for the scene-adaptive IR floor:
 *
 * <ul>
 *   <li>an extended hot face stays locked when it grows past the old 5×5 annulus size
 *       and eventually fills the frame;</li>
 *   <li>signal strength is a continuous approach curve, not the old binary 0/1;</li>
 *   <li>the raw-face radiometric path has no hard switch at the former
 *       {@code projectedDiameter > 3} boundary.</li>
 * </ul>
 */
class IrAdaptiveBaselineTest {

    @Test
    void extendedHotFaceStaysLockedWhenItFillsTheFrame() {
        LodWorld world = new LodWorld("ir-adaptive-extended", 4.0, () -> {});
        world.putPhysicalEntity(hotFaceEntity(
                "hot-wall",
                new BodyBounds(new Vec3d(-10.0, -5.0, -10.0), new Vec3d(10.0, 5.0, 10.0)),
                -10
        ));
        IrSeekerConfig config = IrSeekerConfig.defaults()
                .withResolution(16)
                .withFovDegrees(20.0);
        LodIrSeeker seeker = new LodIrSeeker(
                "extended-seeker", config, null, world::queryIrSeekerFrame
        );
        Vec3d forward = new Vec3d(0.0, 0.0, 1.0);
        Vec3d up = new Vec3d(0.0, 1.0, 0.0);
        for (int distance = 200; distance >= 20; distance -= 10) {
            Vec3d origin = new Vec3d(0.0, 0.0, -distance);
            IrSeekerOutput output = seeker.update(origin, forward, up, 1_000_000_000L);
            Vec3d truth = GuidanceMath.normalize(
                    new Vec3d(0.0, 0.0, -10.0 - origin.z()), forward
            );
            assertTrue(output.hasTarget(),
                    "extended hot face lost lock at distance=" + distance
                            + " status=" + output.status());
            assertTrue(GuidanceMath.dot(output.targetDirection(), truth) > Math.cos(
                            Math.toRadians(5.0)),
                    "centroid drifted at distance=" + distance
                            + " dir=" + output.targetDirection() + " truth=" + truth);
        }
    }

    @Test
    void signalStrengthGrowsContinuouslyForApproachingSource() {
        LodWorld world = new LodWorld("ir-adaptive-continuous", 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "hot-panel",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 400.0)),
                SixFaceSignalTexture.blank(1),
                List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, 900.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                ))
        ));
        IrSeekerConfig config = new IrSeekerConfig(
                16, Math.toRadians(5.0), 15_000.0,
                1.0e-6, null, 16, 16, 0.05
        );
        LodIrSeeker seeker = new LodIrSeeker(
                "approach-seeker", config, null, world::queryIrSeekerFrame
        );
        Set<Double> distinctStrengths = new HashSet<>();
        double previousStrength = Double.NaN;
        double previousDistance = 410.0;
        for (int distance = 400; distance >= 80; distance -= 10) {
            world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                    "hot-panel", new Vec3d(0.0, 0.0, distance), Matrix3d.IDENTITY
            ));
            IrSeekerOutput output = seeker.update(
                    Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0),
                    new Vec3d(0.0, 1.0, 0.0), 1_000_000_000L
            );
            assertTrue(output.hasTarget(), "subpixel hot panel lost lock at " + distance);
            assertTrue(output.signalStrength() > 0.0 && output.signalStrength() <= 1.0);
            distinctStrengths.add(Math.round(output.signalStrength() * 1000.0) / 1000.0);
            if (Double.isFinite(previousStrength)) {
                assertTrue(previousStrength - output.signalStrength() < 0.10,
                        "signal strength dropped while approaching: "
                                + previousDistance + "m=" + previousStrength
                                + " -> " + distance + "m=" + output.signalStrength());
            }
            previousStrength = output.signalStrength();
            previousDistance = distance;
        }
        assertTrue(distinctStrengths.size() >= 8,
                "signal strength must traverse a continuous range, got "
                        + distinctStrengths.size() + " distinct values");
        assertTrue(previousStrength > 0.99,
                "close-range strength must saturate near 1.0, got " + previousStrength);
    }

    @Test
    void fullSamplingRawFaceTargetGetsForcedMaintenanceVerdict() {
        VesselBlueprint.Model ship = VesselBlueprint.forArchetype(VesselArchetype.SHIP);
        LodWorld world = new LodWorld("ir-raw-maintenance", 4.0, () -> {});
        world.applyPhysicalEntitySurfacePatch(
                new PhysicalEntitySurfacePatchInput(
                        "ship", ship.bounds(), ship.exposedFaces(), List.of(), 16
                ),
                new PhysicalEntityPoseInput(
                        "ship", Vec3d.ZERO, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                )
        );
        IrSeekerConfig config = IrSeekerConfig.defaults()
                .withResolution(64)
                .withFovDegrees(126.883);
        LodIrSeeker seeker = new LodIrSeeker(
                "maintenance-seeker", config, null, world::queryIrSeekerFrame
        );
        IrSeekerFrameResult frame = seeker.queryForProbe(
                new Vec3d(0.0, 6.0, -500.0), new Vec3d(0.0, 0.0, 1.0)
        );
        assertEquals(9, frame.diagnostics().targetMaintenanceRays(),
                "a fully sampled raw-face ship must receive its nine forced OBB verdict rays");
        assertEquals(9, frame.diagnostics().targetMaintenanceHits(),
                "all nine forced OBB probes must hit the visible ship in open water");
        assertTrue(frame.samplesProjected() > 0,
                "the ship must also project surface samples into the frame");

        boolean locked = false;
        for (int distance = 395; distance >= 380; distance--) {
            IrSeekerOutput output = seeker.update(
                    new Vec3d(0.0, 6.0, -distance),
                    new Vec3d(0.0, 0.0, 1.0),
                    new Vec3d(0.0, 1.0, 0.0),
                    1_000_000_000L
            );
            if (output.hasTarget()) {
                locked = true;
            } else if (locked) {
                throw new AssertionError(
                        "far ship thermal signal blinked off at distance=" + distance
                );
            }
        }
        assertTrue(locked,
                "the forced-verdict ship must acquire a far thermal signal in this corridor");
    }

    @Test
    void weightedCentroidStaysSmoothAcrossSubpixelBoundaries() {
        LodWorld world = new LodWorld("ir-centroid-smooth", 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "hot-panel",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 400.0)),
                SixFaceSignalTexture.blank(1),
                List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, 900.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                ))
        ));
        IrSeekerConfig config = new IrSeekerConfig(
                16, Math.toRadians(5.0), 15_000.0,
                1.0e-6, null, 16, 16, 0.05
        );
        LodIrSeeker seeker = new LodIrSeeker(
                "centroid-smooth-seeker", config, null, world::queryIrSeekerFrame
        );
        double previousCentroidX = Double.NaN;
        double previousCentroidY = Double.NaN;
        double maxCentroidJump = 0.0;
        for (int distance = 400; distance >= 300; distance--) {
            world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                    "hot-panel", new Vec3d(0.0, 0.0, distance), Matrix3d.IDENTITY
            ));
            IrSeekerOutput output = seeker.update(
                    Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0),
                    new Vec3d(0.0, 1.0, 0.0), 1_000_000_000L
            );
            assertTrue(output.hasTarget(), "hot panel lost lock at distance=" + distance);
            if (Double.isFinite(previousCentroidX)) {
                maxCentroidJump = Math.max(
                        maxCentroidJump,
                        Math.hypot(
                                output.centroidPixelX() - previousCentroidX,
                                output.centroidPixelY() - previousCentroidY
                        )
                );
            }
            previousCentroidX = output.centroidPixelX();
            previousCentroidY = output.centroidPixelY();
        }
        assertTrue(maxCentroidJump < 0.5,
                "weighted centroid jumped " + maxCentroidJump
                        + "px in one metre; sub-pixel steering must be low-passed");
    }

    @Test
    void rawFacePathIsContinuousAcrossFormerThreePixelSwitch() {
        VesselBlueprint.Model ship = VesselBlueprint.forArchetype(VesselArchetype.SHIP);
        BodyBounds bounds = ship.bounds();
        List<ExposedGridFace> sternFace = new ArrayList<>();
        int minX = (int) Math.floor(bounds.min().x());
        int maxX = (int) Math.floor(bounds.max().x()) - 1;
        int minY = (int) Math.floor(bounds.min().y());
        int maxY = (int) Math.floor(bounds.max().y()) - 1;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                sternFace.add(new ExposedGridFace(
                        x, y, (int) Math.floor(bounds.min().z()),
                        SensorFace.NORTH, 900.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                ));
            }
        }
        LodWorld world = new LodWorld("ir-raw-continuity", 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship-face",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.identity(Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                sternFace
        ));
        double boundingRadius = Math.sqrt(
                bounds.sizeX() * bounds.sizeX()
                        + bounds.sizeY() * bounds.sizeY()
                        + bounds.sizeZ() * bounds.sizeZ()) * 0.5;
        double halfAngle = Math.toRadians(126.883 * 0.5);
        double formerSwitchDistance = boundingRadius * 64.0
                / (3.0 * Math.tan(halfAngle));
        assertEquals(508.678, formerSwitchDistance, 0.5,
                "test geometry must reproduce the former switch distance");

        IrSeekerConfig config = IrSeekerConfig.defaults()
                .withResolution(64)
                .withFovDegrees(126.883);
        LodIrSeeker seeker = new LodIrSeeker(
                "continuity-seeker", config, null, world::queryIrSeekerFrame
        );
        double previousPeak = Double.NaN;
        double maxAdjacentRatio = 1.0;
        for (int distance = 520; distance >= 480; distance--) {
            Vec3d origin = new Vec3d(0.0, 0.0, -distance);
            IrSeekerFrameResult frame = seeker.queryForProbe(
                    origin, new Vec3d(0.0, 0.0, 1.0)
            );
            double peak = contrastPeak(frame);
            assertTrue(peak > 1.0e-4,
                    "hot stern face disappeared at distance=" + distance
                            + " peak=" + peak);
            if (Double.isFinite(previousPeak)) {
                maxAdjacentRatio = Math.max(
                        maxAdjacentRatio,
                        Math.max(peak / previousPeak, previousPeak / peak)
                );
            }
            previousPeak = peak;
        }
        assertTrue(maxAdjacentRatio < 1.2,
                "raw-face contrast stepped " + maxAdjacentRatio
                        + "x across the former near/far switch");
    }

    private static PhysicalCubeEntity hotFaceEntity(
            String id,
            BodyBounds bounds,
            int northPlaneBlockZ
    ) {
        List<ExposedGridFace> faces = new ArrayList<>();
        int minX = (int) Math.floor(bounds.min().x());
        int maxX = (int) Math.floor(bounds.max().x()) - 1;
        int minY = (int) Math.floor(bounds.min().y());
        int maxY = (int) Math.floor(bounds.max().y()) - 1;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                faces.add(new ExposedGridFace(
                        x, y, northPlaneBlockZ, SensorFace.NORTH, 900.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                ));
            }
        }
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.identity(Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                faces
        );
    }

    private static double contrastPeak(IrSeekerFrameResult frame) {
        float[] contrast = frame.contrastRadiance();
        double peak = 0.0;
        for (float value : contrast) {
            peak = Math.max(peak, value);
        }
        return peak;
    }
}
