package com.verr1.simlib.core.hud;

import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.RadarOperatingMode;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class HudPlayerFrameRegistryTest {
    @Test
    void perPlayerProvidersDoNotInterfere() {
        HudPlayerFrameRegistry registry = new HudPlayerFrameRegistry();
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();

        HudFrameProvider providerA = registry.providerFor(playerA, "minecraft_overworld");
        HudFrameProvider providerB = registry.providerFor(playerB, "minecraft_the_nether");
        long now = 1_000_000_000L;
        providerA.capture(radar("hud-search:" + playerA), null, List.of(), now);
        providerB.capture(radar("hud-search:" + playerB), null, List.of(), now);

        HudFrame frameA = providerA.frame(
                null,
                new HudFrameFactory.HudLayout(
                        new HudFrameFactory.HudRect(0, 0, 320, 240),
                        new HudFrameFactory.HudRect(340, 0, 320, 240)
                ),
                1.0
        );
        HudFrame frameB = providerB.frame(
                null,
                new HudFrameFactory.HudLayout(
                        new HudFrameFactory.HudRect(0, 0, 320, 240),
                        new HudFrameFactory.HudRect(340, 0, 320, 240)
                ),
                1.0
        );
        assertEquals("hud-search:" + playerA, frameA.radarId());
        assertEquals("hud-search:" + playerB, frameB.radarId());
        // Provider worldId only drives latency feedback, not the frame payload.
        assertEquals("hud-search:" + playerA, frameA.radarId());

        assertSame(providerA, registry.provider(playerA));
        assertSame(providerB, registry.provider(playerB));
        assertEquals(2, registry.size());

        assertSame(providerA, registry.remove(playerA));
        assertNull(registry.provider(playerA));
        assertEquals(1, registry.size());
        assertNotNull(registry.provider(playerB));
        assertEquals("hud-search:" + playerB, registry.provider(playerB).frame(
                null,
                new HudFrameFactory.HudLayout(
                        new HudFrameFactory.HudRect(0, 0, 320, 240),
                        new HudFrameFactory.HudRect(340, 0, 320, 240)
                ),
                1.0
        ).radarId());
    }

    private static SearchRadarFrame radar(String radarId) {
        return new SearchRadarFrame(
                radarId,
                GameplayRadarMode.TRACK_WHILE_SCAN,
                1_000_000_000L,
                true,
                0.0,
                0.0,
                List.of(),
                new RadarQueryResult(radarId, List.of(), 0, 0, 0, 0, 1L, 1L, 1L, 1L),
                List.of(),
                RadarOperatingMode.SRC
        );
    }
}
