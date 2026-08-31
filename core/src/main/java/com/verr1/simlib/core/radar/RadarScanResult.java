package com.verr1.simlib.core.radar;

import java.util.List;
import java.util.Objects;

public record RadarScanResult(
        String radarId,
        boolean updated,
        long sequence,
        long timestampNanos,
        long nextScanNanos,
        RadarQueryResult queryResult,
        List<PersistentCell> persistentField
) {
    public RadarScanResult(
            String radarId,
            boolean updated,
            long sequence,
            long timestampNanos,
            long nextScanNanos,
            RadarQueryResult queryResult
    ) {
        this(
                radarId, updated, sequence, timestampNanos, nextScanNanos,
                queryResult, List.of()
        );
    }

    public RadarScanResult {
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(queryResult, "queryResult");
        sequence = Math.max(0L, sequence);
        timestampNanos = Math.max(0L, timestampNanos);
        nextScanNanos = Math.max(timestampNanos, nextScanNanos);
        persistentField = List.copyOf(Objects.requireNonNull(persistentField, "persistentField"));
    }

    /**
     * One cell of the persistent PPI signal field. Cells the current beam illuminates are
     * peak-held with the latest return power; cells the beam has left decay exponentially,
     * so a target keeps a visible residue after the beam moves away.
     */
    public record PersistentCell(
            int azCell,
            int elCell,
            int rangeBin,
            double power
    ) {
        public PersistentCell {
            azCell = Math.max(Integer.MIN_VALUE, azCell);
            elCell = Math.max(Integer.MIN_VALUE, elCell);
            rangeBin = Math.max(-1, rangeBin);
            power = Double.isFinite(power) ? Math.max(0.0, power) : 0.0;
        }
    }
}
