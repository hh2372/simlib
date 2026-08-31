package com.verr1.simlib.forge.camera;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The lock marker is a vanilla stick carrying a SimLib NBT flag, so no custom item registration is
 * needed and the marker interoperates with any inventory, chest or dispenser. Detection checks the
 * flag (plus the stick type), which survives renaming; the custom hover name is only a courtesy.
 */
public final class LockMarkers {

    public static final String TAG_KEY = "simlib_lock_marker";

    public static boolean isMarker(ItemStack stack) {
        if (!stack.is(Items.STICK) || !stack.hasTag()) {
            return false;
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.getBoolean(TAG_KEY);
    }

    public static ItemStack createMarkerStack() {
        ItemStack stack = new ItemStack(Items.STICK);
        stack.getOrCreateTag().putBoolean(TAG_KEY, true);
        stack.setHoverName(Component.literal("锁定标记器"));
        return stack;
    }

    private LockMarkers() {
    }
}
