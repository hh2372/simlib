package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.OcclusionHit;
import com.verr1.simlib.core.world.FlatHeightField;
import com.verr1.simlib.core.world.LodTerrainSnapshot;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Head-to-head raycast benchmark: SimLib {@link HybridTerrainIndex} (64m/16m/2m
 * three-level heightfield DDA) vs a faithful standalone port of Shaolib's
 * {@code LodRaycastAPI} block DDA (Minecraft {@code Level.clip} BlockTraverser
 * copy) running over the same 1m terrain grid.
 *
 * <p>Modeling notes (Shaolib side): the DDA traversal itself is ported verbatim
 * (including the -1e-7 endpoint epsilons). Per-step block-state cost is modeled
 * with an open-addressing chunk hash table, the same structure Minecraft's chunk
 * map uses. Provider variants differ only in how many chunk lookups one step
 * performs, matching the decompiled code:
 * <ul>
 *   <li>ACTUAL — {@code getBlockState} + {@code getFluidState} (2 lookups/step)</li>
 *   <li>ACTUAL_OR_CACHED — the default provider for ServerLevel (5 lookups/step:
 *       3× chunk-loaded checks + 2 block reads)</li>
 *   <li>SPARSE_STEP_1 — the approximate 1m fixed-step sampler with block dedup</li>
 * </ul>
 * Real Minecraft per-step cost is somewhat higher (palette indirection, shape
 * caches), so these numbers are an optimistic lower bound for Shaolib. Water is
 * air for both sides (Shaolib includeFluids=false; SimLib FLUID cells do not
 * occlude). Ships/Valkyrien hulls are out of scope on both sides.
 */
public final class RaycastComparisonBenchmark {
    private static final int EXTENT_HALF = 1024;                 // terrain square [-1024, 1024]
    private static final double OPAQUE_THRESHOLD = 0.5;
    private static final int DEFAULT_RAYS_PER_SCENARIO = 10_000;
    private static final int DEFAULT_WARMUP_PASSES = 3;
    private static final int DEFAULT_MEASURED_PASSES = 7;

    private RaycastComparisonBenchmark() {
    }

