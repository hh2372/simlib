package com.verr1.simlib.core.world;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 孪生支持面两条新 API 的行为锁：
 * <ul>
 *   <li>{@link ExternalMirrorClaims}：外部镜像认领登记（幂等、按 worldId+uuid 作用域、
 *       停服清空）——平台注册表据此跳过已认领实体，避免孪生与自动镜像双写同一
 *       {@code mc:<uuid>}。</li>
 *   <li>{@link LodWorld#nearestDynamicEntity}：点到最近动态实体（物理体 + 体热源两路）
 *       的距离查询，供孪生独立近炸引信使用；排除集外的最近者胜出。</li>
 * </ul>
 */
class ExternalMirrorAndNearestEntityTest {

    @AfterEach
    void clearClaims() {
        ExternalMirrorClaims.clear();
    }

    @Test
    void claimIsScopedByWorldAndIdempotent() {
        UUID entity = UUID.randomUUID();
        ExternalMirrorClaims.claim("world_a", entity);
        ExternalMirrorClaims.claim("world_a", entity);

        assertTrue(ExternalMirrorClaims.isClaimed("world_a", entity));
        assertFalse(ExternalMirrorClaims.isClaimed("world_b", entity));
        assertFalse(ExternalMirrorClaims.isClaimed("world_a", UUID.randomUUID()));
        assertEquals(1, ExternalMirrorClaims.size());

        ExternalMirrorClaims.release("world_a", entity);
        ExternalMirrorClaims.release("world_a", entity);
        assertFalse(ExternalMirrorClaims.isClaimed("world_a", entity));
        assertEquals(0, ExternalMirrorClaims.size());
    }

    @Test
    void clearDropsAllClaims() {
        ExternalMirrorClaims.claim("w1", UUID.randomUUID());
        ExternalMirrorClaims.claim("w2", UUID.randomUUID());
        ExternalMirrorClaims.clear();
        assertEquals(0, ExternalMirrorClaims.size());
    }

    private static PhysicalCubeEntity box(String id, Vec3d position) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
    }

    private static VolumetricThermalSource thermal(String id, Vec3d center) {
        return new VolumetricThermalSource(
                id,
                new BodyBounds(
                        new Vec3d(center.x() - 0.5, center.y() - 0.5, center.z() - 0.5),
                        new Vec3d(center.x() + 0.5, center.y() + 0.5, center.z() + 0.5)),
                Vec3d.ZERO,
                310.0,
                0L
        );
    }

    @Test
    void nearestDynamicEntityPicksClosestAcrossBothSources() {
        LodWorld world = new LodWorld("nearest-world", 4.0, () -> {});
        world.putPhysicalEntity(box("ship", new Vec3d(0.0, 64.0, 100.0)));
        world.updateVolumetricThermalSources(
                "mc:", List.of(thermal("mc:cart", new Vec3d(0.0, 64.0, 10.0))), List.of());

        LodWorld.NeighborHit hit = world.nearestDynamicEntity(
                new Vec3d(0.0, 64.0, 0.0), 100.0, Set.of("mc:self"));
        assertNotNull(hit);
        assertEquals("mc:cart", hit.entityId());
        assertEquals(9.5, hit.distance(), 1.0e-9);
    }

    @Test
    void nearestDynamicEntityHonorsExclusionAndRange() {
        LodWorld world = new LodWorld("nearest-world-2", 4.0, () -> {});
        world.putPhysicalEntity(box("near-body", new Vec3d(0.0, 64.0, 5.0)));
        world.updateVolumetricThermalSources(
                "mc:", List.of(thermal("mc:far", new Vec3d(0.0, 64.0, 50.0))), List.of());

        // 排除最近的物理体后落到远处的热源。
        LodWorld.NeighborHit hit = world.nearestDynamicEntity(
                new Vec3d(0.0, 64.0, 0.0), 100.0, Set.of("near-body"));
        assertNotNull(hit);
        assertEquals("mc:far", hit.entityId());

        // 半径之外无目标。
        assertNull(world.nearestDynamicEntity(
                new Vec3d(0.0, 64.0, 0.0), 4.0, Set.of("near-body")));
        // 全部排除 → null。
        assertNull(world.nearestDynamicEntity(
                new Vec3d(0.0, 64.0, 0.0), 100.0, Set.of("near-body", "mc:far")));
    }
}
