package com.verr1.simlib.core.feedback;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/**
 * One save session. Producers only submit immutable events. The owner calls tick and close
 * on the server thread. Notifications are transient, world callbacks are checkpointed.
 */
public final class WorldFeedbackPool {
    static final int MAX_EVENTS = 65_536, MAX_BYTES = 16 << 20;
    private static final System.Logger LOG = System.getLogger(WorldFeedbackPool.class.getName());

    public enum Mode { NOTIFY, WHEN_LOADED, REQUEST_LOAD }
    public enum Result { DONE, RETRY, DISCARD }
    public enum Admission { ACCEPTED, FULL, CLOSED, UNKNOWN_TYPE, DUPLICATE }
    public record Policy(double radius, Mode mode) {
        public Policy {
            Objects.requireNonNull(mode);
            if (!(radius >= 0 && Double.isFinite(radius)) || (radius == 0 && mode == Mode.NOTIFY))
                throw new IllegalArgumentException("Expected a positive radius or zero for server-only work");
        }
    }
    public record Budget(long nanos, int events, int loadsPerSecond, int maxTickets) {
        public Budget {
            if (nanos < 1 || events < 1 || loadsPerSecond < 0 || maxTickets < 0)
                throw new IllegalArgumentException("Invalid feedback budget");
        }
        public static Budget defaults() {
            return new Budget(Long.getLong("simlib.feedback.nanos", 500_000L),
                    Integer.getInteger("simlib.feedback.events", 32),
                    Integer.getInteger("simlib.feedback.loadsPerSecond", 4),
                    Integer.getInteger("simlib.feedback.maxTickets", 4));
        }
    }
    public record Chunk(String dimension, int x, int z) {}
    public interface Host {
        void broadcast(FeedbackEvent event, double radius);
        boolean loaded(Chunk chunk);
        boolean request(Chunk chunk);
        void release(Chunk chunk);
        Result apply(FeedbackEvent event);
    }
    public record Stats(int pending, int notifications, int tickets, long rejected, long completed,
                        long discarded, long expired, long retries, long failures, long lastMicros) {}

    private static final class Bucket {
        final Chunk key;
        final ArrayDeque<FeedbackEvent> work = new ArrayDeque<>();
        int requesters;
        long nextTry;
        Bucket(Chunk key) { this.key = key; }
    }

    private final Map<String, Policy> policies;
    private final Budget budget;
    private final FeedbackStore store;
    private final LongSupplier clock;
    // Only queue bookkeeping is synchronized. No host call or disk I/O under the producer lock.
    private final LinkedHashMap<UUID, FeedbackEvent> pending = new LinkedHashMap<>();
    private final ArrayDeque<FeedbackEvent> incoming = new ArrayDeque<>(), notices = new ArrayDeque<>();
    private int pendingBytes, noticeBytes;
    private boolean closed;
    private long revision, rejected;
    private volatile long saved;
    private CompletableFuture<Void> checkpoint = CompletableFuture.completedFuture(null);

    // Server thread only. Held tickets get polled even with a large cold backlog.
    private final Map<Chunk, Bucket> buckets = new HashMap<>();
    private final ArrayDeque<Bucket> waiting = new ArrayDeque<>(), held = new ArrayDeque<>();
    private final Map<Chunk, Long> tickets = new HashMap<>();
    private long tick, nextRequest, completed, discarded, expired, retries, failures, lastMicros;
    private boolean preferHeld, preferNotice;

    public WorldFeedbackPool(Path file, Map<String, Policy> policies, Budget budget) throws IOException {
        this(file, policies, budget, System::nanoTime);
    }

    WorldFeedbackPool(Path file, Map<String, Policy> policies, Budget budget, LongSupplier clock) throws IOException {
        this.policies = Map.copyOf(policies);
        this.budget = budget;
        this.clock = clock;
        this.store = new FeedbackStore(file);
        nextRequest = clock.getAsLong();
        var missing = new HashSet<String>();
        for (var event : store.read()) {
            if (pending.put(event.id(), event) != null || (pendingBytes += event.cost()) > MAX_BYTES)
                throw new IOException("Invalid saved feedback queue");
            var policy = policies.get(event.type());
            if (policy != null && policy.mode != Mode.NOTIFY) enqueue(event);
            else if (missing.add(event.type()))
                LOG.log(System.Logger.Level.WARNING, "Retaining unregistered world feedback " + event.type());
        }
    }

    /** Use a stable ID for retrying a rejected submission. Only pending world IDs are deduplicated. */
    public synchronized Admission submit(FeedbackEvent event) {
        if (closed) return Admission.CLOSED;
        var policy = policies.get(event.type());
        if (policy == null) return Admission.UNKNOWN_TYPE;
        if (pending.containsKey(event.id())) return Admission.DUPLICATE;
        boolean world = policy.mode != Mode.NOTIFY;
        boolean notify = policy.radius > 0;
        if ((world && (pending.size() >= MAX_EVENTS || pendingBytes + event.cost() > MAX_BYTES))
                || (notify && (notices.size() >= MAX_EVENTS || noticeBytes + event.cost() > MAX_BYTES))) {
            rejected++;
            return Admission.FULL;
        }
        if (world) {
            pending.put(event.id(), event);
            pendingBytes += event.cost();
            incoming.add(event);
            revision++;
        }
        if (notify) {
            notices.add(event);
            noticeBytes += event.cost();
        }
        return Admission.ACCEPTED;
    }

