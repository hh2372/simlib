package com.verr1.simlib.core.feedback;

import com.verr1.simlib.core.feedback.WorldFeedbackPool.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class WorldFeedbackPoolTest implements Host {
    @TempDir Path directory;
    static final String DIM = "minecraft:overworld";
    static final Map<String, Policy> TYPES = Map.of(
            "demo:bell", new Policy(48, Mode.NOTIFY),
            "demo:change", new Policy(48, Mode.WHEN_LOADED),
            "demo:load", new Policy(0, Mode.REQUEST_LOAD));
    final AtomicLong clock = new AtomicLong();
    final List<FeedbackEvent> sent = new ArrayList<>(), applied = new ArrayList<>();
    final Set<Chunk> loaded = new HashSet<>(), tickets = new HashSet<>();
    boolean busy, fail;
    long cost;
    int requests;
    Result result = Result.DONE;
    Path file() { return directory.resolve("pending.sff"); }
    WorldFeedbackPool open(int actions) throws IOException {
        return new WorldFeedbackPool(file(), TYPES, new Budget(500_000, actions, 4, 2), clock::get);
    }
    FeedbackEvent event(String type, double x) {
        return new FeedbackEvent(UUID.randomUUID(), type, DIM, System.currentTimeMillis(), x, 20, -1, new byte[]{1, -1});
    }
    @Override public void broadcast(FeedbackEvent event, double radius) {
        assertEquals(48, radius);
        sent.add(event);
        clock.addAndGet(cost);
    }
    @Override public boolean loaded(Chunk chunk) { return loaded.contains(chunk); }
    @Override public boolean request(Chunk chunk) { requests++; return tickets.add(chunk); }
    @Override public void release(Chunk chunk) { assertTrue(tickets.remove(chunk)); }
    @Override public Result apply(FeedbackEvent event) {
        applied.add(event);
        if (fail) throw new IllegalStateException("deliberate callback failure");
        return busy ? Result.RETRY : result;
    }

    @Test void bytesRoundTripAndRegistrationIsolation() throws Exception {
        byte[] data = new byte[FeedbackEvent.MAX_PAYLOAD];
        new Random(73).nextBytes(data);
        var event = new FeedbackEvent(UUID.randomUUID(), "demo:bell", DIM, 123, 1, -60, -0.01, data);
        byte[] encoded = event.encode();
        byte original = data[0];
        data[0]++;
        event.payload()[0]++;
        var decoded = FeedbackEvent.decode(encoded);
        assertArrayEquals(event.payload(), decoded.payload());
        assertEquals(original, decoded.payload()[0]);
        assertEquals(event.id(), decoded.id());
        assertEquals(-0.01, decoded.z());
        List<byte[]> calls = new ArrayList<>();
        try (var ignored = FeedbackClient.registerBytes("demo:bell", calls::add)) {
            assertThrows(IllegalStateException.class, () -> FeedbackClient.register("demo:bell", e -> {}));
            assertTrue(FeedbackClient.dispatch(decoded));
            assertEquals(1, calls.size());
            assertArrayEquals(event.payload(), calls.get(0));
        }
        assertFalse(FeedbackClient.dispatch(decoded));
        assertThrows(IOException.class, () -> FeedbackEvent.decode(Arrays.copyOf(encoded, encoded.length - 1)));
        assertThrows(IOException.class, () -> FeedbackEvent.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        assertThrows(IllegalArgumentException.class, () -> event("bad", 0));
        assertThrows(IllegalArgumentException.class, () -> event("demo:test", Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new FeedbackEvent(UUID.randomUUID(),
                "demo:test", DIM, 0, 1, 1, 1, new byte[4097]));
    }

    @Test void singleNotificationNoLoadOrderedRetryAndNegativeCoordinates() throws Exception {
        var pool = open(32);
        var first = event("demo:change", -0.01);
        var second = event("demo:change", -16);
        assertEquals(Admission.UNKNOWN_TYPE, pool.submit(event("demo:missing", 2)));
        assertEquals(Admission.ACCEPTED, pool.submit(first));
        assertEquals(Admission.DUPLICATE, pool.submit(first));
        pool.submit(second);
        pool.tick(this);
        assertEquals(List.of(first, second), sent);
        assertTrue(applied.isEmpty());
        assertEquals(0, requests);
        loaded.add(new Chunk(DIM, -1, -1));
        busy = true;
        pool.tick(this);
        assertTrue(pool.isPending(first.id()));
        busy = false;
        pool.tick(this);
        pool.tick(this);
        assertEquals(List.of(first, first, second), applied);
        assertEquals(2, sent.size());
        assertEquals(1, pool.stats().retries());
        assertEquals(0, pool.stats().pending());
    }

    @Test void sameChunkLaterRequestUnblocksNaturalWaitWithoutReordering() throws Exception {
        var pool = open(32);
        var first = event("demo:change", 4);
        var second = event("demo:load", 8);
        pool.submit(first);
        pool.tick(this);
        assertEquals(0, requests);
        pool.submit(second);
        pool.tick(this);
        assertEquals(1, requests);
        loaded.add(new Chunk(DIM, 0, -1));
        pool.tick(this);
        pool.tick(this);
        assertEquals(List.of(first, second), applied);
        assertTrue(tickets.isEmpty());
        assertEquals(List.of(first), sent);
    }

    @Test void ticketsAreRateLimitedSharedAndReleased() throws Exception {
        var pool = open(32);
        for (int x : new int[]{0, 1, 16, 32}) pool.submit(event("demo:load", x));
        pool.tick(this);
        assertEquals(1, requests);
        clock.addAndGet(249_999_999L);
        pool.tick(this);
        assertEquals(1, requests);
        clock.incrementAndGet();
        pool.tick(this);
        assertEquals(2, tickets.size());
        clock.addAndGet(500_000_000L);
        pool.tick(this);
        assertEquals(2, requests);
        loaded.add(new Chunk(DIM, 0, -1));
        pool.tick(this);
        pool.tick(this);
        pool.tick(this);
        assertEquals(2, applied.size());
        assertEquals(3, requests);
        assertTrue(sent.isEmpty());
        pool.close(this);
        assertTrue(tickets.isEmpty());
    }

    @Test void checkpointRestoresOnlyWorkAndKeepsMissingAddOn() throws Exception {
        var first = open(32);
        var world = event("demo:change", 2);
        first.submit(world);
        first.submit(event("demo:bell", 2));
        first.tick(this);
        assertEquals(2, sent.size());
        first.checkpoint(Runnable::run);
        first.close(this);
        assertEquals(Admission.CLOSED, first.submit(world));
        var missing = new WorldFeedbackPool(file(), Map.of(), Budget.defaults());
        missing.tick(this);
        assertTrue(missing.isPending(world.id()));
        missing.close(this);
        var second = open(32);
        loaded.add(new Chunk(DIM, 0, -1));
        second.tick(this);
        assertEquals(2, sent.size());
        assertEquals(List.of(world.id()), applied.stream().map(FeedbackEvent::id).toList());
        second.close(this);
        assertEquals(0, open(32).stats().pending());
        byte[] data = Files.readAllBytes(file());
        data[data.length - 1]++;
        Files.write(file(), data);
        assertThrows(IOException.class, () -> open(32));
        assertArrayEquals(data, Files.readAllBytes(file()));
    }

    @Test void timeCountAndExpiryLimitTransientBursts() throws Exception {
        var pool = open(3);
        pool.submit(new FeedbackEvent(UUID.randomUUID(), "demo:bell", DIM, 0, 1, 2, 3, new byte[0]));
        for (int i = 0; i < 50; i++) pool.submit(event("demo:bell", 1));
        pool.tick(this);
        assertEquals(1, pool.stats().expired());
        assertEquals(2, sent.size());
        cost = 600_000;
        pool.tick(this);
        assertEquals(3, sent.size());
        assertEquals(47, pool.stats().notifications());
        assertEquals(600, pool.stats().lastMicros());
        pool.close(this);
        assertFalse(Files.exists(file()));
    }

    @Test void parallelProducersBackpressureAndLateCheckpoint() throws Exception {
        var pool = open(32);
        var ids = ConcurrentHashMap.<UUID>newKeySet();
        IntStream.range(0, 5000).parallel().forEach(i -> {
            var event = new FeedbackEvent(UUID.randomUUID(), "demo:load", DIM, 1, i, 2, 0, new byte[4096]);
            Admission admission = pool.submit(event);
            if (admission == Admission.ACCEPTED) ids.add(event.id());
            else assertEquals(Admission.FULL, admission);
        });
        assertTrue(pool.stats().rejected() > 0);
        assertEquals(5000, pool.stats().rejected() + ids.size());
        var writer = Executors.newSingleThreadExecutor();
        try {
            pool.checkpoint(writer);
            pool.close(this);
        } finally {
            writer.shutdown();
        }
        var restored = open(32);
        assertEquals(ids.size(), restored.stats().pending());
        assertTrue(ids.stream().allMatch(restored::isPending));
    }

    @Test void failedHandlerDoesNotPoisonOtherChunksOrRebroadcast() throws Exception {
        var pool = open(5);
        var first = event("demo:change", 2);
        pool.submit(first);
        loaded.add(new Chunk(DIM, 0, -1));
        fail = true;
        pool.tick(this);
        assertEquals(1, pool.stats().failures());
        fail = false;
        result = Result.DISCARD;
        pool.submit(event("demo:change", 20));
        loaded.add(new Chunk(DIM, 1, -1));
        pool.tick(this);
        assertEquals(1, pool.stats().discarded());
        assertTrue(pool.isPending(first.id()));
        for (int i = 0; i < 100; i++) pool.tick(this);
        assertFalse(pool.isPending(first.id()));
        assertEquals(2, sent.size());
    }
}
