package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.DynamicOcclusionIndex;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationHit;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.SignalTargetIndex;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IrRayDiagnosticsTest {
    @Test
    void engineCountsOnlyLogicalPixelsWhenDiagnosticsAreEnabled() {
        IrRayDiagnostics.reset();
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.empty(), DynamicOcclusionIndex.empty(), 1, 1, 1);
        IrSeekerFrameQuery query = new IrSeekerFrameQuery("diagnostic", Vec3d.ZERO,
                new Vec3d(0, 0, 1), new Vec3d(0, 1, 0), Math.toRadians(35),
                4800, 4, 4, 16, 16, 16, null, 0.5);
        IrSeekerFrameResult result = IrSeekerFrameQueryEngine.query(query, SignalTargetIndex.empty(), propagation);
        assertEquals(16, result.occlusionRaysUsed());
        IrRayDiagnostics.Summary summary = IrRayDiagnostics.snapshot();
        assertEquals(IrRayDiagnostics.enabled() ? 16 : 0, summary.rays());
        assertEquals(summary.rays(), summary.attempts());
        assertEquals(summary.rays(), summary.finalMiss().rays());
        assertEquals(0, summary.finalHit().rays());
        if (IrRayDiagnostics.enabled()) {
            assertEquals(8, summary.upwardMiss().rays());
            assertEquals(8, summary.otherMiss().rays());
        }
    }

    @Test
    void finalMissClassificationIncludesProxyRetriesAndSeparatesDownwardMisses() {
        List<PropagationRay> rays = List.of(ray("sky", new Vec3d(0, 12, 0)),
                ray("proxy", new Vec3d(0, 12, 3)), ray("void", new Vec3d(0, 8, 0)),
                ray("ground", new Vec3d(0, 0, 0)));
        IrRayDiagnostics.Counters counters = new IrRayDiagnostics.Counters();
        IrRayDiagnostics.FrameTrace trace = new IrRayDiagnostics.FrameTrace(rays, counters);
        System.arraycopy(new long[]{10, 20, 30, 40}, 0, trace.elapsedNanos, 0, 4);
        trace.addRetries(List.of(1), new long[]{5});
        trace.addRetries(List.of(1), new long[]{7});
        List<PropagationSurfaceHit> initial = List.of(miss("sky"), hit("proxy"), miss("void"), hit("ground"));
        trace.finish(initial, List.of(miss("sky"), miss("proxy"), miss("void"), hit("ground")));
        IrRayDiagnostics.Summary summary = counters.snapshot();
        assertEquals(4, summary.rays());
        assertEquals(6, summary.attempts());
        assertEquals(2, summary.initialMisses());
        assertEquals(1, summary.proxyHitToMiss());
        assertEquals(3, summary.finalMiss().rays());
        assertEquals(72, summary.finalMiss().nanos());
        assertEquals(40, summary.finalHit().nanos());
        assertEquals(2, summary.upwardMiss().rays());
        assertEquals(42, summary.upwardMiss().nanos());
        assertEquals(1, summary.otherMiss().rays());
        assertEquals(75.0, summary.finalMissPercent());
        assertEquals(72 * 100.0 / 112, summary.finalMissTimePercent());
        assertEquals((2 + Math.sqrt(13) + 2) / 3, summary.finalMiss().averageSegmentMetres(), 1e-12);
    }

    @Test
    void timedSurfaceBatchPreservesOrderedHitsAndMisses() {
        LodTerrainCell ground = new LodTerrainCell(0, 0, 0, 0, 0,
                LodTerrainCell.Type.SOLID, 1.0f, 1.0f, 1.0f, 0, 4, 0.0f, 0xff);
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.build(List.of(ground)), DynamicOcclusionIndex.empty(), 1, 1, 1);
        List<PropagationRay> rays = List.of(
                ray("sky", new Vec3d(1, 30, 1)), ray("ground", new Vec3d(1, -10, 1)));
        List<PropagationSurfaceHit> ordinary = propagation.traceSurfaceBatch(rays);
        long[] nanos = new long[rays.size()];
        List<PropagationSurfaceHit> timed = propagation.traceSurfaceBatch(rays, nanos);
        assertEquals(ordinary, timed);
        assertFalse(timed.get(0).blocked());
        assertTrue(timed.get(1).blocked());
        assertTrue(nanos[0] > 0 && nanos[1] > 0);
        assertThrows(IllegalArgumentException.class, () -> propagation.traceSurfaceBatch(rays, new long[1]));
    }

    private static PropagationRay ray(String id, Vec3d end) {
        return new PropagationRay(id, new Vec3d(0, 10, 0), end, PropagationFilter.allGeometry(0.5));
    }

    private static PropagationSurfaceHit miss(String id) {
        return PropagationSurfaceHit.miss(id);
    }

    private static PropagationSurfaceHit hit(String id) {
        return new PropagationSurfaceHit(new PropagationHit(id, OccluderType.PHYSICAL_ENTITY,
                "ship", 1, new Vec3d(0, 9, 0)), null);
    }
}
