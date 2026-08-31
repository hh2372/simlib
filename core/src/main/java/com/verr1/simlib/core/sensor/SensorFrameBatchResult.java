package com.verr1.simlib.core.sensor;


import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.radar.RadarQueryResult;
import java.util.List;
import java.util.Objects;

/** Radar and infrared outputs generated from the exact same immutable geometry snapshot. */
public record SensorFrameBatchResult(
        List<RadarQueryResult> radarResults,
        List<IrSeekerFrameResult> infraredResults,
        SensorFrameTiming timing
) {
    public SensorFrameBatchResult {
        radarResults = List.copyOf(Objects.requireNonNull(radarResults, "radarResults"));
        infraredResults = List.copyOf(Objects.requireNonNull(infraredResults, "infraredResults"));
        Objects.requireNonNull(timing, "timing");
    }
}
