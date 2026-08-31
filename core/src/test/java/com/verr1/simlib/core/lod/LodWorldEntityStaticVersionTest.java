package com.verr1.simlib.core.lod;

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
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code entityStaticVersion} tracks entity static content (shape/bounds/faces/texture
 * and the entity set) but never pose-only updates, so debug clients can cache the heavy
 * static data and stream lightweight pose updates.
 */
class LodWorldEntityStaticVersionTest {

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

    @Test
    void poseOnlyChangesDoNotBumpStaticVersion() {
        LodWorld world = new LodWorld("static-version-world", 4.0, () -> {});
        long v0 = world.entityStaticVersion();

        // New entity: static set changed.
        world.putPhysicalEntity(box("ship", new Vec3d(0.0, 66.0, 800.0)));
        long v1 = world.entityStaticVersion();
        assertEquals(v0 + 1, v1, "registering a new entity must bump the static version");

        // Re-put the same static content at a new pose: dynamic only.
        long d0 = world.dynamicVersion();
        world.putPhysicalEntity(box("ship", new Vec3d(10.0, 66.0, 810.0)));
        assertEquals(v1, world.entityStaticVersion(),
                "a pose-only re-put must not bump the static version");
        assertEquals(d0 + 1, world.dynamicVersion(),
                "a pose-only re-put must still bump the dynamic version");

        // Pose input path: dynamic only.
        long d1 = world.dynamicVersion();
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "ship", new Vec3d(20.0, 66.0, 820.0), Matrix3d.IDENTITY));
        assertEquals(v1, world.entityStaticVersion(),
                "updatePhysicalEntityPose must not bump the static version");
        assertEquals(d1 + 1, world.dynamicVersion());

        // Surface patch: static content changed.
        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship",
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                List.of(new ExposedGridFace(0, 0, -1, SensorFace.NORTH, 443.0, 0.0f, true)),
                List.of(), 4
        ));
        assertEquals(v1 + 1, world.entityStaticVersion(),
                "a surface patch must bump the static version");

        // Removal: entity set changed.
        long v2 = world.entityStaticVersion();
        world.removePhysicalEntity("ship");
        assertEquals(v2 + 1, world.entityStaticVersion(),
                "removing an entity must bump the static version");
    }
}
