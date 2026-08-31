package com.verr1.simlib.core.world;

import java.util.List;
import java.util.Objects;

public final class LodTerrainSnapshot {
    public static final int SECTION_SIZE = 16;
    public static final int SECTION_VOLUME = SECTION_SIZE * SECTION_SIZE * SECTION_SIZE;

    private LodTerrainSnapshot() {
    }

    public enum BlockMaterial {
        AIR,
        SOLID,
        LEAVES,
        FLUID,
        OTHER;

        public boolean isGroundSolid() {
            return this == SOLID;
        }

        public boolean isOccluding() {
            return this == SOLID || this == LEAVES;
        }
    }

    public record Section(
            int sectionY,
            byte[] materials
    ) {
        public Section {
            Objects.requireNonNull(materials, "materials");
            if (materials.length != SECTION_VOLUME) {
                throw new IllegalArgumentException("materials length must be " + SECTION_VOLUME);
            }
            materials = materials.clone();
        }

        @Override
        public byte[] materials() {
            return materials.clone();
        }

        BlockMaterial materialAt(int x, int y, int z) {
            int code = Byte.toUnsignedInt(materials[blockIndex(x, y, z)]);
            BlockMaterial[] values = BlockMaterial.values();
            return code < values.length ? values[code] : BlockMaterial.OTHER;
        }
    }

    public record Chunk(
            String worldId,
            int chunkX,
            int chunkZ,
            int minBuildHeight,
            int maxBuildHeightExclusive,
            List<Section> sections
    ) {
        public Chunk {
            Objects.requireNonNull(worldId, "worldId");
            if (maxBuildHeightExclusive <= minBuildHeight) {
                throw new IllegalArgumentException("maxBuildHeightExclusive must be greater than minBuildHeight");
            }
            sections = List.copyOf(Objects.requireNonNull(sections, "sections"));
        }
    }

    public record Cell(
            String worldId,
            int chunkX,
            int chunkZ,
            int localCellX,
            int cellY,
            int localCellZ,
            int minBuildHeight,
            int maxBuildHeightExclusive,
            List<Section> sections
    ) {
        public Cell {
            Objects.requireNonNull(worldId, "worldId");
            if (localCellX < 0 || localCellX >= 4 || localCellZ < 0 || localCellZ >= 4) {
                throw new IllegalArgumentException("local cell coordinates must be in [0,4)");
            }
            if (maxBuildHeightExclusive <= minBuildHeight) {
                throw new IllegalArgumentException("maxBuildHeightExclusive must be greater than minBuildHeight");
            }
            sections = List.copyOf(Objects.requireNonNull(sections, "sections"));
        }
    }

    public record Page(
            List<LodTerrainCell> cells,
            boolean truncated
    ) {
        public Page {
            cells = List.copyOf(Objects.requireNonNull(cells, "cells"));
        }
    }

    public record ChunkInfo(
            int chunkX,
            int chunkZ,
            long version,
            long changeVersion,
            int cellCount
    ) {
    }

    public record ChunkInfoPage(
            List<ChunkInfo> chunks,
            boolean truncated
    ) {
        public ChunkInfoPage {
            chunks = List.copyOf(Objects.requireNonNull(chunks, "chunks"));
        }
    }

    public static byte materialCode(BlockMaterial material) {
        return (byte) Objects.requireNonNull(material, "material").ordinal();
    }

    public static int blockIndex(int x, int y, int z) {
        return ((y & 15) * SECTION_SIZE + (z & 15)) * SECTION_SIZE + (x & 15);
    }
}
