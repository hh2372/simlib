package com.verr1.simlib.core.hud;

/**
 * One immutable, platform-neutral draw command. Coordinates are screen pixels; colors are
 * packed ARGB. IDs let the interpolator match a command across two captured frames.
 */
public sealed interface HudRenderCommand
        permits HudRectCommand, HudLineCommand, HudTextCommand, HudImageCommand, HudBoxCommand {

    String id();

    HudLayer layer();
}
