package com.verr1.simlib.minecraft;

import com.verr1.simlib.core.feedback.FeedbackEvent;
import com.verr1.simlib.core.sync.StateSender;
import com.verr1.simlib.core.sync.SyncServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;
import java.util.function.BiPredicate;

/** Shared add-on API. Types are registered at mod initialization. */
public final class SimlibSync {
    public interface Transport {
        boolean supported(ServerPlayer player);
        void send(ServerPlayer player, byte[] frame);
    }

    private static final Map<String, SyncServer.Rule<ServerPlayer>> TYPES = new LinkedHashMap<>();
    private static volatile SimlibSync active;
    private final MinecraftServer server;
    private final SyncServer<ServerPlayer> sync;
    private final Transport transport;
    private final Set<ServerPlayer> connected = Collections.newSetFromMap(new IdentityHashMap<>());

    /** Permission checks run on the logical server thread. */
    public static synchronized SyncServer.Rule<ServerPlayer> registerState(
            String name, int schema, double radius, BiPredicate<ServerPlayer, Long> allowed) {
        if (active != null) throw new IllegalStateException("Register sync types before server start");
        var rule = new SyncServer.Rule<>(name, schema, radius, allowed);
        if (TYPES.putIfAbsent(name, rule) != null) throw new IllegalStateException("Duplicate sync type " + name);
        return rule;
    }

    public static StateSender sender(MinecraftServer server, SyncServer.Rule<ServerPlayer> type) {
        var session = active;
        if (session == null || session.server != server || TYPES.get(type.name()) != type)
            throw new IllegalStateException("No matching sync session or type");
        return session.sync.sender(type.name());
    }

    /** Invoke on the server thread after changing an observer's permissions. */
    public static void refresh(ServerPlayer player) {
        var session = active;
        if (session != null && session.connected.contains(player)) session.sync.refresh(player);
    }

    private SimlibSync(MinecraftServer server, Transport transport) {
        this.server = server;
        this.transport = transport;
        sync = new SyncServer<>(SimlibFeedback.notificationTypes(), TYPES.values());
    }

    public static synchronized void start(MinecraftServer server, Transport transport) {
        if (active != null) throw new IllegalStateException("Sync session already running");
        active = new SimlibSync(server, transport);
    }

    public static synchronized void stop(MinecraftServer server) {
        if (active == null || active.server != server) return;
        var old = active;
        active = null;
        old.sync.close();
        old.connected.clear();
    }

    public static void receive(ServerPlayer player, byte[] bytes) {
        var session = active;
        if (session != null && session.connected.contains(player)) session.sync.receive(player, bytes);
    }

    static void broadcast(FeedbackEvent event, double radius) {
        var session = active;
        if (session != null) session.sync.broadcast(event, radius);
    }

    public static String status() {
        var session = active;
        return session == null ? "sync=offline" : "sync=" + session.sync.stats();
    }

    public static void tick(MinecraftServer server) {
        var session = active;
        if (session == null || session.server != server) return;
        if (!session.sync.hasTypes()) { SimlibFeedback.tick(server); return; }
        session.updatePlayers();
        SimlibFeedback.tick(server);
        session.sync.tick(session::send);
    }

    private void updatePlayers() {
        // Respawn can reuse the entity ID with a different ServerPlayer instance.
        Set<ServerPlayer> live = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var player : server.getPlayerList().getPlayers()) {
            if (transport.supported(player)) live.add(player);
        }
        for (var previous : connected) if (!live.contains(previous)) sync.forget(previous);
        for (var player : live) {
            sync.observe(player, new StateSender.Anchor(player.level().dimension().location().toString(),
                    player.getX(), player.getY(), player.getZ()));
        }
        connected.clear();
        connected.addAll(live);
    }

    private boolean send(ServerPlayer player, byte[] bytes) {
        try {
            transport.send(player, bytes);
            return true;
        } catch (RuntimeException failure) {
            System.getLogger(SimlibSync.class.getName()).log(System.Logger.Level.WARNING,
                    "Failed to send sync frame", failure);
            return false;
        }
    }
}
