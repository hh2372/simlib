package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.infrared.InfraredSeeker;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * IR seeker adapter over the LOD world's n×n frame engine.
 *
 * <p>Detection runs on the engine's contrast matrix {@code radiance - background}: both
 * channels receive the same detector-noise sample, so uniform sky, sea, terrain and
 * noise cancel exactly and only real surface excess remains. The acceptance floor is
 * scene-adaptive rather than a fixed 288 K ground reference or a 5×5 max ring:</p>
 *
 * <ul>
 *   <li>pixel bottom = the engine background matrix (instant local scene baseline);</li>
 *   <li>frame bottom = lower quantile + MAD of the contrast matrix, smoothed with
 *       state-dependent rates;</li>
 *   <li>physical bottom = median background brightness mapped back to temperature,
 *       plus {@code deltaTemperatureKelvin};</li>
 *   <li>temporal bottom = SEARCH/ACQUIRE/TRACK/LOST gating so a large target never
 *       gets learned into its own baseline.</li>
 * </ul>
 *
 * <p>The old center-surround max gate was an edge detector: a uniform hot face wider
 * than the 5×5 annulus failed everywhere. This detector thresholds the whole frame,
 * seeds components by a higher floor or a local-median saliency test, then fills the
 * complete connected component; the centroid and continuous signal strength therefore
 * follow the whole hot structure instead of its outline.</p>
 */
public final class LodIrSeeker implements IrSeekerPort {
    /** One IR frame query against the bound world. */
    @FunctionalInterface
    public interface WorldAccess {
        IrSeekerFrameResult queryFrame(IrSeekerFrameQuery query);
    }

    private enum LockState {
        SEARCH, ACQUIRE, TRACK, LOST
    }

    private static final double BACKGROUND_ADAPTATION_RATE = 0.25;
    private static final double MIN_BACKGROUND_FRACTION = 0.05;
    private static final int MIN_BACKGROUND_PIXELS = 4;
    private static final double STRENGTH_ROLLOFF = 4.0;
    private static final double CENTROID_BLEND_RATE = 0.45;
    private static final double SIGNAL_BLEND_RATE = 0.35;
    /** Track gate: a detection this close to the motion-compensated prediction wins
     *  over any global distractor, and inside the gate even a seedless faint blob is
     *  accepted (track-before-detect). */
    private static final double TRACK_GATE_PIXELS = 4.0;
    private static final double CENTROID_MAX_JUMP_PIXELS = TRACK_GATE_PIXELS;
    private static final double MIN_TEMPERATURE_KELVIN = 100.0;
    private static final double MAX_TEMPERATURE_KELVIN = 2_500.0;
    private static final int HISTOGRAM_BINS = 1024;

    private final String seekerId;
    private final IrSeekerConfig config;
    private final AdaptiveIrBaseline baseline;
    private final WorldAccess world;
    private final InfraredSeeker seeker;
    private final String sourceEntityId;

    // Temporal adaptive floor. Contrast references are deliberately updated only from
    // background-like pixels; when a hot target fills most of the frame the update is
    // skipped so the target cannot become its own baseline.
    private double contrastFloorReference;
    private double contrastSigmaReference;
    private double backgroundReferenceRadiance = Double.NaN;
    private double backgroundSigmaReference;

    private LockState lockState = LockState.SEARCH;
    private int acquireCount;
    private int missCount;
    // World-anchored track direction. Anchoring to world space (instead of remembering
    // a pixel) makes the track exact under seeker rotation and continuous across the
    // per-frame pixel quantisation of a sub-pixel blob.
    private Vec3d lastDirection;
    private double lastStrength;
    private double lastCentroidPixelX = Double.NaN;
    private double lastCentroidPixelY = Double.NaN;

    public LodIrSeeker(
            String seekerId,
            IrSeekerConfig config,
            String sourceEntityId,
            WorldAccess world
    ) {
        if (seekerId == null || seekerId.isBlank()) {
            throw new IllegalArgumentException("seekerId must not be blank");
        }
        this.seekerId = seekerId;
        this.config = Objects.requireNonNull(config, "config");
        this.baseline = config.adaptiveBaseline();
        this.sourceEntityId = sourceEntityId;
        this.world = Objects.requireNonNull(world, "world");
        this.seeker = new InfraredSeeker(
                seekerId, config.resolution(), config.sensorProfile()
        );
    }

    @Override
    public IrSeekerConfig config() {
        return config;
    }

    @Override
    public String seekerId() {
        return seekerId;
    }

