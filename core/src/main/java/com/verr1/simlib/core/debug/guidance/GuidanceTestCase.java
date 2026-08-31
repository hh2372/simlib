package com.verr1.simlib.core.debug.guidance;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * A recorded flight saved as a replayable, assertable <em>test case</em>. Flights are
 * recorded from launch (camera/manual or scripted) until hit, terrain crash or timeout
 * self-destruct; the saved document keeps the full per-frame history including every
 * vessel's block-ship AABB (never a bare point mass), the seeker outputs, events, real
 * per-frame timings and the terminal outcome, plus quantified assertions:
 *
 * <ul>
 *   <li>{@link TrackingStability} — hold ratio, loss gaps and re-acquisition cycles
 *       after the first acquisition;</li>
 *   <li>miss distance measured against the tracked vessel's block AABB per frame;</li>
 *   <li>pass verdict: hit, or acquired + stable + bounded miss, or a terrain crash
 *       while tracking (a physically reasonable loss).</li>
 * </ul>
 *
 * <p>The document shares its frame/event/outcome layout with {@link MissileRunRecorder}
 * runs, so the 3D replay page can load test cases unchanged.
 */
public final class GuidanceTestCase {
    /** Miss distance to the block-ship AABB (m) a guided flight must beat to pass. */
    public static final double MISS_TO_BLOCK_PASS_METERS = 120.0;

    public record Verdict(
            boolean acquired,
            TrackingStability stability,
            double missToBlockMeters,
            String trackedVesselId,
            boolean terrainCrash,
            boolean pass,
            List<String> reasons
    ) {
    }

    private GuidanceTestCase() {
    }

    /** Evaluates the recorded flight against the test-case assertions. */
    public static Verdict assertRun(MissileRunRecorder recorder) {
        Objects.requireNonNull(recorder, "recorder");
        List<MissileRunRecorder.Frame> frames = recorder.frames();
        MissileOutcome outcome = recorder.outcome();
        TrackingStability stability = TrackingStability.evaluate(frames);
        boolean terrainCrash = outcome != null
                && outcome.missReason() == MissileOutcome.MissReason.TERRAIN;

        // Track the vessel the flight actually interacted with (hit, else closest).
        String trackedId = outcome == null ? null : outcome.hitVesselId();
        if (trackedId == null && outcome != null) {
            trackedId = outcome.closestVesselId();
        }
        double missToBlock = Double.POSITIVE_INFINITY;
        if (trackedId != null) {
            for (MissileRunRecorder.Frame frame : frames) {
                VesselSnapshot bounds = frame.bounds().get(trackedId);
                if (bounds != null) {
                    missToBlock = Math.min(
                            missToBlock, bounds.distanceTo(frame.missilePosition()));
                }
            }
        }
        if (Double.isInfinite(missToBlock)) {
            missToBlock = outcome == null ? Double.NaN : outcome.minApproachMeters();
        }

        List<String> reasons = new ArrayList<>();
        boolean hit = outcome != null && outcome.hit();
        boolean pass;
        if (hit) {
            pass = true;
            reasons.add("hit " + outcome.hitVesselId());
        } else if (stability.acquired() && stability.stable()
                && Double.isFinite(missToBlock) && missToBlock <= MISS_TO_BLOCK_PASS_METERS) {
            pass = true;
            reasons.add(String.format(Locale.ROOT,
                    "guided miss %.1f m to block bounds (<= %.0f m)",
                    missToBlock, MISS_TO_BLOCK_PASS_METERS));
        } else if (stability.acquired() && terrainCrash) {
            pass = true;
            reasons.add("terrain crash while tracking (reasonable terrain loss)");
        } else {
            pass = false;
            if (!stability.acquired()) {
                reasons.add("never acquired");
            } else if (!stability.stable()) {
                reasons.add("unstable track: " + stability.reason());
            }
            if (!terrainCrash
                    && (!Double.isFinite(missToBlock) || missToBlock > MISS_TO_BLOCK_PASS_METERS)) {
                reasons.add(String.format(Locale.ROOT,
                        "miss to block bounds %.1f m exceeds %.0f m",
                        missToBlock, MISS_TO_BLOCK_PASS_METERS));
            }
        }
        return new Verdict(
                stability.acquired(), stability, missToBlock, trackedId,
                terrainCrash, pass, List.copyOf(reasons));
    }

