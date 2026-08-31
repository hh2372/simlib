package com.verr1.simlib.core.hud;


import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.RadarDetectionKind;
import com.verr1.simlib.core.radar.RadarRwrWarning;
import com.verr1.simlib.core.radar.RadarOperatingMode;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetSpan;
import com.verr1.simlib.core.radar.RadarWeaponState;
import com.verr1.simlib.core.radar.RadarWeaponStatus;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HudCoreTest {
    @Test
    void boundingBoxProjectsToScreenAndShrinksWithDistance() {
        WorldBoxProjector.CameraView camera = new WorldBoxProjector.CameraView(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(70.0),
                1920,
                1080
        );
        WorldBoxProjector.WorldBox box = new WorldBoxProjector.WorldBox(
                new Vec3d(0.0, 0.0, 100.0),
                new Vec3d(5.0, 5.0, 5.0),
                "ship",
                0xffb0ffb0
        );

        WorldBoxProjector.ScreenBox near = WorldBoxProjector.project(box, camera);
        WorldBoxProjector.ScreenBox far = WorldBoxProjector.project(
                new WorldBoxProjector.WorldBox(
                        new Vec3d(0.0, 0.0, 200.0),
                        new Vec3d(5.0, 5.0, 5.0),
                        "ship-far",
                        0xffb0ffb0
                ),
                camera
        );
        WorldBoxProjector.ScreenBox behind = WorldBoxProjector.project(
                new WorldBoxProjector.WorldBox(
                        new Vec3d(0.0, 0.0, -50.0),
                        new Vec3d(5.0, 5.0, 5.0),
                        "behind",
                        0xffb0ffb0
                ),
                camera
        );

        assertTrue(near.visible());
        assertTrue(far.visible());
        assertTrue(far.width() < near.width());
        assertFalse(behind.visible());
        assertEquals(960.0, (near.x() + near.width() * 0.5), 2.0);
        assertEquals(540.0, (near.y() + near.height() * 0.5), 2.0);
    }

    @Test
    void interpolatorBlendsBoxPositionBetweenFrames() {
        HudFrame previous = boxFrame(100.0);
        HudFrame current = boxFrame(140.0);

        HudFrame mid = HudFrameInterpolator.interpolate(previous, current, 0.5);
        HudBoxCommand box = mid.commands().stream()
                .filter(command -> command instanceof HudBoxCommand)
                .map(command -> (HudBoxCommand) command)
                .findFirst()
                .orElseThrow();

        assertEquals(120.0, box.x(), 1.0e-9);
    }

    @Test
    void providerInterpolatesSnapshotBoxesAndEmitsPanels() {
        WorldBoxProjector.CameraView camera = new WorldBoxProjector.CameraView(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(70.0),
                1920,
                1080
        );
        HudFrameProvider provider = new HudFrameProvider("test");
        provider.capture(
                null,
                null,
                List.of(boxAt(0.0, "ship-a"), boxAt(40.0, "ship-b")),
                1_000_000_000L
        );
        provider.capture(
                null,
                null,
                List.of(boxAt(20.0, "ship-a"), boxAt(60.0, "ship-b")),
                1_020_000_000L
        );

        HudFrame mid = provider.frame(
                camera,
                new HudFrameFactory.HudLayout(
                        new HudFrameFactory.HudRect(0, 0, 320, 240),
                        new HudFrameFactory.HudRect(340, 0, 320, 240),
                        new HudFrameFactory.HudRect(0, 260, 320, 120),
                        new HudFrameFactory.HudRect(340, 260, 320, 120),
                        new HudFrameFactory.HudRect(680, 260, 320, 120)
                ),
                0.5
        );

        List<HudBoxCommand> boxes = mid.commands().stream()
                .filter(command -> command instanceof HudBoxCommand)
                .map(command -> (HudBoxCommand) command)
                .toList();
        assertEquals(2, boxes.size());
        assertEquals(994.7909739988304, boxes.get(0).x(), 1.0e-6);
        assertEquals(1290.5142529888894, boxes.get(1).x(), 1.0e-6);
    }

    @Test
    void dispatcherSortsCommandsByLayer() {
        HudFrameBuilder builder = new HudFrameBuilder(1_000_000_000L, 1L, 1_000_000_000L);
        builder.add(new HudTextCommand("overlay", HudLayer.OVERLAY, 0, 0, "top", 0xffffffff, 1.0));
        builder.add(new HudTextCommand("radar", HudLayer.RADAR_PPI, 0, 0, "radar", 0xffffffff, 1.0));
        builder.add(new HudTextCommand("background", HudLayer.BACKGROUND, 0, 0, "bg", 0xffffffff, 1.0));
        HudFrame frame = builder.build();
        List<HudLayer> layers = new ArrayList<>();
        HudCommandSink sink = command -> layers.add(command.layer());

        HudCommandDispatcher.render(frame, sink);

        assertEquals(
                List.of(HudLayer.BACKGROUND, HudLayer.RADAR_PPI, HudLayer.OVERLAY),
                layers
        );
    }

    @Test
    void factoryEmitsRwrWeaponAndContactPanelCommands() {
        SearchRadarFrame radar = new SearchRadarFrame(
                "hud-radar",
                GameplayRadarMode.TRACK_WHILE_SCAN,
                1_000_000_000L,
                true,
                0.0,
                0.0,
                List.of(),
                new RadarQueryResult(
                        "hud-radar", List.of(), 0, 0, 0, 0, 1L, 1L, 1L, 1L
                ),
                List.of(),
                RadarOperatingMode.SRC
        );
        List<RadarRwrWarning> rwr = List.of(new RadarRwrWarning(
                "threat-1", 12_000.0, 0.2, 0.0, 0.8,
                RadarOperatingMode.HDN, true, 1_000_000_000L
        ));
        List<RadarWeaponStatus> weapons = List.of(new RadarWeaponStatus(
                "w-1", RadarWeaponState.MID_COURSE, "target-1", null,
                1_000_000_000L, 1_000_000_000L
        ));

        HudFrame frame = HudFrameFactory.build(
                2_000_000_000L,
                9L,
                radar,
                null,
                null,
                List.of(),
                rwr,
                weapons,
                new HudFrameFactory.HudLayout(
                        new HudFrameFactory.HudRect(0, 0, 320, 240),
                        new HudFrameFactory.HudRect(340, 0, 320, 240),
                        new HudFrameFactory.HudRect(0, 260, 320, 120),
                        new HudFrameFactory.HudRect(340, 260, 320, 120),
                        new HudFrameFactory.HudRect(680, 260, 320, 120)
                )
        );

        assertTrue(frame.commands().stream().anyMatch(command ->
                command instanceof HudTextCommand text && text.layer() == HudLayer.RWR));
        assertTrue(frame.commands().stream().anyMatch(command ->
                command instanceof HudTextCommand text && text.layer() == HudLayer.WEAPON));
    }

    @Test
    void heightmapStoreSamplesCellsAndRasterizerUsesLocalTerrain() {
        short[] heights = new short[16];
        java.util.Arrays.fill(heights, (short) 60);
        byte[] flags = new byte[16];
        flags[5] = TerrainHeightmapChunk.FLAG_WATER;
        TerrainHeightmapChunk chunk = new TerrainHeightmapChunk(
                "test", 0, 0, 4, 1L, heights, flags
        );
        TerrainHeightmapStore store = new TerrainHeightmapStore();
        store.put(chunk);

        assertEquals(60, store.heightAt("test", 8.0, 8.0));
        assertTrue(store.waterAt("test", 6.0, 6.0));
        assertEquals(TerrainHeightmapChunk.NO_TERRAIN, store.heightAt("test", 1000.0, 1000.0));

        HudImageData clutter = FakeClutterRasterizer.rasterize(
                store,
                "test",
                8.0,
                100.0,
                8.0,
                0.0,
                Math.toRadians(45.0),
                10.0,
                32,
                32
        );
        assertTrue(hasOpaquePixels(clutter));

        HudImageData empty = FakeClutterRasterizer.rasterize(
                new TerrainHeightmapStore(),
                "test",
                8.0,
                100.0,
                8.0,
                0.0,
                Math.toRadians(45.0),
                10.0,
                32,
                32
        );
        assertFalse(hasOpaquePixels(empty));
    }

    @Test
    void frameBuilderCopiesExistingFrameBeforeAddingLayers() {
        HudFrame base = boxFrame(100.0);
        HudImageData image = new HudImageData("bg", 2, 2, new byte[16]);
        HudFrame layered = HudFrameBuilder.copyOf(base)
                .withImage(image)
                .add(new HudImageCommand(
                        "bg-cmd", HudLayer.BACKGROUND, 0, 0, 32, 32, "bg", 1.0
                ))
                .build();

        assertEquals(1, layered.images().size());
        assertEquals(2, layered.commands().size());
        assertEquals(HudLayer.BACKGROUND, layered.commands().get(1).layer());
    }

    @Test
    void factoryDrawsTargetSpansAsIndependentVectorLines() {
        // Ships are an independent vector layer above the PPI phosphor, so the HUD must emit
        // one horizontal line per authoritative span and never rasterize targets into the
        // afterglow image. The line exists only while the span is reported for this frame.
        RadarTargetSpan span = new RadarTargetSpan(
                "ship", RadarDetectionKind.DIRECT, 4, 0,
                0.0, 0.0, 1_200.0,
                -0.02, 0.02, 0.0, 0.0,
                1_180.0, 1_220.0,
                1.0e-9, 12.0, 0.0, 0.8, 6,
                RadarTargetAttributes.UNKNOWN
        );
        SearchRadarFrame radar = new SearchRadarFrame(
                "hud-radar",
                GameplayRadarMode.TRACK_WHILE_SCAN,
                1_000_000_000L,
                true,
                0.0,
                0.0,
                List.of(),
                new RadarQueryResult(
                        "hud-radar", List.of(), 0, 0, 0, 0, 1L, 1L, 1L, 1L
                ),
                List.of(),
                RadarOperatingMode.SRC,
                List.of(span)
        );

        HudFrame frame = HudFrameFactory.build(
                2_000_000_000L,
                3L,
                radar,
                null,
                null,
                List.of(),
                new HudFrameFactory.HudLayout(
                        new HudFrameFactory.HudRect(1600, 20, 300, 200),
                        new HudFrameFactory.HudRect(20, 20, 300, 200)
                )
        );

        HudLineCommand line = frame.commands().stream()
                .filter(command -> command instanceof HudLineCommand)
                .map(command -> (HudLineCommand) command)
                .filter(command -> command.layer() == HudLayer.RADAR_TARGET)
                .findFirst()
                .orElseThrow();
        assertEquals(line.y1(), line.y2(), 1.0e-9, "a target span must be a horizontal line");
        assertTrue(line.x2() > line.x1(), "the line must have a visible length");
        // Range 1200 m of a 4800 m scope: the line sits three quarters up from the near edge.
        assertEquals(20.0 + 200.0 * 0.75, line.y1(), 1.0e-6);
        assertTrue(frame.images().stream().noneMatch(image -> image.key().equals("ship")));
    }

    @Test
    void factoryEmitsRadarIrImagesAndWorldBoxMarker() {
        SearchRadarFrame radar = new SearchRadarFrame(
                "hud-radar",
                GameplayRadarMode.TRACK_WHILE_SCAN,
                1_000_000_000L,
                true,
                0.0,
                0.0,
                List.of(),
                new RadarQueryResult(
                        "hud-radar", List.of(), 0, 0, 0, 0, 1L, 1L, 1L, 1L
                ),
                List.of(new SearchRadarFrame.PersistentCellView(
                        0.0, 0.0, 100.0, 1.0e-6, 0.0
                )),
                RadarOperatingMode.SRC
        );
        IrSeekerFrameResult ir = new IrSeekerFrameResult(
                "hud-ir", 4, 4, new float[16], 0.0f, 0.0f,
                0, 0, 0, 1L, 1L, 1L
        );
        WorldBoxProjector.CameraView camera = new WorldBoxProjector.CameraView(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(70.0),
                1920,
                1080
        );
        WorldBoxProjector.WorldBox box = new WorldBoxProjector.WorldBox(
                new Vec3d(0.0, 0.0, 100.0),
                new Vec3d(5.0, 5.0, 5.0),
                "hostile-ship",
                0xffff5050
        );

        HudFrame frame = HudFrameFactory.build(
                2_000_000_000L,
                7L,
                radar,
                ir,
                camera,
                List.of(box),
                new HudFrameFactory.HudLayout(
                        new HudFrameFactory.HudRect(1600, 20, 300, 200),
                        new HudFrameFactory.HudRect(20, 20, 300, 200)
                )
        );

        assertTrue(frame.images().stream().anyMatch(image -> image.key().startsWith("radar-")));
        assertTrue(frame.images().stream().anyMatch(image -> image.key().startsWith("ir-")));
        assertTrue(frame.commands().stream().anyMatch(command ->
                command instanceof HudBoxCommand
                        && ((HudBoxCommand) command).label().equals("hostile-ship")));
    }

    private static HudFrame boxFrame(double x) {
        HudFrameBuilder builder = new HudFrameBuilder(1_000_000_000L, 1L, 1_000_000_000L);
        builder.add(new HudBoxCommand(
                "marker", HudLayer.WORLD_BOX, x, 100.0, 80.0, 120.0,
                0xffb0ffb0, "marker"
        ));
        return builder.build();
    }

    private static WorldBoxProjector.WorldBox boxAt(double x, String label) {
        return new WorldBoxProjector.WorldBox(
                new Vec3d(x, 0.0, 100.0),
                new Vec3d(5.0, 5.0, 5.0),
                label,
                0xffff5050
        );
    }

    private static boolean hasOpaquePixels(HudImageData image) {
        byte[] rgba = image.rgba();
        for (int index = 3; index < rgba.length; index += 4) {
            if ((rgba[index] & 0xff) > 0) {
                return true;
            }
        }
        return false;
    }
}
