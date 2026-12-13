package com.verr1.simlib.core.feedback;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** A single save-local checkpoint. Never overwrite unreadable or newer data on startup. */
final class FeedbackStore {
    private static final int MAGIC = 0x53464601; // SFF v1
    private final Path file;

    FeedbackStore(Path file) { this.file = file; }

    List<FeedbackEvent> read() throws IOException {
        if (Files.notExists(file)) return List.of();
        if (Files.size(file) > WorldFeedbackPool.MAX_BYTES + 12L) throw new IOException("Feedback snapshot too large");
        var crc = new CRC32C();
        try (var in = new DataInputStream(new CheckedInputStream(
                new BufferedInputStream(Files.newInputStream(file)), crc))) {
            if (in.readInt() != MAGIC) throw new IOException("Unknown feedback snapshot format");
            int count = in.readInt();
            if (count < 0 || count > WorldFeedbackPool.MAX_EVENTS) throw new IOException("Invalid event count");
            var result = new ArrayList<FeedbackEvent>(count);
            for (int i = 0; i < count; i++) {
                int length = in.readUnsignedShort();
                if (length > FeedbackEvent.MAX_ENCODED) throw new IOException("Invalid snapshot item size");
                byte[] bytes = new byte[length];
                in.readFully(bytes);
                result.add(FeedbackEvent.decode(bytes));
            }
            if ((int) crc.getValue() != in.readInt() || in.read() != -1)
                throw new IOException("Feedback snapshot checksum mismatch");
            return result;
        }
    }

    void write(List<FeedbackEvent> events) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        var crc = new CRC32C();
        try (var stream = new FileOutputStream(tmp.toFile());
             var out = new DataOutputStream(new CheckedOutputStream(new BufferedOutputStream(stream), crc))) {
            out.writeInt(MAGIC);
            out.writeInt(events.size());
            for (var event : events) {
                byte[] bytes = event.encode();
                out.writeShort(bytes.length);
                out.write(bytes);
            }
            out.writeInt((int) crc.getValue());
            out.flush();
            stream.getChannel().force(true);
        }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