    @Override
    public IrSeekerOutput update(Vec3d origin, Vec3d forward, Vec3d up, long nowNanos) {
        IrSeekerFrameResult frame = world.queryFrame(prepareQuery(origin, forward, up, nowNanos));
        return detect(frame, origin, forward, up);
    }

    /**
     * Query-building half of {@link #update}: a driver can collect many seekers' queries
     * and execute them in one batched world call (one shared frame context capture and
     * parallel rasterization) instead of one world round-trip per seeker.
     */
    public IrSeekerFrameQuery prepareQuery(Vec3d origin, Vec3d forward, Vec3d up, long nowNanos) {
        return seeker.query(
                origin, forward, up,
                config.fovHalfAngleRadians(), config.maxRangeMeters(),
                config.maxTargets(), config.maxSamplesPerTarget(),
                sourceEntityId, OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD,
                nowNanos
        );
    }

    /** Result-consuming half of {@link #update}: runs detection on a (possibly batched) frame. */
    public IrSeekerOutput accept(IrSeekerFrameResult frame, Vec3d origin, Vec3d forward, Vec3d up) {
        return detect(frame, origin, forward, up);
    }

    private IrSeekerOutput detect(
            IrSeekerFrameResult frame,
            Vec3d origin,
            Vec3d forward,
            Vec3d up
    ) {
        int width = frame.width();
        int height = frame.height();
        int pixelCount = width * height;
        float[] contrast = frame.contrastRadiance();
        float[] background = frame.background();
        float[] radiance = frame.radiance();
        IrSensorProfile profile = config.sensorProfile();
        double signalScale = InfraredThermalModel.signalScale(profile);

        double peakRadiance = 0.0;
        for (float value : radiance) {
            peakRadiance = Math.max(peakRadiance, value);
        }

        // Pixel/scene bottom: the background matrix. Its median tracks sky/sea/terrain
        // changes instantly and is never contaminated by raw-face targets because the
        // engine resolves background rays behind their bounding-box proxies.
        double frameBackgroundMedian = quantile(background, 0.50);
        double frameBackgroundSigma = 1.4826 * medianAbsoluteDeviation(
                background, frameBackgroundMedian
        );
        if (!Double.isFinite(backgroundReferenceRadiance)) {
            backgroundReferenceRadiance = frameBackgroundMedian;
            backgroundSigmaReference = Math.max(frameBackgroundSigma, 1.0e-9);
        } else {
            backgroundReferenceRadiance += BACKGROUND_ADAPTATION_RATE
                    * (frameBackgroundMedian - backgroundReferenceRadiance);
            backgroundSigmaReference += BACKGROUND_ADAPTATION_RATE
                    * (Math.max(frameBackgroundSigma, 1.0e-9) - backgroundSigmaReference);
        }

        double backgroundTemperatureKelvin = apparentTemperatureKelvin(
                backgroundReferenceRadiance / signalScale, profile.band()
        );
        double physicalFloor = backgroundTemperatureKelvin >= MIN_TEMPERATURE_KELVIN
                ? InfraredThermalModel.positiveContrast(
                        backgroundTemperatureKelvin + baseline.deltaTemperatureKelvin(),
                        backgroundTemperatureKelvin, profile.band()
                ) * signalScale
                : 0.0;

        // Frame bottom: lower quantile + robust scale of the contrast matrix. Only adapt
        // when the frame still contains enough background-like pixels; otherwise a large
        // or full-frame hot target would raise its own floor.
        double frameContrastQuantile = quantile(contrast, baseline.backgroundQuantile());
        double frameContrastMedian = quantile(contrast, 0.50);
        double frameContrastSigma = 1.4826 * medianAbsoluteDeviation(
                contrast, frameContrastMedian
        );
        double provisionalScale = Math.max(contrastSigmaReference, 1.0e-12);
        double provisionalFloor = Math.max(
                config.minSignalRadiance(),
                Math.max(
                        physicalFloor,
                        contrastFloorReference + baseline.bodySigmaK() * provisionalScale
                )
        );
        int backgroundLike = countBelow(contrast, provisionalFloor);
        if (backgroundLike >= Math.max(
                MIN_BACKGROUND_PIXELS,
                (int) Math.ceil(pixelCount * MIN_BACKGROUND_FRACTION))) {
            double alpha = adaptationRate();
            contrastFloorReference += alpha
                    * (frameContrastQuantile - contrastFloorReference);
            contrastSigmaReference += alpha
                    * (frameContrastSigma - contrastSigmaReference);
        }

        double sigmaScale = Math.max(contrastSigmaReference, 1.0e-12);
        double bodyFloor = Math.max(
                config.minSignalRadiance(),
                Math.max(
                        physicalFloor,
                        contrastFloorReference + baseline.bodySigmaK() * sigmaScale
                )
        );
        double seedFloor = Math.max(
                bodyFloor,
                contrastFloorReference + baseline.seedSigmaK() * sigmaScale
        );

        ComponentScan scan = extractCandidates(
                contrast, width, height, bodyFloor, seedFloor, sigmaScale
        );
        Component global = globalCandidate(scan);

        // Sub-pixel tracking: predict the tracked blob into the CURRENT frame from its
        // world-anchored direction (exact under seeker rotation, near-exact for far
        // targets), then prefer a component inside the gate over any global distractor.
        // Inside the gate even a seedless faint component is accepted, so the track
        // survives frames where the blob dips below the seed floor.
        double[] predicted = predictTrackPixel(forward, up, width, height);
        Component chosen = null;
        if (predicted != null) {
            chosen = pickWithinGate(scan.seeded(), predicted, true);
            if (chosen == null) {
                chosen = pickWithinGate(scan.unseeded(), predicted, false);
            }
        }
        if (chosen == null) {
            chosen = global;
        }
        if (chosen == null) {
            return handleNoCandidate(peakRadiance);
        }

        double candidateCentroidX = chosen.weightedX() / chosen.weight();
        double candidateCentroidY = chosen.weightedY() / chosen.weight();
        double candidateStrength = continuousStrength(chosen.peak(), bodyFloor);
        acquireOrTrack();
        double[] smoothedCentroid = smoothedCentroid(
                candidateCentroidX, candidateCentroidY, predicted
        );
        double centroidPixelX = smoothedCentroid[0];
        double centroidPixelY = smoothedCentroid[1];
        double strength = smoothedStrength(candidateStrength);
        Vec3d direction = directionForCentroid(
                forward, up, width, height, centroidPixelX, centroidPixelY
        );
        lastDirection = direction;
        lastStrength = strength;
        String status = lockState == LockState.TRACK ? "TRACKING" : "ACQUIRING";
        return new IrSeekerOutput(
                true, direction, strength, peakRadiance,
                centroidPixelX, centroidPixelY, status
        );
    }

