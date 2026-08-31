package com.verr1.simlib.neoforge;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

/**
 * Per-dimension LOD world identity shared by every NeoForge adapter. The key is the dimension
 * id with the colon replaced by an underscore so it is safe to use as a directory name; core
 * routes terrain, entities, radars and surfaces per this id.
 */
public final class SimlibWorldIds {
    private SimlibWorldIds() {
    }

    public static String of(ServerLevel level) {
        ResourceLocation id = level.dimension().location();
        return id.getNamespace() + "_" + id.getPath();
    }
}
