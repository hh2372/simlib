package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.PropagationRay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Man-made structures (bridge with piers, port with quay/breakwaters/docks) must be
 * deterministic per seed, appear in the baked world as real occluders, and keep the
 * overhang under a bridge deck open for rays that pass below it.
 */
class GuidanceStructuresTest {

    @Test
    void generationIsDeterministicAndPopulated() {
        NoiseHeightField noise = new NoiseHeightField(0x51B1DEA5EAL, 64.0, 0.62, 50.0, 420.0, 4);
        GuidanceStructures first = GuidanceStructures.generate(noise, 288.0);
        GuidanceStructures second = GuidanceStructures.generate(noise, 288.0);
        assertEquals(first.boxes(), second.boxes(), "structure layout must be deterministic");
        assertFalse(first.isEmpty(), "the default seed must place structures");
        Set<String> kinds = new HashSet<>();
        for (GuidanceStructures.Box box : first.boxes()) {
            kinds.add(box.kind());
            assertTrue(box.minX() < box.maxX());
            assertTrue(box.minY() < box.maxY());
            assertTrue(box.minZ() < box.maxZ());
        }
        assertTrue(kinds.stream().anyMatch(kind -> kind.startsWith("port")),
                "the default seed must include a port, got " + kinds);

        NoiseHeightField bridgeNoise = new NoiseHeightField(42L, 64.0, 0.62, 50.0, 420.0, 4);
        GuidanceStructures bridgeLayout = GuidanceStructures.generate(bridgeNoise, 288.0);
        Set<String> bridgeKinds = new HashSet<>();
        for (GuidanceStructures.Box box : bridgeLayout.boxes()) {
            bridgeKinds.add(box.kind());
        }
        assertTrue(bridgeKinds.contains("bridge-deck") && bridgeKinds.contains("bridge-pier"),
                "seed 42 must include a bridge with piers, got " + bridgeKinds);
    }

    @Test
    void bridgeDeckOccludesThroughButNotOverOrUnder(@TempDir Path tempDir) {
        // Seed 42 produces a bridge spanning the X axis: the deck is long in X and 10 m
        // wide in Z. Prove a ray through the slab hits it, a ray over it clears it, and
        // the passage under the deck stays open between the piers.
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "structure-world", 42L, 24, 0.1, tempDir, null, false
        );
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            GuidanceStructures.Box deck = scenario.structures().boxes().stream()
                    .filter(box -> box.kind().equals("bridge-deck"))
                    .findFirst().orElse(null);
            assertNotNull(deck, "seed 42 scenario must contain a bridge deck");
            double midX = (deck.minX() + deck.maxX()) * 0.5;
            double midZ = (deck.minZ() + deck.maxZ()) * 0.5;
            // Rays stay inside the deck footprint (half-width 5 m): beyond the deck
            // ends the strait shores rise and would occlude by themselves.
            double spanZ = (deck.maxZ() - deck.minZ()) * 0.5 - 1.0;
            // Through the slab: must hit the deck.
            var through = scenario.world().tracePropagation(new PropagationRay(
                    "through", new Vec3d(midX, deck.minY() + 2.0, midZ - spanZ),
                    new Vec3d(midX, deck.minY() + 2.0, midZ + spanZ), null));
            assertEquals(OccluderType.TERRAIN, through.occluderType(),
                    "a ray through the deck slab must hit it");
            // Over the deck: must stay clear. Terrain occlusion is quantized to 4 m
            // cell bands, so the clearance margin must exceed the band above the deck
            // top (deck top 82 m occupies the [80, 84] band).
            var over = scenario.world().tracePropagation(new PropagationRay(
                    "over", new Vec3d(midX, deck.maxY() + 6.0, midZ - spanZ),
                    new Vec3d(midX, deck.maxY() + 6.0, midZ + spanZ), null));
            assertEquals(OccluderType.NONE, over.occluderType(),
                    "a ray above the deck must clear it, hit=" + over.hitPosition());
            // Under the deck: at least one span between piers keeps the passage open.
            boolean foundOpenSpan = false;
            for (double x = deck.minX() + 8.0; x <= deck.maxX() - 8.0 && !foundOpenSpan; x += 4.0) {
                var under = scenario.world().tracePropagation(new PropagationRay(
                        "under", new Vec3d(x, 70.0, midZ - 40.0),
                        new Vec3d(x, 70.0, midZ + 40.0), null));
                foundOpenSpan = under.occluderType() == OccluderType.NONE;
            }
            assertTrue(foundOpenSpan, "the overhang under the bridge deck must stay open between piers");
            // The structured height model reports the deck conservatively as solid cover.
            assertTrue(scenario.heightModel().terrainHeight(midX, midZ) >= deck.maxY() - 0.01);
        }
    }

    @Test
    void waterSurfaceBandOnlyReplacedWhereStructureStands() {
        NoiseHeightField noise = new NoiseHeightField(42L, 64.0, 0.62, 50.0, 420.0, 4);
        GuidanceStructures structures = GuidanceStructures.generate(noise, 288.0);
        GuidanceStructures.Box pier = structures.boxes().stream()
                .filter(box -> box.kind().equals("bridge-pier"))
                .findFirst().orElseThrow();
        GuidanceStructures.Box deck = structures.boxes().stream()
                .filter(box -> box.kind().equals("bridge-deck"))
                .findFirst().orElseThrow();
        double pierX = (pier.minX() + pier.maxX()) * 0.5;
        double pierZ = (pier.minZ() + pier.maxZ()) * 0.5;
        assertTrue(structures.occupiesWaterSurface(pierX, pierZ),
                "a pier must replace the water surface cell");
        // Between two piers, under the deck, the water surface stays intact.
        double deckX = (deck.minX() + deck.maxX()) * 0.5;
        double deckZ = (deck.minZ() + deck.maxZ()) * 0.5;
        boolean deckOnlyColumn = !Double.isNaN(structures.structureTop(deckX, deckZ))
                && !structures.occupiesWaterSurface(deckX, deckZ);
        assertTrue(deckOnlyColumn, "the deck mid-span must overhang open water");
    }
}
