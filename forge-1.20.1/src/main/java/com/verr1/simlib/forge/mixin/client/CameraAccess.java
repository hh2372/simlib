package com.verr1.simlib.forge.mixin.client;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Accessors for the protected camera mutators. Vanilla {@link Camera} exposes position and
 * rotation only as protected setters; the camera rig needs them to move the viewpoint onto arrow
 * entities without subclassing or replacing the camera object.
 */
@Mixin(Camera.class)
public interface CameraAccess {

    @Invoker("setPosition")
    void simlib$setPosition(Vec3 position);

    /** Note the vanilla parameter order: yaw first, then pitch. */
    @Invoker("setRotation")
    void simlib$setRotation(float yRot, float xRot);
}
