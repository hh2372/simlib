package com.verr1.simlib.forge.camera;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Camera arrow 1: while flying, the client camera rides this arrow and looks along its velocity.
 * The behaviour is selected purely by entity type, which keeps both server and client free of NBT
 * sniffing.
 */
public class SpeedCameraArrow extends SimlibCameraArrow {

    public SpeedCameraArrow(EntityType<? extends SpeedCameraArrow> type, Level level) {
        super(type, level);
    }

    public SpeedCameraArrow(Level level, LivingEntity owner) {
        super(SimlibCameraRegistry.SPEED_CAMERA_ARROW.get(), owner, level);
    }

    @Override
    protected ItemStack getPickupItem() {
        return new ItemStack(SimlibCameraRegistry.SPEED_CAMERA_ARROW_ITEM.get());
    }
}
