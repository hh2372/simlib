package com.verr1.simlib.core.world;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Bounded pose tracks used to predict entities to the sensor output timestamp. */
public final class EntityTrajectoryHistory {
    private static final int MAX_SAMPLES = 32;
    private static final long MAX_PREDICTION_NANOS = 250_000_000L;
    private static final double VELOCITY_EPSILON = 1.0e-12;
    private final Map<String, Track> tracks = new ConcurrentHashMap<>();

    public void record(PhysicalCubeEntity entity, long timestampNanos) {
        tracks.computeIfAbsent(entity.entityId(), ignored -> new Track())
                .record(timestampNanos, entity.transform());
    }

    public void remove(String entityId) {
        tracks.remove(entityId);
    }

    public void clear() {
        tracks.clear();
    }

    public BodyTransformSnapshot transformAt(String entityId, long timestampNanos) {
        Track track = entityId == null ? null : tracks.get(entityId);
        return track == null ? null : track.predict(timestampNanos);
    }

    public PhysicalCubeEntity predict(PhysicalCubeEntity entity, long timestampNanos) {
        Track track = tracks.get(entity.entityId());
        BodyTransformSnapshot predicted = track == null
                ? entity.transform()
                : track.predict(timestampNanos);
        if (predicted == entity.transform() || predicted.equals(entity.transform())) {
            return entity;
        }
        return new PhysicalCubeEntity(
                entity.entityId(), entity.type(), entity.bounds(), predicted,
                entity.texture(), entity.rawFaces(), entity.textureLods()
        );
    }

    private static final class Track {
        private final ArrayDeque<PoseSample> samples = new ArrayDeque<>(MAX_SAMPLES);

        synchronized void record(long timestampNanos, BodyTransformSnapshot transform) {
            PoseSample last = samples.peekLast();
            if (last != null && timestampNanos <= last.timestampNanos()) {
                if (timestampNanos == last.timestampNanos()) {
                    samples.removeLast();
                } else {
                    return;
                }
            }
            samples.addLast(new PoseSample(timestampNanos, transform));
            while (samples.size() > MAX_SAMPLES) {
                samples.removeFirst();
            }
        }

        synchronized BodyTransformSnapshot predict(long timestampNanos) {
            PoseSample latest = samples.peekLast();
            if (latest == null || timestampNanos <= latest.timestampNanos()) {
                return latest == null ? null : latest.transform();
            }
            long horizonNanos = Math.min(MAX_PREDICTION_NANOS, timestampNanos - latest.timestampNanos());
            double seconds = horizonNanos / 1_000_000_000.0;
            BodyTransformSnapshot transform = latest.transform();
            Vec3d velocity = inferredVelocity(transform);
            Vec3d position = new Vec3d(
                    transform.position().x() + velocity.x() * seconds,
                    transform.position().y() + velocity.y() * seconds,
                    transform.position().z() + velocity.z() * seconds
            );
            Matrix3d delta = angularVelocityMatrix(transform.angularVelocity(), seconds);
            Matrix3d rotation = multiply(delta, transform.rotationMatrix());
            return BodyTransformSnapshot.fromRotationMatrix(
                    position, rotation, velocity, transform.angularVelocity()
            );
        }

        private Vec3d inferredVelocity(BodyTransformSnapshot latest) {
            Vec3d explicit = latest.linearVelocity();
            if (lengthSquared(explicit) > VELOCITY_EPSILON || samples.size() < 2) {
                return explicit;
            }
            PoseSample newest = samples.peekLast();
            Iterator<PoseSample> descending = samples.descendingIterator();
            descending.next();
            PoseSample previous = descending.hasNext() ? descending.next() : null;
            if (previous == null || newest.timestampNanos() <= previous.timestampNanos()) {
                return explicit;
            }
            double seconds = (newest.timestampNanos() - previous.timestampNanos()) / 1_000_000_000.0;
            return new Vec3d(
                    (newest.transform().position().x() - previous.transform().position().x()) / seconds,
                    (newest.transform().position().y() - previous.transform().position().y()) / seconds,
                    (newest.transform().position().z() - previous.transform().position().z()) / seconds
            );
        }
    }

    private static Matrix3d angularVelocityMatrix(Vec3d angularVelocity, double seconds) {
        double speed = Math.sqrt(lengthSquared(angularVelocity));
        if (speed <= VELOCITY_EPSILON || seconds <= 0.0) {
            return Matrix3d.IDENTITY;
        }
        double x = angularVelocity.x() / speed;
        double y = angularVelocity.y() / speed;
        double z = angularVelocity.z() / speed;
        double angle = speed * seconds;
        double c = Math.cos(angle);
        double s = Math.sin(angle);
        double t = 1.0 - c;
        return new Matrix3d(
                t * x * x + c, t * x * y - s * z, t * x * z + s * y,
                t * x * y + s * z, t * y * y + c, t * y * z - s * x,
                t * x * z - s * y, t * y * z + s * x, t * z * z + c
        );
    }

    private static Matrix3d multiply(Matrix3d left, Matrix3d right) {
        return new Matrix3d(
                left.m00() * right.m00() + left.m01() * right.m10() + left.m02() * right.m20(),
                left.m00() * right.m01() + left.m01() * right.m11() + left.m02() * right.m21(),
                left.m00() * right.m02() + left.m01() * right.m12() + left.m02() * right.m22(),
                left.m10() * right.m00() + left.m11() * right.m10() + left.m12() * right.m20(),
                left.m10() * right.m01() + left.m11() * right.m11() + left.m12() * right.m21(),
                left.m10() * right.m02() + left.m11() * right.m12() + left.m12() * right.m22(),
                left.m20() * right.m00() + left.m21() * right.m10() + left.m22() * right.m20(),
                left.m20() * right.m01() + left.m21() * right.m11() + left.m22() * right.m21(),
                left.m20() * right.m02() + left.m21() * right.m12() + left.m22() * right.m22()
        );
    }

    private static double lengthSquared(Vec3d value) {
        return value.x() * value.x() + value.y() * value.y() + value.z() * value.z();
    }

    private record PoseSample(long timestampNanos, BodyTransformSnapshot transform) {
    }
}
