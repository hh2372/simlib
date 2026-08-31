package com.verr1.simlib.core.world;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import java.util.List;
import java.util.Objects;

public record RenderedLodWorldSnapshot(
        String worldId,
        long version,
        List<PhysicalCubeEntity> entities,
        List<LodTerrainCell> terrainCells,
        int terrainCellCount,
        List<LodPlayerMarker> players,
        int lodBlockCount,
        int glowingBoxCount,
        int physicalEntityCount,
        int volumetricThermalSourceCount,
        int playerCount
) {
    public RenderedLodWorldSnapshot {
        Objects.requireNonNull(worldId, "worldId");
        entities = List.copyOf(Objects.requireNonNull(entities, "entities"));
        terrainCells = List.copyOf(Objects.requireNonNull(terrainCells, "terrainCells"));
        players = List.copyOf(Objects.requireNonNull(players, "players"));
    }

    public static RenderedLodWorldSnapshot empty(String worldId) {
        return new RenderedLodWorldSnapshot(worldId, 0L, List.of(), List.of(), 0, List.of(), 0, 0, 0, 0, 0);
    }
}
