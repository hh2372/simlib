package com.verr1.simlib.core.hud;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * Pure screen projection of world bounding boxes. It uses the same right-handed camera basis
 * as the rest of SimLib: right = up x forward, vertical = forward x right. A box with any
 * corner behind the near plane is reported invisible instead of producing a mirrored rect.
 */
public final class WorldBoxProjector {
    private static final double NEAR_PLANE = 0.1;

    private WorldBoxProjector() {
    }

    public static ScreenBox project(WorldBox box, CameraView camera) {
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(camera, "camera");
        if (camera.viewportWidth() <= 0 || camera.viewportHeight() <= 0
                || !(camera.verticalFovRadians() > 0.0)
                || camera.verticalFovRadians() >= Math.PI) {
            return ScreenBox.INVISIBLE;
        }
        Vec3d forward = normalize(camera.forward(), new Vec3d(0.0, 0.0, 1.0));
        Vec3d up = normalize(camera.up(), new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = normalize(cross(up, forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d vertical = normalize(cross(forward, right), up);
        double tanHalf = Math.tan(camera.verticalFovRadians() * 0.5);
        double aspect = camera.viewportWidth() / (double) camera.viewportHeight();
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        boolean anyVisible = false;

        for (int xi = 0; xi < 2; xi++) {
            for (int yi = 0; yi < 2; yi++) {
                for (int zi = 0; zi < 2; zi++) {
                    double x = box.center().x() + (xi == 0 ? -box.halfExtents().x() : box.halfExtents().x());
                    double y = box.center().y() + (yi == 0 ? -box.halfExtents().y() : box.halfExtents().y());
                    double z = box.center().z() + (zi == 0 ? -box.halfExtents().z() : box.halfExtents().z());
                    Vec3d offset = new Vec3d(
                            x - camera.origin().x(),
                            y - camera.origin().y(),
                            z - camera.origin().z()
                    );
                    double depth = dot(offset, forward);
                    if (depth <= NEAR_PLANE) {
                        continue;
                    }
                    double side = dot(offset, right);
                    double height = dot(offset, vertical);
                    double ndcX = side / (depth * tanHalf * aspect);
                    double ndcY = height / (depth * tanHalf);
                    double screenX = (ndcX * 0.5 + 0.5) * camera.viewportWidth();
                    double screenY = (0.5 - ndcY * 0.5) * camera.viewportHeight();
                    minX = Math.min(minX, screenX);
                    minY = Math.min(minY, screenY);
                    maxX = Math.max(maxX, screenX);
                    maxY = Math.max(maxY, screenY);
                    anyVisible = true;
                }
            }
        }
        if (!anyVisible || !Double.isFinite(minX) || !Double.isFinite(minY)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY)) {
            return ScreenBox.INVISIBLE;
        }
        return new ScreenBox(
                minX,
                minY,
                Math.max(0.0, maxX - minX),
                Math.max(0.0, maxY - minY),
                true
        );
    }

    private static Vec3d normalize(Vec3d value, Vec3d fallback) {
        double length = length(value);
        return length > 1.0e-9
                ? new Vec3d(value.x() / length, value.y() / length, value.z() / length)
                : fallback;
    }

    private static Vec3d cross(Vec3d left, Vec3d right) {
        return new Vec3d(
                left.y() * right.z() - left.z() * right.y(),
                left.z() * right.x() - left.x() * right.z(),
                left.x() * right.y() - left.y() * right.x()
        );
    }

    private static double dot(Vec3d left, Vec3d right) {
        return left.x() * right.x() + left.y() * right.y() + left.z() * right.z();
    }

    private static double length(Vec3d value) {
        return Math.sqrt(dot(value, value));
    }

    public record WorldBox(
            Vec3d center,
            Vec3d halfExtents,
            String label,
            int colorArgb
    ) {
        public WorldBox {
            Objects.requireNonNull(center, "center");
            Objects.requireNonNull(halfExtents, "halfExtents");
            label = label == null ? "" : label;
        }
    }

    public record CameraView(
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            double verticalFovRadians,
            int viewportWidth,
            int viewportHeight
    ) {
        public CameraView {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(forward, "forward");
            Objects.requireNonNull(up, "up");
        }
    }

    public record ScreenBox(
            double x,
            double y,
            double width,
            double height,
            boolean visible
    ) {
        public static final ScreenBox INVISIBLE = new ScreenBox(0.0, 0.0, 0.0, 0.0, false);

        public ScreenBox {
            x = finiteOrZero(x);
            y = finiteOrZero(y);
            width = finiteOrZero(width);
            height = finiteOrZero(height);
        }

        private static double finiteOrZero(double value) {
            return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
        }
    }
}
