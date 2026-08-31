package com.verr1.simlib.forge.camera;

import com.verr1.simlib.forge.SimlibForgeMod;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client renderer registration for the camera arrows. Without a renderer
 * {@code EntityRenderDispatcher.getRenderer} returns null for the entity type and
 * {@code LevelRenderer.renderLevel} NPEs the moment an arrow enters the view. The vanilla
 * {@code ArrowRenderer} base works for any {@link net.minecraft.world.entity.projectile.AbstractArrow}
 * but is abstract, hence the small {@link CameraArrowRenderer} subclass.
 */
@Mod.EventBusSubscriber(
        modid = SimlibForgeMod.MOD_ID,
        value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.MOD
)
public final class CameraClientRenderers {

    private CameraClientRenderers() {
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(SimlibCameraRegistry.SPEED_CAMERA_ARROW.get(), CameraArrowRenderer::new);
        event.registerEntityRenderer(SimlibCameraRegistry.LOCK_CAMERA_ARROW.get(), CameraArrowRenderer::new);
        event.registerEntityRenderer(
                com.verr1.simlib.forge.missile.SimlibMissileRegistry.MISSILE_ENTITY.get(),
                com.verr1.simlib.forge.missile.MissileRenderer::new);
    }
}
