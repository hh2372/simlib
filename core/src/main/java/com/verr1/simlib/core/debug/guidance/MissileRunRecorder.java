package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Data recorder for one missile run. Collects header, per-frame missile/seeker/ground-truth
 * rows, events and the terminal outcome; exports a standalone JSON file (plus optional CSV)
 * for offline analysis and replay. All timestamps are the simulation logical clock.
 */
public final class MissileRunRecorder {

    public record Frame(
            long timestampNanos,
            Vec3d missilePosition,
            Vec3d missileDirection,
            MissileSeekerFrame seeker,
            Map<String, Vec3d> groundTruth,
            Map<String, VesselSnapshot> bounds
    ) {
    }

    private final String missileId;
    private final SeekerKind seekerKind;
    private final Vec3d launchPosition;
    private final Vec3d launchDirection;
    private final long launchNanos;
    private final Map<String, String> headerExtras = new LinkedHashMap<>();
    private final List<Frame> frames = new ArrayList<>();
    private final List<MissileEvent> events = new ArrayList<>();
    private MissileOutcome outcome;
    private FlightPerformance.Summary perf;

    public MissileRunRecorder(
            String missileId,
            SeekerKind seekerKind,
            Vec3d launchPosition,
            Vec3d launchDirection,
            long launchNanos
    ) {
        this.missileId = missileId;
        this.seekerKind = seekerKind;
        this.launchPosition = launchPosition;
        this.launchDirection = launchDirection;
        this.launchNanos = launchNanos;
    }

    public void putHeader(String key, String value) {
        headerExtras.put(key, value);
    }

    public void recordFrame(
            long timestampNanos,
            Vec3d missilePosition,
            Vec3d missileDirection,
            MissileSeekerFrame seeker,
            Map<String, Vec3d> groundTruth
    ) {
        recordFrame(timestampNanos, missilePosition, missileDirection, seeker,
                groundTruth, Map.of());
    }

    /** Records one frame including every vessel's world-space block-ship AABB. */
    public void recordFrame(
            long timestampNanos,
            Vec3d missilePosition,
            Vec3d missileDirection,
            MissileSeekerFrame seeker,
            Map<String, Vec3d> groundTruth,
            Map<String, VesselSnapshot> bounds
    ) {
        frames.add(new Frame(
                timestampNanos, missilePosition, missileDirection, seeker,
                Map.copyOf(groundTruth), Map.copyOf(bounds)
        ));
    }

    public void recordEvent(MissileEvent event) {
        events.add(event);
    }

    public void finish(MissileOutcome outcome) {
        this.outcome = outcome;
    }

    /** Attaches the flight's measured per-frame performance (step/seeker/collision). */
    public void perf(FlightPerformance.Summary summary) {
        this.perf = summary;
    }

    public FlightPerformance.Summary perf() {
        return perf;
    }

    public String missileId() {
        return missileId;
    }

    public MissileOutcome outcome() {
        return outcome;
    }

    public List<Frame> frames() {
        return List.copyOf(frames);
    }

    public List<MissileEvent> events() {
        return List.copyOf(events);
    }

