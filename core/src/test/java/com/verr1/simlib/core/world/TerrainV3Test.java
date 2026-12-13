package com.verr1.simlib.core.world;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.*;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(45)
class TerrainV3Test {
    @TempDir Path root;

    private static LodTerrainSnapshot.Chunk chunk(int x,int z,int sy,byte[] data) {
        return new LodTerrainSnapshot.Chunk("world",x,z,sy*16,sy*16+16,
                List.of(new LodTerrainSnapshot.Section(sy,data)));
    }
    private static byte[] one(int x,int y,int z,int m) {
        byte[] a=new byte[4096];
        a[LodTerrainSnapshot.blockIndex(x,y,z)]=(byte)m;
        return a;
    }

    @Test void everyVoxelSurvivesBothCodecsAndBrickPacking() {
        var random=new Random(5);
        for (int pass=0;pass<12;pass++) {
            byte[] a=new byte[4096];
            for (int i=0;i<a.length;i++) a[i]=(byte)(pass<5 ? pass : random.nextInt(5));
            var c=TerrainChunkData.from(chunk(-33,44,-4,a));
            var d=TerrainCodec.decode(TerrainCodec.encode(c,pass%2==0 ? 1:6));
            for (int i=0;i<4096;i++) {
                int x=i&15,y=(i>>8)-64,z=(i>>4)&15;
                assertEquals(a[i],d.material(x,y,z));
                long mask=d.section(y).mask(TerrainSection.brick(x,y,z));
                assertEquals(a[i]>0 && a[i]<4,(mask & (1L<<TerrainSection.bit(x,y,z)))!=0);
            }
        }
    }

    @Test void incompleteNearPagePreventsFalseDistantHitAndSnapshotIsStable() throws Exception {
        try (var engine=LodWorldEngine.create(root)) {
            var s=engine.openTerrain("world",null);
            engine.putTerrainChunkSnapshot(chunk(0,0,0,one(8,2,2,3)));
            s.compact();
            engine.putTerrainChunkSnapshot(chunk(1,0,0,one(2,2,2,1)));
            var cold=s.queryIndex();
            var a=new Vec3d(0.5,2.5,2.5);
            var b=new Vec3d(28.5,2.5,2.5);
            var far=cold.hitSegment(a,b,.5);
            assertFalse(far.terrainComplete());
            assertEquals(17.5,far.hitDistance(),1e-8);
            s.cache.io.submit(() -> {}).get();
            assertEquals(far,cold.hitSegment(a,b,.5));
            var hit=engine.tracePropagationSurface("world",new PropagationRay("x",a,b,null));
            assertTrue(hit.hit().terrainComplete());
            assertEquals(7.5,hit.hit().hitDistance(),1e-8);
            assertEquals(-1,hit.surfaceNormal().x());
            assertEquals(SensorMaterialProfile.WATER_ID,hit.material().id());
            var reverse=engine.tracePropagationSurface("world",new PropagationRay("r",new Vec3d(14,2.5,2.5),a,null));
            assertEquals(SensorMaterialProfile.WATER_ID,reverse.material().id());
            assertTrue(s.queryIndex().hitSegment(a,new Vec3d(100,2.5,2.5),.5).terrainComplete());
            assertFalse(s.queryIndex().hitSegment(a,new Vec3d(100,3.5,3.5),2).blocked());
            assertFalse(s.queryIndex().hitSegment(new Vec3d(-1,1,1),a,.5).terrainComplete());
        }
        try (var engine=LodWorldEngine.create(root)) {
            var s=engine.openTerrain("world",null);
            s.cache.io.submit(() -> {}).get();
            assertEquals(TerrainStore.State.UNLOADED,s.state(0,0));
            assertEquals(3,s.read(0,0).material(8,2,2));
            assertEquals(0,s.diagnostics().bytes());
            var first=s.queryIndex().hitSegment(new Vec3d(1,7,1),new Vec3d(28,7,1),.5);
            assertTrue(first.terrainComplete());
            assertEquals(0,s.diagnostics().loads());
        }
    }

