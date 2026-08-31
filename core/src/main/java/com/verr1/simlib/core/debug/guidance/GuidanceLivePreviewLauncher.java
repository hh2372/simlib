package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.debug.LodDebugWebServer;
import com.verr1.simlib.core.world.LodParallelism;
import com.verr1.simlib.core.world.LodWorldServer;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Live guidance-world preview: one standard LOD server + debug web server whose world is
 * the guidance test world. Noise terrain is baked to .slor files by
 * {@link GuidanceWorldBaker} and loaded through the standard cached-terrain path; vessels
 * patrol on water; missiles launched from the web UI fly as visible physical entities.
 * The 3D viewer ({@code /}) shows terrain, vessel boxes, signals and missiles, draws the
 * live trajectories as overlay polylines (no ghost-box entities) and replays recorded
 * runs/test cases from the runs directory.
 *
 * <pre>gradlew :core:runGuidanceLivePreview</pre>
 */
public final class GuidanceLivePreviewLauncher {
    private GuidanceLivePreviewLauncher() {
    }

    public static void main(String[] args) throws Exception {
        String worldId = option(args, "world", "guidance-range");
        long seed = Long.parseLong(option(args, "seed", "3735928559"));
        int radiusChunks = Integer.parseInt(option(args, "radius", "256"));
        int loadRadius = Integer.parseInt(option(args, "loadRadius", "4096"));
        int port = Integer.parseInt(option(args, "port", "19091"));
        long runSeconds = Long.parseLong(option(args, "runSeconds", "0"));
        boolean bake = Boolean.parseBoolean(option(args, "bake", "true"));
        Path terrainRoot = Path.of(option(args, "terrainRoot", ".tmp/guidance-terrain"));
        Path runsDir = Path.of(option(args, "runsDir", ".tmp/guidance-runs"));

        if (bake) {
            System.out.println("baking guidance terrain ...");
            int chunks = GuidanceWorldBaker.bake(new GuidanceRangeConfig(
                    worldId, seed, radiusChunks, 0.1, terrainRoot, null, false
            ));
            System.out.println("baked chunks=" + chunks);
        }

        LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(terrainRoot);
        LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, port, false);
        java.util.concurrent.atomic.AtomicReference<GuidanceSceneController> sceneRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        AtomicBoolean closed = new AtomicBoolean();
        Runnable closeAll = () -> {
            if (closed.compareAndSet(false, true)) {
                GuidanceSceneController scene = sceneRef.get();
                if (scene != null) {
                    scene.close();
                }
                webServer.close();
                lodServer.close();
            }
        };
        Thread shutdownHook = new Thread(closeAll, "guidance-live-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
        try {
            // Scene dt follows the ecosystem-wide 40 Hz default (GuidanceRangeConfig
            // .defaults()); the guidance driver paces emissions/tracks off dt, so an
            // out-of-band 10 Hz here silently 4x-stretches every per-tick interval.
            GuidanceRangeConfig config = new GuidanceRangeConfig(
                    worldId, seed, radiusChunks, GuidanceRangeConfig.defaults().dtSeconds(),
                    terrainRoot, runsDir, false
            );
            GuidanceSceneController scene = new GuidanceSceneController(lodServer, config);
            sceneRef.set(scene);
            webServer.setGuidanceScene(scene);
            lodServer.start();
            webServer.start();
            if (!webServer.isRunning()) {
                throw new IllegalStateException("cannot bind web preview near port " + port);
            }
            scene.start();
            webServer.setGuidanceLiveHandler(scene.liveHandler());

            System.out.println("SimLib guidance live preview");
            System.out.println("url=" + webServer.url());
            System.out.println("world=" + worldId);
            System.out.println("guidanceScene=" + (scene.isRunning() ? "on" : "off"));
            System.out.println("runsDir=" + runsDir.toAbsolutePath().normalize());
            System.out.println("parallel=" + LodParallelism.summary());
            System.out.println("3D viewer: " + webServer.url() + "?world=" + worldId);
            System.out.println("replay page: " + webServer.url() + "guidance");
            System.out.println("guidance mode switch: /api/guidance/mode?action=on|off");
            System.out.println("Stop with Ctrl+C.");
            if (runSeconds > 0L) {
                new CountDownLatch(1).await(runSeconds, TimeUnit.SECONDS);
            } else {
                new CountDownLatch(1).await();
            }
        } finally {
            closeAll.run();
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
                // JVM shutdown in progress.
            }
        }
    }

    private static String option(String[] args, String name, String fallback) {
        for (String arg : args) {
            if (arg.startsWith("--" + name + "=")) {
                return arg.substring(name.length() + 3);
            }
        }
        return fallback;
    }
}