    public static void main(String[] args) throws Exception {
        int raysPerScenario = DEFAULT_RAYS_PER_SCENARIO;
        int warmupPasses = DEFAULT_WARMUP_PASSES;
        int measuredPasses = DEFAULT_MEASURED_PASSES;
        long seed = 20260825L;
        for (int i = 0; i < args.length; i++) {
            String[] parts = args[i].split("=", 2);
            String name = parts.length == 2 ? parts[0] : args[i];
            String value = parts.length == 2 ? parts[1] : (i + 1 < args.length ? args[++i] : "");
            switch (name) {
                case "--rays" -> raysPerScenario = Integer.parseInt(value);
                case "--warmup" -> warmupPasses = Integer.parseInt(value);
                case "--passes" -> measuredPasses = Integer.parseInt(value);
                case "--seed" -> seed = Long.parseLong(value);
                default -> {
                    System.err.println("unknown arg " + args[i]);
                    System.exit(2);
                }
            }
        }

        long t0 = System.nanoTime();
        Terrain terrain = Terrain.build();
        List<Ray> rays = buildRays(new Random(seed), raysPerScenario);
        long buildNanos = System.nanoTime() - t0;
        System.out.println("SimLib HybridTerrainIndex vs Shaolib LodRaycastAPI (block DDA)");
        System.out.println("terrainExtent=" + (EXTENT_HALF * 2) + "m landRadius=640m ridgeHeight~120m"
                + " shaolibChunks=" + terrain.grid.chunkCount
                + " simlibCells=" + terrain.cells.size()
                + " rays=" + rays.size()
                + " buildMs=" + format(buildNanos / 1_000_000.0));
        System.out.println("shaolib step-cost model: ACTUAL=2 chunk lookups/step, ACTUAL_OR_CACHED=5,"
                + " SPARSE_STEP_1=1m sampling; real MC adds palette/shape indirection");
        System.out.println();

        // sanity: report agreement between Shaolib ACTUAL and SimLib on the same rays
        int scenarioSize = rays.size() / 4;
        String[] scenarioNames = {"sea-ships", "air-to-surface", "ridge-grazing", "random-3d"};
        for (int s = 0; s < 4; s++) {
            List<Ray> slice = rays.subList(s * scenarioSize, Math.min(rays.size(), (s + 1) * scenarioSize));
            Agreement a = measureAgreement(terrain.index, terrain.grid, slice);
            System.out.println("agreement[" + scenarioNames[s] + "] blockedAgree=" + percent(a.blockedAgree)
                    + " bothHit=" + percent(a.bothHitRate)
                    + " distWithin5m(ofBothHit)=" + percent(a.bothHitDistWithin5m));
        }
        Agreement agreement = measureAgreement(terrain.index, terrain.grid, rays);
        System.out.println("agreement(all) blockedAgree=" + percent(agreement.blockedAgree)
                + " bothHit=" + percent(agreement.bothHitRate)
                + " distWithin5m(ofBothHit)=" + percent(agreement.bothHitDistWithin5m));
        System.out.println();

        runVariant("simlib.hitSegment", rays, measuredPasses, warmupPasses, (ray) -> {
            OcclusionHit hit = terrain.index.hitSegment(ray.origin, ray.target, OPAQUE_THRESHOLD);
            return new Outcome(hit.blocked(), hit.hitDistance(), 0);
        });

        // Exercise the production page tree, including residency tracking.
        var path = java.nio.file.Files.createTempDirectory("simlib-ray-");
        try (var engine = LodWorldEngine.create(path)) {
            var pages = engine.openTerrain("bench",null);
            for (int cx = -64; cx < 64; cx++) for (int cz = -64; cz < 64; cz++) {
                List<LodTerrainSnapshot.Section> sections = new ArrayList<>();
                int ci = terrain.grid.chunkIndex(cx*16,cz*16);
                for (int y=0; y<256; y+=16) {
                    byte[] bytes = new byte[4096];
                    boolean any = false;
                    for (int i=0; i<256; i++) {
                        int height = terrain.grid.chunks[ci][i];
                        for (int j=0; j<16 && j+y<height; j++) {
                            bytes[i+256*j]=1;
                            any = true;
                        }
                    }
                    if (!any) break;
                    sections.add(new LodTerrainSnapshot.Section(y/16,bytes));
                }
                engine.putTerrainChunkSnapshot(new LodTerrainSnapshot.Chunk("bench",cx,cz,0,256,sections));
            }
            pages.flushWrites();
            HybridTerrainIndex precise = pages.queryIndex();
            Agreement exact = measureAgreement(precise,terrain.grid,rays);
            System.out.println("v3 agreement="+exact+" diagnostics="+pages.diagnostics());
            runVariant("simlib.voxel1m", rays, measuredPasses, warmupPasses, ray -> {
                OcclusionHit hit = precise.hitSegment(ray.origin, ray.target, OPAQUE_THRESHOLD);
                if (!hit.terrainComplete()) throw new AssertionError("incomplete terrain");
                return new Outcome(hit.blocked(),hit.hitDistance(),0);
            });
            System.out.println("after warm queries="+pages.diagnostics());
        }

        runVariant("shaolib.ACTUAL", rays, measuredPasses, warmupPasses, (ray) -> {
            double[] r = ShaolibPort.raycast(terrain.grid, ray, ShaolibPort.Variant.ACTUAL);
            return new Outcome(Double.isFinite(r[0]), r[0], (int) r[1]);
        });

        runVariant("shaolib.ACTUAL_OR_CACHED", rays, measuredPasses, warmupPasses, (ray) -> {
            double[] r = ShaolibPort.raycast(terrain.grid, ray, ShaolibPort.Variant.ACTUAL_OR_CACHED);
            return new Outcome(Double.isFinite(r[0]), r[0], (int) r[1]);
        });

        runVariant("shaolib.SPARSE_STEP_1", rays, measuredPasses, warmupPasses, (ray) -> {
            double[] r = ShaolibPort.raycast(terrain.grid, ray, ShaolibPort.Variant.SPARSE_STEP_1);
            return new Outcome(Double.isFinite(r[0]), r[0], (int) r[1]);
        });
    }

