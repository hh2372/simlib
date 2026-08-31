package com.verr1.simlib.core.hud;

import java.util.Objects;

/**
 * Screen-space box marker. The platform renderer projects a world bounding box and emits
 * this command; the box can carry a short label for target identification.
 */
public record HudBoxCommand(
        String id,
        HudLayer layer,
        double x,
        double y,
        double width,
        double height,
        int colorArgb,
        String label,
        double labelOffsetX,
        double labelOffsetY
) implements HudRenderCommand {
    public HudBoxCommand(
            String id,
            HudLayer layer,
            double x,
            double y,
            double width,
            double height,
            int colorArgb,
            String label
    ) {
        this(id, layer, x, y, width, height, colorArgb, label, 0.0, -4.0);
    }

    public HudBoxCommand {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(layer, "layer");
        width = Double.isFinite(width) ? Math.max(0.0, width) : 0.0;
        height = Double.isFinite(height) ? Math.max(0.0, height) : 0.0;
        label = label == null ? "" : label;
    }
}
