package com.verr1.simlib.core.hud;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Blends numeric command fields between the previous and current captured frame. */
public final class HudFrameInterpolator {
    private HudFrameInterpolator() {
    }

    public static HudFrame interpolate(HudFrame previous, HudFrame current, double alpha) {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(current, "current");
        double t = Double.isFinite(alpha) ? Math.max(0.0, Math.min(1.0, alpha)) : 1.0;
        Map<String, HudRenderCommand> previousByKey = new HashMap<>();
        for (HudRenderCommand command : previous.commands()) {
            previousByKey.put(key(command), command);
        }
        HudFrameBuilder builder = new HudFrameBuilder(
                current.timestampNanos(), current.version(), current.captureNanos()
        );
        builder.withWorldId(current.worldId());
        builder.withRadarId(current.radarId());
        builder.withIrSeekerId(current.irSeekerId());
        for (HudRenderCommand command : current.commands()) {
            HudRenderCommand previousCommand = previousByKey.get(key(command));
            builder.add(previousCommand == null
                    ? command
                    : blend(command, previousCommand, t));
        }
        for (HudImageData image : current.images()) {
            builder.withImage(image);
        }
        return builder.build();
    }

    private static String key(HudRenderCommand command) {
        return command.layer().name() + '\0' + command.id();
    }

    private static HudRenderCommand blend(
            HudRenderCommand current,
            HudRenderCommand previous,
            double t
    ) {
        if (current instanceof HudRectCommand rect && previous instanceof HudRectCommand prevRect) {
            return new HudRectCommand(
                    rect.id(), rect.layer(),
                    lerp(prevRect.x(), rect.x(), t),
                    lerp(prevRect.y(), rect.y(), t),
                    lerp(prevRect.width(), rect.width(), t),
                    lerp(prevRect.height(), rect.height(), t),
                    rect.colorArgb()
            );
        }
        if (current instanceof HudBoxCommand box && previous instanceof HudBoxCommand prevBox) {
            return new HudBoxCommand(
                    box.id(), box.layer(),
                    lerp(prevBox.x(), box.x(), t),
                    lerp(prevBox.y(), box.y(), t),
                    lerp(prevBox.width(), box.width(), t),
                    lerp(prevBox.height(), box.height(), t),
                    box.colorArgb(),
                    box.label(),
                    box.labelOffsetX(),
                    box.labelOffsetY()
            );
        }
        if (current instanceof HudLineCommand line && previous instanceof HudLineCommand prevLine) {
            return new HudLineCommand(
                    line.id(), line.layer(),
                    lerp(prevLine.x1(), line.x1(), t),
                    lerp(prevLine.y1(), line.y1(), t),
                    lerp(prevLine.x2(), line.x2(), t),
                    lerp(prevLine.y2(), line.y2(), t),
                    line.colorArgb(),
                    line.lineWidth()
            );
        }
        return current;
    }

    private static double lerp(double from, double to, double t) {
        return from + (to - from) * t;
    }
}
