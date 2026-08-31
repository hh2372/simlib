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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bit-exactness guards for the per-world static item cache: cached and uncached index
 * builds must answer rays identically at every step of an entity's lifecycle - first
 * build, pose-only updates (which share bounds/raw faces/textures by reference), and
 * static-content changes (which must invalidate the cached geometry).
 */
class DynamicOcclusionIndexItemCacheTest {

    @Test
    void cachedFirstBuildMatchesUncachedBuild() {
        PhysicalCubeEntity ship = deckShip("ship", new Vec3d(0.0, 0.0, 20.0), Matrix3d.IDENTITY);
        DynamicOcclusionIndex.ItemCache cache = new DynamicOcclusionIndex.ItemCache();

        DynamicOcclusionIndex uncached = DynamicOcclusionIndex.build(List.of(ship));
        DynamicOcclusionIndex cached = DynamicOcclusionIndex.build(List.of(ship), cache);

        assertRayBatteryEquals(uncached, cached);
    }

    @Test
    void poseUpdateReusesStaticPartsAndStaysBitExact() {
        PhysicalCubeEntity original = deckShip("ship", new Vec3d(0.0, 0.0, 20.0), Matrix3d.IDENTITY);
        DynamicOcclusionIndex.ItemCache cache = new DynamicOcclusionIndex.ItemCache();
        DynamicOcclusionIndex firstBuild = DynamicOcclusionIndex.build(List.of(original), cache);

        // Pose-only update: a fresh record sharing bounds/raw faces/textures by reference,
        // exactly like LodWorld.applyPhysicalEntityPose preserves them.
        PhysicalCubeEntity moved = new PhysicalCubeEntity(
                original.entityId(),
                original.type(),
                original.bounds(),
                BodyTransformSnapshot.identity(new Vec3d(30.0, 0.0, 20.0)),
                original.texture(),
                original.rawFaces(),
                original.textureLods()
        );
        assertNotSame(original.transform(), moved.transform());
        assertSame(original.rawFaces(), moved.rawFaces());

        DynamicOcclusionIndex cachedMoved = DynamicOcclusionIndex.build(List.of(moved), cache);
        DynamicOcclusionIndex uncachedMoved = DynamicOcclusionIndex.build(List.of(moved));

        // The cached build must reflect the NEW pose (not the frozen first-build pose)…
        OcclusionHit towardNewPose = cachedMoved.hitSegment(
                new Vec3d(30.0, 5.0, 20.0),
                new Vec3d(30.0, -5.0, 20.0),
                null,
                null
        );
        assertTrue(towardNewPose.blocked(), "moved ship must occlude at its new position");
        assertEquals("ship", towardNewPose.occluderId());
        OcclusionHit towardOldPose = cachedMoved.hitSegment(
                new Vec3d(0.0, 5.0, 20.0),
                new Vec3d(0.0, -5.0, 20.0),
                null,
                null
        );
        assertFalse(towardOldPose.blocked(), "old position must be empty after the move");

        // …and be identical to an uncached build of the moved entities.
        assertRayBatteryEquals(uncachedMoved, cachedMoved);

        // The uncached first build still occludes the old position: the cache itself
        // never mutates a previously returned index.
        OcclusionHit stillOld = firstBuild.hitSegment(
                new Vec3d(0.0, 5.0, 20.0),
                new Vec3d(0.0, -5.0, 20.0),
                null,
                null
        );
        assertTrue(stillOld.blocked());
    }

    @Test
    void staticChangeInvalidatesTheCache() {
        PhysicalCubeEntity original = deckShip("ship", new Vec3d(0.0, 0.0, 20.0), Matrix3d.IDENTITY);
        DynamicOcclusionIndex.ItemCache cache = new DynamicOcclusionIndex.ItemCache();
        DynamicOcclusionIndex.build(List.of(original), cache);

        // Static change: a fresh raw-face list (surface patch) with the deck raised to
        // block row y=0, so its top face plane sits at y=1 instead of y=-1 (an interior
        // plane, exactly the geometry shape the existing face test uses). The cache key
        // no longer matches, so the geometry must be recomputed.
        List<ExposedGridFace> patchedFaces = new ArrayList<>();
        for (int x = -2; x <= 1; x++) {
            for (int z = -2; z <= 1; z++) {
                patchedFaces.add(new ExposedGridFace(x, 0, z, SensorFace.UP, 300.0, 0.0f, true, "steel", 1.0));
            }
        }
        PhysicalCubeEntity patched = new PhysicalCubeEntity(
                original.entityId(),
                original.type(),
                original.bounds(),
                original.transform(),
                original.texture(),
                patchedFaces,
                original.textureLods()
        );

        DynamicOcclusionIndex cachedPatched = DynamicOcclusionIndex.build(List.of(patched), cache);
        DynamicOcclusionIndex uncachedPatched = DynamicOcclusionIndex.build(List.of(patched));

        // Vertical ray onto the deck: the raised deck's top face is at y=1 (distance 4).
        // A stale cache would still report the old floor plate at y=-1 (distance 6).
        OcclusionHit cachedHit = cachedPatched.hitSegment(
                new Vec3d(0.0, 5.0, 20.0),
                new Vec3d(0.0, -5.0, 20.0),
                null,
                null
        );
        OcclusionHit uncachedHit = uncachedPatched.hitSegment(
                new Vec3d(0.0, 5.0, 20.0),
                new Vec3d(0.0, -5.0, 20.0),
                null,
                null
        );
        assertTrue(cachedHit.blocked());
        assertTrue(uncachedHit.blocked());
        assertEquals(uncachedHit.hitDistance(), cachedHit.hitDistance(), 0.0);
        assertEquals(4.0, cachedHit.hitDistance(), 1.0e-9,
                "patched deck geometry must be honoured, not the stale cached one");
        assertRayBatteryEquals(uncachedPatched, cachedPatched);
    }

