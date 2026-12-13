package com.verr1.simlib.neoforge;

import com.verr1.simlib.minecraft.SyncReceiver;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = "simlib", value = Dist.CLIENT)
public final class SyncClientEvents {
    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { SyncReceiver.clear(); }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        SyncReceiver.tick();
    }
}