    @Test void nearbyManifestMatchesFullVersionsAndDiskMeshesAfterReopen() throws Exception {
        byte[][] before = new byte[6][];
        try (var server = LodWorldServer.createForTerrainRoot(root)) {
            var engine = server.engine();
            var store = engine.openTerrain("world", null);
            var random = new Random(913);
            for (int cx : new int[]{-33, -32, -29, -27, -25, -24, 0}) {
                for (int cz : new int[]{-8, -4, -1, 0}) {
                    byte[] data = new byte[4096];
                    if (cx == -29) Arrays.fill(data, (byte)1);
                    else for (int i = 0; i < data.length; i++) data[i] = (byte)random.nextInt(5);
                    engine.putTerrainChunkSnapshot(chunk(cx, cz, -1, data));
                }
            }
            store.flushWrites();
            var service = new TerrainTileService(server);
            String near = service.nearbyManifestJson("world", -4, -1);
            String full = service.manifestJson("world");
            assertTrue(near.contains("\"partial\":true"));
            assertFalse(full.contains("\"partial\""));
            assertFalse(near.contains("\"x\":0,"));
            assertTrue(full.contains("\"x\":0,"));
            String local = near.substring(near.indexOf("\"tiles\":[") + 9, near.indexOf("],\"cache\""));
            assertTrue(local.contains("\"x\":-4,\"z\":-1"));
            assertTrue(full.contains(local));
            assertTrue(service.nearbyManifestJson("world", 42, 42).contains("\"tiles\":[]"));
            for (int i = 0; i < 6; i++) before[i] = service.tile("world", -4, -1, i);
        }
        try (var server = LodWorldServer.createForTerrainRoot(root)) {
            var store = server.engine().openTerrain("world", null);
            store.directoryReady().join();
            var service = new TerrainTileService(server);
            for (int i = 0; i < 6; i++) {
                byte[] after = service.tile("world", -4, -1, i);
                // Runtime snapshot stamps may differ across sessions.
                assertArrayEquals(Arrays.copyOfRange(before[i], 24, before[i].length),
                        Arrays.copyOfRange(after, 24, after.length));
            }
            assertEquals(0, store.diagnostics().bytes());
            assertEquals(0, store.diagnostics().loads());
        }
    }

    @Test void sectionEditAndViewerUseSameMeterScale() throws Exception {
        try (var server=LodWorldServer.createForTerrainRoot(root)) {
            var engine=server.engine();
            var s=engine.openTerrain("world",null);
            engine.putTerrainChunkSnapshot(chunk(-1,-1,-1,one(15,15,15,1)));
            s.flushWrites();
            var service=new TerrainTileService(server);
            assertTrue(service.manifestJson("world").contains("\"voxelSize\":32.0"));
            var buf=ByteBuffer.wrap(service.tile("world",-1,-1,0));
            assertEquals(1f,buf.getFloat(40));
            assertEquals(-1f,buf.getFloat(44));
            assertEquals(0f,buf.getFloat(48));
            assertEquals(36,buf.getInt(56));
            for (int i=0;i<6;i++)
                assertEquals(1<<i,ByteBuffer.wrap(service.tile("world",-1,-1,i)).getShort(62));
            var snap=s.queryIndex();
            s.replace(-1,-1,new LodTerrainSnapshot.Section(-1,new byte[4096]));
            Vec3d a=new Vec3d(-5,-.5,-.5), b=new Vec3d(-.1,-.5,-.5);
            assertEquals(4,snap.hitSegment(a,b,.5).hitDistance(),1e-8);
            assertFalse(s.queryIndex().hitSegment(a,b,.5).blocked());
            assertEquals(0,ByteBuffer.wrap(service.tile("world",-1,-1,0)).getInt(56));
        }
    }

    @Test void adjacentTileHidesSharedFaceWithoutLoadingQueryPages() throws Exception {
        try (var server=LodWorldServer.createForTerrainRoot(root)) {
            var engine=server.engine();
            var store=engine.openTerrain("world",null);
            var service=new TerrainTileService(server);
            engine.putTerrainChunkSnapshot(chunk(7,0,0,one(15,0,0,1)));
            assertEquals(36,ByteBuffer.wrap(service.tile("world",0,0,0)).getInt(56));
            engine.putTerrainChunkSnapshot(chunk(8,0,0,one(0,0,0,1)));
            long content=service.contentVersion("world");
            store.compact();
            assertEquals(content,service.contentVersion("world"));
            assertEquals(30,ByteBuffer.wrap(service.tile("world",0,0,0)).getInt(56));
            assertEquals(30,ByteBuffer.wrap(service.tile("world",1,0,0)).getInt(56));
            assertEquals(0,store.diagnostics().bytes());
            assertEquals(0,store.diagnostics().loads());
        }
    }

