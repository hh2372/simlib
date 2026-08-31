package com.verr1.simlib.core.hud;

import java.util.List;
import java.util.Objects;

/**
 * Immutable HUD frame captured from core sensor results. The render thread may consume it
 * without locks; version/timestamp drive interpolation and latency feedback.
 */
public record HudFrame(
        long timestampNanos,
        long version,
        long captureNanos,
        String worldId,
        String radarId,
        String irSeekerId,
        List<HudRenderCommand> commands,
        List<HudImageData> images
) {
    public HudFrame(
            long timestampNanos,
            long version,
            long captureNanos,
            List<HudRenderCommand> commands,
            List<HudImageData> images
    ) {
        this(timestampNanos, version, captureNanos, null, null, null, commands, images);
    }

    public HudFrame {
        commands = List.copyOf(Objects.requireNonNull(commands, "commands"));
        images = List.copyOf(Objects.requireNonNull(images, "images"));
    }
}
