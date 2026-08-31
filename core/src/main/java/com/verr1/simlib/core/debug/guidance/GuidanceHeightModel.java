package com.verr1.simlib.core.debug.guidance;

/**
 * Solid-terrain elevation source used by the guidance range: heightfield queries,
 * line-of-sight checks and vessel overlap assertions all read through this interface,
 * so the pure noise field and the noise+structures composite are interchangeable.
 */
public interface GuidanceHeightModel {
    double seaLevel();

    /** Solid terrain top elevation at (x, z); sea areas return the sea floor depth. */
    double terrainHeight(double x, double z);

    /** True when the solid surface at (x, z) rises above sea level. */
    boolean isLand(double x, double z);
}
