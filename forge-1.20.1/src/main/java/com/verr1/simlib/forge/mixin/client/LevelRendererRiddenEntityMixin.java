package com.verr1.simlib.forge.mixin.client;

import com.verr1.simlib.forge.camera.CameraController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hides the camera-ridden entity from the render pass: when the rig binds the viewpoint to an
 * entity (ENTITY_RIDE nose camera), rendering that entity makes the missile model fill the
 * screen. Vanilla only skips the entity returned by {@code Minecraft.getCameraEntity()}, which
 * this rig deliberately never changes (movement/input stay player-anchored), so the ridden
 * entity must be suppressed here instead.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererRiddenEntityMixin {

    @Inject(method = "shouldShowEntityOutlines", at = @At("HEAD"), cancellable = true)
    private void simlib$hideRiddenEntity(CallbackInfoReturnable<Boolean> cir) {
        CameraController controller = CameraController.get();
        if (controller.getMode() == CameraController.Mode.ENTITY_RIDE && controller.isBoundActive()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(
            method = "renderEntity",
            at = @At("HEAD"),
            cancellable = true
    )
    private void simlib$skipRiddenEntity(Entity entity, double camX, double camY, double camZ,
                                         float partialTick, com.mojang.blaze3d.vertex.PoseStack poseStack,
                                         net.minecraft.client.renderer.MultiBufferSource bufferSource,
                                         CallbackInfo ci) {
        CameraController controller = CameraController.get();
        if (controller.getMode() != CameraController.Mode.ENTITY_RIDE || !controller.isBoundActive()) {
            return;
        }
        Entity ridden = controller.getBoundEntity();
        if (ridden != null && entity == ridden) {
            ci.cancel();
        }
    }
}
