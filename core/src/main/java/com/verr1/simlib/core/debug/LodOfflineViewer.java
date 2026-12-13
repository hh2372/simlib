package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.world.LodParallelism;
import com.verr1.simlib.core.world.LodWorldServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public final class LodOfflineViewer {
    private static final String DEFAULT_WORLD_ID = "main";

    private LodOfflineViewer() {
    }

    public static void main(String[] args) throws IOException {
        Options options = Options.parse(args);
        Path terrainRoot = options.terrainRoot()
                .orElseGet(() -> detectTerrainRoot(options.worldId()));
        LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(terrainRoot);
        int loadedChunks;
        LodDebugWebServer webServer;
        if (!Boolean.getBoolean("simlib.terrain.legacy") && java.nio.file.Files.isDirectory(
                terrainRoot.resolve(options.worldId().replaceAll("[^A-Za-z0-9_-]","_")).resolve("v3"))) {
            lodServer.engine().openTerrain(options.worldId(),null);
            loadedChunks = 0;
            webServer = options.rayDebug() ? LodDebugWebServer.createWithRayDebug(lodServer)
                    : LodDebugWebServer.createDefault(lodServer);
        } else if (options.rayDebug()) {
            if (options.rayDebugLoadBlockRadius() > 0) {
                loadedChunks = lodServer.loadCachedTerrainChunksInBlockRadius(options.worldId(), options.rayDebugLoadBlockRadius());
            } else {
                loadedChunks = lodServer.loadCachedTerrainChunks(options.worldId());
            }
            webServer = LodDebugWebServer.createWithRayDebug(lodServer);
        } else {
            loadedChunks = lodServer.loadCachedTerrainChunksInBlockRadius(
                    options.worldId(), options.loadBlockRadius());
            webServer = LodDebugWebServer.createDefault(lodServer);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            webServer.close();
            lodServer.close();
        }, "simlib-offline-viewer-shutdown"));
        lodServer.start();
        webServer.start();

        System.out.println("SimLib offline LOD viewer");
        System.out.println("terrainRoot=" + terrainRoot.toAbsolutePath().normalize());
        System.out.println("world=" + options.worldId());
        System.out.println("loadedChunks=" + loadedChunks);
        System.out.println("loadBlockRadius=" + options.loadBlockRadius());
        System.out.println("parallel=" + LodParallelism.summary());
        if (options.rayDebug()) {
            System.out.println("rayDebugLoadBlockRadius=" + options.rayDebugLoadBlockRadius());
        }
        System.out.println("url=" + webServer.url());
        System.out.println("Press Enter to stop.");
        System.in.read();
        webServer.close();
        lodServer.close();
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
                        } catch (IOException ignored) {
                            return 0L;
                        }
                    })
                    .sum();
        } catch (IOException ignored) {
            return 0L;
        }
    }

    private static long latestModified(Path directory) {
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile)
                    .mapToLong(path -> {
                        try {
                            return Files.getLastModifiedTime(path).toMillis();
                        } catch (IOException ignored) {
                            return 0L;
                        }
                    })
                    .max()
                    .orElse(0L);
        } catch (IOException ignored) {
            return 0L;
        }
    }

    private record Options(
            String worldId,
            Optional<Path> terrainRoot,
            boolean rayDebug,
            int rayDebugLoadBlockRadius,
            int loadBlockRadius
    ) {
        static Options parse(String[] args) {
            String worldId = DEFAULT_WORLD_ID;
            Path terrainRoot = null;
            boolean rayDebug = false;
            int rayDebugLoadBlockRadius = 70;
            int loadBlockRadius = 2048;
            for (String arg : args) {
                if (arg.startsWith("--world=")) {
                    worldId = nonBlank(arg.substring("--world=".length()), DEFAULT_WORLD_ID);
                } else if (arg.startsWith("--terrainRoot=")) {
                    terrainRoot = Path.of(arg.substring("--terrainRoot=".length()));
                } else if (arg.startsWith("--runDir=")) {
                    terrainRoot = Path.of(arg.substring("--runDir=".length())).resolve("simlib-lod").resolve("terrain");
                } else if ("--rayDebug".equals(arg)) {
                    rayDebug = true;
                } else if (arg.startsWith("--rayDebugLoadBlockRadius=")) {
                    rayDebugLoadBlockRadius = Math.max(0, Integer.parseInt(arg.substring("--rayDebugLoadBlockRadius=".length())));
                } else if (arg.startsWith("--loadBlockRadius=")) {
                    loadBlockRadius = Math.max(0, Integer.parseInt(arg.substring("--loadBlockRadius=".length())));
                } else if ("--help".equals(arg) || "-h".equals(arg)) {
                    printHelpAndExit();
                }
            }
            return new Options(
                    worldId, Optional.ofNullable(terrainRoot), rayDebug,
                    rayDebugLoadBlockRadius, loadBlockRadius
            );
        }

        private static String nonBlank(String value, String fallback) {
            return value == null || value.isBlank() ? fallback : value;
        }

        private static void printHelpAndExit() {
            System.out.println("""
                    Usage:
                      gradlew :core:runOfflineLodViewer
                      gradlew :core:runOfflineLodViewer -Pworld=main
                      gradlew :core:runOfflineLodViewer -PterrainRoot=neoforge-1.21.1/run/simlib-lod/terrain
                      gradlew :core:runOfflineLodViewer -PrunDir=neoforge-1.21.1/run
                      gradlew :core:runOfflineLodViewer -PloadBlockRadius=2048
                      gradlew :core:runOfflineLodViewer -PrayDebug -PrayDebugLoadBlockRadius=70
                      gradlew :core:runOfflineLodViewer -PrayDebug -PrayDebugLoadBlockRadius=0
                    """.strip());
            System.exit(0);
        }
    }
}
