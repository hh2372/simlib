package com.verr1.simlib.core.hud;

import java.util.Arrays;
import java.util.Objects;

/** One RGBA raster uploaded to the renderer texture cache. Pixels are byte RGBA. */
public record HudImageData(
        String key,
        int width,
        int height,
        byte[] rgba
) {
    public HudImageData {
        Objects.requireNonNull(key, "key");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("image dimensions must be positive");
        }
        Objects.requireNonNull(rgba, "rgba");
        if (rgba.length != width * height * 4) {
            throw new IllegalArgumentException(
                    "rgba length must be width*height*4, got " + rgba.length
            );
        }
        rgba = Arrays.copyOf(rgba, rgba.length);
    }

    @Override
    public byte[] rgba() {
        return Arrays.copyOf(rgba, rgba.length);
    }
}
