package com.verr1.simlib.core.world;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 外部镜像认领登记表：平台自动镜像（{@code EntityJoinLevelEvent}/{@code EntityLeaveLevelEvent}
 * 注册表 → 体热源 {@code mc:<uuid>}）与外部数据孪生之间的所有权边界。
 *
 * <p>背景：下游玩法模组（如 mwr 的导弹孪生）需要在 MC 实体卸载后用<strong>同一实体 id</strong>
 * 继续在 LOD 世界维护位姿/热源/物理体（权威权切换，同一时间只有一方是权威）。若平台
 * 自动镜像仍在运行，leave 事件会把孪生刚接管的 {@code mc:<uuid>} 热源删除、join 事件会用
 * 陈旧 NBT 位姿覆盖孪生写入——双方对同一 id 双写打架。</p>
 *
 * <p>协议：外部模块在接管某个 MC 实体的 LOD 表示时调用 {@link #claim}（此后平台注册表
 * 完全跳过该实体，不再自动镜像/删除）；放弃接管时调用 {@link #release}（平台恢复自动
 * 镜像，实体仍在游戏世界时由下一次 join/reseed 重新注册）。认领按 (worldId, uuid) 精确
 * 作用域；服务器停止时双方都应调用 {@link #clear()}。</p>
 *
 * <p>本类只做登记仲裁，不持有任何 LOD 世界状态；线程安全（并发 map），但claim/release
 * 语义上应由服务端主线程或孪生驱动线程单方调用。</p>
 */
public final class ExternalMirrorClaims {

    private static final Map<String, UUID> CLAIMS = new ConcurrentHashMap<>();

    private ExternalMirrorClaims() {
    }

    /** 认领一个 MC 实体的 LOD 镜像所有权：此后平台自动镜像跳过它。幂等。 */
    public static void claim(String worldId, UUID entityId) {
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(entityId, "entityId");
        CLAIMS.put(key(worldId, entityId), entityId);
    }

    /** 放弃认领：平台恢复对该实体的自动镜像。幂等；未认领时无效果。 */
    public static void release(String worldId, UUID entityId) {
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(entityId, "entityId");
        CLAIMS.remove(key(worldId, entityId));
    }

    /** 该实体的 LOD 表示当前是否由外部模块（孪生）持有。 */
    public static boolean isClaimed(String worldId, UUID entityId) {
        if (worldId == null || entityId == null) {
            return false;
        }
        return CLAIMS.containsKey(key(worldId, entityId));
    }

    /** 清空全部认领（服务器停止时与 {@code clearWorldStates} 一同调用）。 */
    public static void clear() {
        CLAIMS.clear();
    }

    /** 当前认领数（诊断/测试用）。 */
    public static int size() {
        return CLAIMS.size();
    }

    private static String key(String worldId, UUID entityId) {
        return worldId.toLowerCase(Locale.ROOT) + ":" + entityId;
    }
}
