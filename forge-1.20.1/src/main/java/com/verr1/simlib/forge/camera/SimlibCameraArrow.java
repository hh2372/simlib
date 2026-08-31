package com.verr1.simlib.forge.camera;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.Level;

/**
 * Base class for SimLib camera arrows. Camera arrows are regular projectiles in every gameplay
 * respect (flight, gravity, collision) so no server-side camera logic is needed: the client binds
 * to the entity purely for rendering the viewpoint.
 *
 * <p>They are not pickable up ({@link Pickup#DISALLOWED}) so a landed camera arrow never pollutes
 * inventories; it simply despawns like any other arrow.
 */
public abstract class SimlibCameraArrow extends AbstractArrow {

    protected SimlibCameraArrow(EntityType<? extends SimlibCameraArrow> type, Level level) {
        super(type, level);
        this.pickup = Pickup.DISALLOWED;
    }

    protected SimlibCameraArrow(EntityType<? extends SimlibCameraArrow> type, LivingEntity owner, Level level) {
        super(type, owner, level);
        this.pickup = Pickup.DISALLOWED;
    }

    /** Exposes the protected {@code inGround} flag so the client camera rig can release the bind. */
    public final boolean isInGround() {
        return this.inGround;
    }
}
