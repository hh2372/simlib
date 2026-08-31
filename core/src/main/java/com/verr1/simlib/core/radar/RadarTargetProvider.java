package com.verr1.simlib.core.radar;

import java.util.Optional;

@FunctionalInterface
public interface RadarTargetProvider {
    Optional<RadarTargetState> target(String targetId);
}
