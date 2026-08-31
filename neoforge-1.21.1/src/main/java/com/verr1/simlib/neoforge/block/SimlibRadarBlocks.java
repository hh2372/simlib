package com.verr1.simlib.neoforge.block;

import com.verr1.simlib.neoforge.SimlibNeoForgeMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/**
 * Radar device block registry. {@code rwr_antenna} is also declared in the
 * {@code simlib:rwr_receiver} block tag so receivers are recognized without any Java hook.
 */
public final class SimlibRadarBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(Registries.BLOCK, SimlibNeoForgeMod.MOD_ID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(Registries.ITEM, SimlibNeoForgeMod.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, SimlibNeoForgeMod.MOD_ID);

    public static final Supplier<Block> RADAR_ANTENNA = BLOCKS.register(
            "radar_antenna",
            () -> new RadarDeviceBlock(
                    RadarDeviceKind.SEARCH,
                    Block.Properties.ofFullCopy(Blocks.IRON_BLOCK).noOcclusion()
            )
    );
    public static final Supplier<Block> FIRE_CONTROL_RADAR = BLOCKS.register(
            "fire_control_radar",
            () -> new RadarDeviceBlock(
                    RadarDeviceKind.FIRE_CONTROL,
                    Block.Properties.ofFullCopy(Blocks.IRON_BLOCK).noOcclusion()
            )
    );
    public static final Supplier<Block> RWR_ANTENNA = BLOCKS.register(
            "rwr_antenna",
            () -> new RadarDeviceBlock(
                    RadarDeviceKind.RWR,
                    Block.Properties.ofFullCopy(Blocks.IRON_BLOCK).noOcclusion()
            )
    );

    public static final Supplier<BlockEntityType<SimlibRadarBlockEntity>> RADAR_DEVICE_BE =
            BLOCK_ENTITIES.register(
                    "radar_device",
                    () -> BlockEntityType.Builder.of(
                            SimlibRadarBlockEntity::new,
                            RADAR_ANTENNA.get(),
                            FIRE_CONTROL_RADAR.get(),
                            RWR_ANTENNA.get()
                    ).build(null)
            );

    public static final Supplier<Item> RADAR_ANTENNA_ITEM = ITEMS.register(
            "radar_antenna",
            () -> new BlockItem(RADAR_ANTENNA.get(), new Item.Properties())
    );
    public static final Supplier<Item> FIRE_CONTROL_RADAR_ITEM = ITEMS.register(
            "fire_control_radar",
            () -> new BlockItem(FIRE_CONTROL_RADAR.get(), new Item.Properties())
    );
    public static final Supplier<Item> RWR_ANTENNA_ITEM = ITEMS.register(
            "rwr_antenna",
            () -> new BlockItem(RWR_ANTENNA.get(), new Item.Properties())
    );

    private SimlibRadarBlocks() {
    }
}
