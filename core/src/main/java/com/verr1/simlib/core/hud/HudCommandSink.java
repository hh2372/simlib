package com.verr1.simlib.core.hud;

/** Platform renderer adapter for one immutable HUD frame. */
public interface HudCommandSink {
    default void beginFrame(HudFrame frame) {
    }

    default void endFrame(HudFrame frame) {
    }

    void render(HudRenderCommand command);
}
