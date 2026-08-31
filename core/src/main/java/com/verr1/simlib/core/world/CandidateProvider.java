package com.verr1.simlib.core.world;


import com.verr1.simlib.core.infrared.OmniThermalSource;
import com.verr1.simlib.core.infrared.SeekerBudget;
import com.verr1.simlib.core.infrared.SeekerMode;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CandidateProvider {
    private static final double EPSILON = 1.0e-6;

    private CandidateProvider() {
    }

    public static List<Candidate> find(SeekerQuery query, SeekerBudget budget, SignalTargetIndex index) {
        ConeBasis basis = ConeBasis.from(query.origin(), query.forward(), query.up(), query.halfAngleRadians());
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        if (query.mode() == SeekerMode.TRACK && query.lockedTargetId() != null) {
            SignalTargetIndex.Target locked = index.target(query.lockedTargetId());
            if (locked != null) {
                // The locked target bypasses the SNR gate on purpose: TRACK semantics keep
                // following a fading target instead of dropping it the moment it dips below
                // the search sensitivity floor.
                Candidate candidate = score(query, basis, locked, true);
                if (candidate != null) {
                    candidates.put(candidate.target().targetId(), candidate);
                }
            }
        }

        for (SignalTargetIndex.Target target : index.candidates(query.origin(), query.maxRange())) {
            if (sameId(target.targetId(), query.sourceEntityId())) {
                continue;
            }
            if (target.omniThermalSource() != null
                    && target.omniThermalSource().maxRange()
                    < distance(query.origin(), target.center()) - target.boundingRadius()) {
                continue;
            }
            Candidate candidate = score(query, basis, target, false);
            if (candidate != null) {
                candidates.putIfAbsent(target.targetId(), candidate);
            }
        }

        return candidates.values().stream()
                .sorted(Comparator.comparingInt(Candidate::lockedPriority).reversed()
                        .thenComparing(Comparator.comparingDouble(Candidate::cheapScore).reversed())
                        .thenComparing(candidate -> candidate.target().targetId()))
                .limit(budget.maxCandidates())
                .toList();
    }

    private static Candidate score(SeekerQuery query, ConeBasis basis, SignalTargetIndex.Target target, boolean lockedPriority) {
        Vec3d offset = subtract(target.center(), query.origin());
        double distance = Math.sqrt(dot(offset, offset));
        if (distance - target.boundingRadius() > query.maxRange()) {
            return null;
        }
        if (distance <= EPSILON) {
            return null;
        }
        Vec3d direction = scale(offset, 1.0 / distance);
        double cosAngle = dot(direction, basis.forward());
        double angularRadius = Math.asin(Math.min(1.0, target.boundingRadius() / distance));
        if (!lockedPriority && cosAngle < Math.cos(query.halfAngleRadians() + angularRadius)) {
            return null;
        }
        // Detector physics gate (2026-08-21): candidates below the noise-floor SNR threshold
        // never enter the candidate list, so they cannot consume maxCandidates slots or
        // refinement ray budgets. Locked targets are exempt (TRACK keeps a fading target).
        if (!lockedPriority && query.snrGateEnabled()
                && target.thermalSignal() < query.snrDetectionThreshold()) {
            return null;
        }
        double angleError = Math.acos(Math.max(-1.0, Math.min(1.0, cosAngle)));
        double angleWeight = angleWeight(cosAngle, basis.cosHalfAngle());
        double cheapScore = target.thermalSignal() * angleWeight / Math.max(1.0, distance * distance);
        if (!lockedPriority && cheapScore <= 0.0) {
            return null;
        }
        return new Candidate(
                target,
                distance,
                angleError,
                angleWeight,
                cheapScore,
                lockedPriority ? 1 : 0,
                direction,
                basis.signedAzimuth(direction),
                basis.signedElevation(direction)
        );
    }

    public static double angleWeight(double cosAngle, double cosHalfAngle) {
        if (cosAngle < cosHalfAngle) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, (cosAngle - cosHalfAngle) / Math.max(EPSILON, 1.0 - cosHalfAngle)));
    }

    private static boolean sameId(String left, String right) {
        return left != null && left.equals(right);
    }

    private static double distance(Vec3d a, Vec3d b) {
        return Math.sqrt(dot(subtract(a, b), subtract(a, b)));
    }

    public static Vec3d add(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    public static Vec3d subtract(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() - b.x(), a.y() - b.y(), a.z() - b.z());
    }

    public static Vec3d scale(Vec3d vector, double factor) {
        return new Vec3d(vector.x() * factor, vector.y() * factor, vector.z() * factor);
    }

    public static double dot(Vec3d a, Vec3d b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    public static Vec3d normalize(Vec3d vector) {
        double length = Math.sqrt(dot(vector, vector));
        if (length <= EPSILON) {
            throw new IllegalArgumentException("zero-length vector");
        }
        return scale(vector, 1.0 / length);
    }

    public record Candidate(
            SignalTargetIndex.Target target,
            double distance,
            double angleError,
            double angleWeight,
            double cheapScore,
            int lockedPriority,
            Vec3d direction,
            double signedAzimuthRadians,
            double signedElevationRadians
    ) {
    }

    public record ConeBasis(Vec3d forward, Vec3d right, Vec3d up, double halfAngle, double cosHalfAngle) {
        static ConeBasis from(Vec3d origin, Vec3d forwardSource, Vec3d upSource, double halfAngle) {
            Vec3d forward = normalize(forwardSource);
            Vec3d upHint = normalize(upSource);
            Vec3d right = cross(forward, upHint);
            if (dot(right, right) <= EPSILON) {
                throw new IllegalArgumentException("forward and up must not be parallel");
            }
            right = normalize(right);
            Vec3d up = normalize(cross(right, forward));
            return new ConeBasis(forward, right, up, halfAngle, Math.cos(halfAngle));
        }

        /**
         * Signed azimuth of a direction in the radar-side attitude convention
         * (right = up x forward, azimuth = atan2(side, ahead)); positive is to the right
         * of boresight. This matches {@code RadarTrack.signedAzimuthRadians} so IR and
         * radar contacts share one downstream angle pipeline.
         */
        double signedAzimuth(Vec3d direction) {
            double side = -dot(direction, right);
            double ahead = dot(direction, forward);
            return Math.atan2(side, ahead);
        }

        /** Signed elevation (positive above the forward horizon plane) of a direction. */
        double signedElevation(Vec3d direction) {
            double side = -dot(direction, right);
            double ahead = dot(direction, forward);
            double vertical = dot(direction, up);
            return Math.atan2(vertical, Math.sqrt(ahead * ahead + side * side));
        }

        private static Vec3d cross(Vec3d a, Vec3d b) {
            return new Vec3d(
                    a.y() * b.z() - a.z() * b.y(),
                    a.z() * b.x() - a.x() * b.z(),
                    a.x() * b.y() - a.y() * b.x()
            );
        }
    }
}
