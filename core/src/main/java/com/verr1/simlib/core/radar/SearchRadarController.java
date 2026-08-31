package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Sector-scanning, entity-ID based search radar with track-while-scan memory. */
public final class SearchRadarController {
    private final GameplayRadarProfile profile;
    private final RadarTrackManager trackManager = new RadarTrackManager();
    private final RadarTargetMemory targetMemory;
    /** PPI signal field: clutter/environment phosphor only, never target echoes. */
    private final RadarPpiField ppiField;
    /** Ship display elements: whole-hull vector spans held for their hold time. */
    private final RadarTargetSpanRetention targetSpans = new RadarTargetSpanRetention();
    private RadarReferenceFrame scanAnchor;
    private long scanPhaseNanos = Long.MIN_VALUE;
    private long nextUpdateNanos = Long.MIN_VALUE;
    private SearchRadarFrame previous;

    public SearchRadarController(GameplayRadarProfile profile) {
        this(profile, null);
    }

    public SearchRadarController(
            GameplayRadarProfile profile,
            RadarTargetMemory targetMemory
    ) {
        this.profile = Objects.requireNonNull(profile, "profile");
        this.targetMemory = targetMemory;
        if (profile.role() != GameplayRadarRole.SEARCH) {
            throw new IllegalArgumentException("search radar controller requires SEARCH profile");
        }
        this.ppiField = new RadarPpiField(
                profile.beamAzHalfWidthRadians(),
                profile.beamElHalfWidthRadians(),
                profile.processingProfile().rangeResolutionMeters()
        );
    }

    public GameplayRadarProfile profile() {
        return profile;
    }

    public synchronized SearchRadarFrame update(SearchRadarRequest request, RadarQueryExecutor executor) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(executor, "executor");
        RadarPlatformState platform = request.platform();
        long now = platform.timestampNanos();
        if (previous != null && now < nextUpdateNanos) {
            // Held frames must still age the display elements, otherwise a radar whose
            // update interval is long would keep an expired ship line on the scope.
            return previous.held(now, targetSpans.snapshot(now));
        }