    /** Global best: strongest seeded component, else a frame-filling unseeded blob. */
    private Component globalCandidate(ComponentScan scan) {
        Component bestSeeded = null;
        for (Component component : scan.seeded()) {
            if (bestSeeded == null || component.peak() > bestSeeded.peak()
                    || component.peak() == bestSeeded.peak()
                    && component.area() > bestSeeded.area()) {
                bestSeeded = component;
            }
        }
        if (bestSeeded != null) {
            return bestSeeded;
        }
        Component largestUnseeded = null;
        for (Component component : scan.unseeded()) {
            if (largestUnseeded == null || component.area() > largestUnseeded.area()) {
                largestUnseeded = component;
            }
        }
        // Extended-source fallback: a hot face that fills the whole frame has no cooler
        // annulus, so it can never produce an edge seed. Any sufficiently large component
        // above the adaptive body floor is still a valid extended target.
        if (largestUnseeded != null
                && largestUnseeded.area() >= baseline.minExtendedPixels()
                && largestUnseeded.peak() > 0.0) {
            return largestUnseeded;
        }
        return null;
    }

    /**
     * Projects the world-anchored track direction into the current frame's pixel grid.
     * Returns null when no track exists or the anchor is behind the seeker.
     */
    private double[] predictTrackPixel(Vec3d forward, Vec3d up, int width, int height) {
        if (lockState != LockState.TRACK || lastDirection == null) {
            return null;
        }
        Vec3d forwardN = GuidanceMath.normalize(forward, new Vec3d(0.0, 0.0, 1.0));
        Vec3d upHint = GuidanceMath.normalize(up, new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = GuidanceMath.normalize(
                GuidanceMath.cross(upHint, forwardN), new Vec3d(1.0, 0.0, 0.0)
        );
        Vec3d upN = GuidanceMath.normalize(
                GuidanceMath.cross(forwardN, right), new Vec3d(0.0, 1.0, 0.0)
        );
        double zForward = GuidanceMath.dot(lastDirection, forwardN);
        if (zForward <= 1.0e-6) {
            return null;
        }
        double tanHalf = Math.tan(config.fovHalfAngleRadians());
        double screenX = GuidanceMath.dot(lastDirection, right) / zForward;
        double screenY = GuidanceMath.dot(lastDirection, upN) / zForward;
        double pixelX = (screenX / tanHalf + 1.0) * 0.5 * width;
        double pixelY = (1.0 - screenY / tanHalf) * 0.5 * height;
        if (!Double.isFinite(pixelX) || !Double.isFinite(pixelY)) {
            return null;
        }
        return new double[]{pixelX, pixelY};
    }

    /** Best component whose centroid lies inside the track gate, or null. */
    private static Component pickWithinGate(
            List<Component> components, double[] predicted, boolean seeded
    ) {
        Component best = null;
        for (Component component : components) {
            double centroidX = component.weightedX() / component.weight();
            double centroidY = component.weightedY() / component.weight();
            double dx = centroidX - predicted[0];
            double dy = centroidY - predicted[1];
            if (dx * dx + dy * dy > TRACK_GATE_PIXELS * TRACK_GATE_PIXELS) {
                continue;
            }
            if (best == null
                    || (seeded ? component.peak() > best.peak()
                            : component.area() > best.area())) {
                best = component;
            }
        }
        return best;
    }

    private IrSeekerOutput handleNoCandidate(double peakRadiance) {
        if (lockState == LockState.TRACK && missCount + 1 < baseline.loseFrames()) {
            missCount++;
            double decay = 1.0 - missCount / (double) baseline.loseFrames();
            return new IrSeekerOutput(
                    true,
                    lastDirection == null ? new Vec3d(0.0, 0.0, 1.0) : lastDirection,
                    GuidanceMath.clamp01(lastStrength * decay),
                    peakRadiance,
                    -1.0, -1.0, "COASTING"
            );
        }
        if (lockState == LockState.TRACK) {
            lockState = LockState.LOST;
        } else if (lockState == LockState.ACQUIRE) {
            lockState = LockState.SEARCH;
        }
        acquireCount = 0;
        missCount = 0;
        lastCentroidPixelX = Double.NaN;
        lastCentroidPixelY = Double.NaN;
        // Drop the world anchor with the track: a later re-acquisition must run a global
        // search, not gate against the stale direction of a lost target.
        lastDirection = null;
        return IrSeekerOutput.none(peakRadiance, "NO_SIGNAL");
    }

    private void acquireOrTrack() {
        missCount = 0;
        acquireCount++;
        if (acquireCount >= baseline.acquireFrames()) {
            lockState = LockState.TRACK;
        } else if (lockState != LockState.TRACK) {
            lockState = LockState.ACQUIRE;
        }
    }

    private double adaptationRate() {
        return switch (lockState) {
            case ACQUIRE -> baseline.acquireAdaptationRate();
            case TRACK -> baseline.trackAdaptationRate();
            case LOST -> baseline.lostAdaptationRate();
            default -> baseline.searchAdaptationRate();
        };
    }

    /**
     * Low-passes the accepted component centroid against the motion-compensated
     * prediction while a target is tracked. A sub-pixel source quantises to whole-pixel
     * jumps when its deposit migrates across a pixel boundary; blending the measurement
     * toward the world-anchored prediction keeps the steering vector continuous without
     * smoothing real target switches: jumps larger than {@link #CENTROID_MAX_JUMP_PIXELS}
     * pixels reset instantly.
     */
    private double[] smoothedCentroid(double candidateX, double candidateY, double[] predicted) {
        double baseX = predicted != null ? predicted[0] : lastCentroidPixelX;
        double baseY = predicted != null ? predicted[1] : lastCentroidPixelY;
        double dx = candidateX - baseX;
        double dy = candidateY - baseY;
        double jumpPixels = Math.sqrt(dx * dx + dy * dy);
        if (lockState != LockState.TRACK
                || !Double.isFinite(baseX)
                || !Double.isFinite(baseY)
                || jumpPixels > CENTROID_MAX_JUMP_PIXELS) {
            lastCentroidPixelX = candidateX;
            lastCentroidPixelY = candidateY;
            return new double[]{candidateX, candidateY};
        }
        double blendedX = baseX + CENTROID_BLEND_RATE * dx;
        double blendedY = baseY + CENTROID_BLEND_RATE * dy;
        lastCentroidPixelX = blendedX;
        lastCentroidPixelY = blendedY;
        return new double[]{blendedX, blendedY};
    }

    /** Smooths reported signal strength while a target is continuously present. */
    private double smoothedStrength(double candidateStrength) {
        if (lockState != LockState.TRACK || !Double.isFinite(lastStrength)) {
            return candidateStrength;
        }
        return GuidanceMath.clamp01(
                lastStrength + SIGNAL_BLEND_RATE * (candidateStrength - lastStrength)
        );
    }

    private double continuousStrength(double componentPeak, double bodyFloor) {
        double scale = Math.max(bodyFloor, config.minSignalRadiance());
        double excess = Math.max(0.0, componentPeak - bodyFloor);
        double snr = excess / scale;
        return GuidanceMath.clamp01(1.0 - Math.exp(-snr / STRENGTH_ROLLOFF));
    }

    private record ComponentScan(List<Component> seeded, List<Component> unseeded) {
    }

    private ComponentScan extractCandidates(
            float[] contrast,
            int width,
            int height,
            double bodyFloor,
            double seedFloor,
            double sigmaScale
    ) {
        int pixelCount = contrast.length;
        boolean[] visited = new boolean[pixelCount];
        int[] stack = new int[pixelCount];
        List<Component> seeded = new ArrayList<>();
        List<Component> unseeded = new ArrayList<>();
        double localThreshold = baseline.localSaliencySigmaK() * Math.max(sigmaScale, 1.0e-12);

        for (int start = 0; start < pixelCount; start++) {
            if (visited[start] || !(contrast[start] >= bodyFloor)) {
                continue;
            }
            int area = 0;
            double peak = 0.0;
            double weight = 0.0;
            double weightedX = 0.0;
            double weightedY = 0.0;
            boolean hasSeed = false;
            int stackSize = 0;
            stack[stackSize++] = start;
            visited[start] = true;
            while (stackSize > 0) {
                int pixel = stack[--stackSize];
                int x = pixel % width;
                int y = pixel / width;
                double value = contrast[pixel];
                area++;
                peak = Math.max(peak, value);
                double excess = Math.max(0.0, value - bodyFloor);
                double pixelWeight = excess * excess;
                weight += pixelWeight;
                weightedX += pixelWeight * (x + 0.5);
                weightedY += pixelWeight * (y + 0.5);
                if (value >= seedFloor || centerMinusAnnulusMedian(
                        contrast, width, height, x, y) >= localThreshold) {
                    hasSeed = true;
                }
                if (x > 0 && !visited[pixel - 1] && contrast[pixel - 1] >= bodyFloor) {
                    visited[pixel - 1] = true;
                    stack[stackSize++] = pixel - 1;
                }
                if (x + 1 < width && !visited[pixel + 1]
                        && contrast[pixel + 1] >= bodyFloor) {
                    visited[pixel + 1] = true;
                    stack[stackSize++] = pixel + 1;
                }
                if (y > 0 && !visited[pixel - width]
                        && contrast[pixel - width] >= bodyFloor) {
                    visited[pixel - width] = true;
                    stack[stackSize++] = pixel - width;
                }
                if (y + 1 < height && !visited[pixel + width]
                        && contrast[pixel + width] >= bodyFloor) {
                    visited[pixel + width] = true;
                    stack[stackSize++] = pixel + width;
                }
            }
            if (weight <= 0.0) {
                continue;
            }
            Component component = new Component(area, peak, weight, weightedX, weightedY);
            if (hasSeed) {
                seeded.add(component);
            } else {
                unseeded.add(component);
            }
        }
        return new ComponentScan(List.copyOf(seeded), List.copyOf(unseeded));
    }

    /** Median of the 5×5 ring around (x, y), excluding the 3×3 center. */
    private static double centerMinusAnnulusMedian(
            float[] contrast,
            int width,
            int height,
            int x,
            int y
    ) {
        double[] ring = new double[16];
        int count = 0;
        for (int dy = -2; dy <= 2; dy++) {
            int yy = y + dy;
            if (yy < 0 || yy >= height) {
                continue;
            }
            for (int dx = -2; dx <= 2; dx++) {
                if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1) {
                    continue;
                }
                int xx = x + dx;
                if (xx < 0 || xx >= width) {
                    continue;
                }
                ring[count++] = contrast[yy * width + xx];
            }
        }
        if (count == 0) {
            return contrast[y * width + x];
        }
        Arrays.sort(ring, 0, count);
        double median = count % 2 == 0
                ? (ring[count / 2 - 1] + ring[count / 2]) * 0.5
                : ring[count / 2];
        return contrast[y * width + x] - median;
    }

