package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.debug.LodDebugWebServer;
import com.verr1.simlib.core.math.Vec3d;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Bridges the debug web server's guidance-live endpoints to the live driver. */
public final class GuidanceLiveWebHandler implements LodDebugWebServer.GuidanceLiveHandler {
    private final GuidanceLiveDriver driver;

    public GuidanceLiveWebHandler(GuidanceLiveDriver driver) {
        this.driver = Objects.requireNonNull(driver, "driver");
    }

    @Override
    public String launch(Map<String, String> query) {
        String targetId = query.getOrDefault("target", "");
        if (targetId.isBlank()) {
            return "{\"ok\":false,\"error\":\"target required\"}";
        }
        SeekerKind seeker = parseSeeker(query.getOrDefault("seeker", "RADAR"));
        double distance = parseDouble(query.get("distance"), 2_000.0);
        boolean exists = driver.scenario().vessels().stream()
                .anyMatch(vessel -> vessel.id().equals(targetId));
        if (!exists) {
            return "{\"ok\":false,\"error\":\"unknown vessel\"}";
        }
        LaunchConfig config = driver.defaultLaunch(targetId, seeker, distance);
        driver.enqueueLaunch(config);
        return "{\"ok\":true,\"missileId\":\"" + config.runLabel()
                + "\",\"seeker\":\"" + seeker + "\"}";
    }

    /**
     * Manual camera launch: origin and look direction come from the viewer camera, so a
     * user aims and fires IR/radar missiles by hand. The flight is recorded from launch
     * and saved as a test case when it ends (hit / terrain / timeout self-destruct).
     */
    @Override
    public String launchCamera(Map<String, String> query) {
        SeekerKind seeker = parseSeeker(query.getOrDefault("seeker", "RADAR"));
        Vec3d origin = new Vec3d(
                parseDouble(query.get("x"), 0.0),
                parseDouble(query.get("y"), 70.0),
                parseDouble(query.get("z"), 0.0));
        Vec3d direction = new Vec3d(
                parseDouble(query.get("dx"), 0.0),
                parseDouble(query.get("dy"), 0.0),
                parseDouble(query.get("dz"), 1.0));
        double length = GuidanceMath.length(direction);
        if (length < 1.0e-6) {
            return "{\"ok\":false,\"error\":\"zero launch direction\"}";
        }
        double flightSeconds = parseDouble(query.get("flightSeconds"), 45.0);
        // The viewer passes the camera's current FOV (zoom included) and IR resolution,
        // so the IR seeker sees exactly what the user sees on the IR window.
        double fovDegrees = parseDouble(query.get("fovDegrees"), 70.0);
        int seekerResolution = (int) parseDouble(query.get("n"), 16.0);
        // Display/guidance decoupling: seekerN overrides the seeker resolution only
        // (e.g. guidance logic at 16 while the camera IR window shows 64); the window
        // resolution itself is untouched. Default keeps the legacy coupled behavior.
        int seekerOnly = (int) parseDouble(query.get("seekerN"), seekerResolution);
        LaunchConfig config = driver.launchFromCamera(
                origin, GuidanceMath.scale(direction, 1.0 / length), seeker,
                query.get("target"), flightSeconds, fovDegrees, seekerOnly);
        return "{\"ok\":true,\"missileId\":\"" + config.runLabel()
                + "\",\"seeker\":\"" + seeker
                + "\",\"preferredTarget\":" + (config.preferredTargetId() == null
                ? "null" : "\"" + config.preferredTargetId() + "\"") + "}";
    }

    /**
     * Camera-bound fire-control radar: {@code action=on|off} toggles the publisher,
     * and any {@code x/y/z/dx/dy/dz} pose re-binds it to the camera while on. The
     * response carries the lock snapshot the viewer shows (enabled/mode/target/status).
     */
    @Override
    public String fireControl(Map<String, String> query) {
        String action = query.getOrDefault("action", "get");
        boolean hasPose = query.containsKey("x") && query.containsKey("dx");
        Vec3d origin = hasPose
                ? new Vec3d(parseDouble(query.get("x"), 0.0), parseDouble(query.get("y"), 0.0),
                        parseDouble(query.get("z"), 0.0))
                : null;
        Vec3d forward = hasPose
                ? new Vec3d(parseDouble(query.get("dx"), 0.0), parseDouble(query.get("dy"), 0.0),
                        parseDouble(query.get("dz"), 1.0))
                : null;
        if ("get".equalsIgnoreCase(action) && !hasPose) {
            return fireControlJson(driver.fireControlStatus());
        }
        // A pose-only repost just re-binds the radar to the camera; explicit on/off
        // toggles change the switch. A missing target keeps the previous designation.
        boolean enable = "get".equalsIgnoreCase(action)
                ? driver.fireControlStatus().enabled()
                : "on".equalsIgnoreCase(action) || "true".equalsIgnoreCase(action);
        String target = query.get("target");
        driver.setFireControl(enable, origin, forward,
                target == null || target.isBlank() ? driver.fireControlStatus().targetId() : target);
        return fireControlJson(driver.fireControlStatus());
    }

