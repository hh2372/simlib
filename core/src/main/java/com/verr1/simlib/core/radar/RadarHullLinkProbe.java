package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Forced radar-to-hull link probes, mirroring the RWR receiver footprint rule.
 *
 * <p>Scatter-cell evaluation alone can drop a whole ship even though the hull is plainly
 * reachable: a two-path null can zero every surviving cell, the ray budget may run out before
 * a representative cell is probed, or the self-occlusion z-buffer may keep only patches that
 * one local blocker happens to cover. That must not be reported as "no target", so a small
 * fixed set of probes is traced straight at the hull and the target counts as linked as soon
 * as one probe reaches it.</p>
 *
 * <p>The probes are deliberately taken from the <em>same</em> geometry the scatter pass uses,
 * never from the bounding-box shell: an entity with authoritative exposed faces is probed on
 * those face centres (including their depth inset), and only a plain box entity - where the
 * bounding box <em>is</em> the surface - falls back to box centre, face centres and corners.
 * Probing the shell of a depth-mapped hull would resurrect a target that a blocker between
 * the shell and the real surface genuinely hides.</p>
 */
public final class RadarHullLinkProbe {
    /** Default probe budget: few enough to be affordable every scan, spread over the hull. */
    public static final int DEFAULT_MAX_PROBES = 12;
    /** Box-fallback probe set: centre, six face centres and eight corners. */
    public static final int BOX_PROBES = 15;
    /** Keeps corner probes off the exact hull edge so they do not graze neighbour geometry. */
    private static final double CORNER_INSET = 0.97;
    private static final double EPSILON = 1.0e-9;

    private RadarHullLinkProbe() {
    }

    /** Probe points with the default budget. */
    public static List<Vec3d> samplePoints(PhysicalCubeEntity entity, Vec3d origin) {
        return samplePoints(entity, origin, DEFAULT_MAX_PROBES);
    }

