package com.verr1.simlib.core.sync;

import com.verr1.simlib.core.feedback.FeedbackEvent;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Bounded, direction-specific v1 codec. Frame lengths exclude the Minecraft packet wrapper. */
final class SyncWire {
    static final int OPEN = 0, READY = 1, BATCH = 2, RESYNC = 3;
    static final int EVENT = 0, FULL = 1, PATCH = 2, REMOVE = 3;
    static final int MAX_OPEN = 32768, MAX_BATCH = 16384, MAX_ITEMS = 128, MAX_CONTROL = 42;
    record Type(String name, boolean state, int schema) {
        Type {
            FeedbackEvent.checkKey(name);
            if (schema < 1) throw new IllegalArgumentException("Invalid schema");
        }
    }
    record Open(long epoch, String dimension, List<Type> types) {}
    record Control(long epoch, BitSet ready, long expected) {}
    record Key(int type, long id) {}
    record Item(int op, Key key, long base, long version, SyncFields fields, FeedbackEvent event) {
        static Item notice(int type, FeedbackEvent event) {
            return new Item(EVENT, new Key(type, 0), 0, 0, null, event);
        }
    }
    record Batch(long epoch, long seq, List<Item> items) {}

    private static final class Writer extends ByteArrayOutputStream {
        void var(long v) {
            while ((v & ~127L) != 0) {
                write((int) v & 127 | 128);
                v >>>= 7;
            }
            write((int) v);
        }
        void fixed(long v) {
            for (int i = 56; i >= 0; i -= 8) write((int) (v >>> i));
        }
        void string(String s) {
            byte[] data = s.getBytes(StandardCharsets.US_ASCII);
            var(data.length);
            writeBytes(data);
        }
    }

    private static final class Reader extends ByteArrayInputStream {
        Reader(byte[] data, int limit) throws IOException {
            super(data);
            require(count <= limit);
        }
        int one() throws IOException {
            int n = read();
            if (n < 0) throw new EOFException();
            return n;
        }
        long var(int width) throws IOException {
            long v = 0;
            for (int i = 0; i < width; i++) {
                int b = one();
                require(i < 9 || b == 1);
                v |= (long) (b & 127) << (7 * i);
                if (b < 128) {
                    require(i == 0 || b != 0);
                    return v;
                }
            }
            throw new IOException("Oversize sync integer");
        }
        long number() throws IOException { return var(9); }
        int limited(int max) throws IOException {
            long value = var(5);
            require(value <= max);
            return (int) value;
        }
        long fixed() throws IOException {
            long value = 0;
            for (int i = 0; i < 8; i++) value = value << 8 | one();
            return value;
        }
        byte[] data(int length) throws IOException {
            require(length <= available());
            return readNBytes(length);
        }
        String string() throws IOException {
            String s = new String(data(limited(128)), StandardCharsets.US_ASCII);
            FeedbackEvent.checkKey(s);
            return s;
        }
        void end() throws IOException { require(available() == 0); }
    }