    private String fireControlJson(GuidanceLiveDriver.FireControlStatus status) {
        StringBuilder builder = new StringBuilder(192);
        builder.append("{\"ok\":true,\"enabled\":").append(status.enabled());
        builder.append(",\"mode\":");
        appendNullable(builder, status.mode());
        builder.append(",\"targetId\":");
        appendNullable(builder, status.targetId());
        builder.append(",\"status\":\"").append(status.status()).append("\"}");
        return builder.toString();
    }

    private static SeekerKind parseSeeker(String raw) {
        if ("IR".equalsIgnoreCase(raw)) {
            return SeekerKind.IR;
        }
        if ("DATALINK".equalsIgnoreCase(raw)) {
            return SeekerKind.DATALINK;
        }
        if ("SARH".equalsIgnoreCase(raw)) {
            return SeekerKind.SARH;
        }
        if ("PASSIVE".equalsIgnoreCase(raw)) {
            return SeekerKind.PASSIVE;
        }
        return SeekerKind.RADAR;
    }

    private static void appendNullable(StringBuilder builder, String value) {
        if (value == null) {
            builder.append("null");
        } else {
            builder.append('"').append(value).append('"');
        }
    }

    /**
     * Carrier motion endpoint. {@code action=get} returns the current motion; presets
     * cover the three standard launch conditions; {@code action=set} accepts every
     * field individually (three-axis velocity, yaw/pitch/roll and yaw rate).
     */
    @Override
    public String carrier(Map<String, String> query) {
        String action = query.getOrDefault("action", "get");
        switch (action) {
            case "preset" -> {
                String preset = query.getOrDefault("preset", "static");
                double speed = parseDouble(query.get("speed"), 12.0);
                double yaw = parseDouble(query.get("yaw"), 0.0);
                double yawRate = parseDouble(query.get("yawRate"), 8.0);
                CarrierMotion motion = switch (preset) {
                    case "straight" -> CarrierMotion.straight(speed, yaw);
                    case "turning" -> CarrierMotion.turning(speed, yaw, yawRate);
                    default -> CarrierMotion.staticHold();
                };
                driver.setCarrierMotion(motion);
            }
            case "set" -> {
                CarrierMotion current = driver.carrier() != null
                        && driver.carrier().manualMotion() != null
                        ? driver.carrier().manualMotion() : CarrierMotion.staticHold();
                CarrierMotion motion = new CarrierMotion(
                        parseDouble(query.get("vx"), current.vxMps()),
                        parseDouble(query.get("vy"), current.vyMps()),
                        parseDouble(query.get("vz"), current.vzMps()),
                        parseDouble(query.get("yaw"), current.yawDegrees()),
                        parseDouble(query.get("pitch"), current.pitchDegrees()),
                        parseDouble(query.get("roll"), current.rollDegrees()),
                        parseDouble(query.get("yawRate"), current.yawRateDegreesPerSec()),
                        "true".equalsIgnoreCase(query.getOrDefault(
                                "followHeading", "false")));
                driver.setCarrierMotion(motion);
            }
            default -> {
                // get
            }
        }
        Vessel carrier = driver.carrier();
        if (carrier == null || carrier.manualMotion() == null) {
            return "{\"ok\":true,\"carrier\":null}";
        }
        CarrierMotion motion = carrier.manualMotion();
        Vec3d pos = carrier.position();
        StringBuilder builder = new StringBuilder(384);
        builder.append("{\"ok\":true,\"carrier\":{");
        builder.append("\"id\":\"").append(carrier.id()).append('"');
        builder.append(",\"position\":[").append(String.format(
                Locale.ROOT, "%.1f,%.1f,%.1f", pos.x(), pos.y(), pos.z())).append(']');
        builder.append(",\"motion\":{");
        builder.append(String.format(Locale.ROOT,
                "\"vx\":%.2f,\"vy\":%.2f,\"vz\":%.2f,\"yaw\":%.2f,\"pitch\":%.2f,"
                        + "\"roll\":%.2f,\"yawRate\":%.2f,\"followHeading\":%s",
                motion.vxMps(), motion.vyMps(), motion.vzMps(),
                motion.yawDegrees(), motion.pitchDegrees(), motion.rollDegrees(),
                motion.yawRateDegreesPerSec(), motion.followHeading()));
        builder.append("}}}");
        return builder.toString();
    }