    private static void runVariant(
            String name,
            List<Ray> rays,
            int measuredPasses,
            int warmupPasses,
            RayFn fn
    ) {
        for (int i = 0; i < warmupPasses; i++) {
            runPass(rays, fn);
        }
        long[] perRayNanos = new long[rays.size()];
        long hitCount = 0;
        long stepSum = 0;
        long[][] passNanos = new long[measuredPasses][];
        for (int pass = 0; pass < measuredPasses; pass++) {
            long passStart = System.nanoTime();
            for (int i = 0; i < rays.size(); i++) {
                long r0 = System.nanoTime();
                Outcome out = fn.apply(rays.get(i));
                perRayNanos[i] = System.nanoTime() - r0;
                if (out.blocked) {
                    hitCount++;
                }
                stepSum += out.steps;
            }
            passNanos[pass] = new long[]{System.nanoTime() - passStart};
        }
        long[] sorted = perRayNanos.clone();
        Arrays.sort(sorted);
        double avgNs = avg(perRayNanos);
        double p50 = sorted[sorted.length / 2];
        double p95 = sorted[(int) (sorted.length * 0.95)];
        double totalNs = 0;
        for (long[] pass : passNanos) {
            totalNs += pass[0];
        }
        double totalMs = totalNs / 1_000_000.0;
        double raysPerSecond = (double) rays.size() * measuredPasses / (totalNs / 1e9);
        System.out.println("variant=" + name
                + " avgNs=" + format(avgNs)
                + " p50Ns=" + format(p50)
                + " p95Ns=" + format(p95)
                + " p99Ns=" + sorted[(int)(sorted.length*0.99)]
                + " hitRate=" + percent((double) hitCount / (rays.size() * measuredPasses))
                + " avgSteps=" + (stepSum == 0 ? "-" : format((double) stepSum / (rays.size() * measuredPasses)))
                + " raysPerSecond=" + format(raysPerSecond)
                + " totalMs=" + format(totalMs));
    }

    private static long runPass(List<Ray> rays, RayFn fn) {
        long started = System.nanoTime();
        for (Ray ray : rays) {
            fn.apply(ray);
        }
        return System.nanoTime() - started;
    }

    private static Agreement measureAgreement(HybridTerrainIndex index, BlockGrid grid, List<Ray> rays) {
        int blockedAgree = 0;
        int bothHit = 0;
        int distWithin5m = 0;
        for (Ray ray : rays) {
            OcclusionHit hit = index.hitSegment(ray.origin, ray.target, OPAQUE_THRESHOLD);
            double[] r = ShaolibPort.raycast(grid, ray, ShaolibPort.Variant.ACTUAL);
            boolean simlibBlocked = hit.blocked();
            boolean shaolibBlocked = Double.isFinite(r[0]);
            if (simlibBlocked == shaolibBlocked) {
                blockedAgree++;
            }
            if (simlibBlocked && shaolibBlocked) {
                bothHit++;
                if (Math.abs(hit.hitDistance() - r[0]) <= 5.0) {
                    distWithin5m++;
                }
            }
        }
        return new Agreement(
                (double) blockedAgree / rays.size(),
                (double) bothHit / rays.size(),
                bothHit == 0 ? 1.0 : (double) distWithin5m / bothHit
        );
    }

    private static List<Ray> buildRays(Random random, int perScenario) {
        List<Ray> rays = new ArrayList<>(perScenario * 4);
        addScenario(rays, random, perScenario, "sea-ships", random2 -> seaShipRay(random2));
        addScenario(rays, random, perScenario, "air-to-surface", random2 -> airToSurfaceRay(random2));
        addScenario(rays, random, perScenario, "ridge-grazing", random2 -> ridgeGrazingRay(random2));
        addScenario(rays, random, perScenario, "random-3d", random2 -> randomRay(random2));
        return List.copyOf(rays);
    }

