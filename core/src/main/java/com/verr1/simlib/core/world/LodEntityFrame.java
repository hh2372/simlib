package com.verr1.simlib.core.world;


import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;
import java.util.UUID;

public final class LodEntityFrame {
    private static final int DEFAULT_CAPACITY = 256;
    private static final int FLAG_PLAYER = 1;
    private static final double MINECRAFT_ENTITY_TEMPERATURE_KELVIN = 310.0;

    private long capturedNanos;
    private int size;
    private boolean writable;
    private long[] uuidMost = new long[DEFAULT_CAPACITY];
    private long[] uuidLeast = new long[DEFAULT_CAPACITY];
    private int[] flags = new int[DEFAULT_CAPACITY];
    private String[] names = new String[DEFAULT_CAPACITY];
    private double[] x = new double[DEFAULT_CAPACITY];
    private double[] y = new double[DEFAULT_CAPACITY];
    private double[] z = new double[DEFAULT_CAPACITY];
    private double[] vx = new double[DEFAULT_CAPACITY];
    private double[] vy = new double[DEFAULT_CAPACITY];
    private double[] vz = new double[DEFAULT_CAPACITY];
    private double[] minX = new double[DEFAULT_CAPACITY];
    private double[] minY = new double[DEFAULT_CAPACITY];
    private double[] minZ = new double[DEFAULT_CAPACITY];
    private double[] maxX = new double[DEFAULT_CAPACITY];
    private double[] maxY = new double[DEFAULT_CAPACITY];
    private double[] maxZ = new double[DEFAULT_CAPACITY];

    public LodEntityFrame() {
    }

    public void begin(long capturedNanos) {
        this.capturedNanos = capturedNanos;
        size = 0;
        writable = true;
    }

    public void add(
            UUID uuid,
            String name,
            boolean player,
            double entityX,
            double entityY,
            double entityZ,
            double velocityX,
            double velocityY,
            double velocityZ,
            double boundsMinX,
            double boundsMinY,
            double boundsMinZ,
            double boundsMaxX,
            double boundsMaxY,
            double boundsMaxZ
    ) {
        if (!writable) {
            throw new IllegalStateException("Cannot mutate a published entity frame");
        }
        Objects.requireNonNull(uuid, "uuid");
        int index = size++;
        ensureCapacity(size);
        uuidMost[index] = uuid.getMostSignificantBits();
        uuidLeast[index] = uuid.getLeastSignificantBits();
        flags[index] = player ? FLAG_PLAYER : 0;
        names[index] = name;
        x[index] = entityX;
        y[index] = entityY;
        z[index] = entityZ;
        vx[index] = velocityX;
        vy[index] = velocityY;
        vz[index] = velocityZ;
        minX[index] = boundsMinX;
        minY[index] = boundsMinY;
        minZ[index] = boundsMinZ;
        maxX[index] = boundsMaxX;
        maxY[index] = boundsMaxY;
        maxZ[index] = boundsMaxZ;
    }

    public void publish() {
        writable = false;
    }

    public long capturedNanos() {
        return capturedNanos;
    }

    public int size() {
        return size;
    }

    public UUID uuid(int index) {
        requireReadable(index);
        return new UUID(uuidMost[index], uuidLeast[index]);
    }

    public VolumetricThermalSource toVolumetricThermalSource(
            String entityIdPrefix, int index
    ) {
        requireReadable(index);
        return new VolumetricThermalSource(
                entityIdPrefix + entityId(index),
                bounds(index),
                velocity(index),
                MINECRAFT_ENTITY_TEMPERATURE_KELVIN,
                capturedNanos
        );
    }

    public LodPlayerMarker toPlayerMarker(int index) {
        requireReadable(index);
        String entityId = entityId(index);
        String name = names[index] == null || names[index].isBlank() ? entityId : names[index];
        return new LodPlayerMarker(entityId, name, position(index), maxY[index], bounds(index));
    }

    public boolean isPlayer(int index) {
        requireReadable(index);
        return (flags[index] & FLAG_PLAYER) != 0;
    }

    public void clear() {
        for (int i = 0; i < size; i++) {
            names[i] = null;
        }
        capturedNanos = 0L;
        size = 0;
        writable = false;
    }

    private String entityId(int index) {
        return new UUID(uuidMost[index], uuidLeast[index]).toString();
    }

    private Vec3d position(int index) {
        return new Vec3d(x[index], y[index], z[index]);
    }

    private Vec3d velocity(int index) {
        return new Vec3d(vx[index], vy[index], vz[index]);
    }

    private BodyBounds bounds(int index) {
        return new BodyBounds(
                new Vec3d(minX[index], minY[index], minZ[index]),
                new Vec3d(maxX[index], maxY[index], maxZ[index])
        );
    }

    private void requireReadable(int index) {
        if (writable) {
            throw new IllegalStateException("Cannot read an entity frame before it is published");
        }
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException(index);
        }
    }

    private void ensureCapacity(int required) {
        int current = uuidMost.length;
        if (required <= current) {
            return;
        }
        int next = Math.max(required, current * 2);
        uuidMost = copyOf(uuidMost, next);
        uuidLeast = copyOf(uuidLeast, next);
        flags = copyOf(flags, next);
        names = copyOf(names, next);
        x = copyOf(x, next);
        y = copyOf(y, next);
        z = copyOf(z, next);
        vx = copyOf(vx, next);
        vy = copyOf(vy, next);
        vz = copyOf(vz, next);
        minX = copyOf(minX, next);
        minY = copyOf(minY, next);
        minZ = copyOf(minZ, next);
        maxX = copyOf(maxX, next);
        maxY = copyOf(maxY, next);
        maxZ = copyOf(maxZ, next);
    }

    private static long[] copyOf(long[] source, int length) {
        long[] next = new long[length];
        System.arraycopy(source, 0, next, 0, source.length);
        return next;
    }

    private static int[] copyOf(int[] source, int length) {
        int[] next = new int[length];
        System.arraycopy(source, 0, next, 0, source.length);
        return next;
    }

    private static double[] copyOf(double[] source, int length) {
        double[] next = new double[length];
        System.arraycopy(source, 0, next, 0, source.length);
        return next;
    }

    private static String[] copyOf(String[] source, int length) {
        String[] next = new String[length];
        System.arraycopy(source, 0, next, 0, source.length);
        return next;
    }
}
