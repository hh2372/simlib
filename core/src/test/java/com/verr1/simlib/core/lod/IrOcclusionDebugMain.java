package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.IrRadianceMatrixMetrics;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.propagation.OcclusionBatchResult;
import com.verr1.simlib.core.propagation.OcclusionRayInput;
import com.verr1.simlib.core.propagation.OcclusionRayResult;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/** Minimal reproduction of the gameplay scenario-1 IR occlusion case for debugging. */
public final class IrOcclusionDebugMain {
    private static final BodyBounds SHIP = new BodyBounds(
            new Vec3d(-20.0, -8.0, -10.0),
            new Vec3d(20.0, 8.0, 10.0)
    );

    private IrOcclusionDebugMain() {
    }

    public static void main(String[] args) {
        int distance = args.length > 0 ? Integer.parseInt(args[0]) : 300;
        double occlusion = args.length > 1 ? Double.parseDouble(args[1]) : 0.25;
        long seed = 20260718L + distance * 31L + 1L;

        LodWorld world = new LodWorld("debug", 4.0, () -> {});
        SixFaceSignalTexture texture = SixFaceSignalTexture.dynamic(SHIP, 16);
        texture.fillUniformTemperature(408.0, 0.0f, true);
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship", PhysicalCubeEntity.Type.PHYSICAL_BODY, SHIP,
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 64.0, distance), com.verr1.simlib.core.math.Matrix3d.IDENTITY,
                        Vec3d.ZERO, Vec3d.ZERO
                ),
                texture
        ));
        world.loadTerrainChunks(wall(distance, occlusion, seed));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "debug-ir", new Vec3d(0.0, 64.0, 0.0), new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0), Math.toRadians(30.0), 3000.0,
                32, 32, 1, 16, 192, "sensor-platform", 0.5,
                IrSensorProfile.gameplayBalancedLwir(), 0L
        ));

        System.out.printf(Locale.ROOT,
                "distance=%d occlusion=%.2f totalRadiance=%.6g peak=%.6g targets=%d accepted=%d physical=%d%n",
                distance, occlusion, result.totalRadiance(), result.peakRadiance(),
                result.targetsConsidered(), result.diagnostics().targetAccepted(),
                result.diagnostics().physicalTargets());
        System.out.printf(Locale.ROOT,
                "maintenance=%d/%d targetPixels=%d occludedSource=%d surfacePixels=%d%n",
                result.diagnostics().targetMaintenanceHits(),
                result.diagnostics().targetMaintenanceRays(),
                result.samplesProjected(),
                result.diagnostics().physicalRejectedOcclusion(),
                result.diagnostics().physicalSampleBuckets());
        IrRadianceMatrixMetrics m = result.contrastMetrics();
        System.out.printf(Locale.ROOT, "contrast=%.6g hasCentroid=%s centroid=(%.3f,%.3f)%n",
                m.totalWeight(), m.hasCentroid(), m.centroidPixelX(), m.centroidPixelY());
        float[] contrast = result.contrastRadiance();
        for (int y = 12; y < 20; y++) {
            StringBuilder row = new StringBuilder();
            for (int x = 8; x < 24; x++) {
                float v = contrast[y * 32 + x];
                row.append(v > 0.0f ? '#' : '.');
            }
            System.out.println("y=" + y + " " + row);
        }

        // Count blocked rays across the ship's face rect via the public occlusion API.
        List<OcclusionRayInput> rays = new ArrayList<>();
        List<String> tags = new ArrayList<>();
        double tan = Math.tan(Math.toRadians(30.0));
        for (int py = 10; py <= 22; py++) {
            for (int px = 10; px <= 22; px++) {
                double sx = ((px + 0.5) / 32.0 * 2.0 - 1.0) * tan;
                double sy = (1.0 - (py + 0.5) / 32.0 * 2.0) * tan;
                Vec3d dir = new Vec3d(sx, sy, 1.0);
                double len = Math.sqrt(dir.x() * dir.x() + dir.y() * dir.y() + dir.z() * dir.z());
                Vec3d target = new Vec3d(
                        dir.x() / len * 3000.0, 64.0 + dir.y() / len * 3000.0, dir.z() / len * 3000.0
                );
                rays.add(new OcclusionRayInput("p" + px + ":" + py, new Vec3d(0.0, 64.0, 0.0), target, null, null));
                tags.add(px + "," + py);
            }
        }
        OcclusionBatchResult batch = world.queryOcclusionBatch(new OcclusionBatchInput(rays, 0.5));
        int blockedTerrain = 0;
        int hitShip = 0;
        int missed = 0;
        for (int i = 0; i < tags.size(); i++) {
            OcclusionRayResult ray = batch.results().get(i);
            if (!ray.blocked()) {
                missed++;
            } else if (ray.occluderType() == OccluderType.TERRAIN) {
                blockedTerrain++;
            } else {
                hitShip++;
            }
        }
        System.out.printf(Locale.ROOT,
                "rect rays: blockedByTerrain=%d hitShip=%d missed=%d of %d%n",
                blockedTerrain, hitShip, missed, tags.size());

        float[] radiance = result.radiance();
        float[] background = result.background();
        double contrastSum = 0.0;
        for (int py = 10; py <= 22; py++) {
            for (int px = 10; px <= 22; px++) {
                int index = py * 32 + px;
                float c = radiance[index] - background[index];
                if (c > 0.0f) {
                    contrastSum += c;
                    System.out.printf(Locale.ROOT,
                            "  lit (%d,%d) radiance=%.4g background=%.4g contrast=%.4g%n",
                            px, py, radiance[index], background[index], c);
                }
            }
        }
        System.out.printf(Locale.ROOT, "regionContrastSum=%.6g%n", contrastSum);
    }

    private static List<LodTerrainChunk> wall(int targetDistance, double requestedOcclusion, long seed) {
        double targetPlaneZ = targetDistance + SHIP.min().z();
        double blockerPlaneZ = targetPlaneZ * 0.5;
        double projection = blockerPlaneZ / targetPlaneZ;
        int minSubcellX = (int) Math.floor(SHIP.min().x() * projection / 2.0);
        int maxSubcellX = (int) Math.ceil(SHIP.max().x() * projection / 2.0) - 1;
        int minSubcellY = (int) Math.floor((64.0 + SHIP.min().y() * projection) / 2.0);
        int maxSubcellY = (int) Math.ceil((64.0 + SHIP.max().y() * projection) / 2.0) - 1;
        int subcellZ = (int) Math.floor(blockerPlaneZ / 2.0);

        List<int[]> projected = new ArrayList<>();
        for (int subcellY = minSubcellY; subcellY <= maxSubcellY; subcellY++) {
            for (int subcellX = minSubcellX; subcellX <= maxSubcellX; subcellX++) {
                projected.add(new int[]{subcellX, subcellY, subcellZ});
            }
        }
        java.util.Collections.shuffle(projected, new Random(seed));
        int selected = (int) Math.round(requestedOcclusion * projected.size());
        Map<String, Integer> masksByCell = new LinkedHashMap<>();
        for (int index = 0; index < selected; index++) {
            int[] subcell = projected.get(index);
            int cellX = Math.floorDiv(subcell[0], 2);
            int cellY = Math.floorDiv(subcell[1], 2);
            int cellZ = Math.floorDiv(subcell[2], 2);
            int bit = Math.floorMod(subcell[0], 2)
                    | (Math.floorMod(subcell[1], 2) << 1)
                    | (Math.floorMod(subcell[2], 2) << 2);
            masksByCell.merge(cellX + ":" + cellY + ":" + cellZ, 1 << bit, (a, b) -> a | b);
        }
        int cellSize = LodTerrainChunk.DEFAULT_CELL_SIZE;
        Map<String, List<LodTerrainCell>> cellsByChunk = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : masksByCell.entrySet()) {
            String[] c = entry.getKey().split(":");
            int cellX = Integer.parseInt(c[0]);
            int cellY = Integer.parseInt(c[1]);
            int cellZ = Integer.parseInt(c[2]);
            int chunkX = Math.floorDiv(cellX, 4);
            int chunkZ = Math.floorDiv(cellZ, 4);
            int mask = entry.getValue();
            float ratio = Integer.bitCount(mask) / 8.0f;
            LodTerrainCell cell = new LodTerrainCell(
                    chunkX, chunkZ,
                    Math.floorMod(cellX, 4), cellY, Math.floorMod(cellZ, 4),
                    LodTerrainCell.Type.PARTIAL,
                    ratio, ratio, ratio,
                    cellY * cellSize, (cellY + 1) * cellSize,
                    0.0f, mask
            );
            cellsByChunk.computeIfAbsent(chunkX + ":" + chunkZ, k -> new ArrayList<>()).add(cell);
        }
        List<LodTerrainChunk> chunks = new ArrayList<>();
        for (List<LodTerrainCell> cells : cellsByChunk.values()) {
            LodTerrainCell first = cells.get(0);
            chunks.add(new LodTerrainChunk("debug", first.chunkX(), first.chunkZ(), cellSize, 1L, cells));
        }
        return chunks;
    }
}