        long phaseNanos = Math.floorMod(now, profile.scanPeriodNanos());
        if (scanAnchor == null
                || scanPhaseNanos == Long.MIN_VALUE
                || phaseNanos < scanPhaseNanos) {
            scanAnchor = RadarReferenceFrame.of(
                    platform.origin(), platform.forward(), platform.up()
            );
        }
        scanPhaseNanos = phaseNanos;
        double scanAzimuth = scanAzimuth(now);
        double scanElevation = scanElevation(now);
        Vec3d azimuthPointing = GameplayRadarMath.normalize(
                GameplayRadarMath.rotateAroundAxis(platform.forward(), platform.up(), scanAzimuth),
                platform.forward()
        );
        Vec3d right = GameplayRadarMath.normalize(
                GameplayRadarMath.cross(platform.up(), platform.forward()),
                new Vec3d(1.0, 0.0, 0.0)
        );
        Vec3d pointing = GameplayRadarMath.normalize(
                // Negate so a positive elevation tilts the beam up, matching the profile range.
                GameplayRadarMath.rotateAroundAxis(azimuthPointing, right, -scanElevation),
                azimuthPointing
        );
        RadarQuery query = profile.query(
                platform, pointing, profile.acquisitionHalfAngleRadians(), scanAnchor
        );
        RadarQueryResult queryResult = executor.query(query);
        // Targets are projected into independent display spans; only the environment residue
        // ages in the PPI field, so a ship can never leave an afterglow trail behind it.
        ppiField.decayTo(now);
        // The whole-hull element appears as soon as the beam detects the ship and is then
        // held (unchanged, never dimmed) until a newer detection replaces it or the hold
        // time expires, so a scanning beam does not make the ship line flash once per scan.
        List<RadarTargetSpan> heldSpans = this.targetSpans.update(
                now, RadarDisplayProjection.spans(query, queryResult, 0.0, 0.0)
        );
        List<RadarTrack> tracks = trackManager.update(
                platform.radarId(), now, 0.0, queryResult, profile.coastNanos(),
                profile.acquireSnr(), profile.maintainSnr(), trackGate()
        ).stream()
                .map(track -> track.coasting()
                        ? refreshFromMemory(track, platform, now) : track)
                .filter(track -> !Double.isFinite(track.measuredRange())
                        || (track.measuredRange() >= profile.minimumRange()
                        && track.measuredRange() <= profile.maximumRange()))
                .filter(track -> modeVelocityGate(
                        profile.operatingMode(), track.radialVelocity()
                ))
                .limit(profile.maxTracks())
                .toList();
        GameplayRadarMode mode = tracks.isEmpty()
                ? GameplayRadarMode.SEARCH
                : GameplayRadarMode.TRACK_WHILE_SCAN;
        nextUpdateNanos = saturatingAdd(now, profile.updateIntervalNanos());
        previous = new SearchRadarFrame(
                platform.radarId(), mode, now, true, scanAzimuth, scanElevation, tracks, queryResult,
                ppiField.snapshot(now), profile.operatingMode(), heldSpans
        );
        return previous;
    }

    private RadarTrack refreshFromMemory(
            RadarTrack track,
            RadarPlatformState platform,
            long now
    ) {
        if (targetMemory == null) {
            return track;
        }
        Optional<RadarTargetState> remembered = targetMemory.predict(
                track.targetId(), now, profile.coastNanos()
        );
        if (remembered.isEmpty()) {
            return track;
        }
        RadarTargetState target = remembered.get();
        var offset = GameplayRadarMath.subtract(target.position(), platform.origin());
        double range = GameplayRadarMath.length(offset);
        if (range < profile.minimumRange() || range > profile.maximumRange()) {
            return track;
        }
        var direction = GameplayRadarMath.normalize(offset, platform.forward());
        var angles = GameplayRadarMath.angles(platform.forward(), platform.up(), direction);
        return new RadarTrack(
                track.radarId(), track.targetId(), track.kind(),
                range, track.radialVelocity(), angles.azimuth(), angles.elevation(),
                track.snr(), track.confidence(),
                track.lastSeenNanos(), track.ageNanos(), true,
                track.attributes()
        );
    }

    private RadarTrackManager.TrackGate trackGate() {
        double rangeResolution = profile.processingProfile().rangeResolutionMeters();
        return new RadarTrackManager.TrackGate(
                RadarPpiField.cellAzimuthWidthRadians(profile.beamAzHalfWidthRadians()),
                RadarPpiField.cellElevationWidthRadians(profile.beamElHalfWidthRadians()),
                Double.isFinite(rangeResolution) && rangeResolution > 0.0
                        ? rangeResolution
                        : Double.POSITIVE_INFINITY
        );
    }

    public synchronized void clear() {
        trackManager.clear();
        ppiField.clear();
        scanAnchor = null;
        scanPhaseNanos = Long.MIN_VALUE;
        previous = null;
        nextUpdateNanos = Long.MIN_VALUE;
    }

    /**
     * Line-by-line raster scan: each azimuth row sweeps once across the full sector (a -> b,
     * then b -> a on the next row), and the elevation steps one beamwidth only when the
     * azimuth reaches the end of a row. One scan period covers every elevation row exactly
     * once, then the elevation returns to the first row for the next frame.
     */
    private double scanAzimuth(long timestampNanos) {
        if (profile.scanPattern() == RadarScanPattern.VERTICAL) {
            return 0.0;
        }
        int rows = Math.max(1, profile.elevationRows());
        long phaseNanos = Math.floorMod(timestampNanos, profile.scanPeriodNanos());
        double phase = phaseNanos / (double) profile.scanPeriodNanos();
        double rowPhase = (phase * rows) % 1.0;
        int row = (int) Math.floor(phase * rows) % rows;
        double half = profile.effectiveSearchAzimuthHalfAngle();
        // Even rows sweep -half -> +half, odd rows sweep +half -> -half, so the azimuth is
        // continuous across the row boundary where the elevation steps.
        return (row % 2 == 0)
                ? -half + 2.0 * half * rowPhase
                : half - 2.0 * half * rowPhase;
    }

    /** Raster elevation: constant while one azimuth row is swept, then steps one row. */
    private double scanElevation(long timestampNanos) {
        int rows = Math.max(1, profile.elevationRows());
        if (rows <= 1) {
            return profile.elevationMinRadians();
        }
        long phaseNanos = Math.floorMod(timestampNanos, profile.scanPeriodNanos());
        double phase = phaseNanos / (double) profile.scanPeriodNanos();
        int row = (int) Math.floor(phase * rows) % rows;
        return profile.elevationMinRadians()
                + (profile.elevationMaxRadians() - profile.elevationMinRadians())
                * row / (rows - 1.0);
    }

    private static long saturatingAdd(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static boolean modeVelocityGate(RadarOperatingMode mode, double radialVelocity) {
        double threshold = switch (mode) {
            case PD -> 5.0;
            case HDN -> 15.0;
            default -> 0.0;
        };
        return Math.abs(radialVelocity) >= threshold;
    }
}
