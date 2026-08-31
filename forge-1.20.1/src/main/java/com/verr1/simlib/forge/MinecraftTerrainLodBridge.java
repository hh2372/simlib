package com.verr1.simlib.forge;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.world.LodTerrainSnapshot;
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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

final class MinecraftTerrainLodBridge {
    private static final int CELL_SIZE = 4;
    private static final int SECTION_SIZE = 16;
    private static final int MAX_PENDING_CHUNK_CHECKS_PER_TICK = 8;
    private static final int MAX_CHUNK_SNAPSHOTS_PER_TICK = 4;
    private static final int MAX_DIRTY_CELL_SNAPSHOTS_PER_TICK = 8;
    private static final long MAX_TERRAIN_COPY_NANOS = TimeUnit.MILLISECONDS.toNanos(4);

    private final Set<String> workingChunks = ConcurrentHashMap.newKeySet();
    private final Map<String, PendingChunk> pendingChunks = new LinkedHashMap<>();
    private final Map<String, DirtyCell> dirtyCells = new LinkedHashMap<>();

    MinecraftTerrainLodBridge() {
    }

    /** Drops level-bound pending work when a server/save stops. */
    void reset() {
        workingChunks.clear();
        pendingChunks.clear();
        dirtyCells.clear();
    }

    boolean ensureChunk(ServerLevel level, LevelChunk chunk) {
        int chunkX = chunk.getPos().x;
        int chunkZ = chunk.getPos().z;
        String key = chunkKey(level, chunkX, chunkZ);
        // Disk-backfilled chunks are not "live": they serve rays immediately, but a fresh
        // LevelChunk snapshot is still scheduled so stale persisted data cannot linger once
        // the game loads the chunk (sameContent snapshots collapse to a no-op version-wise).
        if (SimlibCore.lodServer().terrainChunkLiveSnapshotted(SimlibWorldIds.of(level), chunkX, chunkZ)) {
            workingChunks.remove(key);
            pendingChunks.remove(key);
            return true;
        }
        if (!workingChunks.add(key)) {
            return false;
        }
        pendingChunks.put(key, new PendingChunk(key, level, chunkX, chunkZ));
        return false;
    }

    void markDirty(LevelAccessor accessor, BlockPos pos) {
        if (!(accessor instanceof ServerLevel level)) {
            return;
        }
        int chunkX = Math.floorDiv(pos.getX(), SECTION_SIZE);
        int chunkZ = Math.floorDiv(pos.getZ(), SECTION_SIZE);
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (chunk == null || !SimlibCore.lodServer().terrainChunkLoaded(SimlibWorldIds.of(level), chunkX, chunkZ)) {
            if (chunk != null) {
                ensureChunk(level, chunk);
            }
            return;
        }
        String key = cellKey(level, pos);
        dirtyCells.put(key, new DirtyCell(level, chunkX, chunkZ, pos.immutable()));
    }

    void flushDirtyCells() {
        long started = System.nanoTime();
        flushPendingChunks(started);
        flushDirtyCellSnapshots(started);
    }

    String formatDebugLine() {
        return "terrainBridge=live/near-first pending=" + pendingChunks.size()
                + " dirty=" + dirtyCells.size()
                + " working=" + workingChunks.size();
    }

    private void flushPendingChunks(long started) {
        int attempts = 0;
        int copiedSnapshots = 0;
        while (attempts < MAX_PENDING_CHUNK_CHECKS_PER_TICK
                && copiedSnapshots < MAX_CHUNK_SNAPSHOTS_PER_TICK
                && !pendingChunks.isEmpty()) {
            if (copiedSnapshots > 0 && overBudget(started)) {
                return;
            }
            PendingChunk pending = nearestPendingChunk();
            if (pending == null) {
                return;
            }
            attempts++;
            // Runtime truth is the already-loaded LevelChunk. Reading MCA here used to
            // enqueue one blocking Anvil bake per chunk; repeated region parsing filled the
            // 4096-entry world queue and delayed terrain, block edits and VS poses together.
            // Copy a bounded live snapshot on the server thread instead; LodWorld persists
            // it asynchronously after the worker publishes it.
            if (processLiveSnapshotFallback(pending)) {
                copiedSnapshots++;
            } else {
                // The update queue rejected this snapshot. Retrying the same nearest
                // chunk eight times in one tick adds no value; leave it pending.
                return;
            }
        }
    }

