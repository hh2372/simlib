package com.verr1.simlib.minecraft;

import com.verr1.simlib.core.feedback.FeedbackEvent;
import com.verr1.simlib.core.feedback.WorldFeedbackPool;
import com.verr1.simlib.core.feedback.WorldFeedbackPool.*;
import net.minecraft.Util;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.util.*;

/** Common Forge/NeoForge add-on API. Register types during mod initialization. */
public final class SimlibFeedback implements Host {
    @FunctionalInterface
    public interface Handler {
        /** Server tick, anchor chunk available. Recheck current world state before editing it. */
        Result apply(ServerLevel level, FeedbackEvent event);
    }

    /** Capture this session-bound reference before starting asynchronous work. */
    @FunctionalInterface
    public interface Sender {
        Admission submit(FeedbackEvent event);

        default Admission send(String type, String dimension, double x, double y, double z, byte[] bytes) {
            return submit(new FeedbackEvent(UUID.randomUUID(), type, dimension, System.currentTimeMillis(), x, y, z, bytes));
        }
    }

    private record Entry(Policy policy, Handler handler) {}
    private static final Map<String, Entry> ENTRIES = new HashMap<>();
    private static final TicketType<ChunkPos> TICKET = TicketType.create("simlib_feedback",
            Comparator.comparingLong(ChunkPos::toLong), 120);
    private static final System.Logger LOG = System.getLogger(SimlibFeedback.class.getName());
    private static volatile SimlibFeedback active;

    private final MinecraftServer server;
    private final WorldFeedbackPool pool;
    private final Map<String, ResourceKey<Level>> dimensions = new HashMap<>();

    /** Client notification only. Radius is measured in blocks from the event position. */
    public static void register(String type, double radius) {
        register(type, radius, Mode.NOTIFY, null);
    }

    /** Zero radius suppresses client delivery. REQUEST_LOAD can cause world generation. */
    public static synchronized void register(String type, double radius, Mode mode, Handler handler) {
        FeedbackEvent.checkKey(type);
        if (active != null) throw new IllegalStateException("Register feedback types before server start");
        if ((mode == Mode.NOTIFY) != (handler == null)) throw new IllegalArgumentException("Invalid handler for " + mode);
        if (ENTRIES.putIfAbsent(type, new Entry(new Policy(radius, mode), handler)) != null)
            throw new IllegalStateException("Duplicate server feedback type " + type);
    }

    static synchronized List<String> notificationTypes() {
        return ENTRIES.entrySet().stream().filter(e -> e.getValue().policy.radius() > 0)
                .map(Map.Entry::getKey).sorted().toList();
    }

    public static Sender sender(MinecraftServer server) {
        var session = active;
        if (session == null || session.server != server) return event -> Admission.CLOSED;
        return session.pool::submit;
    }

    public static String status() {
        var session = active;
        return session == null ? "feedback=offline" : "feedback=" + session.pool.stats();
    }

    private SimlibFeedback(MinecraftServer server) throws IOException {
        this.server = server;
        var policies = new HashMap<String, Policy>();
        ENTRIES.forEach((key, entry) -> policies.put(key, entry.policy));
        var file = server.getWorldPath(LevelResource.ROOT).resolve("simlib/feedback/pending.sff");
        pool = new WorldFeedbackPool(file, policies, Budget.defaults());
    }

    public static synchronized void start(MinecraftServer server) {
        if (active != null) throw new IllegalStateException("Feedback session already active");
        try {
            active = new SimlibFeedback(server);
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.ERROR, "Feedback disabled to preserve unreadable save data", failure);
        }
    }

    public static void tick(MinecraftServer server) {
        var session = active;
        if (session == null || session.server != server) return;
        session.pool.tick(session);
        if (server.getTickCount() % 100 == 0) session.pool.checkpoint(Util.ioPool());
    }

    public static synchronized void stop(MinecraftServer server) {
        var session = active;
        if (session == null || session.server != server) return;
        active = null;
        try {
            session.pool.close(session);
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.ERROR, "Could not save pending world feedback", failure);
        }
    }

    private ServerLevel level(String dimension) {
        var key = dimensions.computeIfAbsent(dimension, id ->
                ResourceKey.create(Registries.DIMENSION, Objects.requireNonNull(ResourceLocation.tryParse(id))));
        return server.getLevel(key);
    }

    @Override public void broadcast(FeedbackEvent event, double radius) {
        SimlibSync.broadcast(event, radius);
    }

    @Override public boolean loaded(Chunk key) {
        var level = level(key.dimension());
        return level != null && level.getChunkSource().getChunkNow(key.x(), key.z()) != null;
    }

    @Override public boolean request(Chunk key) {
        var level = level(key.dimension());
        if (level == null) return false;
        var pos = new ChunkPos(key.x(), key.z());
        level.getChunkSource().addRegionTicket(TICKET, pos, 0, pos);
        return true;
    }

    @Override public void release(Chunk key) {
        var level = level(key.dimension());
        if (level == null) return;
        var pos = new ChunkPos(key.x(), key.z());
        level.getChunkSource().removeRegionTicket(TICKET, pos, 0, pos);
    }

    @Override public Result apply(FeedbackEvent event) {
        return ENTRIES.get(event.type()).handler.apply(level(event.dimension()), event);
    }
}
