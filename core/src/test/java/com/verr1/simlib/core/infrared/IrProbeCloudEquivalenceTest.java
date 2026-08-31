package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.debug.guidance.VesselArchetype;
import com.verr1.simlib.core.debug.guidance.VesselBlueprint;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.DynamicOcclusionIndex;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OcclusionHit;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.radar.RadarHullLinkProbe;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.SignalTargetIndex;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bit-exactness guards for the shared-probe-cloud maintenance path: the cloud variant
 * of the spread selection, the tier-1 occlusion batch and the per-batch cloud cache must
 * all reproduce the legacy per-query results exactly, because the optimization is only
 * allowed to remove redundant work - never to change a frame value.
 */
class IrProbeCloudEquivalenceTest {

    private static PhysicalCubeEntity ship(String id, Vec3d position, Matrix3d rotation) {
        VesselBlueprint.Model model = VesselBlueprint.forArchetype(VesselArchetype.SHIP);
        // Map the authoritative faces into the six-face signal texture exactly like the
        // world's surface-patch path, so the entity is a real signal target (the blank
        // texture of the raw constructor has zero band radiance and would be filtered).
        return SurfaceTextureMapper.mapAuthoritativeFaces(new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                model.bounds(),
                BodyTransformSnapshot.fromRotationMatrix(position, rotation),
                SixFaceSignalTexture.blank(1),
                model.exposedFaces()
        ), new SensorMaterialRegistry());
    }

    private static PhysicalCubeEntity blocker(String id, Vec3d position, double sizeX, double sizeY, double sizeZ) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-sizeX * 0.5, -sizeY * 0.5, -sizeZ * 0.5),
                        new Vec3d(sizeX * 0.5, sizeY * 0.5, sizeZ * 0.5)
                ),
                BodyTransformSnapshot.identity(position),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
    }

    @Test
    void cloudSpreadSelectionMatchesLegacySelection() {
        double yaw = 0.6;
        Matrix3d rotation = new Matrix3d(
                Math.cos(yaw), 0.0, Math.sin(yaw),
                0.0, 1.0, 0.0,
                -Math.sin(yaw), 0.0, Math.cos(yaw)
        );
        PhysicalCubeEntity entity = ship(
                "rotated-ship", new Vec3d(40.0, 70.0, 600.0), rotation
        );
        double[] cloud = RadarHullLinkProbe.rawFaceWorldCloud(entity);
        assertTrue(cloud.length >= 6, "the ship must expose faces");
        Vec3d[] origins = {
                new Vec3d(40.0, 72.0, 500.0),
                new Vec3d(0.0, 90.0, -2400.0),
                new Vec3d(500.0, 80.0, 600.0),
                new Vec3d(40.0, 400.0, 600.0)
        };
        for (Vec3d origin : origins) {
            for (int budget : new int[]{1, 3, 9, 12}) {
                List<Vec3d> legacy = RadarHullLinkProbe.samplePointsSpread(entity, origin, budget);
                List<Vec3d> fromCloud = RadarHullLinkProbe.samplePointsSpread(entity, origin, budget, cloud);
                assertEquals(legacy.size(), fromCloud.size(),
                        "selection size differs at budget=" + budget + " origin=" + origin);
                for (int index = 0; index < legacy.size(); index++) {
                    assertEquals(legacy.get(index).x(), fromCloud.get(index).x(), 0.0,
                            "x differs at budget=" + budget + " index=" + index);
                    assertEquals(legacy.get(index).y(), fromCloud.get(index).y(), 0.0,
                            "y differs at budget=" + budget + " index=" + index);
                    assertEquals(legacy.get(index).z(), fromCloud.get(index).z(), 0.0,
                            "z differs at budget=" + budget + " index=" + index);
                }
            }
        }
    }

    @Test
    void probeCloudCacheReusesOneArrayPerEntity() {
        IrProbeCloudCache cache = new IrProbeCloudCache();
        PhysicalCubeEntity entity = ship("cached-ship", new Vec3d(0.0, 0.0, 800.0), Matrix3d.IDENTITY);
        double[] first = cache.cloud(entity);
        assertNotNull(first);
        assertSame(first, cache.cloud(entity), "second lookup must reuse the shared cloud");
        assertNull(cache.cloud(blocker("plain-box", Vec3d.ZERO, 10.0, 10.0, 10.0)),
                "shell-only bodies never need a cloud");
    }

    @Test
    void tierOneBatchAgreesWithSurfaceBatch() {
        PhysicalCubeEntity visible = ship("visible-ship", new Vec3d(-240.0, 0.0, 0.0), Matrix3d.IDENTITY);
        PhysicalCubeEntity hidden = ship("hidden-ship", new Vec3d(0.0, 0.0, 0.0), Matrix3d.IDENTITY);
        PhysicalCubeEntity wall = blocker("wall", new Vec3d(0.0, 101.0, -450.0), 60.0, 50.0, 12.0);
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.empty(),
                DynamicOcclusionIndex.build(List.of(visible, hidden, wall)),
                1L, 1L, 1L
        );
        Vec3d origin = new Vec3d(0.0, 200.0, -900.0);
        List<PropagationRay> rays = List.of(
                new PropagationRay(
                        "t1-visible", origin, visible.bounds().center(),
                        PropagationFilter.allGeometry(0.5)
                ),
                new PropagationRay(
                        "t1-hidden", origin, hidden.bounds().center(),
                        PropagationFilter.allGeometry(0.5)
                ),
                new PropagationRay(
                        "t1-sky", origin, new Vec3d(0.0, 400.0, 2000.0),
                        PropagationFilter.allGeometry(0.5)
                )
        );
        List<OcclusionHit> tierOne = propagation.traceFirstOcclusionBatch(rays);
        List<PropagationSurfaceHit> tierTwo = propagation.traceSurfaceBatch(rays);
        assertEquals(rays.size(), tierOne.size());
        assertEquals(rays.size(), tierTwo.size());
        for (int index = 0; index < rays.size(); index++) {
            OcclusionHit lean = tierOne.get(index);
            PropagationSurfaceHit detailed = tierTwo.get(index);
            assertEquals(detailed.blocked(), lean.blocked(), "blocked mismatch at " + index);
            assertEquals(detailed.hit().occluderId(), lean.occluderId(), "occluder mismatch at " + index);
            assertEquals(detailed.hit().hitDistance(), lean.hitDistance(), 0.0,
                    "hit distance mismatch at " + index);
        }
        assertTrue(tierTwo.get(1).blocked(), "the wall must block the hidden ship");
        assertTrue(!tierTwo.get(2).blocked(), "the sky ray must be clear");
    }

    @Test
    void cachedEngineRunIsBitIdenticalToUncached() {
        PhysicalCubeEntity shipA = ship("ship-a", new Vec3d(-240.0, 0.0, 0.0), Matrix3d.IDENTITY);
        PhysicalCubeEntity shipB = ship("ship-b", new Vec3d(0.0, 0.0, 0.0), Matrix3d.IDENTITY);
        PhysicalCubeEntity shipC = ship("ship-c", new Vec3d(240.0, 0.0, 0.0), Matrix3d.IDENTITY);
        // One blocker fully hides ship B, another fully hides ship C: their maintenance
        // probes all miss and the early-out AABB rays are blocked, so the run exercises
        // probe fractions, tier-1 verdicts and the early-out skip at the same time.
        PhysicalCubeEntity wallB = blocker("wall-b", new Vec3d(0.0, 101.0, -450.0), 60.0, 50.0, 12.0);
        PhysicalCubeEntity wallC = blocker("wall-c", new Vec3d(120.0, 101.0, -450.0), 60.0, 50.0, 12.0);
        SignalTargetIndex index = SignalTargetIndex.build(
                List.of(shipA, shipB, shipC), List.of(), List.of(), List.of(), 1L
        );
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.empty(),
                DynamicOcclusionIndex.build(List.of(shipA, shipB, shipC, wallB, wallC)),
                1L, 1L, 1L
        );
        InfraredSeeker seeker = new InfraredSeeker(
                "cloud-ab-ir", 16, IrSensorProfile.gameplayBalancedLwir()
        );
        IrSeekerFrameQuery query = seeker.query(
                new Vec3d(0.0, 200.0, -900.0),
                new Vec3d(0.0, -0.2, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0), 4800.0, 16, 16,
                null, 0.5, 7L
        );
        IrSeekerFrameResult baseline = IrSeekerFrameQueryEngine.query(query, index, propagation);
        IrProbeCloudCache cache = new IrProbeCloudCache();
        IrSeekerFrameResult runOne = IrSeekerFrameQueryEngine.query(
                query, index, propagation, IrLatencyCompensation.none(), cache
        );
        IrSeekerFrameResult runTwo = IrSeekerFrameQueryEngine.query(
                query, index, propagation, IrLatencyCompensation.none(), cache
        );

        assertEquals(3, baseline.diagnostics().targetAccepted(),
                "all three ships must be accepted");
        assertEquals(27, baseline.diagnostics().targetMaintenanceRays(),
                "each accepted target must receive nine forced probes");
        assertEquals(9, baseline.diagnostics().targetMaintenanceHits(),
                "only the unobstructed ship's probes may hit its own surface");

        assertMatricesBitEqual(baseline.radiance(), runOne.radiance(), "radiance run1");
        assertMatricesBitEqual(baseline.background(), runOne.background(), "background run1");
        assertMatricesBitEqual(runOne.radiance(), runTwo.radiance(), "radiance run2");
        assertMatricesBitEqual(runOne.background(), runTwo.background(), "background run2");
        assertEquals(baseline.totalRadiance(), runOne.totalRadiance(), 0.0);
        assertEquals(baseline.totalRadiance(), runTwo.totalRadiance(), 0.0);
        assertEquals(baseline.peakRadiance(), runOne.peakRadiance(), 0.0);
        assertEquals(
                baseline.diagnostics().targetMaintenanceRays(),
                runOne.diagnostics().targetMaintenanceRays()
        );
        assertEquals(
                baseline.diagnostics().targetMaintenanceHits(),
                runOne.diagnostics().targetMaintenanceHits()
        );
    }

    private static void assertMatricesBitEqual(float[] expected, float[] actual, String label) {
        assertEquals(expected.length, actual.length, label + " length");
        for (int index = 0; index < expected.length; index++) {
            assertEquals(expected[index], actual[index], 0.0f,
                    label + " differs at pixel " + index);
        }
    }
}
