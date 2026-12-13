package com.verr1.simlib.core.sync;

import com.verr1.simlib.core.feedback.FeedbackEvent;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/** Session-bound producer. The edit lambda runs immediately, without Minecraft world access. */
public final class StateSender {
    public enum Admission { ACCEPTED, FULL, CLOSED, TOO_LARGE }
    public enum Result { APPLIED, UNCHANGED, CLOSED, FULL, TOO_LARGE, NEEDS_ANCHOR }
    public record Submission(Admission admission, CompletionStage<Result> result) {}
    public record Anchor(String dimension, double x, double y, double z) {
        public Anchor {
            FeedbackEvent.checkKey(dimension);
            if (!(Math.abs(x) < 30_000_000 && Math.abs(z) < 30_000_000 && Double.isFinite(y)))
                throw new IllegalArgumentException("Invalid sync position");
        }
    }
    public static final class Edit {
        private Anchor anchor;
        private final Map<Integer, byte[]> fields = new TreeMap<>();
        private Edit() {}

        public Edit anchor(String dimension, double x, double y, double z) {
            anchor = new Anchor(dimension, x, y, z);
            return this;
        }
        public Edit set(int id, byte[] value) {
            SyncFields.check(id, Objects.requireNonNull(value));
            fields.put(id, value.clone());
            return this;
        }
        public Edit clear(int id) {
            SyncFields.check(id, null);
            fields.put(id, null);
            return this;
        }
    }

    record Command(SyncWire.Key key, Anchor anchor, SyncFields fields, boolean delete,
                   CompletableFuture<Result> result) {}
    static final class Inbox {
        private final ArrayDeque<Command> commands = new ArrayDeque<>();
        private int bytes;
        private boolean closed;

        synchronized Admission offer(Command cmd) {
            if (closed) return Admission.CLOSED;
            if (cmd.fields.size > 8192) return Admission.TOO_LARGE;
            if (commands.size() >= 16384 || bytes + cmd.fields.size > 8 << 20) return Admission.FULL;
            commands.add(cmd);
            bytes += cmd.fields.size;
            return Admission.ACCEPTED;
        }
        synchronized Command poll() {
            var cmd = commands.poll();
            if (cmd != null) bytes -= cmd.fields.size;
            return cmd;
        }
        void close() {
            synchronized (this) { closed = true; }
            Command cmd;
            while ((cmd = poll()) != null) cmd.result.complete(Result.CLOSED);
        }
    }

    private final Inbox inbox;
    private final int type;

    StateSender(Inbox inbox, int type) { this.inbox = inbox; this.type = type; }

    public Submission edit(long id, Consumer<Edit> action) {
        var edit = new Edit();
        action.accept(edit);
        return submit(id, edit.anchor, new SyncFields(edit.fields), false);
    }

    public Submission remove(long id) { return submit(id, null, SyncFields.EMPTY, true); }

    private Submission submit(long id, Anchor anchor, SyncFields fields, boolean delete) {
        if (id < 0) throw new IllegalArgumentException("Negative sync ID");
        var future = new CompletableFuture<Result>();
        var admission = inbox.offer(new Command(new SyncWire.Key(type, id), anchor, fields, delete, future));
        if (admission != Admission.ACCEPTED) future.complete(Result.valueOf(admission.name()));
        return new Submission(admission, future.minimalCompletionStage());
    }
}
