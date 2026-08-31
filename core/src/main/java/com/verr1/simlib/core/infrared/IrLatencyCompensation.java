package com.verr1.simlib.core.infrared;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.world.EntityTrajectoryHistory;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;

/** Target prediction context for one IR query. */
public record IrLatencyCompensation(
        EntityTrajectoryHistory trajectories,
        long captureNanos,
        long predictedLatencyNanos
) {
    public static IrLatencyCompensation none() {
        return new IrLatencyCompensation(null, 0L, 0L);
    }

    public PhysicalCubeEntity predict(PhysicalCubeEntity entity) {
        if (trajectories == null || predictedLatencyNanos <= 0L) {
            return entity;
        }
        return trajectories.predict(entity, captureNanos + predictedLatencyNanos);
    }

    public IrSeekerFrameQuery predict(IrSeekerFrameQuery query) {
        if (trajectories == null || predictedLatencyNanos <= 0L || query.sourceEntityId() == null) {
            return query;
        }
        BodyTransformSnapshot captured = trajectories.transformAt(query.sourceEntityId(), captureNanos);
        BodyTransformSnapshot predicted = trajectories.transformAt(
                query.sourceEntityId(), captureNanos + predictedLatencyNanos
        );
        if (captured == null || predicted == null) {
            return query;
        }
        Matrix3d captureRotation = captured.rotationMatrix();
        Matrix3d predictedRotation = predicted.rotationMatrix();
        Vec3d offset = subtract(query.origin(), captured.position());
        Vec3d localOffset = transposeTransform(captureRotation, offset);
        Vec3d predictedOrigin = add(predicted.position(), predictedRotation.transform(localOffset));
        Vec3d predictedForward = predictedRotation.transform(
                transposeTransform(captureRotation, query.forward())
        );
        Vec3d predictedUp = predictedRotation.transform(
                transposeTransform(captureRotation, query.up())
        );
        return new IrSeekerFrameQuery(
                query.seekerId(), predictedOrigin, predictedForward, predictedUp,
                query.halfAngleRadians(), query.maxRange(), query.width(), query.height(),
                query.maxTargets(), query.maxSamplesPerTarget(), query.maxOcclusionRays(),
                query.sourceEntityId(), query.opaqueThreshold(),
                query.sensorProfile(), query.noiseEpoch()
        );
    }

    private static Vec3d transposeTransform(Matrix3d matrix, Vec3d value) {
        return new Vec3d(
                matrix.m00() * value.x() + matrix.m10() * value.y() + matrix.m20() * value.z(),
                matrix.m01() * value.x() + matrix.m11() * value.y() + matrix.m21() * value.z(),
                matrix.m02() * value.x() + matrix.m12() * value.y() + matrix.m22() * value.z()
        );
    }

    private static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }
}
