package com.verr1.simlib.core.lod;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.GameplayRadarRole;
import com.verr1.simlib.core.radar.RadarDetectionKind;
import com.verr1.simlib.core.radar.RadarDisplayProjection;
import com.verr1.simlib.core.radar.RadarEcho;
import com.verr1.simlib.core.radar.RadarOperatingMode;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarReferenceFrame;
import com.verr1.simlib.core.radar.RadarScanPattern;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetSpan;
import com.verr1.simlib.core.radar.RadarTargetSpanRetention;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression coverage for the authoritative ship display layer.
 *
 * <p>Each test pins one of the display defects the layer was introduced to fix: ships vanishing
 * from the scope while the sweep sits off boresight, display angles disagreeing with the scanned
 * geometry, targets lingering in the PPI afterglow, and whole hulls being dropped when the
 * adaptive scatter sampler misses them.</p>
 */
class RadarTargetDisplayLayerTest {

    @Test
    void offBoresightSweepStillProducesTargetSpans() {
        // The display projection must not re-gate cells against the beam half width: cell
        // angles are anchored to the scan reference frame, so a sweep 30 deg off boresight
        // legally reports +-30 deg angles. Gating them deleted the whole ship from the scope.
        LodWorld world = new LodWorld("display-off-boresight", 4.0, () -> {});
        double sweep = Math.toRadians(30.0);
        double range = 400.0;
        Vec3d shipPosition = new Vec3d(
                Math.sin(sweep) * range, 0.0, Math.cos(sweep) * range
        );
        world.putPhysicalEntity(hull("ship", shipPosition));
        RadarReferenceFrame anchor = RadarReferenceFrame.of(
                Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0)
        );
        RadarQuery query = beamQuery(
                "off-boresight-radar", normalize(shipPosition), anchor
        );

        RadarQueryResult result = world.queryRadar(query);
        List<RadarTargetSpan> spans = RadarDisplayProjection.spans(query, result, 0.0, 0.0);

