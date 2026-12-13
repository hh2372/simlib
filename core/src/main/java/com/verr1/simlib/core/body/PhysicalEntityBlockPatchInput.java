package com.verr1.simlib.core.body;

import com.verr1.simlib.core.sensor.SensorMaterialProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One batch of edits in the body's stable local block coordinates (shipyard or plot).
 * Bounds are half-open. Unmentioned blocks are preserved. Last edit at a position wins.
 */
public record PhysicalEntityBlockPatchInput(String entityId, BodyBounds localBounds,
                                            List<Edit> edits, int textureResolution) {
    public PhysicalEntityBlockPatchInput {
        if (entityId == null || entityId.isBlank()) throw new IllegalArgumentException("entityId");
        Objects.requireNonNull(localBounds);
        if (textureResolution < 1) throw new IllegalArgumentException("textureResolution");
        edits = List.copyOf(edits);
        var min = localBounds.min();
        var max = localBounds.max();
        for (Edit e : edits) {
            if (e.block != null && !(e.x >= min.x() && e.x < max.x()
                    && e.y >= min.y() && e.y < max.y() && e.z >= min.z() && e.z < max.z()))
                throw new IllegalArgumentException("block outside local bounds");
        }
    }

    /** Non-air block. Only solid blocks contribute faces. */
    public record Block(boolean solid, double temperatureKelvin, String materialId) {
        public Block {
            if (!Double.isFinite(temperatureKelvin) || temperatureKelvin < 0)
                throw new IllegalArgumentException("temperatureKelvin");
            if (materialId == null || materialId.isBlank()) materialId = SensorMaterialProfile.DEFAULT_ID;
        }
    }

    /** A null block explicitly clears the coordinate. */
    public record Edit(int x, int y, int z, Block block) {}

    /** Main-thread staging area. build() detaches the submitted values from this buffer. */
    public static final class Builder {
        private final BodyBounds bounds;
        private final List<Edit> edits = new ArrayList<>();
        private int removes;

        public Builder(BodyBounds bounds) { this.bounds = bounds; }
        public void set(int x, int y, int z, Block block) {
            edits.add(new Edit(x, y, z, block));
            if (block == null) removes++;
        }
        public int size() { return edits.size(); }
        public int removes() { return removes; }
        public PhysicalEntityBlockPatchInput build(String id, int resolution) {
            return new PhysicalEntityBlockPatchInput(id, bounds, edits, resolution);
        }
    }
}
