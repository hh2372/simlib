package com.verr1.simlib.core.world;

import java.util.concurrent.ArrayBlockingQueue;

public final class LodEntityTripleBuffer {
    private static final int BUFFER_COUNT = 3;

    private final ArrayBlockingQueue<LodEntityFrame> idleFrames = new ArrayBlockingQueue<>(BUFFER_COUNT);

    public LodEntityTripleBuffer() {
        for (int i = 0; i < BUFFER_COUNT; i++) {
            idleFrames.add(new LodEntityFrame());
        }
    }

    public LodEntityFrame acquireWriteFrame() {
        return idleFrames.poll();
    }

    public void release(LodEntityFrame frame) {
        if (frame == null) {
            return;
        }
        frame.clear();
        idleFrames.offer(frame);
    }

    public int idleFrameCount() {
        return idleFrames.size();
    }
}
