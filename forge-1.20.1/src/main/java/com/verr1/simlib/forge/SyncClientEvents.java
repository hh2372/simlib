package com.verr1.simlib.forge;

import com.verr1.simlib.minecraft.SyncReceiver;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = "simlib", value = Dist.CLIENT)
public final class SyncClientEvents {
    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { SyncReceiver.clear(); }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) SyncReceiver.tick();
    }
}
