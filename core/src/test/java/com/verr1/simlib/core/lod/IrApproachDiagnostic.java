package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.infrared.IrRadianceMatrixMetrics;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Scratch diagnostic (not a JUnit test): drives an IR seeker through static / approach /
 * multi-angle / rotating-ship scenarios and compares the 16x16 contrast centroid against a
 * 256x256 reference frame from the same engine and against the theoretical radiance first
 * moment projected to screen. Prints per-scenario worst single-step jumps.
 */
public final class IrApproachDiagnostic {
    private static final BodyBounds SHIP = new BodyBounds(
            new Vec3d(-30.0, -8.0, -7.0),
            new Vec3d(30.0, 8.0, 7.0)
    );
    private static final double HALF_ANGLE = Math.toRadians(35.0);

    private IrApproachDiagnostic() {
    }

    public static void main(String[] args) {
        runStatic("uniform", false);
        runStatic("mixed", true);
        runApproach("uniform-az0", false, 0.0, 0.0, 0.0);
        runApproach("mixed-az0", true, 0.0, 0.0, 0.0);
        runApproach("mixed-az30", true, 30.0, 0.0, 0.0);
        runApproach("mixed-az60", true, 60.0, 0.0, 0.0);
        runApproach("mixed-az90", true, 90.0, 0.0, 0.0);
        runApproach("mixed-el20", true, 0.0, 20.0, 0.0);
        runApproach("mixed-yaw", true, 0.0, 0.0, 2.0);
        runTwoShips();
        runOcclusionFlicker();
    }

