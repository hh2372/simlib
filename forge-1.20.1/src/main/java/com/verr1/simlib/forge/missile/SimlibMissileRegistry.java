package com.verr1.simlib.forge.missile;

import com.verr1.simlib.forge.SimlibForgeMod;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Registration for the SimLib missile entity: a server-side entity driven by the LOD
 * world's seeker controllers (IR / active radar / SARH / passive / data link). The entity
 * is a plain Minecraft entity; the sensor physics stays in core.
 */
public final class SimlibMissileRegistry {

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, SimlibForgeMod.MOD_ID);

    public static final RegistryObject<EntityType<SimlibMissileEntity>> MISSILE_ENTITY =
            ENTITY_TYPES.register("missile",
                    () -> EntityType.Builder.<SimlibMissileEntity>of(SimlibMissileEntity::new, MobCategory.MISC)
                            .sized(0.5F, 0.5F)
                            .clientTrackingRange(6)
                            .updateInterval(10)
                            .build("missile"));

    private SimlibMissileRegistry() {
    }
}
