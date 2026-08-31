package com.verr1.simlib.forge.network;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.hud.TerrainHeightmapChunk;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Lightweight Forge channel that sends one compact 4m terrain height field per chunk. The
 * authoritative clutter raster stays on the server; the client only receives this small
 * height map to draw fake clutter locally.
 */
public final class HeightfieldNetwork {
    private static final String PROTOCOL_VERSION = "1";
    private static final int CELL_SIZE = 4;

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("simlib", "heightfield"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );
    private static int nextMessageId = 0;

    private HeightfieldNetwork() {
    }

    public static void register() {
        CHANNEL.registerMessage(
                nextMessageId++,
                HeightfieldChunkPayload.class,
                HeightfieldChunkPayload::encode,
                HeightfieldChunkPayload::new,
                HeightfieldChunkPayload::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT)
        );
    }

    public static void sendToPlayer(
            ServerPlayer player,
            ServerLevel level,
            LevelChunk chunk,
            String worldId
    ) {
        CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> player),
                new HeightfieldChunkPayload(extractHeightmap(level, chunk, worldId))
        );
    }

    public static TerrainHeightmapChunk extractHeightmap(
            ServerLevel level,
            LevelChunk chunk,
            String worldId
    ) {
        int edge = TerrainHeightmapChunk.CHUNK_EDGE / CELL_SIZE;
        short[] heights = new short[edge * edge];
        byte[] flags = new byte[edge * edge];
        int chunkX = chunk.getPos().x;
        int chunkZ = chunk.getPos().z;
        for (int localZ = 0; localZ < edge; localZ++) {
            for (int localX = 0; localX < edge; localX++) {
                int x = chunkX * 16 + localX * CELL_SIZE + CELL_SIZE / 2;
                int z = chunkZ * 16 + localZ * CELL_SIZE + CELL_SIZE / 2;
                int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                int index = localZ * edge + localX;
                if (y <= level.getMinBuildHeight()) {
                    heights[index] = TerrainHeightmapChunk.NO_TERRAIN;
                    continue;
                }
                heights[index] = (short) y;
                BlockPos surface = new BlockPos(x, y, z);
                // 必须走 ChunkAccess 直读：level.getBlockState 会经 ServerChunkCache.getChunk(FULL, require=true)，
                // 在 ChunkEvent.Load 的 chunk 晋升流水线内触发时会阻塞服务端线程等自己可见（2026-08-13 jstack 定位的死锁）。
                // 读取坐标全部落在当前 chunk 内，直读安全且语义等价。
                if (isWater(chunk.getBlockState(surface))
                        || isWater(chunk.getBlockState(surface.above()))) {
                    flags[index] |= TerrainHeightmapChunk.FLAG_WATER;
                }
            }
        }
        return new TerrainHeightmapChunk(
                worldId,
                chunkX,
                chunkZ,
                CELL_SIZE,
                System.nanoTime(),
                heights,
                flags
        );
    }

    private static boolean isWater(BlockState state) {
        return !state.getFluidState().isEmpty();
    }

    static final class HeightfieldChunkPayload {
        private final TerrainHeightmapChunk chunk;

        HeightfieldChunkPayload(TerrainHeightmapChunk chunk) {
            this.chunk = chunk;
        }

        HeightfieldChunkPayload(FriendlyByteBuf buffer) {
            String worldId = buffer.readUtf(128);
            int chunkX = buffer.readInt();
            int chunkZ = buffer.readInt();
            int cellSize = buffer.readInt();
            long version = buffer.readLong();
            int heightCount = buffer.readVarInt();
            short[] heights = new short[heightCount];
            for (int index = 0; index < heightCount; index++) {
                heights[index] = buffer.readShort();
            }
            int flagCount = buffer.readVarInt();
            byte[] flags = new byte[flagCount];
            for (int index = 0; index < flagCount; index++) {
                flags[index] = buffer.readByte();
            }
            this.chunk = new TerrainHeightmapChunk(
                    worldId, chunkX, chunkZ, cellSize, version, heights, flags
            );
        }

        TerrainHeightmapChunk chunk() {
            return chunk;
        }

        void encode(FriendlyByteBuf buffer) {
            buffer.writeUtf(chunk.worldId(), 128);
            buffer.writeInt(chunk.chunkX());
            buffer.writeInt(chunk.chunkZ());
            buffer.writeInt(chunk.cellSize());
            buffer.writeLong(chunk.version());
            short[] heights = chunk.heights();
            buffer.writeVarInt(heights.length);
            for (short height : heights) {
                buffer.writeShort(height);
            }
            byte[] flags = chunk.flags();
            buffer.writeVarInt(flags.length);
            for (byte flag : flags) {
                buffer.writeByte(flag);
            }
        }

        static void handle(HeightfieldChunkPayload payload, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            if (context.getDirection().getReceptionSide() == LogicalSide.CLIENT) {
                context.enqueueWork(() -> SimlibCore.clientHeightmap().put(payload.chunk()));
            }
            context.setPacketHandled(true);
        }
    }
}
