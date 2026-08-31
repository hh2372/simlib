package com.verr1.simlib.core.radar;

@FunctionalInterface
public interface RadarQueryExecutor {
    RadarQueryResult query(RadarQuery query);
}
