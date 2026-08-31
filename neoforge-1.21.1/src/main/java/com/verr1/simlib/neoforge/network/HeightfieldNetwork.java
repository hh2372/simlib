package com.verr1.simlib.neoforge.network;

import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.hud.TerrainHeightmapChunk;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * NeoForge payload that carries one compact 4m terrain height field per chunk to the
 * client. Real clutter remains server-authoritative; the client only needs this small map
 * for local fake clutter.
 */
public final class HeightfieldNetwork {
    private static final int CELL_SIZE = 4;

    private HeightfieldNetwork() {
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToClient(
                HeightfieldChunkPayload.TYPE,
                HeightfieldChunkPayload.STREAM_CODEC,
                HeightfieldChunkPayload::handle
        );
    }

    public static void sendToPlayer(
            ServerPlayer player,
            ServerLevel level,
            LevelChunk chunk,
            String worldId
    ) {
        PacketDistributor.sendToPlayer(
                player,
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
                if (isWater(level.getBlockState(surface))
                        || isWater(level.getBlockState(surface.above()))) {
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

    public record HeightfieldChunkPayload(TerrainHeightmapChunk chunk)
            implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<HeightfieldChunkPayload> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("simlib", "heightfield_chunk")
                );
        public static final StreamCodec<FriendlyByteBuf, HeightfieldChunkPayload> STREAM_CODEC =
                StreamCodec.ofMember(HeightfieldChunkPayload::write, HeightfieldChunkPayload::decode);

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void write(FriendlyByteBuf buffer) {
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

        public static HeightfieldChunkPayload decode(FriendlyByteBuf buffer) {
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
            return new HeightfieldChunkPayload(new TerrainHeightmapChunk(
                    worldId, chunkX, chunkZ, cellSize, version, heights, flags
            ));
        }

        public static void handle(HeightfieldChunkPayload payload, IPayloadContext context) {
            context.enqueueWork(() -> SimlibCore.clientHeightmap().put(payload.chunk()));
        }
    }
}
