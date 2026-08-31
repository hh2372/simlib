package com.verr1.simlib.core.hud;

import java.util.Objects;

/**
 * Client-only fake clutter raster. It samples the compact height field the same way the
 * server PPI maps azimuth/range to pixels, so the local background stays aligned with the
 * authoritative radar image. No radar physics or clutter power model runs here.
 */
public final class FakeClutterRasterizer {
    private FakeClutterRasterizer() {
    }

    public static HudImageData rasterize(
            TerrainHeightmapStore store,
            String worldId,
            double originX,
            double originY,
            double originZ,
            double forwardAzimuthRadians,
            double halfAngleRadians,
            double maxRange,
            int width,
            int height
    ) {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(worldId, "worldId");
        if (width <= 0 || height <= 0 || !(maxRange > 0.0)) {
            throw new IllegalArgumentException("raster dimensions and range must be positive");
        }
        byte[] rgba = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            double rangeFraction = 1.0 - (y + 0.5) / (double) height;
            double range = maxRange * rangeFraction;
            for (int x = 0; x < width; x++) {
                double azimuth = forwardAzimuthRadians
                        + (-halfAngleRadians + (x + 0.5) / (double) width * 2.0 * halfAngleRadians);
                double worldX = originX + Math.sin(azimuth) * range;
                double worldZ = originZ + Math.cos(azimuth) * range;
                short terrainHeight = store.heightAt(worldId, worldX, worldZ);
                if (terrainHeight == TerrainHeightmapChunk.NO_TERRAIN || range <= 0.0) {
                    continue;
                }
                boolean water = store.waterAt(worldId, worldX, worldZ);
                double heightDelta = (terrainHeight - originY) / 128.0;
                double distanceFade = 1.0 - range / maxRange;
                double strength = 0.16 + 0.34 * distanceFade
                        * (0.6 + clamp(heightDelta, -0.4, 0.6));
                if (water) {
                    strength *= 0.45;
                }
                strength = clamp(strength, 0.0, 1.0);
                int alpha = (int) Math.round(strength * 255.0);
                if (alpha <= 0) {
                    continue;
                }
                int offset = (y * width + x) * 4;
                rgba[offset] = (byte) Math.round(14 + 70 * strength);
                rgba[offset + 1] = (byte) Math.round(26 + 150 * strength);
                rgba[offset + 2] = (byte) Math.round(18 + 66 * strength);
                rgba[offset + 3] = (byte) alpha;
            }
        }
        return new HudImageData("fake-clutter", width, height, rgba);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
