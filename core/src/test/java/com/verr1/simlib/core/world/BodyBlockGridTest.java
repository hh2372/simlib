package com.verr1.simlib.core.world;

import com.verr1.simlib.core.body.*;
import com.verr1.simlib.core.body.PhysicalEntityBlockPatchInput.Block;
import com.verr1.simlib.core.body.PhysicalEntityBlockPatchInput.Builder;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BodyBlockGridTest {
    @TempDir Path root;
    private static final Block SOLID = new Block(true, 300, "stone");
    private static final Block HIDDEN = new Block(true, 325, "wood");
    private static final Block DECORATION = new Block(false, 295, "plant");
    private static final BodyBounds BOX = new BodyBounds(new Vec3d(-1,-1,-1), new Vec3d(2,2,2));

    @Test void innerBlockSurvivesThenExposesItsOwnProperties() {
        try (var engine = LodWorldEngine.create(root)) {
            var world = engine.world("world");
            var batch = new Builder(BOX);
            for (int x=-1; x<=1; x++) for (int y=-1; y<=1; y++) for (int z=-1; z<=1; z++)
                batch.set(x,y,z,SOLID);
            var initial = batch.build("ship", 8);
            batch.set(0,0,0,null);
            var faces = engine.applyPhysicalEntityBlockPatch("world", initial, null);
            assertEquals(54, faces.size());
            var first = world.physicalEntityBlocks("ship").orElseThrow();
            assertEquals(27, first.size());
            assertEquals(8, first.sectionCount());
            long version = world.entityStaticVersion();
            var interior = new Builder(BOX);
            interior.set(0,0,0,HIDDEN);
            assertSame(faces, world.applyPhysicalEntityBlockPatch(interior.build("ship",8),null));
            assertEquals(version, world.entityStaticVersion());
            assertEquals(SOLID,first.block(0,0,0));
            var grid = world.physicalEntityBlocks("ship").orElseThrow();
            assertEquals(HIDDEN,grid.block(0,0,0));

            var pose = new PhysicalEntityPoseInput("ship", new Vec3d(10,11,12),
                    new Matrix3d(0,0,1, 0,1,0, -1,0,0));
            world.updatePhysicalEntityPose(pose);
            assertSame(grid,world.physicalEntityBlocks("ship").orElseThrow());
            var opening = new Builder(BOX);
            opening.set(1,0,0,null);
            var updated = world.applyPhysicalEntityBlockPatch(opening.build("ship",8),null);
            assertEquals(58,updated.size());
            var revealed = updated.stream().filter(f -> f.blockX()==0 && f.blockY()==0 && f.blockZ()==0)
                    .findFirst().orElseThrow();
            assertEquals(SensorFace.EAST,revealed.face());
            assertEquals("wood",revealed.materialId());
            assertEquals(325,revealed.temperatureKelvin());
            var rendered = world.renderSnapshot(1,false).entities().get(0);
            assertEquals(pose.position(),rendered.transform().position());
            assertEquals(updated,rendered.rawFaces());
            assertEquals(List.of(8,4,2,1),rendered.textureLods().stream().map(SixFaceSignalTexture::resolution).toList());
            for (var lod : rendered.textureLods()) {
                assertEquals(6,lod.faces().size());
                assertTrue(lod.totalThermalSignal()>0);
            }
            assertEquals(SOLID,grid.block(1,0,0));
            world.removePhysicalEntity("ship");
            assertTrue(world.physicalEntityBlocks("ship").isEmpty());
        }
    }

    @Test void randomizedBatchesMatchFullRescanAcrossSections() {
        var bounds = new BodyBounds(new Vec3d(-4,14,-18),new Vec3d(4,18,-14));
        var random = new Random(211);
        Block[][][] expected = new Block[8][4][4];
        try (var engine = LodWorldEngine.create(root)) {
            var world = engine.world("world");
            for (int pass=0;pass<50;pass++) {
                var edits = new Builder(bounds);
                for (int i=0;i<48;i++) {
                    int x=random.nextInt(8), y=random.nextInt(4), z=random.nextInt(4);
                    var value = switch(random.nextInt(4)) {
                        case 1 -> SOLID;
                        case 2 -> HIDDEN;
                        case 3 -> DECORATION;
                        default -> null;
                    };
                    edits.set(x-4,y+14,z-18,value);
                    expected[x][y][z]=value;
                }
                var faces = world.applyPhysicalEntityBlockPatch(edits.build("ship",4),null);
                var grid = world.physicalEntityBlocks("ship").orElseThrow();
                for (int x=0;x<8;x++) for (int y=0;y<4;y++) for (int z=0;z<4;z++)
                    assertEquals(expected[x][y][z],grid.block(x-4,y+14,z-18));
                var audit = SurfacePatchAudit.compare(bounds, (x,y,z) -> {
                    if (x< -4 || x>=4 || y<14 || y>=18 || z< -18 || z>= -14) return false;
                    var block=expected[x+4][y-14][z+18];
                    return block!=null && block.solid();
                }, faces);
                assertTrue(audit.matches(),audit::toString);
                var expectedLods = SurfaceTextureMapper.mapLods(bounds, faces, List.of(4,2,1),
                        new SensorMaterialRegistry());
                var actual = world.renderSnapshot(1,false).entities().get(0).textureLods();
                for (int i=0; i<3; i++) for (var side : SensorFace.values()) {
                    var left=expectedLods.get(i).face(side);
                    var right=actual.get(i).face(side);
                    for (int u=0;u<left.width();u++) for (int v=0;v<left.height();v++) {
                        var full=left.texelAt(u,v);
                        var partial=right.texelAt(u,v);
                        assertEquals(full.coverage(),partial.coverage(),1e-5);
                        assertEquals(full.minDepth(),partial.minDepth(),1e-5);
                        assertEquals(full.maxDepth(),partial.maxDepth(),1e-5);
                    }
                }
            }
        }
    }

    @Test void incrementalScanAcrossBoundaryAndBulkRemoval() {
        var bounds = new BodyBounds(new Vec3d(30000000,0,0),new Vec3d(30000016,2,16));
        try (var engine = LodWorldEngine.create(root)) {
            var world=engine.world("world");
            for (int y=0;y<2;y++) {
                var layer=new Builder(bounds);
                for (int x=0;x<16;x++) for (int z=0;z<16;z++) layer.set(30000000+x,y,z,SOLID);
                var faces=world.applyPhysicalEntityBlockPatch(layer.build("ship",8),null);
                assertEquals(512+64*(y+1),faces.size());
            }
            assertEquals(512,world.physicalEntityBlocks("ship").orElseThrow().size());
            world.clearDynamic();
            assertTrue(world.physicalEntityBlocks("ship").isEmpty());
        }
    }

    @Test void expansionDoesNotRebaseBlocksOrCopyBetweenWorlds() {
        try (var engine=LodWorldEngine.create(root)) {
            var original = new Builder(BOX);
            original.set(-1,0,0,SOLID);
            engine.applyPhysicalEntityBlockPatch("first",original.build("ship",4),null);
            var expanded = new BodyBounds(new Vec3d(-17,-1,-1),BOX.max());
            var edit = new Builder(expanded);
            edit.set(-2,0,0,HIDDEN);
            var faces=engine.applyPhysicalEntityBlockPatch("first",edit.build("ship",4),null);
            assertEquals(10,faces.size());
            assertEquals(SOLID,engine.physicalEntityBlocks("first","ship").orElseThrow().block(-1,0,0));
            assertTrue(engine.physicalEntityBlocks("second","ship").isEmpty());
            assertEquals(expanded,engine.world("first").renderSnapshot(1,false).entities().get(0).bounds());
            engine.world("first").applyPhysicalEntitySurfacePatch(
                    new PhysicalEntitySurfacePatchInput("ship",expanded,List.of(),List.of(),4));
            assertTrue(engine.physicalEntityBlocks("first","ship").isEmpty());
        }
    }

    @Test void explicitAirAndLastEditWinWithoutCreatingEmptyBoxes() {
        try (var engine = LodWorldEngine.create(root)) {
            var world = engine.world("world");
            var edits = new Builder(BOX);
            edits.set(0,0,0,SOLID);
            edits.set(0,0,0,DECORATION);
            assertTrue(world.applyPhysicalEntityBlockPatch(edits.build("ship",4),null).isEmpty());
            assertEquals(DECORATION,world.physicalEntityBlocks("ship").orElseThrow().block(0,0,0));
            assertTrue(world.renderSnapshot(1,false).entities().isEmpty());
            edits.set(0,0,0,SOLID);
            assertEquals(6,world.applyPhysicalEntityBlockPatch(edits.build("ship",4),null).size());
            edits.set(0,0,0,null);
            assertTrue(world.applyPhysicalEntityBlockPatch(edits.build("ship",4),null).isEmpty());
            assertTrue(world.physicalEntityBlocks("ship").isEmpty());
            assertTrue(world.renderSnapshot(1,false).entities().isEmpty());
        }
    }
}
