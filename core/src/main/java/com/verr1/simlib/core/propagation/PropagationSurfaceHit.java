package com.verr1.simlib.core.propagation;


import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** Optional detailed hit used by sensors that need a surface normal, such as radar reflection. */
public record PropagationSurfaceHit(
        PropagationHit hit,
        Vec3d surfaceNormal,
        SensorMaterialProfile material,
        double temperatureKelvin
) {
    public PropagationSurfaceHit(PropagationHit hit, Vec3d surfaceNormal) {
        this(hit, surfaceNormal, null, Double.NaN);
    }

    public PropagationSurfaceHit(
            PropagationHit hit,
            Vec3d surfaceNormal,
            SensorMaterialProfile material
    ) {
        this(hit, surfaceNormal, material, Double.NaN);
    }

    public PropagationSurfaceHit {
        Objects.requireNonNull(hit, "hit");
        if (!hit.blocked()) {
            surfaceNormal = null;
            material = null;
            temperatureKelvin = Double.NaN;
        } else if (!Double.isFinite(temperatureKelvin) || temperatureKelvin <= 0.0) {
            temperatureKelvin = Double.NaN;
        }
    }

    public static PropagationSurfaceHit miss(String rayId) {
        return new PropagationSurfaceHit(PropagationHit.miss(rayId), null, null, Double.NaN);
    }

    public boolean terrainComplete() { return hit.terrainComplete(); }

    public boolean blocked() {
        return hit.blocked();
    }
}
