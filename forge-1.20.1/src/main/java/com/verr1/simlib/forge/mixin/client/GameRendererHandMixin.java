package com.verr1.simlib.forge.mixin.client;

import com.verr1.simlib.forge.camera.CameraController;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses the first-person hand while the camera rides an arrow; a floating hand at the arrow
 * position would break the illusion and does not correspond to any real limb position.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererHandMixin {

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void simlib$skipHandWhenOnArrow(PoseStack poseStack, Camera camera, float partialTick, CallbackInfo ci) {
        if (CameraController.get().isBoundActive()) {
            ci.cancel();
        }
    }
}
