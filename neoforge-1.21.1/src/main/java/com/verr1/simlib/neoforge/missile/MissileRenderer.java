package com.verr1.simlib.neoforge.missile;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;

/**
 * Minimal renderer for the SimLib missile (NeoForge variant). A registered renderer is
 * mandatory — the entity renderer dispatcher NPEs without one. Visual feedback comes
 * from the exhaust particles and the explosion.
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
