package com.verr1.simlib.neoforge.missile;

import com.verr1.simlib.neoforge.SimlibNeoForgeMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/**
 * NeoForge 1.21.1 registration for the SimLib missile entity — mirrors the Forge
 * 1.20.1 registry; only the registry API differs.
 */
public final class SimlibMissileRegistry {

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, SimlibNeoForgeMod.MOD_ID);

    public static final Supplier<EntityType<SimlibMissileEntity>> MISSILE_ENTITY =
            ENTITY_TYPES.register("missile",
                    () -> EntityType.Builder.<SimlibMissileEntity>of(SimlibMissileEntity::new, MobCategory.MISC)
                            .sized(0.5F, 0.5F)
                            .clientTrackingRange(6)
                            .updateInterval(10)
                            .build("missile"));

    private SimlibMissileRegistry() {
    }
}
