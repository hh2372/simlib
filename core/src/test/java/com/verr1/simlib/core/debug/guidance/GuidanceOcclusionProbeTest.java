package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarReferenceFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

class GuidanceOcclusionProbeTest {
    @Test
    void probe(@TempDir Path tempDir) {
        // RADAR-TANK-d1000-v5 cell seed = base ^ (1000*31 + 5*17 + 0*7 + TANK(1))
        long base = 0x51B1DEA5EAL;
        long seed = base ^ (1000L * 31 + 5L * 17 + 0L * 7 + 1L);
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(128)
                .withTerrainSeed(seed);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            scenario.addVessel(new VesselConfig(
                    "target", VesselArchetype.TANK,
                    new Vec3d(0.0, 63.0, 0.0),
                    List.of(new Vec3d(0.0, 63.0, 0.0), new Vec3d(0.0, 63.0, 200.0)),
                    5.0
            ));
            // Terrain height profile along the launch->target corridor (x=0, z=-1000..0)
            NoiseHeightField hf = scenario.heightField();
            StringBuilder line = new StringBuilder("PROBE heights: ");
            for (int z = -1000; z <= 0; z += 50) {
                line.append(String.format("z=%d:%.0f ", z, hf.terrainHeight(0, z)));
            }
            System.out.println(line);
            // LOS probe from launch (0,67,-1000) to tank (0,63,0)
            var hit = scenario.world().tracePropagation(new PropagationRay(
                    "probe", new Vec3d(0.0, 67.0, -1000.0), new Vec3d(0.0, 63.0, 0.0), null));
            System.out.println("PROBE los occluder=" + hit.occluderType()
                    + " dist=" + hit.hitDistance());
            // Actual radar query from the launch point
            GameplayRadarProfile profile = GameplayRadarProfile.activeMissileSeeker();
            RadarPlatformState platform = new RadarPlatformState(
                    "probe-seeker", null,
                    new Vec3d(0.0, 67.0, -1000.0),
                    new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                    Vec3d.ZERO, 1_000_000_000L, 1L);
            RadarQuery query = profile.query(
                    platform, new Vec3d(0.0, 0.0, 1.0),
                    profile.acquisitionHalfAngleRadians(),
                    RadarReferenceFrame.of(platform.origin(), platform.forward(), platform.up()));
            RadarQueryResult result = scenario.world().queryRadar(query);
            System.out.println("PROBE radar echoes=" + result.echoes().size()
                    + " detections=" + result.detections().size()
                    + " candidates=" + result.candidateCount());
            result.detections().forEach(det -> System.out.println(
                    "PROBE det " + det.sourceId() + " snr=" + det.snr()
                    + " range=" + det.measuredRange()));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
