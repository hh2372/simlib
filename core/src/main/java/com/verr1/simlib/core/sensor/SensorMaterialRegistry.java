package com.verr1.simlib.core.sensor;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Per-world material registry. Mods may replace any preset without changing sensor code. */
public final class SensorMaterialRegistry {
    private final ConcurrentHashMap<String, SensorMaterialProfile> profiles = new ConcurrentHashMap<>();

    public SensorMaterialRegistry() {
        installBalancedPresets();
    }

    public SensorMaterialProfile put(SensorMaterialProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return profiles.put(profile.id(), profile);
    }

    public SensorMaterialProfile get(String id) {
        SensorMaterialProfile fallback = profiles.get(SensorMaterialProfile.DEFAULT_ID);
        if (id == null || id.isBlank()) {
            return fallback;
        }
        return profiles.getOrDefault(id, fallback);
    }

    public Map<String, SensorMaterialProfile> snapshot() {
        return Map.copyOf(profiles);
    }

    private void installBalancedPresets() {
        put(new SensorMaterialProfile("default", 0.50, 1.5, 0.05, 0.85, 0.90, 0.00, 288.0, 0.35));
        put(new SensorMaterialProfile("metal", 1.00, 4.0, 0.00, 0.25, 0.20, 0.00, 288.0, 0.15));
        put(new SensorMaterialProfile("rock", 0.55, 1.5, 0.00, 0.85, 0.90, 0.00, 286.0, 0.55));
        put(new SensorMaterialProfile("soil", 0.35, 1.0, 0.00, 0.92, 0.95, 0.00, 290.0, 0.60));
        put(new SensorMaterialProfile("vegetation", 0.18, 0.5, 0.55, 0.95, 0.97, 0.10, 285.0, 0.75));
        put(new SensorMaterialProfile("water", 0.75, 8.0, 0.10, 0.96, 0.98, 0.05, 285.0, 0.10));
        put(new SensorMaterialProfile("glass", 0.20, 6.0, 0.65, 0.85, 0.88, 0.55, 288.0, 0.20));
        put(new SensorMaterialProfile("composite", 0.45, 2.0, 0.05, 0.80, 0.85, 0.00, 288.0, 0.30));
    }
}
