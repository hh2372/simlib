package com.verr1.simlib.core.radar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PPI signal field shared by every radar installation type (search, fire-control, active
 * seeker). Cells the beam footprint illuminated are peak-held with the latest return power
 * and their sweep timestamp refreshed; every other cell decays with the time since the last
 * scan. Echoes that fall inside the (wider) query cone but outside the beam footprint do not
 * count as a sweep. The snapshot carries each cell's {@code ageMs} (time since the beam last
 * swept it) for display diagnostics; the power value itself is already the authoritative
 * backend-decayed value and clients must not decay it again.
 *
 * <p><strong>Targets are deliberately not part of this field.</strong> A ship must appear and
 * disappear with its detection, not linger as slowly fading phosphor, so entity returns are
 * projected separately by {@link RadarDisplayProjection} into per-frame
 * {@link RadarTargetSpan} elements. This field therefore only ever holds environment/clutter
 * style residue, and {@link #update} ignores echoes entirely.</p>
 */
public final class RadarPpiField {
    private static final long TAU_NANOS = 3_000_000_000L;
    private static final int MAX_CELLS = 8192;
    private static final double FLOOR = 1.0e-12;

    private final double beamAzHalfWidth;
    private final double beamElHalfWidth;
    private final double rangeResolutionMeters;
    private final Map<RadarScanScheduler.CellKey, Entry> cells = new HashMap<>();
    private long lastUpdateNanos;

    /** Authoritative azimuth width of one resolved display/scatter cell. */
    public static double cellAzimuthWidthRadians(double beamAzHalfWidth) {
        return Math.max(
                1.0e-9,
                2.0 * beamAzHalfWidth / RadarScatterCellBuilder.AZIMUTH_CELLS_PER_BEAM
        );
    }

    /** Authoritative elevation width of one resolved display/scatter cell. */
    public static double cellElevationWidthRadians(double beamElHalfWidth) {
        return Math.max(
                1.0e-9,
                2.0 * beamElHalfWidth / RadarScatterCellBuilder.ELEVATION_CELLS_PER_BEAM
        );
    }

    public RadarPpiField(
            double beamAzHalfWidth,
            double beamElHalfWidth,
            double rangeResolutionMeters
    ) {
        this.beamAzHalfWidth = cellAzimuthWidthRadians(beamAzHalfWidth);
        this.beamElHalfWidth = cellElevationWidthRadians(beamElHalfWidth);
        this.rangeResolutionMeters = rangeResolutionMeters;
    }

    /**
     * Ages every cell to {@code nowNanos} without adding any new return. This is the only way
     * the field advances: there is deliberately no target-painting entry point, so a ship can
     * never leave an afterglow trail behind it.
     */
    public void decayTo(long nowNanos) {
        long elapsed = lastUpdateNanos == 0L ? 0L : Math.max(0L, nowNanos - lastUpdateNanos);
        if (elapsed > 0L) {
            double decay = Math.exp(-elapsed / (double) TAU_NANOS);
            cells.replaceAll((key, entry) -> new Entry(entry.power() * decay, entry.lastSweptNanos()));
        }
        if (cells.size() > MAX_CELLS) {
            cells.values().removeIf(entry -> entry.power() <= FLOOR);
        }
        lastUpdateNanos = nowNanos;
    }

    /** Snapshot of the signal field with each cell's age since it was last swept. */
    public List<SearchRadarFrame.PersistentCellView> snapshot(long nowNanos) {
        List<SearchRadarFrame.PersistentCellView> result = new ArrayList<>(cells.size());
        cells.forEach((key, entry) -> {
            if (key.rangeBin() < 0) {
                return;
            }
            result.add(new SearchRadarFrame.PersistentCellView(
                    key.azCell() * beamAzHalfWidth,
                    key.elCell() * beamElHalfWidth,
                    (key.rangeBin() + 0.5) * rangeResolutionMeters,
                    entry.power(),
                    Math.max(0.0, (nowNanos - entry.lastSweptNanos()) * 1.0e-6)
            ));
        });
        result.sort(java.util.Comparator.comparingDouble(
                SearchRadarFrame.PersistentCellView::power
        ).reversed());
        return List.copyOf(result);
    }

    public void clear() {
        cells.clear();
        lastUpdateNanos = 0L;
    }

    private record Entry(double power, long lastSweptNanos) {
    }
}
