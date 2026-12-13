package com.verr1.simlib.core.sync;

import com.verr1.simlib.core.feedback.*;
import com.verr1.simlib.core.sync.StateSender.*;
import org.junit.jupiter.api.*;
import java.io.IOException;
import java.util.*;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;
import static com.verr1.simlib.core.sync.SyncWire.*;

class SyncProtocolTest {
    static final String WORLD = "minecraft:overworld", EVENT_NAME = "example:chime", STATE = "example:marker";
    final Set<String> denied = new HashSet<>();
    final SyncServer<String> server = new SyncServer<>(List.of(EVENT_NAME),
            List.of(new SyncServer.Rule<>(STATE, 1, 64, (player, id) -> !denied.contains(player))), 1_000_000_000);
    final StateSender sender = server.sender(STATE);
    final SyncClient client = new SyncClient();
    final List<String> calls = new ArrayList<>();
    final List<byte[]> frames = new ArrayList<>();
    final List<FeedbackEvent> notices = new ArrayList<>();
    final Map<Long, SyncFields> snapshots = new HashMap<>();
    final BitSet all = BitSet.valueOf(new byte[]{3});
    AutoCloseable events, states;

    @BeforeEach void setup() {
        states = SyncClient.registerState(STATE, 1, new SyncClient.Listener() {
            public void onFull(long id, SyncFields f) { calls.add("full"); snapshots.put(id, f); }
            public void onPatch(long id, SyncFields f, Set<Integer> changed, Set<Integer> removed) {
                calls.add("patch " + changed + " " + removed);
                snapshots.put(id, f);
            }
            public void onRemove(long id) { calls.add("remove"); snapshots.remove(id); }
            public void onReset() { calls.add("reset"); snapshots.clear(); }
        });
        events = FeedbackClient.register(EVENT_NAME, notices::add);
    }

    @AfterEach void close() throws Exception {
        server.close();
        events.close();
        states.close();
    }

    void observe(String p, double x) { server.observe(p, new Anchor(WORLD, x, 0, 0)); }
    void deliver() {
        server.tick((p, bytes) -> {
            frames.add(bytes);
            byte[] control = client.receive(WORLD, bytes);
            if (control != null) server.receive(p, control);
            return true;
        });
    }
    void connect() {
        observe("A", 0);
        deliver();
        assertEquals(OPEN, frames.get(0)[0]);
        frames.clear();
    }
    void create(long id, int x) {
        sender.edit(id, e -> e.anchor(WORLD, x, 0, 0).set(0, new byte[]{1}).set(1, new byte[100]));
    }
    FeedbackEvent event() {
        return new FeedbackEvent(UUID.randomUUID(), EVENT_NAME, WORLD, System.currentTimeMillis(),
                0.125, -4, 3, new byte[]{1, 2, 3});
    }

    @Test void burstKeepsAllIdsAndNeverReplays() throws Exception {
        connect();
        var list = IntStream.range(0, 32).mapToObj(i -> event()).toList();
        list.forEach(e -> server.broadcast(e, 10));
        server.broadcast(event(), 1);
        deliver();
        assertEquals(1, frames.size());
        assertEquals(list.stream().map(FeedbackEvent::id).toList(), notices.stream().map(FeedbackEvent::id).toList());
        for (int i = 0; i < list.size(); i++) {
            assertArrayEquals(list.get(i).payload(), notices.get(i).payload());
            assertEquals(list.get(i).createdMillis(), notices.get(i).createdMillis());
            assertEquals(list.get(i).x(), notices.get(i).x());
        }
        assertNull(client.receive(WORLD, frames.get(0)));
        assertEquals(32, notices.size());
        var bytes = list.stream().map(e -> item(Item.notice(0, e), e.createdMillis())).toList();
        assertEquals(1548, batch(1, 1, 123, bytes).length);
        deliver();
        assertEquals(1, frames.size());
    }

    @Test void rollbackEmptyDeletionAndRecreation() {
        connect();
        create(1, 1);
        create(2, 2);
        sender.remove(2);
        deliver();
        assertEquals(List.of("full"), calls);
        byte[] source = {2};
        sender.edit(1, e -> e.set(0, source));
        sender.edit(1, e -> e.set(0, new byte[]{1}));
        deliver();
        assertEquals(1, frames.size());
        sender.edit(1, e -> e.set(0, source));
        source[0] = 7;
        deliver();
        assertEquals("patch [0] []", calls.get(1));
        assertEquals(2, snapshots.get(1L).get(0)[0]);
        sender.edit(1, e -> e.clear(0).set(63, new byte[0]));
        deliver();
        assertEquals("patch [63] [0]", calls.get(2));
        assertNull(snapshots.get(1L).get(0));
        assertEquals(0, snapshots.get(1L).get(63).length);
        sender.remove(1);
        create(1, 1);
        deliver();
        assertEquals("full", calls.get(3));
        assertNull(snapshots.get(1L).get(63));
        sender.remove(1);
        deliver();
        assertTrue(snapshots.isEmpty());
    }

