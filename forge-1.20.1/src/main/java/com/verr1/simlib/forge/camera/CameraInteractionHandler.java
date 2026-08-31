package com.verr1.simlib.forge.camera;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Right-click handling for the lock marker stick. Registered on both logical sides:
 *
 * <ul>
 *   <li>Client side records the lock point / clears it and shows chat feedback.</li>
 *   <li>Both sides cancel the interaction so right-clicking e.g. a chest with the marker never
 *       opens it. The client-side cancel also happens before the interaction packet is sent, so
 *       the server-side handler is only a belt-and-braces fallback.</li>
 * </ul>
 *
 * <p>Right-clicking air with a non-empty hand reaches {@code MultiPlayerGameMode.useItem}, which
 * fires {@link PlayerInteractEvent.RightClickItem} (RightClickEmpty only fires for an empty hand);
 * that path is used for unlocking. Locking sets the cancellation result to SUCCESS so vanilla does
 * not fall through from the (cancelled) block use into the item-use path within the same click.
 */
public final class CameraInteractionHandler {

    @SubscribeEvent
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND || !LockMarkers.isMarker(event.getItemStack())) {
            return;
        }
        if (event.getLevel().isClientSide()) {
            BlockPos pos = event.getPos();
            CameraController.get().setLockPoint(Vec3.atCenterOf(pos));
            event.getEntity().displayClientMessage(
                    Component.literal("锁定标记器：已锁定方块中心 " + pos.toShortString()), false);
        }
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (event.getHand() != InteractionHand.MAIN_HAND || !LockMarkers.isMarker(event.getItemStack())) {
            return;
        }
        if (event.getLevel().isClientSide()) {
            boolean cleared = CameraController.get().clearLockPoint();
            event.getEntity().displayClientMessage(
                    Component.literal(cleared
                            ? "锁定标记器：已取消锁定"
                            : "锁定标记器：当前没有锁定点"), false);
        }
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
    }
}
