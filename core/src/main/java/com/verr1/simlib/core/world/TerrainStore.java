package com.verr1.simlib.core.world;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static com.verr1.simlib.core.world.TerrainSpatialIndex.*;
import static com.verr1.simlib.core.world.TerrainRegionFile.*;

/** Per-dimension terrain session. All I/O is serialized on the save's existing worker.
 * The shared page cache is the publication lock. No disk operation holds this lock. */
public final class TerrainStore {
    public enum State { UNKNOWN, EMPTY, UNLOADED, LOADING, RESIDENT, DIRTY, ERROR }
    public record Diagnostics(long budget,long bytes,long diskBytes,long hits,long misses,
                              long loads,long loadNanos,int queued,int dirty,int errors,
                              long scanned,long total,long baked) {}
    private final String world;
    private final Path path;
    final TerrainPageCache cache;
    private final Runnable changed;
    private final Map<Long,TerrainRegionFile> regions = new ConcurrentHashMap<>();
    private final Set<Long> loading = ConcurrentHashMap.newKeySet(), errors = ConcurrentHashMap.newKeySet();
    private final Set<Long> live = ConcurrentHashMap.newKeySet();
    private record Pending(TerrainChunkData data,boolean approximate) {}
    private final Map<Long,Pending> pending = new LinkedHashMap<>();
    private final LongAdder hits = new LongAdder(), misses = new LongAdder();
    private volatile long loads, loadNanos, scanned, total, baked;
    private volatile TerrainSpatialIndex index = new TerrainSpatialIndex();
    private volatile boolean closed;
    private volatile int residentPages, residentBricks;
    int residentBricks() { return residentBricks; }
    private boolean ingesting;
    private volatile CompletableFuture<Void> rescan;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();

    /** Completes after the stored directory is published. Does not wait for MCA ingestion. */
    public CompletableFuture<Void> directoryReady() { return ready.copy(); }

    void startBaker(Path source) { startBaker(source,Map.of()); }

    public synchronized void startBaker(Path source,Map<String,AnvilTerrainLodBaker.MaterialRule> registry) {
        if (source!=null && !ingesting && !closed) {
            ingesting=true;
            var snapshot=Map.copyOf(registry);
            ready.thenRunAsync(() -> new TerrainBaker(source,snapshot).scan(),cache.io);
        }
    }

    private boolean flushing;
    private long revision;
    volatile long contentVersion;
    private volatile int centerX,centerZ;
    private volatile Throwable failure;

    TerrainStore(String world,LodTerrainFileStore store,Runnable changed) {
        this.world = world;
        this.changed = changed;
        cache = store.pages;
        path = store.root().resolve(world.replaceAll("[^A-Za-z0-9_-]","_")).resolve("v3");
    }

    static int slotOf(int x,int z) { return (z&31)*32+(x&31); }
    private static int x(long k) { return (int)(k>>32); }
    private static int z(long k) { return (int)k; }

    // Only the I/O worker opens directories. Viewer reads already opened files.
    private TerrainRegionFile region(int rx,int rz) throws IOException {
        long key = key(rx,rz);
        TerrainRegionFile region = regions.get(key);
        if (region != null) return region;
        region = new TerrainRegionFile(path.resolve("r."+rx+"."+rz+".slor"),rx,rz);
        regions.put(key,region);
        return region;
    }

    void start(Path source) {
        startBaker(source);
        cache.io.execute(() -> {
            try {
                if (Files.isDirectory(path)) try (var files = Files.newDirectoryStream(path,"r.*.*.slor")) {
                    for (Path f : files) {
                        if (closed) return;
                        String[] parts = f.getFileName().toString().split("[.]");
                        if (parts.length != 4) continue;
                        try {
                            TerrainRegionFile region = region(Integer.parseInt(parts[1]),Integer.parseInt(parts[2]));
                            for (int i = 0; i < 1024; i++) {
                                var e = region.entry(i);
                                if (e != null) install(region,i,e);
                            }
                        } catch (IOException | NumberFormatException ex) { report(ex); }
                    }
                }
                ready.complete(null);
            } catch (IOException | RuntimeException ex) { ready.completeExceptionally(ex); report(ex); }
        });
    }