    @Test
    void surfaceDataAgreesBetweenCachedAndUncachedBuilds() {
        PhysicalCubeEntity ship = deckShip("ship", new Vec3d(0.0, 0.0, 20.0), Matrix3d.IDENTITY);
        DynamicOcclusionIndex.ItemCache cache = new DynamicOcclusionIndex.ItemCache();
        DynamicOcclusionIndex cached = DynamicOcclusionIndex.build(List.of(ship), cache);
        DynamicOcclusionIndex uncached = DynamicOcclusionIndex.build(List.of(ship));

        Vec3d origin = new Vec3d(0.0, 5.0, 20.0);
        Vec3d direction = new Vec3d(0.0, -1.0, 0.0);
        DynamicOcclusionIndex.SurfaceData cachedData = cached.surfaceData(
                "ship", new Vec3d(0.0, 0.0, 20.0), direction, 5.0
        );
        DynamicOcclusionIndex.SurfaceData uncachedData = uncached.surfaceData(
                "ship", new Vec3d(0.0, 0.0, 20.0), direction, 5.0
        );
        assertTrue(cachedData != null && uncachedData != null);
        assertEquals(uncachedData.materialId(), cachedData.materialId());
        assertEquals(uncachedData.temperatureKelvin(), cachedData.temperatureKelvin(), 0.0);
        assertEquals(uncachedData.normal().x(), cachedData.normal().x(), 0.0);
        assertEquals(uncachedData.normal().y(), cachedData.normal().y(), 0.0);
        assertEquals(uncachedData.normal().z(), cachedData.normal().z(), 0.0);
    }

    /** Compares a fixed battery of rays between two indexes, field by field. */
    private static void assertRayBatteryEquals(DynamicOcclusionIndex expected, DynamicOcclusionIndex actual) {
        Vec3d[] origins = {
                new Vec3d(0.0, 5.0, 20.0),
                new Vec3d(0.0, 0.5, 0.0),
                new Vec3d(-30.0, 2.0, 40.0),
                new Vec3d(10.0, -8.0, 20.0),
                new Vec3d(30.0, 5.0, 20.0)
        };
        Vec3d[] targets = {
                new Vec3d(0.0, -5.0, 20.0),
                new Vec3d(0.0, 0.5, 40.0),
                new Vec3d(30.0, 2.0, -10.0),
                new Vec3d(10.0, 8.0, 20.0),
                new Vec3d(30.0, -5.0, 20.0)
        };
        for (int index = 0; index < origins.length; index++) {
            OcclusionHit expectedHit = expected.hitSegment(origins[index], targets[index], null, null);
            OcclusionHit actualHit = actual.hitSegment(origins[index], targets[index], null, null);
            assertEquals(expectedHit.blocked(), actualHit.blocked(),
                    "blocked mismatch for ray " + index);
            assertEquals(expectedHit.occluderId(), actualHit.occluderId(),
                    "occluder mismatch for ray " + index);
            assertEquals(expectedHit.hitDistance(), actualHit.hitDistance(), 0.0,
                    "distance mismatch for ray " + index);
        }
    }

    private static PhysicalCubeEntity deckShip(String id, Vec3d position, Matrix3d rotation) {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int x = -2; x <= 1; x++) {
            for (int z = -2; z <= 1; z++) {
                faces.add(new ExposedGridFace(x, -2, z, SensorFace.UP, 300.0, 0.0f, true, "steel", 1.0));
            }
        }
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -2.0), new Vec3d(2.0, 2.0, 2.0)),
                BodyTransformSnapshot.fromRotationMatrix(position, rotation),
                SixFaceSignalTexture.blank(1),
                faces
        );
    }
}
