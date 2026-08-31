package com.verr1.simlib.core.hud;

import java.util.Objects;

public record HudLineCommand(
        String id,
        HudLayer layer,
        double x1,
        double y1,
        double x2,
        double y2,
        int colorArgb,
        double lineWidth
) implements HudRenderCommand {
    public HudLineCommand {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(layer, "layer");
        lineWidth = Double.isFinite(lineWidth) ? Math.max(0.0, lineWidth) : 1.0;
    }
}
