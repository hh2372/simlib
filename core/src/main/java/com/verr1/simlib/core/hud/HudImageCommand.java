package com.verr1.simlib.core.hud;

import java.util.Objects;

public record HudImageCommand(
        String id,
        HudLayer layer,
        double x,
        double y,
        double width,
        double height,
        String imageKey,
        double alpha
) implements HudRenderCommand {
    public HudImageCommand {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(layer, "layer");
        Objects.requireNonNull(imageKey, "imageKey");
        width = finiteNonNegative(width);
        height = finiteNonNegative(height);
        alpha = Double.isFinite(alpha) ? Math.max(0.0, Math.min(1.0, alpha)) : 1.0;
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
}
