package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.math.Matrix3d;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.RandomAccess;

/** Spatial index containing radar-reflective physical entities independent of temperature. */
public final class RadarTargetIndex {
    private static final double GRID_SIZE = 64.0;
    private static final ThreadLocal<CandidateScratch> CANDIDATE_SCRATCH =
            ThreadLocal.withInitial(CandidateScratch::new);
    private static final RadarTargetIndex EMPTY = new RadarTargetIndex(
            new Target[0], LongBucketMap.empty(), Map.of(), List.of()
    );

    private final Target[] targets;
    private final List<Target> targetView;
    private final LongBucketMap buckets;
    private final Map<String, Target> targetsById;
    private final List<RadarJammerSource> jammers;

    private RadarTargetIndex(
            Target[] targets,
            LongBucketMap buckets,
            Map<String, Target> targetsById,
            List<RadarJammerSource> jammers
    ) {
        this.targets = targets;
        this.targetView = new TargetArrayList(targets);
        this.buckets = buckets;
        this.targetsById = targetsById;
        this.jammers = List.copyOf(jammers);
    }

    public static RadarTargetIndex empty() {
        return EMPTY;
    }

    public static RadarTargetIndex build(
            Collection<PhysicalCubeEntity> entities,
            Map<String, RadarSignature> signatures
    ) {
        return build(entities, signatures, new SensorMaterialRegistry(), List.of());
    }

    public static RadarTargetIndex build(
            Collection<PhysicalCubeEntity> entities,
            Map<String, RadarSignature> signatures,
            SensorMaterialRegistry materials
    ) {
        return build(entities, signatures, materials, List.of());
    }

    public static RadarTargetIndex build(
            Collection<PhysicalCubeEntity> entities,
            Map<String, RadarSignature> signatures,
            SensorMaterialRegistry materials,
            Collection<RadarDecoySource> decoys
    ) {
        return build(entities, signatures, materials, decoys, Map.of(), List.of());
    }

    public static RadarTargetIndex build(
            Collection<PhysicalCubeEntity> entities,
            Map<String, RadarSignature> signatures,
            SensorMaterialRegistry materials,
            Collection<RadarDecoySource> decoys,
            Collection<RadarJammerSource> jammers
    ) {
        return build(
                entities, signatures, materials, decoys, Map.of(), jammers
        );
    }

    public static RadarTargetIndex build(
            Collection<PhysicalCubeEntity> entities,
            Map<String, RadarSignature> signatures,
            SensorMaterialRegistry materials,
            Collection<RadarDecoySource> decoys,
            Map<String, RadarTargetAttributes> attributes
    ) {
        return build(
                entities, signatures, materials, decoys, attributes, List.of()
        );
    }

    public static RadarTargetIndex build(
            Collection<PhysicalCubeEntity> entities,
            Map<String, RadarSignature> signatures,
            SensorMaterialRegistry materials,
            Collection<RadarDecoySource> decoys,
            Map<String, RadarTargetAttributes> attributes,
            Collection<RadarJammerSource> jammers
    ) {
        List<Target> targets = new ArrayList<>();
        for (PhysicalCubeEntity entity : entities) {
            PhysicalCubeEntity mappedEntity = SurfaceTextureMapper.ensureMapped(entity, materials);
            RadarSignature signature = RadarSignatureFactory.fromSurface(mappedEntity, materials);
            if (signature == null) {
                RadarSignature compatibilitySignature = signatures.get(entity.entityId());
                if (compatibilitySignature != null) {
                    mappedEntity = SurfaceTextureMapper.withRadarProxy(
                            mappedEntity, compatibilitySignature
                    );
                    signature = RadarSignatureFactory.fromSurface(mappedEntity, materials);
                }
            }
            if (signature != null && signature.totalCrossSection() > 0.0) {
                targets.add(Target.from(
                        mappedEntity,
                        signature,
                        attributes == null
                                ? RadarTargetAttributes.UNKNOWN
                                : attributes.getOrDefault(
                                        mappedEntity.entityId(),
                                        RadarTargetAttributes.UNKNOWN
                                )
                ));
            }
        }
        for (RadarDecoySource decoy : decoys) {
            if (decoy != null && decoy.active()) {
                targets.add(Target.from(decoy));
            }
        }
        List<RadarJammerSource> jammerSnapshot = jammers == null
                ? List.of() : List.copyOf(jammers);
        if (targets.isEmpty() && jammerSnapshot.isEmpty()) {
            return EMPTY;
        }
        Target[] indexedTargets = targets.toArray(Target[]::new);
        LongBucketMap.Builder buckets = new LongBucketMap.Builder(indexedTargets.length);
        Map<String, Target> byId = new HashMap<>();
        for (int targetIndex = 0; targetIndex < indexedTargets.length; targetIndex++) {
            Target target = indexedTargets[targetIndex];
            for (int x = bucket(target.minX()); x <= bucket(target.maxX()); x++) {
                for (int y = bucket(target.minY()); y <= bucket(target.maxY()); y++) {
                    for (int z = bucket(target.minZ()); z <= bucket(target.maxZ()); z++) {
                        buckets.add(pack(x, y, z), targetIndex);
                    }
                }
            }
            byId.put(target.entity().entityId(), target);
        }
        return new RadarTargetIndex(
                indexedTargets, buckets.build(), Map.copyOf(byId), jammerSnapshot
        );
    }

