package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Occlusion footprint of one marked RWR antenna block. A single ray to the block centre
 * cannot tell a fully shadowed antenna from one that barely peeks past a mast or a terrain
 * edge, so the block face area is sampled instead: each of the six faces contributes five
 * probes (four inset corners plus the face centre), thirty probes in total. The world traces
 * one line-of-sight ray per probe toward the emitter, drops the occluded probes, and treats
 * the antenna as reachable as soon as any probe stays visible. Probes are built in the
 * receiver frame, so the footprint follows the host hull exactly like the marked cell does.
 */
public final class RadarRwrFootprint {
    /** Probes per face: four inset corners plus the face centre. */
    public static final int PROBES_PER_FACE = 5;
    /** Six faces times {@link #PROBES_PER_FACE}. */
    public static final int TOTAL_PROBES = 6 * PROBES_PER_FACE;

    /** The marked cell is a one metre cube centred on the resolved receiver position. */
    private static final double HALF_BLOCK = 0.5;
    /** Keeps corner probes off edges shared with neighbour blocks to avoid borderline hits. */
    private static final double CORNER_INSET = 0.0625;

    private RadarRwrFootprint() {
    }

    /** Thirty world-space probes on the one-metre block centred at the receiver position. */
    public static List<Vec3d> samplePoints(RadarRwrReceiver receiver) {
        Objects.requireNonNull(receiver, "receiver");
        Vec3d forward = normalizeOr(receiver.forward(), new Vec3d(0.0, 0.0, 1.0));
        Vec3d up = normalizeOr(receiver.up(), new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = normalizeOr(cross(up, forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d orthogonalUp = normalizeOr(cross(forward, right), up);
        Vec3d[] axes = {right, orthogonalUp, forward};
        double corner = HALF_BLOCK - CORNER_INSET;
        List<Vec3d> points = new ArrayList<>(TOTAL_PROBES);
        for (int axis = 0; axis < axes.length; axis++) {
            Vec3d normal = axes[axis];
            Vec3d tangentA = axes[(axis + 1) % axes.length];
            Vec3d tangentB = axes[(axis + 2) % axes.length];
            for (double sign = -1.0; sign <= 1.0; sign += 2.0) {
                Vec3d faceCentre = add(
                        receiver.worldPosition(), scale(normal, sign * HALF_BLOCK)
                );
                points.add(faceCentre);
                for (double a = -1.0; a <= 1.0; a += 2.0) {
                    for (double b = -1.0; b <= 1.0; b += 2.0) {
                        points.add(add(faceCentre, add(
                                scale(tangentA, a * corner),
                                scale(tangentB, b * corner)
                        )));
                    }
                }
            }
        }
        return points;
    }

    private static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d scale(Vec3d value, double factor) {
        return new Vec3d(value.x() * factor, value.y() * factor, value.z() * factor);
    }

    private static Vec3d cross(Vec3d left, Vec3d right) {
        return new Vec3d(
                left.y() * right.z() - left.z() * right.y(),
                left.z() * right.x() - left.x() * right.z(),
                left.x() * right.y() - left.y() * right.x()
        );
    }

    private static Vec3d normalizeOr(Vec3d value, Vec3d fallback) {
        double length = Math.sqrt(
                value.x() * value.x() + value.y() * value.y() + value.z() * value.z()
        );
        if (!Double.isFinite(length) || length <= 1.0e-9) {
            return fallback;
        }
        return new Vec3d(value.x() / length, value.y() / length, value.z() / length);
    }
}