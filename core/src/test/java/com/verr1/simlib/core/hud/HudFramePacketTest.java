package com.verr1.simlib.core.hud;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HudFramePacketTest {
    @Test
    void roundTripPreservesEveryCommandFieldAndImagePixel() {
        byte[] radarRgba = rgba(4, 4, 11);
        byte[] irRgba = rgba(2, 2, 23);
        HudFrame original = new HudFrame(
                123_000_000L,
                7L,
                456_000_000L,
                "minecraft_overworld",
                "hud-search:uuid-a",
                "hud-ir:uuid-a",
                List.of(
                        new HudRectCommand("r1", HudLayer.BACKGROUND, 1.5, 2.5, 3.5, 4.5, 0xff102030),
                        new HudLineCommand("l1", HudLayer.RADAR_TARGET, 0.5, 1.5, 2.5, 3.5, 0xff112233, 2.25),
                        new HudTextCommand("t1", HudLayer.OVERLAY, 9.5, 8.5, "target A", 0xffffffff, 1.5),
                        new HudImageCommand("i1", HudLayer.RADAR_PPI, 10.0, 11.0, 12.0, 13.0, "radar-uuid-a", 0.75),
                        new HudBoxCommand("b1", HudLayer.WORLD_BOX, 20.0, 21.0, 22.0, 23.0, 0xff445566, "ship-1", 1.0, -2.0)
                ),
                List.of(
                        new HudImageData("radar-uuid-a", 4, 4, radarRgba),
                        new HudImageData("ir-uuid-a", 2, 2, irRgba)
                )
        );

        HudFrame decoded = HudFramePacket.decode(HudFramePacket.encode(original));

        assertEquals(original.timestampNanos(), decoded.timestampNanos());
        assertEquals(original.version(), decoded.version());
        assertEquals(original.captureNanos(), decoded.captureNanos());
        assertEquals(original.worldId(), decoded.worldId());
        assertEquals(original.radarId(), decoded.radarId());
        assertEquals(original.irSeekerId(), decoded.irSeekerId());
        assertEquals(original.commands().size(), decoded.commands().size());
        assertEquals(original.commands(), decoded.commands());
        assertEquals(original.images().size(), decoded.images().size());
        assertEquals(original.images().get(0).key(), decoded.images().get(0).key());
        assertArrayEquals(radarRgba, decoded.images().get(0).rgba());
        assertArrayEquals(irRgba, decoded.images().get(1).rgba());
    }

    @Test
    void nullIdsAndEmptyFrameSurviveRoundTrip() {
        HudFrame original = new HudFrame(
                1L, 2L, 3L, null, null, null, List.of(), List.of()
        );
        HudFrame decoded = HudFramePacket.decode(HudFramePacket.encode(original));
        assertNull(decoded.worldId());
        assertNull(decoded.radarId());
        assertNull(decoded.irSeekerId());
        assertTrue(decoded.commands().isEmpty());
        assertTrue(decoded.images().isEmpty());
    }

    @Test
    void unchangedImagesAreOmittedWhenCached() {
        byte[] rgba = rgba(2, 2, 7);
        HudFrame frame = new HudFrame(
                10L, 5L, 20L, "world", "radar", "ir",
                List.of(new HudImageCommand(
                        "img", HudLayer.RADAR_PPI, 0.0, 0.0, 4.0, 4.0, "ppi", 1.0
                )),
                List.of(new HudImageData("ppi", 2, 2, rgba))
        );
        Map<String, Integer> hashes = new HashMap<>();

        HudFrame first = HudFramePacket.decode(HudFramePacket.encode(frame, hashes));
        assertEquals(1, first.images().size());

        HudFrame second = HudFramePacket.decode(HudFramePacket.encode(frame, hashes));
        assertEquals(0, second.images().size());
        assertEquals(1, second.commands().size());
        assertTrue(hashes.containsKey("ppi"));

        byte[] changed = rgba(2, 2, 9);
        HudFrame changedFrame = new HudFrame(
                10L, 6L, 20L, "world", "radar", "ir",
                frame.commands(),
                List.of(new HudImageData("ppi", 2, 2, changed))
        );
        HudFrame third = HudFramePacket.decode(HudFramePacket.encode(changedFrame, hashes));
        assertEquals(1, third.images().size());
        assertArrayEquals(changed, third.images().get(0).rgba());
    }

    @Test
    void bufferKeepsOmittedImagesAcrossPackets() {
        byte[] rgba = rgba(2, 2, 5);
        HudFrameBuffer buffer = new HudFrameBuffer();
        HudFrame first = new HudFrame(
                1L, 1L, 1L, "w", "r", null,
                List.of(new HudImageCommand("i", HudLayer.RADAR_PPI, 0, 0, 2, 2, "ppi", 1.0)),
                List.of(new HudImageData("ppi", 2, 2, rgba))
        );
        HudFrame second = new HudFrame(
                2L, 2L, 2L, "w", "r", null, first.commands(), List.of()
        );
        buffer.push(first);
        buffer.push(second);

        assertEquals(1, buffer.cachedImages().size());
        assertArrayEquals(rgba, buffer.image("ppi").rgba());
        assertEquals(2L, buffer.current().version());
    }

    private static byte[] rgba(int width, int height, int seed) {
        byte[] values = new byte[width * height * 4];
        for (int index = 0; index < values.length; index++) {
            values[index] = (byte) ((index + seed) & 0xff);
        }
        return values;
    }
}
