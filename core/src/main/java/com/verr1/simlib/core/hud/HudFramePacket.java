package com.verr1.simlib.core.hud;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;

/**
 * Platform-neutral wire codec for one computed {@link HudFrame}. The server builds the frame
 * from the owning player's camera and viewport and ships the resulting screen-space commands;
 * the client decodes, interpolates and rasterizes. PPI/IR images are deflated and can be
 * omitted when unchanged ({@link #encode(HudFrame, Map)}): the receiver keeps the previous
 * image under the same key, so an omitted image means "no pixel change".
 */
public final class HudFramePacket {
    private static final int MAGIC = 0x534c4855;
    private static final int FORMAT_VERSION = 1;

    private static final byte TAG_RECT = 0;
    private static final byte TAG_LINE = 1;
    private static final byte TAG_TEXT = 2;
    private static final byte TAG_IMAGE = 3;
    private static final byte TAG_BOX = 4;

    private static final int MAX_COMMANDS = 65_536;
    private static final int MAX_IMAGES = 4_096;
    private static final int MAX_IMAGE_EDGE = 16_384;
    private static final int MAX_COMPRESSED_IMAGE_BYTES = 16_777_216;

    private HudFramePacket() {
    }

    /** Encodes a frame with every image included. */
    public static byte[] encode(HudFrame frame) {
        return encode(frame, null);
    }

