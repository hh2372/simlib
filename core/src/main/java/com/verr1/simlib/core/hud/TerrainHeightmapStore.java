package com.verr1.simlib.core.hud;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Thread-safe client cache for compact terrain height fields received from the server. */
public final class TerrainHeightmapStore {
    private final ConcurrentMap<String, TerrainHeightmapChunk> chunks = new ConcurrentHashMap<>();

    public void put(TerrainHeightmapChunk chunk) {
        Objects.requireNonNull(chunk, "chunk");
        if (chunk.isEmpty()) {
            chunks.remove(chunk.key());
        } else {
            chunks.put(chunk.key(), chunk);
        }
    }

    public void remove(String worldId, int chunkX, int chunkZ) {
        chunks.remove(worldId + ":" + chunkX + ":" + chunkZ);
    }

    public void clear(String worldId) {
        chunks.keySet().removeIf(key -> key.startsWith(worldId + ":"));
    }

    public short heightAt(String worldId, double worldX, double worldZ) {
        TerrainHeightmapChunk chunk = chunkAt(worldId, worldX, worldZ);
        if (chunk == null) {
            return TerrainHeightmapChunk.NO_TERRAIN;
        }
        int index = localCellIndex(chunk, worldX, worldZ);
        return chunk.heights()[index];
    }

    public boolean waterAt(String worldId, double worldX, double worldZ) {
        TerrainHeightmapChunk chunk = chunkAt(worldId, worldX, worldZ);
        if (chunk == null) {
            return false;
        }
        int index = localCellIndex(chunk, worldX, worldZ);
        return (chunk.flags()[index] & TerrainHeightmapChunk.FLAG_WATER) != 0;
    }

    public int size() {
        return chunks.size();
    }

    public List<TerrainHeightmapChunk> snapshot() {
        return List.copyOf(chunks.values());
    }

    private TerrainHeightmapChunk chunkAt(String worldId, double worldX, double worldZ) {
        int chunkX = Math.floorDiv((int) Math.floor(worldX), TerrainHeightmapChunk.CHUNK_EDGE);
        int chunkZ = Math.floorDiv((int) Math.floor(worldZ), TerrainHeightmapChunk.CHUNK_EDGE);
        return chunks.get(worldId + ":" + chunkX + ":" + chunkZ);
    }

    private static int localCellIndex(TerrainHeightmapChunk chunk, double worldX, double worldZ) {
        int localX = Math.floorMod((int) Math.floor(worldX), TerrainHeightmapChunk.CHUNK_EDGE)
                / chunk.cellSize();
        int localZ = Math.floorMod((int) Math.floor(worldZ), TerrainHeightmapChunk.CHUNK_EDGE)
                / chunk.cellSize();
        return chunk.cellIndex(localX, localZ);
    }
}
