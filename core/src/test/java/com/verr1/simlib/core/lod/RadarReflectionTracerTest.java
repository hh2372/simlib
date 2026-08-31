package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.propagation.DynamicOcclusionIndex;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarReflectionTracer;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.sensor.RayBudget;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarReflectionTracerTest {
    private static final Vec3d TARGET_POINT = new Vec3d(0.0, 0.0, 10.0);
    private static final Vec3d TARGET_NORMAL = new Vec3d(
            -Math.sqrt(0.5), 0.0, -Math.sqrt(0.5)
    );
    private static final Vec3d REFLECTOR_CENTER = new Vec3d(-5.0, 0.0, 10.0);
    private static final Matrix3d REFLECTOR_ROTATION = new Matrix3d(
            0.8506508084, 0.0, 0.5257311121,
            0.0, 1.0, 0.0,
            -0.5257311121, 0.0, 0.8506508084
    );

    @Test
    void tracesOneTargetAndOneEnvironmentReflectionBackToRadar() {
        GeometryPropagationService propagation = propagation(List.of(reflector()));
        RayBudget budget = new RayBudget(8);

        RadarReflectionTracer.Result result = RadarReflectionTracer.traceSecondOrder(
                query(), propagation, budget, "target", TARGET_POINT, TARGET_NORMAL, 10.0
        );

        assertTrue(result.reflected());
        assertEquals(2, result.reflectionOrder());
        assertEquals(OccluderType.PHYSICAL_ENTITY, result.reflectorType());
        assertEquals("reflector", result.reflectorId());
        assertTrue(result.powerMultiplier() > 0.0 && result.powerMultiplier() <= 0.45);
        assertTrue(result.equivalentRange() > 10.0);
        assertEquals(2, budget.used());
    }

    @Test
    void blockedReturnDoesNotAttemptAThirdReflection() {
        List<PhysicalCubeEntity> bodies = new ArrayList<>();
        bodies.add(reflector());
        bodies.add(body(
                "return-blocker",
                new BodyBounds(new Vec3d(-0.5, -0.5, -0.5), new Vec3d(0.5, 0.5, 0.5)),
                new Vec3d(-2.5, 0.0, 5.0),
                Matrix3d.IDENTITY
        ));
        GeometryPropagationService propagation = propagation(bodies);
        RayBudget budget = new RayBudget(8);

        RadarReflectionTracer.Result result = RadarReflectionTracer.traceSecondOrder(
                query(), propagation, budget, "target", TARGET_POINT, TARGET_NORMAL, 10.0
        );

        assertFalse(result.reflected());
        assertEquals(1, result.reflectionOrder());
        assertEquals(2, RadarReflectionTracer.MAX_REFLECTION_ORDER);
        assertEquals(2, budget.used());
    }

    @Test
    void detailedDynamicHitReturnsThePhysicalFaceNormal() {
        GeometryPropagationService propagation = propagation(List.of(body(
                "wall",
                new BodyBounds(new Vec3d(-1.0, -1.0, -0.25), new Vec3d(1.0, 1.0, 0.25)),
                new Vec3d(0.0, 0.0, 5.0),
                Matrix3d.IDENTITY
        )));

        PropagationSurfaceHit hit = propagation.traceFirstSurface(new PropagationRay(
                "normal", Vec3d.ZERO, new Vec3d(0.0, 0.0, 10.0),
                PropagationFilter.allGeometry(0.5)
        ));

        assertTrue(hit.blocked());
        assertEquals(OccluderType.PHYSICAL_ENTITY, hit.hit().occluderType());
        assertEquals(0.0, hit.surfaceNormal().x(), 1.0e-9);
        assertEquals(0.0, hit.surfaceNormal().y(), 1.0e-9);
        assertEquals(-1.0, hit.surfaceNormal().z(), 1.0e-9);
    }

    @Test
    void detailedTerrainHitReturnsTheEnteredGridFaceNormal() {
        LodTerrainCell terrain = new LodTerrainCell(
                0, 0, 0, 0, 0,
                LodTerrainCell.Type.SOLID,
                1.0f, 1.0f, 1.0f,
                0, 3, 0.0f, 0xff
        );
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.build(List.of(terrain)), DynamicOcclusionIndex.empty(),
                1L, 1L, 1L
        );

        PropagationSurfaceHit hit = propagation.traceFirstSurface(new PropagationRay(
                "terrain-normal",
                new Vec3d(1.0, 10.0, 1.0),
                new Vec3d(1.0, -2.0, 1.0),
                PropagationFilter.allGeometry(0.5)
        ));

        assertTrue(hit.blocked());
        assertEquals(OccluderType.TERRAIN, hit.hit().occluderType());
        assertEquals(0.0, hit.surfaceNormal().x(), 1.0e-9);
        assertEquals(1.0, hit.surfaceNormal().y(), 1.0e-9);
        assertEquals(0.0, hit.surfaceNormal().z(), 1.0e-9);
    }

    private static PhysicalCubeEntity reflector() {
        return body(
                "reflector",
                new BodyBounds(new Vec3d(-0.05, -2.0, -2.0), new Vec3d(0.05, 2.0, 2.0)),
                REFLECTOR_CENTER,
                REFLECTOR_ROTATION
        );
    }

    private static GeometryPropagationService propagation(List<PhysicalCubeEntity> bodies) {
        return new GeometryPropagationService(
                HybridTerrainIndex.empty(), DynamicOcclusionIndex.build(bodies), 1L, 1L, 1L
        );
    }

    private static PhysicalCubeEntity body(
            String id,
            BodyBounds bounds,
            Vec3d position,
            Matrix3d rotation
    ) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.fromRotationMatrix(position, rotation, Vec3d.ZERO, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
    }

    private static RadarQuery query() {
        return new RadarQuery(
                "reflection-test",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                Math.toRadians(60.0),
                1_000.0,
                100_000_000.0,
                1.0,
                1.0,
                0.03,
                1.0e-12,
                1.0,
                RadarWaveform.FMCW,
                8,
                64,
                3,
                "radar-platform",
                0.5
        );
    }
}
