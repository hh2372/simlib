package com.verr1.simlib.core.hud;

import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.radar.RadarDetectionKind;
import com.verr1.simlib.core.radar.RadarRwrWarning;
import com.verr1.simlib.core.radar.RadarTargetSpan;
import com.verr1.simlib.core.radar.RadarWeaponStatus;
import com.verr1.simlib.core.radar.RadarTrack;
import com.verr1.simlib.core.radar.SearchRadarFrame;

import java.util.List;
import java.util.Objects;

/**
 * Builds a core-neutral HUD frame from radar/IR results and projected world boxes. The
 * renderer only consumes this frame; no sensor physics or display reconstruction happens on
 * the render thread.
 */
public final class HudFrameFactory {
    private static final double RADAR_SCOPE_HALF_ANGLE = Math.PI * 0.25;
    /** Minimum drawn half length so an unresolved point target stays a visible line. */
    private static final double TARGET_LINE_MIN_HALF_LENGTH = 3.0;

    private HudFrameFactory() {
    }

    public static HudFrame build(
            long timestampNanos,
            long version,
            SearchRadarFrame radarFrame,
            IrSeekerFrameResult infrared,
            WorldBoxProjector.CameraView camera,
            List<WorldBoxProjector.WorldBox> boxes,
            HudLayout layout
    ) {
        return build(
                timestampNanos,
                version,
                radarFrame,
                infrared,
                camera,
                boxes,
                List.of(),
                List.of(),
                layout
        );
    }

    public static HudFrame build(
            long timestampNanos,
            long version,
            SearchRadarFrame radarFrame,
            IrSeekerFrameResult infrared,
            WorldBoxProjector.CameraView camera,
            List<WorldBoxProjector.WorldBox> boxes,
            List<RadarRwrWarning> rwrWarnings,
            List<RadarWeaponStatus> weapons,
            HudLayout layout
    ) {
        HudFrameBuilder builder = new HudFrameBuilder(timestampNanos, version, timestampNanos);
        if (radarFrame != null) {
            builder.withRadarId(radarFrame.radarId());
            String key = "radar-" + radarFrame.radarId();
            HudImageData image = radarPpiImage(
                    radarFrame, 96, 64, radarMaxRange(radarFrame)
            );
            builder.withImage(image);
            builder.add(new HudImageCommand(
                    key,
                    HudLayer.RADAR_PPI,
                    layout.radar().x(),
                    layout.radar().y(),
                    layout.radar().width(),
                    layout.radar().height(),
                    key,
                    1.0
            ));
        }
        if (infrared != null) {
            builder.withIrSeekerId(infrared.seekerId());
            String key = "ir-" + infrared.seekerId();
            HudImageData image = irImage(infrared);
            builder.withImage(image);
            builder.add(new HudImageCommand(
                    key,
                    HudLayer.IR_IMAGE,
                    layout.ir().x(),
                    layout.ir().y(),
                    layout.ir().width(),
                    layout.ir().height(),
                    key,
                    1.0
            ));
        }
        if (boxes != null && camera != null) {
            for (WorldBoxProjector.WorldBox box : boxes) {
                WorldBoxProjector.ScreenBox screen = WorldBoxProjector.project(box, camera);
                if (screen.visible()) {
                    builder.add(new HudBoxCommand(
                            box.label().isBlank() ? "world-box" : box.label(),
                            HudLayer.WORLD_BOX,
                            screen.x(),
                            screen.y(),
                            screen.width(),
                            screen.height(),
                            box.colorArgb(),
                            box.label()
                    ));
                }
            }
        }
        if (radarFrame != null) {
            appendTargetSpans(builder, radarFrame, layout.radar());
            appendTracks(builder, radarFrame.tracks(), layout.contacts());
        }
        if (rwrWarnings != null) {
            appendRwrWarnings(builder, rwrWarnings, layout.rwr());
        }
        if (weapons != null) {
            appendWeapons(builder, weapons, layout.weapons());
        }
        return builder.build();
    }

