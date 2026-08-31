package com.verr1.simlib.core.hud;

import java.util.Objects;

public record HudRectCommand(
        String id,
        HudLayer layer,
        double x,
        double y,
        double width,
        double height,
        int colorArgb
) implements HudRenderCommand {
    public HudRectCommand {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(layer, "layer");
        width = finiteNonNegative(width);
        height = finiteNonNegative(height);
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
}
