package com.verr1.simlib.core.surface;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.debug.VsStyleBlockShipDemo;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurfaceFacePatchBuilderTest {

    private static final BodyBounds BOUNDS = new BodyBounds(
            new Vec3d(0.0, 0.0, 0.0),
            new Vec3d(4.0, 4.0, 4.0)
    );

    @Test
    void mergesUniformCoplanarFacesIntoOneLargePatch() {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                faces.add(face(x, 1, z, SensorFace.UP, 443.0, 0.0f));
            }
        }

        List<SurfaceFacePatch> patches = SurfaceFacePatchBuilder.build(BOUNDS, faces);

        assertEquals(1, patches.size());
        SurfaceFacePatch patch = patches.get(0);
        assertEquals(SensorFace.UP, patch.face());
        assertEquals(0, patch.minU());
        assertEquals(3, patch.maxU());
        assertEquals(0, patch.minV());
        assertEquals(3, patch.maxV());
        assertEquals(2.0, patch.plane(), 1.0e-9);
        assertEquals(16, patch.cellCount());
        assertEquals(16.0, patch.areaSquareMeters(), 1.0e-9);
        assertEquals(443.0, patch.temperatureKelvin(), 1.0e-9);
        assertEquals(16, patch.faces().size());
    }

    @Test
    void disjointFacesStaySeparateAndEmptyCellsHaveNoPatch() {
        List<SurfaceFacePatch> patches = SurfaceFacePatchBuilder.build(
                BOUNDS,
                List.of(
                        face(0, 1, 0, SensorFace.UP, 443.0, 0.0f),
                        face(1, 1, 0, SensorFace.UP, 443.0, 0.0f),
                        face(3, 1, 3, SensorFace.UP, 443.0, 0.0f)
                )
        );

        assertEquals(2, patches.size());
        assertEquals(2, patches.get(0).cellCount());
        assertEquals(1, patches.get(1).cellCount());
        assertTrue(patches.stream().allMatch(patch ->
                patch.maxU() == patch.minU() && patch.maxV() == patch.minV()
                        || patch.maxU() == 1 && patch.maxV() == 0));
    }

    @Test
    void adjacentFacesWithDifferentTemperatureKeepSeparatePatches() {
        List<SurfaceFacePatch> patches = SurfaceFacePatchBuilder.build(
                BOUNDS,
                List.of(
                        face(0, 1, 0, SensorFace.UP, 293.0, 0.0f),
                        face(1, 1, 0, SensorFace.UP, 443.0, 0.0f)
                )
        );

        assertEquals(2, patches.size());
        assertTrue(patches.stream().noneMatch(patch -> patch.cellCount() > 1));
    }

    @Test
    void patchPlaneContainsTheAuthoritativeDepthOffset() {
        SurfaceFacePatch patch = SurfaceFacePatchBuilder.build(
                BOUNDS,
                List.of(face(1, 1, 1, SensorFace.UP, 443.0, 0.25f))
        ).get(0);

        assertEquals(1.0, patch.plane(), 1.0e-9);
        assertEquals(0.75f, SurfaceTextureMapper.mappedDepth(
                BOUNDS,
                face(1, 1, 1, SensorFace.UP, 443.0, 0.25f)
        ), 1.0e-6f);
    }

    @Test
    void blockShipRawFacesCollapseToLargeSurfacePatches() {
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();

        List<SurfaceFacePatch> patches = SurfaceFacePatchBuilder.build(
                model.bounds(), model.exposedFaces()
        );

        assertTrue(patches.size() * 5 < model.exposedFaces().size(),
                "block faces must aggregate into substantially fewer patches: "
                        + patches.size() + " vs " + model.exposedFaces().size());
        assertTrue(patches.stream().anyMatch(patch -> patch.cellCount() >= 100),
                "large decks/sides must remain one large surface patch");
        int coveredCells = patches.stream().mapToInt(SurfaceFacePatch::cellCount).sum();
        assertEquals((int) model.exposedFaces().stream().filter(face -> face.exposed()).count(),
                coveredCells,
                "patch aggregation must preserve exact exposed-face coverage");
    }

    private static ExposedGridFace face(
            int x,
            int y,
            int z,
            SensorFace direction,
            double temperatureKelvin,
            float depth
    ) {
        return new ExposedGridFace(
                x, y, z, direction, temperatureKelvin, depth, true,
                SensorMaterialProfile.METAL_ID, 1.0
        );
    }
}
