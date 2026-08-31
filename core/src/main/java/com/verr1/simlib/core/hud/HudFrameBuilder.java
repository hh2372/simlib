package com.verr1.simlib.core.hud;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Mutable builder producing one immutable {@link HudFrame}. */
public final class HudFrameBuilder {
    private final long timestampNanos;
    private final long version;
    private final long captureNanos;
    private String worldId;
    private String radarId;
    private String irSeekerId;
    private final List<HudRenderCommand> commands = new ArrayList<>();
    private final Map<String, HudImageData> images = new LinkedHashMap<>();

    public HudFrameBuilder(long timestampNanos, long version, long captureNanos) {
        this.timestampNanos = timestampNanos;
        this.version = version;
        this.captureNanos = captureNanos;
    }

    public static HudFrameBuilder empty(long timestampNanos, long version) {
        return new HudFrameBuilder(timestampNanos, version, timestampNanos);
    }

    public static HudFrameBuilder copyOf(HudFrame frame) {
        HudFrameBuilder builder = new HudFrameBuilder(
                frame.timestampNanos(), frame.version(), frame.captureNanos()
        );
        builder.withWorldId(frame.worldId());
        builder.withRadarId(frame.radarId());
        builder.withIrSeekerId(frame.irSeekerId());
        frame.commands().forEach(builder::add);
        frame.images().forEach(builder::withImage);
        return builder;
    }

    public HudFrameBuilder add(HudRenderCommand command) {
        commands.add(java.util.Objects.requireNonNull(command, "command"));
        return this;
    }

    public HudFrameBuilder withWorldId(String worldId) {
        this.worldId = worldId;
        return this;
    }

    public HudFrameBuilder withRadarId(String radarId) {
        this.radarId = radarId;
        return this;
    }

    public HudFrameBuilder withIrSeekerId(String irSeekerId) {
        this.irSeekerId = irSeekerId;
        return this;
    }

    public HudFrameBuilder withImage(HudImageData image) {
        images.put(image.key(), image);
        return this;
    }

    public HudFrame build() {
        return new HudFrame(
                timestampNanos,
                version,
                captureNanos,
                worldId,
                radarId,
                irSeekerId,
                List.copyOf(commands),
                List.copyOf(images.values())
        );
    }
}