    private void install(TerrainRegionFile f,int i,Entry e) {
        int x = f.rx*32+(i&31), z = f.rz*32+(i>>5);
        synchronized (cache) {
            if (live.contains(key(x,z)) || closed) return;
            if (resident(x,z)) cache.forget(this,x,z);
            publish(x,z,new Page(e.minY(),e.maxY(),++revision,null,e.source()==TerrainLegacy.IMPORTED),true);
        }
    }

    private void publish(int x,int z,Page page,boolean content) {
        var old=index.page(x,z);
        if (old!=null && old.data()!=null) {
            residentPages--;
            residentBricks-=old.data().bricks;
        }
        if (page.data()!=null) {
            residentPages++;
            residentBricks+=page.data().bricks;
        }
        index = new TerrainSpatialIndex(index,x,z,page);
        if (content) contentVersion++;
        changed.run();
    }

    TerrainQuerySnapshot capture() { return new TerrainQuerySnapshot(index,this); }
    public boolean approximate(int x,int z) {
        var p=index.page(x,z);
        return p!=null && p.approximate();
    }

    public boolean recorded(int x,int z) { return index.page(x,z)!=null; }

    /** Only an explicit caller can claim an old shared cache. Never replace a recorded page. */
    public CompletableFuture<Integer> importLegacy(Path oldRoot,String oldWorld) {
        return CompletableFuture.supplyAsync(() -> {
            int count=0;
            try (var old=new LodTerrainFileStore(oldRoot)) {
                var infos=old.listChunkInfos(oldWorld);
                for (int from=0;from<infos.size() && !closed;from+=64) {
                    var batch=infos.subList(from,Math.min(from+64,infos.size()));
                    Map<TerrainRegionFile,List<Write>> writes=new LinkedHashMap<>();
                    for (var chunk:old.loadChunksSparse(oldWorld,batch)) {
                        int x=chunk.chunkX(),z=chunk.chunkZ();
                        if (recorded(x,z)) continue;
                        var d=TerrainLegacy.expand(chunk);
                        writes.computeIfAbsent(region(x>>5,z>>5),k -> new ArrayList<>())
                                .add(new Write(slotOf(x,z),TerrainLegacy.IMPORTED,d.minY,d.maxY,TerrainCodec.encode(d,1)));
                    }
                    for (var entry:writes.entrySet()) {
                        var file=entry.getKey();
                        file.append(entry.getValue());
                        for (var item:entry.getValue()) {
                            install(file,item.index(),file.entry(item.index()));
                            count++;
                        }
                    }
                }
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
            return count;
        },cache.io);
    }

    Optional<LodTerrainChunk> legacyView(int x,int z,boolean stored) {
        Page p=index.page(x,z);
        if (p==null || (!stored && p.data()==null)) return Optional.empty();
        try { return Optional.of(TerrainLegacy.reduce(world,x,z,p.data()!=null ? p.data() : readDisk(x,z))); }
        catch (IOException ex) { errors.add(key(x,z)); return Optional.empty(); }
    }

    public State state(int x,int z) {
        long k = key(x,z);
        if (errors.contains(k)) return State.ERROR;
        Page p = index.page(x,z);
        if (p == null) return State.UNKNOWN;
        if (p.data() != null) {
            synchronized (cache) { if (pending.containsKey(k)) return State.DIRTY; }
            return p.min()>p.max() ? State.EMPTY : State.RESIDENT;
        }
        if (p.min()>p.max()) return State.EMPTY;
        return loading.contains(k) ? State.LOADING : State.UNLOADED;
    }

    boolean resident(int x,int z) {
        Page p = index.page(x,z);
        return p != null && p.data()!=null;
    }
    boolean live(int x,int z) { return resident(x,z) && live.contains(key(x,z)) && !approximate(x,z); }

    public boolean prefetch(int x,int z) {
        Page p = index.page(x,z);
        if (closed || p == null || p.min()>p.max()) return false;
        if (p.data()!=null) { cache.protect(this,x,z); return false; }
        misses.increment();
        long k = key(x,z);
        if (errors.contains(k) || loading.contains(k) || !cache.requests.tryAcquire()) return false;
        if (!loading.add(k)) { cache.requests.release(); return false; }
        try {
            cache.io.execute(() -> {
                try {
                    if (closed || index.page(x,z)!=p) return;
                    long start = System.nanoTime();
                    TerrainChunkData data = readDisk(x,z);
                    loadNanos += System.nanoTime()-start;
                    loads++;
                    synchronized (cache) {
                        if (closed || index.page(x,z)!=p) return;
                        publish(x,z,new Page(p.min(),p.max(),p.version(),data,p.approximate()),false);
                        cache.admit(this,x,z,data);
                    }
                } catch (IOException | RuntimeException ex) {
                    errors.add(k);
                    report(ex);
                } finally { loading.remove(k); cache.requests.release(); }
            });
            return true;
        } catch (RejectedExecutionException ex) {
            loading.remove(k); cache.requests.release(); return false;
        }
    }

    void touch(int x,int z) { hits.increment(); cache.touch(this,x,z); }

    public record Coverage(int requested,int ready,int approximate,int unknown,int failed) {}
    /** Nonblocking coverage for an inclusive chunk rectangle, optionally queueing absent data. */
    public Coverage coverage(int x0,int z0,int x1,int z1,boolean prefetch) {
        long width=1L+x1-x0,height=1L+z1-z0;
        if (width<1 || height<1 || width>65536 || height>65536 || width*height>65536)
            throw new IllegalArgumentException("coverage requires 1..65536 chunks");
        int complete=0,unknown=0,approximate=0,failed=0;
        TerrainSpatialIndex tree=index;
        for (int i=0;i<width;i++) for (int j=0;j<height;j++) {
            int x=x0+i,z=z0+j;
            var p=tree.page(x,z);
            if (errors.contains(key(x,z))) failed++;
            else if (p==null) unknown++;
            else {
                if (p.approximate()) approximate++;
                if (p.min()>p.max() || p.data()!=null) complete++;
                if (prefetch) prefetch(x,z);
            }
        }
        return new Coverage((int)(width*height),complete,approximate,unknown,failed);
    }

    public void nearby(int cx,int cz) {
        centerX=cx; centerZ=cz;
        for (int r=0;r<=4;r++) for (int dx=-r;dx<=r;dx++) for (int dz=-r;dz<=r;dz++)
            if (Math.max(Math.abs(dx),Math.abs(dz))==r) prefetch(cx+dx,cz+dz);
    }

    private TerrainChunkData readDisk(int x,int z) throws IOException {
        TerrainRegionFile region = regions.get(key(x>>5,z>>5));
        if (region == null) throw new IOException("Missing terrain region");
        return TerrainCodec.decode(region.payload(slotOf(x,z)));
    }

    /** Viewer/maintenance only. Never promotes a page into the hot query cache. */
    public TerrainChunkData read(int x,int z) throws IOException {
        Page p = index.page(x,z);
        return p == null ? null : p.data()==null ? readDisk(x,z) : p.data();
    }

    /** Read compressed tile sources by region. Decode outside the file lock in mesh iteration order. */
    java.util.function.IntFunction<TerrainChunkData> tileSources(List<LodTerrainSnapshot.ChunkInfo> sources)
            throws IOException {
        TerrainSpatialIndex view = index;
        byte[][] payloads = new byte[sources.size()][];
        Map<TerrainRegionFile, Map<Integer, Integer>> groups = new HashMap<>();
        for (int i = 0; i < sources.size(); i++) {
            var info = sources.get(i);
            int x = info.chunkX(), z = info.chunkZ();
            Page p = view.page(x, z);
            if (p == null || p.data() != null) continue;
            var region = regions.get(key(x >> 5, z >> 5));
            if (region == null) throw new IOException("Missing terrain region");
            groups.computeIfAbsent(region, ignored -> new LinkedHashMap<>()).put(slotOf(x, z), i);
        }
        for (var group : groups.entrySet()) group.getKey().readTilePayloads(group.getValue(), payloads);
        return i -> {
            if (payloads[i] != null) return TerrainCodec.decode(payloads[i]);
            var info = sources.get(i);
            Page p = view.page(info.chunkX(), info.chunkZ());
            return p == null ? null : p.data();
        };
    }

    void replace(int x,int z,LodTerrainSnapshot.Section section) {
        try {
            TerrainChunkData data = read(x,z);
            if (data == null) throw new IOException("No base for section edit");
            put(x,z,data.replace(section));
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    void put(int x,int z,TerrainChunkData data) { put(x,z,data,false); }

    void putLegacy(LodTerrainChunk chunk) {
        directoryReady().join();
        put(chunk.chunkX(),chunk.chunkZ(),TerrainLegacy.expand(chunk),true);
    }

    void putLegacy(LodTerrainCell cell) {
        directoryReady().join();
        int x=cell.chunkX(), z=cell.chunkZ();
        try {
            var base=read(x,z);
            var single=new LodTerrainChunk(world,x,z,4,0,List.of(cell));
            var patch=TerrainLegacy.expand(single);
            if (base==null) { put(x,z,patch,true); return; }
            // Replace only this 4 m cube. Do not quantize the rest of the chunk.
            int sy=cell.cellY()>>2, low=Math.min(base.base,sy);
            int high=Math.max(base.base+base.sections.length,sy+1);
            if (high-low>1024 || high<=low) throw new IllegalArgumentException("height");
            var sections=new TerrainSection[high-low];
            Arrays.fill(sections,TerrainSection.constant(0));
            System.arraycopy(base.sections,0,sections,base.base-low,base.sections.length);
            byte[] data=new byte[4096];
            int brick=TerrainSection.brick(cell.localCellX()*4,cell.cellY()*4,cell.localCellZ()*4);
            for (int i=0;i<4096;i++) {
                var s=TerrainSection.brick(i,i>>8,i>>4)==brick ? patch.sections[0] : sections[sy-low];
                data[i]=(byte)s.material(i,i>>8,i>>4);
            }
            sections[sy-low]=TerrainSection.of(data);
            put(x,z,new TerrainChunkData(low,sections),true);
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private void put(int x,int z,TerrainChunkData data,boolean approximate) {
        long k = key(x,z);
        synchronized (cache) {
            while (!closed && !pending.containsKey(k) && (pending.size()>=256 ||
                    (cache.bytes >= cache.budget && !pending.isEmpty()))) {
                if (failure != null && !flushing) throw new IllegalStateException("Terrain write failed",failure);
                try { cache.wait(); } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt(); throw new IllegalStateException(ex);
                }
            }
            if (closed) throw new IllegalStateException("Closed terrain session");
            live.add(k);
            errors.remove(k);
            pending.put(k,new Pending(data,approximate));
            publish(x,z,new Page(data.minY,data.maxY,++revision,data,approximate),true);
            cache.admit(this,x,z,data);
            if (!flushing) { flushing=true; cache.io.execute(this::flush); }
        }
    }

    private void flush() {
        Map<Long,Pending> batch;
        synchronized (cache) { batch = new LinkedHashMap<>(pending); }
        try {
            Map<TerrainRegionFile,List<Write>> groups = new LinkedHashMap<>();
            for (var item : batch.entrySet()) {
                int x=x(item.getKey()), z=z(item.getKey());
                var data = item.getValue().data();
                groups.computeIfAbsent(region(x>>5,z>>5), ignored -> new ArrayList<>())
                        .add(new Write(slotOf(x,z),item.getValue().approximate() ? TerrainLegacy.IMPORTED : 0,data.minY,data.maxY,TerrainCodec.encode(data,1)));
            }
            for (var group : groups.entrySet()) group.getKey().append(group.getValue());
            synchronized (cache) {
                batch.forEach((k,d) -> {
                    pending.remove(k,d);
                    errors.remove(k);
                });
                failure=null;
                flushing = !pending.isEmpty();
                if (flushing) cache.io.execute(this::flush);
                cache.trim();
                cache.notifyAll();
            }
        } catch (IOException | RuntimeException | LinkageError ex) {
            synchronized (cache) {
                failure=ex;
                errors.addAll(batch.keySet());
                flushing=false;
                cache.notifyAll();
            }
            report(ex);
        }
    }

    public HybridTerrainIndex queryIndex() { return new HybridTerrainIndex(capture()); }

    /** Maintenance barrier, never used by geometry queries. */
    public void flushWrites() { awaitWrites(); }

    void awaitWrites() {
        synchronized (cache) {
            while (flushing) {
                try { cache.wait(); } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
            if (!pending.isEmpty()) throw new IllegalStateException("Unsaved terrain",failure);
        }
    }

    boolean evict(int x,int z) {
        if (pending.containsKey(key(x,z))) return false;
        Page p = index.page(x,z);
        if (p != null && p.data()!=null) publish(x,z,new Page(p.min(),p.max(),p.version(),null,p.approximate()),false);
        return true;
    }

    int compact() {
        awaitWrites();
        synchronized (cache) { return cache.compact(this); }
    }

    public Diagnostics diagnostics() {
        long bytes = 0;
        for (var f : regions.values()) bytes += f.size();
        synchronized (cache) {
            return new Diagnostics(cache.budget,cache.bytes,bytes,hits.sum(),misses.sum(),loads,loadNanos,
                    loading.size(),pending.size(),errors.size(),scanned,total,baked);
        }
    }

    void close() {
        synchronized (cache) { closed=true; cache.notifyAll(); }
        ready.cancel(false);
        if (rescan!=null) rescan.cancel(false);
        compact();
    }

    // Work in small batches, yielding the single I/O lane to missing pages and live writes.
    private final class TerrainBaker {
        private final Path source;
        private final Deque<Path> todo = new ArrayDeque<>();
        private int cursor;
        private java.nio.ByteBuffer header;
        private TerrainRegionFile target;
        private long stamp;
        private boolean retry;

        private final Map<String,AnvilTerrainLodBaker.MaterialRule> registry;
        TerrainBaker(Path source,Map<String,AnvilTerrainLodBaker.MaterialRule> registry) {
            this.source=source;
            this.registry=registry;
        }

        private int coord(Path file,int axis) {
            return Integer.parseInt(file.getFileName().toString().split("[.]")[axis]);
        }

        private double distance(Path file,int centerX,int centerZ) {
            return Math.hypot(coord(file,1)*32.0+16-centerX,coord(file,2)*32.0+16-centerZ);
        }

        void scan() {
            if (closed) return;
            if (!Files.isDirectory(source)) { next(); return; }
            int cx=centerX, cz=centerZ;
            try (var files=Files.list(source)) {
                files.filter(p -> p.getFileName().toString().matches("r[.]-?[0-9]+[.]-?[0-9]+[.]mca"))
                        .sorted(Comparator.comparingDouble(p -> distance(p,cx,cz))).forEach(todo::add);
                total=todo.size()*1024L;
                scanned=0;
                next();
            } catch (IOException | RuntimeException e) { report(e); retry=true; next(); }
        }

        private void next() {
            if (closed) return;
            if (todo.isEmpty()) {
                long delay = retry ? 30 : 180;
                retry=false;
                rescan=CompletableFuture.runAsync(() -> {
                    if (!closed) cache.io.execute(this::scan);
                },CompletableFuture.delayedExecutor(delay,TimeUnit.SECONDS));
                return;
            }
            cache.io.execute(this::batch);
        }

        private void batch() {
            if (closed) return;
            Path file=todo.peek();
            try {
                if (cursor==0) {
                    stamp=Files.getLastModifiedTime(file).toMillis();
                    byte[] bytes;
                    try (var in=Files.newInputStream(file)) { bytes=in.readNBytes(8192); }
                    if (bytes.length!=8192) throw new EOFException(file.toString());
                    header=java.nio.ByteBuffer.wrap(bytes);
                    target=region(coord(file,1),coord(file,2));
                }
                List<Write> writes=new ArrayList<>();
                int work=0;
                while (cursor<1024 && work<16 && !closed) {
                    int i=cursor++;
                    scanned++;
                    int location=header.getInt(i*4);
                    if (location==0) continue;
                    int x=target.rx*32+(i&31),z=target.rz*32+(i>>5);
                    long k=key(x,z);
                    if (live.contains(k)) continue;
                    long sourceVersion=key(header.getInt(4096+i*4),location);
                    Entry old=target.entry(i);
                    if (old!=null && old.source()==sourceVersion && !errors.contains(k)) continue;
                    work++;
                    var snapshot=AnvilTerrainLodBaker.snapshot(world,source,x,z,true,registry);
                    if (snapshot.isEmpty()) { retry=true; continue; }
                    TerrainChunkData data=TerrainChunkData.from(snapshot.get());
                    writes.add(new Write(i,sourceVersion,data.minY,data.maxY,
                            TerrainCodec.encode(data,Boolean.getBoolean("simlib.terrain.highCompression")?6:1)));
                }
                if (closed) return;
                if (Files.getLastModifiedTime(file).toMillis()!=stamp) {
                    retry=true;
                    cursor=1024;
                } else if (!writes.isEmpty()) {
                    writes.removeIf(w -> live.contains(key(target.rx*32+(w.index()&31),target.rz*32+(w.index()>>5))));
                    target.append(writes);
                    for (var write:writes) {
                        errors.remove(key(target.rx*32+(write.index()&31),target.rz*32+(write.index()>>5)));
                        install(target,write.index(),target.entry(write.index()));
                        baked++;
                    }
                }
            } catch (IOException | RuntimeException ex) {
                report(ex);
                cursor=1024;
                retry=true;
            }
            if (cursor==1024) { todo.remove(); cursor=0; }
            next();
        }
    }

    private static void report(Throwable ex) {
        System.getLogger("simlib.terrain").log(System.Logger.Level.WARNING,"Terrain I/O",ex);
    }

    int count(int radius,boolean residentOnly) {
        if (radius==Integer.MAX_VALUE && residentOnly) return residentPages;
        int[] count={0};
        index.visit((x,z,p) -> {
            if ((!residentOnly || p.data()!=null) && Math.abs((long)x)<=radius && Math.abs((long)z)<=radius)
                count[0]++;
        });
        return count[0];
    }

    LodTerrainSnapshot.ChunkInfoPage infos(double x,double z,double radius,int limit,boolean residentOnly) {
        Comparator<LodTerrainSnapshot.ChunkInfo> nearest=Comparator
                .comparingDouble((LodTerrainSnapshot.ChunkInfo i) ->
                        LodWorldEngine.terrainChunkInfoDistanceSq(i,x,z))
                .thenComparingInt(LodTerrainSnapshot.ChunkInfo::chunkX)
                .thenComparingInt(LodTerrainSnapshot.ChunkInfo::chunkZ);
        var selected=new PriorityQueue<>(nearest.reversed());
        boolean[] truncated={false};
        index.visit((cx,cz,p) -> {
            if (p.min()>p.max() || (residentOnly && p.data()==null)) return;
            double dx=Math.max(0,Math.abs(cx*16.0+8-x)-8), dz=Math.max(0,Math.abs(cz*16.0+8-z)-8);
            if (dx*dx+dz*dz>radius*radius) return;
            var info=new LodTerrainSnapshot.ChunkInfo(cx,cz,p.version(),p.version(),1);
            if (selected.size()==limit) {
                truncated[0]=true;
                if (nearest.compare(info,selected.peek())>=0) return;
                selected.remove();
            }
            selected.add(info);
        });
        var result=new ArrayList<>(selected);
        result.sort(nearest);
        return new LodTerrainSnapshot.ChunkInfoPage(result,truncated[0]);
    }
}
