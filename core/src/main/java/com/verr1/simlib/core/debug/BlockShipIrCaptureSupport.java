package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.infrared.InfraredRadianceLut;
import com.verr1.simlib.core.infrared.InfraredSeeker;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SurfaceFacePatchBuilder;
import com.verr1.simlib.core.world.LodWorld;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Shared implementation for the source-only block-ship IR capture and theory channels. */
final class BlockShipIrCaptureSupport {
    static final int DEFAULT_RESOLUTION = 1024;
    static final Path DEFAULT_OUTPUT = Paths.get("core", "build", "reports", "block-ship-ir");

    private static final String ENTITY_ID = "block-ship-ir-capture";
    private static final double HALF_FOV_RADIANS = Math.toRadians(24.0);
    private static final double CAMERA_DISTANCE_METERS = 86.0;
    private static final double DEPTH_EPSILON_METERS = 1.0e-4;
    private static final double GEOMETRY_EPSILON = 1.0e-9;
    private static final double DISPLAY_FLOOR = 1.0e-12;
    /** 4×4 independent visibility samples per output pixel (16 rays/pixel). */
    private static final int THEORY_SUBPIXEL_GRID = 4;
    private static final int CONTACT_THUMBNAIL = 240;
    private static final int CONTACT_COLUMNS = 5;
    private static final IrSensorProfile CAPTURE_PROFILE = new IrSensorProfile(
            "block_ship_ir_capture", true, IrBand.LWIR,
            0.0, 0.0,
            240.0, 240.0, 240.0,
            1.0e-3
    );
    private static final SensorMaterialRegistry MATERIALS = new SensorMaterialRegistry();
    private static final float UNIFORM_BACKGROUND = (float) (
            InfraredRadianceLut.relativeRadiance(
                    CAPTURE_PROFILE.skyTemperatureKelvin(), CAPTURE_PROFILE.band()
            ) * CAPTURE_PROFILE.backgroundScale()
    );

    private BlockShipIrCaptureSupport() {
    }

    static Options parseOptions(String[] args) {
        Path output = DEFAULT_OUTPUT;
        int resolution = DEFAULT_RESOLUTION;
        Set<String> selectedViews = new LinkedHashSet<>();
        boolean allowMismatch = false;
        for (String argument : args == null ? new String[0] : args) {
            if (argument.startsWith("--output=")) {
                output = Paths.get(argument.substring("--output=".length())).toAbsolutePath().normalize();
            } else if (argument.startsWith("--resolution=")) {
                resolution = Integer.parseInt(argument.substring("--resolution=".length()));
            } else if (argument.startsWith("--views=")) {
                for (String value : argument.substring("--views=".length()).split(",")) {
                    if (!value.isBlank()) {
                        selectedViews.add(value.trim());
                    }
                }
            } else if (argument.equals("--allowMismatch")) {
                allowMismatch = true;
            } else if (!argument.isBlank()) {
                throw new IllegalArgumentException("Unknown argument: " + argument);
            }
        }
        int clamped = InfraredSeeker.clampResolution(resolution);
        if (clamped != resolution) {
            throw new IllegalArgumentException(
                    "resolution must be in [" + InfraredSeeker.MIN_RESOLUTION + ", "
                            + InfraredSeeker.MAX_RESOLUTION + "]: " + resolution
            );
        }
        List<CaptureView> available = allViews();
        if (!selectedViews.isEmpty()) {
            Set<String> known = available.stream().map(CaptureView::id)
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            Set<String> unknown = new LinkedHashSet<>(selectedViews);
            unknown.removeAll(known);
            if (!unknown.isEmpty()) {
                throw new IllegalArgumentException("Unknown view(s): " + unknown + "; available=" + known);
            }
            available = available.stream().filter(view -> selectedViews.contains(view.id())).toList();
        }
        return new Options(output.toAbsolutePath().normalize(), resolution, available, allowMismatch);
    }

    static ChannelRun runActual(Options options) throws IOException {
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();
        List<CaptureFrame> actual = captureActual(model, options);
        Path directory = options.output().resolve("actual");
        writeChannel(directory, "actual", model, actual, null);
        return new ChannelRun(directory, actual);
    }

    static ChannelRun runTheory(Options options) throws IOException {
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();
        List<CaptureFrame> theory = captureTheory(model, options);
        Path directory = options.output().resolve("theory");
        writeChannel(directory, "theory", model, theory, null);
        return new ChannelRun(directory, theory);
    }

    static ComparisonRun runComparison(Options options) throws IOException {
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();
        List<CaptureFrame> actual = captureActual(model, options);
        List<CaptureFrame> theory = captureTheory(model, options);
        ComparisonRun comparison = compare(model, options, actual, theory);

        Path actualDirectory = options.output().resolve("actual");
        Path theoryDirectory = options.output().resolve("theory");
        Path diffDirectory = options.output().resolve("diff");
        Map<String, DisplayScale> commonScales = new LinkedHashMap<>();
        for (CaptureFrame frame : theory) {
            commonScales.put(frame.view().id(), displayScale(frame));
        }
        writeChannel(actualDirectory, "actual", model, actual, commonScales);
        writeChannel(theoryDirectory, "theory", model, theory, commonScales);
        writeDiffs(diffDirectory, comparison, actual, theory, commonScales);
        writeMismatchSamples(options.output(), actual, theory, commonScales);
        writeComparisonReport(options.output(), model, options, comparison);
        return comparison;
    }

    static ComparisonRun compareInMemory(int resolution, List<String> viewIds) {
        Options options = new Options(
                DEFAULT_OUTPUT, resolution,
                allViews().stream().filter(view -> viewIds.contains(view.id())).toList(),
                true
        );
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();
        return compare(
                model, options,
                captureActual(model, options),
                captureTheory(model, options)
        );
    }

