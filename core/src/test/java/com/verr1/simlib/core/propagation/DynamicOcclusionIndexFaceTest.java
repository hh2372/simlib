package com.verr1.simlib.core.propagation;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Face-level arbitration for dynamic entities: rays against entities that carry
 * authoritative exposed faces must hit the actual (optionally depth-inset) face planes,
 * not the oriented bounding box. Entities without faces keep the legacy OBB behavior.
 */
class DynamicOcclusionIndexFaceTest {

    @Test
    void rayThroughEmptyBoundingBoxRegionIsClear() {
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(floorShip("ship")));

        // Crosses the OBB at y=1.5, far above the floor plate (top face at y=-1).
        OcclusionHit hit = index.hitSegment(
                new Vec3d(0.0, 1.5, 0.0),
                new Vec3d(0.0, 1.5, 40.0),
                null,
                null
        );

        assertFalse(hit.blocked());
    }

    @Test
    void faceHitLandsOnExactFacePlane() {
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(floorShip("ship")));

        // Vertical ray onto the deck: the box top is at y=2 but the only surface is the
        // floor plate's top face at y=-1, so the hit must be at distance 6, not 3.
        OcclusionHit hit = index.hitSegment(
                new Vec3d(0.0, 5.0, 20.0),
                new Vec3d(0.0, -5.0, 20.0),
                null,
                null
        );

        assertTrue(hit.blocked());
        assertEquals("ship", hit.occluderId());
        assertEquals(6.0, hit.hitDistance(), 1.0e-9);
    }

    @Test
    void depthInsetFaceOffsetsHitPlane() {
        // Single face on the top layer with a 50% normalized inward depth inset:
        // plane = blockY + 1 - 0.5 * sizeY = 2 - 2 = 0, while the box top is at y=2.
        List<ExposedGridFace> faces = List.of(
                new ExposedGridFace(0, 1, 0, SensorFace.UP, 300.0, 0.5f, true, "steel", 1.0)
        );
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(
                facedEntity("inset", BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 20.0)), faces)
        ));

        OcclusionHit hit = index.hitSegment(
                new Vec3d(0.5, 5.0, 20.5),
                new Vec3d(0.5, -5.0, 20.5),
                null,
                null
        );

        assertTrue(hit.blocked());
        assertEquals(5.0, hit.hitDistance(), 1.0e-9);
    }

    @Test
    void entityWithoutRawFacesKeepsObbHit() {
        PhysicalCubeEntity box = new PhysicalCubeEntity(
                "box",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -2.0), new Vec3d(2.0, 2.0, 2.0)),
                BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 20.0)),
                SixFaceSignalTexture.blank(1)
        );
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(box));

        OcclusionHit hit = index.hitSegment(
                new Vec3d(0.0, 5.0, 20.0),
                new Vec3d(0.0, -5.0, 20.0),
                null,
                null
        );

        assertTrue(hit.blocked());
        assertEquals(3.0, hit.hitDistance(), 1.0e-9);
    }

    @Test
    void rotatedEntityFaceHitInWorldSpace() {
        // 90 degrees about Y: local (x, y, z) maps to world (z, y, -x).
        Matrix3d rotation = Matrix3d.fromRowMajor(new double[]{
                0.0, 0.0, 1.0,
                0.0, 1.0, 0.0,
                -1.0, 0.0, 0.0
        });
        // EAST face of local block (0,0,0): plane x=1, rect y in [0,1], z in [0,1].
        // In world space that is the plane z = 19, x in [0,1], y in [0,1].
        List<ExposedGridFace> faces = List.of(
                new ExposedGridFace(0, 0, 0, SensorFace.EAST, 300.0, 0.0f, true, "steel", 1.0)
        );
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(
                facedEntity("rot", BodyTransformSnapshot.fromRotationMatrix(new Vec3d(0.0, 0.0, 20.0), rotation), faces)
        ));

        OcclusionHit hit = index.hitSegment(
                new Vec3d(0.5, 0.5, 0.0),
                new Vec3d(0.5, 0.5, 40.0),
                null,
                null
        );

        assertTrue(hit.blocked());
        // OBB entry would be z=18; the recessed face sits one block deeper at z=19.
        assertEquals(19.0, hit.hitDistance(), 1.0e-9);

        DynamicOcclusionIndex.SurfaceData surface = index.surfaceData(
                "rot",
                new Vec3d(0.5, 0.5, 19.0),
                new Vec3d(0.0, 0.0, 40.0),
                19.0
        );
        assertTrue(surface != null);
        assertEquals(0.0, surface.normal().x(), 1.0e-9);
        assertEquals(0.0, surface.normal().y(), 1.0e-9);
        assertEquals(-1.0, surface.normal().z(), 1.0e-9);
        assertEquals("steel", surface.materialId());
        assertEquals(300.0, surface.temperatureKelvin(), 1.0e-9);
    }

    @Test
    void rayOriginatingInsideBoxStillSkipsEntity() {
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(floorShip("ship")));

        // Origin inside the box, aiming down through the floor plate: legacy semantics
        // (no self-collision on the way out) are unchanged.
        OcclusionHit hit = index.hitSegment(
                new Vec3d(0.0, 0.5, 20.0),
                new Vec3d(0.0, -5.0, 20.0),
                null,
                null
        );

        assertFalse(hit.blocked());
    }

    @Test
    void faceCrossingFromBelowAlsoBlocks() {
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(floorShip("ship")));

        // Two-sided arbitration: crossing the deck plane from underneath is still a hit.
        OcclusionHit hit = index.hitSegment(
                new Vec3d(0.5, -5.0, 20.5),
                new Vec3d(0.5, 5.0, 20.5),
                null,
                null
        );

        assertTrue(hit.blocked());
        assertEquals(4.0, hit.hitDistance(), 1.0e-9);
    }

    @Test
    void surfaceDataReportsExactPatch() {
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(floorShip("ship")));

        DynamicOcclusionIndex.SurfaceData surface = index.surfaceData(
                "ship",
                new Vec3d(0.5, -1.0, 20.5),
                new Vec3d(0.0, -1.0, 0.0),
                6.0
        );

        assertTrue(surface != null);
        assertEquals(0.0, surface.normal().x(), 1.0e-9);
        assertEquals(1.0, surface.normal().y(), 1.0e-9);
        assertEquals(0.0, surface.normal().z(), 1.0e-9);
        assertEquals("steel", surface.materialId());
        assertEquals(300.0, surface.temperatureKelvin(), 1.0e-9);
    }

    @Test
    void gridPathUsesFaceArbitration() {
        List<PhysicalCubeEntity> entities = new ArrayList<>();
        entities.add(floorShip("ship"));
        int filler = 0;
        while (entities.size() < 256) {
            double offset = 10_000.0 + filler * 130.0;
            entities.add(new PhysicalCubeEntity(
                    "filler-" + filler,
                    PhysicalCubeEntity.Type.PHYSICAL_BODY,
                    new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                    BodyTransformSnapshot.identity(new Vec3d(offset, 10_000.0, offset)),
                    SixFaceSignalTexture.blank(1)
            ));
            filler++;
        }
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(entities);

        OcclusionHit throughEmpty = index.hitSegment(
                new Vec3d(0.0, 1.5, 0.0),
                new Vec3d(0.0, 1.5, 40.0),
                null,
                null
        );
        OcclusionHit ontoDeck = index.hitSegment(
                new Vec3d(0.0, 5.0, 20.0),
                new Vec3d(0.0, -5.0, 20.0),
                null,
                null
        );

        assertFalse(throughEmpty.blocked());
        assertTrue(ontoDeck.blocked());
        assertEquals(6.0, ontoDeck.hitDistance(), 1.0e-9);
    }

    /**
     * A 4x4x4 box entity whose only solid content is the bottom block layer:
     * sixteen UP faces at local plane y=-1 (merged into one patch), nothing above.
     */
    @Test
    void singleBlockShipHitBoundaryIsExactSubFacePrecision() {
        // 单方块船（VS2 语义）：ship AABB = [block, block+1]（VS2 ShipData 对 max 加 1），
        // 六个面全部暴露。检测器面对的命中判定必须是亚面精确的——命中/未命中的边界
        // 恰好在方块棱上（±0.5），任何亚面级的膨胀/收缩都会让小目标命中率失真。
        List<ExposedGridFace> faces = new ArrayList<>();
        for (SensorFace face : SensorFace.values()) {
            faces.add(new ExposedGridFace(0, 0, 0, face, 293.15, 0.0f, true, "steel", 1.0));
        }
        // 局部块坐标 [0,1]^3；transform 位置 = bounds 中心（VsShipSurfaceTracker.poseInput 语义）。
        BodyBounds bounds = new BodyBounds(new Vec3d(0.0, 0.0, 0.0), new Vec3d(1.0, 1.0, 1.0));
        PhysicalCubeEntity ship = new PhysicalCubeEntity(
                "vs:ship:1",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.identity(new Vec3d(100.5, -15.5, 50.5)),
                SixFaceSignalTexture.blank(1),
                faces
        );
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(ship));

        // 沿 -Z 射向方块北面（世界 z=50 平面），横向偏移扫过方块中心 (100.5, -15.5)。
        // 命中边界必须精确在 ±0.5：±0.5 恰好压棱命中（闭区间），±0.5+1e-9 未命中。
        double[][] inFace = {
                {0.0, 0.0}, {0.4, 0.0}, {-0.4, 0.0}, {0.0, 0.4}, {0.0, -0.4},
                {0.49, 0.49}, {-0.49, -0.49},
                {0.5, 0.0}, {-0.5, 0.0}, {0.0, 0.5}, {0.0, -0.5},
                {0.5, 0.5}, {-0.5, 0.5}, {0.5, -0.5}, {-0.5, -0.5},
        };
        for (double[] offset : inFace) {
            Vec3d origin = new Vec3d(100.5 + offset[0], -15.5 + offset[1], 80.0);
            Vec3d target = new Vec3d(100.5 + offset[0], -15.5 + offset[1], 20.0);
            OcclusionHit hit = index.hitSegment(origin, target, null, null);
            assertTrue(hit.blocked(),
                    "ray at lateral offset (" + offset[0] + "," + offset[1] + ") must hit the block");
            // 从 +Z 射入，首个相交面是南面（局部 plane=1 → 世界 z=51）：
            // 命中距离精确 = 80 - 51 = 29，亚面级精确（无膨胀/收缩）。
            assertEquals(29.0, hit.hitDistance(), 1.0e-9,
                    "hit distance must be the exact face plane crossing");
        }
        double[][] outFace = {
                {0.50000001, 0.0}, {-0.50000001, 0.0}, {0.0, 0.50000001},
                {0.0, -0.50000001}, {0.6, 0.0}, {0.0, 0.6}, {0.51, 0.51},
        };
        for (double[] offset : outFace) {
            Vec3d origin = new Vec3d(100.5 + offset[0], -15.5 + offset[1], 80.0);
            Vec3d target = new Vec3d(100.5 + offset[0], -15.5 + offset[1], 20.0);
            OcclusionHit hit = index.hitSegment(origin, target, null, null);
            assertFalse(hit.blocked(),
                    "ray at lateral offset (" + offset[0] + "," + offset[1] + ") must miss");
        }

        // 斜射（45°）：从斜上方射向方块，命中边界仍须在方块棱上。
        for (double[] offset : new double[][]{{0.4, 0.4}, {0.5, 0.5}}) {
            Vec3d origin = new Vec3d(
                    100.5 + offset[0] + 30.0, -15.5 + offset[1] + 30.0, 80.0);
            Vec3d target = new Vec3d(
                    100.5 + offset[0] - 30.0, -15.5 + offset[1] - 30.0, 20.0);
            assertTrue(index.hitSegment(origin, target, null, null).blocked(),
                    "diagonal ray offset (" + offset[0] + "," + offset[1] + ") must hit");
        }
        Vec3d origin = new Vec3d(100.5 + 0.51 + 30.0, -15.5 + 0.51 + 30.0, 80.0);
        Vec3d target = new Vec3d(100.5 + 0.51 - 30.0, -15.5 + 0.51 - 30.0, 20.0);
        assertFalse(index.hitSegment(origin, target, null, null).blocked(),
                "diagonal ray just outside the edge must miss");
    }

    @Test
    void rotatedSingleBlockShipKeepsExactFaceBoundary() {
        // 旋转 45°（绕 Y）的单方块船：面仲裁在局部坐标里做，世界系旋转不引入亚面误差。
        // 旋转后的方块对角线朝向 ±Z；沿 -Z 从正对角线中心射入，横向偏移以对角线
        // 投影半宽（√2/2 ≈ 0.7071）为界。
        Matrix3d rotation = Matrix3d.fromRowMajor(new double[]{
                0.7071067811865476, 0.0, -0.7071067811865476,
                0.0, 1.0, 0.0,
                0.7071067811865476, 0.0, 0.7071067811865476
        });
        List<ExposedGridFace> faces = new ArrayList<>();
        for (SensorFace face : SensorFace.values()) {
            faces.add(new ExposedGridFace(0, 0, 0, face, 293.15, 0.0f, true, "steel", 1.0));
        }
        BodyBounds bounds = new BodyBounds(new Vec3d(0.0, 0.0, 0.0), new Vec3d(1.0, 1.0, 1.0));
        PhysicalCubeEntity ship = new PhysicalCubeEntity(
                "vs:ship:2",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.fromRotationMatrix(new Vec3d(100.5, -15.5, 50.5), rotation),
                SixFaceSignalTexture.blank(1),
                faces
        );
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(List.of(ship));

        double halfDiagonal = Math.sqrt(2.0) / 2.0;
        // 对角线方向（局部 x 轴指向世界 +X+Z/√2，横向为局部 z 投影）。
        // 沿 -Z 射线在旋转方块上的横向覆盖半宽 = √2/2。
        for (double[] offset : new double[][]{
                {0.0, 0.0}, {halfDiagonal - 0.01, 0.0}, {-(halfDiagonal - 0.01), 0.0},
                {0.0, 0.5}, {0.0, -0.5}}) {
            Vec3d origin = new Vec3d(100.5 + offset[0], -15.5 + offset[1], 80.0);
            Vec3d target = new Vec3d(100.5 + offset[0], -15.5 + offset[1], 20.0);
            assertTrue(index.hitSegment(origin, target, null, null).blocked(),
                    "rotated block ray offset (" + offset[0] + "," + offset[1] + ") must hit");
        }
        Vec3d origin = new Vec3d(100.5 + halfDiagonal + 0.01, -15.5, 80.0);
        Vec3d target = new Vec3d(100.5 + halfDiagonal + 0.01, -15.5, 20.0);
        assertFalse(index.hitSegment(origin, target, null, null).blocked(),
                "rotated block ray beyond the diagonal edge must miss");
    }

    private static PhysicalCubeEntity floorShip(String id) {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int x = -2; x <= 1; x++) {
            for (int z = -2; z <= 1; z++) {
                faces.add(new ExposedGridFace(x, -2, z, SensorFace.UP, 300.0, 0.0f, true, "steel", 1.0));
            }
        }
        return facedEntity(id, BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 20.0)), faces);
    }

    private static PhysicalCubeEntity facedEntity(
            String id,
            BodyTransformSnapshot transform,
            List<ExposedGridFace> faces
    ) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -2.0), new Vec3d(2.0, 2.0, 2.0)),
                transform,
                SixFaceSignalTexture.blank(1),
                faces
        );
    }
}
