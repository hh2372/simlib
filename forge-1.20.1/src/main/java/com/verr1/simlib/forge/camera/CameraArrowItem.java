package com.verr1.simlib.forge.camera;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Camera arrow ammunition. Stays a plain {@link ArrowItem} so any vanilla bow still accepts it
 * (ammo detection is an {@code instanceof ArrowItem} scan), and additionally supports direct
 * right-click launch so the camera chain never depends on bow recognition quirks of the
 * surrounding modpack: holding the item and right-clicking throws it like a projectile.
 */
public class CameraArrowItem extends ArrowItem {

    /** Creates the matching camera arrow entity for this ammunition. */
    public interface ArrowFactory {
        SimlibCameraArrow create(Level level, LivingEntity shooter);
    }

    private static final float LAUNCH_POWER = 2.4F;
    private static final float LAUNCH_INACCURACY = 1.0F;
    private static final int LAUNCH_COOLDOWN_TICKS = 10;

    private final ArrowFactory factory;

    public CameraArrowItem(Properties properties, ArrowFactory factory) {
        super(properties);
        this.factory = factory;
    }

    @Override
    public AbstractArrow createArrow(Level level, ItemStack stack, LivingEntity shooter) {
        return factory.create(level, shooter);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide) {
            SimlibCameraArrow arrow = factory.create(level, player);
            arrow.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0F,
                    LAUNCH_POWER, LAUNCH_INACCURACY);
            level.addFreshEntity(arrow);
        }
        player.getCooldowns().addCooldown(this, LAUNCH_COOLDOWN_TICKS);
        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
}
