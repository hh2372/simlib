package com.verr1.simlib.core.debug.guidance;

import java.util.Objects;

/**
 * Noise terrain plus man-made structures as one height model. Structure tops are
 * conservative for overhangs: a bridge deck reports its full elevation, so simplified
 * height-model consumers (vessel overlap assertions, launch LOS checks) treat the deck
 * as solid cover even though the baked world keeps the passage below it open.
 */
public final class StructuredHeightModel implements GuidanceHeightModel {
    private final GuidanceHeightModel base;
    private final GuidanceStructures structures;

    public StructuredHeightModel(GuidanceHeightModel base, GuidanceStructures structures) {
        this.base = Objects.requireNonNull(base, "base");
        this.structures = Objects.requireNonNull(structures, "structures");
    }

    public GuidanceHeightModel base() {
        return base;
    }

    public GuidanceStructures structures() {
        return structures;
    }

    @Override
    public double seaLevel() {
        return base.seaLevel();
    }

    @Override
    public double terrainHeight(double x, double z) {
        double ground = base.terrainHeight(x, z);
        double top = structures.structureTop(x, z);
        return Double.isNaN(top) ? ground : Math.max(ground, top);
    }

    @Override
    public boolean isLand(double x, double z) {
        return terrainHeight(x, z) >= seaLevel();
    }
}
