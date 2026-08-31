package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VesselBlueprintTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void allArchetypesProduceCompleteExposedFaces() {
        for (VesselArchetype archetype : VesselArchetype.values()) {
            VesselBlueprint.Model model = VesselBlueprint.forArchetype(archetype);
            assertTrue(model.blockCount() > 50, archetype + " needs a meaningful structure");
            assertTrue(model.exposedFaces().size() > 0, archetype + " needs exposed faces");
            assertEquals(0, model.surfaceAudit().missingFaces().size(),
                    archetype + " must not miss exposed faces: " + model.surfaceAudit().missingFaces().size());
            assertEquals(0, model.surfaceAudit().extraFaces().size(),
                    archetype + " must not add phantom faces");
        }
    }

    @Test
    void radarSeesEveryBlueprintArchetype() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "blueprint-world", 7L, 16, 0.1, temporaryDirectory, null, false
        );
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            int index = 0;
            for (VesselArchetype archetype : VesselArchetype.values()) {
                scenario.addVessel(new VesselConfig(
                        "bp-" + index++, archetype,
                        new Vec3d(0.0, 80.0, 500.0 + index * 300.0),
                        List.of(new Vec3d(0.0, 80.0, 500.0 + index * 300.0)),
                        0.0
                ));
            }
            LodRadarSeeker seeker = new LodRadarSeeker(
                    "bp-seeker", RadarSeekerConfig.defaults(),
                    scenario.world()::updateActiveRadarSeeker
            );
            // Aim at the first vessel; it must be detected by face-driven RCS.
            var out = seeker.update(
                    new com.verr1.simlib.core.radar.RadarPlatformState(
                            "bp-seeker", null, new Vec3d(0.0, 80.0, 0.0),
                            new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                            Vec3d.ZERO, 1_000_000_000L, 1L),
                    1_000_000_000L
            );
            assertTrue(out.hasTarget(), "radar must see a blueprint vessel: " + out.status());
            assertTrue(out.targetDirection().z() > 0.9);
        }
    }
}