    private Vec3d directionForCentroid(
            Vec3d forward,
            Vec3d up,
            int width,
            int height,
            double centroidPixelX,
            double centroidPixelY
    ) {
        Vec3d forwardN = GuidanceMath.normalize(forward, new Vec3d(0.0, 0.0, 1.0));
        Vec3d upHint = GuidanceMath.normalize(up, new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = GuidanceMath.normalize(
                GuidanceMath.cross(upHint, forwardN), new Vec3d(1.0, 0.0, 0.0)
        );
        Vec3d upN = GuidanceMath.normalize(
                GuidanceMath.cross(forwardN, right), new Vec3d(0.0, 1.0, 0.0)
        );
        double tanHalf = Math.tan(config.fovHalfAngleRadians());
        double screenX = (centroidPixelX / width * 2.0 - 1.0) * tanHalf;
        double screenY = (1.0 - centroidPixelY / height * 2.0) * tanHalf;
        return GuidanceMath.normalize(
                GuidanceMath.add(
                        forwardN,
                        GuidanceMath.add(
                                GuidanceMath.scale(right, screenX),
                                GuidanceMath.scale(upN, screenY)
                        )
                ),
                forwardN
        );
    }

    private static double apparentTemperatureKelvin(double relativeRadiance, IrBand band) {
        if (!Double.isFinite(relativeRadiance) || relativeRadiance <= 0.0) {
            return 0.0;
        }
        double low = MIN_TEMPERATURE_KELVIN;
        double high = MAX_TEMPERATURE_KELVIN;
        double lowRadiance = InfraredThermalModel.relativeRadiance(low, band);
        if (relativeRadiance <= lowRadiance) {
            return low;
        }
        double highRadiance = InfraredThermalModel.relativeRadiance(high, band);
        if (relativeRadiance >= highRadiance) {
            return high;
        }
        for (int iteration = 0; iteration < 48; iteration++) {
            double mid = (low + high) * 0.5;
            double midRadiance = InfraredThermalModel.relativeRadiance(mid, band);
            if (midRadiance < relativeRadiance) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return (low + high) * 0.5;
    }

    /** Histogram-based quantile: O(n) memory-light, safe for 1024×1024 frames. */
    private static double quantile(float[] values, double fraction) {
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (float value : values) {
            if (!Float.isFinite(value)) {
                continue;
            }
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        if (!Double.isFinite(min) || max - min <= 1.0e-12 || values.length == 0) {
            return Double.isFinite(max) ? max : 0.0;
        }
        double span = max - min;
        long[] histogram = new long[HISTOGRAM_BINS];
        for (float value : values) {
            if (!Float.isFinite(value)) {
                continue;
            }
            int bin = (int) Math.min(
                    HISTOGRAM_BINS - 1,
                    Math.max(0, (long) ((value - min) / span * HISTOGRAM_BINS))
            );
            histogram[bin]++;
        }
        long finiteCount = 0;
        for (long count : histogram) {
            finiteCount += count;
        }
        if (finiteCount == 0) {
            return 0.0;
        }
        double target = fraction * (finiteCount - 1);
        long cumulative = 0;
        for (int bin = 0; bin < HISTOGRAM_BINS; bin++) {
            long previous = cumulative;
            cumulative += histogram[bin];
            if (cumulative > target) {
                double binFraction = (target - previous)
                        / Math.max(1.0, (double) histogram[bin]);
                return min + span * (bin + binFraction) / HISTOGRAM_BINS;
            }
        }
        return max;
    }

    private static double medianAbsoluteDeviation(float[] values, double median) {
        float[] absolute = new float[values.length];
        for (int index = 0; index < values.length; index++) {
            absolute[index] = (float) Math.abs(values[index] - median);
        }
        return quantile(absolute, 0.50);
    }

    private static int countBelow(float[] values, double threshold) {
        int count = 0;
        for (float value : values) {
            if (value < threshold) {
                count++;
            }
        }
        return count;
    }

    private record Component(
            int area,
            double peak,
            double weight,
            double weightedX,
            double weightedY
    ) {
    }

    /** Test probe: runs one frame query at the given pose and returns it unchanged. */
    IrSeekerFrameResult queryForProbe(Vec3d origin, Vec3d forward) {
        IrSeekerFrameQuery query = seeker.query(
                origin, forward, new Vec3d(0.0, 1.0, 0.0),
                config.fovHalfAngleRadians(), config.maxRangeMeters(),
                config.maxTargets(), config.maxSamplesPerTarget(),
                sourceEntityId, OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD,
                42_000_000_000L
        );
        return world.queryFrame(query);
    }
}