    @Test void separateBaselinesForSlowPlayerAndLateJoin() throws Exception {
        var opens = new HashMap<String, Open>();
        var captures = new HashMap<String, List<Item>>();
        var stalled = new HashSet<String>();
        java.util.function.BiPredicate<String, byte[]> link = (p, frame) -> {
            if (stalled.contains(p)) return false;
            try {
                if (frame[0] == OPEN) {
                    var hello = readOpen(frame);
                    opens.put(p, hello);
                    server.receive(p, ready(hello.epoch(), 2, all));
                } else captures.put(p, readBatch(frame, opens.get(p), all).items());
            } catch (IOException e) { throw new AssertionError(e); }
            return true;
        };
        observe("A", 0); observe("B", 0);
        server.tick(link);
        create(1, 0);
        server.tick(link);
        stalled.add("B");
        sender.edit(1, e -> e.set(3, new byte[]{3}));
        server.tick(link);
        observe("C", 0);
        sender.edit(1, e -> e.set(0, new byte[]{4}));
        server.tick(link);
        stalled.clear();
        sender.edit(1, e -> e.set(0, new byte[]{5}));
        server.tick(link);
        assertEquals(Set.of(0), captures.get("A").get(0).fields().ids());
        assertEquals(Set.of(0, 3), captures.get("B").get(0).fields().ids());
        assertEquals(FULL, captures.get("C").get(0).op());
        assertEquals(5, captures.get("C").get(0).fields().get(0)[0]);
    }

    @Test void movementPermissionsDisconnectAndDimension() {
        connect();
        create(1, -64);
        deliver();
        observe("A", 2);
        deliver();
        assertTrue(snapshots.isEmpty());
        observe("A", -10);
        deliver();
        denied.add("A");
        server.refresh("A");
        deliver();
        assertEquals(List.of("full", "remove", "full", "remove"), calls);
        denied.clear();
        server.refresh("A");
        deliver();
        server.observe("A", new Anchor("demo:other", 0, 0, 0));
        server.tick((p, packet) -> {
            var response = client.receive("demo:other", packet);
            assertNotNull(response);
            server.receive(p, response);
            return true;
        });
        assertEquals("reset", calls.get(calls.size() - 1));
        assertTrue(snapshots.isEmpty());
        server.forget("A");
        assertEquals(0, server.stats().observers());
    }

    @Test void corruptedBatchAndGapTriggerNewEpochWithoutPartialCallbacks() throws Exception {
        connect();
        create(3, 1);
        server.broadcast(event(), 30);
        server.tick((p, bytes) -> { frames.add(bytes); return true; });
        var data = frames.get(0);
        var control = client.receive(WORLD, Arrays.copyOf(data, data.length - 1));
        assertEquals(RESYNC, control[0]);
        assertTrue(notices.isEmpty());
        assertTrue(calls.isEmpty());
        server.receive("A", control);
        deliver();
        deliver();
        assertEquals(List.of("reset", "full"), calls);
        assertTrue(notices.isEmpty());
        assertNull(client.receive(WORLD, data));
        var change = new Item(PATCH, new Key(1, 3), 99, 100, new SyncFields(Map.of(0, new byte[]{1})), null);
        var broken = batch(2, 2, 1, List.of(item(Item.notice(0, event()), 1), item(change, 1)));
        assertEquals(RESYNC, client.receive(WORLD, broken)[0]);
        assertTrue(notices.isEmpty());
        var next = new SyncClient();
        next.receive(WORLD, open(1, WORLD, List.of(new Type(EVENT_NAME, false, 1))));
        assertEquals(RESYNC, next.receive(WORLD, batch(1, 2, 0, List.of(item(Item.notice(0, event()), 0))))[0]);
    }

