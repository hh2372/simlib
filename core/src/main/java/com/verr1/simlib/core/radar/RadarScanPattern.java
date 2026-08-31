package com.verr1.simlib.core.radar;

/** Scan geometry used by the search controller. */
public enum RadarScanPattern {
    /** Full configured search sector, line-by-line raster. */
    RASTER,
    /** Full search sector, same raster path. */
    WIDE_SECTOR,
    /** Sector narrowed by {@code sectorAzimuthHalfAngleRadians} when provided. */
    NARROW_SECTOR,
    /** Fixed azimuth center, elevation sweeps the configured span. */
    VERTICAL
}
