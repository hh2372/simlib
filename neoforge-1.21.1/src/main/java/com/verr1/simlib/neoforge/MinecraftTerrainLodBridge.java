package com.verr1.simlib.neoforge;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.world.CaptureTimings;
import com.verr1.simlib.core.world.AnvilTerrainLodBaker.MaterialRule;
import com.verr1.simlib.core.world.LodTerrainSnapshot;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.world.TerrainCaptureQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

final class MinecraftTerrainLodBridge {
    private static final int CELL_SIZE = 4;
    private static final int SECTION_SIZE = 16;
    private static final int MAX_PENDING_CHUNK_CHECKS_PER_TICK = 8;
    private static final int MAX_CHUNK_SNAPSHOTS_PER_TICK = 4;
    private static final int MAX_DIRTY_CELL_SNAPSHOTS_PER_TICK = 8;
    private static final long TOTAL_NANOS = Math.max(100_000L,
            Long.getLong("simlib.capture.nanos", 1_000_000L));
    private static final int MAX_IN_FLIGHT = 64;
    private static final boolean LEGACY = Boolean.getBoolean("simlib.terrain.legacy");

    private final TerrainCaptureQueue<PendingChunk> pendingChunks = new TerrainCaptureQueue<>(pending -> {
        int distance = Integer.MAX_VALUE;
        for (ServerPlayer player : pending.level().players()) {
            int dx = Math.abs(pending.chunkX() - (player.getBlockX() >> 4));
            int dz = Math.abs(pending.chunkZ() - (player.getBlockZ() >> 4));
            distance = Math.min(distance, Math.max(dx, dz));
        }
        return distance;
    });
    private final Set<String> submitted = ConcurrentHashMap.newKeySet();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final Map<String, DirtyCell> dirtyCells = new LinkedHashMap<>();
    private Partial active;
    private long lastNanos;
    private final CaptureTimings timings = new CaptureTimings();

    // Only the game thread touches this cursor. Never send a live chunk to a worker.
    private static final class Partial {
        final PendingChunk pending;
        final java.lang.ref.WeakReference<LevelChunk> source;
        final List<CopiedSection> sections = new ArrayList<>();
        int next;

        Partial(PendingChunk pending, LevelChunk chunk) {
            this.pending = pending;
            this.source = new java.lang.ref.WeakReference<>(chunk);
        }

        void invalidate(int index) {
            if (index < 0 || index >= next) return;
            next = index;
            int sy = (pending.level().getMinBuildHeight() >> 4) + index;
            while (!sections.isEmpty() && sections.get(sections.size() - 1).y() >= sy)
                sections.remove(sections.size() - 1);
        }
    }

    void reset() {
        submitted.clear();
        pendingChunks.clear();
        active = null;
        dirtyCells.clear();
        lastNanos = 0;
        timings.clear();
    }

    void ensureChunk(ServerLevel level, LevelChunk chunk) {
        int x = chunk.getPos().x, z = chunk.getPos().z;
        if (SimlibCore.lodServer().terrainChunkLiveSnapshotted(SimlibWorldIds.of(level), x, z)) return;
        PendingChunk pending = new PendingChunk(chunkKey(level,x,z), level, x, z);
        if (submitted.contains(pending.key()) || (active != null && active.pending.equals(pending))) return;
        if (!pendingChunks.contains(pending)) pendingChunks.add(pending);
    }