    private void enqueue(FeedbackEvent event) {
        Chunk key = new Chunk(event.dimension(), (int) Math.floor(event.x()) >> 4, (int) Math.floor(event.z()) >> 4);
        Bucket target = buckets.computeIfAbsent(key, k -> {
            var bucket = new Bucket(k);
            waiting.add(bucket);
            return bucket;
        });
        target.work.add(event);
        if (policies.get(event.type()).mode == Mode.REQUEST_LOAD) target.requesters++;
    }

    private synchronized FeedbackEvent pollNotice() {
        var event = notices.poll();
        if (event != null) noticeBytes -= event.cost();
        return event;
    }

    private synchronized FeedbackEvent pollIncoming() { return incoming.poll(); }

    public synchronized boolean isPending(UUID id) { return pending.containsKey(id); }

    /** Read from the server thread. */
    public synchronized Stats stats() {
        return new Stats(pending.size(), notices.size(), tickets.size(), rejected, completed, discarded,
                expired, retries, failures, lastMicros);
    }

    public void tick(Host host) {
        long start = clock.getAsLong();
        tick++;
        // Ingest a bounded number before polling. Alternating service avoids starving either lane.
        for (int i = 0; i < budget.events && (i == 0 || clock.getAsLong() - start < budget.nanos / 4); i++) {
            var e = pollIncoming();
            if (e == null) break;
            enqueue(e);
        }
        int probes = Math.min(waiting.size() + held.size(), 128);
        int actions = 0;
        boolean more = true;
        while (actions < budget.events && clock.getAsLong() - start < budget.nanos) {
            preferNotice = !preferNotice;
            if (more && (preferNotice || probes == 0)) {
                FeedbackEvent e = pollNotice();
                if (e != null) {
                    if (System.currentTimeMillis() - e.createdMillis() > 2000) expired++;
                    else try {
                        host.broadcast(e, policies.get(e.type()).radius);
                    } catch (RuntimeException ex) {
                        failure("broadcast", e, ex);
                    }
                    actions++;
                    continue;
                }
                more = false;
            }
            if (probes == 0) break;
            probes--;
            preferHeld = !preferHeld;
            var q = !held.isEmpty() && (preferHeld || waiting.isEmpty()) ? held : waiting;
            Bucket bucket = q.remove();
            try {
                if (process(host, bucket)) actions++;
            } catch (RuntimeException ex) {
                bucket.nextTry = tick + 100;
                failure("apply", bucket.work.element(), ex);
                actions++;
            } finally {
                if (bucket.work.isEmpty() || tick >= tickets.getOrDefault(bucket.key, Long.MAX_VALUE))
                    release(host, bucket.key);
                if (bucket.work.isEmpty()) buckets.remove(bucket.key);
                else (tickets.containsKey(bucket.key) ? held : waiting).add(bucket);
            }
        }
        lastMicros = (clock.getAsLong() - start) / 1000;
    }

    private boolean process(Host host, Bucket bucket) {
        if (bucket.nextTry > tick) return false;
        var event = bucket.work.element();
        var key = bucket.key;
        if (!host.loaded(key)) {
            long now = clock.getAsLong();
            if (bucket.requesters > 0 && budget.loadsPerSecond > 0
                    && !tickets.containsKey(key) && tickets.size() < budget.maxTickets && now - nextRequest >= 0) {
                nextRequest = now + 1_000_000_000L / budget.loadsPerSecond;
                if (host.request(key)) tickets.put(key, tick + 100);
                return true;
            }
            return false;
        }
        Result result = Objects.requireNonNull(host.apply(event));
        if (result == Result.RETRY) {
            retries++;
            bucket.nextTry = tick + 1;
        } else {
            bucket.work.remove();
            if (policies.get(event.type()).mode == Mode.REQUEST_LOAD) bucket.requesters--;
            synchronized (this) {
                pending.remove(event.id());
                pendingBytes -= event.cost();
                revision++;
            }
            if (result == Result.DONE) completed++;
            else discarded++;
        }
        return true;
    }

    private void failure(String stage, FeedbackEvent e, RuntimeException ex) {
        failures++;
        LOG.log(System.Logger.Level.WARNING, "Feedback " + stage + " failed for " + e.type() + " " + e.id(), ex);
    }

    private void release(Host host, Chunk key) {
        if (tickets.remove(key) != null) host.release(key);
    }

    /** Coalesce periodic checkpoints on the platform I/O pool. */
    public void checkpoint(Executor executor) {
        if (!checkpoint.isDone()) return;
        synchronized (this) {
            if (closed || saved == revision) return;
        }
        checkpoint = CompletableFuture.runAsync(() -> {
            try {
                save();
            } catch (IOException ex) {
                LOG.log(System.Logger.Level.ERROR, "Feedback checkpoint failed", ex);
            }
        }, executor);
    }

    private void save() throws IOException {
        long version;
        List<FeedbackEvent> snapshot;
        synchronized (this) {
            if (saved == revision) return;
            version = revision;
            snapshot = List.copyOf(pending.values());
        }
        store.write(snapshot);
        saved = version;
    }

    /** Stop producers before the last checkpoint. Expired effects are never replayed. */
    public void close(Host host) throws IOException {
        synchronized (this) {
            closed = true;
            notices.clear();
            noticeBytes = 0;
        }
        for (var key : List.copyOf(tickets.keySet())) release(host, key);
        checkpoint.join();
        save();
        // A producer can still hold the now-closed session handle.
        synchronized (this) {
            pending.clear();
            incoming.clear();
            pendingBytes = 0;
        }
        buckets.clear();
        waiting.clear();
        held.clear();
    }
}