    public Optional<Target> target(String targetId) {
        return Optional.ofNullable(targetsById.get(targetId));
    }

    public List<Target> candidates(Vec3d origin, double radius) {
        if (targets.length == 0) {
            return List.of();
        }
        int minX = bucket(origin.x() - radius);
        int minY = bucket(origin.y() - radius);
        int minZ = bucket(origin.z() - radius);
        int maxX = bucket(origin.x() + radius);
        int maxY = bucket(origin.y() + radius);
        int maxZ = bucket(origin.z() + radius);
        long xBuckets = (long) maxX - minX + 1L;
        long yBuckets = (long) maxY - minY + 1L;
        long zBuckets = (long) maxZ - minZ + 1L;
        if (xBuckets <= 0L || yBuckets <= 0L || zBuckets <= 0L) {
            return List.of();
        }
        long broadQueryLimit = Math.max(1, targets.length) * 4L;
        if (volumeExceeds(xBuckets, yBuckets, zBuckets, broadQueryLimit)) {
            return targetView;
        }

        CandidateScratch scratch = CANDIDATE_SCRATCH.get();
        boolean pooled = scratch.tryAcquire(targets.length);
        if (!pooled) {
            scratch = new CandidateScratch();
            scratch.tryAcquire(targets.length);
        }
        try {
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        scratch.addBucket(buckets.get(pack(x, y, z)));
                    }
                }
            }
            return scratch.toTargetList(targets);
        } finally {
            scratch.release();
        }
    }

    /** All indexed radar targets, used to feed the shared world-coordinate memory. */
    public List<Target> targets() {
        return targetView;
    }

    public List<RadarJammerSource> jammers() {
        return jammers;
    }

    private static boolean volumeExceeds(long x, long y, long z, long limit) {
        if (x > limit) {
            return true;
        }
        if (y > limit / x) {
            return true;
        }
        long xy = x * y;
        return z > limit / xy;
    }

    private static int bucket(double value) {
        return (int) Math.floor(value / GRID_SIZE);
    }

    private static long pack(int x, int y, int z) {
        return (((long) x) & 0x1fffffL) << 42
                | ((((long) y) & 0x1fffffL) << 21)
                | (((long) z) & 0x1fffffL);
    }

    private static final class TargetArrayList extends AbstractList<Target> implements RandomAccess {
        private final Target[] values;

        private TargetArrayList(Target[] values) {
            this.values = values;
        }

        @Override
        public Target get(int index) {
            return values[index];
        }

        @Override
        public int size() {
            return values.length;
        }
    }

    private static final class CandidateScratch {
        private static final int DIRECT_SEEN_MAX_TARGETS = 1024;
        private static final int INITIAL_CAPACITY = 32;
        private static final int MAX_RETAINED_CAPACITY = 4096;
        private static final double HASH_LOAD_FACTOR = 0.65;

        private int[] candidates = new int[0];
        private int candidateCount;
        private int[] directSeenEpoch = new int[0];
        private int directEpoch;
        private int[] hashKeys = new int[0];
        private int[] hashEpochs = new int[0];
        private int hashEpoch;
        private int hashMask;
        private int hashResizeThreshold;
        private int hashSize;
        private boolean directSeen;
        private boolean inUse;

        boolean tryAcquire(int targetCount) {
            if (inUse) {
                return false;
            }
            directSeen = targetCount <= DIRECT_SEEN_MAX_TARGETS;
            if (directSeen) {
                if (directSeenEpoch.length < targetCount) {
                    directSeenEpoch = Arrays.copyOf(directSeenEpoch, targetCount);
                }
                directEpoch = nextEpoch(directSeenEpoch, directEpoch);
            } else {
                ensureInitialHashCapacity();
                hashEpoch = nextEpoch(hashEpochs, hashEpoch);
                hashSize = 0;
            }
            candidateCount = 0;
            inUse = true;
            return true;
        }

        void addBucket(int[] bucketTargets) {
            if (bucketTargets == null) {
                return;
            }
            for (int targetIndex : bucketTargets) {
                if (markSeen(targetIndex)) {
                    append(targetIndex);
                }
            }
        }

        List<Target> toTargetList(Target[] targets) {
            if (candidateCount == 0) {
                return List.of();
            }
            Target[] selected = new Target[candidateCount];
            for (int index = 0; index < candidateCount; index++) {
                selected[index] = targets[candidates[index]];
            }
            return new TargetArrayList(selected);
        }

        void release() {
            candidateCount = 0;
            inUse = false;
            if (candidates.length > MAX_RETAINED_CAPACITY) {
                candidates = new int[0];
            }
            if (hashKeys.length > MAX_RETAINED_CAPACITY) {
                hashKeys = new int[0];
                hashEpochs = new int[0];
                hashEpoch = 0;
                hashMask = 0;
                hashResizeThreshold = 0;
                hashSize = 0;
            }
        }

        private boolean markSeen(int targetIndex) {
            if (directSeen) {
                if (directSeenEpoch[targetIndex] == directEpoch) {
                    return false;
                }
                directSeenEpoch[targetIndex] = directEpoch;
                return true;
            }

            int slot = findHashSlot(targetIndex);
            if (hashEpochs[slot] == hashEpoch) {
                return false;
            }
            if (hashSize + 1 > hashResizeThreshold) {
                growHash();
                slot = findHashSlot(targetIndex);
            }
            hashEpochs[slot] = hashEpoch;
            hashKeys[slot] = targetIndex;
            hashSize++;
            return true;
        }

        private void append(int targetIndex) {
            if (candidateCount == candidates.length) {
                int capacity = candidates.length == 0
                        ? INITIAL_CAPACITY
                        : doubledCapacity(candidates.length, "radar target candidate list");
                candidates = Arrays.copyOf(candidates, capacity);
            }
            candidates[candidateCount++] = targetIndex;
        }

        private void ensureInitialHashCapacity() {
            if (hashKeys.length == 0) {
                replaceHashTable(INITIAL_CAPACITY);
            }
        }

        private int findHashSlot(int targetIndex) {
            int slot = mix(targetIndex) & hashMask;
            while (hashEpochs[slot] == hashEpoch && hashKeys[slot] != targetIndex) {
                slot = (slot + 1) & hashMask;
            }
            return slot;
        }

        private void growHash() {
            replaceHashTable(doubledCapacity(
                    hashKeys.length, "radar target candidate hash"
            ));
            hashEpoch = 1;
            hashSize = 0;
            for (int index = 0; index < candidateCount; index++) {
                int targetIndex = candidates[index];
                int slot = findHashSlot(targetIndex);
                hashEpochs[slot] = hashEpoch;
                hashKeys[slot] = targetIndex;
                hashSize++;
            }
        }

        private void replaceHashTable(int capacity) {
            hashKeys = new int[capacity];
            hashEpochs = new int[capacity];
            hashMask = capacity - 1;
            hashResizeThreshold = Math.max(
                    1, (int) Math.floor(capacity * HASH_LOAD_FACTOR)
            );
        }

        private static int nextEpoch(int[] epochs, int epoch) {
            if (epoch == Integer.MAX_VALUE) {
                Arrays.fill(epochs, 0);
                return 1;
            }
            return epoch + 1;
        }

        private static int mix(int value) {
            value ^= value >>> 16;
            value *= 0x7feb352d;
            value ^= value >>> 15;
            value *= 0x846ca68b;
            value ^= value >>> 16;
            return value;
        }
    }

    private static final class LongBucketMap {
        private static final LongBucketMap EMPTY =
                new LongBucketMap(new long[0], new boolean[0], new int[0][], 0);

        private final long[] keys;
        private final boolean[] occupied;
        private final int[][] values;
        private final int mask;
        private final int size;

        private LongBucketMap(long[] keys, boolean[] occupied, int[][] values, int size) {
            this.keys = keys;
            this.occupied = occupied;
            this.values = values;
            this.mask = keys.length - 1;
            this.size = size;
        }

        static LongBucketMap empty() {
            return EMPTY;
        }

        int[] get(long key) {
            if (size == 0) {
                return null;
            }
            int slot = hash(key) & mask;
            while (occupied[slot]) {
                if (keys[slot] == key) {
                    return values[slot];
                }
                slot = (slot + 1) & mask;
            }
            return null;
        }

        private static int hash(long value) {
            value ^= value >>> 33;
            value *= 0xff51afd7ed558ccdL;
            value ^= value >>> 33;
            value *= 0xc4ceb9fe1a85ec53L;
            value ^= value >>> 33;
            return (int) value;
        }

        private static final class Builder {
            private static final double LOAD_FACTOR = 0.65;

            private long[] keys;
            private boolean[] occupied;
            private IntBucket[] values;
            private int size;
            private int resizeThreshold;

            Builder(int expectedSize) {
                int capacity = initialCapacity(expectedSize);
                keys = new long[capacity];
                occupied = new boolean[capacity];
                values = new IntBucket[capacity];
                resizeThreshold = resizeThreshold(capacity);
            }

            void add(long key, int targetIndex) {
                int slot = findSlot(key);
                if (occupied[slot]) {
                    values[slot].add(targetIndex);
                    return;
                }
                if (size + 1 > resizeThreshold) {
                    resize();
                    slot = findSlot(key);
                }
                occupied[slot] = true;
                keys[slot] = key;
                values[slot] = new IntBucket();
                values[slot].add(targetIndex);
                size++;
            }

            LongBucketMap build() {
                if (size == 0) {
                    return LongBucketMap.empty();
                }
                int[][] compactValues = new int[values.length][];
                for (int slot = 0; slot < values.length; slot++) {
                    if (occupied[slot]) {
                        compactValues[slot] = values[slot].toArray();
                    }
                }
                return new LongBucketMap(keys, occupied, compactValues, size);
            }

            private int findSlot(long key) {
                int mask = keys.length - 1;
                int slot = hash(key) & mask;
                while (occupied[slot] && keys[slot] != key) {
                    slot = (slot + 1) & mask;
                }
                return slot;
            }

            private void resize() {
                long[] oldKeys = keys;
                boolean[] oldOccupied = occupied;
                IntBucket[] oldValues = values;
                int capacity = doubledCapacity(
                        oldKeys.length, "radar target bucket map"
                );
                keys = new long[capacity];
                occupied = new boolean[capacity];
                values = new IntBucket[capacity];
                resizeThreshold = resizeThreshold(capacity);
                for (int oldSlot = 0; oldSlot < oldKeys.length; oldSlot++) {
                    if (!oldOccupied[oldSlot]) {
                        continue;
                    }
                    int newSlot = findSlot(oldKeys[oldSlot]);
                    occupied[newSlot] = true;
                    keys[newSlot] = oldKeys[oldSlot];
                    values[newSlot] = oldValues[oldSlot];
                }
            }

            private static int initialCapacity(int expectedSize) {
                long required = Math.max(
                        4L, (long) Math.ceil(expectedSize / LOAD_FACTOR)
                );
                int capacity = 4;
                while (capacity < required && capacity < (1 << 30)) {
                    capacity <<= 1;
                }
                return capacity;
            }

            private static int resizeThreshold(int capacity) {
                return Math.max(1, (int) Math.floor(capacity * LOAD_FACTOR));
            }
        }
    }

    private static final class IntBucket {
        private int[] values = new int[2];
        private int size;

        void add(int value) {
            if (size == values.length) {
                values = Arrays.copyOf(
                        values, doubledCapacity(values.length, "radar target bucket")
                );
            }
            values[size++] = value;
        }

        int[] toArray() {
            return Arrays.copyOf(values, size);
        }
    }

    private static int doubledCapacity(int capacity, String description) {
        int doubled = capacity << 1;
        if (doubled <= 0) {
            throw new IllegalStateException(description + " is too large");
        }
        return doubled;
    }

    public record Target(
            PhysicalCubeEntity entity,
            RadarSignature signature,
            Vec3d center,
            double boundingRadius,
            double minX,
            double minY,
            double minZ,
            double maxX,
            double maxY,
            double maxZ,
            RadarDecoySource decoySource,
            RadarTargetAttributes attributes
    ) {
        static Target from(PhysicalCubeEntity entity, RadarSignature signature) {
            return from(entity, signature, RadarTargetAttributes.UNKNOWN);
        }

        static Target from(
                PhysicalCubeEntity entity,
                RadarSignature signature,
                RadarTargetAttributes attributes
        ) {
            Aabb aabb = worldAabb(entity.bounds(), entity.transform());
            return new Target(
                    entity,
                    signature,
                    entity.transform().position(),
                    entity.boundingRadius(),
                    aabb.minX, aabb.minY, aabb.minZ,
                    aabb.maxX, aabb.maxY, aabb.maxZ,
                    null,
                    attributes == null ? RadarTargetAttributes.UNKNOWN : attributes
            );
        }

        static Target from(RadarDecoySource decoy) {
            double radius = Math.max(0.1, decoy.radius());
            BodyBounds bounds = new BodyBounds(
                    new Vec3d(-radius, -radius, -radius),
                    new Vec3d(radius, radius, radius)
            );
            PhysicalCubeEntity entity = new PhysicalCubeEntity(
                    decoy.sourceId(),
                    PhysicalCubeEntity.Type.PHYSICAL_BODY,
                    bounds,
                    BodyTransformSnapshot.fromRotationMatrix(
                            decoy.position(), Matrix3d.IDENTITY, decoy.velocity(), Vec3d.ZERO
                    ),
                    SixFaceSignalTexture.blank(1),
                    List.of()
            );
            PhysicalCubeEntity mappedEntity = SurfaceTextureMapper.withRadarProxy(
                    entity, RadarSignature.uniform(decoy.effectiveCrossSection())
            );
            RadarSignature signature = RadarSignatureFactory.fromSurface(
                    mappedEntity, new SensorMaterialRegistry()
            );
            return new Target(
                    mappedEntity, signature, decoy.position(), radius,
                    decoy.position().x() - radius,
                    decoy.position().y() - radius,
                    decoy.position().z() - radius,
                    decoy.position().x() + radius,
                    decoy.position().y() + radius,
                    decoy.position().z() + radius,
                    decoy,
                    RadarTargetAttributes.UNKNOWN
            );
        }

        private static Aabb worldAabb(BodyBounds bounds, BodyTransformSnapshot transform) {
            Vec3d localCenter = bounds.center();
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            double maxZ = Double.NEGATIVE_INFINITY;
            for (int xi = 0; xi < 2; xi++) {
                for (int yi = 0; yi < 2; yi++) {
                    for (int zi = 0; zi < 2; zi++) {
                        Vec3d local = new Vec3d(
                                xi == 0 ? bounds.min().x() : bounds.max().x(),
                                yi == 0 ? bounds.min().y() : bounds.max().y(),
                                zi == 0 ? bounds.min().z() : bounds.max().z()
                        );
                        Vec3d relative = subtract(local, localCenter);
                        Vec3d rotated = transform.rotationMatrix().transform(relative);
                        Vec3d world = add(transform.position(), rotated);
                        minX = Math.min(minX, world.x());
                        minY = Math.min(minY, world.y());
                        minZ = Math.min(minZ, world.z());
                        maxX = Math.max(maxX, world.x());
                        maxY = Math.max(maxY, world.y());
                        maxZ = Math.max(maxZ, world.z());
                    }
                }
            }
            return new Aabb(minX, minY, minZ, maxX, maxY, maxZ);
        }
    }

    private record Aabb(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
    }

    private static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }
}