    @Test void enteringSolidFromInsideSkipsOnlyInitialVoxel() {
        try (var engine=LodWorldEngine.create(root)) {
            var store=engine.openTerrain("world",null);
            byte[] solid=new byte[4096];
            Arrays.fill(solid,(byte)1);
            engine.putTerrainChunkSnapshot(chunk(0,0,0,solid));
            var index=store.queryIndex();
            var a=new Vec3d(2.25,1.5,1.75);
            assertFalse(index.hitSegment(a,new Vec3d(2.50,1.5,1.75),1).blocked());
            assertEquals(.75,index.hitSegment(a,new Vec3d(12,1.5,1.75),1).hitDistance(),1e-9);
            assertEquals(.25,index.hitSegment(a,new Vec3d(.5,1.5,1.75),1).hitDistance(),1e-9);
        }
    }

    @Test void tornLastPayloadFallsBackAndCorruptDataIsNotAir() throws Exception {
        Path f=root.resolve("r.0.0.slor");
        var file=new TerrainRegionFile(f,0,0);
        byte[] first={0,0,0,0,1},second={0,0,0,0,2};
        file.append(List.of(new TerrainRegionFile.Write(10,0,1,1,first)));
        file.append(List.of(new TerrainRegionFile.Write(10,0,1,1,second)));
        try (var rw=new RandomAccessFile(f.toFile(),"rw")) { rw.setLength(rw.length()-1); }
        var recovered=new TerrainRegionFile(f,0,0);
        assertArrayEquals(first,recovered.payload(10));
        recovered.compact();
        try (var rw=new RandomAccessFile(f.toFile(),"rw")) {
            rw.seek(rw.length()-1);
            rw.write(8);
        }
        assertThrows(IOException.class,()->recovered.payload(10));
    }

    @Test void independentUnitDdaAcrossNegativeRegionBoundary() {
        var random=new Random(555);
        TerrainSpatialIndex tree=new TerrainSpatialIndex();
        byte[][] cells=new byte[16][4096];
        for (int i=0;i<16;i++) {
            for (int j=0;j<4096;j++) if (random.nextInt(10)==0) cells[i][j]=(byte)(1+random.nextInt(3));
            int x=-34+(i&3),z=-2+(i>>2);
            var c=TerrainChunkData.from(chunk(x,z,-1,cells[i]));
            tree=new TerrainSpatialIndex(tree,x,z,new TerrainSpatialIndex.Page(c.minY,c.maxY,1,c));
        }
        var index=new HybridTerrainIndex(new TerrainQuerySnapshot(tree,null));
        for (int r=0;r<40000;r++) {
            double[] a={random.nextDouble()*64,random.nextDouble()*16,random.nextDouble()*64};
            double[] b={random.nextDouble()*64,random.nextDouble()*16,random.nextDouble()*64};
            if (r%4==0) { b[1]=a[1]; b[2]=a[2]; }
            if (r%4==1) { b[0]=a[0]; b[1]=a[1]; }
            Vec3d start=new Vec3d(a[0]-544,a[1]-16,a[2]-32);
            Vec3d end=new Vec3d(b[0]-544,b[1]-16,b[2]-32);
            var hit=index.hitSegment(start,end,.5);
            assertTrue(hit.terrainComplete());
            int[] expected=new int[5];
            double distance=reference(a,b,cells,expected);
            assertEquals(distance,hit.hitDistance(),1e-7,"ray "+r);
            if (!Double.isFinite(distance)) continue;
            var normal=index.surfaceNormal(start,end,distance);
            assertEquals(new Vec3d(expected[0],expected[1],expected[2]),normal);
            var direction=new Vec3d(b[0]-a[0],b[1]-a[1],b[2]-a[2]);
            double ratio=distance/Math.sqrt(direction.x()*direction.x()+direction.y()*direction.y()
                    +direction.z()*direction.z());
            var pos=new Vec3d(start.x()+ratio*direction.x(),start.y()+ratio*direction.y(),
                    start.z()+ratio*direction.z());
            String material=switch(expected[3]) {
                case 2 -> SensorMaterialProfile.VEGETATION_ID;
                case 3 -> SensorMaterialProfile.WATER_ID;
                default -> expected[4]==0 ? SensorMaterialProfile.SOIL_ID : SensorMaterialProfile.ROCK_ID;
            };
            assertEquals(material,index.surfaceMaterialId(pos,direction));
        }
    }

