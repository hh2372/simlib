package com.verr1.simlib.core.world;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.infrared.IrDecoySource;
import com.verr1.simlib.core.radar.RadarDecoySource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Decoys must not live forever: the world ages them against their write timestamp and drops
 * them from the radar/IR target index once their lifetime is over.
 */
class LodWorldDecoyPruningTest {
    private static final long T0 = 1_000_000_000L;

    @Test
    void expiredDecoysAreRemovedFromTheTargetIndex() {
        LodWorldEngine engine = LodWorldEngine.createDefault();
        String worldId = "decoy-prune";
        RadarDecoySource shortChaff = new RadarDecoySource(
                "chaff-short", new Vec3d(0.0, 20.0, 400.0), Vec3d.ZERO,
                2.0, 400.0, 5.0, 0.0, 2.0, 1L
        );
        RadarDecoySource longChaff = new RadarDecoySource(
                "chaff-long", new Vec3d(0.0, 20.0, 400.0), Vec3d.ZERO,
                2.0, 400.0, 5.0, 0.0, 120.0, 1L
        );
        IrDecoySource flare = new IrDecoySource(
                "flare-short", new Vec3d(0.0, 20.0, 400.0), Vec3d.ZERO,
                2.0, 1_500.0, 300.0, 4.0, 0.0, 2.0, 1L
        );

        engine.putRadarDecoySource(worldId, shortChaff, T0);
        engine.putRadarDecoySource(worldId, longChaff, T0);
        engine.putIrDecoySource(worldId, flare, T0);

        assertTrue(engine.radarTargetState(worldId, "chaff-short").isPresent(),
                "fresh decoy must be in the radar target index");
        assertTrue(engine.radarTargetState(worldId, "chaff-long").isPresent());

        long versionBefore = engine.worldVersion(worldId);
        assertEquals(0, engine.pruneExpiredDecoys(worldId, T0 + 1_000_000_000L),
                "one second elapsed must not expire a two-second decoy");
        assertEquals(2, engine.pruneExpiredDecoys(worldId, T0 + 3_000_000_000L));
        assertTrue(engine.worldVersion(worldId) > versionBefore, "pruning must bump the world version");

        assertTrue(engine.radarTargetState(worldId, "chaff-short").isEmpty(),
                "expired decoy must leave the radar target index");
        assertTrue(engine.radarTargetState(worldId, "chaff-long").isPresent(),
                "fresh decoy must survive the prune");
    }
}
