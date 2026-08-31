package com.verr1.simlib.core.hud;

import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Reproducible HUD frame build/interpolate benchmark. It is intentionally not part of the
 * normal test suite; run it through the {@code runHudFrameBenchmark} Gradle task.
 */
public final class HudFrameBenchmark {
    private HudFrameBenchmark() {
    }

    public static void main(String[] args) {
        int commandCount = args.length > 0 ? Integer.parseInt(args[0]) : 20_000;
        int iterations = args.length > 1 ? Integer.parseInt(args[1]) : 200;
        System.out.println("HudFrameBenchmark commands=" + commandCount
                + " iterations=" + iterations);
        warmup(commandCount);

        HudFrame previous = buildFrame(commandCount, 1L, 100.0);
        HudFrame current = buildFrame(commandCount, 2L, 104.0);
        long started = System.nanoTime();
        for (int index = 0; index < iterations; index++) {
            HudFrameInterpolator.interpolate(previous, current, 0.5);
        }
        long elapsed = System.nanoTime() - started;
        double perOpMs = elapsed / (double) iterations / 1_000_000.0;
        System.out.printf(
                java.util.Locale.ROOT,
                "commands=%,d interpolateAvgMs=%.3f interpolateOpsPerSecond=%.0f%n",
                commandCount,
                perOpMs,
                iterations * 1_000.0 / perOpMs
        );

        CountingSink sink = new CountingSink();
        long dispatchStarted = System.nanoTime();
        for (int index = 0; index < iterations; index++) {
            HudCommandDispatcher.render(current, sink);
        }
        long dispatchElapsed = System.nanoTime() - dispatchStarted;
        double dispatchPerOpMs = dispatchElapsed / (double) iterations / 1_000_000.0;
        System.out.printf(
                java.util.Locale.ROOT,
                "commands=%,d dispatchAvgMs=%.3f dispatchOpsPerSecond=%.0f%n",
                commandCount,
                dispatchPerOpMs,
                iterations * 1_000.0 / dispatchPerOpMs
        );
    }

    private static void warmup(int commandCount) {
        HudFrame first = buildFrame(commandCount, 1L, 0.0);
        HudFrame second = buildFrame(commandCount, 2L, 1.0);
        for (int index = 0; index < 50; index++) {
            HudFrameInterpolator.interpolate(first, second, 0.5);
        }
    }

    private static HudFrame buildFrame(int commandCount, long version, double offset) {
        HudFrameBuilder builder = new HudFrameBuilder(1_000_000_000L + version, version, 0L);
        List<WorldBoxProjector.WorldBox> boxes = new ArrayList<>(commandCount);
        for (int index = 0; index < commandCount; index++) {
            double x = (index % 100) * 8.0 + offset;
            boxes.add(new WorldBoxProjector.WorldBox(
                    new Vec3d(x, 0.0, 1_000.0),
                    new Vec3d(5.0, 3.0, 8.0),
                    "box-" + index,
                    0xffb0ffb0
            ));
        }
        WorldBoxProjector.CameraView camera = new WorldBoxProjector.CameraView(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(70.0),
                1920,
                1080
        );
        for (WorldBoxProjector.WorldBox box : boxes) {
            WorldBoxProjector.ScreenBox screen = WorldBoxProjector.project(box, camera);
            if (screen.visible()) {
                builder.add(new HudBoxCommand(
                        box.label(),
                        HudLayer.WORLD_BOX,
                        screen.x(),
                        screen.y(),
                        screen.width(),
                        screen.height(),
                        box.colorArgb(),
                        box.label()
                ));
            }
        }
        return builder.build();
    }

    private static final class CountingSink implements HudCommandSink {
        private int count;

        @Override
        public void render(HudRenderCommand command) {
            count++;
        }
    }
}
