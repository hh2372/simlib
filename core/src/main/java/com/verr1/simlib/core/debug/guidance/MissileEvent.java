package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** One timestamped event in a guidance run, exported with the run data. */
public record MissileEvent(
        long timestampNanos,
        MissileEventType type,
        String detail,
        Vec3d position
) {
    public MissileEvent {
        Objects.requireNonNull(type, "type");
        detail = detail == null ? "" : detail;
    }
}