    /**
     * World-space probe points on the target body, ordered nearest-first so a tight budget
     * spends its rays on the most likely visible part of the hull.
     *
     * @param origin    radar position; probes on faces turned away from it are dropped
     * @param maxProbes upper bound on the returned probe count
     */
    public static List<Vec3d> samplePoints(
            PhysicalCubeEntity entity,
            Vec3d origin,
            int maxProbes
    ) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(origin, "origin");
        int budget = Math.max(1, maxProbes);
        List<Vec3d> candidates = entity.rawFaces().isEmpty()
                ? boxCandidates(entity)
                : rawFaceCandidates(entity, origin);
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<Vec3d> ordered = new ArrayList<>(candidates);
        ordered.sort(Comparator.comparingDouble(point -> squaredDistance(point, origin)));
        if (ordered.size() <= budget) {
            return List.copyOf(ordered);
        }
        // Keep the nearest probe, then stride evenly through the remaining depth order so the
        // retained probes still span the hull instead of clustering on its closest corner.
        List<Vec3d> selected = new ArrayList<>(budget);
        selected.add(ordered.get(0));
        double stride = (ordered.size() - 1.0) / (budget - 1.0);
        for (int index = 1; index < budget; index++) {
            int pick = Math.min(ordered.size() - 1, (int) Math.round(index * stride));
            selected.add(ordered.get(pick));
        }
        return List.copyOf(selected);
    }

    /**
     * Silhouette-spread probe points for visibility-FRACTION consumers (the IR seeker
     * maintenance verdict). Unlike {@link #samplePoints} - which strides the depth order
     * and therefore clusters on the nearest hull plating - this selection bins the
     * candidate cloud's view-plane extent into a 3x3 angular grid and keeps the nearest
     * candidate per occupied cell, so the superstructure top, the mid hull and the
     * waterline, times port/centre/starboard, are all probed. A hull hidden behind a
     * ridge with only the mast poking over then keeps probe hits instead of being
     * erased whole.
     */
    public static List<Vec3d> samplePointsSpread(
            PhysicalCubeEntity entity, Vec3d origin, int maxProbes
    ) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(origin, "origin");
        int budget = Math.max(1, maxProbes);
        List<Vec3d> candidates = entity.rawFaces().isEmpty()
                ? boxCandidates(entity)
                : rawFaceCandidates(entity, origin);
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<Vec3d> ordered = new ArrayList<>(candidates);
        ordered.sort(Comparator.comparingDouble(point -> squaredDistance(point, origin)));
        return selectSpread(ordered, origin, budget);
    }

    /**
     * Cloud variant of {@link #samplePointsSpread(PhysicalCubeEntity, Vec3d, int)} with
     * an identical selection: the same face set, the same nearest-first stable order, the
     * same 3x3 silhouette binning. The only difference is that the seeker-independent
     * world geometry comes from {@link #rawFaceWorldCloud} instead of being recomputed
     * per call, so one batch of seekers can share one cloud per entity.
     *
     * @param cloud packed per-face [x, y, z, nx, ny, nz] from {@link #rawFaceWorldCloud};
     *              {@code null} recomputes it inline (behaviour of the 3-arg overload)
     */
    public static List<Vec3d> samplePointsSpread(
            PhysicalCubeEntity entity, Vec3d origin, int maxProbes, double[] cloud
    ) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(origin, "origin");
        if (entity.rawFaces().isEmpty()) {
            return samplePointsSpread(entity, origin, maxProbes);
        }
        double[] points = cloud == null ? rawFaceWorldCloud(entity) : cloud;
        int budget = Math.max(1, maxProbes);
        int faceCount = points.length / 6;
        // Same culling as rawFaceCandidates, reading the shared cloud: keep faces whose
        // world normal turns toward the origin, at strictly positive range. Arithmetic
        // is the same expression sequence as the legacy path, so the survivor set and
        // order (face order) are identical.
        List<Vec3d> ordered = new ArrayList<>(Math.min(faceCount, 64));
        for (int face = 0; face < faceCount; face++) {
            double px = points[face * 6 + 0];
            double py = points[face * 6 + 1];
            double pz = points[face * 6 + 2];
            double ox = px - origin.x();
            double oy = py - origin.y();
            double oz = pz - origin.z();
            double rangeSquared = ox * ox + oy * oy + oz * oz;
            if (!(rangeSquared > EPSILON * EPSILON)) {
                continue;
            }
            double inverseRange = 1.0 / Math.sqrt(rangeSquared);
            double dx = ox * inverseRange;
            double dy = oy * inverseRange;
            double dz = oz * inverseRange;
            double nx = points[face * 6 + 3];
            double ny = points[face * 6 + 4];
            double nz = points[face * 6 + 5];
            if (-(nx * dx + ny * dy + nz * dz) <= 0.0) {
                continue;
            }
            ordered.add(new Vec3d(px, py, pz));
        }
        if (ordered.isEmpty()) {
            return List.of();
        }
        ordered.sort(Comparator.comparingDouble(point -> squaredDistance(point, origin)));
        return selectSpread(ordered, origin, budget);
    }

    /**
     * World-space probe geometry for every exposed authoritative face, packed as
     * [x, y, z, nx, ny, nz] per face in raw-face iteration order: the face-centre world
     * point (depth inset included, exactly what {@link #samplePoints} probes) and the
     * rotated world normal used for the seeker-facing cull. This is a pure function of
     * the entity's bounds, authoritative faces and pose - never of the seeker - so it
     * can be computed once per capture snapshot and shared by a whole seeker batch.
     */
    public static double[] rawFaceWorldCloud(PhysicalCubeEntity entity) {
        Objects.requireNonNull(entity, "entity");
        List<ExposedGridFace> faces = entity.rawFaces();
        if (faces.isEmpty()) {
            return new double[0];
        }
        Matrix3d rotation = entity.transform().rotationMatrix();
        double[] cloud = new double[faces.size() * 6];
        int count = 0;
        for (ExposedGridFace face : faces) {
            if (!face.exposed() || face.areaSquareMeters() <= 0.0) {
                continue;
            }
            Vec3d localNormal = localNormal(face.face());
            Vec3d world = localToWorld(
                    entity, rawFacePoint(entity.bounds(), face, localNormal)
            );
            Vec3d worldNormal = rotation.transform(localNormal);
            cloud[count * 6 + 0] = world.x();
            cloud[count * 6 + 1] = world.y();
            cloud[count * 6 + 2] = world.z();
            cloud[count * 6 + 3] = worldNormal.x();
            cloud[count * 6 + 4] = worldNormal.y();
            cloud[count * 6 + 5] = worldNormal.z();
            count++;
        }
        return count == faces.size() ? cloud : java.util.Arrays.copyOf(cloud, count * 6);
    }

    /**
     * Shared selection tail of the spread overloads: 3x3 view-plane binning over the
     * distance-ordered candidates, nearest per cell, backfill in distance order.
     */
    private static List<Vec3d> selectSpread(List<Vec3d> ordered, Vec3d origin, int budget) {
        // View-plane basis around the nearest candidate's direction.
        Vec3d anchor = normalize(subtract(ordered.get(0), origin));
        Vec3d upHint = Math.abs(anchor.y()) > 0.94
                ? new Vec3d(1.0, 0.0, 0.0) : new Vec3d(0.0, 1.0, 0.0);
        Vec3d right = normalize(cross(upHint, anchor));
        Vec3d up = cross(anchor, right);
        int cells = (int) Math.ceil(Math.sqrt(budget));
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        List<double[]> view = new ArrayList<>(ordered.size());
        for (Vec3d point : ordered) {
            Vec3d direction = normalize(subtract(point, origin));
            double forward = Math.max(1.0e-9, dot(direction, anchor));
            double vx = dot(direction, right) / forward;
            double vy = dot(direction, up) / forward;
            view.add(new double[]{vx, vy});
            minX = Math.min(minX, vx); maxX = Math.max(maxX, vx);
            minY = Math.min(minY, vy); maxY = Math.max(maxY, vy);
        }
        double spanX = Math.max(1.0e-9, maxX - minX);
        double spanY = Math.max(1.0e-9, maxY - minY);
        Vec3d[] picks = new Vec3d[cells * cells];
        for (int index = 0; index < ordered.size(); index++) {
            double vx = view.get(index)[0];
            double vy = view.get(index)[1];
            int cx = Math.min(cells - 1, (int) ((vx - minX) / spanX * cells));
            int cy = Math.min(cells - 1, (int) ((vy - minY) / spanY * cells));
            int cell = cy * cells + cx;
            // `ordered` is nearest-first: the first candidate landing in a cell is the
            // closest point of that silhouette region.
            if (picks[cell] == null) {
                picks[cell] = ordered.get(index);
            }
        }
        List<Vec3d> selected = new ArrayList<>(budget);
        selected.add(ordered.get(0));
        for (Vec3d pick : picks) {
            if (pick != null && selected.size() < budget && pick != ordered.get(0)) {
                selected.add(pick);
            }
        }
        int backfill = 0;
        while (selected.size() < budget && backfill < ordered.size()) {
            if (!selected.contains(ordered.get(backfill))) {
                selected.add(ordered.get(backfill));
            }
            backfill++;
        }
        return List.copyOf(selected);
    }

    private static Vec3d cross(Vec3d left, Vec3d right) {
        return new Vec3d(
                left.y() * right.z() - left.z() * right.y(),
                left.z() * right.x() - left.x() * right.z(),
                left.x() * right.y() - left.y() * right.x()
        );
    }

    private static Vec3d normalize(Vec3d value) {
        double len = length(value);
        return len <= EPSILON ? null : scale(value, 1.0 / len);
    }

    /** Exposed authoritative face centres that still turn toward the radar. */
    private static List<Vec3d> rawFaceCandidates(PhysicalCubeEntity entity, Vec3d origin) {
        Matrix3d rotation = entity.transform().rotationMatrix();
        List<Vec3d> points = new ArrayList<>();
        for (ExposedGridFace face : entity.rawFaces()) {
            if (!face.exposed() || face.areaSquareMeters() <= 0.0) {
                continue;
            }
            Vec3d localNormal = localNormal(face.face());
            Vec3d world = localToWorld(
                    entity, rawFacePoint(entity.bounds(), face, localNormal)
            );
            Vec3d offset = subtract(world, origin);
            double range = length(offset);
            if (range <= EPSILON) {
                continue;
            }
            Vec3d direction = scale(offset, 1.0 / range);
            if (-dot(rotation.transform(localNormal), direction) <= 0.0) {
                continue;
            }
            points.add(world);
        }
        return points;
    }

    /** Box fallback: the bounding box is the surface, so its shell may be probed directly. */
    private static List<Vec3d> boxCandidates(PhysicalCubeEntity entity) {
        double halfX = 0.5 * entity.bounds().sizeX() * CORNER_INSET;
        double halfY = 0.5 * entity.bounds().sizeY() * CORNER_INSET;
        double halfZ = 0.5 * entity.bounds().sizeZ() * CORNER_INSET;
        Vec3d centre = entity.bounds().center();
        List<Vec3d> points = new ArrayList<>(BOX_PROBES);
        points.add(localToWorld(entity, centre));
        points.add(localToWorld(entity, offset(centre, -halfX, 0.0, 0.0)));
        points.add(localToWorld(entity, offset(centre, halfX, 0.0, 0.0)));
        points.add(localToWorld(entity, offset(centre, 0.0, -halfY, 0.0)));
        points.add(localToWorld(entity, offset(centre, 0.0, halfY, 0.0)));
        points.add(localToWorld(entity, offset(centre, 0.0, 0.0, -halfZ)));
        points.add(localToWorld(entity, offset(centre, 0.0, 0.0, halfZ)));
        for (double signX = -1.0; signX <= 1.0; signX += 2.0) {
            for (double signY = -1.0; signY <= 1.0; signY += 2.0) {
                for (double signZ = -1.0; signZ <= 1.0; signZ += 2.0) {
                    points.add(localToWorld(entity, offset(
                            centre, signX * halfX, signY * halfY, signZ * halfZ
                    )));
                }
            }
        }
        return points;
    }

    /** Same surface point the scatter builder uses, including the inward depth inset. */
    private static Vec3d rawFacePoint(BodyBounds bounds, ExposedGridFace face, Vec3d normal) {
        Vec3d point = switch (face.face()) {
            case EAST -> new Vec3d(face.blockX() + 1.0, face.blockY() + 0.5, face.blockZ() + 0.5);
            case WEST -> new Vec3d(face.blockX(), face.blockY() + 0.5, face.blockZ() + 0.5);
            case UP -> new Vec3d(face.blockX() + 0.5, face.blockY() + 1.0, face.blockZ() + 0.5);
            case DOWN -> new Vec3d(face.blockX() + 0.5, face.blockY(), face.blockZ() + 0.5);
            case SOUTH -> new Vec3d(face.blockX() + 0.5, face.blockY() + 0.5, face.blockZ() + 1.0);
            case NORTH -> new Vec3d(face.blockX() + 0.5, face.blockY() + 0.5, face.blockZ());
        };
        double axisSize = switch (face.face()) {
            case EAST, WEST -> bounds.sizeX();
            case UP, DOWN -> bounds.sizeY();
            case SOUTH, NORTH -> bounds.sizeZ();
        };
        return subtract(point, scale(normal, face.depth() * axisSize));
    }

    private static Vec3d localNormal(SensorFace face) {
        return switch (face) {
            case EAST -> new Vec3d(1.0, 0.0, 0.0);
            case WEST -> new Vec3d(-1.0, 0.0, 0.0);
            case UP -> new Vec3d(0.0, 1.0, 0.0);
            case DOWN -> new Vec3d(0.0, -1.0, 0.0);
            case SOUTH -> new Vec3d(0.0, 0.0, 1.0);
            case NORTH -> new Vec3d(0.0, 0.0, -1.0);
        };
    }

    /** Identical to the scatter builder transform: anchor + R * (local - bounds centre). */
    private static Vec3d localToWorld(PhysicalCubeEntity entity, Vec3d local) {
        Vec3d relative = subtract(local, entity.bounds().center());
        Vec3d rotated = entity.transform().rotationMatrix().transform(relative);
        Vec3d anchor = entity.transform().position();
        return new Vec3d(
                anchor.x() + rotated.x(),
                anchor.y() + rotated.y(),
                anchor.z() + rotated.z()
        );
    }

    private static Vec3d offset(Vec3d base, double dx, double dy, double dz) {
        return new Vec3d(base.x() + dx, base.y() + dy, base.z() + dz);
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

    private static double length(Vec3d value) {
        return Math.sqrt(dot(value, value));
    }

    private static double squaredDistance(Vec3d point, Vec3d origin) {
        Vec3d offset = subtract(point, origin);
        return dot(offset, offset);
    }
}
