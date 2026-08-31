package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SurfacePatchAudit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Block-built vessel blueprints imported through the same exposed-face chain as the VS
 * ship adapter ({@code PhysicalEntitySurfacePatchInput}): hull/structure blocks carry
 * materials, hot parts (engine room, exhaust, electronics) carry light-emission levels
 * mapped to kelvin, and radar/IR signatures emerge from the real face geometry instead of
 * a uniform box approximation. Three archetypes: SHIP, AIRCRAFT, TANK.
 */
public final class VesselBlueprint {
    private static final List<Direction> DIRECTIONS = List.of(
            new Direction(1, 0, 0, SensorFace.EAST),
            new Direction(-1, 0, 0, SensorFace.WEST),
            new Direction(0, 1, 0, SensorFace.UP),
            new Direction(0, -1, 0, SensorFace.DOWN),
            new Direction(0, 0, 1, SensorFace.SOUTH),
            new Direction(0, 0, -1, SensorFace.NORTH)
    );

    /** Ambient hull, warm machinery, hot exhaust, warm electronics. */
    private static final int LIGHT_AMBIENT = 0;
    private static final int LIGHT_WARM = 6;
    private static final int LIGHT_HOT = 15;
    private static final int LIGHT_ELECTRONICS = 3;

    private VesselBlueprint() {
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

    public static Model forArchetype(VesselArchetype archetype) {
        return switch (archetype == null ? VesselArchetype.SHIP : archetype) {
            case SHIP -> ship();
            case AIRCRAFT -> aircraft();
            case TANK -> tank();
        };
    }

    // ---------------------------------------------------------------- SHIP

    /** ~90 m hull (z), 24 m beam, keel y=-4, superstructure up to y=4. */
    public static Model ship() {
        Map<BlockKey, BlockSpec> blocks = new LinkedHashMap<>();
        BlockSpec hull = block(SensorMaterialProfile.METAL_ID, LIGHT_AMBIENT);
        BlockSpec deck = block(SensorMaterialProfile.COMPOSITE_ID, LIGHT_WARM);
        BlockSpec composite = block(SensorMaterialProfile.COMPOSITE_ID, LIGHT_WARM);
        BlockSpec glass = block(SensorMaterialProfile.GLASS_ID, LIGHT_WARM);
        BlockSpec warmMetal = block(SensorMaterialProfile.METAL_ID, LIGHT_WARM);
        BlockSpec hotExhaust = block(SensorMaterialProfile.METAL_ID, LIGHT_HOT);
        BlockSpec electronics = block(SensorMaterialProfile.METAL_ID, LIGHT_ELECTRONICS);

        // Hull: tapered bow (+z) and stern (-z), keel y=-4, main deck y=0.
        for (int z = -45; z <= 45; z++) {
            double bowTaper = z > 30 ? (46.0 - z) / 16.0 : 1.0;
            double sternTaper = z < -38 ? (z + 46.0) / 8.0 : 1.0;
            double taper = Math.max(0.08, Math.min(bowTaper, sternTaper));
            int widest = Math.max(1, (int) Math.floor(12.0 * taper));
            for (int y = -4; y <= 0; y++) {
                int inset = switch (y) {
                    case -4 -> 3;
                    case -3 -> 2;
                    case -2 -> 1;
                    default -> 0;
                };
                int halfWidth = Math.max(0, widest - inset);
                for (int x = -halfWidth; x <= halfWidth; x++) {
                    put(blocks, x, y, z, y == 0 ? deck : hull);
                }
            }
        }
        // Superstructure amidships + glass bridge.
        fill(blocks, -6, 6, 1, 3, -10, 6, composite);
        fill(blocks, -5, 5, 3, 4, 6, 6, glass);
        // Engine room (warm) and funnel with hot exhaust (wide enough to resolve afar).
        fill(blocks, -3, 3, -3, -1, -20, -12, warmMetal);
        fill(blocks, -2, 2, 1, 3, -16, -12, warmMetal);
        fill(blocks, -2, 2, 4, 5, -16, -12, hotExhaust);
        // Stern exhaust outlets: the hot faces an astern aspect actually sees.
        fill(blocks, -2, 2, -3, 1, -45, -44, hotExhaust);
        // Mast with warm electronics.
        fill(blocks, -1, 1, 4, 6, 0, 2, electronics);
        fill(blocks, 0, 0, 7, 9, 1, 1, electronics);
        // Fore deck weapon block.
        fill(blocks, -2, 2, 1, 2, 20, 26, hull);
        return finish(blocks);
    }

    // ---------------------------------------------------------------- AIRCRAFT

    /** ~18 m fuselage (z), 18 m span (x), hot engine nozzles at the rear. */
    public static Model aircraft() {
        Map<BlockKey, BlockSpec> blocks = new LinkedHashMap<>();
        BlockSpec metal = block(SensorMaterialProfile.METAL_ID, LIGHT_WARM);
        BlockSpec glass = block(SensorMaterialProfile.GLASS_ID, LIGHT_WARM);
        BlockSpec warm = block(SensorMaterialProfile.METAL_ID, LIGHT_WARM);
        BlockSpec hot = block(SensorMaterialProfile.METAL_ID, LIGHT_HOT);

        // Fuselage tube with nose taper.
        for (int z = -9; z <= 9; z++) {
            int radius = z > 6 ? 0 : (z > 4 ? 1 : 1);
            for (int x = -radius; x <= radius; x++) {
                for (int y = -1; y <= 1; y++) {
                    if (Math.abs(x) + Math.abs(y) <= radius + 1) {
                        put(blocks, x, y, z, metal);
                    }
                }
            }
        }
        // Canopy.
        fill(blocks, 0, 0, 2, 2, 3, 5, glass);
        // Main wings (thin, full span).
        for (int x = -9; x <= 9; x++) {
            for (int z = -2; z <= 2; z++) {
                if (Math.abs(x) <= 2 || z >= -1) {
                    put(blocks, x, 0, z, metal);
                }
            }
        }
        // Horizontal + vertical tail.
        fill(blocks, -4, 4, 0, 0, -9, -7, metal);
        fill(blocks, 0, 0, 1, 3, -9, -7, metal);
        // Engine nozzles (hot) and intakes (warm).
        fill(blocks, -1, 1, -1, 0, -10, -10, hot);
        fill(blocks, -1, 1, -1, 0, -9, -9, warm);
        return finish(blocks);
    }

    // ---------------------------------------------------------------- TANK

    /** ~10 m hull (z), 7 m width, turret + gun, warm engine deck at the rear. */
    public static Model tank() {
        Map<BlockKey, BlockSpec> blocks = new LinkedHashMap<>();
        BlockSpec metal = block(SensorMaterialProfile.METAL_ID, LIGHT_AMBIENT);
        BlockSpec composite = block(SensorMaterialProfile.COMPOSITE_ID, LIGHT_AMBIENT);
        BlockSpec warm = block(SensorMaterialProfile.METAL_ID, LIGHT_WARM);
        BlockSpec electronics = block(SensorMaterialProfile.METAL_ID, LIGHT_ELECTRONICS);
        BlockSpec hot = block(SensorMaterialProfile.METAL_ID, LIGHT_HOT);
        for (int z = -5; z <= 5; z++) {
            int topY = z > 3 ? -1 : 0;
            for (int x = -3; x <= 3; x++) {
                for (int y = -2; y <= topY; y++) {
                    put(blocks, x, y, z, y == topY ? warm : metal);
                }
            }
        }
        // Tracks on both flanks.
        fill(blocks, -4, -4, -2, -1, -5, 5, composite);
        fill(blocks, 4, 4, -2, -1, -5, 5, composite);
        // Turret + gun barrel.
        fill(blocks, -2, 2, 1, 2, -1, 2, metal);
        fill(blocks, 0, 0, 1, 1, 3, 7, metal);
        // Engine deck (warm), a small electronics box, and hot rear exhaust outlets
        // (the faces a pursuing seeker sees).
        fill(blocks, -2, 2, 0, 0, -5, -3, warm);
        fill(blocks, 1, 1, 2, 2, 0, 0, electronics);
        fill(blocks, -2, 2, -1, 0, -5, -5, hot);
        return finish(blocks);
    }

    // ---------------------------------------------------------------- shared

    private static Model finish(Map<BlockKey, BlockSpec> blocks) {
        int minX = blocks.keySet().stream().mapToInt(BlockKey::x).min().orElse(0);
        int minY = blocks.keySet().stream().mapToInt(BlockKey::y).min().orElse(0);
        int minZ = blocks.keySet().stream().mapToInt(BlockKey::z).min().orElse(0);
        int maxX = blocks.keySet().stream().mapToInt(BlockKey::x).max().orElse(0) + 1;
        int maxY = blocks.keySet().stream().mapToInt(BlockKey::y).max().orElse(0) + 1;
        int maxZ = blocks.keySet().stream().mapToInt(BlockKey::z).max().orElse(0) + 1;
        BodyBounds bounds = new BodyBounds(
                new Vec3d(minX, minY, minZ), new Vec3d(maxX, maxY, maxZ)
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

    private static BlockSpec block(String materialId, int lightEmission) {
        return new BlockSpec(materialId, Math.max(0, Math.min(15, lightEmission)));
    }

    private static void fill(
            Map<BlockKey, BlockSpec> blocks,
            int minX, int maxX, int minY, int maxY, int minZ, int maxZ,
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

    private static void put(Map<BlockKey, BlockSpec> blocks, int x, int y, int z, BlockSpec spec) {
        blocks.put(new BlockKey(x, y, z), spec);
    }

    private record BlockKey(int x, int y, int z) {
    }

    private record BlockSpec(String materialId, int lightEmission) {
    }

    private record Direction(int dx, int dy, int dz, SensorFace face) {
    }
}