    static List<CaptureView> allViews() {
        List<CaptureView> result = new ArrayList<>(26);
        for (int elevationDegrees : new int[]{-30, 0, 30}) {
            double elevation = Math.toRadians(elevationDegrees);
            for (int azimuthDegrees = 0; azimuthDegrees < 360; azimuthDegrees += 45) {
                double azimuth = Math.toRadians(azimuthDegrees);
                Vec3d outward = normalize(new Vec3d(
                        Math.cos(elevation) * Math.cos(azimuth),
                        Math.sin(elevation),
                        Math.cos(elevation) * Math.sin(azimuth)
                ));
                String id = String.format(
                        Locale.ROOT, "elev_%+03d_az_%03d", elevationDegrees, azimuthDegrees
                ).replace('+', 'p').replace('-', 'm');
                result.add(new CaptureView(id, outward, new Vec3d(0.0, 1.0, 0.0)));
            }
        }
        result.add(new CaptureView(
                "top", new Vec3d(0.0, 1.0, 0.0), new Vec3d(0.0, 0.0, -1.0)
        ));
        result.add(new CaptureView(
                "bottom", new Vec3d(0.0, -1.0, 0.0), new Vec3d(0.0, 0.0, 1.0)
        ));
        return List.copyOf(result);
    }

    private static List<CaptureFrame> captureActual(
            VsStyleBlockShipDemo.Model model,
            Options options
    ) {
        LodWorld world = new LodWorld("block-ship-ir-capture", 4.0, () -> {
        });
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                ENTITY_ID, model.bounds(), model.exposedFaces(), 64
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                ENTITY_ID, Vec3d.ZERO, Matrix3d.IDENTITY
        ));
        InfraredSeeker seeker = new InfraredSeeker(
                "block-ship-ir-capture", options.resolution(), CAPTURE_PROFILE
        );
        List<CaptureFrame> frames = new ArrayList<>(options.views().size());
        for (CaptureView view : options.views()) {
            Camera camera = Camera.from(view, options.resolution());
            long started = System.nanoTime();
            IrSeekerFrameResult result = world.queryIrSeekerFrame(seeker.query(
                    camera.origin(), camera.forward(), camera.up(),
                    HALF_FOV_RADIANS, CAMERA_DISTANCE_METERS * 3.0,
                    4, 16, "capture-camera", 0.5, 0L
            ));
            long elapsed = System.nanoTime() - started;
            if (result.width() != options.resolution() || result.height() != options.resolution()) {
                throw new IllegalStateException(
                        "actual IR frame was clamped to " + result.width() + "x" + result.height()
                );
            }
            if (result.occlusionRaysUsed() != options.resolution() * options.resolution()) {
                throw new IllegalStateException(
                        "actual IR frame is not fully sampled: " + result.occlusionRaysUsed()
                );
            }
            System.out.println("actual view=" + view.id()
                    + " maintenance=" + result.diagnostics().targetMaintenanceHits()
                    + "/" + result.diagnostics().targetMaintenanceRays()
                    + " targetPixels=" + result.samplesProjected()
                    + " elapsedMs=" + format(elapsed / 1_000_000.0));
            frames.add(new CaptureFrame(
                    view, result.width(), result.height(),
                    result.radiance(), result.background(), null, elapsed
            ));
        }
        return List.copyOf(frames);
    }

    /**
     * Independent ground-truth channel. It consumes each six-neighbour block face directly;
     * it deliberately does not call the bounding-box texture mapper, patch builder, or IR
     * frame engine. Unit quads are projected and depth-tested one by one, so a patch that
     * bridges air or lands on the wrong plane necessarily disagrees with this image.
     */
    private static List<CaptureFrame> captureTheory(
            VsStyleBlockShipDemo.Model model,
            Options options
    ) {
        List<ExposedGridFace> faces = model.exposedFaces().stream()
                .filter(ExposedGridFace::exposed)
                .filter(face -> face.areaSquareMeters() > 0.0)
                .sorted(Comparator
                        .comparing(ExposedGridFace::face)
                        .thenComparingDouble(BlockShipIrCaptureSupport::theoreticalPlane)
                        .thenComparingInt(BlockShipIrCaptureSupport::theoreticalU)
                        .thenComparingInt(BlockShipIrCaptureSupport::theoreticalV))
                .toList();
        List<CaptureFrame> result = new ArrayList<>(options.views().size());
        for (CaptureView view : options.views()) {
            long started = System.nanoTime();
            Camera camera = Camera.from(view, options.resolution());
            int pixels = options.resolution() * options.resolution();
            int samplesPerPixel = THEORY_SUBPIXEL_GRID * THEORY_SUBPIXEL_GRID;
            double[] sampleDepth = new double[pixels * samplesPerPixel];
            float[] sampleContrast = new float[pixels * samplesPerPixel];
            Arrays.fill(sampleDepth, Double.POSITIVE_INFINITY);
            Vec3d localCenter = model.bounds().center();
            for (ExposedGridFace face : faces) {
                Vec3d normal = faceNormal(face.face());
                Vec3d faceCenter = theoreticalFaceCenter(face, localCenter);
                if (dot(normal, subtract(camera.origin(), faceCenter)) <= GEOMETRY_EPSILON) {
                    continue;
                }
                Vec3d[] corners = theoreticalFaceCorners(face, localCenter);
                ScreenPolygon polygon = camera.project(corners);
                if (polygon == null || !polygon.overlaps(options.resolution(), options.resolution())) {
                    continue;
                }
                SensorMaterialProfile material = MATERIALS.get(face.materialId());
                double emissivity = material.lwirEmissivity();
                double blackbody = InfraredThermalModel.relativeRadiance(
                        face.temperatureKelvin(), CAPTURE_PROFILE.band()
                ) * InfraredThermalModel.signalScale(CAPTURE_PROFILE);
                double opacity = 1.0 - material.infraredTransmission();
                // Independent opaque-grey theory: only explicitly declared transmission
                // can carry the rear scene through the face. The capture environment is
                // uniform, so the diffuse reflected term equals UNIFORM_BACKGROUND.
                double faceContrast = opacity * emissivity
                        * (blackbody - UNIFORM_BACKGROUND);
                if (!(faceContrast > 0.0) || !Double.isFinite(faceContrast)) {
                    continue;
                }
                rasterizeTheoryFace(
                        camera, polygon, faceCenter, normal, faceContrast,
                        sampleContrast, sampleDepth
                );
            }
            float[] radiance = new float[pixels];
            float[] background = new float[pixels];
            float[] coverage = new float[pixels];
            Arrays.fill(background, UNIFORM_BACKGROUND);
            for (int pixel = 0; pixel < pixels; pixel++) {
                int offset = pixel * samplesPerPixel;
                int covered = 0;
                double contrast = 0.0;
                for (int sample = 0; sample < samplesPerPixel; sample++) {
                    if (Double.isFinite(sampleDepth[offset + sample])) {
                        covered++;
                        contrast += sampleContrast[offset + sample];
                    }
                }
                coverage[pixel] = covered / (float) samplesPerPixel;
                radiance[pixel] = finiteFloat(
                        UNIFORM_BACKGROUND + contrast / samplesPerPixel
                );
            }
            result.add(new CaptureFrame(
                    view, options.resolution(), options.resolution(),
                    radiance, background, coverage, System.nanoTime() - started
            ));
        }
        return List.copyOf(result);
    }

    private static void rasterizeTheoryFace(
            Camera camera,
            ScreenPolygon polygon,
            Vec3d planePoint,
            Vec3d planeNormal,
            double faceContrast,
            float[] sampleContrast,
            double[] sampleDepth
    ) {
        int resolution = camera.resolution();
        int samplesPerPixel = THEORY_SUBPIXEL_GRID * THEORY_SUBPIXEL_GRID;
        int minX = Math.max(0, (int) Math.floor(polygon.minX()));
        int minY = Math.max(0, (int) Math.floor(polygon.minY()));
        int maxX = Math.min(resolution - 1, (int) Math.ceil(polygon.maxX()) - 1);
        int maxY = Math.min(resolution - 1, (int) Math.ceil(polygon.maxY()) - 1);
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                int pixelSampleOffset = (y * resolution + x) * samplesPerPixel;
                for (int sampleY = 0; sampleY < THEORY_SUBPIXEL_GRID; sampleY++) {
                    double screenY = y + (sampleY + 0.5) / THEORY_SUBPIXEL_GRID;
                    for (int sampleX = 0; sampleX < THEORY_SUBPIXEL_GRID; sampleX++) {
                        double screenX = x + (sampleX + 0.5) / THEORY_SUBPIXEL_GRID;
                        if (!polygon.contains(screenX, screenY)) {
                            continue;
                        }
                        Vec3d ray = camera.rayDirection(screenX, screenY);
                        double denominator = dot(planeNormal, ray);
                        if (Math.abs(denominator) <= GEOMETRY_EPSILON) {
                            continue;
                        }
                        double faceDepth = dot(
                                planeNormal, subtract(planePoint, camera.origin())
                        ) / denominator;
                        if (!(faceDepth > 0.0) || !Double.isFinite(faceDepth)) {
                            continue;
                        }
                        int sample = pixelSampleOffset
                                + sampleY * THEORY_SUBPIXEL_GRID + sampleX;
                        if (faceDepth < sampleDepth[sample] - DEPTH_EPSILON_METERS) {
                            sampleDepth[sample] = faceDepth;
                            sampleContrast[sample] = finiteFloat(faceContrast);
                        }
                    }
                }
            }
        }
    }

    private static ComparisonRun compare(
            VsStyleBlockShipDemo.Model model,
            Options options,
            List<CaptureFrame> actual,
            List<CaptureFrame> theory
    ) {
        if (actual.size() != theory.size()) {
            throw new IllegalArgumentException("actual/theory view count differs");
        }
        List<ViewComparison> views = new ArrayList<>(actual.size());
        long actualOnly = 0;
        long theoryOnly = 0;
        long darkInterior = 0;
        long negative = 0;
        long interiorMismatch = 0;
        long colorMismatch = 0;
        double squaredError = 0.0;
        long comparedPixels = 0;
        double maximumNormalizedError = 0.0;
        for (int viewIndex = 0; viewIndex < actual.size(); viewIndex++) {
            CaptureFrame actualFrame = actual.get(viewIndex);
            CaptureFrame theoryFrame = theory.get(viewIndex);
            if (!actualFrame.view().id().equals(theoryFrame.view().id())) {
                throw new IllegalArgumentException("actual/theory view order differs");
            }
            DisplayScale displayScale = displayScale(theoryFrame);
            double maskEpsilon = Math.max(DISPLAY_FLOOR, displayScale.targetScale() * 1.0e-6);
            double errorTolerance = Math.max(2.0e-10, displayScale.targetScale() * 5.0e-5);
            long viewActualOnly = 0;
            long viewTheoryOnly = 0;
            long viewDarkInterior = 0;
            long viewNegative = 0;
            long viewInteriorMismatch = 0;
            long viewColorMismatch = 0;
            double viewSquaredError = 0.0;
            long viewCompared = 0;
            double viewMaxError = 0.0;
            for (int pixel = 0; pixel < actualFrame.radiance().length; pixel++) {
                double actualContrast = actualFrame.radiance()[pixel]
                        - actualFrame.background()[pixel];
                double theoryContrast = theoryFrame.radiance()[pixel]
                        - theoryFrame.background()[pixel];
                boolean actualSurface = actualContrast > maskEpsilon;
                boolean theorySurface = theoryContrast > maskEpsilon;
                if (actualSurface && !theorySurface) {
                    viewActualOnly++;
                } else if (theorySurface && !actualSurface) {
                    viewTheoryOnly++;
                }
                if (actualContrast < -maskEpsilon) {
                    viewNegative++;
                }
                boolean interior = theoryFrame.coverage() != null
                        && theoryFrame.coverage()[pixel] >= 0.999f
                        && theorySurface;
                double error = Math.abs(actualContrast - theoryContrast);
                if (interior && !actualSurface) {
                    viewDarkInterior++;
                }
                if (interior && error > errorTolerance) {
                    viewInteriorMismatch++;
                }
                if (actualSurface || theorySurface) {
                    double normalized = error / Math.max(displayScale.targetScale(), DISPLAY_FLOOR);
                    viewSquaredError += normalized * normalized;
                    viewCompared++;
                    viewMaxError = Math.max(viewMaxError, normalized);
                    int actualRgb = thermalRgb(actualContrast / displayScale.targetScale());
                    int theoryRgb = thermalRgb(theoryContrast / displayScale.targetScale());
                    if (maximumChannelDelta(actualRgb, theoryRgb) > 1) {
                        viewColorMismatch++;
                    }
                }
            }
            double rmse = viewCompared == 0 ? 0.0
                    : Math.sqrt(viewSquaredError / viewCompared);
            boolean pass = viewActualOnly == 0
                    && viewTheoryOnly == 0
                    && viewDarkInterior == 0
                    && viewNegative == 0
                    && viewInteriorMismatch == 0
                    && rmse <= 1.0e-4;
            views.add(new ViewComparison(
                    actualFrame.view().id(), pass,
                    viewActualOnly, viewTheoryOnly, viewDarkInterior, viewNegative,
                    viewInteriorMismatch, viewColorMismatch, viewCompared,
                    rmse, viewMaxError,
                    actualFrame.elapsedNanos(), theoryFrame.elapsedNanos(),
                    displayScale.targetScale()
            ));
            actualOnly += viewActualOnly;
            theoryOnly += viewTheoryOnly;
            darkInterior += viewDarkInterior;
            negative += viewNegative;
            interiorMismatch += viewInteriorMismatch;
            colorMismatch += viewColorMismatch;
            squaredError += viewSquaredError;
            comparedPixels += viewCompared;
            maximumNormalizedError = Math.max(maximumNormalizedError, viewMaxError);
        }
        double rmse = comparedPixels == 0 ? 0.0 : Math.sqrt(squaredError / comparedPixels);
        boolean pass = views.stream().allMatch(ViewComparison::pass);
        return new ComparisonRun(
                pass, model.exposedFaces().size(),
                SurfaceFacePatchBuilder.build(model.bounds(), model.exposedFaces()).size(),
                actualOnly, theoryOnly, darkInterior, negative,
                interiorMismatch, colorMismatch, comparedPixels,
                rmse, maximumNormalizedError,
                List.copyOf(views)
        );
    }

    private static void writeChannel(
            Path directory,
            String channel,
            VsStyleBlockShipDemo.Model model,
            List<CaptureFrame> frames,
            Map<String, DisplayScale> scales
    ) throws IOException {
        Files.createDirectories(directory);
        List<LabeledImage> images = new ArrayList<>(frames.size());
        for (CaptureFrame frame : frames) {
            DisplayScale scale = scales == null
                    ? displayScale(frame)
                    : scales.get(frame.view().id());
            BufferedImage image = thermalImage(frame, scale);
            Path file = directory.resolve(frame.view().id() + ".png");
            ImageIO.write(image, "png", file.toFile());
            images.add(new LabeledImage(frame.view().id(), image));
        }
        ImageIO.write(contactSheet(images), "png", directory.resolve("contact-sheet.png").toFile());
        StringBuilder json = new StringBuilder(1024);
        json.append("{\n")
                .append("  \"format\":\"simlib-block-ship-ir-channel-1\",\n")
                .append("  \"channel\":\"").append(channel).append("\",\n")
                .append("  \"resolution\":").append(frames.isEmpty() ? 0 : frames.get(0).width()).append(",\n")
                .append("  \"views\":").append(frames.size()).append(",\n")
                .append("  \"theoreticalFaces\":").append(model.surfaceAudit().theoreticalFaces()).append(",\n")
                .append("  \"submittedFaces\":").append(model.exposedFaces().size()).append(",\n")
                .append("  \"frames\":[\n");
        for (int index = 0; index < frames.size(); index++) {
            CaptureFrame frame = frames.get(index);
            if (index > 0) {
                json.append(",\n");
            }
            json.append("    {\"view\":\"").append(frame.view().id())
                    .append("\",\"elapsedMillis\":")
                    .append(format(frame.elapsedNanos() / 1_000_000.0)).append('}');
        }
        json.append("\n  ]\n}\n");
        Files.writeString(directory.resolve("manifest.json"), json.toString());
    }

    private static void writeDiffs(
            Path directory,
            ComparisonRun comparison,
            List<CaptureFrame> actual,
            List<CaptureFrame> theory,
            Map<String, DisplayScale> scales
    ) throws IOException {
        Files.createDirectories(directory);
        List<LabeledImage> images = new ArrayList<>(actual.size());
        for (int index = 0; index < actual.size(); index++) {
            CaptureFrame actualFrame = actual.get(index);
            CaptureFrame theoryFrame = theory.get(index);
            ViewComparison metrics = comparison.views().get(index);
            BufferedImage image = diffImage(
                    actualFrame, theoryFrame, scales.get(actualFrame.view().id())
            );
            String label = actualFrame.view().id() + (metrics.pass() ? " PASS" : " FAIL");
            Path file = directory.resolve(actualFrame.view().id() + ".png");
            ImageIO.write(image, "png", file.toFile());
            images.add(new LabeledImage(label, image));
        }
        ImageIO.write(contactSheet(images), "png", directory.resolve("contact-sheet.png").toFile());
    }

    private static void writeComparisonReport(
            Path directory,
            VsStyleBlockShipDemo.Model model,
            Options options,
            ComparisonRun report
    ) throws IOException {
        Files.createDirectories(directory);
        StringBuilder json = new StringBuilder(8192);
        json.append("{\n")
                .append("  \"format\":\"simlib-block-ship-ir-comparison-1\",\n")
                .append("  \"pass\":").append(report.pass()).append(",\n")
                .append("  \"resolution\":").append(options.resolution()).append(",\n")
                .append("  \"viewCount\":").append(report.views().size()).append(",\n")
                .append("  \"blockCount\":").append(model.blockCount()).append(",\n")
                .append("  \"theoreticalFaces\":").append(model.surfaceAudit().theoreticalFaces()).append(",\n")
                .append("  \"submittedFaces\":").append(report.theoreticalFaces()).append(",\n")
                .append("  \"surfacePatches\":").append(report.surfacePatches()).append(",\n")
                .append("  \"actualOnlyPixels\":").append(report.actualOnlyPixels()).append(",\n")
                .append("  \"theoryOnlyPixels\":").append(report.theoryOnlyPixels()).append(",\n")
                .append("  \"darkInteriorPixels\":").append(report.darkInteriorPixels()).append(",\n")
                .append("  \"negativeContrastPixels\":").append(report.negativeContrastPixels()).append(",\n")
                .append("  \"interiorRadianceMismatchPixels\":")
                .append(report.interiorRadianceMismatchPixels()).append(",\n")
                .append("  \"displayColorMismatchPixels\":")
                .append(report.displayColorMismatchPixels()).append(",\n")
                .append("  \"comparedSurfacePixels\":").append(report.comparedSurfacePixels()).append(",\n")
                .append("  \"normalizedRmse\":").append(format(report.normalizedRmse())).append(",\n")
                .append("  \"maximumNormalizedError\":")
                .append(format(report.maximumNormalizedError())).append(",\n")
                .append("  \"views\":[\n");
        for (int index = 0; index < report.views().size(); index++) {
            ViewComparison view = report.views().get(index);
            if (index > 0) {
                json.append(",\n");
            }
            json.append("    {\"view\":\"").append(view.view()).append("\"")
                    .append(",\"pass\":").append(view.pass())
                    .append(",\"actualOnlyPixels\":").append(view.actualOnlyPixels())
                    .append(",\"theoryOnlyPixels\":").append(view.theoryOnlyPixels())
                    .append(",\"darkInteriorPixels\":").append(view.darkInteriorPixels())
                    .append(",\"negativeContrastPixels\":").append(view.negativeContrastPixels())
                    .append(",\"interiorRadianceMismatchPixels\":")
                    .append(view.interiorRadianceMismatchPixels())
                    .append(",\"displayColorMismatchPixels\":")
                    .append(view.displayColorMismatchPixels())
                    .append(",\"comparedSurfacePixels\":").append(view.comparedSurfacePixels())
                    .append(",\"normalizedRmse\":").append(format(view.normalizedRmse()))
                    .append(",\"maximumNormalizedError\":")
                    .append(format(view.maximumNormalizedError()))
                    .append(",\"actualMillis\":")
                    .append(format(view.actualNanos() / 1_000_000.0))
                    .append(",\"theoryMillis\":")
                    .append(format(view.theoryNanos() / 1_000_000.0))
                    .append(",\"displayScale\":").append(format(view.displayScale()))
                    .append('}');
        }
        json.append("\n  ]\n}\n");
        Files.writeString(directory.resolve("comparison.json"), json.toString());

        String summary = "block ship IR comparison\n"
                + "pass=" + report.pass() + "\n"
                + "resolution=" + options.resolution() + "x" + options.resolution() + "\n"
                + "views=" + report.views().size() + "\n"
                + "theoreticalFaces=" + model.surfaceAudit().theoreticalFaces() + "\n"
                + "submittedFaces=" + report.theoreticalFaces() + "\n"
                + "surfacePatches=" + report.surfacePatches() + "\n"
                + "actualOnlyPixels=" + report.actualOnlyPixels() + "\n"
                + "theoryOnlyPixels=" + report.theoryOnlyPixels() + "\n"
                + "darkInteriorPixels=" + report.darkInteriorPixels() + "\n"
                + "negativeContrastPixels=" + report.negativeContrastPixels() + "\n"
                + "interiorRadianceMismatchPixels=" + report.interiorRadianceMismatchPixels() + "\n"
                + "displayColorMismatchPixels=" + report.displayColorMismatchPixels() + "\n"
                + "normalizedRmse=" + format(report.normalizedRmse()) + "\n"
                + "maximumNormalizedError=" + format(report.maximumNormalizedError()) + "\n";
        Files.writeString(directory.resolve("summary.txt"), summary);
    }

    private static void writeMismatchSamples(
            Path directory,
            List<CaptureFrame> actual,
            List<CaptureFrame> theory,
            Map<String, DisplayScale> scales
    ) throws IOException {
        StringBuilder csv = new StringBuilder(1 << 20);
        csv.append("view,x,y,coverage,actualContrast,theoryContrast,ratio,normalizedError\n");
        int written = 0;
        for (int viewIndex = 0; viewIndex < actual.size() && written < 50_000; viewIndex++) {
            CaptureFrame actualFrame = actual.get(viewIndex);
            CaptureFrame theoryFrame = theory.get(viewIndex);
            double scale = scales.get(actualFrame.view().id()).targetScale();
            double tolerance = Math.max(2.0e-10, scale * 5.0e-5);
            for (int pixel = 0; pixel < actualFrame.radiance().length && written < 50_000; pixel++) {
                double actualContrast = actualFrame.radiance()[pixel]
                        - actualFrame.background()[pixel];
                double theoryContrast = theoryFrame.radiance()[pixel]
                        - theoryFrame.background()[pixel];
                double error = Math.abs(actualContrast - theoryContrast);
                if (error <= tolerance) {
                    continue;
                }
                double ratio = theoryContrast > DISPLAY_FLOOR
                        ? actualContrast / theoryContrast : Double.NaN;
                csv.append(actualFrame.view().id()).append(',')
                        .append(pixel % actualFrame.width()).append(',')
                        .append(pixel / actualFrame.width()).append(',')
                        .append(format(theoryFrame.coverage() == null
                                ? Double.NaN : theoryFrame.coverage()[pixel])).append(',')
                        .append(format(actualContrast)).append(',')
                        .append(format(theoryContrast)).append(',')
                        .append(format(ratio)).append(',')
                        .append(format(error / Math.max(scale, DISPLAY_FLOOR))).append('\n');
                written++;
            }
        }
        Files.writeString(directory.resolve("mismatch-samples.csv"), csv.toString());
    }

    private static BufferedImage thermalImage(CaptureFrame frame, DisplayScale scale) {
        BufferedImage image = new BufferedImage(frame.width(), frame.height(), BufferedImage.TYPE_INT_RGB);
        double threshold = Math.max(DISPLAY_FLOOR, scale.targetScale() * 1.0e-6);
        for (int pixel = 0; pixel < frame.radiance().length; pixel++) {
            double contrast = frame.radiance()[pixel] - frame.background()[pixel];
            int color = contrast > threshold
                    ? thermalRgb(contrast / scale.targetScale())
                    : 0xFFFFFF;
            image.setRGB(pixel % frame.width(), pixel / frame.width(), color);
        }
        return image;
    }

    private static BufferedImage diffImage(
            CaptureFrame actual,
            CaptureFrame theory,
            DisplayScale scale
    ) {
        BufferedImage image = new BufferedImage(actual.width(), actual.height(), BufferedImage.TYPE_INT_RGB);
        double threshold = Math.max(DISPLAY_FLOOR, scale.targetScale() * 1.0e-6);
        double errorTolerance = Math.max(2.0e-10, scale.targetScale() * 5.0e-5);
        for (int pixel = 0; pixel < actual.radiance().length; pixel++) {
            double actualContrast = actual.radiance()[pixel] - actual.background()[pixel];
            double theoryContrast = theory.radiance()[pixel] - theory.background()[pixel];
            boolean actualSurface = actualContrast > threshold;
            boolean theorySurface = theoryContrast > threshold;
            int color;
            if (actualContrast < -threshold) {
                color = 0xFFD400;
            } else if (actualSurface && !theorySurface) {
                color = 0xFF3030;
            } else if (theorySurface && !actualSurface) {
                color = 0x287CFF;
            } else if (!actualSurface) {
                color = 0xFFFFFF;
            } else if (Math.abs(actualContrast - theoryContrast) > errorTolerance) {
                color = 0xE43DFF;
            } else {
                color = 0x20B45A;
            }
            image.setRGB(pixel % actual.width(), pixel / actual.width(), color);
        }
        return image;
    }

    private static DisplayScale displayScale(CaptureFrame frame) {
        double[] positive = new double[frame.radiance().length];
        int count = 0;
        double peak = 0.0;
        for (int pixel = 0; pixel < frame.radiance().length; pixel++) {
            double contrast = frame.radiance()[pixel] - frame.background()[pixel];
            if (contrast > DISPLAY_FLOOR) {
                positive[count++] = contrast;
                peak = Math.max(peak, contrast);
            }
        }
        if (count == 0) {
            return new DisplayScale(DISPLAY_FLOOR, 0.0);
        }
        Arrays.sort(positive, 0, count);
        double percentile70 = positive[Math.min(count - 1, (int) Math.floor(count * 0.70))];
        return new DisplayScale(
                Math.max(DISPLAY_FLOOR, Math.max(percentile70, peak * 0.02)),
                peak
        );
    }

    private static BufferedImage contactSheet(List<LabeledImage> source) {
        int rows = Math.max(1, (source.size() + CONTACT_COLUMNS - 1) / CONTACT_COLUMNS);
        int cellHeight = CONTACT_THUMBNAIL + 24;
        BufferedImage result = new BufferedImage(
                CONTACT_COLUMNS * CONTACT_THUMBNAIL,
                rows * cellHeight,
                BufferedImage.TYPE_INT_RGB
        );
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.setColor(new Color(20, 24, 30));
            graphics.fillRect(0, 0, result.getWidth(), result.getHeight());
            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR
            );
            graphics.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
            for (int index = 0; index < source.size(); index++) {
                int column = index % CONTACT_COLUMNS;
                int row = index / CONTACT_COLUMNS;
                int x = column * CONTACT_THUMBNAIL;
                int y = row * cellHeight;
                LabeledImage item = source.get(index);
                graphics.drawImage(
                        item.image(), x, y, CONTACT_THUMBNAIL, CONTACT_THUMBNAIL, null
                );
                graphics.setColor(Color.WHITE);
                graphics.drawString(item.label(), x + 5, y + CONTACT_THUMBNAIL + 17);
            }
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private static int thermalRgb(double normalized) {
        double value = Math.max(0.0, Math.min(1.0, normalized));
        int red = (int) Math.round(12.0 + 243.0 * Math.min(1.0, value * 1.45));
        int green = (int) Math.round(
                18.0 + 210.0 * Math.max(0.0, Math.min(1.0, (value - 0.18) * 1.55))
        );
        int blue = (int) Math.round(
                28.0 + 90.0 * Math.max(0.0, Math.min(1.0, (value - 0.65) * 2.8))
        );
        return (red << 16) | (green << 8) | blue;
    }

    private static int maximumChannelDelta(int left, int right) {
        int red = Math.abs(((left >> 16) & 0xff) - ((right >> 16) & 0xff));
        int green = Math.abs(((left >> 8) & 0xff) - ((right >> 8) & 0xff));
        int blue = Math.abs((left & 0xff) - (right & 0xff));
        return Math.max(red, Math.max(green, blue));
    }

    private static Vec3d[] theoreticalFaceCorners(ExposedGridFace face, Vec3d center) {
        double x0 = face.blockX() - center.x();
        double x1 = x0 + 1.0;
        double y0 = face.blockY() - center.y();
        double y1 = y0 + 1.0;
        double z0 = face.blockZ() - center.z();
        double z1 = z0 + 1.0;
        return switch (face.face()) {
            case EAST -> new Vec3d[]{
                    new Vec3d(x1, y0, z0), new Vec3d(x1, y1, z0),
                    new Vec3d(x1, y1, z1), new Vec3d(x1, y0, z1)
            };
            case WEST -> new Vec3d[]{
                    new Vec3d(x0, y0, z0), new Vec3d(x0, y0, z1),
                    new Vec3d(x0, y1, z1), new Vec3d(x0, y1, z0)
            };
            case UP -> new Vec3d[]{
                    new Vec3d(x0, y1, z0), new Vec3d(x1, y1, z0),
                    new Vec3d(x1, y1, z1), new Vec3d(x0, y1, z1)
            };
            case DOWN -> new Vec3d[]{
                    new Vec3d(x0, y0, z0), new Vec3d(x0, y0, z1),
                    new Vec3d(x1, y0, z1), new Vec3d(x1, y0, z0)
            };
            case SOUTH -> new Vec3d[]{
                    new Vec3d(x0, y0, z1), new Vec3d(x1, y0, z1),
                    new Vec3d(x1, y1, z1), new Vec3d(x0, y1, z1)
            };
            case NORTH -> new Vec3d[]{
                    new Vec3d(x0, y0, z0), new Vec3d(x0, y1, z0),
                    new Vec3d(x1, y1, z0), new Vec3d(x1, y0, z0)
            };
        };
    }

    private static Vec3d theoreticalFaceCenter(ExposedGridFace face, Vec3d center) {
        double x = face.blockX() + 0.5 - center.x();
        double y = face.blockY() + 0.5 - center.y();
        double z = face.blockZ() + 0.5 - center.z();
        return switch (face.face()) {
            case EAST -> new Vec3d(x + 0.5, y, z);
            case WEST -> new Vec3d(x - 0.5, y, z);
            case UP -> new Vec3d(x, y + 0.5, z);
            case DOWN -> new Vec3d(x, y - 0.5, z);
            case SOUTH -> new Vec3d(x, y, z + 0.5);
            case NORTH -> new Vec3d(x, y, z - 0.5);
        };
    }

    private static double theoreticalPlane(ExposedGridFace face) {
        return switch (face.face()) {
            case EAST -> face.blockX() + 1.0;
            case WEST -> face.blockX();
            case UP -> face.blockY() + 1.0;
            case DOWN -> face.blockY();
            case SOUTH -> face.blockZ() + 1.0;
            case NORTH -> face.blockZ();
        };
    }

    private static int theoreticalU(ExposedGridFace face) {
        return switch (face.face()) {
            case EAST, WEST -> face.blockZ();
            case UP, DOWN, SOUTH, NORTH -> face.blockX();
        };
    }

    private static int theoreticalV(ExposedGridFace face) {
        return switch (face.face()) {
            case EAST, WEST, SOUTH, NORTH -> face.blockY();
            case UP, DOWN -> face.blockZ();
        };
    }

    private static Vec3d faceNormal(SensorFace face) {
        return switch (face) {
            case EAST -> new Vec3d(1.0, 0.0, 0.0);
            case WEST -> new Vec3d(-1.0, 0.0, 0.0);
            case UP -> new Vec3d(0.0, 1.0, 0.0);
            case DOWN -> new Vec3d(0.0, -1.0, 0.0);
            case SOUTH -> new Vec3d(0.0, 0.0, 1.0);
            case NORTH -> new Vec3d(0.0, 0.0, -1.0);
        };
    }

    private static float finiteFloat(double value) {
        return !Double.isFinite(value) || value <= 0.0
                ? 0.0f
                : (float) Math.min(Float.MAX_VALUE, value);
    }

    private static String format(double value) {
        if (!Double.isFinite(value)) {
            return "null";
        }
        return String.format(Locale.ROOT, "%.9g", value);
    }

    private static Vec3d normalize(Vec3d value) {
        double length = Math.sqrt(dot(value, value));
        if (!(length > GEOMETRY_EPSILON)) {
            throw new IllegalArgumentException("zero-length vector");
        }
        return scale(value, 1.0 / length);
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

    private static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    private static Vec3d scale(Vec3d value, double factor) {
        return new Vec3d(value.x() * factor, value.y() * factor, value.z() * factor);
    }

    record Options(
            Path output,
            int resolution,
            List<CaptureView> views,
            boolean allowMismatch
    ) {
        Options {
            views = List.copyOf(views);
        }
    }

    record CaptureView(String id, Vec3d outward, Vec3d upHint) {
    }

    record CaptureFrame(
            CaptureView view,
            int width,
            int height,
            float[] radiance,
            float[] background,
            float[] coverage,
            long elapsedNanos
    ) {
    }

    record ChannelRun(Path directory, List<CaptureFrame> frames) {
    }

    record ViewComparison(
            String view,
            boolean pass,
            long actualOnlyPixels,
            long theoryOnlyPixels,
            long darkInteriorPixels,
            long negativeContrastPixels,
            long interiorRadianceMismatchPixels,
            long displayColorMismatchPixels,
            long comparedSurfacePixels,
            double normalizedRmse,
            double maximumNormalizedError,
            long actualNanos,
            long theoryNanos,
            double displayScale
    ) {
    }

    record ComparisonRun(
            boolean pass,
            int theoreticalFaces,
            int surfacePatches,
            long actualOnlyPixels,
            long theoryOnlyPixels,
            long darkInteriorPixels,
            long negativeContrastPixels,
            long interiorRadianceMismatchPixels,
            long displayColorMismatchPixels,
            long comparedSurfacePixels,
            double normalizedRmse,
            double maximumNormalizedError,
            List<ViewComparison> views
    ) {
    }

    private record DisplayScale(double targetScale, double peakContrast) {
    }

    private record LabeledImage(String label, BufferedImage image) {
    }

    private record Camera(
            int resolution,
            Vec3d origin,
            Vec3d forward,
            Vec3d right,
            Vec3d up,
            double tanHalfAngle
    ) {
        static Camera from(CaptureView view, int resolution) {
            Vec3d outward = normalize(view.outward());
            Vec3d forward = scale(outward, -1.0);
            Vec3d right = cross(normalize(view.upHint()), forward);
            if (dot(right, right) <= GEOMETRY_EPSILON) {
                right = cross(new Vec3d(1.0, 0.0, 0.0), forward);
            }
            right = normalize(right);
            Vec3d up = normalize(cross(forward, right));
            return new Camera(
                    resolution,
                    scale(outward, CAMERA_DISTANCE_METERS),
                    forward, right, up, Math.tan(HALF_FOV_RADIANS)
            );
        }

        Vec3d rayDirection(double pixelX, double pixelY) {
            double screenX = (pixelX / resolution * 2.0 - 1.0) * tanHalfAngle;
            double screenY = (1.0 - pixelY / resolution * 2.0) * tanHalfAngle;
            return normalize(add(forward, add(scale(right, screenX), scale(up, screenY))));
        }

        ScreenPolygon project(Vec3d[] points) {
            double[] x = new double[points.length];
            double[] y = new double[points.length];
            for (int index = 0; index < points.length; index++) {
                Vec3d relative = subtract(points[index], origin);
                double cameraX = dot(relative, right);
                double cameraY = dot(relative, up);
                double cameraZ = dot(relative, forward);
                if (!(cameraZ > GEOMETRY_EPSILON)) {
                    return null;
                }
                x[index] = (cameraX / cameraZ / tanHalfAngle + 1.0) * 0.5 * resolution;
                y[index] = (1.0 - cameraY / cameraZ / tanHalfAngle) * 0.5 * resolution;
            }
            return new ScreenPolygon(x, y);
        }
    }

    private static final class ScreenPolygon {
        private final double[] x;
        private final double[] y;
        private final double minX;
        private final double minY;
        private final double maxX;
        private final double maxY;

        private ScreenPolygon(double[] x, double[] y) {
            this.x = x;
            this.y = y;
            double nextMinX = Double.POSITIVE_INFINITY;
            double nextMinY = Double.POSITIVE_INFINITY;
            double nextMaxX = Double.NEGATIVE_INFINITY;
            double nextMaxY = Double.NEGATIVE_INFINITY;
            for (int index = 0; index < x.length; index++) {
                nextMinX = Math.min(nextMinX, x[index]);
                nextMinY = Math.min(nextMinY, y[index]);
                nextMaxX = Math.max(nextMaxX, x[index]);
                nextMaxY = Math.max(nextMaxY, y[index]);
            }
            minX = nextMinX;
            minY = nextMinY;
            maxX = nextMaxX;
            maxY = nextMaxY;
        }

        double minX() {
            return minX;
        }

        double minY() {
            return minY;
        }

        double maxX() {
            return maxX;
        }

        double maxY() {
            return maxY;
        }

        boolean overlaps(int width, int height) {
            return maxX > 0.0 && minX < width && maxY > 0.0 && minY < height;
        }

        boolean contains(double pointX, double pointY) {
            double sign = 0.0;
            for (int index = 0; index < x.length; index++) {
                int next = (index + 1) % x.length;
                double cross = (x[next] - x[index]) * (pointY - y[index])
                        - (y[next] - y[index]) * (pointX - x[index]);
                if (Math.abs(cross) <= GEOMETRY_EPSILON) {
                    continue;
                }
                if (sign == 0.0) {
                    sign = Math.signum(cross);
                } else if (Math.signum(cross) != sign) {
                    return false;
                }
            }
            return true;
        }

    }
}