    static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid sync frame");
    }

    static byte[] open(long epoch, String dimension, List<Type> types) {
        Writer w = new Writer();
        w.write(OPEN);
        w.var(epoch);
        w.string(dimension);
        w.var(types.size());
        for (var type : types) {
            w.string(type.name);
            w.write(type.state ? 1 : 0);
            w.var(type.schema);
        }
        if (types.size() > 256 || w.size() > MAX_OPEN) throw new IllegalArgumentException("Sync type table full");
        return w.toByteArray();
    }

    static Open readOpen(byte[] bytes) throws IOException {
        Reader r = new Reader(bytes, MAX_OPEN);
        require(r.one() == OPEN);
        long epoch = r.number();
        require(epoch > 0);
        String dimension = r.string();
        int count = r.limited(256);
        var names = new HashSet<String>();
        var types = new ArrayList<Type>(count);
        for (int i = 0; i < count; i++) {
            String name = r.string();
            int kind = r.one();
            require(kind <= 1 && names.add(name));
            types.add(new Type(name, kind == 1, r.limited(Integer.MAX_VALUE)));
        }
        r.end();
        return new Open(epoch, dimension, List.copyOf(types));
    }

    static byte[] ready(long epoch, int count, BitSet supported) {
        Writer w = new Writer();
        w.write(READY);
        w.var(epoch);
        w.writeBytes(Arrays.copyOf(supported.toByteArray(), (count + 7) / 8));
        return w.toByteArray();
    }

    static byte[] resync(long epoch, long next) {
        Writer w = new Writer();
        w.write(RESYNC);
        w.var(epoch);
        w.var(next);
        return w.toByteArray();
    }

    static Control control(byte[] bytes, int count) throws IOException {
        Reader r = new Reader(bytes, MAX_CONTROL);
        int op = r.one();
        long epoch = r.number();
        require(epoch > 0 && (op == READY || op == RESYNC));
        var bits = op == READY ? BitSet.valueOf(r.data((count + 7) / 8)) : null;
        long next = bits == null ? r.number() : 0;
        require(bits == null ? next > 0 : bits.length() <= count);
        r.end();
        return new Control(epoch, bits, next);
    }

    static byte[] item(Item item, long millis) {
        Writer w = new Writer();
        w.write(item.op);
        w.var(item.key.type);
        if (item.op == EVENT) {
            var event = item.event;
            w.fixed(event.id().getMostSignificantBits());
            w.fixed(event.id().getLeastSignificantBits());
            long offset = event.createdMillis() - millis;
            w.var((offset << 1) ^ (offset >> 63));
            w.fixed(Double.doubleToLongBits(event.x()));
            w.fixed(Double.doubleToLongBits(event.y()));
            w.fixed(Double.doubleToLongBits(event.z()));
            byte[] payload = event.payload();
            w.var(payload.length);
            w.writeBytes(payload);
        } else {
            w.var(item.key.id);
            if (item.op != REMOVE) {
                if (item.op == PATCH) w.var(item.base);
                w.var(item.version);
                w.var(item.fields.values.size());
                item.fields.values.forEach((id, value) -> {
                    w.write(id);
                    w.var(value == null ? 0 : value.length + 1);
                    if (value != null) w.writeBytes(value);
                });
            }
        }
        return w.toByteArray();
    }

    static byte[] batch(long epoch, long seq, long millis, List<byte[]> items) {
        Writer w = new Writer();
        w.write(BATCH);
        w.var(epoch);
        w.var(seq);
        w.fixed(millis);
        w.var(items.size());
        for (var item : items) {
            w.var(item.length);
            w.writeBytes(item);
        }
        if (w.size() > MAX_BATCH || items.size() > MAX_ITEMS) throw new IllegalArgumentException("Oversized batch");
        return w.toByteArray();
    }

    static long batchEpoch(byte[] data) throws IOException {
        var input = new Reader(data, MAX_BATCH);
        require(input.one() == BATCH);
        return input.number();
    }

    static Batch readBatch(byte[] data, Open open, BitSet supported) throws IOException {
        Reader r = new Reader(data, MAX_BATCH);
        require(r.one() == BATCH);
        long epoch = r.number(), seq = r.number(), millis = r.fixed();
        require(epoch > 0 && seq > 0);
        int count = r.limited(MAX_ITEMS);
        require(count > 0);
        var items = new ArrayList<Item>(count);
        var seen = new HashSet<Key>();
        for (int i = 0; i < count; i++) {
            Reader part = new Reader(r.data(r.limited(MAX_BATCH)), MAX_BATCH);
            int op = part.one(), type = part.limited(open.types.size() - 1);
            var schema = open.types.get(type);
            require(supported.get(type) && op <= REMOVE && schema.state == (op != EVENT));
            if (op == EVENT) {
                var id = new UUID(part.fixed(), part.fixed());
                long offset = part.var(10);
                long created = millis + ((offset >>> 1) ^ -(offset & 1));
                items.add(Item.notice(type, new FeedbackEvent(id, schema.name, open.dimension, created,
                        Double.longBitsToDouble(part.fixed()), Double.longBitsToDouble(part.fixed()),
                        Double.longBitsToDouble(part.fixed()), part.data(part.limited(FeedbackEvent.MAX_PAYLOAD)))));
            } else {
                Key key = new Key(type, part.number());
                require(seen.add(key));
                long base = op == PATCH ? part.number() : 0;
                long version = op == REMOVE ? 0 : part.number();
                require(op == REMOVE || version > base);
                items.add(new Item(op, key, base, version, op == REMOVE ? null : readFields(part, op), null));
            }
            part.end();
        }
        r.end();
        return new Batch(epoch, seq, items);
    }

    private static SyncFields readFields(Reader r, int op) throws IOException {
        int count = r.limited(64), prev = -1;
        var fields = new TreeMap<Integer, byte[]>();
        for (int j = 0; j < count; j++) {
            int id = r.one(), length = r.limited(4097);
            require(id < 64 && id > prev && (op == PATCH || length != 0));
            fields.put(id, length == 0 ? null : r.data(length - 1));
            prev = id;
        }
        var result = new SyncFields(fields);
        require(result.size <= 8192);
        return result;
    }
}