    /**
     * Encodes a frame, optionally skipping images whose RGBA hash is unchanged since the last
     * send. When {@code imageHashes} is non-null it is updated with the hashes actually sent.
     */
    public static byte[] encode(HudFrame frame, Map<String, Integer> imageHashes) {
        Objects.requireNonNull(frame, "frame");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeInt(MAGIC);
                out.writeInt(FORMAT_VERSION);
                out.writeLong(frame.timestampNanos());
                out.writeLong(frame.version());
                out.writeLong(frame.captureNanos());
                writeNullableString(out, frame.worldId());
                writeNullableString(out, frame.radarId());
                writeNullableString(out, frame.irSeekerId());
                List<HudRenderCommand> commands = frame.commands();
                out.writeInt(commands.size());
                for (HudRenderCommand command : commands) {
                    writeCommand(out, command);
                }
                List<HudImageData> images = frame.images();
                List<HudImageData> toSend = new ArrayList<>(images.size());
                for (HudImageData image : images) {
                    int hash = Arrays.hashCode(image.rgba());
                    if (imageHashes != null && Integer.valueOf(hash).equals(imageHashes.get(image.key()))) {
                        continue;
                    }
                    toSend.add(image);
                    if (imageHashes != null) {
                        imageHashes.put(image.key(), hash);
                    }
                }
                out.writeInt(toSend.size());
                for (HudImageData image : toSend) {
                    writeImage(out, image);
                }
            }
            return bytes.toByteArray();
        } catch (IOException error) {
            throw new IllegalStateException("failed to encode HudFrame", error);
        }
    }

    public static HudFrame decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != MAGIC) {
                throw new IllegalArgumentException("not a SimLib HUD frame packet");
            }
            if (in.readInt() != FORMAT_VERSION) {
                throw new IllegalArgumentException("unsupported HUD frame format");
            }
            long timestampNanos = in.readLong();
            long version = in.readLong();
            long captureNanos = in.readLong();
            String worldId = readNullableString(in);
            String radarId = readNullableString(in);
            String irSeekerId = readNullableString(in);
            int commandCount = in.readInt();
            if (commandCount < 0 || commandCount > MAX_COMMANDS) {
                throw new IllegalArgumentException("invalid HUD command count " + commandCount);
            }
            List<HudRenderCommand> commands = new ArrayList<>(commandCount);
            for (int index = 0; index < commandCount; index++) {
                commands.add(readCommand(in));
            }
            int imageCount = in.readInt();
            if (imageCount < 0 || imageCount > MAX_IMAGES) {
                throw new IllegalArgumentException("invalid HUD image count " + imageCount);
            }
            List<HudImageData> images = new ArrayList<>(imageCount);
            for (int index = 0; index < imageCount; index++) {
                images.add(readImage(in));
            }
            return new HudFrame(
                    timestampNanos, version, captureNanos,
                    worldId, radarId, irSeekerId, commands, images
            );
        } catch (IOException error) {
            throw new IllegalArgumentException("failed to decode HudFrame", error);
        }
    }

    private static void writeCommand(DataOutputStream out, HudRenderCommand command) throws IOException {
        out.writeUTF(command.id());
        out.writeByte(command.layer().ordinal());
        if (command instanceof HudRectCommand rect) {
            out.writeByte(TAG_RECT);
            out.writeDouble(rect.x());
            out.writeDouble(rect.y());
            out.writeDouble(rect.width());
            out.writeDouble(rect.height());
            out.writeInt(rect.colorArgb());
        } else if (command instanceof HudLineCommand line) {
            out.writeByte(TAG_LINE);
            out.writeDouble(line.x1());
            out.writeDouble(line.y1());
            out.writeDouble(line.x2());
            out.writeDouble(line.y2());
            out.writeInt(line.colorArgb());
            out.writeDouble(line.lineWidth());
        } else if (command instanceof HudTextCommand text) {
            out.writeByte(TAG_TEXT);
            out.writeDouble(text.x());
            out.writeDouble(text.y());
            out.writeUTF(text.text());
            out.writeInt(text.colorArgb());
            out.writeDouble(text.scale());
        } else if (command instanceof HudImageCommand image) {
            out.writeByte(TAG_IMAGE);
            out.writeDouble(image.x());
            out.writeDouble(image.y());
            out.writeDouble(image.width());
            out.writeDouble(image.height());
            out.writeUTF(image.imageKey());
            out.writeDouble(image.alpha());
        } else if (command instanceof HudBoxCommand box) {
            out.writeByte(TAG_BOX);
            out.writeDouble(box.x());
            out.writeDouble(box.y());
            out.writeDouble(box.width());
            out.writeDouble(box.height());
            out.writeInt(box.colorArgb());
            out.writeUTF(box.label());
            out.writeDouble(box.labelOffsetX());
            out.writeDouble(box.labelOffsetY());
        } else {
            throw new IllegalArgumentException(
                    "unsupported HUD command " + command.getClass().getName()
            );
        }
    }

    private static HudRenderCommand readCommand(DataInputStream in) throws IOException {
        String id = in.readUTF();
        int layerOrdinal = in.readByte() & 0xff;
        HudLayer[] layers = HudLayer.values();
        if (layerOrdinal >= layers.length) {
            throw new IllegalArgumentException("invalid HUD layer " + layerOrdinal);
        }
        HudLayer layer = layers[layerOrdinal];
        int tag = in.readByte() & 0xff;
        return switch (tag) {
            case TAG_RECT -> new HudRectCommand(
                    id, layer,
                    in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                    in.readInt()
            );
            case TAG_LINE -> new HudLineCommand(
                    id, layer,
                    in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                    in.readInt(), in.readDouble()
            );
            case TAG_TEXT -> new HudTextCommand(
                    id, layer,
                    in.readDouble(), in.readDouble(), in.readUTF(),
                    in.readInt(), in.readDouble()
            );
            case TAG_IMAGE -> new HudImageCommand(
                    id, layer,
                    in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                    in.readUTF(), in.readDouble()
            );
            case TAG_BOX -> new HudBoxCommand(
                    id, layer,
                    in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                    in.readInt(), in.readUTF(), in.readDouble(), in.readDouble()
            );
            default -> throw new IllegalArgumentException("unknown HUD command tag " + tag);
        };
    }

    private static void writeImage(DataOutputStream out, HudImageData image) throws IOException {
        out.writeUTF(image.key());
        out.writeInt(image.width());
        out.writeInt(image.height());
        byte[] rgba = image.rgba();
        ByteArrayOutputStream compressedBytes = new ByteArrayOutputStream(Math.max(64, rgba.length));
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(
                compressedBytes, new Deflater(Deflater.DEFAULT_COMPRESSION)
        )) {
            deflater.write(rgba);
        }
        byte[] compressed = compressedBytes.toByteArray();
        out.writeInt(compressed.length);
        out.write(compressed);
    }

    private static HudImageData readImage(DataInputStream in) throws IOException {
        String key = in.readUTF();
        int width = in.readInt();
        int height = in.readInt();
        int compressedLength = in.readInt();
        if (width <= 0 || height <= 0
                || width > MAX_IMAGE_EDGE || height > MAX_IMAGE_EDGE
                || compressedLength < 0 || compressedLength > MAX_COMPRESSED_IMAGE_BYTES) {
            throw new IllegalArgumentException("invalid HUD image header");
        }
        byte[] compressed = new byte[compressedLength];
        in.readFully(compressed);
        byte[] rgba = new byte[width * height * 4];
        Inflater inflater = new Inflater();
        inflater.setInput(compressed);
        int inflated = 0;
        try {
            while (inflated < rgba.length) {
                int count = inflater.inflate(rgba, inflated, rgba.length - inflated);
                if (count == 0 && inflater.finished()) {
                    break;
                }
                if (count == 0 && inflater.needsInput()) {
                    break;
                }
                inflated += count;
            }
        } catch (DataFormatException error) {
            throw new IllegalArgumentException("corrupt HUD image data", error);
        } finally {
            inflater.end();
        }
        if (inflated != rgba.length) {
            throw new IllegalArgumentException("HUD image payload size mismatch");
        }
        return new HudImageData(key, width, height, rgba);
    }

    private static void writeNullableString(DataOutputStream out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) {
            out.writeUTF(value);
        }
    }

    private static String readNullableString(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }
}
