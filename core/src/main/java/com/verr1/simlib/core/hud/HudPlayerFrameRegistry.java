package com.verr1.simlib.core.hud;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Server-side per-player HUD state registry. Each online player owns one
 * {@link HudFrameProvider} keyed by UUID so sensor frames never leak between players;
 * removing a player drops its provider and lets the platform release the corresponding
 * gameplay controllers.
 */
public final class HudPlayerFrameRegistry {
    private final ConcurrentMap<UUID, HudFrameProvider> providers = new ConcurrentHashMap<>();

    public HudFrameProvider providerFor(UUID playerId, String worldId) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(worldId, "worldId");
        return providers.computeIfAbsent(playerId, id -> new HudFrameProvider(worldId));
    }

    public HudFrameProvider provider(UUID playerId) {
        return playerId == null ? null : providers.get(playerId);
    }

    public HudFrameProvider remove(UUID playerId) {
        return playerId == null ? null : providers.remove(playerId);
    }

    public Collection<HudFrameProvider> providers() {
        return List.copyOf(providers.values());
    }

    public int size() {
        return providers.size();
    }

    public void clear() {
        providers.clear();
    }
}
