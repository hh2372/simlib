package com.verr1.simlib.forge.camera;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Camera arrow 2: while flying, the client camera rides this arrow and always looks at the lock
 * point chosen with the lock marker stick; without a lock point it falls back to the velocity
 * direction (same as {@link SpeedCameraArrow}).
 */
public class LockCameraArrow extends SimlibCameraArrow {

    public LockCameraArrow(EntityType<? extends LockCameraArrow> type, Level level) {
        super(type, level);
    }

    public LockCameraArrow(Level level, LivingEntity owner) {
        super(SimlibCameraRegistry.LOCK_CAMERA_ARROW.get(), owner, level);
    }

    @Override
    protected ItemStack getPickupItem() {
        return new ItemStack(SimlibCameraRegistry.LOCK_CAMERA_ARROW_ITEM.get());
    }
}