    /** Writes {@code <missileId>.json} into {@code directory} and returns the path. */
    public Path writeJson(Path directory) {
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve(sanitize(missileId) + ".json");
            Files.writeString(file, toJson(), StandardCharsets.UTF_8);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Optional CSV export: one row per frame with missile and seeker columns. */
    public Path writeCsv(Path directory) {
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve(sanitize(missileId) + ".csv");
            StringBuilder builder = new StringBuilder(frames.size() * 160);
            builder.append("tNanos,posX,posY,posZ,dirX,dirY,dirZ,hasTarget,targetId,")
                    .append("signalStrength,seekerStatus\n");
            for (Frame frame : frames) {
                MissileSeekerFrame seeker = frame.seeker();
                builder.append(frame.timestampNanos()).append(',');
                appendCsvVector(builder, frame.missilePosition()).append(',');
                appendCsvVector(builder, frame.missileDirection()).append(',');
                builder.append(seeker.hasTarget()).append(',');
                builder.append(seeker.targetId() == null ? "" : seeker.targetId()).append(',');
                builder.append(String.format(Locale.ROOT, "%.6f", seeker.signalStrength()))
                        .append(',');
                builder.append(seeker.status()).append('\n');
            }
            Files.writeString(file, builder.toString(), StandardCharsets.UTF_8);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static StringBuilder appendCsvVector(StringBuilder builder, Vec3d vector) {
        return builder.append(String.format(
                Locale.ROOT, "%.3f %.3f %.3f", vector.x(), vector.y(), vector.z()
        ));
    }

    public String toJson() {
        StringBuilder builder = new StringBuilder(frames.size() * 256 + 2048);
        builder.append('{');
        builder.append("\"header\":{");
        builder.append("\"missileId\":").append(jsonString(missileId)).append(',');
        builder.append("\"seekerKind\":\"").append(seekerKind).append("\",");
        builder.append("\"launchNanos\":").append(launchNanos).append(',');
        builder.append("\"launchPosition\":");
        appendVector(builder, launchPosition);
        builder.append(",\"launchDirection\":");
        appendVector(builder, launchDirection);
        for (Map.Entry<String, String> extra : headerExtras.entrySet()) {
            builder.append(',').append(jsonString(extra.getKey())).append(':')
                    .append(jsonString(extra.getValue()));
        }
        builder.append("},\"frames\":[");
        for (int i = 0; i < frames.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            Frame frame = frames.get(i);
            builder.append("{\"t\":").append(frame.timestampNanos());
            builder.append(",\"pos\":");
            appendVector(builder, frame.missilePosition());
            builder.append(",\"dir\":");
            appendVector(builder, frame.missileDirection());
            MissileSeekerFrame seeker = frame.seeker();
            builder.append(",\"seeker\":{\"hasTarget\":").append(seeker.hasTarget());
            builder.append(",\"targetId\":");
            builder.append(seeker.targetId() == null
                    ? "null" : jsonString(seeker.targetId()));
            builder.append(",\"dir\":");
            appendVector(builder, seeker.targetDirection());
            builder.append(",\"signal\":")
                    .append(String.format(Locale.ROOT, "%.6f", seeker.signalStrength()));
            builder.append(",\"status\":").append(jsonString(seeker.status()));
            builder.append("},\"truth\":{");
            int truthIndex = 0;
            for (Map.Entry<String, Vec3d> truth : frame.groundTruth().entrySet()) {
                if (truthIndex++ > 0) {
                    builder.append(',');
                }
                builder.append(jsonString(truth.getKey())).append(':');
                appendVector(builder, truth.getValue());
            }
            builder.append("},\"bounds\":{");
            int boundsIndex = 0;
            for (Map.Entry<String, VesselSnapshot> entry : frame.bounds().entrySet()) {
                if (boundsIndex++ > 0) {
                    builder.append(',');
                }
                VesselSnapshot snapshot = entry.getValue();
                builder.append(jsonString(entry.getKey()))
                        .append(":{\"min\":");
                appendVector(builder, snapshot.min());
                builder.append(",\"max\":");
                appendVector(builder, snapshot.max());
                builder.append('}');
            }
            builder.append("}}");
        }
        builder.append("],\"events\":[");
        for (int i = 0; i < events.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            MissileEvent event = events.get(i);
            builder.append("{\"t\":").append(event.timestampNanos());
            builder.append(",\"type\":\"").append(event.type()).append('"');
            builder.append(",\"detail\":").append(jsonString(event.detail()));
            builder.append(",\"pos\":");
            appendVector(builder, event.position() == null ? Vec3d.ZERO : event.position());
            builder.append('}');
        }
        builder.append("],\"outcome\":");
        if (outcome == null) {
            builder.append("null");
        } else {
            builder.append("{\"hit\":").append(outcome.hit());
            builder.append(",\"hitVesselId\":").append(outcome.hitVesselId() == null
                    ? "null" : jsonString(outcome.hitVesselId()));
            builder.append(",\"hitNanos\":").append(outcome.hitNanos());
            builder.append(",\"hitPoint\":");
            appendVector(builder, outcome.hitPoint() == null
                    ? Vec3d.ZERO : outcome.hitPoint());
            builder.append(",\"missReason\":\"").append(outcome.missReason()).append('"');
            builder.append(",\"minApproachMeters\":").append(String.format(
                    Locale.ROOT, "%.3f", outcome.minApproachMeters()));
            builder.append(",\"closestVesselId\":").append(outcome.closestVesselId() == null
                    ? "null" : jsonString(outcome.closestVesselId()));
            builder.append(",\"flightNanos\":").append(outcome.flightNanos());
            builder.append(",\"seekerLostEvents\":").append(outcome.seekerLostEvents());
            builder.append('}');
        }
        if (perf != null) {
            builder.append(",\"perf\":{");
            builder.append("\"frames\":").append(perf.frames());
            builder.append(",\"stepMsMean\":").append(formatMs(perf.stepMsMean()));
            builder.append(",\"stepMsMax\":").append(formatMs(perf.stepMsMax()));
            builder.append(",\"seekerMsMean\":").append(formatMs(perf.seekerMsMean()));
            builder.append(",\"seekerMsMax\":").append(formatMs(perf.seekerMsMax()));
            builder.append(",\"collisionMsMean\":").append(formatMs(perf.collisionMsMean()));
            builder.append(",\"collisionMsMax\":").append(formatMs(perf.collisionMsMax()));
            builder.append(",\"totalStepMs\":").append(formatMs(perf.totalStepMs()));
            builder.append('}');
        }
        builder.append('}');
        return builder.toString();
    }

    private static String formatMs(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private static void appendVector(StringBuilder builder, Vec3d vector) {
        builder.append('[')
                .append(String.format(Locale.ROOT, "%.3f", vector.x())).append(',')
                .append(String.format(Locale.ROOT, "%.3f", vector.y())).append(',')
                .append(String.format(Locale.ROOT, "%.3f", vector.z())).append(']');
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
}