    /**
     * Independent ship/target vector layer, drawn on top of the PPI phosphor image and fully
     * separate from it. Each authoritative {@link RadarTargetSpan} becomes exactly one green
     * horizontal line spanning the span's whole-hull azimuth extent at its measured range, so
     * a ship appears as one complete element the moment it is detected instead of unfolding
     * while the beam crosses it. The layer has no persistence of its own: the hold time lives
     * in the backend ({@code RadarTargetSpanRetention}), and the line is drawn at full
     * brightness for as long as the frame reports the span, then disappears in one step.
     */
    private static void appendTargetSpans(
            HudFrameBuilder builder,
            SearchRadarFrame frame,
            HudRect panel
    ) {
        if (panel == null || frame.targetSpans().isEmpty()) {
            return;
        }
        double maxRange = radarMaxRange(frame);
        if (!(maxRange > 0.0)) {
            return;
        }
        for (RadarTargetSpan target : frame.targetSpans()) {
            if (target.kind() == RadarDetectionKind.CLUTTER) {
                continue;
            }
            double range = target.rangeMeters();
            if (!Double.isFinite(range) || range <= 0.0 || range > maxRange) {
                continue;
            }
            double minAzimuth = clampAngle(target.azimuthMinRadians());
            double maxAzimuth = clampAngle(target.azimuthMaxRadians());
            double x1 = panel.x() + scopeFraction(minAzimuth) * panel.width();
            double x2 = panel.x() + scopeFraction(maxAzimuth) * panel.width();
            double y = panel.y() + (1.0 - range / maxRange) * panel.height();
            // A point target still has to be a visible line element, not a zero-length stroke.
            double centerX = (x1 + x2) * 0.5;
            double halfLength = Math.max(TARGET_LINE_MIN_HALF_LENGTH, (x2 - x1) * 0.5);
            builder.add(new HudLineCommand(
                    "target-" + target.kind() + '-' + target.sourceId(),
                    HudLayer.RADAR_TARGET,
                    centerX - halfLength, y, centerX + halfLength, y,
                    targetColorArgb(target.kind()),
                    1.5
            ));
        }
    }

    private static int targetColorArgb(RadarDetectionKind kind) {
        return switch (kind) {
            case DECOY -> 0xff7ad0ff;
            case MULTIPATH -> 0xffffcc76;
            default -> 0xff78ffaa;
        };
    }

    private static double clampAngle(double azimuth) {
        if (!Double.isFinite(azimuth)) {
            return 0.0;
        }
        return Math.max(-RADAR_SCOPE_HALF_ANGLE, Math.min(RADAR_SCOPE_HALF_ANGLE, azimuth));
    }

    private static double scopeFraction(double azimuth) {
        return azimuth / (2.0 * RADAR_SCOPE_HALF_ANGLE) + 0.5;
    }

    private static void appendTracks(
            HudFrameBuilder builder,
            List<RadarTrack> tracks,
            HudRect panel
    ) {
        int limit = Math.min(12, tracks.size());
        for (int index = 0; index < limit; index++) {
            RadarTrack track = tracks.get(index);
            String line = "%s range=%.0fm az=%.0f snr=%.1f"
                    .formatted(
                            track.attributes() == null
                                    || track.attributes().displayName().isBlank()
                                    ? shortId(track.targetId()) : track.attributes().displayName(),
                            track.measuredRange(),
                            Math.toDegrees(track.signedAzimuthRadians()),
                            track.snr()
                    );
            builder.add(textAt(
                    panel, index, "contact-" + track.targetId(), line, 0xffd0ffe0, HudLayer.CONTACTS
            ));
        }
    }

    private static void appendRwrWarnings(
            HudFrameBuilder builder,
            List<RadarRwrWarning> warnings,
            HudRect panel
    ) {
        int limit = Math.min(8, warnings.size());
        for (int index = 0; index < limit; index++) {
            RadarRwrWarning warning = warnings.get(index);
            String line = "%s %s range=%.0fm threat=%.0f%%"
                    .formatted(
                            warning.lockSignal() ? "LOCK" : "EMIT",
                            warning.radarId(),
                            warning.estimatedRangeMeters(),
                            warning.threatLevel() * 100.0
                    );
            builder.add(textAt(
                    panel, index, "rwr-" + warning.radarId(), line, 0xffff8080, HudLayer.RWR
            ));
        }
    }

    private static void appendWeapons(
            HudFrameBuilder builder,
            List<RadarWeaponStatus> weapons,
            HudRect panel
    ) {
        int limit = Math.min(8, weapons.size());
        for (int index = 0; index < limit; index++) {
            RadarWeaponStatus weapon = weapons.get(index);
            String line = "%s %s target=%s"
                    .formatted(
                            weapon.weaponId(),
                            weapon.state().name(),
                            shortId(weapon.targetId())
                    );
            builder.add(textAt(
                    panel, index, "weapon-" + weapon.weaponId(), line, 0xffffe080, HudLayer.WEAPON
            ));
        }
    }

