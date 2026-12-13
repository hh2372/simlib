package com.verr1.simlib.forge;

import com.verr1.simlib.minecraft.SimlibSync;
import com.verr1.simlib.minecraft.SyncReceiver;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.Optional;

final class SyncNetwork implements SimlibSync.Transport {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("simlib", "sync_v1"), () -> "1",
            NetworkRegistry.acceptMissingOr("1"), NetworkRegistry.acceptMissingOr("1"));
    record Frame(byte[] bytes) {
        static Frame read(FriendlyByteBuf buf) { return new Frame(buf.readByteArray(32768)); }
        void write(FriendlyByteBuf buf) { buf.writeByteArray(bytes); }
    }
    record Control(byte[] bytes) {
        static Control read(FriendlyByteBuf buf) { return new Control(buf.readByteArray(42)); }
        void write(FriendlyByteBuf buf) { buf.writeByteArray(bytes); }
    }

    static void register() {
        CHANNEL.registerMessage(0, Frame.class, Frame::write, Frame::read, (p, supplier) -> {
                    var ctx = supplier.get();
                    ctx.enqueueWork(() -> {
                        var reply = SyncReceiver.receive(ctx.getNetworkManager(), p.bytes);
                        if (reply != null) CHANNEL.sendToServer(new Control(reply));
                    });
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, Control.class, Control::write, Control::read, (p, supplier) -> {
                    var ctx = supplier.get();
                    ctx.enqueueWork(() -> SimlibSync.receive(ctx.getSender(), p.bytes));
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    @Override public boolean supported(ServerPlayer player) {
        return CHANNEL.isRemotePresent(player.connection.connection);
    }

    @Override public void send(ServerPlayer player, byte[] frame) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Frame(frame));
    }
}