    /**
     * Live trajectory overlay data: vessel track history, in-flight missile trails and
     * the most recent finished trails (with their events). The 3D viewer draws these as
     * overlay polylines — the same green/yellow seeker-state logic as the run replay —
     * instead of spawning ghost-box entities into the world.
     */
    @Override
    public String trails() {
        GuidanceLiveDriver.TrailsSnapshot snapshot = driver.trailsSnapshot();
        StringBuilder builder = new StringBuilder(8192);
        builder.append("{\"ok\":true,\"t\":").append(snapshot.clockNanos());
        builder.append(",\"vesselTracks\":{");
        int vesselIndex = 0;
        for (Map.Entry<String, List<Vec3d>> entry : snapshot.vesselTracks().entrySet()) {
            if (vesselIndex++ > 0) {
                builder.append(',');
            }
            builder.append('"').append(entry.getKey()).append("\":[");
            List<Vec3d> track = entry.getValue();
            for (int i = 0; i < track.size(); i++) {
                if (i > 0) {
                    builder.append(',');
                }
                appendVec(builder, track.get(i));
            }
            builder.append(']');
        }
        builder.append("},\"active\":[");
        List<GuidanceLiveDriver.ActiveTrail> active = snapshot.active();
        for (int i = 0; i < active.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            GuidanceLiveDriver.ActiveTrail trail = active.get(i);
            builder.append("{\"id\":\"").append(trail.missileId()).append('"');
            builder.append(",\"seeker\":\"").append(trail.seekerKind()).append('"');
            builder.append(",\"points\":[");
            appendTrailPoints(builder, trail.points());
            builder.append("]}");
        }
        builder.append("],\"finished\":[");
        List<GuidanceLiveDriver.FinishedTrail> finished = snapshot.finished();
        for (int i = 0; i < finished.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            GuidanceLiveDriver.FinishedTrail trail = finished.get(i);
            builder.append("{\"id\":\"").append(trail.missileId()).append('"');
            builder.append(",\"seeker\":\"").append(trail.seekerKind()).append('"');
            builder.append(",\"hit\":").append(trail.hit());
            builder.append(",\"missReason\":\"").append(trail.missReason()).append('"');
            builder.append(",\"points\":[");
            appendTrailPoints(builder, trail.points());
            builder.append("],\"events\":[");
            List<GuidanceLiveDriver.TrailEvent> events = trail.events();
            for (int e = 0; e < events.size(); e++) {
                if (e > 0) {
                    builder.append(',');
                }
                GuidanceLiveDriver.TrailEvent event = events.get(e);
                builder.append("{\"t\":").append(event.t());
                builder.append(",\"type\":\"").append(event.type()).append('"');
                builder.append(",\"detail\":\"").append(event.detail()).append('"');
                builder.append(",\"pos\":[");
                builder.append(String.format(Locale.ROOT, "%.1f,%.1f,%.1f",
                        event.x(), event.y(), event.z()));
                builder.append("]}");
            }
            builder.append("]}");
        }
        return builder.append("]}").toString();
    }

    private static void appendTrailPoints(
            StringBuilder builder, List<GuidanceLiveDriver.TrailPoint> points
    ) {
        for (int i = 0; i < points.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            GuidanceLiveDriver.TrailPoint point = points.get(i);
            builder.append(String.format(Locale.ROOT, "[%.1f,%.1f,%.1f,%d]",
                    point.x(), point.y(), point.z(), point.locked() ? 1 : 0));
        }
    }

    private static void appendVec(StringBuilder builder, Vec3d vector) {
        builder.append(String.format(Locale.ROOT, "[%.1f,%.1f,%.1f]",
                vector.x(), vector.y(), vector.z()));
    }

    @Override
    public String flights() {
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"ok\":true,\"active\":").append(driver.activeFlightCount());
        builder.append(",\"recent\":[");
        var recent = driver.recentOutcomes();
        for (int i = 0; i < recent.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append('\"').append(recent.get(i)).append('\"');
        }
        return builder.append("]}").toString();
    }

    @Override
    public String vessels() {
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"ok\":true,\"vessels\":[");
        var vessels = driver.scenario().vessels();
        for (int i = 0; i < vessels.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            Vessel vessel = vessels.get(i);
            Vec3d pos = vessel.position();
            builder.append("{\"id\":\"").append(vessel.id()).append('\"');
            builder.append(",\"archetype\":\"").append(vessel.config().archetype()).append('\"');
            builder.append(",\"position\":[").append(String.format(
                    Locale.ROOT, "%.1f,%.1f,%.1f", pos.x(), pos.y(), pos.z())).append(']');
            builder.append('}');
        }
        return builder.append("]}").toString();
    }

    private static double parseDouble(String raw, double fallback) {
        try {
            return raw == null ? fallback : Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
