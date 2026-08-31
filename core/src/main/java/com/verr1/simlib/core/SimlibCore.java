package com.verr1.simlib.core;


import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.debug.LodDebugWebServer;
import com.verr1.simlib.core.hud.TerrainHeightmapStore;
import com.verr1.simlib.core.world.LodWorldServer;
import com.verr1.simlib.core.world.LodWorldEngine;

public final class SimlibCore {
    private static final LodWorldServer LOD_SERVER = LodWorldServer.createDefault();
    private static final LodDebugWebServer LOD_DEBUG_WEB = LodDebugWebServer.createDefault(LOD_SERVER);
    private static final TerrainHeightmapStore CLIENT_HEIGHTMAP = new TerrainHeightmapStore();

    private SimlibCore() {
    }

    /**
     * Direct engine access for queries and single-threaded drivers. Concurrent platforms
     * must prefer {@link #lodServer()} for every state mutation: the server queue is the
     * only ordering guarantee between writers (see {@link LodWorld}'s threading contract).
     */
    public static LodWorldEngine lodWorld() {
        return LOD_SERVER.engine();
    }

    public static LodWorldServer lodServer() {
        return LOD_SERVER;
    }

    public static LodDebugWebServer lodDebugWeb() {
        return LOD_DEBUG_WEB;
    }

    /** Compact height fields received on the client; server never reads this store. */
    public static TerrainHeightmapStore clientHeightmap() {
        return CLIENT_HEIGHTMAP;
    }

    public static void start() {
        LOD_SERVER.start();
    }

    public static void startLodDebugWeb() {
        start();
        if (LOD_DEBUG_WEB.guidanceScene() == null) {
            // 游戏内 web 端同样提供 guidance: on/off 开关（噪声地形烘进本机 terrain root）。
            LOD_DEBUG_WEB.setGuidanceScene(
                    new com.verr1.simlib.core.debug.guidance.GuidanceSceneController(LOD_SERVER)
            );
        }
        LOD_DEBUG_WEB.start();
    }

    public static void stopLodDebugWeb() {
        LOD_DEBUG_WEB.stop();
    }

    /**
     * Drops every per-world state (terrain, entities, surfaces, radars, decoys) and stops the
     * debug web. Platform layers call this when a server stops so a later save never sees the
     * previous save's state through the static singleton.
     */
    public static void clearWorldStates() {
        LOD_SERVER.engine().clear();
        LOD_DEBUG_WEB.stop();
    }

    public static void shutdown() {
        LOD_DEBUG_WEB.close();
        LOD_SERVER.close();
    }
}
