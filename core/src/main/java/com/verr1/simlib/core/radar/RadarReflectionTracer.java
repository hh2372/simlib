package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationHit;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.sensor.RayBudget;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.math.Vec3d;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Bounded game-level radar multipath tracer.
 *
 * <p>The target backscatter is reflection order one. This tracer optionally follows the
 * specular return to one environment surface and then back to the monostatic receiver,
 * making the hard maximum reflection order two. It deliberately does not recurse.</p>
 */
public final class RadarReflectionTracer {
    public static final int MAX_REFLECTION_ORDER = 2;
    private static final double EPSILON = 1.0e-9;
    private static final double SURFACE_OFFSET = 1.0e-4;
    private static final double MIN_RECEIVER_ALIGNMENT = Math.cos(Math.toRadians(8.0));

    private RadarReflectionTracer() {
    }

    public static Result traceSecondOrder(
            RadarQuery query,
            GeometryPropagationService propagation,
            RayBudget budget,
            String targetEntityId,
            Vec3d targetPoint,
            Vec3d targetNormal,
            double directRange
    ) {
        if (budget.remaining() < 2 || directRange <= EPSILON) {
            return Result.NONE;
        }
        Vec3d incident = normalize(subtract(targetPoint, query.origin()));
        Vec3d normal = normalize(targetNormal);
        if (incident == null || normal == null || dot(incident, normal) >= -EPSILON) {
            return Result.NONE;
        }
        Vec3d reflected = normalize(reflect(incident, normal));
        if (reflected == null) {
            return Result.NONE;
        }

        Vec3d reflectionOrigin = add(targetPoint, scale(reflected, SURFACE_OFFSET));
        Vec3d reflectionTarget = add(reflectionOrigin, scale(reflected, query.maxRange()));
        if (!budget.tryAcquire()) {
            return Result.NONE;
        }
        PropagationSurfaceHit surface = propagation.traceFirstSurface(new PropagationRay(
                "radar-reflect-2:" + query.radarId() + ":" + targetEntityId,
                reflectionOrigin,
                reflectionTarget,
                filter(query, targetEntityId, null)
        ));
        if (!surface.blocked() || surface.surfaceNormal() == null || surface.hit().hitPosition() == null) {
            return Result.NONE;
        }

        Vec3d reflectorNormal = normalize(surface.surfaceNormal());
        Vec3d reflectedAgain = reflectorNormal == null ? null : normalize(reflect(reflected, reflectorNormal));
        Vec3d toReceiver = normalize(subtract(query.origin(), surface.hit().hitPosition()));
        if (reflectedAgain == null || toReceiver == null) {
            return Result.NONE;
        }
        double alignment = dot(reflectedAgain, toReceiver);
        if (alignment < MIN_RECEIVER_ALIGNMENT) {
            return Result.NONE;
        }

        if (!budget.tryAcquire()) {
            return Result.NONE;
        }
        Vec3d returnOrigin = add(surface.hit().hitPosition(), scale(toReceiver, SURFACE_OFFSET));
        boolean returnVisible = propagation.visible(new PropagationRay(
                "radar-return-2:" + query.radarId() + ":" + targetEntityId,
                returnOrigin,
                query.origin(),
                filter(query, targetEntityId, surface.hit())
        ));
        if (!returnVisible) {
            return Result.NONE;
        }

        double targetToReflector = distance(targetPoint, surface.hit().hitPosition());
        double reflectorToReceiver = distance(surface.hit().hitPosition(), query.origin());
        double totalPath = directRange + targetToReflector + reflectorToReceiver;
        double directPath = 2.0 * directRange;
        double pathRatio = Math.pow(directPath / Math.max(directPath, totalPath), 4.0);
        double incidence = Math.max(0.0, -dot(reflected, reflectorNormal));
        SensorMaterialProfile material = surface.material();
        double coefficient = material == null ? 0.0 : 0.45 * material.radarReflectivity();
        double alignmentExponent = material == null
                ? 4.0
                : Math.max(1.0, material.radarSpecularExponent());
        double multiplier = coefficient
                * incidence
                * Math.pow(Math.max(0.0, alignment), alignmentExponent)
                * pathRatio;
        if (!Double.isFinite(multiplier) || multiplier <= EPSILON) {
            return Result.NONE;
        }
        return new Result(
                multiplier,
                totalPath * 0.5,
                MAX_REFLECTION_ORDER,
                surface.hit().occluderType(),
                surface.hit().occluderId()
        );
    }

    private static PropagationFilter filter(
            RadarQuery query,
            String targetEntityId,
            PropagationHit reflector
    ) {
        LinkedHashSet<String> ignored = new LinkedHashSet<>(3);
        if (query.sourceEntityId() != null) {
            ignored.add(query.sourceEntityId());
        }
        if (targetEntityId != null) {
            ignored.add(targetEntityId);
        }
        if (reflector != null
                && reflector.occluderType() == OccluderType.PHYSICAL_ENTITY
                && reflector.occluderId() != null) {
            ignored.add(reflector.occluderId());
        }
        return new PropagationFilter(Set.copyOf(ignored), query.opaqueThreshold());
    }

    private static Vec3d reflect(Vec3d direction, Vec3d normal) {
        return subtract(direction, scale(normal, 2.0 * dot(direction, normal)));
    }

    private static Vec3d normalize(Vec3d value) {
        double lengthSquared = dot(value, value);
        if (!Double.isFinite(lengthSquared) || lengthSquared <= EPSILON * EPSILON) {
            return null;
        }
        return scale(value, 1.0 / Math.sqrt(lengthSquared));
    }

    private static double distance(Vec3d left, Vec3d right) {
        Vec3d delta = subtract(left, right);
        return Math.sqrt(dot(delta, delta));
    }

    private static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    private static Vec3d scale(Vec3d value, double factor) {
        return new Vec3d(value.x() * factor, value.y() * factor, value.z() * factor);
    }

    private static double dot(Vec3d left, Vec3d right) {
        return left.x() * right.x() + left.y() * right.y() + left.z() * right.z();
    }

    public record Result(
            double powerMultiplier,
            double equivalentRange,
            int reflectionOrder,
            OccluderType reflectorType,
            String reflectorId
    ) {
        private static final Result NONE = new Result(0.0, Double.NaN, 1, OccluderType.NONE, null);

        public boolean reflected() {
            return reflectionOrder >= MAX_REFLECTION_ORDER && powerMultiplier > 0.0;
        }
    }
}
