package com.verr1.simlib.core.hud;

import java.util.Comparator;

/** Sorts a frame by layer z-order and forwards every command to the platform sink. */
public final class HudCommandDispatcher {
    private HudCommandDispatcher() {
    }

    public static void render(HudFrame frame, HudCommandSink sink) {
        sink.beginFrame(frame);
        frame.commands().stream()
                .sorted(Comparator.comparingInt(command -> command.layer().ordinal()))
                .forEach(sink::render);
        sink.endFrame(frame);
    }
}
