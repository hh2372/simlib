package com.verr1.simlib.neoforge;

import com.verr1.simlib.minecraft.SimlibSync;
import com.verr1.simlib.minecraft.SyncReceiver;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class SyncNetwork implements SimlibSync.Transport {
    record Frame(byte[] bytes) implements CustomPacketPayload {
        static final Type<Frame> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("simlib", "sync_v1"));
        static final StreamCodec<FriendlyByteBuf, Frame> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeByteArray(p.bytes), buf -> new Frame(buf.readByteArray(32768)));
        @Override public Type<Frame> type() { return TYPE; }
    }
    record Control(byte[] bytes) implements CustomPacketPayload {
        static final Type<Control> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("simlib", "sync_control_v1"));
        static final StreamCodec<FriendlyByteBuf, Control> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeByteArray(p.bytes), buf -> new Control(buf.readByteArray(42)));
        @Override public Type<Control> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(Frame.TYPE, Frame.CODEC, (packet, ctx) -> ctx.enqueueWork(() -> {
            var reply = SyncReceiver.receive(ctx.connection(), packet.bytes);
            if (reply != null) ctx.reply(new Control(reply));
        }));
        registrar.playToServer(Control.TYPE, Control.CODEC, (packet, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sender) SimlibSync.receive(sender, packet.bytes);
        }));
    }

    @Override public boolean supported(ServerPlayer player) {
        return player.connection.hasChannel(Frame.TYPE) && player.connection.hasChannel(Control.TYPE);
    }

    @Override public void send(ServerPlayer player, byte[] frame) {
        PacketDistributor.sendToPlayer(player, new Frame(frame));
    }
}