    /** Global centroid between two hot ships as a second ship crosses the frame edge. */
    private static void runTwoShips() {
        LodWorld world = new LodWorld("ir-two-ships", 4.0, () -> {});
        putShip(world, "shipA", uniformFaces(), SHIP);
        putShip(world, "shipB", uniformFaces(), new BodyBounds(
                new Vec3d(-4.0, -2.0, -2.0), new Vec3d(4.0, 2.0, 2.0)
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "shipA", new Vec3d(0.0, 0.0, 400.0), Matrix3d.IDENTITY
        ));
        Vec3d aim = new Vec3d(0.0, 0.0, 400.0);
        double prevX = Double.NaN, prevY = Double.NaN;
        double maxJump = 0.0;
        String worst = "";
        for (int bx = -250; bx <= 250; bx += 5) {
            world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                    "shipB", new Vec3d(bx, 0.0, 400.0), Matrix3d.IDENTITY
            ));
            IrSeekerFrameResult result = world.queryIrSeekerFrame(query(Vec3d.ZERO, aim, 16, 256, bx));
            IrRadianceMatrixMetrics m = result.contrastMetrics();
            if (!m.hasCentroid()) {
                continue;
            }
            if (Double.isFinite(prevX)) {
                double jump = Math.hypot(m.centroidPixelX() - prevX, m.centroidPixelY() - prevY);
                if (jump > maxJump) {
                    maxJump = jump;
                    worst = String.format(Locale.ROOT, "bx=%d jump=%.3fpx (%.3f,%.3f -> %.3f,%.3f)",
                            bx - 5, jump, prevX, prevY, m.centroidPixelX(), m.centroidPixelY());
                }
            }
            prevX = m.centroidPixelX();
            prevY = m.centroidPixelY();
        }
        System.out.printf(Locale.ROOT, "two-ships      maxJump=%.3fpx%n", maxJump);
        System.out.println("   worst: " + worst);
    }

    /** Ship drifting behind a thin terrain wall; measures contrast/centroid discontinuities. */
    private static void runOcclusionFlicker() {
        LodWorld world = new LodWorld("ir-occlusion", 4.0, () -> {});
        List<LodTerrainCell> cells = new ArrayList<>();
        int cellZ = 62;
        for (int cellY = -6; cellY <= 6; cellY++) {
            for (int cellX = -1; cellX <= 0; cellX++) {
                cells.add(new LodTerrainCell(
                        Math.floorDiv(cellX, 4), Math.floorDiv(cellZ, 4),
                        Math.floorMod(cellX, 4), cellY, Math.floorMod(cellZ, 4),
                        LodTerrainCell.Type.SOLID, 1.0f, 1.0f, 1.0f,
                        cellY * LodTerrainChunk.DEFAULT_CELL_SIZE,
                        (cellY + 1) * LodTerrainChunk.DEFAULT_CELL_SIZE,
                        0.0f
                ));
            }
        }
        world.loadTerrainChunks(List.of(new LodTerrainChunk(
                "ir-occlusion", -1, 15, LodTerrainChunk.DEFAULT_CELL_SIZE, 1L, cells
        )));
        putShip(world, "ship", uniformFaces(), SHIP);
        double prevX = Double.NaN, prevY = Double.NaN, prevContrast = Double.NaN;
        double maxJump = 0.0, maxContrastRatio = 1.0;
        int lostFrames = 0;
        String worst = "", worstContrast = "";
        for (int sx = -15; sx <= 15; sx++) {
            world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                    "ship", new Vec3d(sx, 0.0, 500.0), Matrix3d.IDENTITY
            ));
            Vec3d aim = new Vec3d(sx, 0.0, 500.0);
            IrSeekerFrameResult result = world.queryIrSeekerFrame(query(Vec3d.ZERO, aim, 16, 256, sx + 100));
            IrRadianceMatrixMetrics m = result.contrastMetrics();
            if (!m.hasCentroid()) {
                lostFrames++;
                continue;
            }
            if (Double.isFinite(prevX)) {
                double jump = Math.hypot(m.centroidPixelX() - prevX, m.centroidPixelY() - prevY);
                if (jump > maxJump) {
                    maxJump = jump;
                    worst = String.format(Locale.ROOT, "sx=%d jump=%.3fpx", sx - 1, jump);
                }
                double contrast = m.totalWeight();
                if (contrast > 0.0 && prevContrast > 0.0) {
                    double ratio = Math.max(contrast / prevContrast, prevContrast / contrast);
                    if (ratio > maxContrastRatio) {
                        maxContrastRatio = ratio;
                        worstContrast = String.format(Locale.ROOT, "sx=%d contrastStep=%.3fx", sx - 1, ratio);
                    }
                }
                prevContrast = contrast;
            } else {
                prevContrast = m.totalWeight();
            }
            prevX = m.centroidPixelX();
            prevY = m.centroidPixelY();
        }
        System.out.printf(Locale.ROOT,
                "occlusion      maxJump=%.3fpx maxContrastStep=%.3fx lostFrames=%d/31%n",
                maxJump, maxContrastRatio, lostFrames);
        System.out.println("   worst: " + worst);
        System.out.println("   worstContrast: " + worstContrast);
    }

    private static void putShip(LodWorld world, String id, List<ExposedGridFace> faces, BodyBounds bounds) {
        List<SixFaceSignalTexture> lods = SurfaceTextureMapper.mapLods(
                bounds, faces, List.of(16, 8, 4, 2, 1), new SensorMaterialRegistry()
        );
        world.putPhysicalEntity(new PhysicalCubeEntity(
                id, PhysicalCubeEntity.Type.PHYSICAL_BODY, bounds,
                BodyTransformSnapshot.identity(bounds.center()),
                lods.get(0), faces, lods
        ));
    }

    private record ShipRig(LodWorld world, SixFaceSignalTexture texture, Vec3d position, double yaw) {
        ShipRig moved(Vec3d nextPosition, double nextYaw) {
            world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                    "ship", nextPosition, yawMatrix(nextYaw)
            ));
            return new ShipRig(world, texture, nextPosition, nextYaw);
        }
    }

    private static void runStatic(String name, boolean mixed) {
        ShipRig rig = shipRig(mixed).moved(new Vec3d(0.0, 0.0, 400.0), 0.0);
        Vec3d aim = new Vec3d(0.0, 0.0, 400.0);
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double maxJump = 0.0;
        double prevX = Double.NaN, prevY = Double.NaN;
        for (int epoch = 0; epoch < 20; epoch++) {
            IrSeekerFrameResult result = rig.world().queryIrSeekerFrame(
                    query(Vec3d.ZERO, aim, 16, 256, epoch)
            );
            IrRadianceMatrixMetrics m = result.contrastMetrics();
            if (!m.hasCentroid()) {
                System.out.println(name + " STATIC epoch=" + epoch + " NO CENTROID");
                continue;
            }
            minX = Math.min(minX, m.centroidPixelX());
            maxX = Math.max(maxX, m.centroidPixelX());
            minY = Math.min(minY, m.centroidPixelY());
            maxY = Math.max(maxY, m.centroidPixelY());
            if (Double.isFinite(prevX)) {
                maxJump = Math.max(maxJump, Math.hypot(m.centroidPixelX() - prevX, m.centroidPixelY() - prevY));
            }
            prevX = m.centroidPixelX();
            prevY = m.centroidPixelY();
        }
        System.out.printf(Locale.ROOT,
                "%-14s STATIC x=[%.3f..%.3f] y=[%.3f..%.3f] maxJump=%.4fpx%n",
                name, minX, maxX, minY, maxY, maxJump);
    }

    private static void runApproach(String name, boolean mixed, double azimuthDeg, double elevDeg, double yawPerStepDeg) {
        double azimuth = Math.toRadians(azimuthDeg);
        double elev = Math.toRadians(elevDeg);
        ShipRig rig = shipRig(mixed);
        double prev16x = Double.NaN, prev16y = Double.NaN;
        double prev256u = Double.NaN, prev256v = Double.NaN;
        double prevContrast = Double.NaN;
        double maxJump16 = 0.0, maxJump256 = 0.0, maxDev = 0.0, maxTheoryDev = 0.0, maxContrastRatio = 1.0;
        String worst16 = "", worstDev = "", worstTheory = "";
        for (int distance = 800; distance >= 100; distance -= 5) {
            double shipX = Math.sin(azimuth) * Math.cos(elev) * distance;
            double shipY = Math.sin(elev) * distance;
            double shipZ = Math.cos(azimuth) * Math.cos(elev) * distance;
            double yaw = Math.toRadians(yawPerStepDeg) * (800 - distance) / 5.0;
            rig = rig.moved(new Vec3d(shipX, shipY, shipZ), yaw);
            Vec3d aim = rig.position();
            IrSeekerFrameResult r16 = rig.world().queryIrSeekerFrame(query(Vec3d.ZERO, aim, 16, 256, distance));
            IrSeekerFrameResult r256 = rig.world().queryIrSeekerFrame(query(Vec3d.ZERO, aim, 256, 65536, distance));
            IrRadianceMatrixMetrics m16 = r16.contrastMetrics();
            IrRadianceMatrixMetrics m256 = r256.contrastMetrics();
            double[] theory = theoryCentroid(rig.texture(), rig.position(), rig.yaw(), aim);
            if (!m16.hasCentroid() || !m256.hasCentroid()) {
                System.out.printf(Locale.ROOT, "%-14s d=%d centroid16=%s centroid256=%s%n",
                        name, distance, m16.hasCentroid(), m256.hasCentroid());
                continue;
            }
            double dev = Math.hypot(
                    (m16.centroidU() - m256.centroidU()) * 16.0,
                    (m16.centroidV() - m256.centroidV()) * 16.0
            );
            if (dev > maxDev) {
                maxDev = dev;
                worstDev = String.format(Locale.ROOT, "d=%d dev=%.3fpx (16:%.3f,%.3f 256:%.3f,%.3f)",
                        distance, dev, m16.centroidPixelX(), m16.centroidPixelY(),
                        m256.centroidPixelX() / 16.0, m256.centroidPixelY() / 16.0);
            }
            if (theory != null) {
                double theoryDev = Math.hypot(
                        m16.centroidPixelX() - theory[0], m16.centroidPixelY() - theory[1]
                );
                if (theoryDev > maxTheoryDev) {
                    maxTheoryDev = theoryDev;
                    worstTheory = String.format(Locale.ROOT,
                            "d=%d theoryDev=%.3fpx (16:%.3f,%.3f theory:%.3f,%.3f)",
                            distance, theoryDev, m16.centroidPixelX(), m16.centroidPixelY(),
                            theory[0], theory[1]);
                }
            }
            if (Double.isFinite(prev16x)) {
                double jump16 = Math.hypot(m16.centroidPixelX() - prev16x, m16.centroidPixelY() - prev16y);
                double jump256 = Math.hypot(
                        (m256.centroidU() - prev256u) * 16.0, (m256.centroidV() - prev256v) * 16.0
                );
                if (jump16 > maxJump16) {
                    maxJump16 = jump16;
                    worst16 = String.format(Locale.ROOT, "d=%d jump=%.3fpx (%.3f,%.3f -> %.3f,%.3f)",
                            distance + 5, jump16, prev16x, prev16y, m16.centroidPixelX(), m16.centroidPixelY());
                }
                maxJump256 = Math.max(maxJump256, jump256);
                double contrast = m16.totalWeight();
                if (contrast > 0.0 && prevContrast > 0.0) {
                    maxContrastRatio = Math.max(maxContrastRatio,
                            Math.max(contrast / prevContrast, prevContrast / contrast));
                }
                prevContrast = contrast;
            } else {
                prevContrast = m16.totalWeight();
            }
            prev16x = m16.centroidPixelX();
            prev16y = m16.centroidPixelY();
            prev256u = m256.centroidU();
            prev256v = m256.centroidV();
        }
        System.out.printf(Locale.ROOT,
                "%-14s maxJump16=%.3fpx maxJump256=%.3fpx maxDev=%.3fpx maxTheoryDev=%.3fpx maxContrastStep=%.3fx%n",
                name, maxJump16, maxJump256, maxDev, maxTheoryDev, maxContrastRatio);
        if (!worst16.isEmpty()) {
            System.out.println("   worst16: " + worst16);
        }
        if (!worstDev.isEmpty()) {
            System.out.println("   worstDev: " + worstDev);
        }
        if (!worstTheory.isEmpty()) {
            System.out.println("   worstTheory: " + worstTheory);
        }
    }

    /**
     * Theoretical centroid: positive-contrast-weighted world first moment over the faces
     * visible from the seeker (facing cull + foreshortening, mirroring the engine),
     * projected to 16px.
     */
    private static double[] theoryCentroid(SixFaceSignalTexture texture, Vec3d position, double yaw, Vec3d aim) {
        IrSensorProfile profile = IrSensorProfile.gameplayBalancedLwir();
        Matrix3d rotation = yawMatrix(yaw);
        double total = 0.0, wx = 0.0, wy = 0.0, wz = 0.0;
        Vec3d center = SHIP.center();
        for (SensorFace face : SensorFace.values()) {
            Vec3d faceCenterWorld = add(position, rotation.transform(
                    sub(localSurfacePoint(SHIP, face, 0.5, 0.5, 0.0f), center)
            ));
            Vec3d toSeeker = new Vec3d(-faceCenterWorld.x(), -faceCenterWorld.y(), -faceCenterWorld.z());
            double toSeekerLength = Math.sqrt(dot(toSeeker, toSeeker));
            if (toSeekerLength <= 1.0e-6) {
                continue;
            }
            Vec3d normal = rotation.transform(faceNormalLocal(face));
            double foreshortening = dot(normal, new Vec3d(
                    toSeeker.x() / toSeekerLength, toSeeker.y() / toSeekerLength, toSeeker.z() / toSeekerLength
            ));
            if (!(foreshortening > 0.0)) {
                continue;
            }
            FaceSignalTexture faceTexture = texture.face(face);
            for (int v = 0; v < faceTexture.height(); v++) {
                for (int u = 0; u < faceTexture.width(); u++) {
                    double contrast = faceTexture.visibleBandContrastAt(u, v, profile);
                    if (!(contrast > 0.0)) {
                        continue;
                    }
                    double weight = contrast * foreshortening;
                    Vec3d local = localSurfacePoint(
                            SHIP, face, (u + 0.5) / faceTexture.width(), (v + 0.5) / faceTexture.height(),
                            faceTexture.visibleDepthAt(u, v)
                    );
                    Vec3d relative = sub(local, center);
                    Vec3d world = add(position, rotation.transform(relative));
                    total += weight;
                    wx += world.x() * weight;
                    wy += world.y() * weight;
                    wz += world.z() * weight;
                }
            }
        }
        if (!(total > 0.0)) {
            return null;
        }
        Vec3d point = new Vec3d(wx / total, wy / total, wz / total);
        double aimLength = Math.sqrt(dot(aim, aim));
        Vec3d forward = new Vec3d(aim.x() / aimLength, aim.y() / aimLength, aim.z() / aimLength);
        Vec3d upHint = new Vec3d(0.0, 1.0, 0.0);
        Vec3d right = cross(upHint, forward);
        double rightLength = Math.sqrt(dot(right, right));
        right = new Vec3d(right.x() / rightLength, right.y() / rightLength, right.z() / rightLength);
        Vec3d up = cross(forward, right);
        Vec3d offset = sub(point, Vec3d.ZERO);
        double distance = Math.sqrt(dot(offset, offset));
        Vec3d direction = new Vec3d(offset.x() / distance, offset.y() / distance, offset.z() / distance);
        double z = dot(direction, forward);
        if (z <= 0.0) {
            return null;
        }
        double tan = Math.tan(HALF_ANGLE);
        double u = (dot(direction, right) / z / tan + 1.0) * 0.5;
        double v = (1.0 - dot(direction, up) / z / tan) * 0.5;
        return new double[]{u * 16.0, v * 16.0};
    }

    private static Vec3d faceNormalLocal(SensorFace face) {
        return switch (face) {
            case EAST -> new Vec3d(1.0, 0.0, 0.0);
            case WEST -> new Vec3d(-1.0, 0.0, 0.0);
            case UP -> new Vec3d(0.0, 1.0, 0.0);
            case DOWN -> new Vec3d(0.0, -1.0, 0.0);
            case SOUTH -> new Vec3d(0.0, 0.0, 1.0);
            case NORTH -> new Vec3d(0.0, 0.0, -1.0);
        };
    }

    private static ShipRig shipRig(boolean mixed) {
        LodWorld world = new LodWorld("ir-approach-" + mixed, 4.0, () -> {});
        List<ExposedGridFace> faces = mixed ? mixedFaces() : uniformFaces();
        List<SixFaceSignalTexture> lods = SurfaceTextureMapper.mapLods(
                SHIP, faces, List.of(16, 8, 4, 2, 1), new SensorMaterialRegistry()
        );
        PhysicalCubeEntity entity = new PhysicalCubeEntity(
                "ship", PhysicalCubeEntity.Type.PHYSICAL_BODY, SHIP,
                BodyTransformSnapshot.identity(SHIP.center()),
                lods.get(0), faces, lods
        );
        world.putPhysicalEntity(entity);
        return new ShipRig(world, entity.texture(), Vec3d.ZERO, 0.0);
    }

    private static List<ExposedGridFace> uniformFaces() {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (SensorFace face : SensorFace.values()) {
            faces.addAll(skinPatch(face, 0, 16, 0, 16, 420.0));
        }
        return faces;
    }

    /** Hull at 300K, hot engine block on the SOUTH-aft corner, one cold plate at 260K. */
    private static List<ExposedGridFace> mixedFaces() {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (SensorFace face : SensorFace.values()) {
            faces.addAll(skinPatch(face, 0, 16, 0, 16, 300.0));
        }
        faces.addAll(skinPatch(SensorFace.SOUTH, 12, 16, 0, 4, 800.0));
        faces.addAll(skinPatch(SensorFace.SOUTH, 6, 9, 6, 10, 260.0));
        faces.addAll(skinPatch(SensorFace.UP, 13, 16, 0, 16, 500.0));
        return faces;
    }

    /** Flush skin cells for one face region; grid indices refer to a 16x16 face lattice. */
    private static List<ExposedGridFace> skinPatch(
            SensorFace face, int u0, int u1, int v0, int v1, double temperatureKelvin
    ) {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int v = v0; v < v1; v++) {
            for (int u = u0; u < u1; u++) {
                double fu = (u + 0.5) / 16.0;
                double fv = (v + 0.5) / 16.0;
                int bx = (int) Math.floor(SHIP.min().x() + SHIP.sizeX() * fu);
                int by = (int) Math.floor(SHIP.min().y() + SHIP.sizeY() * fv);
                int bz = (int) Math.floor(SHIP.min().z() + SHIP.sizeZ() * fu);
                int bzv = (int) Math.floor(SHIP.min().z() + SHIP.sizeZ() * fv);
                ExposedGridFace cell = switch (face) {
                    case EAST -> new ExposedGridFace(
                            (int) SHIP.max().x() - 1, by, bz, face, temperatureKelvin, 0.0f, true
                    );
                    case WEST -> new ExposedGridFace(
                            (int) SHIP.min().x(), by, bz, face, temperatureKelvin, 0.0f, true
                    );
                    case UP -> new ExposedGridFace(
                            bx, (int) SHIP.max().y() - 1, bzv, face, temperatureKelvin, 0.0f, true
                    );
                    case DOWN -> new ExposedGridFace(
                            bx, (int) SHIP.min().y(), bzv, face, temperatureKelvin, 0.0f, true
                    );
                    case SOUTH -> new ExposedGridFace(
                            bx, by, (int) SHIP.max().z() - 1, face, temperatureKelvin, 0.0f, true
                    );
                    case NORTH -> new ExposedGridFace(
                            bx, by, (int) SHIP.min().z(), face, temperatureKelvin, 0.0f, true
                    );
                };
                faces.add(cell);
            }
        }
        return faces;
    }

    private static IrSeekerFrameQuery query(Vec3d origin, Vec3d aim, int size, int rays, long noiseEpoch) {
        double length = Math.sqrt(dot(aim, aim));
        Vec3d forward = new Vec3d(aim.x() / length, aim.y() / length, aim.z() / length);
        return new IrSeekerFrameQuery(
                "seeker", origin, forward, new Vec3d(0.0, 1.0, 0.0),
                HALF_ANGLE, 4800.0, size, size, 16, 16, rays, "seeker-body", 0.5,
                IrSensorProfile.gameplayBalancedLwir(), noiseEpoch
        );
    }

    private static Matrix3d yawMatrix(double yaw) {
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        return new Matrix3d(cos, 0.0, sin, 0.0, 1.0, 0.0, -sin, 0.0, cos);
    }

    private static Vec3d localSurfacePoint(BodyBounds bounds, SensorFace face, double u, double v, float depth) {
        double depth01 = Math.max(0.0, Math.min(1.0, depth));
        double x = bounds.min().x() + u * bounds.sizeX();
        double y = bounds.min().y() + v * bounds.sizeY();
        double z = bounds.min().z() + v * bounds.sizeZ();
        return switch (face) {
            case EAST -> new Vec3d(bounds.max().x() - depth01 * bounds.sizeX(), y, bounds.min().z() + u * bounds.sizeZ());
            case WEST -> new Vec3d(bounds.min().x() + depth01 * bounds.sizeX(), y, bounds.min().z() + u * bounds.sizeZ());
            case UP -> new Vec3d(x, bounds.max().y() - depth01 * bounds.sizeY(), z);
            case DOWN -> new Vec3d(x, bounds.min().y() + depth01 * bounds.sizeY(), z);
            case SOUTH -> new Vec3d(x, y, bounds.max().z() - depth01 * bounds.sizeZ());
            case NORTH -> new Vec3d(x, y, bounds.min().z() + depth01 * bounds.sizeZ());
        };
    }

    private static Vec3d add(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    private static Vec3d sub(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() - b.x(), a.y() - b.y(), a.z() - b.z());
    }

    private static double dot(Vec3d a, Vec3d b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    private static Vec3d cross(Vec3d a, Vec3d b) {
        return new Vec3d(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x()
        );
    }
}