    @Test void unsupportedTypesAndMalformedControls() throws Exception {
        byte[] hello = open(7, WORLD, List.of(new Type(EVENT_NAME, false, 1), new Type(STATE, true, 2),
                new Type("missing:type", true, 1)));
        assertNull(client.receive("other:world", hello));
        assertEquals(BitSet.valueOf(new byte[]{1}), control(client.receive(WORLD, hello), 3).ready());
        assertThrows(IOException.class, () -> control(new byte[]{1, 7, 127}, 2));
        assertThrows(IOException.class, () -> control(new byte[]{2, 7}, 2));
        assertThrows(IOException.class, () -> readOpen(Arrays.copyOf(hello, hello.length + 1)));
        observe("B", 0);
        server.receive("B", new byte[43]);
        assertEquals(1, server.stats().invalidControls());
    }

    @Test void expiredBeforeHandshakeAndMinimumPatchSize() throws Exception {
        observe("A", 0);
        server.broadcast(new FeedbackEvent(UUID.randomUUID(), EVENT_NAME, WORLD, 0, 0, 0, 0, new byte[0]), 1);
        deliver();
        assertEquals(1, server.stats().dropped());
        for (int i = 0; i < 128; i++) {
            int value = i;
            sender.edit(1, e -> e.anchor(WORLD, 0, 0, 0).set(0, new byte[]{(byte) value}).set(1, new byte[0]));
        }
        deliver();
        sender.edit(1, e -> e.set(0, new byte[]{1}));
        deliver();
        // At version 128, the two-byte baseline would cost as much as the unchanged field.
        assertEquals(List.of("full", "full"), calls);
        assertTrue(notices.isEmpty());
    }

    @Test void concurrentProducersAndIdleTick() {
        connect();
        IntStream.range(0, 512).parallel().forEach(id -> create(id, 1));
        for (int i = 0; i < 8; i++) deliver();
        assertEquals(512, snapshots.size());
        int before = frames.size();
        for (int i = 0; i < 20; i++) {
            observe("A", i);
            deliver();
        }
        assertEquals(before, frames.size());
    }

    @Test void queuedNoticeSupportAndBackpressure() throws Exception {
        observe("A", 0);
        for (int i = 0; i < 300; i++) server.broadcast(event(), 30);
        deliver();
        assertEquals(44, server.stats().dropped());
        deliver();
        deliver();
        assertEquals(256, notices.size());
        server.forget("A");
        observe("B", 0);
        server.tick((player, bytes) -> {
            try {
                var hello = readOpen(bytes);
                server.receive(player, ready(hello.epoch(), 2, new BitSet()));
            } catch (IOException failure) { throw new AssertionError(failure); }
            return true;
        });
        create(1, 1);
        server.broadcast(event(), 30);
        server.tick((player, bytes) -> fail("No registered types, no traffic"));
    }

    @Test void randomEditsWithDelayedTransportConverge() {
        connect();
        var expected = new HashMap<Long, Integer>();
        var rng = new Random(33);
        for (int tick = 0; tick < 200; tick++) {
            for (int i = 0; i < 12; i++) {
                long id = rng.nextInt(30);
                int value = rng.nextInt(8);
                if (value == 0) {
                    sender.remove(id);
                    expected.remove(id);
                } else {
                    sender.edit(id, e -> e.anchor(WORLD, 0, 0, 0).set(4, new byte[]{(byte) value}));
                    expected.put(id, value);
                }
            }
            if (rng.nextBoolean()) server.tick((p, packet) -> false);
            else {
                deliver();
                assertEquals(expected.keySet(), snapshots.keySet());
                expected.forEach((id, v) -> assertEquals(v.intValue(), snapshots.get(id).get(4)[0]));
            }
        }
        deliver();
        assertEquals(expected.keySet(), snapshots.keySet());
        assertEquals(0, server.stats().resets());
    }

    @Test void largePayloadsSplitAtObjectBoundaryAndStopRejectsOldHandles() {
        connect();
        for (int i = 0; i < 12; i++) {
            sender.edit(i, e -> e.anchor(WORLD, 0, 0, 0).set(0, new byte[4096]).set(1, new byte[4000]));
        }
        for (int i = 0; i < 15; i++) deliver();
        assertEquals(12, snapshots.size());
        assertTrue(frames.size() > 1);
        assertTrue(frames.stream().allMatch(bytes -> bytes.length <= 16384));
        var update = sender.edit(0, e -> e.set(3, new byte[200]));
        deliver();
        assertEquals(Result.TOO_LARGE, update.result().toCompletableFuture().join());
        assertNull(snapshots.get(0L).get(3));
        assertEquals(Admission.TOO_LARGE, sender.edit(0, e -> e.set(1, new byte[4096]).set(2, new byte[4096])).admission());
        server.close();
        assertEquals(Admission.CLOSED, sender.remove(1).admission());
    }
}