    private static void addScenario(List<Ray> out, Random random, int count, String name, RayGen gen) {
        int added = 0;
        int attempts = 0;
        while (added < count && attempts < count * 200) {
            attempts++;
            Ray ray = gen.make(random);
            if (ray == null) {
                continue;
            }
            out.add(ray);
            added++;
        }
        System.out.println("scenario=" + name + " rays=" + added + " (after " + attempts + " attempts)");
    }

    /** Ships on the sea around the land circle, mutually visible LOS over water/coast. */
    private static Ray seaShipRay(Random random) {
        double a1 = random.nextDouble() * Math.PI * 2;
        double a2 = random.nextDouble() * Math.PI * 2;
        double r1 = 730 + random.nextDouble() * 230;
        double r2 = 730 + random.nextDouble() * 230;
        Vec3d o = new Vec3d(Math.cos(a1) * r1, 3.0 + random.nextDouble() * 4.0, Math.sin(a1) * r1);
        Vec3d t = new Vec3d(Math.cos(a2) * r2, 3.0 + random.nextDouble() * 4.0, Math.sin(a2) * r2);
        return valid(o, t, 400, 2400);
    }

    /** Airborne sensor looking down at surface targets. */
    private static Ray airToSurfaceRay(Random random) {
        double a = random.nextDouble() * Math.PI * 2;
        double r = Math.sqrt(random.nextDouble()) * 500;
        Vec3d o = new Vec3d(Math.cos(a) * r, 70 + random.nextDouble() * 120, Math.sin(a) * r);
        double a2 = random.nextDouble() * Math.PI * 2;
        double r2 = 100 + random.nextDouble() * 800;
        Vec3d t = new Vec3d(Math.cos(a2) * r2, 2 + random.nextDouble() * 16, Math.sin(a2) * r2);
        return valid(o, t, 600, 2400);
    }

    /** Sensor on a hilltop looking down to the sea across the ridge. */
    private static Ray ridgeGrazingRay(Random random) {
        double x = (random.nextDouble() * 2 - 1) * 640;
        double z = (random.nextDouble() * 2 - 1) * 640;
        int h = Terrain.heightAt((int) x, (int) z);
        if (h < 20) {
            return null;
        }
        Vec3d o = new Vec3d(x, h + 10 + random.nextDouble() * 25, z);
        double a2 = random.nextDouble() * Math.PI * 2;
        double r2 = 500 + random.nextDouble() * 900;
        Vec3d t = new Vec3d(Math.cos(a2) * r2, 2 + random.nextDouble() * 4, Math.sin(a2) * r2);
        return valid(o, t, 300, 2400);
    }

    /** Fully random 3D rays inside the grid; origins stay above the terrain surface. */
    private static Ray randomRay(Random random) {
        for (int attempt = 0; attempt < 64; attempt++) {
            double x = random.nextDouble() * EXTENT_HALF * 2 - EXTENT_HALF;
            double z = random.nextDouble() * EXTENT_HALF * 2 - EXTENT_HALF;
            double y = 2 + random.nextDouble() * 150;
            if (y <= Terrain.heightAt((int) x, (int) z) + 2.0) {
                continue;
            }
            Vec3d o = new Vec3d(x, y, z);
            double a = random.nextDouble() * Math.PI * 2;
            double e = (random.nextDouble() - 0.5) * Math.PI;
            double len = 150 + random.nextDouble() * 1450;
            double dx = Math.cos(e) * Math.cos(a);
            double dy = Math.sin(e);
            double dz = Math.cos(e) * Math.sin(a);
            Vec3d t = new Vec3d(o.x() + dx * len, o.y() + dy * len, o.z() + dz * len);
            if (Math.abs(t.x()) > EXTENT_HALF - 24 || Math.abs(t.z()) > EXTENT_HALF - 24 || t.y() < 0 || t.y() > 260) {
                continue;
            }
            return new Ray(o, t);
        }
        return null;
    }

    private static Ray valid(Vec3d o, Vec3d t, double minLen, double maxLen) {
        double len = length(o, t);
        if (len < minLen || len > maxLen) {
            return null;
        }
        if (Math.abs(o.x()) > EXTENT_HALF - 24 || Math.abs(o.z()) > EXTENT_HALF - 24
                || Math.abs(t.x()) > EXTENT_HALF - 24 || Math.abs(t.z()) > EXTENT_HALF - 24) {
            return null;
        }
        if (o.y() < 0 || o.y() > 260 || t.y() < 0 || t.y() > 260) {
            return null;
        }
        return new Ray(o, t);
    }

