package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.world.LodWorldEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidanceWorldBakerTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void bakedTerrainLoadsThroughStandardCachedPath() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "bake-world", 42L, 24, 0.1, temporaryDirectory, null, false
        );
        int baked = GuidanceWorldBaker.bake(config);
        assertTrue(baked > 2_000, "24-chunk radius must bake thousands of chunks");

        // Standard loading path: engine reads .slor region files from the terrain root.
        try (LodWorldEngine engine = LodWorldEngine.create(temporaryDirectory)) {
            int loaded = engine.loadCachedTerrainChunksInBlockRadius("bake-world", 4_096);
            assertTrue(loaded > 0, "baked .slor files must load back, got " + loaded);
            assertTrue(engine.world("bake-world").terrainChunkCount() > 0);

            // A ray pointing down at the sea must hit the sea slab.
            var hit = engine.world("bake-world").tracePropagation(new PropagationRay(
                    "probe", new Vec3d(0.0, 200.0, 0.0), new Vec3d(0.0, 0.0, 0.0), null
            ));
            assertTrue(hit.hitDistance() > 0.0 && hit.hitDistance() < 200.0,
                    "sea slab must occlude the downward ray, got " + hit.hitDistance());
        }
    }
}
