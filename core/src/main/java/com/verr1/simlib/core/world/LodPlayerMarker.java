package com.verr1.simlib.core.world;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

public record LodPlayerMarker(
        String playerId,
        String name,
        Vec3d position,
        double headY,
        BodyBounds bounds
) {
    public LodPlayerMarker(String playerId, String name, Vec3d position, double headY) {
        this(playerId, name, position, headY, fallbackBounds(position, headY));
    }

    public LodPlayerMarker {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(bounds, "bounds");
        headY = Math.max(headY, position.y());
    }

    private static BodyBounds fallbackBounds(Vec3d position, double headY) {
        Objects.requireNonNull(position, "position");
        double maxY = Math.max(headY, position.y() + 1.8);
        return new BodyBounds(
                new Vec3d(position.x() - 0.3, position.y(), position.z() - 0.3),
                new Vec3d(position.x() + 0.3, maxY, position.z() + 0.3)
        );
    }
}