    private static double avg(long[] values) {
        double sum = 0;
        for (long v : values) {
            sum += v;
        }
        return sum / values.length;
    }

    private static double length(Vec3d o, Vec3d t) {
        double dx = t.x() - o.x();
        double dy = t.y() - o.y();
        double dz = t.z() - o.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double length(double ox, double oy, double oz, double tx, double ty, double tz) {
        double dx = tx - ox;
        double dy = ty - oy;
        double dz = tz - oz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String percent(double value) {
        return String.format(Locale.ROOT, "%.1f%%", value * 100.0);
    }

    private record Ray(Vec3d origin, Vec3d target) {
    }

    private record Outcome(boolean blocked, double hitDistance, int steps) {
    }

    private record Agreement(double blockedAgree, double bothHitRate, double bothHitDistWithin5m) {
    }

    private interface RayFn {
        Outcome apply(Ray ray);
    }

    private interface RayGen {
        Ray make(Random random);
    }

    /**
     * Shared 1m terrain for both sides. Shaolib's {@link BlockGrid} stores per-1m
     * block heights in a chunk hash table; SimLib's heightfield is built from 4m
     * SOLID cells covering the same terrain.
     */
    private static final class Terrain {
        final BlockGrid grid;
        final List<LodTerrainCell> cells;
        final HybridTerrainIndex index;

        private Terrain(BlockGrid grid, List<LodTerrainCell> cells, HybridTerrainIndex index) {
            this.grid = grid;
            this.cells = cells;
            this.index = index;
        }

        static Terrain build() {
            BlockGrid grid = BlockGrid.build();
            List<LodTerrainCell> cells = new ArrayList<>();
            int halfCells = EXTENT_HALF / LodTerrainChunk.DEFAULT_CELL_SIZE;
            for (int cx = -halfCells; cx < halfCells; cx++) {
                for (int cz = -halfCells; cz < halfCells; cz++) {
                    // per-2m-subcolumn max height inside this 4m cell column
                    int[] subH = new int[4];
                    int maxH = 0;
                    for (int sx = 0; sx < 2; sx++) {
                        for (int sz = 0; sz < 2; sz++) {
                            int h = 0;
                            for (int dx = 0; dx < 2; dx++) {
                                for (int dz = 0; dz < 2; dz++) {
                                    h = Math.max(h, heightAt(cx * 4 + sx * 2 + dx, cz * 4 + sz * 2 + dz));
                                }
                            }
                            subH[sx + sz * 2] = h;
                            maxH = Math.max(maxH, h);
                        }
                    }
                    if (maxH <= 0) {
                        continue;
                    }
                    int cellCount = (maxH + 3) / 4;
                    for (int cy = 0; cy < cellCount; cy++) {
                        int mask = 0;
                        for (int sy = 0; sy < 2; sy++) {
                            for (int sx = 0; sx < 2; sx++) {
                                for (int sz = 0; sz < 2; sz++) {
                                    if (cy * 4 + sy * 2 < subH[sx + sz * 2]) {
                                        mask |= 1 << (sx | (sy << 1) | (sz << 2));
                                    }
                                }
                            }
                        }
                        cells.add(new LodTerrainCell(
                                Math.floorDiv(cx, 4),
                                Math.floorDiv(cz, 4),
                                Math.floorMod(cx, 4),
                                cy,
                                Math.floorMod(cz, 4),
                                LodTerrainCell.Type.SOLID,
                                1.0f,
                                1.0f,
                                1.0f,
                                cy * 4,
                                cy * 4 + 3,
                                1.0f,
                                mask
                        ));
                    }
                }
            }
            HybridTerrainIndex index = HybridTerrainIndex.buildFromField(FlatHeightField.build(cells));
            return new Terrain(grid, cells, index);
        }

        /** Deterministic terrain: land disk (radius ~640m) with hills + a central ridge, sea elsewhere. */
        static int heightAt(int x, int z) {
            double r = Math.sqrt((double) x * x + (double) z * z);
            double land = 0.5 - 0.5 * Math.tanh((r - 640.0) / 130.0);
            double hills = 12 * Math.sin(x * 0.012 + 1.7) + 10 * Math.cos(z * 0.015 + 0.4)
                    + 8 * Math.sin((x + z) * 0.008);
            double ridge = 80 * Math.exp(-(z * z) / (150.0 * 150.0)) * (0.7 + 0.3 * Math.sin(x * 0.045 + 2.1));
            double dune = 25 * Math.exp(-((x + 500.0) * (x + 500.0) + (z - 300.0) * (z - 300.0)) / (300.0 * 300.0));
            double h = land * (3.0 + hills + ridge + dune * 0.35);
            return h <= 0.5 ? 0 : (int) Math.floor(h);
        }
    }

    /**
     * Open-addressing chunk table (same structure as Minecraft's chunk map):
     * key = (chunkX << 32) | (chunkZ & 0xffffffffL), value = per-chunk short[256]
     * column heights. A block (x,y,z) is solid iff y &lt; its column height.
     */
    static final class BlockGrid {
        private static final long EMPTY = Long.MIN_VALUE;
        private final long[] keys;
        private final int[] values;
        private final short[][] chunks;
        private final int mask;
        final int chunkCount;

        private BlockGrid(long[] keys, int[] values, short[][] chunks, int mask) {
            this.keys = keys;
            this.values = values;
            this.chunks = chunks;
            this.mask = mask;
            this.chunkCount = chunks.length;
        }

        static BlockGrid build() {
            int halfChunks = EXTENT_HALF / 16;
            int count = halfChunks * 2;
            int capacity = Integer.highestOneBit(count * count * 2);
            long[] keys = new long[capacity];
            Arrays.fill(keys, EMPTY);
            int[] values = new int[capacity];
            short[][] chunks = new short[count * count][];
            int mask = capacity - 1;
            int chunkIndex = 0;
            for (int cx = -halfChunks; cx < halfChunks; cx++) {
                for (int cz = -halfChunks; cz < halfChunks; cz++) {
                    short[] heights = new short[256];
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            heights[lz * 16 + lx] = (short) Terrain.heightAt(cx * 16 + lx, cz * 16 + lz);
                        }
                    }
                    chunks[chunkIndex] = heights;
                    long key = (((long) cx) << 32) | (cz & 0xffffffffL);
                    int slot = hash(key) & mask;
                    while (keys[slot] != EMPTY) {
                        slot = (slot + 1) & mask;
                    }
                    keys[slot] = key;
                    values[slot] = chunkIndex;
                    chunkIndex++;
                }
            }
            return new BlockGrid(keys, values, chunks, mask);
        }

        private static int hash(long key) {
            long h = key * 0x9E3779B97F4A7C15L;
            return (int) (h ^ (h >>> 32));
        }

        int chunkIndex(int x, int z) {
            long key = (((long) (x >> 4)) << 32) | ((z >> 4) & 0xffffffffL);
            int slot = hash(key) & mask;
            while (true) {
                long k = keys[slot];
                if (k == key) {
                    return values[slot];
                }
                if (k == EMPTY) {
                    return -1;
                }
                slot = (slot + 1) & mask;
            }
        }

        boolean isSolid(int x, int y, int z) {
            int ci = chunkIndex(x, z);
            if (ci < 0) {
                return false;
            }
            return y < chunks[ci][((z & 15) << 4) | (x & 15)];
        }
    }

