package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarTargetType;

/**
 * Archetype presets for guidance-range vessels. "Vessel" is the abstract name for any
 * physical entity target (aircraft, tank, ship); archetypes only differ by size,
 * signatures and typical cruise parameters.
 */
public enum VesselArchetype {
    AIRCRAFT(new Vec3d(-9.0, -3.0, -9.0), new Vec3d(9.0, 3.0, 9.0),
            120.0, 620.0, 18.0, 0.6, RadarTargetType.AIRCRAFT),
    TANK(new Vec3d(-3.5, -2.0, -5.0), new Vec3d(3.5, 2.0, 5.0),
            25.0, 350.0, 12.0, 0.4, RadarTargetType.GROUND),
    SHIP(new Vec3d(-12.0, -4.0, -45.0), new Vec3d(12.0, 4.0, 45.0),
            800.0, 340.0, 30.0, 0.8, RadarTargetType.SHIP);

    private final Vec3d boundsMin;
    private final Vec3d boundsMax;
    private final double radarCrossSection;
    private final double surfaceTemperatureKelvin;
    private final double irRadius;
    private final double threatLevel;
    private final RadarTargetType radarTargetType;

    VesselArchetype(
            Vec3d boundsMin,
            Vec3d boundsMax,
            double radarCrossSection,
            double surfaceTemperatureKelvin,
            double irRadius,
            double threatLevel,
            RadarTargetType radarTargetType
    ) {
        this.boundsMin = boundsMin;
        this.boundsMax = boundsMax;
        this.radarCrossSection = radarCrossSection;
        this.surfaceTemperatureKelvin = surfaceTemperatureKelvin;
        this.irRadius = irRadius;
        this.threatLevel = threatLevel;
        this.radarTargetType = radarTargetType;
    }

    public Vec3d boundsMin() {
        return boundsMin;
    }

    public Vec3d boundsMax() {
        return boundsMax;
    }

    public double radarCrossSection() {
        return radarCrossSection;
    }

    public double surfaceTemperatureKelvin() {
        return surfaceTemperatureKelvin;
    }

    public double irRadius() {
        return irRadius;
    }

    public double threatLevel() {
        return threatLevel;
    }

    public RadarTargetType radarTargetType() {
        return radarTargetType;
    }
}
