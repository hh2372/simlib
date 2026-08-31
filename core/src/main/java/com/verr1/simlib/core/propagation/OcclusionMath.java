package com.verr1.simlib.core.propagation;

import com.verr1.simlib.core.math.Vec3d;

public final class OcclusionMath {
    public static final double EPSILON = 1.0e-9;

    private OcclusionMath() {
    }

    public static boolean finite(Vec3d value) {
        return value != null
                && Double.isFinite(value.x())
                && Double.isFinite(value.y())
                && Double.isFinite(value.z());
    }

    public static double length(Vec3d origin, Vec3d target) {
        double dx = target.x() - origin.x();
        double dy = target.y() - origin.y();
        double dz = target.z() - origin.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Allocation-free intersection that returns the segment entry parameter in [0, 1].
     * {@link Double#NaN} means that the segment misses the box.
     */
    public static double intersectSegmentAabbTMin(
            Vec3d origin,
            Vec3d target,
            double minX,
            double minY,
            double minZ,
            double maxX,
            double maxY,
            double maxZ
    ) {
        return intersectSegmentAabbTMin(
                origin.x(), origin.y(), origin.z(),
                target.x(), target.y(), target.z(),
                minX, minY, minZ, maxX, maxY, maxZ
        );
    }

    public static double intersectSegmentAabbTMin(
            double ox, double oy, double oz,
            double tx, double ty, double tz,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ
    ) {
        double dx = tx - ox;
        double dy = ty - oy;
        double dz = tz - oz;
        double tMin = 0.0;
        double tMax = 1.0;

        if (Math.abs(dx) <= EPSILON) {
            if (ox < minX - EPSILON || ox > maxX + EPSILON) return Double.NaN;
        } else {
            double enter = (minX - ox) / dx;
            double exit = (maxX - ox) / dx;
            if (enter > exit) { double swap = enter; enter = exit; exit = swap; }
            tMin = Math.max(tMin, enter);
            tMax = Math.min(tMax, exit);
            if (tMin > tMax + EPSILON) return Double.NaN;
        }

        if (Math.abs(dy) <= EPSILON) {
            if (oy < minY - EPSILON || oy > maxY + EPSILON) return Double.NaN;
        } else {
            double enter = (minY - oy) / dy;
            double exit = (maxY - oy) / dy;
            if (enter > exit) { double swap = enter; enter = exit; exit = swap; }
            tMin = Math.max(tMin, enter);
            tMax = Math.min(tMax, exit);
            if (tMin > tMax + EPSILON) return Double.NaN;
        }

        if (Math.abs(dz) <= EPSILON) {
            if (oz < minZ - EPSILON || oz > maxZ + EPSILON) return Double.NaN;
        } else {
            double enter = (minZ - oz) / dz;
            double exit = (maxZ - oz) / dz;
            if (enter > exit) { double swap = enter; enter = exit; exit = swap; }
            tMin = Math.max(tMin, enter);
            tMax = Math.min(tMax, exit);
            if (tMin > tMax + EPSILON) return Double.NaN;
        }
        return tMin;
    }

    /**
     * Zero-allocation variant that writes [tMin, tMax] into {@code out}.
     * @return true when the segment hits the box
     */
    public static boolean intersectSegmentAabb(
            Vec3d origin,
            Vec3d target,
            double minX,
            double minY,
            double minZ,
            double maxX,
            double maxY,
            double maxZ,
            double[] out
    ) {
        double dx = target.x() - origin.x();
        double dy = target.y() - origin.y();
        double dz = target.z() - origin.z();
        return intersectSegmentAabbImpl(origin.x(), origin.y(), origin.z(), dx, dy, dz,
                minX, minY, minZ, maxX, maxY, maxZ, out);
    }

    /**
     * Primitive-component variant for hot paths that already hold the segment as scalars
     * (for example an entity-local ray), avoiding {@link Vec3d} re-boxing per candidate.
     */
    public static boolean intersectSegmentAabb(
            double ox, double oy, double oz,
            double tx, double ty, double tz,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double[] out
    ) {
        return intersectSegmentAabbImpl(ox, oy, oz, tx - ox, ty - oy, tz - oz,
                minX, minY, minZ, maxX, maxY, maxZ, out);
    }

    private static boolean intersectSegmentAabbImpl(
            double ox, double oy, double oz,
            double dx, double dy, double dz,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double[] out
    ) {
        double tMin = 0.0;
        double tMax = 1.0;

        // X axis
        if (Math.abs(dx) <= EPSILON) {
            if (ox < minX - EPSILON || ox > maxX + EPSILON) {
                return false;
            }
        } else {
            double inv = 1.0 / dx;
            double enter = (minX - ox) * inv;
            double exit = (maxX - ox) * inv;
            if (enter > exit) { double tmp = enter; enter = exit; exit = tmp; }
            tMin = Math.max(tMin, enter);
            tMax = Math.min(tMax, exit);
            if (tMin > tMax + EPSILON) { return false; }
        }

        // Y axis
        if (Math.abs(dy) <= EPSILON) {
            if (oy < minY - EPSILON || oy > maxY + EPSILON) {
                return false;
            }
        } else {
            double inv = 1.0 / dy;
            double enter = (minY - oy) * inv;
            double exit = (maxY - oy) * inv;
            if (enter > exit) { double tmp = enter; enter = exit; exit = tmp; }
            tMin = Math.max(tMin, enter);
            tMax = Math.min(tMax, exit);
            if (tMin > tMax + EPSILON) { return false; }
        }

        // Z axis
        if (Math.abs(dz) <= EPSILON) {
            if (oz < minZ - EPSILON || oz > maxZ + EPSILON) {
                return false;
            }
        } else {
            double inv = 1.0 / dz;
            double enter = (minZ - oz) * inv;
            double exit = (maxZ - oz) * inv;
            if (enter > exit) { double tmp = enter; enter = exit; exit = tmp; }
            tMin = Math.max(tMin, enter);
            tMax = Math.min(tMax, exit);
            if (tMin > tMax + EPSILON) { return false; }
        }

        out[0] = tMin;
        out[1] = tMax;
        return true;
    }

    public static boolean traverseGrid(
            Vec3d origin,
            Vec3d target,
            double cellSize,
            double tStart,
            double tEnd,
            GridVisitor visitor
    ) {
        tStart = Math.max(0.0, tStart);
        tEnd = Math.min(1.0, tEnd);
        if (tStart > tEnd + EPSILON || cellSize <= 0.0) {
            return false;
        }

        double dx = target.x() - origin.x();
        double dy = target.y() - origin.y();
        double dz = target.z() - origin.z();
        double startX = origin.x() + dx * tStart;
        double startY = origin.y() + dy * tStart;
        double startZ = origin.z() + dz * tStart;

        int x = initialCoord(startX, dx, cellSize);
        int y = initialCoord(startY, dy, cellSize);
        int z = initialCoord(startZ, dz, cellSize);
        int stepX = Double.compare(dx, 0.0);
        int stepY = Double.compare(dy, 0.0);
        int stepZ = Double.compare(dz, 0.0);
        int stationaryBoundaryAxes = stationaryBoundaryAxes(startX, startY, startZ, stepX, stepY, stepZ, cellSize);
        double tMaxX = initialTMax(origin.x(), dx, x, stepX, cellSize, tStart);
        double tMaxY = initialTMax(origin.y(), dy, y, stepY, cellSize, tStart);
        double tMaxZ = initialTMax(origin.z(), dz, z, stepZ, cellSize, tStart);
        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : cellSize / Math.abs(dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : cellSize / Math.abs(dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : cellSize / Math.abs(dz);

        int maxSteps = (int) Math.ceil(Math.abs(dx) * (tEnd - tStart) / cellSize)
                + (int) Math.ceil(Math.abs(dy) * (tEnd - tStart) / cellSize)
                + (int) Math.ceil(Math.abs(dz) * (tEnd - tStart) / cellSize)
                + 8;
        double t = tStart;
        for (int steps = 0; steps <= maxSteps && t <= tEnd + EPSILON; steps++) {
            if (visitStationaryBoundaryCells(visitor, x, y, z, stationaryBoundaryAxes, Math.max(t, tStart))) {
                return true;
            }
            double nextT = Math.min(tMaxX, Math.min(tMaxY, tMaxZ));
            if (nextT > tEnd + EPSILON || !Double.isFinite(nextT)) {
                break;
            }
            boolean crossX = tMaxX <= nextT + EPSILON;
            boolean crossY = tMaxY <= nextT + EPSILON;
            boolean crossZ = tMaxZ <= nextT + EPSILON;
            if (visitBoundaryCrossings(visitor, x, y, z, stepX, stepY, stepZ,
                    crossX, crossY, crossZ, stationaryBoundaryAxes, Math.max(nextT, tStart))) {
                return true;
            }
            if (crossX) {
                x += stepX;
                tMaxX += tDeltaX;
            }
            if (crossY) {
                y += stepY;
                tMaxY += tDeltaY;
            }
            if (crossZ) {
                z += stepZ;
                tMaxZ += tDeltaZ;
            }
            t = Math.max(nextT, t + EPSILON);
        }
        return false;
    }

    private static boolean visitBoundaryCrossings(
            GridVisitor visitor,
            int x,
            int y,
            int z,
            int stepX,
            int stepY,
            int stepZ,
            boolean crossX,
            boolean crossY,
            boolean crossZ,
            int stationaryBoundaryAxes,
            double tEnter
    ) {
        int axes = 0;
        if (crossX && stepX != 0) {
            axes |= 1;
        }
        if (crossY && stepY != 0) {
            axes |= 2;
        }
        if (crossZ && stepZ != 0) {
            axes |= 4;
        }
        int crossingCount = Integer.bitCount(axes);
        if (crossingCount <= 1) {
            return false;
        }
        for (int mask = 1; mask < 8; mask++) {
            if ((mask & axes) != mask) {
                continue;
            }
            int nx = x + ((mask & 1) == 0 ? 0 : stepX);
            int ny = y + ((mask & 2) == 0 ? 0 : stepY);
            int nz = z + ((mask & 4) == 0 ? 0 : stepZ);
            if (visitStationaryBoundaryCells(visitor, nx, ny, nz, stationaryBoundaryAxes, tEnter)) {
                return true;
            }
        }
        return false;
    }

    private static int stationaryBoundaryAxes(
            double x,
            double y,
            double z,
            int stepX,
            int stepY,
            int stepZ,
            double cellSize
    ) {
        int axes = 0;
        if (stepX == 0 && onGridBoundary(x, cellSize)) axes |= 1;
        if (stepY == 0 && onGridBoundary(y, cellSize)) axes |= 2;
        if (stepZ == 0 && onGridBoundary(z, cellSize)) axes |= 4;
        return axes;
    }

    private static boolean onGridBoundary(double value, double cellSize) {
        double scaled = value / cellSize;
        return Math.abs(scaled - Math.rint(scaled)) <= EPSILON;
    }

    private static boolean visitStationaryBoundaryCells(
            GridVisitor visitor,
            int x,
            int y,
            int z,
            int stationaryBoundaryAxes,
            double tEnter
    ) {
        if (visitor.visit(x, y, z, tEnter)) {
            return true;
        }
        for (int mask = 1; mask < 8; mask++) {
            if ((mask & stationaryBoundaryAxes) != mask) {
                continue;
            }
            int nx = x - ((mask & 1) == 0 ? 0 : 1);
            int ny = y - ((mask & 2) == 0 ? 0 : 1);
            int nz = z - ((mask & 4) == 0 ? 0 : 1);
            if (visitor.visit(nx, ny, nz, tEnter)) {
                return true;
            }
        }
        return false;
    }

    private static int initialCoord(double value, double direction, double cellSize) {
        if (Math.abs(direction) <= EPSILON) {
            return (int) Math.floor(value / cellSize);
        }
        double scaled = value / cellSize;
        if (direction < 0.0) {
            return (int) Math.floor(scaled - EPSILON);
        } else {
            return (int) Math.floor(scaled + EPSILON);
        }
    }

    private static double initialTMax(double origin, double direction, int coord, int step, double cellSize, double tStart) {
        if (step == 0) {
            return Double.POSITIVE_INFINITY;
        }
        double boundary = (step > 0 ? coord + 1.0 : coord) * cellSize;
        double tMax = (boundary - origin) / direction;
        double tDelta = cellSize / Math.abs(direction);
        while (tMax < tStart - EPSILON) {
            tMax += tDelta;
        }
        return tMax;
    }

    public interface GridVisitor {
        boolean visit(int x, int y, int z, double tEnter);
    }
}
