package com.verr1.simlib.core.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32C;
import static java.nio.file.StandardOpenOption.*;

/**
 * Two independently checksummed directory slots per chunk. Force the payload batch
 * before switching slots. A torn slot cannot hide the preceding committed payload.
 * Each file has a single owner, including during atomic compaction.
 */
final class TerrainRegionFile {
    private static final int HEADER = 16, SLOT = 40, START = HEADER + 2048*SLOT;
    private static final long MAGIC = 0x534c4f5200030020L;
    record Entry(long version, long source, int offset, int length, int minY, int maxY, int crc) {}
    record Write(int index, long source, int minY, int maxY, byte[] payload) {}
    private final Path path;
    final int rx, rz;
    private final Entry[] entries = new Entry[1024];
    private long size, live;

    TerrainRegionFile(Path path, int rx, int rz) throws IOException {
        this.path = path;
        this.rx = rx;
        this.rz = rz;
        if (!Files.exists(path)) return;
        try (FileChannel file = FileChannel.open(path, READ)) {
            size = file.size();
            ByteBuffer dir = read(file,0,START);
            if (dir.getLong() != MAGIC || dir.getInt() != rx || dir.getInt() != rz)
                throw new IOException("Invalid SLOR3 header " + path);
            for (int i = 0; i < 1024; i++) {
                for (int copy = 0; copy < 2; copy++) {
                    int start = dir.position();
                    Entry e = new Entry(dir.getLong(),dir.getLong(),dir.getInt(),dir.getInt(),
                            dir.getInt(),dir.getInt(),dir.getInt());
                    int check = dir.getInt();
                    if (e.version <= 0 || crc(dir.array(),start,SLOT-4) != check ||
                            e.offset < START || e.length < 4 || e.length > 2_000_000 ||
                            (long)e.offset + e.length > size) continue;
                    if (entries[i] == null || entries[i].version < e.version) entries[i] = e;
                }
                if (entries[i] != null) live += entries[i].length;
            }
        }
    }

    synchronized Entry entry(int index) { return entries[index]; }
    synchronized long size() { return size; }

    private static int crc(byte[] bytes,int start,int length) {
        CRC32C crc = new CRC32C();
        crc.update(bytes,start,length);
        return (int)crc.getValue();
    }

    private static ByteBuffer read(FileChannel file, long pos, int length) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(length);
        while (buf.hasRemaining())
            if (file.read(buf,pos+buf.position()) < 0) throw new java.io.EOFException();
        return buf.flip();
    }

    private static void put(FileChannel file,long pos,ByteBuffer buf) throws IOException {
        buf.flip();
        while (buf.hasRemaining()) file.write(buf,pos+buf.position());
    }

    private static void initialize(FileChannel file,int x,int z) throws IOException {
        ByteBuffer dir = ByteBuffer.allocate(START);
        dir.putLong(MAGIC).putInt(x).putInt(z).position(START);
        put(file,0,dir);
    }

    private static void publish(FileChannel file,int index,Entry e) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(SLOT);
        buf.putLong(e.version).putLong(e.source).putInt(e.offset).putInt(e.length)
                .putInt(e.minY).putInt(e.maxY).putInt(e.crc);
        buf.putInt(crc(buf.array(),0,SLOT-4));
        put(file,HEADER + (2L*index+(e.version&1))*SLOT,buf);
    }

    private static byte[] checked(FileChannel file,Entry e) throws IOException {
        byte[] payload = read(file,e.offset,e.length).array();
        if (crc(payload,0,e.length) != e.crc) throw new IOException("SLOR3 payload checksum mismatch");
        return payload;
    }

    synchronized byte[] payload(int index) throws IOException {
        Entry e = entries[index];
        if (e == null) throw new IOException("missing chunk");
        try (FileChannel file = FileChannel.open(path, READ)) { return checked(file,e); }
    }

    // Hold the same compaction lock as payload(), but open the region just once.
    synchronized void readTilePayloads(Map<Integer, Integer> slots, byte[][] target) throws IOException {
        try (FileChannel file = FileChannel.open(path, READ)) {
            for (var slot : slots.entrySet()) {
                Entry e = entries[slot.getKey()];
                if (e == null) throw new IOException("missing chunk");
                target[slot.getValue()] = checked(file, e);
            }
        }
    }

    synchronized void append(Collection<Write> batch) throws IOException {
        Files.createDirectories(path.getParent());
        if (!Files.exists(path)) {
            Path tmp = path.resolveSibling(path.getFileName()+".init");
            try (FileChannel f = FileChannel.open(tmp,CREATE,WRITE,TRUNCATE_EXISTING)) {
                initialize(f,rx,rz);
                f.force(true);
            }
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE);
        }
        try (FileChannel f = FileChannel.open(path,READ,WRITE)) {
            Map<Integer,Entry> updates = new LinkedHashMap<>();
            long offset = f.size();
            for (Write w : batch) {
                Entry prev = entries[w.index];
                byte[] data = w.payload;
                Entry e = new Entry(prev == null ? 1 : prev.version+1,w.source,Math.toIntExact(offset),
                        data.length,w.minY,w.maxY,crc(data,0,data.length));
                put(f,offset,ByteBuffer.wrap(data).position(data.length));
                offset += data.length;
                updates.put(w.index,e);
            }
            f.force(true);
            for (var update : updates.entrySet()) {
                checked(f,update.getValue());
                publish(f,update.getKey(),update.getValue());
            }
            f.force(true);
            for (var update : updates.entrySet()) {
                int i = update.getKey();
                if (entries[i] != null) live -= entries[i].length;
                entries[i] = update.getValue();
                live += entries[i].length;
            }
            size = f.size();
        }
        if (size - START - live > size * 0.30) compact();
    }

    synchronized void compact() throws IOException {
        Path tmp = path.resolveSibling(path.getFileName()+".compact");
        Entry[] next = entries.clone();
        try (FileChannel src = FileChannel.open(path,READ);
             FileChannel dst = FileChannel.open(tmp,CREATE,WRITE,TRUNCATE_EXISTING)) {
            initialize(dst,rx,rz);
            int offset = START;
            for (int i = 0; i < entries.length; i++) {
                Entry e = entries[i];
                if (e == null) continue;
                byte[] data = checked(src,e);
                put(dst,offset,ByteBuffer.wrap(data).position(data.length));
                next[i] = new Entry(e.version,e.source,offset,e.length,e.minY,e.maxY,e.crc);
                publish(dst,i,next[i]);
                offset += e.length;
            }
            dst.force(true);
        }
        Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        System.arraycopy(next,0,entries,0,entries.length);
        size = START+live;
    }
}