    /**
     * Faithful standalone port of Shaolib {@code LodRaycastAPI}'s PRECISE_DDA /
     * SPARSE_STEP paths (which are copies of Minecraft's {@code Level.clip}
     * BlockTraverser). Returns {hitDistance, steps}; hitDistance = +inf on miss.
     */
    static final class ShaolibPort {
        private static final double EPS = -1.0e-7;

        enum Variant {
            ACTUAL(2),
            ACTUAL_OR_CACHED(5),
            SPARSE_STEP_1(2);

            final int lookupsPerStep;

            Variant(int lookupsPerStep) {
                this.lookupsPerStep = lookupsPerStep;
            }
        }

        private ShaolibPort() {
        }

        static double[] raycast(BlockGrid grid, Ray ray, Variant variant) {
            if (variant == Variant.SPARSE_STEP_1) {
                return sparseRaycast(grid, ray);
            }
            double sx = ray.origin.x();
            double sy = ray.origin.y();
            double sz = ray.origin.z();
            double ex = ray.target.x();
            double ey = ray.target.y();
            double ez = ray.target.z();
            if (sx == ex && sy == ey && sz == ez) {
                return new double[]{Double.POSITIVE_INFINITY, 0};
            }
            int steps = 1;
            // Mth.lerp(-1.0e-7, start, end) shifts the start slightly toward the end,
            // Mth.lerp(-1.0e-7, end, start) shifts the end slightly toward the start.
            double startX = sx + EPS * (ex - sx);
            double startY = sy + EPS * (ey - sy);
            double startZ = sz + EPS * (ez - sz);
            double endX = ex + EPS * (sx - ex);
            double endY = ey + EPS * (sy - ey);
            double endZ = ez + EPS * (sz - ez);
            int j = floor(startX);
            int k = floor(startY);
            int l = floor(startZ);
            double hit = testCell(grid, j, k, l, sx, sy, sz, ex, ey, ez, variant);
            if (hit >= 0.0) {
                return new double[]{hit, steps};
            }
            double m = endX - startX;
            double n = endY - startY;
            double o = endZ - startZ;
            int p = signum(m);
            int q = signum(n);
            int r = signum(o);
            double s = p == 0 ? Double.MAX_VALUE : (double) p / m;
            double t = q == 0 ? Double.MAX_VALUE : (double) q / n;
            double u = r == 0 ? Double.MAX_VALUE : (double) r / o;
            double v = s * (p > 0 ? 1.0 - positiveModulo(startX) : positiveModulo(startX));
            double w = t * (q > 0 ? 1.0 - positiveModulo(startY) : positiveModulo(startY));
            double x = u * (r > 0 ? 1.0 - positiveModulo(startZ) : positiveModulo(startZ));
            while (!(v > 1.0) || !(w > 1.0) || !(x > 1.0)) {
                if (v < w) {
                    if (v < x) {
                        j += p;
                        v += s;
                    } else {
                        l += r;
                        x += u;
                    }
                } else if (w < x) {
                    k += q;
                    w += t;
                } else {
                    l += r;
                    x += u;
                }
                steps++;
                hit = testCell(grid, j, k, l, sx, sy, sz, ex, ey, ez, variant);
                if (hit >= 0.0) {
                    return new double[]{hit, steps};
                }
            }
            return new double[]{Double.POSITIVE_INFINITY, steps};
        }

