package com.verr1.simlib.core.world;

import java.io.IOException;
import java.nio.file.*;
import java.lang.management.ManagementFactory;
import java.util.*;
import com.verr1.simlib.core.math.Vec3d;

/** Repeat a deterministic corpus of real full chunks under distinct addresses.
 * Each directory entry has its own payload. This measures capacity, not terrain diversity. */
public final class TerrainStorageBenchmark {
    private TerrainStorageBenchmark() {}
    private static long collections() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(g -> g.getCollectionCount()).sum();
    }

    public static void main(String[] args) throws Exception {
        if (args.length==1 && args[0].equals("--verify-codec")) {
            byte[] data=new byte[4096];
            data[1]=3;
            verifyCodec(data);
            return;
        }
        Path source=Path.of(args[0]);
        int count=Integer.parseInt(args[1]);
        List<TerrainChunkData> corpus=new ArrayList<>();
        var candidates = new ArrayList<>(AnvilTerrainLodBaker.listRegionChunks(source));
        Collections.shuffle(candidates,new Random(2026));
        long raw=0;
        for (var pos:candidates) {
            if (corpus.size()==2976) break;
            var s=AnvilTerrainLodBaker.snapshot("test",source,pos.chunkX(),pos.chunkZ(),true);
            if (s.isEmpty()) continue;
            var data=TerrainChunkData.from(s.get());
            var encoded=TerrainCodec.encode(data,1);
            verify(data,TerrainCodec.decode(encoded));
            raw+=encoded.length;
            corpus.add(data);
        }
        if (corpus.isEmpty()) throw new IOException("no full chunks in "+source);
        System.out.printf(Locale.ROOT,"corpus=%d payloadBytesPerChunk=%.2f%n",corpus.size(),raw/(double)corpus.size());
        boolean replay=args.length>2 && !args[2].isBlank();
        Path root=replay ? Path.of(args[2]) : Files.createTempDirectory(Files.createDirectories(Path.of("build")),"terrain-bench-");
        System.out.println("root="+root);
        long started=System.nanoTime(), gc=collections();
        int side=(int)Math.ceil(Math.sqrt(count));
        long disk=0;
        Path dir=root.resolve("test/v3");
        if (replay) {
            try (var files=Files.newDirectoryStream(dir,"*.slor")) {
                for (var p:files) disk+=Files.size(p);
            }
        } else for (int rz=0;rz*32<side;rz++) for (int rx=0;rx*32<side;rx++) {
            var file=new TerrainRegionFile(dir.resolve("r."+rx+"."+rz+".slor"),rx,rz);
            List<TerrainRegionFile.Write> batch=new ArrayList<>();
            for (int i=0;i<1024;i++) {
                int x=rx*32+(i&31),z=rz*32+(i>>5);
                int n=z*side+x;
                if (x>=side || n>=count) continue;
                var d=corpus.get(n%corpus.size());
                batch.add(new TerrainRegionFile.Write(i,0,d.minY,d.maxY,TerrainCodec.encode(d,1)));
            }
            if (!batch.isEmpty()) file.append(batch);
            disk+=file.size();
            if (rx==0 && rz%4==0) System.out.println("region row "+rz+" bytes="+disk);
        }
        if (replay) System.out.println("reopen count="+count+" diskBytes="+disk);
        else System.out.printf(Locale.ROOT,"count=%d diskBytes=%d writeSec=%.2f%n",count,disk,(System.nanoTime()-started)/1e9);
        try (var engine=LodWorldEngine.create(root)) {
            var store=engine.openTerrain("test",null);
            store.cache.io.submit(() -> {}).get();
            if (store.diagnostics().diskBytes()!=disk) throw new AssertionError("reopen");
            reportMemory("directory");
            var rng=new Random(2026);
            int samples=Math.min(count,60000);
            long now=System.nanoTime();
            for (int i=0;i<samples;i++) {
                int n=rng.nextInt(count);
                int x=n%side,z=n/side;
                if (i<256) verify(corpus.get(n%corpus.size()),store.read(x,z));
                store.prefetch(x,z);
                if (i%512==511) store.cache.io.submit(() -> {}).get();
            }
            store.cache.io.submit(() -> {}).get();
            var stats=store.diagnostics();
            if (stats.bytes()>stats.budget() || stats.errors()>0) throw new AssertionError(stats);
            System.out.printf(Locale.ROOT,"randomReadSec=%.3f stats=%s%n",(System.nanoTime()-now)/1e9,stats);
            reportMemory("random");
            var snapshot=store.queryIndex();
            int gaps=0;
            long[] times=new long[10000];
            for (int i=0;i<times.length;i++) {
                int x=rng.nextInt(side)*16,z=rng.nextInt(side)*16;
                var a=new Vec3d(x+.5,120,z+.5);
                var b=new Vec3d(x+512.5,40,z+.5);
                long capture=System.nanoTime();
                var hit=snapshot.hitSegment(a,b,.5);
                times[i]=System.nanoTime()-capture;
                if (!hit.terrainComplete()) gaps++;
            }
            Arrays.sort(times);
            System.out.printf("coldQueries=10000 incomplete=%d p99Ns=%d gc=%d%n",gaps,times[9900],collections()-gc);
            store.cache.io.submit(() -> {}).get();
            if (count>=4096) {
                // Keep a complete square resident. Measure the same 512 m paths above
                // and below ground, rejecting any trial with a gap or a read.
                for (int z=0;z<64;z++) {
                    for (int x=0;x<64;x++) store.prefetch(x,z);
                    if ((z&7)==7) store.cache.io.submit(() -> {}).get();
                }
                if (store.coverage(0,0,63,63,false).ready()!=4096) throw new AssertionError("hot coverage "+store.coverage(0,0,63,63,false));
                measureHot(store,120,40,"surface");
                measureHot(store,-24,-40,"underground");
                measureHot(store,310,295,"sky");
                reportMemory("final");
                var city=engine.openTerrain("city",null);
                city.directoryReady().join();
                byte[] floor=new byte[4096];
                for (int y=0;y<16;y++) for (int z=2;z<14;z++) for (int x=2;x<14;x++) {
                    boolean wall=x==2 || x==13 || z==2 || z==13;
                    if (y%4==0 || wall && (y%4==3 || (x+z)%3==0))
                        floor[LodTerrainSnapshot.blockIndex(x,y,z)]=1;
                }
                TerrainSection[] tower=new TerrainSection[8];
                Arrays.fill(tower,TerrainSection.of(floor));
                var building=new TerrainChunkData(0,tower);
                for (int z=0;z<64;z++) for (int x=0;x<64;x++) city.put(x,z,building);
                city.flushWrites();
                measureHot(city,85,85,"buildings");
                measureHot(city,85,85,"diagonal");
            }
        }
    }

    private static void measureHot(TerrainStore store,int startY,int endY,String label) {
        var rng=new Random(2026);
        var index=store.queryIndex();
        long[] times=new long[40000];
        Vec3d[] a=new Vec3d[times.length], b=new Vec3d[times.length];
        for (int i=0;i<times.length;i++) {
            int x=rng.nextInt(511), z=rng.nextInt(1023);
            a[i]=new Vec3d(x+.5,startY+.5,z+.5);
            b[i]=new Vec3d(x+512.5,endY+.5,(label.equals("diagonal")?rng.nextInt(1023):z)+.5);
        }
        long loads=store.diagnostics().loads();
        int hits=0;
        for (int pass=0;pass<5;pass++) {
            hits=0;
            for (int i=0;i<times.length;i++) {
                long start=System.nanoTime();
                var hit=index.hitSegment(a[i],b[i],.5);
                times[i]=System.nanoTime()-start;
                if (!hit.terrainComplete()) throw new AssertionError("gap");
                if (hit.blocked()) hits++;
            }
        }
        if (store.diagnostics().loads()!=loads) throw new AssertionError("hot reads");
        Arrays.sort(times);
        System.out.printf(Locale.ROOT,"hot %s hits=%d avgNs=%.1f p95=%d p99=%d incomplete=0 loads=0%n",
                label,hits,Arrays.stream(times).average().orElseThrow(),times[38000],times[39600]);
    }

    private static void verifyCodec(byte[] data) {
        var chunk=new TerrainChunkData(0,new TerrainSection[]{TerrainSection.of(data)});
        verify(chunk,TerrainCodec.decode(TerrainCodec.encode(chunk,1)));
        System.out.println("SLOR3 native codec OK "+TerrainCodec.class.getProtectionDomain().getCodeSource());
    }

    private static void reportMemory(String stage) {
        long peak=ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(p -> p.getType()==java.lang.management.MemoryType.HEAP)
                .mapToLong(p -> p.getPeakUsage().getUsed()).sum();
        System.out.println(stage+" heapUsed="+ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed()
                +" sumPoolPeaks="+peak);
    }

    private static void verify(TerrainChunkData a,TerrainChunkData b) {
        if (a.base!=b.base || a.sections.length!=b.sections.length) throw new AssertionError("height");
        for (int i=0;i<a.sections.length;i++) {
            var s=a.sections[i];
            var t=b.sections[i];
            if (s==t) continue;
            for (int j=0;j<192;j++) if (s.planeWord(j)!=t.planeWord(j)) throw new AssertionError("plane");
        }
    }
}
