package com.verr1.simlib.neoforge.network;

import com.verr1.simlib.neoforge.hud.SimlibHudRenderer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * NeoForge payloads that ship computed HUD frames to their owner and carry the tiny render ack
 * (latency feedback + viewport) back to the server. The frame payload is an opaque byte array
 * produced by the core-neutral {@code HudFramePacket} codec.
 */
public final class SensorFrameNetwork {
    private static final int MAX_FRAME_BYTES = 16 * 1024 * 1024;

    private SensorFrameNetwork() {
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToClient(
                SensorFramePayload.TYPE,
                SensorFramePayload.STREAM_CODEC,
                SensorFramePayload::handle
        );
        registrar.playToServer(
                SensorFrameAckPayload.TYPE,
                SensorFrameAckPayload.STREAM_CODEC,
                SensorFrameAckPayload::handle
        );
    }

    public static void sendToPlayer(ServerPlayer player, byte[] frameBytes) {
        PacketDistributor.sendToPlayer(player, new SensorFramePayload(frameBytes));
    }

    public static void sendAck(
            String worldId,
            String radarId,
            String irSeekerId,
            long captureNanos,
            long deliveredNanos,
            int guiWidth,
            int guiHeight
    ) {
        PacketDistributor.sendToServer(new SensorFrameAckPayload(
                worldId, radarId, irSeekerId, captureNanos, deliveredNanos, guiWidth, guiHeight
        ));
    }

    public record SensorFramePayload(byte[] data) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<SensorFramePayload> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("simlib", "sensor_frame")
                );
        public static final StreamCodec<FriendlyByteBuf, SensorFramePayload> STREAM_CODEC =
                StreamCodec.ofMember(SensorFramePayload::write, SensorFramePayload::decode);

        public SensorFramePayload {
            if (data == null || data.length > MAX_FRAME_BYTES) {
                throw new IllegalArgumentException("invalid sensor frame payload");
            }
        }

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void write(FriendlyByteBuf buffer) {
            buffer.writeVarInt(data.length);
            buffer.writeBytes(data);
        }

        public static SensorFramePayload decode(FriendlyByteBuf buffer) {
            int length = buffer.readVarInt();
            if (length < 0 || length > MAX_FRAME_BYTES) {
                throw new IllegalArgumentException("invalid sensor frame payload length " + length);
            }
            byte[] data = new byte[length];
            buffer.readBytes(data);
            return new SensorFramePayload(data);
        }

        public static void handle(SensorFramePayload payload, IPayloadContext context) {
            context.enqueueWork(() -> SimlibHudRenderer.INSTANCE.handleFrame(payload.data));
        }
    }

    public record SensorFrameAckPayload(
            String worldId,
            String radarId,
            String irSeekerId,
            long captureNanos,
            long deliveredNanos,
            int guiWidth,
            int guiHeight
    ) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<SensorFrameAckPayload> TYPE =
                new CustomPacketPayload.Type<>(
                        ResourceLocation.fromNamespaceAndPath("simlib", "sensor_frame_ack")
                );
        public static final StreamCodec<FriendlyByteBuf, SensorFrameAckPayload> STREAM_CODEC =
                StreamCodec.ofMember(SensorFrameAckPayload::write, SensorFrameAckPayload::decode);

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void write(FriendlyByteBuf buffer) {
            writeNullableUtf(buffer, worldId);
            writeNullableUtf(buffer, radarId);
            writeNullableUtf(buffer, irSeekerId);
            buffer.writeLong(captureNanos);
            buffer.writeLong(deliveredNanos);
            buffer.writeInt(guiWidth);
            buffer.writeInt(guiHeight);
        }

        public static SensorFrameAckPayload decode(FriendlyByteBuf buffer) {
            return new SensorFrameAckPayload(
                    readNullableUtf(buffer),
                    readNullableUtf(buffer),
                    readNullableUtf(buffer),
                    buffer.readLong(),
                    buffer.readLong(),
                    buffer.readInt(),
                    buffer.readInt()
            );
        }

        public static void handle(SensorFrameAckPayload payload, IPayloadContext context) {
            if (!(context.player() instanceof ServerPlayer sender)) {
                return;
            }
            context.enqueueWork(() -> SimlibHudRenderer.INSTANCE.handleAck(
                    sender.getUUID(),
                    payload.worldId,
                    payload.radarId,
                    payload.irSeekerId,
                    payload.captureNanos,
                    payload.deliveredNanos,
                    payload.guiWidth,
                    payload.guiHeight
            ));
        }

        private static void writeNullableUtf(FriendlyByteBuf buffer, String value) {
            buffer.writeBoolean(value != null);
            if (value != null) {
                buffer.writeUtf(value, 256);
            }
        }

        private static String readNullableUtf(FriendlyByteBuf buffer) {
            return buffer.readBoolean() ? buffer.readUtf(256) : null;
        }
    }
}