        private static double testCell(
                BlockGrid grid,
                int x,
                int y,
                int z,
                double sx, double sy, double sz,
                double ex, double ey, double ez,
                Variant variant
        ) {
            boolean solid = solidWithLookupCost(grid, x, y, z, variant.lookupsPerStep);
            if (!solid) {
                return -1.0;
            }
            return cubeClip(sx, sy, sz, ex, ey, ez, x, y, z);
        }

        /** Models provider.block() + provider.fluid() chunk lookups per DDA step. */
        private static boolean solidWithLookupCost(BlockGrid grid, int x, int y, int z, int lookups) {
            boolean solid = false;
            for (int i = 0; i < lookups; i++) {
                int ci = grid.chunkIndex(x, z);
                if (ci >= 0) {
                    solid = y < grid.chunks[ci][((z & 15) << 4) | (x & 15)];
                } else {
                    solid = false;
                }
            }
            return solid;
        }

        /** SPARSE_STEP with step=1.0, dedup on repeated block positions. */
        static double[] sparseRaycast(BlockGrid grid, Ray ray) {
            double sx = ray.origin.x();
            double sy = ray.origin.y();
            double sz = ray.origin.z();
            double ex = ray.target.x();
            double ey = ray.target.y();
            double ez = ray.target.z();
            double total = length(sx, sy, sz, ex, ey, ez);
            if (total <= 1.0e-7) {
                return new double[]{Double.POSITIVE_INFINITY, 0};
            }
            double inv = 1.0 / total;
            double dirX = (ex - sx) * inv;
            double dirY = (ey - sy) * inv;
            double dirZ = (ez - sz) * inv;
            int steps = 0;
            long lastKey = Long.MIN_VALUE;
            for (double d = 0.0; d <= total; d += 1.0) {
                double px = d >= total ? ex : sx + dirX * d;
                double py = d >= total ? ey : sy + dirY * d;
                double pz = d >= total ? ez : sz + dirZ * d;
                int x = floor(px);
                int y = floor(py);
                int z = floor(pz);
                long key = (((long) x) << 42) | (((long) y) << 21) | (z & 0x1fffffL);
                if (key == lastKey) {
                    continue;
                }
                lastKey = key;
                steps++;
                boolean solid = solidWithLookupCost(grid, x, y, z, Variant.ACTUAL.lookupsPerStep);
                if (solid) {
                    double hit = cubeClip(sx, sy, sz, ex, ey, ez, x, y, z);
                    if (hit >= 0.0) {
                        return new double[]{hit, steps};
                    }
                }
            }
            return new double[]{Double.POSITIVE_INFINITY, steps};
        }

