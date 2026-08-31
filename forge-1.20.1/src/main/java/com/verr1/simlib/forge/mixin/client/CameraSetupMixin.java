package com.verr1.simlib.forge.mixin.client;

import com.verr1.simlib.forge.camera.CameraController;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The single position injection point: right after vanilla {@code Camera.setup} has placed the
 * camera on the (interpolated) player eye, the rig may override position and rotation when an
 * arrow bind is active. {@code Camera.setup} is invoked exactly once per rendered frame from
 * {@code GameRenderer.renderLevel}, and every downstream consumer (chunk culling frustum, level
 * renderer, fog, entity relative coordinates) reads the camera afterwards, so one tail override
 * moves the whole viewpoint consistently.
 *
 * <p>When no bind is active the method returns immediately and vanilla behaviour is untouched.
 */
@Mixin(Camera.class)
public abstract class CameraSetupMixin {

    @Inject(
            method = "setup(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
            at = @At("TAIL")
    )
    private void simlib$afterCameraSetup(
            BlockGetter level,
            Entity entity,
            boolean detached,
            boolean mirroredView,
            float partialTick,
            CallbackInfo ci
    ) {
        CameraController.get().applyCameraSetup((Camera) (Object) this, partialTick);
    }
}
