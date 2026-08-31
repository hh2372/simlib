package com.verr1.simlib.forge.camera;

import com.verr1.simlib.forge.SimlibForgeMod;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Registration for the camera-arrow feature. The two arrow entities are distinguished by entity
 * type (not NBT), which works identically on server and client and needs no custom networking:
 * vanilla entity spawn packets carry the type.
 *
 * <p>The matching {@link ArrowItem}s let the vanilla bow shoot them unchanged: {@code BowItem}
 * accepts any {@code ArrowItem} as ammunition and calls {@code createArrow}, so no bow mixin is
 * required.
 */
public final class SimlibCameraRegistry {

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, SimlibForgeMod.MOD_ID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, SimlibForgeMod.MOD_ID);

    public static final RegistryObject<EntityType<SpeedCameraArrow>> SPEED_CAMERA_ARROW =
            ENTITY_TYPES.register("camera_arrow_speed",
                    () -> EntityType.Builder.<SpeedCameraArrow>of(SpeedCameraArrow::new, MobCategory.MISC)
                            .sized(0.5F, 0.5F)
                            .clientTrackingRange(4)
                            .updateInterval(20)
                            .build("camera_arrow_speed"));

    public static final RegistryObject<EntityType<LockCameraArrow>> LOCK_CAMERA_ARROW =
            ENTITY_TYPES.register("camera_arrow_lock",
                    () -> EntityType.Builder.<LockCameraArrow>of(LockCameraArrow::new, MobCategory.MISC)
                            .sized(0.5F, 0.5F)
                            .clientTrackingRange(4)
                            .updateInterval(20)
                            .build("camera_arrow_lock"));

    public static final RegistryObject<Item> SPEED_CAMERA_ARROW_ITEM = ITEMS.register("camera_arrow_speed",
            () -> new CameraArrowItem(new Item.Properties(), SpeedCameraArrow::new));

    public static final RegistryObject<Item> LOCK_CAMERA_ARROW_ITEM = ITEMS.register("camera_arrow_lock",
            () -> new CameraArrowItem(new Item.Properties(), LockCameraArrow::new));

    private SimlibCameraRegistry() {
    }
}
