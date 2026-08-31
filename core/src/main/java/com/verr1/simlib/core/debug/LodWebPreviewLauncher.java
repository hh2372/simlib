package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodParallelism;
import com.verr1.simlib.core.world.LodPlayerMarker;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.world.LodWorldServer;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;

import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/** Core-only launcher for the LOD web preview, radar PPI, and infrared seeker image. */
public final class LodWebPreviewLauncher {
    private LodWebPreviewLauncher() {
    }

    public static void main(String[] args) throws Exception {
        Options options = Options.parse(args);
        Path terrainRoot = options.terrainRoot().orElseGet(() -> detectTerrainRoot(options.worldId()));
        LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(terrainRoot);
        LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, options.port(), options.rayDebug());
        // 普通预览也支持 viewer 里的 guidance: on/off 开关（on 时烘焙/加载噪声地形+导弹场景）。
        webServer.setGuidanceScene(new com.verr1.simlib.core.debug.guidance.GuidanceSceneController(lodServer));
        AtomicBoolean closed = new AtomicBoolean();
        Runnable closeAll = () -> {
            if (closed.compareAndSet(false, true)) {
                webServer.close();
                lodServer.close();
            }
        };
        Thread shutdownHook = new Thread(closeAll, "simlib-web-preview-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
        try {
            int loadedChunks = options.loadTerrain()
                    && options.terrainLoadBlockRadius() > 0
                    && Files.isDirectory(terrainRoot.resolve(options.worldId()))
                    ? lodServer.loadCachedTerrainChunksInBlockRadius(
                            options.worldId(), options.terrainLoadBlockRadius())
                    : 0;
            if (options.demo()) {
                installDemoScene(lodServer.engine().world(options.worldId()));
            }
            lodServer.start();
            webServer.start();
            if (!webServer.isRunning()) {
                throw new IllegalStateException("Cannot bind web preview near port " + options.port());
            }

            System.out.println("SimLib standalone sensor web preview");
            System.out.println("url=" + webServer.url());
            System.out.println("world=" + options.worldId());
            System.out.println("terrainRoot=" + terrainRoot.toAbsolutePath().normalize());
            System.out.println("loadedChunks=" + loadedChunks);
            System.out.println("terrainLoadBlockRadius=" + options.terrainLoadBlockRadius());
            System.out.println("demo=" + options.demo());
            System.out.println("parallel=" + LodParallelism.summary());
            System.out.println("Stop with Ctrl+C.");
            if (options.openBrowser()) {
                openBrowser(webServer.url());
            }
            if (options.runSeconds() > 0L) {
                new CountDownLatch(1).await(options.runSeconds(), TimeUnit.SECONDS);
            } else {
                new CountDownLatch(1).await();
            }
        } finally {
            closeAll.run();
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
                // JVM shutdown is already in progress.
            }
        }
    }

    private static Path detectTerrainRoot(String worldId) {
        List<Path> candidates = new ArrayList<>();
        candidates.add(Path.of("simlib-lod", "terrain"));
        candidates.add(Path.of("neoforge-1.21.1", "run", "simlib-lod", "terrain"));
        candidates.add(Path.of("forge-1.20.1", "run", "simlib-lod", "terrain"));
        candidates.add(Path.of(".tmp", "simlib-lod", "terrain"));
        return candidates.stream()
                .filter(root -> Files.isDirectory(root.resolve(worldId)))
                .max(Comparator
                        .comparingLong((Path root) -> totalBytes(root.resolve(worldId)))
                        .thenComparingLong(root -> latestModified(root.resolve(worldId))))
                .orElse(Path.of("simlib-lod", "terrain"));
    }

    private static long totalBytes(Path directory) {
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile)
                    .mapToLong(path -> {
                        try {
                            return Files.size(path);
                        } catch (Exception ignored) {
                            return 0L;
                        }
                    })
                    .sum();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static long latestModified(Path directory) {
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile)
                    .mapToLong(path -> {
                        try {
                            return Files.getLastModifiedTime(path).toMillis();
                        } catch (Exception ignored) {
                            return 0L;
                        }
                    })
                    .max()
                    .orElse(0L);
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static void installDemoScene(LodWorld world) {
        putDemoTarget(world, "radar-demo-near", 0.0, 220.0, new Vec3d(34.0, 14.0, 58.0), 900.0f, 140.0);
        putDemoTarget(world, "radar-demo-port", -90.0, 430.0, new Vec3d(26.0, 12.0, 42.0), 620.0f, 85.0);
        putDemoTarget(world, "radar-demo-starboard", 145.0, 690.0, new Vec3d(48.0, 18.0, 76.0), 780.0f, 210.0);
        double cameraY = aboveTerrain(world, 0.0, -36.0, 24.0, 96.0);
        world.putPlayerMarker(new LodPlayerMarker(
                "preview-camera", "Preview camera", new Vec3d(0.0, cameraY, -36.0), cameraY + 2.0
        ));
    }

    private static void putDemoTarget(
            LodWorld world,
            String id,
            double worldX,
            double worldZ,
            Vec3d size,
            float temperatureKelvin,
            double radarCrossSection
    ) {
        double worldY = aboveTerrain(world, worldX, worldZ, size.y() * 0.5 + 12.0, 96.0);
        Vec3d position = new Vec3d(worldX, worldY, worldZ);
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-size.x() * 0.5, -size.y() * 0.5, -size.z() * 0.5),
                new Vec3d(size.x() * 0.5, size.y() * 0.5, size.z() * 0.5)
        );
        SixFaceSignalTexture texture = SixFaceSignalTexture.dynamic(bounds, 16);
        texture.fillUniformTemperature(temperatureKelvin, 0.05f, true);
        PhysicalCubeEntity entity = new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.fromRotationMatrix(position, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO),
                texture
        );
        world.putPhysicalEntity(entity);
        world.putRadarSignature(id, RadarSignature.uniform(radarCrossSection));
    }

    private static double aboveTerrain(
            LodWorld world,
            double worldX,
            double worldZ,
            double clearance,
            double fallback
    ) {
        double terrainTop = world.terrainTopY(worldX, worldZ, 32.0);
        return Double.isFinite(terrainTop) ? terrainTop + clearance : fallback;
    }

    private static void openBrowser(String url) {
        if (GraphicsEnvironment.isHeadless() || !Desktop.isDesktopSupported()) {
            System.out.println("Browser was not opened: desktop integration is unavailable.");
            return;
        }
        try {
            Desktop.getDesktop().browse(URI.create(url));
        } catch (Exception error) {
            System.out.println("Browser was not opened: " + error.getMessage());
        }
    }

    private record Options(
            String worldId,
            Optional<Path> terrainRoot,
            int port,
            boolean demo,
            boolean loadTerrain,
            int terrainLoadBlockRadius,
            boolean openBrowser,
            boolean rayDebug,
            long runSeconds
    ) {
        private static Options parse(String[] args) {
            String worldId = "main";
            Path terrainRoot = null;
            int port = 19091;
            boolean demo = true;
            boolean loadTerrain = true;
            int terrainLoadBlockRadius = 2048;
            boolean openBrowser = false;
            boolean rayDebug = false;
            long runSeconds = 0L;
            for (String arg : args) {
                if (arg.startsWith("--world=")) {
                    worldId = nonBlank(arg.substring("--world=".length()), "main");
                } else if (arg.startsWith("--terrainRoot=")) {
                    terrainRoot = Path.of(arg.substring("--terrainRoot=".length()));
                } else if (arg.startsWith("--runDir=")) {
                    terrainRoot = Path.of(arg.substring("--runDir=".length())).resolve("simlib-lod").resolve("terrain");
                } else if (arg.startsWith("--port=")) {
                    port = Integer.parseInt(arg.substring("--port=".length()));
                } else if (arg.startsWith("--demo=")) {
                    demo = parseBoolean(arg.substring("--demo=".length()));
                } else if (arg.startsWith("--loadTerrain=")) {
                    loadTerrain = parseBoolean(arg.substring("--loadTerrain=".length()));
                } else if (arg.startsWith("--terrainLoadBlockRadius=")) {
                    terrainLoadBlockRadius = Math.max(
                            0, Integer.parseInt(arg.substring("--terrainLoadBlockRadius=".length()))
                    );
                } else if (arg.startsWith("--openBrowser=")) {
                    openBrowser = parseBoolean(arg.substring("--openBrowser=".length()));
                } else if ("--rayDebug".equals(arg)) {
                    rayDebug = true;
                } else if (arg.startsWith("--runSeconds=")) {
                    runSeconds = Math.max(0L, Long.parseLong(arg.substring("--runSeconds=".length())));
                } else if ("--help".equals(arg) || "-h".equals(arg)) {
                    printHelpAndExit();
                } else {
                    throw new IllegalArgumentException("Unknown option: " + arg);
                }
            }
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("port must be in [1, 65535]");
            }
            return new Options(
                    worldId, Optional.ofNullable(terrainRoot), port, demo,
                    loadTerrain, terrainLoadBlockRadius, openBrowser, rayDebug, runSeconds
            );
        }

        private static boolean parseBoolean(String value) {
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "true", "1", "yes", "on" -> true;
                case "false", "0", "no", "off" -> false;
                default -> throw new IllegalArgumentException("Invalid boolean value: " + value);
            };
        }

        private static String nonBlank(String value, String fallback) {
            return value == null || value.isBlank() ? fallback : value;
        }

        private static void printHelpAndExit() {
            System.out.println("""
                    Usage:
                      gradlew :core:runLodWebPreview
                      gradlew :core:runLodWebPreview -PopenBrowser=true -Pport=19091
                      gradlew :core:runLodWebPreview -Pdemo=false -PrunDir=neoforge-1.21.1/run

                    Java options:
                      --world=main
                      --terrainRoot=simlib-lod/terrain | --runDir=neoforge-1.21.1/run
                      --port=19091 --demo=true --loadTerrain=true --terrainLoadBlockRadius=2048
                      --openBrowser=false
                      --rayDebug --runSeconds=10
                    """.strip());
            System.exit(0);
        }
    }
}
