package com.verr1.simlib.core.hud;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Client-side store for the last two received {@link HudFrame}s. The platform renderer pushes
 * decoded network frames and draws {@link #frame(double)} interpolated by the current partial
 * tick. Images omitted by the server (unchanged pixels) stay available through
 * {@link #image(String)}.
 */
public final class HudFrameBuffer {
    private final Map<String, HudImageData> imageCache = new HashMap<>();
    private volatile HudFrame previous;
    private volatile HudFrame current;

    public synchronized void push(HudFrame frame) {
        Objects.requireNonNull(frame, "frame");
        for (HudImageData image : frame.images()) {
            imageCache.put(image.key(), image);
        }
        previous = current;
        current = frame;
    }

    /** Latest interpolated frame for the given partial tick, or {@code null} before the first push. */
    public HudFrame frame(double alpha) {
        HudFrame current = this.current;
        if (current == null) {
            return null;
        }
        HudFrame previous = this.previous;
        if (previous == null) {
            return current;
        }
        return HudFrameInterpolator.interpolate(previous, current, alpha);
    }

    public HudFrame current() {
        return current;
    }

    /** Image under the given key, kept across packets so unchanged images are not resent. */
    public synchronized HudImageData image(String key) {
        return key == null ? null : imageCache.get(key);
    }

    /** All images known to this buffer (including previously pushed, unchanged ones). */
    public synchronized Collection<HudImageData> cachedImages() {
        return List.copyOf(imageCache.values());
    }

    public synchronized void clear() {
        previous = null;
        current = null;
        imageCache.clear();
    }
}
