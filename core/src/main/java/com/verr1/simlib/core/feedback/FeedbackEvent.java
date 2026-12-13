package com.verr1.simlib.core.feedback;

import java.io.*;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Immutable add-on data. Dimension is the full namespaced Minecraft key. */
public record FeedbackEvent(UUID id, String type, String dimension, long createdMillis,
                            double x, double y, double z, byte[] payload) {
    public static final int MAX_PAYLOAD = 4096;
    public static final int MAX_ENCODED = MAX_PAYLOAD + 320;
    private static final Pattern KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public FeedbackEvent {
        Objects.requireNonNull(id);
        checkKey(type);
        checkKey(dimension);
        if (!(Math.abs(x) < 30_000_000 && Math.abs(z) < 30_000_000 && Double.isFinite(y)))
            throw new IllegalArgumentException("Invalid feedback position");
        if (payload.length > MAX_PAYLOAD) throw new IllegalArgumentException("Feedback payload exceeds 4096 bytes");
        payload = payload.clone();
    }

    public static void checkKey(String key) {
        if (key.length() > 128 || !KEY.matcher(key).matches())
            throw new IllegalArgumentException("Expected namespace:path (max 128 characters)");
    }

    @Override public byte[] payload() { return payload.clone(); }
    public int payloadLength() { return payload.length; }
    int cost() { return MAX_ENCODED - MAX_PAYLOAD + payload.length; }

    public byte[] encode() {
        try {
            var bytes = new ByteArrayOutputStream(cost());
            var out = new DataOutputStream(bytes);
            out.writeByte(1);
            out.writeLong(id.getMostSignificantBits());
            out.writeLong(id.getLeastSignificantBits());
            out.writeUTF(type);
            out.writeUTF(dimension);
            out.writeLong(createdMillis);
            out.writeDouble(x);
            out.writeDouble(y);
            out.writeDouble(z);
            out.writeShort(payload.length);
            out.write(payload);
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    public static FeedbackEvent decode(byte[] bytes) throws IOException {
        if (bytes.length > MAX_ENCODED) throw new IOException("Oversized feedback");
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readUnsignedByte() != 1) throw new IOException("Unknown feedback format");
        var id = new UUID(in.readLong(), in.readLong());
        String type = in.readUTF(), dimension = in.readUTF();
        long created = in.readLong();
        double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
        int size = in.readUnsignedShort();
        if (size > MAX_PAYLOAD || size != in.available()) throw new IOException("Invalid feedback length");
        try {
            return new FeedbackEvent(id, type, dimension, created, x, y, z, in.readNBytes(size));
        } catch (IllegalArgumentException bad) {
            throw new IOException("Invalid feedback", bad);
        }
    }
}
