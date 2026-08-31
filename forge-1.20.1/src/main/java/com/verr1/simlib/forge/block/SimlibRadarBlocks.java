package com.verr1.simlib.forge.block;

import com.verr1.simlib.forge.SimlibForgeMod;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Radar device block registry. {@code rwr_antenna} is also declared in the
 * {@code simlib:rwr_receiver} block tag so the existing VS tracker treats it as an antenna
 * without any extra Java hook.
 */
public final class SimlibRadarBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, SimlibForgeMod.MOD_ID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, SimlibForgeMod.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, SimlibForgeMod.MOD_ID);

    public static final RegistryObject<Block> RADAR_ANTENNA = BLOCKS.register(
            "radar_antenna",
            () -> new RadarDeviceBlock(
                    RadarDeviceKind.SEARCH,
                    Block.Properties.copy(Blocks.IRON_BLOCK).noOcclusion()
            )
    );
    public static final RegistryObject<Block> FIRE_CONTROL_RADAR = BLOCKS.register(
            "fire_control_radar",
            () -> new RadarDeviceBlock(
                    RadarDeviceKind.FIRE_CONTROL,
                    Block.Properties.copy(Blocks.IRON_BLOCK).noOcclusion()
            )
    );
    public static final RegistryObject<Block> RWR_ANTENNA = BLOCKS.register(
            "rwr_antenna",
            () -> new RadarDeviceBlock(
                    RadarDeviceKind.RWR,
                    Block.Properties.copy(Blocks.IRON_BLOCK).noOcclusion()
            )
    );

    public static final RegistryObject<BlockEntityType<SimlibRadarBlockEntity>> RADAR_DEVICE_BE =
            BLOCK_ENTITIES.register(
                    "radar_device",
                    () -> BlockEntityType.Builder.of(
                            SimlibRadarBlockEntity::new,
                            RADAR_ANTENNA.get(),
                            FIRE_CONTROL_RADAR.get(),
                            RWR_ANTENNA.get()
                    ).build(null)
            );

    public static final RegistryObject<Item> RADAR_ANTENNA_ITEM = ITEMS.register(
            "radar_antenna",
            () -> new BlockItem(RADAR_ANTENNA.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> FIRE_CONTROL_RADAR_ITEM = ITEMS.register(
            "fire_control_radar",
            () -> new BlockItem(FIRE_CONTROL_RADAR.get(), new Item.Properties())
    );
    public static final RegistryObject<Item> RWR_ANTENNA_ITEM = ITEMS.register(
            "rwr_antenna",
            () -> new BlockItem(RWR_ANTENNA.get(), new Item.Properties())
    );

    private SimlibRadarBlocks() {
    }
}