    private static HudTextCommand textAt(
            HudRect panel,
            int index,
            String id,
            String text,
            int colorArgb,
            HudLayer layer
    ) {
        double x = panel == null ? 8.0 : panel.x() + 4.0;
        double y = panel == null ? 8.0 + index * 10.0 : panel.y() + 4.0 + index * 10.0;
        return new HudTextCommand(id, layer, x, y, text, colorArgb, 1.0);
    }

    private static String shortId(String value) {
        if (value == null || value.isBlank()) {
            return "?";
        }
        int separator = value.lastIndexOf(':');
        String tail = separator >= 0 ? value.substring(separator + 1) : value;
        return tail.length() <= 8 ? tail : tail.substring(0, 8);
    }

    /**
     * PPI phosphor image. This is clutter/environment residue only: targets are emitted as an
     * independent vector layer by {@link #appendTargetSpans}, never rasterized into this image.
     */
    public static HudImageData radarPpiImage(
            SearchRadarFrame frame,
            int width,
            int height,
            double maxRange
    ) {
        Objects.requireNonNull(frame, "frame");
        byte[] rgba = new byte[width * height * 4];
        double maxPower = 1.0e-12;
        for (SearchRadarFrame.PersistentCellView cell : frame.persistentField()) {
            maxPower = Math.max(maxPower, cell.power());
        }
        for (SearchRadarFrame.PersistentCellView cell : frame.persistentField()) {
            if (!(cell.power() > 0.0) || Math.abs(cell.azimuthRadians()) > RADAR_SCOPE_HALF_ANGLE
                    || cell.rangeMeters() > maxRange) {
                continue;
            }
            int px = (int) Math.floor(
                    (cell.azimuthRadians() / (2.0 * RADAR_SCOPE_HALF_ANGLE) + 0.5) * width
            );
            int py = (int) Math.floor(
                    (1.0 - cell.rangeMeters() / maxRange) * (height - 1)
            );
            if (px < 0 || px >= width || py < 0 || py >= height) {
                continue;
            }
            double strength = Math.sqrt(cell.power() / Math.max(1.0e-30, maxPower));
            int offset = (py * width + px) * 4;
            rgba[offset] = (byte) Math.round(30 + 170 * strength);
            rgba[offset + 1] = (byte) Math.round(90 + 160 * strength);
            rgba[offset + 2] = (byte) Math.round(50 + 90 * strength);
            rgba[offset + 3] = (byte) 255;
        }
        return new HudImageData("radar-" + frame.radarId(), width, height, rgba);
    }

    public static HudImageData irImage(IrSeekerFrameResult result) {
        Objects.requireNonNull(result, "result");
        int width = result.width();
        int height = result.height();
        byte[] rgba = new byte[width * height * 4];
        float[] values = result.radiance();
        float peak = Math.max(1.0e-6f, result.peakRadiance());
        for (int index = 0; index < values.length; index++) {
            float normalized = Math.max(0.0f, Math.min(1.0f, values[index] / peak));
            int offset = index * 4;
            rgba[offset] = (byte) Math.round(12 + 243 * Math.min(1.0f, normalized * 1.45f));
            rgba[offset + 1] = (byte) Math.round(
                    18 + 210 * Math.max(0.0f, Math.min(1.0f, (normalized - 0.18f) * 1.55f))
            );
            rgba[offset + 2] = (byte) Math.round(
                    28 + 90 * Math.max(0.0f, Math.min(1.0f, (normalized - 0.65f) * 2.8f))
            );
            rgba[offset + 3] = (byte) 255;
        }
        return new HudImageData("ir-" + result.seekerId(), width, height, rgba);
    }

    private static double radarMaxRange(SearchRadarFrame frame) {
        double max = 4_800.0;
        for (SearchRadarFrame.PersistentCellView cell : frame.persistentField()) {
            if (Double.isFinite(cell.rangeMeters())) {
                max = Math.max(max, cell.rangeMeters());
            }
        }
        for (RadarTargetSpan target : frame.targetSpans()) {
            if (Double.isFinite(target.rangeMaxMeters())) {
                max = Math.max(max, target.rangeMaxMeters());
            }
        }
        return max;
    }

    public record HudLayout(
            HudRect radar,
            HudRect ir,
            HudRect contacts,
            HudRect rwr,
            HudRect weapons
    ) {
        public HudLayout(HudRect radar, HudRect ir) {
            this(radar, ir, null, null, null);
        }

        public HudLayout {
            Objects.requireNonNull(radar, "radar");
            Objects.requireNonNull(ir, "ir");
        }
    }

    public record HudRect(
            double x,
            double y,
            double width,
            double height
    ) {
    }
}