    /**
     * Saves the finished flight as one test-case JSON document and returns the path.
     * {@code source} describes how the launch happened (e.g. {@code camera-manual} or
     * {@code automation-matrix}); {@code carrierDescription} may be null.
     */
    public static Path save(
            MissileRunRecorder recorder,
            Path directory,
            String source,
            String carrierDescription
    ) {
        Objects.requireNonNull(recorder, "recorder");
        Objects.requireNonNull(directory, "directory");
        Verdict verdict = assertRun(recorder);
        String stamp = LocalDateTime.now().format(
                DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        String name = "testcase-" + stamp + "-" + sanitize(recorder.missileId()) + ".json";
        Path file = directory.resolve(name);
        try {
            Files.createDirectories(directory);
            Files.writeString(file,
                    toJson(recorder, source, carrierDescription, verdict),
                    StandardCharsets.UTF_8);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String toJson(
            MissileRunRecorder recorder,
            String source,
            String carrierDescription,
            Verdict verdict
    ) {
        String runJson = recorder.toJson();
        StringBuilder builder = new StringBuilder(runJson.length() + 2048);
        builder.append("{\"format\":\"test-case-1\"");
        builder.append(",\"source\":").append(jsonString(source == null ? "" : source));
        builder.append(",\"savedAt\":").append(jsonString(
                LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)));
        if (carrierDescription != null && !carrierDescription.isBlank()) {
            builder.append(",\"carrier\":").append(jsonString(carrierDescription));
        }
        // Splice the run document (header/frames/events/outcome/perf) in place, at the
        // root level, so the replay endpoints and 3D replay page load test cases as-is.
        builder.append(',').append(innerRunJson(runJson));
        builder.append(",\"assertions\":{");
        TrackingStability stability = verdict.stability();
        builder.append("\"trackingStability\":{");
        builder.append("\"acquired\":").append(stability.acquired());
        builder.append(",\"framesAfterAcquire\":").append(stability.framesAfterAcquire());
        builder.append(",\"trackedFrames\":").append(stability.trackedFrames());
        builder.append(",\"holdRatio\":").append(String.format(
                Locale.ROOT, "%.4f", stability.holdRatio()));
        builder.append(",\"lostEvents\":").append(stability.lostEvents());
        builder.append(",\"maxLostGapFrames\":").append(stability.maxLostGapFrames());
        builder.append(",\"stable\":").append(stability.stable());
        builder.append(",\"reason\":").append(jsonString(stability.reason()));
        builder.append('}');
        builder.append(",\"trackedVesselId\":").append(verdict.trackedVesselId() == null
                ? "null" : jsonString(verdict.trackedVesselId()));
        builder.append(",\"missToBlockMeters\":").append(Double.isFinite(
                verdict.missToBlockMeters())
                ? String.format(Locale.ROOT, "%.3f", verdict.missToBlockMeters()) : "null");
        builder.append(",\"terrainCrash\":").append(verdict.terrainCrash());
        builder.append(",\"pass\":").append(verdict.pass());
        builder.append(",\"reasons\":[");
        for (int i = 0; i < verdict.reasons().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(jsonString(verdict.reasons().get(i)));
        }
        builder.append("]}}");
        return builder.toString();
    }

    private static String innerRunJson(String json) {
        String trimmed = json.trim();
        if (trimmed.startsWith("{") && trimmed.endsWith("}") && trimmed.length() > 2) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return "";
    }

    private static String jsonString(String value) {
        StringBuilder builder = new StringBuilder(value.length() + 2);
        builder.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> builder.append("\\\"");
                case '\\' -> builder.append("\\\\");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                default -> {
                    if (c < 0x20) {
                        builder.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        builder.append(c);
                    }
                }
            }
        }
        return builder.append('"').toString();
    }

    private static String sanitize(String value) {
        return value.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    /** Reads a saved test-case document back into generic maps (for tooling/tests). */
    public static Map<String, Object> read(Path file) {
        try {
            return GuidanceRunReader.parse(Files.readString(file)).header();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
