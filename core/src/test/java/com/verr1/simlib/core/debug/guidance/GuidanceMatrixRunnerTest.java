package com.verr1.simlib.core.debug.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidanceMatrixRunnerTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void smallMatrixProducesReportWithExpectedAggregates() {
        List<GuidanceMatrixRunner.MatrixCell> cells = List.of(
                new GuidanceMatrixRunner.MatrixCell(500.0, 5.0, SeekerKind.RADAR, VesselArchetype.SHIP),
                new GuidanceMatrixRunner.MatrixCell(1500.0, 5.0, SeekerKind.RADAR, VesselArchetype.SHIP),
                new GuidanceMatrixRunner.MatrixCell(500.0, 5.0, SeekerKind.IR, VesselArchetype.SHIP)
        );
        GuidanceRangeConfig base = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(16);

        GuidanceMatrixRunner.MatrixReport report = GuidanceMatrixRunner.run(
                cells, base, temporaryDirectory
        );
        Path reportFile = GuidanceMatrixRunner.writeReport(report, temporaryDirectory);

        assertEquals(3, report.totalRuns());
        assertEquals(3, report.cells().size());
        assertEquals(2, report.byDistance().size());
        assertEquals(2, report.bySeeker().size());
        assertEquals(1, report.byArchetype().size());
        assertTrue(report.overallHitRate() >= 0.0 && report.overallHitRate() <= 1.0);

        String json = read(reportFile);
        assertTrue(json.contains("\"totalRuns\":3"));
        assertTrue(json.contains("\"hitRate\""));
        assertTrue(json.contains("\"bySeeker\""));
        assertTrue(json.contains("\"byDistance\""));

        // The close-range radar cell against a slow ship must hit deterministically.
        GuidanceMatrixRunner.CellStats close = report.cells().stream()
                .filter(c -> c.label().contains("RADAR") && c.label().contains("d=500"))
                .findFirst().orElseThrow();
        assertTrue(close.hits() >= 1, "close-range radar run must hit, got " + close);

        // Every run produced an individual data file.
        long jsonFiles = countJson(temporaryDirectory);
        assertEquals(3L, jsonFiles - 1L); // minus report.json
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static long countJson(Path dir) {
        try (var stream = Files.list(dir)) {
            return stream.filter(p -> p.getFileName().toString().endsWith(".json")).count();
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }
}
