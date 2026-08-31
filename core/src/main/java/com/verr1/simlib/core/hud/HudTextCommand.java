package com.verr1.simlib.core.hud;

import java.util.Objects;

public record HudTextCommand(
        String id,
        HudLayer layer,
        double x,
        double y,
        String text,
        int colorArgb,
        double scale
) implements HudRenderCommand {
    public HudTextCommand {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(layer, "layer");
        text = Objects.requireNonNull(text, "text");
        scale = Double.isFinite(scale) && scale > 0.0 ? scale : 1.0;
    }
}
