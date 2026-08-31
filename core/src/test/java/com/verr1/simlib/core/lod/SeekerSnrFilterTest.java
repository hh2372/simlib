package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.infrared.OmniThermalSource;
import com.verr1.simlib.core.infrared.SeekerBudget;
import com.verr1.simlib.core.infrared.SeekerMode;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerSearchResult;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Detector sensitivity in the query (2026-08-21): SeekerQuery.noiseFloorSignal +
 * minimumSnr drop sub-threshold candidates before they consume the maxCandidates slots,
 * so warm noise-level blobs cannot crowd real targets out of the candidate/refinement
 * budget. Legacy queries (noise floor 0) keep the unfiltered behaviour.
 */
class SeekerSnrFilterTest {
    private static final Vec3d ORIGIN = new Vec3d(0.0, 2.0, 0.0);
    private static final Vec3d FORWARD = new Vec3d(0.0, 0.0, 1.0);
    private static final Vec3d UP = new Vec3d(0.0, 1.0, 0.0);

    @Test
    void noiseFloorDropsSubThresholdCandidates() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        putSource(world, "noise-blob", new Vec3d(0.0, 2.0, 12.0), 293.0);
        putSource(world, "real-target", new Vec3d(0.0, 2.0, 30.0), 900.0);

        // Read the actual raw thermal signals through an ungated query first: the physical
        // scale of the contrast model is irrelevant to the gate contract.
        SeekerSearchResult ungated = search(world, query(0.0, 0.0, 8, null));
        assertEquals(2, ungated.contacts().size());
        float weak = rawSignal(ungated, "noise-blob");
        float strong = rawSignal(ungated, "real-target");
        assertTrue(weak < strong, "fixture expects the blob weaker than the real target");

        double noiseFloor = (weak + strong) * 0.5;
        SeekerSearchResult gated = search(world, query(noiseFloor, 1.0, 8, null));

        assertEquals(1, gated.candidateCount());
        assertEquals(1, gated.contacts().size());
        assertEquals("real-target", gated.contacts().get(0).targetId());
    }

    @Test
    void snrGateKeepsNoiseBlobFromCrowdingOutRealTarget() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        // The blob sits very close while the real target is far away, so the blob's 1/d^2
        // cheap score outranks the real target: without a gate and with maxCandidates=1 the
        // blob consumes the only slot.
        putSource(world, "noise-blob", new Vec3d(0.0, 2.0, 4.0), 293.0);
        putSource(world, "real-target", new Vec3d(0.0, 2.0, 120.0), 900.0);

        SeekerSearchResult both = search(world, query(0.0, 0.0, 2, null));
        double blobScore = both.contacts().stream()
                .filter(c -> c.targetId().equals("noise-blob")).findFirst().orElseThrow().score();
        double realScore = both.contacts().stream()
                .filter(c -> c.targetId().equals("real-target")).findFirst().orElseThrow().score();
        assertTrue(blobScore > realScore,
                "fixture expects the near blob to outrank the distant real target");

        SeekerSearchResult legacy = search(world, query(0.0, 0.0, 1, null));
        assertEquals(1, legacy.candidateCount());
        assertEquals("noise-blob", legacy.contacts().get(0).targetId());

        float weak = rawSignal(both, "noise-blob");
        float strong = rawSignal(both, "real-target");
        double noiseFloor = (weak + strong) * 0.5;

        SeekerSearchResult gated = search(world, query(noiseFloor, 1.0, 1, null));
        assertEquals(1, gated.candidateCount());
        assertEquals("real-target", gated.contacts().get(0).targetId());
    }

    @Test
    void trackModeKeepsLockedTargetBelowTheGate() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        putSource(world, "fading-lock", new Vec3d(0.0, 2.0, 12.0), 293.0);
        putSource(world, "real-target", new Vec3d(0.0, 2.0, 30.0), 900.0);

        SeekerSearchResult ungated = search(world, query(0.0, 0.0, 8, null));
        float weak = rawSignal(ungated, "fading-lock");
        float strong = rawSignal(ungated, "real-target");
        double noiseFloor = (weak + strong) * 0.5;

        SeekerSearchResult tracked = search(world, trackQuery(noiseFloor, 1.0, "fading-lock"));

        assertTrue(tracked.contacts().stream().anyMatch(c -> "fading-lock".equals(c.targetId())),
                "TRACK must keep following the locked target even below the SNR gate");
    }

    @Test
    void zeroNoiseFloorKeepsLegacyBehaviour() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        putSource(world, "noise-blob", new Vec3d(0.0, 2.0, 12.0), 293.0);
        putSource(world, "real-target", new Vec3d(0.0, 2.0, 30.0), 900.0);

        SeekerSearchResult legacy = search(world, query(0.0, 5.0, 8, null));

        assertEquals(2, legacy.candidateCount());
        assertEquals(2, legacy.contacts().size());
    }

    @Test
    void minimumSnrScalesTheDetectionThreshold() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        putSource(world, "marginal", new Vec3d(0.0, 2.0, 20.0), 350.0);
        putSource(world, "hot", new Vec3d(0.0, 2.0, 24.0), 1200.0);

        SeekerSearchResult ungated = search(world, query(0.0, 0.0, 8, null));
        float marginal = rawSignal(ungated, "marginal");
        float hot = rawSignal(ungated, "hot");
        assertTrue(marginal < hot);

        // noise floor just below the marginal signal: SNR gate 1.0 keeps it, gate 4.0 drops it.
        double noiseFloor = marginal * 0.8;
        assertEquals(2, search(world, query(noiseFloor, 1.0, 8, null)).contacts().size());
        assertEquals(1, search(world, query(noiseFloor, 4.0, 8, null)).contacts().size());
        assertEquals("hot", search(world, query(noiseFloor, 4.0, 8, null)).contacts().get(0).targetId());
    }

    private static void putSource(LodWorld world, String id, Vec3d position, double kelvin) {
        world.putOmniThermalSource(new OmniThermalSource(id, position, 0.5, kelvin, 200.0, 1L));
    }

    private static SeekerSearchResult search(LodWorld world, SeekerQuery query) {
        return world.searchSeeker(query);
    }

    private static SeekerQuery query(double noiseFloor, double minimumSnr, int maxCandidates, String lockedTargetId) {
        return new SeekerQuery(
                "seeker", ORIGIN, FORWARD, UP, Math.toRadians(25.0), 200.0,
                SeekerMode.SEARCH, new SeekerBudget(maxCandidates, 2, 8, 4, 0),
                lockedTargetId, null, 0.5, noiseFloor, minimumSnr
        );
    }

    private static SeekerQuery trackQuery(double noiseFloor, double minimumSnr, String lockedTargetId) {
        return new SeekerQuery(
                "seeker", ORIGIN, FORWARD, UP, Math.toRadians(25.0), 200.0,
                SeekerMode.TRACK, new SeekerBudget(8, 2, 8, 4, 0),
                lockedTargetId, null, 0.5, noiseFloor, minimumSnr
        );
    }

    private static float rawSignal(SeekerSearchResult result, String targetId) {
        return result.contacts().stream()
                .filter(contact -> contact.targetId().equals(targetId))
                .findFirst()
                .orElseThrow()
                .rawThermalSignal();
    }
}