        private static int floor(double value) {
            int i = (int) value;
            return value < i ? i - 1 : i;
        }

        private static double positiveModulo(double value) {
            return value - Math.floor(value);
        }

        private static int signum(double value) {
            if (value == 0.0) {
                return 0;
            }
            return value > 0.0 ? 1 : -1;
        }

        /**
         * Full-cube voxel shape clip (MC {@code AABB.clip} / {@code VoxelShape.clip}
         * semantics): returns the entry parameter t (times nothing) of the segment
         * against [x,x+1]×[y,y+1]×[z,z+1], or -1 when the segment misses. Mirrors
         * the slab test MC runs per visited block.
         */
        private static double cubeClip(
                double ox, double oy, double oz,
                double tx, double ty, double tz,
                int x, int y, int z
        ) {
            double dx = tx - ox;
            double dy = ty - oy;
            double dz = tz - oz;
            double minX = x;
            double maxX = x + 1.0;
            double minY = y;
            double maxY = y + 1.0;
            double minZ = z;
            double maxZ = z + 1.0;
            double tMin = 0.0;
            double tMax = 1.0;
            if (Math.abs(dx) < 1.0e-7) {
                if (ox < minX || ox > maxX) {
                    return -1.0;
                }
            } else {
                double enter = (minX - ox) / dx;
                double exit = (maxX - ox) / dx;
                if (enter > exit) {
                    double swap = enter;
                    enter = exit;
                    exit = swap;
                }
                tMin = Math.max(tMin, enter);
                tMax = Math.min(tMax, exit);
                if (tMin > tMax) {
                    return -1.0;
                }
            }
            if (Math.abs(dy) < 1.0e-7) {
                if (oy < minY || oy > maxY) {
                    return -1.0;
                }
            } else {
                double enter = (minY - oy) / dy;
                double exit = (maxY - oy) / dy;
                if (enter > exit) {
                    double swap = enter;
                    enter = exit;
                    exit = swap;
                }
                tMin = Math.max(tMin, enter);
                tMax = Math.min(tMax, exit);
                if (tMin > tMax) {
                    return -1.0;
                }
            }
            if (Math.abs(dz) < 1.0e-7) {
                if (oz < minZ || oz > maxZ) {
                    return -1.0;
                }
            } else {
                double enter = (minZ - oz) / dz;
                double exit = (maxZ - oz) / dz;
                if (enter > exit) {
                    double swap = enter;
                    enter = exit;
                    exit = swap;
                }
                tMin = Math.max(tMin, enter);
                tMax = Math.min(tMax, exit);
                if (tMin > tMax) {
                    return -1.0;
                }
            }
            if (tMin >= 1.0) {
                return -1.0;
            }
            return tMin * Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }
}
