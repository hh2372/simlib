package com.verr1.simlib.forge.network;

import com.verr1.simlib.forge.hud.SimlibHudRenderer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Forge channel that ships computed HUD frames to their owner and carries the tiny render ack
 * (latency feedback + viewport) back to the server. The frame payload is an opaque byte array
 * produced by the core-neutral {@code HudFramePacket} codec.
 */
public final class SensorFrameNetwork {
    private static final String PROTOCOL_VERSION = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("simlib", "sensor_frame"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );
    private static int nextMessageId = 0;

    private SensorFrameNetwork() {
    }

    public static void register() {
        CHANNEL.registerMessage(
                nextMessageId++,
                SensorFramePayload.class,
                SensorFramePayload::encode,
                SensorFramePayload::new,
                SensorFramePayload::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT)
        );
        CHANNEL.registerMessage(
                nextMessageId++,
                SensorFrameAckPayload.class,
                SensorFrameAckPayload::encode,
                SensorFrameAckPayload::new,
                SensorFrameAckPayload::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
    }

    public static void sendToPlayer(ServerPlayer player, byte[] frameBytes) {
        CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> player),
                new SensorFramePayload(frameBytes)
        );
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
        CHANNEL.sendToServer(new SensorFrameAckPayload(
                worldId, radarId, irSeekerId, captureNanos, deliveredNanos, guiWidth, guiHeight
        ));
    }

    static final class SensorFramePayload {
        private final byte[] data;

        SensorFramePayload(byte[] data) {
            this.data = data;
        }

        SensorFramePayload(FriendlyByteBuf buffer) {
            int length = buffer.readVarInt();
            if (length < 0 || length > 16 * 1024 * 1024) {
                throw new IllegalArgumentException("invalid sensor frame payload length " + length);
            }
            this.data = new byte[length];
            buffer.readBytes(this.data);
        }

        void encode(FriendlyByteBuf buffer) {
            buffer.writeVarInt(data.length);
            buffer.writeBytes(data);
        }

        static void handle(SensorFramePayload payload, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            if (context.getDirection().getReceptionSide() == LogicalSide.CLIENT) {
                context.enqueueWork(() -> SimlibHudRenderer.INSTANCE.handleFrame(payload.data));
            }
            context.setPacketHandled(true);
        }
    }

    static final class SensorFrameAckPayload {
        private final String worldId;
        private final String radarId;
        private final String irSeekerId;
        private final long captureNanos;
        private final long deliveredNanos;
        private final int guiWidth;
        private final int guiHeight;

        SensorFrameAckPayload(
                String worldId,
                String radarId,
                String irSeekerId,
                long captureNanos,
                long deliveredNanos,
                int guiWidth,
                int guiHeight
        ) {
            this.worldId = worldId;
            this.radarId = radarId;
            this.irSeekerId = irSeekerId;
            this.captureNanos = captureNanos;
            this.deliveredNanos = deliveredNanos;
            this.guiWidth = guiWidth;
            this.guiHeight = guiHeight;
        }

        SensorFrameAckPayload(FriendlyByteBuf buffer) {
            this.worldId = readNullableUtf(buffer);
            this.radarId = readNullableUtf(buffer);
            this.irSeekerId = readNullableUtf(buffer);
            this.captureNanos = buffer.readLong();
            this.deliveredNanos = buffer.readLong();
            this.guiWidth = buffer.readInt();
            this.guiHeight = buffer.readInt();
        }

        void encode(FriendlyByteBuf buffer) {
            writeNullableUtf(buffer, worldId);
            writeNullableUtf(buffer, radarId);
            writeNullableUtf(buffer, irSeekerId);
            buffer.writeLong(captureNanos);
            buffer.writeLong(deliveredNanos);
            buffer.writeInt(guiWidth);
            buffer.writeInt(guiHeight);
        }

        static void handle(SensorFrameAckPayload payload, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            ServerPlayer sender = context.getSender();
            if (sender != null) {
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
            context.setPacketHandled(true);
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
