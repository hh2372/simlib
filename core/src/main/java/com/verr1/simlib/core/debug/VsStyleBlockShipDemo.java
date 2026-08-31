package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SurfacePatchAudit;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds a standalone block ship through the same exposed-face input used by the VS adapter. */
public final class VsStyleBlockShipDemo {
    private static final List<Direction> DIRECTIONS = List.of(
            new Direction(1, 0, 0, SensorFace.EAST),
            new Direction(-1, 0, 0, SensorFace.WEST),
            new Direction(0, 1, 0, SensorFace.UP),
            new Direction(0, -1, 0, SensorFace.DOWN),
            new Direction(0, 0, 1, SensorFace.SOUTH),
            new Direction(0, 0, -1, SensorFace.NORTH)
    );

    private VsStyleBlockShipDemo() {
    }

    public static Model build() {
        Map<BlockKey, BlockSpec> blocks = new LinkedHashMap<>();
        buildHull(blocks);
        buildSuperstructure(blocks);
        buildMachinery(blocks);
        buildWeaponsAndMast(blocks);

        int minX = blocks.keySet().stream().mapToInt(BlockKey::x).min().orElse(0);
        int minY = blocks.keySet().stream().mapToInt(BlockKey::y).min().orElse(0);
        int minZ = blocks.keySet().stream().mapToInt(BlockKey::z).min().orElse(0);
        int maxX = blocks.keySet().stream().mapToInt(BlockKey::x).max().orElse(0) + 1;
        int maxY = blocks.keySet().stream().mapToInt(BlockKey::y).max().orElse(0) + 1;
        int maxZ = blocks.keySet().stream().mapToInt(BlockKey::z).max().orElse(0) + 1;
        BodyBounds bounds = new BodyBounds(
                new Vec3d(minX, minY, minZ),
                new Vec3d(maxX, maxY, maxZ)
        );

        List<ExposedGridFace> exposedFaces = new ArrayList<>();
        for (Map.Entry<BlockKey, BlockSpec> entry : blocks.entrySet()) {
            BlockKey block = entry.getKey();
            BlockSpec spec = entry.getValue();
            for (Direction direction : DIRECTIONS) {
                BlockKey neighbor = new BlockKey(
                        block.x() + direction.dx(),
                        block.y() + direction.dy(),
                        block.z() + direction.dz()
                );
                if (blocks.containsKey(neighbor)) {
                    continue;
                }
                exposedFaces.add(new ExposedGridFace(
                        block.x(), block.y(), block.z(), direction.face(),
                        InfraredThermalModel.blockLightToKelvin(spec.lightEmission()),
                        0.0f, true, spec.materialId(), 1.0
                ));
            }
        }
        SurfacePatchAudit.Result audit = SurfacePatchAudit.compare(
                bounds,
                (x, y, z) -> blocks.containsKey(new BlockKey(x, y, z)),
                exposedFaces
        );
        return new Model(bounds, List.copyOf(exposedFaces), blocks.size(), audit);
    }

    private static void buildHull(Map<BlockKey, BlockSpec> blocks) {
        BlockSpec hull = block(SensorMaterialProfile.METAL_ID, 0);
        BlockSpec deck = block(SensorMaterialProfile.COMPOSITE_ID, 0);
        for (int x = -24; x <= 24; x++) {
            double bowTaper = x > 13 ? (25.0 - x) / 12.0 : 1.0;
            double sternTaper = x < -20 ? (x + 25.0) / 5.0 : 1.0;
            double taper = Math.max(0.08, Math.min(bowTaper, sternTaper));
            int widest = Math.max(1, (int) Math.floor(7.0 * taper));
            for (int y = 0; y <= 5; y++) {
                int inset = switch (y) {
                    case 0 -> 3;
                    case 1 -> 2;
                    case 2 -> 1;
                    default -> 0;
                };
                int halfWidth = Math.max(0, widest - inset);
                for (int z = -halfWidth; z <= halfWidth; z++) {
                    put(blocks, x, y, z, y == 5 ? deck : hull);
                }
            }
        }
    }

    private static void buildSuperstructure(Map<BlockKey, BlockSpec> blocks) {
        BlockSpec composite = block(SensorMaterialProfile.COMPOSITE_ID, 0);
        BlockSpec bridgeGlass = block(SensorMaterialProfile.GLASS_ID, 1);
        fill(blocks, -7, 7, 6, 8, -4, 4, composite);
        fill(blocks, 1, 10, 9, 11, -3, 3, composite);
        fill(blocks, 11, 11, 9, 10, -3, 3, bridgeGlass);
        fill(blocks, -18, -14, 6, 6, -3, 3, composite);
    }

    private static void buildMachinery(Map<BlockKey, BlockSpec> blocks) {
        BlockSpec warmMetal = block(SensorMaterialProfile.METAL_ID, 6);
        BlockSpec hotExhaust = block(SensorMaterialProfile.METAL_ID, 15);
        fill(blocks, -11, -8, 6, 10, -2, 2, warmMetal);
        fill(blocks, -10, -9, 11, 12, -1, 1, hotExhaust);
        fill(blocks, -20, -18, 2, 4, -4, 4, warmMetal);
    }

    private static void buildWeaponsAndMast(Map<BlockKey, BlockSpec> blocks) {
        BlockSpec metal = block(SensorMaterialProfile.METAL_ID, 0);
        BlockSpec warmElectronics = block(SensorMaterialProfile.METAL_ID, 3);
        fill(blocks, 13, 16, 6, 7, -2, 2, metal);
        fill(blocks, 17, 21, 7, 7, 0, 0, metal);
        fill(blocks, -21, -17, 6, 7, -2, 2, metal);
        fill(blocks, -24, -22, 7, 7, 0, 0, metal);
        fill(blocks, -1, 1, 9, 10, -1, 1, warmElectronics);
        fill(blocks, 0, 0, 11, 17, 0, 0, warmElectronics);
        fill(blocks, -3, 3, 15, 15, 0, 0, warmElectronics);
    }

    private static BlockSpec block(String materialId, int lightEmission) {
        return new BlockSpec(materialId, Math.max(0, Math.min(15, lightEmission)));
    }

    private static void fill(
            Map<BlockKey, BlockSpec> blocks,
            int minX,
            int maxX,
            int minY,
            int maxY,
            int minZ,
            int maxZ,
            BlockSpec spec
    ) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    put(blocks, x, y, z, spec);
                }
            }
        }
    }

    private static void put(
            Map<BlockKey, BlockSpec> blocks,
            int x,
            int y,
            int z,
            BlockSpec spec
    ) {
        blocks.put(new BlockKey(x, y, z), spec);
    }

    public record Model(
            BodyBounds bounds,
            List<ExposedGridFace> exposedFaces,
            int blockCount,
            SurfacePatchAudit.Result surfaceAudit
    ) {
        public Model {
            exposedFaces = List.copyOf(exposedFaces);
        }
    }

    private record BlockKey(int x, int y, int z) {
    }

    private record BlockSpec(String materialId, int lightEmission) {
    }

    private record Direction(int dx, int dy, int dz, SensorFace face) {
    }
}