        RadarTargetSpan ship = span(spans, "ship");
        // The reported angle is the true bearing in the anchor frame, which is what the scope
        // x axis plots. A boresight-relative angle (~0) would put the ship in the wrong column.
        assertEquals(sweep, ship.azimuthRadians(), Math.toRadians(1.5),
                "display azimuth must be the anchor-frame bearing: " + ship);
        assertTrue(ship.azimuthMinRadians() > Math.toRadians(20.0), ship.toString());
        assertTrue(ship.rangeMeters() > 0.0 && ship.rangeMeters() < range + 20.0, ship.toString());
    }

    @Test
    void displayAzimuthMatchesTheScannedGeometryAcrossTheSector() {
        // Sweep the whole sector and confirm the reported display azimuth tracks the true
        // bearing of each ship, i.e. the scope x axis really is the geometric angle.
        LodWorld world = new LodWorld("display-axis", 4.0, () -> {});
        RadarReferenceFrame anchor = RadarReferenceFrame.of(
                Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0)
        );
        double range = 350.0;
        for (double degrees = -30.0; degrees <= 30.0; degrees += 15.0) {
            double bearing = Math.toRadians(degrees);
            Vec3d position = new Vec3d(
                    Math.sin(bearing) * range, 0.0, Math.cos(bearing) * range
            );
            world.putPhysicalEntity(hull("ship" + Math.round(degrees), position));
        }
        for (double degrees = -30.0; degrees <= 30.0; degrees += 15.0) {
            double bearing = Math.toRadians(degrees);
            Vec3d pointing = new Vec3d(
                    Math.sin(bearing) * range, 0.0, Math.cos(bearing) * range
            );
            RadarQuery query = beamQuery(
                    "axis-radar", normalize(pointing), anchor
            );
            List<RadarTargetSpan> spans = RadarDisplayProjection.spans(
                    query, world.queryRadar(query), 0.0, 0.0
            );
            RadarTargetSpan ship = span(spans, "ship" + Math.round(degrees));
            assertEquals(bearing, ship.azimuthRadians(), Math.toRadians(1.5),
                    "scope angle must equal the scanned bearing at " + degrees + " deg: " + ship);
        }
    }

    @Test
    void searchFrameCarriesTargetSpansAndKeepsThemOutOfTheAfterglow() {
        LodWorld world = new LodWorld("display-search-frame", 4.0, () -> {});
        world.putPhysicalEntity(hull("ship", new Vec3d(0.0, 0.0, 600.0)));
        GameplayRadarProfile profile = searchProfile();

        SearchRadarFrame detected = null;
        for (int step = 0; step < 400 && detected == null; step++) {
            long timestamp = 1_000_000_000L + step * profile.updateIntervalNanos();
            SearchRadarFrame frame = world.updateSearchRadar(new SearchRadarRequest(
                    platform("display-search-radar", timestamp), profile
            ));
            if (frame.updated() && !frame.targetSpans().isEmpty()) {
                detected = frame;
            }
        }
        assertTrue(detected != null, "the sector sweep must eventually illuminate the ship");
        RadarTargetSpan ship = span(detected.targetSpans(), "ship");
        assertTrue(ship.rangeMeters() > 0.0, ship.toString());
        // The span is a per-frame element with no accumulated history, and the phosphor field
        // must stay free of target energy so the ship cannot fade out slowly behind the sweep.
        assertTrue(detected.persistentField().isEmpty(),
                "targets must not enter the PPI afterglow: " + detected.persistentField());
    }

    @Test
    void forcedHullLinkKeepsTheShipWhenTheScatterPassFindsNothing() {
        // Zero adaptive rays: every scatter cell reports "unknown" and the fine pass cannot
        // resolve the hull. The forced radar-to-hull probes must still link the body, exactly
        // like the RWR footprint rule, so a plainly visible ship is never silently dropped.
        LodWorld world = new LodWorld("display-forced-link", 4.0, () -> {});
        world.putPhysicalEntity(hull("ship", new Vec3d(0.0, 0.0, 300.0)));
        RadarQuery query = beamQuery(
                "forced-link-radar", new Vec3d(0.0, 0.0, 1.0),
                RadarReferenceFrame.of(
                        Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0)
                )
        );

        RadarQueryResult result = world.queryRadar(query);
        RadarEcho echo = result.echoes().stream()
                .filter(candidate -> "ship".equals(candidate.targetId()))
                .findFirst().orElseThrow(() -> new AssertionError(
                        "forced hull link must keep the echo: " + result.echoes()));
        assertFalse(echo.extentCells().isEmpty(), echo.toString());
        List<RadarTargetSpan> spans = RadarDisplayProjection.spans(query, result, 0.0, 0.0);
        assertTrue(spans.stream().anyMatch(item -> "ship".equals(item.sourceId())),
                spans.toString());
    }

    @Test
    void fullyBlockedHullIsNotResurrectedByTheForcedLink() {
        // The forced link must probe the real surface, never the bounding-box shell: a blocker
        // covering the hull has to stay a physical miss.
        LodWorld world = new LodWorld("display-forced-link-blocked", 4.0, () -> {});
        world.putPhysicalEntity(hull("ship", new Vec3d(0.0, 0.0, 300.0)));
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "wall",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-40.0, -40.0, -1.0), new Vec3d(40.0, 40.0, 1.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 150.0), Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        RadarQuery query = beamQuery(
                "forced-link-blocked-radar", new Vec3d(0.0, 0.0, 1.0),
                RadarReferenceFrame.of(
                        Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0)
                )
        );

        RadarQueryResult result = world.queryRadar(query);

        assertTrue(result.echoes().stream().noneMatch(echo -> "ship".equals(echo.targetId())),
                "a fully shadowed hull must stay undetected: " + result.echoes());
    }

    @Test
    void spanCoversTheWholeHullRegardlessOfWhichPartTheBeamIlluminates() {
        // A long ship straddling the beam: the dwell only illuminates part of it, but the drawn
        // element has to be the complete hull at once. Comparing a boresight dwell with one
        // aimed at the ship's near end pins that the drawn extent does not grow with the sweep.
        LodWorld world = new LodWorld("display-whole-hull", 4.0, () -> {});
        double range = 220.0;
        world.putPhysicalEntity(longHull("ship", new Vec3d(0.0, 0.0, range), 40));
        RadarReferenceFrame anchor = RadarReferenceFrame.of(
                Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0)
        );

        RadarQuery centred = beamQuery("hull-centre", new Vec3d(0.0, 0.0, 1.0), anchor);
        RadarTargetSpan centredSpan = span(
                RadarDisplayProjection.spans(centred, world.queryRadar(centred), 0.0, 0.0),
                "ship"
        );
        // The hull spans far more than one beam width, so a per-dwell aggregate could not.
        assertTrue(centredSpan.azimuthWidthRadians() > 2.0 * centred.beamAzHalfWidthRadians(),
                "the drawn line must span the whole hull, not the beam: " + centredSpan);

        double edge = Math.atan2(-20.0, range);
        RadarQuery offCentre = beamQuery(
                "hull-edge", normalize(new Vec3d(Math.sin(edge), 0.0, Math.cos(edge))), anchor
        );
        RadarTargetSpan offCentreSpan = span(
                RadarDisplayProjection.spans(offCentre, world.queryRadar(offCentre), 0.0, 0.0),
                "ship"
        );
        // Same hull, different illuminated part: both dwells must draw essentially the same
        // whole-hull element. Only the self-occlusion silhouette may shift slightly with the
        // aspect, so the outlines are compared with a small angular tolerance rather than
        // bit-for-bit; what must not happen is the extent growing with the sweep.
        assertEquals(centredSpan.azimuthMinRadians(), offCentreSpan.azimuthMinRadians(),
                Math.toRadians(2.0), "hull outline must not depend on the dwell: "
                        + centredSpan + " vs " + offCentreSpan);
        assertEquals(centredSpan.azimuthMaxRadians(), offCentreSpan.azimuthMaxRadians(),
                Math.toRadians(2.0), "hull outline must not depend on the dwell: "
                        + centredSpan + " vs " + offCentreSpan);
        // Both dwells cover most of the true angular size of the hull (40 m at 220 m).
        double geometricWidth = 2.0 * Math.atan2(20.0, range);
        assertTrue(centredSpan.azimuthWidthRadians() > 0.8 * geometricWidth,
                "centred dwell must draw the whole hull: " + centredSpan);
        assertTrue(offCentreSpan.azimuthWidthRadians() > 0.8 * geometricWidth,
                "off-centre dwell must draw the whole hull too: " + offCentreSpan);
    }

    @Test
    void detectedSpanIsHeldForThreeSecondsThenDropped() {
        RadarTargetSpanRetention retention = new RadarTargetSpanRetention();
        assertEquals(3_000_000_000L, retention.holdNanos(),
                "the ship element must be held for 3 s by default");
        RadarTargetSpan detected = sampleSpan("ship", 500.0);

        long detectedAt = 10_000_000_000L;
        assertEquals(1, retention.update(detectedAt, List.of(detected)).size());
        // No new detection for 2.5 s: the element stays, unchanged and undimmed.
        List<RadarTargetSpan> held = retention.snapshot(detectedAt + 2_500_000_000L);
        assertEquals(1, held.size(), held.toString());
        assertEquals(detected, held.get(0), "a held element must not be altered or decayed");
        // Past the hold time it disappears in one step; there is no fading tail.
        assertTrue(retention.snapshot(detectedAt + 3_000_000_000L).isEmpty(),
                "the element must be dropped once the hold time elapsed");
    }

    @Test
    void newDetectionReplacesTheHeldSpanAndRestartsTheHold() {
        RadarTargetSpanRetention retention = new RadarTargetSpanRetention();
        long first = 5_000_000_000L;
        retention.update(first, List.of(sampleSpan("ship", 500.0)));

        long second = first + 2_000_000_000L;
        RadarTargetSpan moved = sampleSpan("ship", 700.0);
        List<RadarTargetSpan> updated = retention.update(second, List.of(moved));

        assertEquals(1, updated.size(), "one target must stay one element: " + updated);
        assertEquals(700.0, updated.get(0).rangeMeters(), 1.0e-9,
                "a fresh detection must move the element instead of adding a second one");
        // The hold restarts from the newer detection, i.e. 2 s after the first one it is alive.
        assertEquals(1, retention.snapshot(first + 4_500_000_000L).size(),
                "the hold time must restart when the position is updated");
    }

    @Test
    void searchRadarKeepsTheShipElementBetweenSweeps() {
        LodWorld world = new LodWorld("display-hold-scan", 4.0, () -> {});
        world.putPhysicalEntity(hull("ship", new Vec3d(0.0, 0.0, 600.0)));
        GameplayRadarProfile profile = searchProfile();

        long detectedAt = Long.MIN_VALUE;
        long start = 1_000_000_000L;
        int detectedStep = -1;
        for (int step = 0; step < 400 && detectedStep < 0; step++) {
            long timestamp = start + step * profile.updateIntervalNanos();
            SearchRadarFrame frame = world.updateSearchRadar(new SearchRadarRequest(
                    platform("hold-scan-radar", timestamp), profile
            ));
            if (frame.updated() && !frame.targetSpans().isEmpty()) {
                detectedStep = step;
                detectedAt = timestamp;
            }
        }
        assertTrue(detectedStep >= 0, "the sector sweep must eventually illuminate the ship");

        // One update interval later the beam has moved on, but the element must still be there:
        // it used to flash for a single frame per scan period.
        SearchRadarFrame next = world.updateSearchRadar(new SearchRadarRequest(
                platform("hold-scan-radar", detectedAt + profile.updateIntervalNanos()), profile
        ));
        assertTrue(next.targetSpans().stream().anyMatch(span -> "ship".equals(span.sourceId())),
                "the ship element must be held after the beam moved on: " + next.targetSpans());
        assertTrue(next.persistentField().isEmpty(),
                "holding the element must not put targets into the afterglow: "
                        + next.persistentField());
    }

    private static RadarTargetSpan span(List<RadarTargetSpan> spans, String sourceId) {
        return spans.stream()
                .filter(span -> sourceId.equals(span.sourceId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "missing display span for " + sourceId + ": " + spans));
    }

    /** Elliptical 3 dB beam matching the viewer search profile, with a wide cone gate. */
    private static RadarQuery beamQuery(
            String radarId,
            Vec3d pointing,
            RadarReferenceFrame anchor
    ) {
        return new RadarQuery(
                radarId, Vec3d.ZERO, pointing, new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO,
                Math.toRadians(45.0), 4_800.0,
                100_000_000.0, 1.0, 1.0, 0.03,
                1.0e-12, 0.0, RadarWaveform.FMCW,
                16, 256, 3,
                "radar-platform", 0.5,
                RadarSensorProfile.gameplayBalanced(), 0L,
                Math.toRadians(3.0), Math.toRadians(4.0),
                anchor, RadarOperatingMode.SRC, RadarScanPattern.RASTER
        );
    }

    private static GameplayRadarProfile searchProfile() {
        return new GameplayRadarProfile(
                "display-search", GameplayRadarRole.SEARCH,
                Math.toRadians(45.0), Math.toRadians(8.0), Math.toRadians(6.0),
                Math.toRadians(60.0),
                1.0, 4_800.0,
                4_000_000_000L, 50_000_000L, 5_000_000_000L,
                0.0, 0.0, 0.55, 32,
                100_000_000.0, 1.0, 1.0, 0.03, 1.0e-12,
                256, 3, RadarSensorProfile.gameplayBalanced(),
                Math.toRadians(3.0), Math.toRadians(4.0),
                Math.toRadians(-5.0), Math.toRadians(15.0)
        );
    }

    private static RadarPlatformState platform(String radarId, long timestamp) {
        return new RadarPlatformState(
                radarId, "ownship", Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO, timestamp, timestamp / 1_000_000L
        );
    }

    /** A 3x1x3 block hull with authoritative exposed faces, centred on the given position. */
    private static PhysicalCubeEntity hull(String id, Vec3d center) {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                faces.addAll(sixFaces(x, 0, z));
            }
        }
        BodyBounds bounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0), new Vec3d(3.0, 1.0, 3.0)
        );
        PhysicalCubeEntity entity = new PhysicalCubeEntity(
                id, PhysicalCubeEntity.Type.PHYSICAL_BODY, bounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        center, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(4), faces
        );
        return entity;
    }

    /** A 1-block-tall hull stretched along x, so it covers many azimuth cells. */
    private static PhysicalCubeEntity longHull(String id, Vec3d center, int lengthBlocks) {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (int x = 0; x < lengthBlocks; x++) {
            faces.addAll(sixFaces(x, 0, 0));
        }
        BodyBounds bounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0), new Vec3d(lengthBlocks, 1.0, 1.0)
        );
        return new PhysicalCubeEntity(
                id, PhysicalCubeEntity.Type.PHYSICAL_BODY, bounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        center, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(4), faces
        );
    }

    /** Minimal display element used to pin the retention semantics on their own. */
    private static RadarTargetSpan sampleSpan(String sourceId, double range) {
        return new RadarTargetSpan(
                sourceId, RadarDetectionKind.DIRECT, 4, 0,
                0.0, 0.0, range,
                -0.02, 0.02, -0.01, 0.01,
                range - 5.0, range + 5.0,
                1.0e-9, 12.0, 0.0, 0.8, 6,
                null
        );
    }

    private static List<ExposedGridFace> sixFaces(int x, int y, int z) {
        List<ExposedGridFace> faces = new ArrayList<>();
        for (SensorFace face : SensorFace.values()) {
            faces.add(new ExposedGridFace(
                    x, y, z, face, 293.0, 0.0f, true, SensorMaterialProfile.METAL_ID
            ));
        }
        return faces;
    }

    private static Vec3d normalize(Vec3d value) {
        double length = Math.sqrt(
                value.x() * value.x() + value.y() * value.y() + value.z() * value.z()
        );
        return new Vec3d(value.x() / length, value.y() / length, value.z() / length);
    }
}
