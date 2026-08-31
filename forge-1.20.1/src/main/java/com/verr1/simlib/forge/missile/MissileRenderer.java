package com.verr1.simlib.forge.missile;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;

/**
 * Minimal renderer for the SimLib missile: the entity exists so Minecraft can spawn and
 * track it; visual feedback comes from the exhaust particles and the explosion. A
 * registered renderer is mandatory — the entity renderer dispatcher NPEs without one.
 */
public final class MissileRenderer extends EntityRenderer<SimlibMissileEntity> {
    public MissileRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public ResourceLocation getTextureLocation(SimlibMissileEntity entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
