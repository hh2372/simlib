package com.verr1.simlib.neoforge.missile;

import com.verr1.simlib.neoforge.SimlibNeoForgeMod;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Client renderer registration for the SimLib missile. Without a renderer
 * {@code EntityRenderDispatcher.getRenderer} returns null and {@code LevelRenderer} NPEs
 * the moment a missile enters the view (the same failure the camera arrows hit).
 */
@EventBusSubscriber(
        modid = SimlibNeoForgeMod.MOD_ID,
        value = Dist.CLIENT,
        bus = EventBusSubscriber.Bus.MOD
)
public final class MissileClientRenderers {

    private MissileClientRenderers() {
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(SimlibMissileRegistry.MISSILE_ENTITY.get(), MissileRenderer::new);
    }
}
