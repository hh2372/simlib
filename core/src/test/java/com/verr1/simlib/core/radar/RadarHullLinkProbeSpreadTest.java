package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.debug.guidance.VesselArchetype;
import com.verr1.simlib.core.debug.guidance.VesselBlueprint;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The IR maintenance probes must cover the whole silhouette, not just the nearest hull
 * plating: a ship hidden behind a ridge with only its superstructure top poking over
 * must keep probe hits instead of being erased whole. The 3x3 angular grid selection
 * therefore has to include points from the top elevation band of the facing cloud.
 */
class RadarHullLinkProbeSpreadTest {

    @Test
    void spreadProbesCoverTheSuperstructureTop() {
        VesselBlueprint.Model model = VesselBlueprint.forArchetype(VesselArchetype.SHIP);
        PhysicalCubeEntity entity = new PhysicalCubeEntity(
                "ship",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                model.bounds(),
                com.verr1.simlib.core.body.BodyTransformSnapshot.identity(
                        new Vec3d(0.0, 66.0, 800.0)),
                com.verr1.simlib.core.surface.SixFaceSignalTexture.blank(1),
                model.exposedFaces()
        );
        Vec3d origin = new Vec3d(0.0, 78.0, -1_700.0);
        List<Vec3d> points = RadarHullLinkProbe.samplePointsSpread(entity, origin, 9);
        assertEquals(9, points.size(), "the ship must offer its full probe budget");

        double maxY = Double.NEGATIVE_INFINITY;
        for (Vec3d point : points) {
            maxY = Math.max(maxY, point.y());
        }
        // Hull waterline sits near y=62-66; the superstructure/deck top of the blueprint
        // reaches y=73. A depth-strided selection never left the low hull (max ~67.5).
        assertTrue(maxY >= 68.0,
                "spread probes must include the superstructure top, maxY=" + maxY);

        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        for (Vec3d point : points) {
            minX = Math.min(minX, point.x());
            maxX = Math.max(maxX, point.x());
        }
        assertTrue(maxX - minX >= 6.0,
                "probes must also spread across the beam, spanX=" + (maxX - minX));
    }
}
