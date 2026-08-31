package com.verr1.simlib.core.propagation;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DynamicOcclusionIndex {
    private static final int LEAF_SIZE = 4;
    private static final double GRID_SIZE = 64.0;
    private static final int GRID_QUERY_MIN_ITEMS = 256;
    private static final int DIRECT_SEEN_MAX_ITEMS = 1024;
    /** Ops gate for the per-world static item cache (A/B validation and rollback). */
    private static final boolean ITEM_CACHE_ENABLED = Boolean.parseBoolean(
            System.getProperty("simlib.sensor.entityStaticCache", "true"));
    /** Debug-only index-build phase timing (default off; -Dsimlib.capture.debugTiming=true). */
    private static final boolean DEBUG_TIMING = Boolean.parseBoolean(
            System.getProperty("simlib.capture.debugTiming", "false"));
    private static final ThreadLocal<GridQueryScratch> GRID_QUERY_SCRATCH =
            ThreadLocal.withInitial(GridQueryScratch::new);
    private static final ThreadLocal<HitHolder> HIT_HOLDER_SCRATCH =
            ThreadLocal.withInitial(HitHolder::new);
    private static final DynamicOcclusionIndex EMPTY = new DynamicOcclusionIndex(
            new Item[0], null, LongBucketMap.empty(), Map.of()
    );

    private final Item[] items;
    private final Node root;
    private final LongBucketMap buckets;
    private final Map<String, Item> itemsById;

    private DynamicOcclusionIndex(
            Item[] items,
            Node root,
            LongBucketMap buckets,
            Map<String, Item> itemsById
    ) {
        this.items = items;
        this.root = root;
        this.buckets = buckets;
        this.itemsById = itemsById;
    }

    public static DynamicOcclusionIndex empty() {
        return EMPTY;
    }

    public static DynamicOcclusionIndex build(Collection<PhysicalCubeEntity> entities) {
        return build(entities, null);
    }

    /**
     * Builds the index with an optional per-world {@link ItemCache}. A pose-only update
     * shares bounds, raw faces and texture references with the previous snapshot, so
     * everything derived from them - the ensureMapped texture (whose inputs are bounds,
     * raw faces and LOD resolutions), the dominant face materials, the merged face-patch
     * geometry and the local centre - is a pure function of those references. The cache
     * computes each of those once per entity static state instead of once per capture;
     * the transform, the world AABB and the BVH/bucket structures stay per capture
     * because they depend on the effective pose. Cached and uncached builds produce
     * identical items by construction (identity-validated keys, deterministic registry).
     */
    public static DynamicOcclusionIndex build(
            Collection<PhysicalCubeEntity> entities,
            ItemCache itemCache
    ) {
        long itemStart = DEBUG_TIMING ? System.nanoTime() : 0L;
        List<Item> items = new ArrayList<>();
        SensorMaterialRegistry materials = new SensorMaterialRegistry();
        ItemCache cache = ITEM_CACHE_ENABLED ? itemCache : null;
        for (PhysicalCubeEntity entity : entities) {
            if (isOccluder(entity)) {
                items.add(Item.from(entity, materials, cache));
            }
        }
        long itemEnd = DEBUG_TIMING ? System.nanoTime() : 0L;
        if (items.isEmpty()) {
            if (DEBUG_TIMING) {
                printBuildTiming(0, itemEnd - itemStart, 0L, 0L);
            }
            return EMPTY;
        }
        Map<String, Item> byId = new HashMap<>();
        for (Item item : items) {
            byId.put(item.entityId, item);
        }
        Item[] indexedItems = items.toArray(Item[]::new);
        long bvhStart = DEBUG_TIMING ? System.nanoTime() : 0L;
        Node root = buildNode(new ArrayList<>(items));
        long bvhEnd = DEBUG_TIMING ? System.nanoTime() : 0L;
        LongBucketMap buckets = buildBuckets(indexedItems);
        long bucketEnd = DEBUG_TIMING ? System.nanoTime() : 0L;
        if (DEBUG_TIMING) {
            printBuildTiming(items.size(), itemEnd - itemStart,
                    bvhEnd - bvhStart, bucketEnd - bvhEnd);
        }
        return new DynamicOcclusionIndex(indexedItems, root, buckets, Map.copyOf(byId));
    }

    private static void printBuildTiming(int itemCount, long itemNanos, long bvhNanos, long bucketNanos) {
        System.out.printf(java.util.Locale.ROOT,
                "DYNAMIC_INDEX_TIMING items=%d itemMs=%.3f bvhMs=%.3f bucketMs=%.3f%n",
                itemCount,
                itemNanos / 1_000_000.0,
                bvhNanos / 1_000_000.0,
                bucketNanos / 1_000_000.0);
    }

    /**
     * Per-world cache of an index item's pose-independent parts. Entries are keyed by
     * entity id and validated by the identity of the entity's static references (bounds,
     * raw faces, texture, texture LODs): pose updates share all four references, while
     * shape re-registration, surface patches and radar-signature changes replace them and
     * force a recompute. Bounded LRU so entity churn cannot grow it without limit; cleared
     * with the world's dynamic state.
     */
    public static final class ItemCache {
        /** Must exceed any live occluder count of one world (entities + blocks + boxes). */
        private static final int MAX_ENTRIES = 2048;
        private final Map<String, StaticItem> entries =
                java.util.Collections.synchronizedMap(
                        new java.util.LinkedHashMap<>(64, 0.75f, true) {
                            @Override
                            protected boolean removeEldestEntry(Map.Entry<String, StaticItem> eldest) {
                                return size() > MAX_ENTRIES;
                            }
                        });

        /** Removes every cached entry (world clear / dynamic clear). */
        public void clear() {
            entries.clear();
        }

        StaticItem staticItem(PhysicalCubeEntity entity, SensorMaterialRegistry materials) {
            String key = entity.entityId();
            // Compute under the map lock: concurrent captures of one batch race on the
            // same entities, and computing outside the lock duplicated the full
            // ensureMapped + patch-merge work once per worker (same lesson as the IR
            // probe cloud cache). One computation is a few milliseconds at most.
            synchronized (entries) {
                StaticItem cached = entries.get(key);
                if (cached != null && cached.matches(entity)) {
                    return cached;
                }
                StaticItem computed = StaticItem.compute(entity, materials);
                entries.put(key, computed);
                return computed;
            }
        }
    }

    /** Pose-independent parts of one index item, valid for one identity of static inputs. */
    private static final class StaticItem {
        // Identity witnesses of the inputs ensureMapped derives from. Pose-only updates
        // share all four references; any static change (shape, patch, radar signature)
        // replaces at least one and forces a recompute.
        private final BodyBounds inputBounds;
        private final List<ExposedGridFace> inputRawFaces;
        private final SixFaceSignalTexture inputTexture;
        private final List<SixFaceSignalTexture> inputTextureLods;
        // Derived outputs: pure functions of the inputs above.
        private final SixFaceSignalTexture mappedTexture;
        private final List<SixFaceSignalTexture> mappedTextureLods;
        private final String[] faceMaterials;
        private final EntityFaceGeometry faces;
        private final Vec3d center;

        private StaticItem(
                BodyBounds inputBounds,
                List<ExposedGridFace> inputRawFaces,
                SixFaceSignalTexture inputTexture,
                List<SixFaceSignalTexture> inputTextureLods,
                SixFaceSignalTexture mappedTexture,
                List<SixFaceSignalTexture> mappedTextureLods,
                String[] faceMaterials,
                EntityFaceGeometry faces,
                Vec3d center
        ) {
            this.inputBounds = inputBounds;
            this.inputRawFaces = inputRawFaces;
            this.inputTexture = inputTexture;
            this.inputTextureLods = inputTextureLods;
            this.mappedTexture = mappedTexture;
            this.mappedTextureLods = mappedTextureLods;
            this.faceMaterials = faceMaterials;
            this.faces = faces;
            this.center = center;
        }

        private boolean matches(PhysicalCubeEntity entity) {
            return inputBounds == entity.bounds()
                    && inputRawFaces == entity.rawFaces()
                    && inputTexture == entity.texture()
                    && inputTextureLods == entity.textureLods();
        }

        private static StaticItem compute(PhysicalCubeEntity entity, SensorMaterialRegistry materials) {
            PhysicalCubeEntity mapped = SurfaceTextureMapper.ensureMapped(entity, materials);
            BodyBounds bounds = mapped.bounds();
            return new StaticItem(
                    entity.bounds(),
                    entity.rawFaces(),
                    entity.texture(),
                    entity.textureLods(),
                    mapped.texture(),
                    mapped.textureLods(),
                    Item.dominantFaceMaterials(mapped),
                    EntityFaceGeometry.of(bounds, mapped.rawFaces()),
                    bounds.center()
            );
        }
    }

    private static boolean isOccluder(PhysicalCubeEntity entity) {
        return switch (entity.type()) {
            case PHYSICAL_BODY, GLOWING_COLLISION_BOX, LOD_BLOCK -> true;
            case VOLUMETRIC_THERMAL_SOURCE -> false;
        };
    }

    public OcclusionHit hitSegment(Vec3d origin, Vec3d target, String sourceEntityId, String targetEntityId) {
        return hitSegment(origin, target, sourceEntityId, targetEntityId, null);
    }

    public OcclusionHit hitSegment(Vec3d origin, Vec3d target, Set<String> ignoredEntityIds) {
        return hitSegment(origin, target, null, null, ignoredEntityIds);
    }

    private OcclusionHit hitSegment(
            Vec3d origin,
            Vec3d target,
            String sourceEntityId,
            String targetEntityId,
            Set<String> ignoredEntityIds
    ) {
        if (items.length == 0 || !OcclusionMath.finite(origin) || !OcclusionMath.finite(target)) {
            return OcclusionHit.NONE;
        }
        double length = OcclusionMath.length(origin, target);
        if (length <= OcclusionMath.EPSILON) {
            return OcclusionHit.NONE;
        }
        HitHolder holder = HIT_HOLDER_SCRATCH.get();
        boolean pooledHolder = holder.tryAcquire(length);
        if (!pooledHolder) {
            holder = new HitHolder(length);
        }
        try {
            GridQueryScratch scratch = null;
            int gridCandidateCount = 0;
            if (items.length >= GRID_QUERY_MIN_ITEMS) {
                scratch = GRID_QUERY_SCRATCH.get();
                if (scratch.tryAcquire(buckets, items.length)) {
                    try {
                        gridCandidateCount = collectGridCandidates(origin, target, scratch);
                        if (gridCandidateCount > 0 && gridCandidateCount < items.length) {
                            queryItemIndices(
                                    items, scratch.candidates, gridCandidateCount,
                                    origin, target, sourceEntityId, targetEntityId,
                                    ignoredEntityIds, holder
                            );
                            return holder.hit == null ? OcclusionHit.NONE : holder.hit;
                        }
                    } finally {
                        scratch.release();
                    }
                }
            }
            queryNode(root, origin, target, sourceEntityId, targetEntityId, ignoredEntityIds, holder);
            return holder.hit == null ? OcclusionHit.NONE : holder.hit;
        } finally {
            if (pooledHolder) {
                holder.release();
            }
        }
    }

    public List<OcclusionHit> hitSegments(List<OcclusionSegment> segments) {
        if (segments.isEmpty()) {
            return List.of();
        }
        OcclusionHit[] hits = new OcclusionHit[segments.size()];
        for (int i = 0; i < segments.size(); i++) {
            OcclusionSegment segment = segments.get(i);
            hits[i] = hitSegment(segment.origin(), segment.target(), segment.sourceEntityId(), segment.targetEntityId());
        }
        return List.of(hits);
    }

    public Vec3d surfaceNormal(String entityId, Vec3d worldHit, Vec3d worldRayDirection) {
        SurfaceData surface = surfaceData(entityId, worldHit, worldRayDirection, 0.0);
        return surface == null ? null : surface.normal();
    }

    public SurfaceData surfaceData(
            String entityId,
            Vec3d worldHit,
            Vec3d worldRayDirection,
            double hitDistance
    ) {
        Item item = itemsById.get(entityId);
        if (item == null || worldHit == null || worldRayDirection == null) {
            return null;
        }
        BodyTransformSnapshot transform = item.transform;
        Matrix3d rotation = transform.rotationMatrix();
        Vec3d center = item.localCenter;
        double ox = worldHit.x() - transform.position().x();
        double oy = worldHit.y() - transform.position().y();
        double oz = worldHit.z() - transform.position().z();
        double localX = center.x() + rotation.m00() * ox + rotation.m10() * oy + rotation.m20() * oz;
        double localY = center.y() + rotation.m01() * ox + rotation.m11() * oy + rotation.m21() * oz;
        double localZ = center.z() + rotation.m02() * ox + rotation.m12() * oy + rotation.m22() * oz;
        double localDx = rotation.m00() * worldRayDirection.x()
                + rotation.m10() * worldRayDirection.y()
                + rotation.m20() * worldRayDirection.z();
        double localDy = rotation.m01() * worldRayDirection.x()
                + rotation.m11() * worldRayDirection.y()
                + rotation.m21() * worldRayDirection.z();
        double localDz = rotation.m02() * worldRayDirection.x()
                + rotation.m12() * worldRayDirection.y()
                + rotation.m22() * worldRayDirection.z();
        BodyBounds bounds = item.localBounds;

        if (item.faces != null) {
            // The hit position lies on an actual exposed face: report that patch's exact
            // normal, material and temperature instead of the nearest box-face texel.
            int patchIndex = item.faces.patchAt(localX, localY, localZ);
            if (patchIndex >= 0) {
                SensorFace patchFace = item.faces.patchFace(patchIndex);
                Vec3d localNormal = faceUnitNormal(patchFace);
                double alongRay = localNormal.x() * localDx
                        + localNormal.y() * localDy
                        + localNormal.z() * localDz;
                if (alongRay > 0.0) {
                    // Two-sided crossing from the back: orient the normal against the
                    // incident ray so reflection consumers get a consistent convention.
                    localNormal = new Vec3d(-localNormal.x(), -localNormal.y(), -localNormal.z());
                }
                return new SurfaceData(
                        rotation.transform(localNormal),
                        item.faces.patchMaterial(patchIndex),
                        item.faces.patchTemperature(patchIndex),
                        patchFace,
                        -1,
                        -1
                );
            }
            // No patch at the hit position (only possible for a stale pre-face hit);
            // fall through to the bounding-box face approximation below.
        }

        double[] distances = {
                Math.abs(localX - bounds.min().x()), Math.abs(localX - bounds.max().x()),
                Math.abs(localY - bounds.min().y()), Math.abs(localY - bounds.max().y()),
                Math.abs(localZ - bounds.min().z()), Math.abs(localZ - bounds.max().z())
        };
        int best = 0;
        double bestDistance = distances[0];
        for (int index = 1; index < distances.length; index++) {
            double distance = distances[index];
            if (distance < bestDistance - 1.0e-7
                    || (Math.abs(distance - bestDistance) <= 1.0e-7
                    && localAxisStrength(index, localDx, localDy, localDz)
                    > localAxisStrength(best, localDx, localDy, localDz))) {
                best = index;
                bestDistance = distance;
            }
        }
        Vec3d localNormal = switch (best) {
            case 0 -> new Vec3d(-1.0, 0.0, 0.0);
            case 1 -> new Vec3d(1.0, 0.0, 0.0);
            case 2 -> new Vec3d(0.0, -1.0, 0.0);
            case 3 -> new Vec3d(0.0, 1.0, 0.0);
            case 4 -> new Vec3d(0.0, 0.0, -1.0);
            default -> new Vec3d(0.0, 0.0, 1.0);
        };
        SensorFace face = item.face(best);
        SixFaceSignalTexture mappedTexture = hitDistance > 0.0
                ? item.entity.textureForDistance(hitDistance)
                : item.entity.texture();
        FaceSignalTexture faceTexture = mappedTexture.face(face);
        double u = switch (face) {
            case EAST, WEST -> normalized(localZ, bounds.min().z(), bounds.max().z());
            case UP, DOWN, NORTH, SOUTH -> normalized(localX, bounds.min().x(), bounds.max().x());
        };
        double v = switch (face) {
            case EAST, WEST, NORTH, SOUTH -> normalized(localY, bounds.min().y(), bounds.max().y());
            case UP, DOWN -> normalized(localZ, bounds.min().z(), bounds.max().z());
        };
        int texelU = texel(u, faceTexture.width());
        int texelV = texel(v, faceTexture.height());
        double temperatureKelvin = faceTexture.temperatureKelvinAt(texelU, texelV);
        String materialId = faceTexture.materialIdAt(texelU, texelV);
        if (materialId == null || materialId.isBlank()) {
            materialId = item.faceMaterial(best);
        }
        return new SurfaceData(
                rotation.transform(localNormal), materialId, temperatureKelvin,
                face, texelU, texelV
        );
    }

    private static double normalized(double value, double min, double max) {
        double extent = max - min;
        return extent <= OcclusionMath.EPSILON
                ? 0.5
                : Math.max(0.0, Math.min(0.999999, (value - min) / extent));
    }

    private static int texel(double normalized, int size) {
        return Math.max(0, Math.min(size - 1, (int) Math.floor(normalized * size)));
    }

    private static double localAxisStrength(int faceIndex, double dx, double dy, double dz) {
        return switch (faceIndex / 2) {
            case 0 -> Math.abs(dx);
            case 1 -> Math.abs(dy);
            default -> Math.abs(dz);
        };
    }

    public record SurfaceData(
            Vec3d normal,
            String materialId,
            double temperatureKelvin,
            SensorFace face,
            int texelU,
            int texelV
    ) {
    }

    private static LongBucketMap buildBuckets(Item[] items) {
        LongBucketMap.Builder buckets = new LongBucketMap.Builder(items.length);
        for (int itemIndex = 0; itemIndex < items.length; itemIndex++) {
            Item item = items[itemIndex];
            int minX = bucket(item.aabb.minX);
            int minY = bucket(item.aabb.minY);
            int minZ = bucket(item.aabb.minZ);
            int maxX = bucket(item.aabb.maxX);
            int maxY = bucket(item.aabb.maxY);
            int maxZ = bucket(item.aabb.maxZ);
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        buckets.add(pack(x, y, z), itemIndex);
                    }
                }
            }
        }
        return buckets.build();
    }

    private int collectGridCandidates(Vec3d origin, Vec3d target, GridQueryScratch scratch) {
        if (buckets.isEmpty()) {
            return 0;
        }
        OcclusionMath.traverseGrid(origin, target, GRID_SIZE, 0.0, 1.0, scratch);
        return scratch.candidateCount;
    }

    private static Node buildNode(List<Item> items) {
        Aabb bounds = Aabb.enclosing(items);
        if (items.size() <= LEAF_SIZE) {
            return new Node(bounds, null, null, List.copyOf(items));
        }
        int axis = bounds.longestAxis();
        items.sort(Comparator.comparingDouble(item -> item.aabb.center(axis)));
        int mid = items.size() / 2;
        Node left = buildNode(new ArrayList<>(items.subList(0, mid)));
        Node right = buildNode(new ArrayList<>(items.subList(mid, items.size())));
        return new Node(bounds, left, right, List.of());
    }

    private static void queryNode(
            Node node,
            Vec3d origin,
            Vec3d target,
            String sourceEntityId,
            String targetEntityId,
            Set<String> ignoredEntityIds,
            HitHolder holder
    ) {
        if (node == null) {
            return;
        }
        double nodeEntry = node.aabb.intersectTMin(origin, target);
        if (Double.isNaN(nodeEntry) || nodeEntry * holder.length >= holder.bestDistance) {
            return;
        }
        if (node.leaf()) {
            queryItems(node.items, origin, target, sourceEntityId, targetEntityId, ignoredEntityIds, holder);
            return;
        }
        double leftEntry = node.left.aabb.intersectTMin(origin, target);
        double rightEntry = node.right.aabb.intersectTMin(origin, target);
        if (!Double.isNaN(leftEntry) && (Double.isNaN(rightEntry) || leftEntry <= rightEntry)) {
            queryNode(node.left, origin, target, sourceEntityId, targetEntityId, ignoredEntityIds, holder);
            queryNode(node.right, origin, target, sourceEntityId, targetEntityId, ignoredEntityIds, holder);
        } else {
            queryNode(node.right, origin, target, sourceEntityId, targetEntityId, ignoredEntityIds, holder);
            queryNode(node.left, origin, target, sourceEntityId, targetEntityId, ignoredEntityIds, holder);
        }
    }

    private static void queryItemIndices(
            Item[] items,
            int[] itemIndices,
            int itemCount,
            Vec3d origin,
            Vec3d target,
            String sourceEntityId,
            String targetEntityId,
            Set<String> ignoredEntityIds,
            HitHolder holder
    ) {
        for (int index = 0; index < itemCount; index++) {
            queryItem(
                    items[itemIndices[index]], origin, target,
                    sourceEntityId, targetEntityId, ignoredEntityIds, holder
            );
        }
    }

    private static void queryItems(
            List<Item> items,
            Vec3d origin,
            Vec3d target,
            String sourceEntityId,
            String targetEntityId,
            Set<String> ignoredEntityIds,
            HitHolder holder
    ) {
        for (Item item : items) {
            queryItem(item, origin, target, sourceEntityId, targetEntityId, ignoredEntityIds, holder);
        }
    }

    private static void queryItem(
            Item item,
            Vec3d origin,
            Vec3d target,
            String sourceEntityId,
            String targetEntityId,
            Set<String> ignoredEntityIds,
            HitHolder holder
    ) {
        if (sameId(item.entityId, sourceEntityId)
                || sameId(item.entityId, targetEntityId)
                || ignored(ignoredEntityIds, item.entityId)) {
            return;
        }
        double aabbEntry = item.aabb.intersectTMin(origin, target);
        if (Double.isNaN(aabbEntry) || aabbEntry * holder.length >= holder.bestDistance) {
            return;
        }
        // Transform the segment into the entity's local (block-coordinate) frame once; both
        // the bounding-box range test and the face arbitration below work in this frame.
        BodyTransformSnapshot transform = item.transform;
        Matrix3d rotation = transform.rotationMatrix();
        Vec3d position = transform.position();
        Vec3d center = item.localCenter;
        double oX = origin.x() - position.x();
        double oY = origin.y() - position.y();
        double oZ = origin.z() - position.z();
        double tX = target.x() - position.x();
        double tY = target.y() - position.y();
        double tZ = target.z() - position.z();
        double localOx = center.x() + rotation.m00() * oX + rotation.m10() * oY + rotation.m20() * oZ;
        double localOy = center.y() + rotation.m01() * oX + rotation.m11() * oY + rotation.m21() * oZ;
        double localOz = center.z() + rotation.m02() * oX + rotation.m12() * oY + rotation.m22() * oZ;
        double localTx = center.x() + rotation.m00() * tX + rotation.m10() * tY + rotation.m20() * tZ;
        double localTy = center.y() + rotation.m01() * tX + rotation.m11() * tY + rotation.m21() * tZ;
        double localTz = center.z() + rotation.m02() * tX + rotation.m12() * tY + rotation.m22() * tZ;
        BodyBounds bounds = item.localBounds;
        double[] range = holder.obbRange;
        if (!OcclusionMath.intersectSegmentAabb(
                localOx, localOy, localOz,
                localTx, localTy, localTz,
                bounds.min().x(),
                bounds.min().y(),
                bounds.min().z(),
                bounds.max().x(),
                bounds.max().y(),
                bounds.max().z(),
                range
        )) {
            return;
        }
        double distance = Math.max(0.0, range[0] * holder.length);
        if (distance <= OcclusionMath.EPSILON) {
            // A ray originating inside the bounding box does not collide with the entity on
            // the way out (legacy semantics kept; self-exclusion belongs to filters).
            return;
        }
        if (item.faces != null) {
            // Face-level arbitration: the ray must cross an actual exposed face (including
            // its depth inset), not just the oriented bounding box. Regions of the box that
            // contain no blocks stay clear, so aim lines passing over a bow slope or through
            // a superstructure gap are no longer reported as blocked.
            double tFace = item.faces.hitTMin(
                    localOx, localOy, localOz,
                    localTx, localTy, localTz,
                    Math.max(0.0, range[0]),
                    range[1],
                    holder.bestDistance / holder.length
            );
            if (Double.isNaN(tFace)) {
                return;
            }
            // Endpoint-tolerant hits may land a hair beyond the segment (probe endpoints sit
            // exactly on face planes); clamp the recorded distance to the segment itself.
            distance = Math.min(tFace, 1.0) * holder.length;
            if (distance <= OcclusionMath.EPSILON) {
                return;
            }
        }
        if (distance < holder.bestDistance) {
            holder.bestDistance = distance;
            holder.hit = new OcclusionHit(OccluderType.PHYSICAL_ENTITY, item.entityId, distance);
        }
    }

    private static Vec3d faceUnitNormal(SensorFace face) {
        return switch (face) {
            case EAST -> new Vec3d(1.0, 0.0, 0.0);
            case WEST -> new Vec3d(-1.0, 0.0, 0.0);
            case UP -> new Vec3d(0.0, 1.0, 0.0);
            case DOWN -> new Vec3d(0.0, -1.0, 0.0);
            case SOUTH -> new Vec3d(0.0, 0.0, 1.0);
            case NORTH -> new Vec3d(0.0, 0.0, -1.0);
        };
    }

    private static boolean sameId(String left, String right) {
        return right != null && right.equals(left);
    }

    private static boolean ignored(Set<String> ignoredEntityIds, String entityId) {
        return ignoredEntityIds != null && ignoredEntityIds.contains(entityId);
    }

    private static int bucket(double value) {
        return (int) Math.floor(value / GRID_SIZE);
    }

    private static long pack(int x, int y, int z) {
        return (((long) x) & 0x1fffffL) << 42
                | ((((long) y) & 0x1fffffL) << 21)
                | (((long) z) & 0x1fffffL);
    }

    private record Node(Aabb aabb, Node left, Node right, List<Item> items) {
        boolean leaf() {
            return left == null && right == null;
        }
    }

    private record Item(
            PhysicalCubeEntity entity,
            String entityId,
            BodyBounds localBounds,
            Vec3d localCenter,
            BodyTransformSnapshot transform,
            Aabb aabb,
            String[] faceMaterials,
            EntityFaceGeometry faces
    ) {
        static Item from(PhysicalCubeEntity entity) {
            BodyBounds bounds = entity.bounds();
            Vec3d center = bounds.center();
            BodyTransformSnapshot transform = entity.transform();
            Aabb aabb = worldAabb(bounds, center, transform);
            return new Item(
                    entity, entity.entityId(), bounds, center, transform, aabb,
                    dominantFaceMaterials(entity),
                    EntityFaceGeometry.of(bounds, entity.rawFaces())
            );
        }

        /**
         * Cache-aware construction. The uncached path (cache == null) reproduces the
         * legacy behaviour exactly: ensureMapped, then derive everything from the mapped
         * entity. The cached path reuses the mapped texture/materials/geometry for the
         * same static-reference identity and re-derives only the pose-dependent parts.
         */
        static Item from(PhysicalCubeEntity entity, SensorMaterialRegistry materials, ItemCache cache) {
            if (cache == null) {
                return from(SurfaceTextureMapper.ensureMapped(entity, materials));
            }
            StaticItem staticItem = cache.staticItem(entity, materials);
            BodyTransformSnapshot transform = entity.transform();
            PhysicalCubeEntity mapped = new PhysicalCubeEntity(
                    entity.entityId(), entity.type(), entity.bounds(), transform,
                    staticItem.mappedTexture, entity.rawFaces(), staticItem.mappedTextureLods
            );
            return new Item(
                    mapped, entity.entityId(), entity.bounds(), staticItem.center, transform,
                    worldAabb(entity.bounds(), staticItem.center, transform),
                    staticItem.faceMaterials, staticItem.faces
            );
        }

        String faceMaterial(int localFaceIndex) {
            if (localFaceIndex < 0 || localFaceIndex >= faceMaterials.length) {
                return SensorMaterialProfile.DEFAULT_ID;
            }
            return faceMaterials[localFaceIndex];
        }

        SensorFace face(int localFaceIndex) {
            return switch (localFaceIndex) {
                case 0 -> SensorFace.WEST;
                case 1 -> SensorFace.EAST;
                case 2 -> SensorFace.DOWN;
                case 3 -> SensorFace.UP;
                case 4 -> SensorFace.NORTH;
                default -> SensorFace.SOUTH;
            };
        }

        private static String[] dominantFaceMaterials(PhysicalCubeEntity entity) {
            String[] result = new String[6];
            for (SensorFace face : SensorFace.values()) {
                result[localFaceIndex(face)] = entity.texture().face(face).dominantMaterialId();
            }
            return result;
        }

        private static int localFaceIndex(SensorFace face) {
            return switch (face) {
                case WEST -> 0;
                case EAST -> 1;
                case DOWN -> 2;
                case UP -> 3;
                case NORTH -> 4;
                case SOUTH -> 5;
            };
        }

        private static Aabb worldAabb(BodyBounds bounds, Vec3d localCenter, BodyTransformSnapshot transform) {
            AabbBuilder builder = new AabbBuilder();
            for (int xi = 0; xi < 2; xi++) {
                double x = xi == 0 ? bounds.min().x() : bounds.max().x();
                for (int yi = 0; yi < 2; yi++) {
                    double y = yi == 0 ? bounds.min().y() : bounds.max().y();
                    for (int zi = 0; zi < 2; zi++) {
                        double z = zi == 0 ? bounds.min().z() : bounds.max().z();
                        Vec3d relative = new Vec3d(x - localCenter.x(), y - localCenter.y(), z - localCenter.z());
                        Vec3d rotated = transform.rotationMatrix().transform(relative);
                        builder.add(new Vec3d(
                                transform.position().x() + rotated.x(),
                                transform.position().y() + rotated.y(),
                                transform.position().z() + rotated.z()
                        ));
                    }
                }
            }
            return builder.build();
        }
    }

    private record Aabb(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        static Aabb enclosing(List<Item> items) {
            AabbBuilder builder = new AabbBuilder();
            for (Item item : items) {
                builder.add(item.aabb);
            }
            return builder.build();
        }

        double intersectTMin(Vec3d origin, Vec3d target) {
            return OcclusionMath.intersectSegmentAabbTMin(origin, target, minX, minY, minZ, maxX, maxY, maxZ);
        }

        double center(int axis) {
            return switch (axis) {
                case 0 -> (minX + maxX) * 0.5;
                case 1 -> (minY + maxY) * 0.5;
                default -> (minZ + maxZ) * 0.5;
            };
        }

        int longestAxis() {
            double sizeX = maxX - minX;
            double sizeY = maxY - minY;
            double sizeZ = maxZ - minZ;
            if (sizeX >= sizeY && sizeX >= sizeZ) {
                return 0;
            }
            return sizeY >= sizeZ ? 1 : 2;
        }
    }

    private static final class AabbBuilder {
        private double minX = Double.POSITIVE_INFINITY;
        private double minY = Double.POSITIVE_INFINITY;
        private double minZ = Double.POSITIVE_INFINITY;
        private double maxX = Double.NEGATIVE_INFINITY;
        private double maxY = Double.NEGATIVE_INFINITY;
        private double maxZ = Double.NEGATIVE_INFINITY;

        void add(Vec3d point) {
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            minZ = Math.min(minZ, point.z());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
            maxZ = Math.max(maxZ, point.z());
        }

        void add(Aabb aabb) {
            minX = Math.min(minX, aabb.minX);
            minY = Math.min(minY, aabb.minY);
            minZ = Math.min(minZ, aabb.minZ);
            maxX = Math.max(maxX, aabb.maxX);
            maxY = Math.max(maxY, aabb.maxY);
            maxZ = Math.max(maxZ, aabb.maxZ);
        }

        Aabb build() {
            return new Aabb(minX, minY, minZ, maxX, maxY, maxZ);
        }
    }

    private static final class HitHolder {
        private final double[] obbRange = new double[2];
        private double length;
        private double bestDistance = Double.POSITIVE_INFINITY;
        private OcclusionHit hit;
        private boolean inUse;

        HitHolder() {
        }

        HitHolder(double length) {
            this.length = length;
        }

        boolean tryAcquire(double length) {
            if (inUse) {
                return false;
            }
            this.length = length;
            this.bestDistance = Double.POSITIVE_INFINITY;
            this.hit = null;
            this.inUse = true;
            return true;
        }

        void release() {
            length = 0.0;
            bestDistance = Double.POSITIVE_INFINITY;
            hit = null;
            inUse = false;
        }
    }

    private static final class GridQueryScratch implements OcclusionMath.GridVisitor {
        private static final int INITIAL_CANDIDATE_CAPACITY = 32;
        private static final int INITIAL_HASH_CAPACITY = 32;
        private static final double HASH_LOAD_FACTOR = 0.65;

        private LongBucketMap buckets;
        private int[] candidates = new int[0];
        private int[] directSeenEpoch = new int[0];
        private int directEpoch;
        private int[] hashKeys = new int[0];
        private int[] hashEpochs = new int[0];
        private int hashEpoch;
        private int hashMask;
        private int hashResizeThreshold;
        private int hashSize;
        private int candidateCount;
        private boolean directSeen;
        private boolean inUse;

        boolean tryAcquire(LongBucketMap buckets, int itemCount) {
            if (inUse) {
                return false;
            }
            boolean useDirectSeen = itemCount <= DIRECT_SEEN_MAX_ITEMS;
            if (useDirectSeen) {
                if (directSeenEpoch.length < itemCount) {
                    directSeenEpoch = Arrays.copyOf(directSeenEpoch, itemCount);
                }
                directEpoch = nextEpoch(directSeenEpoch, directEpoch);
            } else {
                ensureInitialHashCapacity();
                hashEpoch = nextEpoch(hashEpochs, hashEpoch);
                hashSize = 0;
            }
            this.buckets = buckets;
            directSeen = useDirectSeen;
            candidateCount = 0;
            inUse = true;
            return true;
        }

        void release() {
            buckets = null;
            candidateCount = 0;
            inUse = false;
        }

        @Override
        public boolean visit(int x, int y, int z, double tEnter) {
            int[] bucketItems = buckets.get(pack(x, y, z));
            if (bucketItems == null) {
                return false;
            }
            for (int itemIndex : bucketItems) {
                if (markSeen(itemIndex)) {
                    appendCandidate(itemIndex);
                }
            }
            return false;
        }

        private boolean markSeen(int itemIndex) {
            if (directSeen) {
                if (directSeenEpoch[itemIndex] == directEpoch) {
                    return false;
                }
                directSeenEpoch[itemIndex] = directEpoch;
                return true;
            }

            int slot = findHashSlot(itemIndex);
            if (hashEpochs[slot] == hashEpoch) {
                return false;
            }
            if (hashSize + 1 > hashResizeThreshold) {
                growHash();
                slot = findHashSlot(itemIndex);
            }
            hashEpochs[slot] = hashEpoch;
            hashKeys[slot] = itemIndex;
            hashSize++;
            return true;
        }

        private int findHashSlot(int itemIndex) {
            int slot = mix(itemIndex) & hashMask;
            while (hashEpochs[slot] == hashEpoch && hashKeys[slot] != itemIndex) {
                slot = (slot + 1) & hashMask;
            }
            return slot;
        }

        private void appendCandidate(int itemIndex) {
            if (candidateCount == candidates.length) {
                int capacity = candidates.length == 0
                        ? INITIAL_CANDIDATE_CAPACITY
                        : doubledCapacity(candidates.length, "dynamic occlusion candidate list");
                candidates = Arrays.copyOf(candidates, capacity);
            }
            candidates[candidateCount++] = itemIndex;
        }

        private void ensureInitialHashCapacity() {
            if (hashKeys.length == 0) {
                replaceHashTable(INITIAL_HASH_CAPACITY);
            }
        }

        private void growHash() {
            int capacity = doubledCapacity(hashKeys.length, "dynamic occlusion candidate hash");
            replaceHashTable(capacity);
            hashEpoch = 1;
            hashSize = 0;
            for (int index = 0; index < candidateCount; index++) {
                int itemIndex = candidates[index];
                int slot = findHashSlot(itemIndex);
                hashEpochs[slot] = hashEpoch;
                hashKeys[slot] = itemIndex;
                hashSize++;
            }
        }

        private void replaceHashTable(int capacity) {
            hashKeys = new int[capacity];
            hashEpochs = new int[capacity];
            hashMask = capacity - 1;
            hashResizeThreshold = Math.max(1, (int) Math.floor(capacity * HASH_LOAD_FACTOR));
        }

        private static int nextEpoch(int[] epochs, int epoch) {
            if (epoch == Integer.MAX_VALUE) {
                Arrays.fill(epochs, 0);
                return 1;
            }
            return epoch + 1;
        }

        private static int doubledCapacity(int capacity, String description) {
            int doubled = capacity << 1;
            if (doubled <= 0) {
                throw new IllegalStateException(description + " is too large");
            }
            return doubled;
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

        boolean isEmpty() {
            return size == 0;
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

            void add(long key, int itemIndex) {
                int slot = findSlot(key);
                if (occupied[slot]) {
                    values[slot].add(itemIndex);
                    return;
                }
                if (size + 1 > resizeThreshold) {
                    resize();
                    slot = findSlot(key);
                }
                occupied[slot] = true;
                keys[slot] = key;
                values[slot] = new IntBucket();
                values[slot].add(itemIndex);
                size++;
            }

            LongBucketMap build() {
                if (size == 0) {
                    return LongBucketMap.empty();
                }
                int[][] copiedValues = new int[values.length][];
                for (int slot = 0; slot < values.length; slot++) {
                    if (occupied[slot]) {
                        copiedValues[slot] = values[slot].toArray();
                    }
                }
                return new LongBucketMap(keys, occupied, copiedValues, size);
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
                int capacity = oldKeys.length << 1;
                if (capacity <= 0) {
                    throw new IllegalStateException("dynamic occlusion bucket map is too large");
                }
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
                long required = Math.max(4L, (long) Math.ceil(expectedSize / LOAD_FACTOR));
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
        private int[] values = new int[4];
        private int size;

        void add(int value) {
            if (size == values.length) {
                values = Arrays.copyOf(values, values.length << 1);
            }
            values[size++] = value;
        }

        int[] toArray() {
            return Arrays.copyOf(values, size);
        }
    }
}
