package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.propagation.AdaptiveRaySampler;
import com.verr1.simlib.core.propagation.DynamicOcclusionIndex;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.sensor.RayBudget;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdaptiveRaySamplerTest {
    @Test
    void refinesMixedOcclusionAndConservesUnitAreaWeight() {
        PhysicalCubeEntity blocker = new PhysicalCubeEntity(
                "half-blocker",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -0.5), new Vec3d(0.0, 2.0, 0.5)),
                BodyTransformSnapshot.identity(new Vec3d(-1.0, 0.0, 5.0)),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.empty(),
                DynamicOcclusionIndex.build(List.of(blocker)),
                1L, 1L, 1L
        );
        RayBudget budget = new RayBudget(64);

        AdaptiveRaySampler.Result result = AdaptiveRaySampler.sample(
                propagation,
                (u, v) -> new PropagationRay(
                        "mixed:" + u + ":" + v,
                        Vec3d.ZERO,
                        new Vec3d(-2.0 + u * 4.0, -2.0 + v * 4.0, 10.0),
                        PropagationFilter.allGeometry(0.5)
                ),
                budget,
                new AdaptiveRaySampler.Config(3, 0.25)
        );

        assertTrue(result.visibleFraction() > 0.0 && result.visibleFraction() < 1.0);
        assertTrue(result.cells().size() > 1);
        assertTrue(result.raysUsed() <= 64);
        assertEquals(1.0, result.cells().stream().mapToDouble(AdaptiveRaySampler.Cell::weight).sum(), 1.0e-9);
    }

    @Test
    void continuesBudgetLimitedRefinementFromCachedPointSamples() {
        PhysicalCubeEntity blocker = new PhysicalCubeEntity(
                "half-blocker",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -0.5), new Vec3d(0.0, 2.0, 0.5)),
                BodyTransformSnapshot.identity(new Vec3d(-1.0, 0.0, 5.0)),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.empty(),
                DynamicOcclusionIndex.build(List.of(blocker)),
                1L, 1L, 1L
        );
        AdaptiveRaySampler.SampleCache cache = new AdaptiveRaySampler.SampleCache();
        AdaptiveRaySampler.RayDomain domain = (u, v) -> new PropagationRay(
                "progressive:" + u + ":" + v,
                Vec3d.ZERO,
                new Vec3d(-2.0 + u * 4.0, -2.0 + v * 4.0, 10.0),
                PropagationFilter.allGeometry(0.5)
        );
        AdaptiveRaySampler.Config config = new AdaptiveRaySampler.Config(2, 0.25);

        AdaptiveRaySampler.Result first = AdaptiveRaySampler.sample(
                propagation, domain, new RayBudget(5), config, cache
        );
        int firstCacheSize = cache.size();
        AdaptiveRaySampler.Result second = AdaptiveRaySampler.sample(
                propagation, domain, new RayBudget(128), config, cache
        );

        assertTrue(first.budgetExhausted());
        assertEquals(5, first.raysUsed());
        assertTrue(cache.size() > firstCacheSize);
        assertTrue(second.raysUsed() > 0);
        assertFalse(second.budgetExhausted());
        assertTrue(second.confidence() >= first.confidence());
        assertEquals(1.0, second.cells().stream().mapToDouble(AdaptiveRaySampler.Cell::weight).sum(), 1.0e-9);
    }

    @Test
    void aggregateHotPathMatchesFullCellResult() {
        PhysicalCubeEntity blocker = new PhysicalCubeEntity(
                "half-blocker",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -0.5), new Vec3d(0.0, 2.0, 0.5)),
                BodyTransformSnapshot.identity(new Vec3d(-1.0, 0.0, 5.0)),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.empty(),
                DynamicOcclusionIndex.build(List.of(blocker)),
                1L, 1L, 1L
        );
        AdaptiveRaySampler.RayDomain domain = (u, v) -> new PropagationRay(
                "aggregate:" + u + ":" + v,
                Vec3d.ZERO,
                new Vec3d(-2.0 + u * 4.0, -2.0 + v * 4.0, 10.0),
                PropagationFilter.allGeometry(0.5)
        );
        AdaptiveRaySampler.Config config = new AdaptiveRaySampler.Config(3, 0.25);

        AdaptiveRaySampler.Result full = AdaptiveRaySampler.sample(
                propagation, domain, new RayBudget(64), config,
                new AdaptiveRaySampler.SampleCache()
        );
        AdaptiveRaySampler.AggregateResult aggregate = AdaptiveRaySampler.sampleAggregate(
                propagation, domain, new RayBudget(64), config,
                new AdaptiveRaySampler.SampleCache()
        );

        assertEquals(full.visibleFraction(), aggregate.visibleFraction(), 0.0);
        assertEquals(full.confidence(), aggregate.confidence(), 0.0);
        assertEquals(full.raysUsed(), aggregate.raysUsed());
        assertEquals(full.budgetExhausted(), aggregate.budgetExhausted());
    }
}
