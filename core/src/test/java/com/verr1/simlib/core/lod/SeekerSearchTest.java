package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.infrared.OmniThermalSource;
import com.verr1.simlib.core.infrared.SeekerBudget;
import com.verr1.simlib.core.infrared.SeekerContact;
import com.verr1.simlib.core.infrared.SeekerMode;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerSearchResult;
import com.verr1.simlib.core.sensor.SignalType;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.world.LodEntityFrame;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeekerSearchTest {
    private static final BodyBounds BOX = new BodyBounds(
            new Vec3d(-1.0, -1.0, -1.0),
            new Vec3d(1.0, 1.0, 1.0)
    );

    @Test
    void emptyWorldReturnsEmptyResultWithZeroVersions() {
        LodWorldEngine engine = LodWorldEngine.createDefault();

        SeekerSearchResult result = engine.searchSeeker("missing", query(SeekerMode.SEARCH, budget(8, 2, 8, 8, 0), null));

        assertTrue(result.contacts().isEmpty());
        assertEquals(0L, result.worldVersion());
        assertEquals(0L, result.terrainVersion());
        assertEquals(0L, result.dynamicVersion());
        engine.close();
    }

    @Test
    void singlePhysicalTargetIsDetected() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0), 298.0);

        SeekerSearchResult result = world.searchSeeker(query(SeekerMode.ACQUIRE, budget(8, 1, 8, 4, 0), null));

        assertEquals(1, result.contacts().size());
        SeekerContact contact = result.contacts().get(0);
        assertEquals("target", contact.targetId());
        assertEquals(SignalType.PHYSICAL_SURFACE, contact.signalType());
        assertTrue(contact.score() > 0.0);
        assertEquals(1, result.refinedCount());
    }

    @Test
    void minecraftEntityTargetIsDetectedAsVolumetricThermalSource() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        UUID uuid = UUID.fromString("00000000-0000-0000-0000-000000000123");
        LodEntityFrame frame = new LodEntityFrame();
        frame.begin(1L);
        frame.add(
                uuid,
                null,
                false,
                0.0,
                2.0,
                20.0,
                0.0,
                0.0,
                0.0,
                -0.5,
                1.0,
                19.5,
                0.5,
                3.0,
                20.5
        );
        frame.publish();

        world.updateVolumetricThermalSources(
                "mc:", List.of(frame.toVolumetricThermalSource("mc:", 0)), List.of()
        );
        SeekerSearchResult result = world.searchSeeker(query(SeekerMode.ACQUIRE, budget(8, 1, 8, 4, 0), null));

        assertEquals(1, result.contacts().size());
        SeekerContact contact = result.contacts().get(0);
        assertEquals("mc:" + uuid, contact.targetId());
        assertEquals(SignalType.OMNI_THERMAL, contact.signalType());
        assertTrue(contact.score() > 0.0);
    }

    @Test
    void targetOutsideConeIsIgnored() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(40.0, 2.0, 20.0), 298.0);

        SeekerSearchResult result = world.searchSeeker(query(SeekerMode.SEARCH, budget(8, 1, 8, 4, 0), null));

        assertTrue(result.contacts().isEmpty());
        assertEquals(0, result.candidateCount());
    }

    @Test
    void maxCandidatesLimitsReturnedCandidates() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.putOmniThermalSource(new OmniThermalSource("a", new Vec3d(0.0, 2.0, 20.0), 0.5, 298.0, 100.0, 1L));
        world.putOmniThermalSource(new OmniThermalSource("b", new Vec3d(0.0, 2.0, 24.0), 0.5, 297.0, 100.0, 1L));
        world.putOmniThermalSource(new OmniThermalSource("c", new Vec3d(0.0, 2.0, 28.0), 0.5, 296.0, 100.0, 1L));

        SeekerSearchResult result = world.searchSeeker(query(SeekerMode.SEARCH, budget(2, 2, 4, 4, 0), null));

        assertEquals(2, result.candidateCount());
        assertEquals(2, result.contacts().size());
    }

    @Test
    void trackModePrioritizesLockedTarget() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "hot", new Vec3d(0.0, 2.0, 20.0), 388.0);
        registerSignalBox(world, "locked", new Vec3d(5.0, 2.0, 20.0), 293.0);

        SeekerSearchResult result = world.searchSeeker(query(SeekerMode.TRACK, budget(1, 1, 8, 4, 0), "locked"));

        assertEquals(1, result.candidateCount());
        assertFalse(result.contacts().isEmpty());
        assertEquals("locked", result.contacts().get(0).targetId());
    }

    @Test
    void scoringFavorsNearerAndCenteredTargets() {
        LodWorld nearWorld = new LodWorld("near", 4.0, () -> {});
        registerSignalBox(nearWorld, "near", new Vec3d(0.0, 2.0, 20.0), 298.0);
        registerSignalBox(nearWorld, "far", new Vec3d(0.0, 2.0, 40.0), 298.0);
        SeekerSearchResult distanceResult = nearWorld.searchSeeker(query(SeekerMode.ACQUIRE, budget(8, 2, 16, 8, 0), null));
        assertEquals("near", distanceResult.contacts().get(0).targetId());

        LodWorld angleWorld = new LodWorld("angle", 4.0, () -> {});
        registerSignalBox(angleWorld, "center", new Vec3d(0.0, 2.0, 24.0), 298.0);
        registerSignalBox(angleWorld, "edge", new Vec3d(7.0, 2.0, 24.0), 298.0);
        SeekerSearchResult angleResult = angleWorld.searchSeeker(query(SeekerMode.ACQUIRE, budget(8, 2, 16, 8, 0), null));
        assertEquals("center", angleResult.contacts().get(0).targetId());
    }

    @Test
    void continuousFacingWeightWeakensSlantedSurface() {
        LodWorld directWorld = new LodWorld("direct", 4.0, () -> {});
        registerSignalBox(directWorld, "target", new Vec3d(0.0, 2.0, 20.0), Matrix3d.IDENTITY, 298.0);
        double directScore = directWorld.searchSeeker(query(SeekerMode.ACQUIRE, budget(8, 1, 8, 4, 0), null))
                .contacts().get(0).score();

        LodWorld slantedWorld = new LodWorld("slanted", 4.0, () -> {});
        registerSignalBox(slantedWorld, "target", new Vec3d(0.0, 2.0, 20.0), yawRadians(Math.toRadians(60.0)), 298.0);
        double slantedScore = slantedWorld.searchSeeker(query(SeekerMode.ACQUIRE, budget(8, 1, 8, 4, 0), null))
                .contacts().get(0).score();

        assertTrue(slantedScore < directScore);
        assertTrue(slantedScore > 0.0);
    }

    @Test
    void terrainOcclusionRemovesBlockedContact() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0), 298.0);
        loadCell(world, terrainCell(0, 0, 2, 1.0f));

        SeekerSearchResult result = world.searchSeeker(query(SeekerMode.ACQUIRE, budget(8, 1, 8, 4, 0), null));

        assertTrue(result.contacts().isEmpty());
        assertTrue(result.occlusionRaysUsed() <= 12);
    }

    @Test
    void cacheReusesFreshResultAndAgesContact() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0), 298.0);
        SeekerQuery query = query(SeekerMode.SEARCH, budget(8, 1, 8, 4, 4), null);

        SeekerSearchResult first = world.searchSeeker(query);
        SeekerSearchResult second = world.searchSeeker(query);

        assertEquals(1, first.contacts().size());
        assertEquals(1, second.contacts().size());
        assertEquals(0, second.occlusionRaysUsed());
        assertTrue(second.contacts().get(0).ageTicks() > 0);
    }

    @Test
    void dynamicVersionInvalidatesCache() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0), 298.0);
        SeekerQuery query = query(SeekerMode.SEARCH, budget(8, 1, 8, 4, 4), null);

        world.searchSeeker(query);
        world.putOmniThermalSource(new OmniThermalSource(
                "omni", new Vec3d(0.0, 2.0, 25.0), 0.5, 289.0, 100.0, 1L
        ));
        SeekerSearchResult afterChange = world.searchSeeker(query);

        assertTrue(afterChange.occlusionRaysUsed() > 0);
    }

    private static SeekerQuery query(SeekerMode mode, SeekerBudget budget, String lockedTargetId) {
        return new SeekerQuery(
                "seeker",
                new Vec3d(0.0, 2.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(25.0),
                100.0,
                mode,
                budget,
                lockedTargetId,
                "seeker-body",
                0.5
        );
    }

    private static SeekerBudget budget(int candidates, int refined, int patchRays, int representativeRays, int ttl) {
        return new SeekerBudget(candidates, refined, patchRays, representativeRays, ttl);
    }

    private static void registerSignalBox(LodWorld world, String entityId, Vec3d position, double temperatureKelvin) {
        registerSignalBox(world, entityId, position, Matrix3d.IDENTITY, temperatureKelvin);
    }

    private static void registerSignalBox(
            LodWorld world, String entityId, Vec3d position, Matrix3d rotation,
            double temperatureKelvin
    ) {
        List<ExposedGridFace> faces = temperatureKelvin <= 0.0
                ? List.of()
                : List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, temperatureKelvin, 0.0f, true
                ));
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(entityId, BOX, faces, 1));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(entityId, position, rotation));
    }

    private static Matrix3d yawRadians(double radians) {
        double c = Math.cos(radians);
        double s = Math.sin(radians);
        return new Matrix3d(
                c, 0.0, s,
                0.0, 1.0, 0.0,
                -s, 0.0, c
        );
    }

    private static void loadCell(LodWorld world, LodTerrainCell cell) {
        world.loadTerrainChunks(List.of(new LodTerrainChunk(
                "test",
                cell.chunkX(),
                cell.chunkZ(),
                LodTerrainChunk.DEFAULT_CELL_SIZE,
                1L,
                List.of(cell)
        )));
    }

    private static LodTerrainCell terrainCell(int gridX, int gridY, int gridZ, float opaqueRatio) {
        return new LodTerrainCell(
                Math.floorDiv(gridX, 4),
                Math.floorDiv(gridZ, 4),
                Math.floorMod(gridX, 4),
                gridY,
                Math.floorMod(gridZ, 4),
                LodTerrainCell.Type.SOLID,
                1.0f,
                opaqueRatio,
                1.0f,
                gridY * LodTerrainChunk.DEFAULT_CELL_SIZE,
                (gridY + 1) * LodTerrainChunk.DEFAULT_CELL_SIZE,
                0.0f
        );
    }
}
