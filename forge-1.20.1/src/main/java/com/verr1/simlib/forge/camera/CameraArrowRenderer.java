package com.verr1.simlib.forge.camera;

import net.minecraft.client.renderer.entity.ArrowRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/**
 * Concrete {@link ArrowRenderer} for the camera arrows. Vanilla's ArrowRenderer is abstract and
 * its concrete subclasses are typed to vanilla arrow classes, so the camera arrows need their own
 * subclass. Reuses vanilla projectile textures: the speed arrow looks like a normal arrow, the
 * lock arrow uses the golden spectral texture so both are easy to tell apart while flying.
 */
public class CameraArrowRenderer extends ArrowRenderer<SimlibCameraArrow> {

    private static final ResourceLocation SPEED_TEXTURE =
            new ResourceLocation("textures/entity/projectiles/arrow.png");
    private static final ResourceLocation LOCK_TEXTURE =
            new ResourceLocation("textures/entity/projectiles/spectral_arrow.png");

    public CameraArrowRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public ResourceLocation getTextureLocation(SimlibCameraArrow entity) {
        return entity instanceof LockCameraArrow ? LOCK_TEXTURE : SPEED_TEXTURE;
    }
}