    private static double reference(double[] a,double[] b,byte[][] cells,int[] expected) {
        int[] pos=new int[3],step=new int[3];
        double[] t=new double[3],dt=new double[3];
        double length=0;
        for (int i=0;i<3;i++) {
            double d=b[i]-a[i];
            length+=d*d;
            step[i]=d>0 ? 1 : -1;
            pos[i]=(int)a[i];
            dt[i]=1/Math.abs(d);
            t[i]=d==0 ? Double.POSITIVE_INFINITY : (pos[i]+(d>0?1:0)-a[i])/d;
        }
        while (true) {
            int axis=t[0]<t[1]?0:1;
            if (t[2]<t[axis]) axis=2;
            if (t[axis]>1) return Double.POSITIVE_INFINITY;
            pos[axis]+=step[axis];
            int c=pos[0]/16+pos[2]/16*4;
            int offset=(pos[0]%16)+16*(pos[2]%16)+256*pos[1];
            if (cells[c][offset]!=0) {
                expected[axis]=-step[axis];
                expected[3]=cells[c][offset];
                expected[4]=pos[1]==15 ? 0 : cells[c][offset+256];
                return Math.sqrt(length)*t[axis];
            }
            t[axis]+=dt[axis];
        }
    }

    @Test void legacyImportIsExplicitAndNeverReplacesLive() throws Exception {
        Path old=root.resolve("v2");
        try (var store=new LodTerrainFileStore(old)) {
            for (int x=0;x<3;x++) {
                var c=new LodTerrainCell(x,0,0,0,0,LodTerrainCell.Type.SOLID,
                        1,1,1,0,3,1,1);
                store.save(new LodTerrainChunk("old",x,0,4,0,List.of(c)));
            }
        }
        try (var engine=LodWorldEngine.create(root)) {
            var s=engine.openTerrain("world",null);
            engine.putTerrainChunkSnapshot(chunk(1,0,0,one(4,1,1,3)));
            assertEquals(2,s.importLegacy(old,"old").get());
            assertEquals(0,s.importLegacy(old,"old").get());
            assertTrue(s.approximate(0,0));
            assertFalse(s.approximate(1,0));
            assertEquals(3,s.read(1,0).material(4,1,1));
            assertEquals(1,s.read(2,0).material(1,1,1));
            assertEquals(0,s.read(2,0).material(2,1,1));
            assertFalse(s.legacyView(2,0,true).orElseThrow().cells().isEmpty());
        }
    }

    @Test void compatibilityWritesUpdateOnlyOneBrickAndRetainApproximation() throws Exception {
        try (var engine=LodWorldEngine.create(root)) {
            var store=engine.openTerrain("world",null);
            engine.putTerrainChunkSnapshot(chunk(-1,0,-1,one(2,2,2,3)));
            engine.putTerrainCell("world",new LodTerrainCell(-1,0,1,-4,0,LodTerrainCell.Type.SOLID,
                    1,1,1,-16,-13,1));
            assertTrue(store.approximate(-1,0));
            assertEquals(3,store.read(-1,0).material(2,-14,2));
            assertEquals(1,store.read(-1,0).material(4,-14,2));
            assertEquals(0,store.read(-1,0).material(3,-14,2));
            assertEquals(1,engine.world("world").terrainChunkCount());
            assertFalse(engine.world("world").terrainCellsPage(0,0,32,10).cells().isEmpty());
            assertEquals(1,engine.world("world").terrainChunkInfoPage(0,0,32,10).chunks().size());
        }
        try (var engine=LodWorldEngine.create(root)) {
            assertEquals(1,engine.loadCachedTerrainChunks("world"));
            assertTrue(engine.terrainPages("world").approximate(-1,0));
        }
    }

    @Test void registryOverridesOfflineNameFallback() throws Exception {
        Path source=Files.createDirectory(root.resolve("region"));
        writeRegion(source,1,"mod:decorative_fluid_tank");
        var rule=new AnvilTerrainLodBaker.MaterialRule(LodTerrainSnapshot.BlockMaterial.SOLID,Map.of());
        var snap=AnvilTerrainLodBaker.snapshot("world",source,0,0,true,
                Map.of("mod:decorative_fluid_tank",rule)).orElseThrow();
        assertEquals(1,TerrainChunkData.from(snap).material(1,1,1));
    }