    /** Player-near chunks become visible first even when view distance registers thousands. */
    private PendingChunk nearestPendingChunk() {
        PendingChunk best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (PendingChunk candidate : pendingChunks.values()) {
            List<ServerPlayer> players = candidate.level().players();
            double distance = Double.POSITIVE_INFINITY;
            double centerX = candidate.chunkX() * 16.0 + 8.0;
            double centerZ = candidate.chunkZ() * 16.0 + 8.0;
            for (ServerPlayer player : players) {
                double dx = centerX - player.getX();
                double dz = centerZ - player.getZ();
                distance = Math.min(distance, dx * dx + dz * dz);
            }
            if (best == null || distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return best;
    }

    private boolean processLiveSnapshotFallback(PendingChunk pending) {
        if (SimlibCore.lodServer().terrainChunkLiveSnapshotted(SimlibWorldIds.of(pending.level()), pending.chunkX(), pending.chunkZ())) {
            workingChunks.remove(pending.key());
            pendingChunks.remove(pending.key());
            return false;
        }
        LevelChunk chunk = pending.level().getChunkSource().getChunkNow(pending.chunkX(), pending.chunkZ());
        if (chunk == null) {
            workingChunks.remove(pending.key());
            pendingChunks.remove(pending.key());
            return false;
        }
        LodTerrainSnapshot.Chunk snapshot = copyChunkSnapshot(pending.level(), chunk);
        if (!submitChunkSnapshot(pending.key(), snapshot)) {
            return false;
        }
        pendingChunks.remove(pending.key());
        return true;
    }

    private boolean submitChunkSnapshot(String key, LodTerrainSnapshot.Chunk snapshot) {
        return SimlibCore.lodServer().submit(engine -> {
            try {
                engine.putTerrainChunkSnapshot(snapshot);
            } finally {
                workingChunks.remove(key);
            }
        });
    }

    private void flushDirtyCellSnapshots(long started) {
        int copiedSnapshots = 0;
        while (copiedSnapshots < MAX_DIRTY_CELL_SNAPSHOTS_PER_TICK && !dirtyCells.isEmpty()) {
            if (overBudget(started)) {
                return;
            }
            Iterator<Map.Entry<String, DirtyCell>> iterator = dirtyCells.entrySet().iterator();
            Map.Entry<String, DirtyCell> entry = iterator.next();
            iterator.remove();
            DirtyCell dirty = entry.getValue();
            LevelChunk chunk = dirty.level().getChunkSource().getChunkNow(dirty.chunkX(), dirty.chunkZ());
            if (chunk == null) {
                continue;
            }
            if (!SimlibCore.lodServer().terrainChunkLoaded(SimlibWorldIds.of(dirty.level()), dirty.chunkX(), dirty.chunkZ())) {
                ensureChunk(dirty.level(), chunk);
                continue;
            }
            LodTerrainSnapshot.Cell snapshot = copyCellSnapshot(dirty.level(), chunk, dirty.pos());
            if (!SimlibCore.lodServer().putTerrainCellSnapshot(snapshot)) {
                dirtyCells.put(entry.getKey(), dirty);
                return;
            }
            copiedSnapshots++;
        }
    }

    private static boolean overBudget(long started) {
        return System.nanoTime() - started >= MAX_TERRAIN_COPY_NANOS;
    }

    private LodTerrainSnapshot.Chunk copyChunkSnapshot(ServerLevel level, LevelChunk chunk) {
        List<LodTerrainSnapshot.Section> sections = new ArrayList<>();
        LevelChunkSection[] chunkSections = chunk.getSections();
        int minSectionY = Math.floorDiv(level.getMinBuildHeight(), SECTION_SIZE);
        for (int index = 0; index < chunkSections.length; index++) {
            LevelChunkSection section = chunkSections[index];
            if (section == null || section.hasOnlyAir()) {
                continue;
            }
            sections.add(copySectionSnapshot(minSectionY + index, section));
        }
        return new LodTerrainSnapshot.Chunk(
                SimlibWorldIds.of(level),
                chunk.getPos().x,
                chunk.getPos().z,
                level.getMinBuildHeight(),
                level.getMaxBuildHeight(),
                sections
        );
    }

    private LodTerrainSnapshot.Cell copyCellSnapshot(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        int localCellX = Math.floorMod(pos.getX(), SECTION_SIZE) / CELL_SIZE;
        int localCellZ = Math.floorMod(pos.getZ(), SECTION_SIZE) / CELL_SIZE;
        int cellY = Math.floorDiv(pos.getY(), CELL_SIZE);
        int minY = cellY * CELL_SIZE;
        int maxY = minY + CELL_SIZE;
        Set<Integer> sectionYs = new LinkedHashSet<>();
        for (int y = minY; y <= maxY; y++) {
            if (y >= level.getMinBuildHeight() && y < level.getMaxBuildHeight()) {
                sectionYs.add(Math.floorDiv(y, SECTION_SIZE));
            }
        }
        List<LodTerrainSnapshot.Section> sections = new ArrayList<>();
        LevelChunkSection[] chunkSections = chunk.getSections();
        int minSectionY = Math.floorDiv(level.getMinBuildHeight(), SECTION_SIZE);
        for (int sectionY : sectionYs) {
            int index = sectionY - minSectionY;
            if (index < 0 || index >= chunkSections.length) {
                continue;
            }
            LevelChunkSection section = chunkSections[index];
            if (section != null && !section.hasOnlyAir()) {
                sections.add(copySectionSnapshot(sectionY, section));
            }
        }
        return new LodTerrainSnapshot.Cell(
                SimlibWorldIds.of(level),
                chunk.getPos().x,
                chunk.getPos().z,
                localCellX,
                cellY,
                localCellZ,
                level.getMinBuildHeight(),
                level.getMaxBuildHeight(),
                sections
        );
    }

    private LodTerrainSnapshot.Section copySectionSnapshot(int sectionY, LevelChunkSection section) {
        PalettedContainer<BlockState> states = section.getStates();
        byte[] materials = new byte[LodTerrainSnapshot.SECTION_VOLUME];
        for (int y = 0; y < SECTION_SIZE; y++) {
            for (int z = 0; z < SECTION_SIZE; z++) {
                for (int x = 0; x < SECTION_SIZE; x++) {
                    materials[LodTerrainSnapshot.blockIndex(x, y, z)] = LodTerrainSnapshot.materialCode(classifyState(states.get(x, y, z)));
                }
            }
        }
        return new LodTerrainSnapshot.Section(sectionY, materials);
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