    void markDirty(LevelAccessor accessor, BlockPos pos) {
        if (!(accessor instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        int x = pos.getX() >> 4, z = pos.getZ() >> 4;
        if (active != null && active.pending.level() == level
                && active.pending.chunkX() == x && active.pending.chunkZ() == z) {
            active.invalidate((pos.getY() - level.getMinBuildHeight()) >> 4);
            return;
        }
        // Coalesce before any chunk lookup. Read the final state at tick end.
        dirtyCells.putIfAbsent(cellKey(level, pos), new DirtyCell(level, x, z, pos.immutable()));
    }

    /** Charge terrain first, leaving the remaining capture budget to moving worlds. */
    long flushDirtyCells() {
        long start = System.nanoTime();
        long deadline = start + TOTAL_NANOS / 2;
        if (inFlight.get() < MAX_IN_FLIGHT) {
            pendingChunks.refresh(16);
            flushDirtyCellSnapshots(deadline);
            flushPendingChunks(deadline);
        }
        lastNanos = System.nanoTime() - start;
        return Math.max(0, TOTAL_NANOS - lastNanos);
    }

    void recordMovingCapture(long nanos) {
        timings.record(lastNanos, nanos, TOTAL_NANOS);
    }

    String formatDebugLine() {
        return "terrainBridge=live/near-first pending=" + (pendingChunks.size() + (active == null ? 0 : 1))
                + " dirty=" + dirtyCells.size() + " working=" + inFlight.get()
                + timings.summary();
    }

    private void flushPendingChunks(long deadline) {
        int copied = 0;
        for (int attempt = 0; attempt < MAX_PENDING_CHUNK_CHECKS_PER_TICK
                && copied < MAX_CHUNK_SNAPSHOTS_PER_TICK && inFlight.get() < MAX_IN_FLIGHT; attempt++) {
            if (System.nanoTime() >= deadline) return;
            PendingChunk p = active == null ? pendingChunks.poll() : active.pending;
            if (p == null) return;
            String world = SimlibWorldIds.of(p.level());
            int x = p.chunkX(), z = p.chunkZ();
            LevelChunk chunk = p.level().getChunkSource().getChunkNow(x, z);
            if (chunk == null || SimlibCore.lodServer().terrainChunkLiveSnapshotted(world, x, z)) {
                active = null;
                continue;
            }
            if (active == null || active.source.get() != chunk) active = new Partial(p, chunk);
            int min = p.level().getMinBuildHeight(), max = p.level().getMaxBuildHeight();
            LevelChunkSection[] sections = chunk.getSections();
            while (active.next < sections.length) {
                if (System.nanoTime() >= deadline) return;
                int i = active.next++;
                copySection(active.sections, (min >> 4) + i, sections[i]);
            }
            var frozen = List.copyOf(active.sections);
            String key = p.key();
            submitted.add(key);
            if (!submit(engine -> {
                try {
                    engine.putTerrainChunkSnapshot(new LodTerrainSnapshot.Chunk(world, x, z, min, max, expand(frozen)));
                } finally {
                    submitted.remove(key);
                }
            })) {
                submitted.remove(key);
                return;
            }
            active = null;
            copied++;
        }
    }

    private boolean submit(Consumer<LodWorldEngine> job) {
        inFlight.incrementAndGet();
        if (SimlibCore.lodServer().submit(engine -> {
            try { job.accept(engine); }
            finally { inFlight.decrementAndGet(); }
        })) return true;
        inFlight.decrementAndGet();
        return false;
    }

    private void flushDirtyCellSnapshots(long deadline) {
        int limit = Math.min(dirtyCells.size(), MAX_DIRTY_CELL_SNAPSHOTS_PER_TICK);
        for (int i = 0; i < limit && inFlight.get() < MAX_IN_FLIGHT; i++) {
            if (System.nanoTime() >= deadline) return;
            var iterator = dirtyCells.entrySet().iterator();
            var entry = iterator.next();
            DirtyCell dirty = entry.getValue();
            String key = entry.getKey();
            iterator.remove();
            ServerLevel level = dirty.level();
            int x = dirty.chunkX(), z = dirty.chunkZ();
            LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
            if (chunk == null) continue;
            String world = SimlibWorldIds.of(level);
            String chunkId = chunkKey(level, x, z);
            if (submitted.contains(chunkId)) {
                dirtyCells.put(key, dirty);
                continue;
            }
            if (!SimlibCore.lodServer().terrainChunkLiveSnapshotted(world, x, z)) {
                ensureChunk(level, chunk);
                continue;
            }
            BlockPos pos = dirty.pos();
            int cellY = pos.getY() >> 2;
            int cellX = (pos.getX() & 15) >> 2, cellZ = (pos.getZ() & 15) >> 2;
            int min = level.getMinBuildHeight(), max = level.getMaxBuildHeight();
            List<CopiedSection> frozen = new ArrayList<>(2);
            int last = (cellY + (LEGACY ? 1 : 0)) >> 2;
            for (int sy = cellY >> 2; sy <= last; sy++) {
                int index = sy - (min >> 4);
                if (index >= 0 && index < chunk.getSections().length)
                    copySection(frozen, sy, chunk.getSections()[index]);
            }
            if (!submit(engine -> engine.putTerrainCellSnapshot(new LodTerrainSnapshot.Cell(
                    world, x, z, cellX, cellY, cellZ, min, max, expand(frozen))))) {
                dirtyCells.put(key, dirty);
                return;
            }
        }
    }

    private record CopiedSection(int y, PalettedContainer<BlockState> states) {}

    private static void copySection(List<CopiedSection> output, int y, LevelChunkSection section) {
        if (section != null && !section.hasOnlyAir())
            output.add(new CopiedSection(y, section.getStates().copy()));
    }

    // The worker reads only a detached palette/index copy and immutable state identities.
    private static List<LodTerrainSnapshot.Section> expand(List<CopiedSection> sections) {
        var codes = materialCodes;
        List<LodTerrainSnapshot.Section> result = new ArrayList<>(sections.size());
        for (var section : sections) {
            byte[] materials = new byte[LodTerrainSnapshot.SECTION_VOLUME];
            for (int i = 0; i < materials.length; i++) {
                BlockState state = section.states().get(i & 15, i >> 8, (i >> 4) & 15);
                Byte material = codes.get(state);
                if (material == null) throw new IllegalStateException("Unregistered terrain palette entry");
                materials[i] = material;
            }
            result.add(new LodTerrainSnapshot.Section(section.y(), materials));
        }
        return result;
    }

    private static volatile Map<BlockState, Byte> materialCodes = Map.of();

    static Map<String, MaterialRule> prepareMaterials(boolean bake) {
        var registry = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var codes = new java.util.IdentityHashMap<BlockState, Byte>();
        Map<String, MaterialRule> materials = new java.util.HashMap<>();
        for (var block : registry) {
            var fallback = classifyState(block.defaultBlockState());
            Map<Map<String, String>, LodTerrainSnapshot.BlockMaterial> variants = new java.util.HashMap<>();
            for (var state : block.getStateDefinition().getPossibleStates()) {
                var value = classifyState(state);
                codes.put(state, LodTerrainSnapshot.materialCode(value));
                if (!bake || value == fallback) continue;
                Map<String, String> properties = new java.util.HashMap<>();
                for (var property : state.getProperties())
                    properties.put(property.getName(), propertyValue(state, property));
                variants.put(Map.copyOf(properties), value);
            }
            if (bake) materials.put(registry.getKey(block).toString(), new MaterialRule(fallback, variants));
        }
        materialCodes = codes;
        return bake ? Map.copyOf(materials) : null;
    }

    private static <T extends Comparable<T>> String propertyValue(BlockState state,
            net.minecraft.world.level.block.state.properties.Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static LodTerrainSnapshot.BlockMaterial classifyState(BlockState state) {
        if (state.isAir()) {
            return LodTerrainSnapshot.BlockMaterial.AIR;
        }
        if (!state.getFluidState().isEmpty()) {
            return LodTerrainSnapshot.BlockMaterial.FLUID;
        }
        if (state.getBlock() instanceof LeavesBlock) {
            return LodTerrainSnapshot.BlockMaterial.LEAVES;
        }
        if (state.blocksMotion()) {
            return LodTerrainSnapshot.BlockMaterial.SOLID;
        }
        return LodTerrainSnapshot.BlockMaterial.OTHER;
    }

    private String chunkKey(ServerLevel level, int chunkX, int chunkZ) {
        return level.dimension().location() + ":" + chunkX + ":" + chunkZ;
    }

    private String cellKey(ServerLevel level, BlockPos pos) {
        if (!LEGACY) {
            return chunkKey(level,pos.getX()>>4,pos.getZ()>>4) + ":" + (pos.getY()>>4);
        }
        int chunkX = Math.floorDiv(pos.getX(), SECTION_SIZE);
        int chunkZ = Math.floorDiv(pos.getZ(), SECTION_SIZE);
        int localCellX = Math.floorMod(pos.getX(), SECTION_SIZE) / CELL_SIZE;
        int localCellZ = Math.floorMod(pos.getZ(), SECTION_SIZE) / CELL_SIZE;
        int cellY = Math.floorDiv(pos.getY(), CELL_SIZE);
        return level.dimension().location() + ":" + chunkX + ":" + chunkZ + ":" + localCellX + ":" + cellY + ":" + localCellZ;
    }

    private record PendingChunk(String key, ServerLevel level, int chunkX, int chunkZ) {
    }

    private record DirtyCell(ServerLevel level, int chunkX, int chunkZ, BlockPos pos) {
    }
}
