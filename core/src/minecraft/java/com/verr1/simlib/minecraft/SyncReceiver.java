package com.verr1.simlib.minecraft;

import com.verr1.simlib.core.sync.SyncClient;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;

/** Client-only bridge. Never retain the previous world's cache across a connection change. */
public final class SyncReceiver {
    private static final SyncClient CLIENT = new SyncClient();
    private static Connection bound;
    private static String dimension;
    private SyncReceiver() {}

    public static void clear() {
        CLIENT.reset();
        bound = null;
        dimension = null;
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (bound != null && (mc.level == null || mc.getConnection() == null
                || mc.getConnection().getConnection() != bound || !bound.isConnected()
                || !dimension.equals(mc.level.dimension().location().toString()))) clear();
    }

    public static byte[] receive(Connection connection, byte[] bytes) {
        tick();
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.getConnection() == null
                || mc.getConnection().getConnection() != connection || !connection.isConnected()) return null;
        bound = connection;
        dimension = mc.level.dimension().location().toString();
        return CLIENT.receive(dimension, bytes);
    }
}