    @Test void boundedCacheEvictsAndConcurrentColdLoadsCoalesce() throws Exception {
        String old=System.getProperty("simlib.terrain.cacheMiB");
        System.setProperty("simlib.terrain.cacheMiB","1");
        try (var engine=LodWorldEngine.create(root)) {
            var store=engine.openTerrain("world",null);
            var data=TerrainChunkData.from(chunk(0,0,0,one(4,2,1,1)));
            for (int x=0;x<900;x++) store.put(x,0,data);
            store.flushWrites();
            assertTrue(store.diagnostics().bytes()<=1048576);
            assertEquals(TerrainStore.State.UNLOADED,store.state(0,0));
            CountDownLatch gate=new CountDownLatch(1);
            store.cache.io.submit(() -> {gate.await();return null;});
            try {
                var jobs=new ArrayList<CompletableFuture<Boolean>>();
                for (int i=0;i<32;i++) jobs.add(CompletableFuture.supplyAsync(() -> store.prefetch(0,0)));
                assertEquals(1,jobs.stream().filter(CompletableFuture::join).count());
                assertEquals(TerrainStore.State.LOADING,store.state(0,0));
            } finally { gate.countDown(); }
            store.cache.io.submit(() -> {}).get();
            assertEquals(1,store.diagnostics().loads());
            assertEquals(1,store.coverage(0,0,0,0,false).ready());
            assertTrue(store.queryIndex().hitSegment(new Vec3d(.5,2.5,1.5),new Vec3d(9,2.5,1.5),.5).blocked());
        } finally {
            if (old==null) System.clearProperty("simlib.terrain.cacheMiB");
            else System.setProperty("simlib.terrain.cacheMiB",old);
        }
    }

    @Test void fullMcaBakesToDiskAndRestartSkipsUnchangedChunks() throws Exception {
        Path source=Files.createDirectory(root.resolve("region"));
        writeRegion(source,1,"minecraft:grass_block");
        for (int pass=0;pass<3;pass++) {
            if (pass==2) writeRegion(source,2,"minecraft:water");
            try (var engine=LodWorldEngine.create(root)) {
                var store=engine.openTerrain("world",source);
                store.directoryReady().get();
                for (int i=0;i<200 && store.diagnostics().scanned()<1024;i++) Thread.sleep(10);
                store.cache.io.submit(() -> {}).get();
                assertEquals(1024,store.diagnostics().scanned());
                assertEquals(pass==1 ? 0:1,store.diagnostics().baked());
                assertEquals(TerrainStore.State.UNLOADED,store.state(0,0));
                assertEquals(pass==2 ? 3:1,store.read(0,0).material(4,5,6));
                assertEquals(TerrainStore.State.UNKNOWN,store.state(1,0));
            }
        }
    }

    private static void writeRegion(Path source,int stamp,String name) throws IOException {
        var payload=new ByteArrayOutputStream();
        try (var out=new DataOutputStream(payload)) {
            out.writeByte(10); out.writeUTF("");
            out.writeByte(8); out.writeUTF("Status"); out.writeUTF("minecraft:full");
            out.writeByte(9); out.writeUTF("sections"); out.writeByte(10); out.writeInt(1);
            out.writeByte(1); out.writeUTF("Y"); out.writeByte(0);
            out.writeByte(10); out.writeUTF("block_states");
            out.writeByte(9); out.writeUTF("palette"); out.writeByte(10); out.writeInt(1);
            out.writeByte(8); out.writeUTF("Name"); out.writeUTF(name);
            out.writeInt(0);
        }
        var mca=ByteBuffer.allocate(12288);
        mca.putInt(0x201).putInt(4096,stamp);
        mca.position(8192).putInt(payload.size()+1).put((byte)3).put(payload.toByteArray());
        Files.write(source.resolve("r.0.0.mca"),mca.array());
    }

    @Test void sessionBarrierAndSharedBudget() throws Exception {
        try (var server=LodWorldServer.createForTerrainRoot(root.resolve("old"))) {
            server.putTerrainChunkSnapshot(chunk(0,0,0,one(0,0,0,1)));
            var previous=server.engine();
            server.beginSession(root.resolve("fresh"));
            assertThrows(IllegalStateException.class,() -> previous.openTerrain("world",null));
            assertTrue(server.engine().worldIds().isEmpty());
            var a=server.engine().openTerrain("world",null);
            var b=server.engine().openTerrain("other",null);
            assertSame(a.cache,b.cache);
            a.cache.io.submit(()->{}).get();
            assertEquals(TerrainStore.State.UNKNOWN,a.state(0,0));
            server.endSession();
            assertFalse(server.putTerrainChunkSnapshot(chunk(0,0,0,one(0,0,0,1))));
            assertTrue(Files.exists(root.resolve("old/world/v3/r.0.0.slor")));
        }
    }
}
