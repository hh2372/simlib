package com.verr1.simlib.forge.camera;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.verr1.simlib.forge.SimlibForgeMod;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Locale;

/**
 * Client-only glue for the camera rig. Everything here runs on the client thread: entity
 * join/leave drives bind/unbind, the client tick advances the tickDelta interpolation pairs, and
 * {@link ViewportEvent.ComputeCameraAngles} supplies the final yaw/pitch/roll (the only vanilla
 * hook point that can express roll).
 */
@Mod.EventBusSubscriber(modid = SimlibForgeMod.MOD_ID, value = net.minecraftforge.api.distmarker.Dist.CLIENT)
public final class CameraClientEvents {

    private CameraClientEvents() {
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide()) {
            return;
        }
        Entity entity = event.getEntity();
        CameraController controller = CameraController.get();
        if (entity instanceof SpeedCameraArrow arrow && !arrow.isInGround()) {
            controller.bind(arrow, CameraController.Mode.ARROW_SPEED);
        } else if (entity instanceof LockCameraArrow arrow && !arrow.isInGround()) {
            controller.bind(arrow, CameraController.Mode.ARROW_LOCK);
        }
    }

    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        CameraController controller = CameraController.get();
        if (controller.isBound() && event.getEntity() == currentBoundArrow(controller)) {
            controller.unbind();
        }
    }

    private static Entity currentBoundArrow(CameraController controller) {
        // Expose only through a small accessor to keep the field private.
        return controller.getBoundEntity();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            CameraController.get().clientTick();
        }
    }

    /**
     * Lowest priority so the rig has the final say after any other camera-affecting mod ran. When
     * the rig is idle and roll is zero nothing is modified, i.e. vanilla behaviour stays intact.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        CameraController controller = CameraController.get();
        float partialTick = (float) event.getPartialTick();
        if (controller.isBoundActive()) {
            // ENTITY_RIDE / PLAYER_ANCHOR keep mouse look: only arrow modes override yaw/pitch.
            if (controller.overridesRotation()) {
                event.setYaw(controller.interpolatedYaw(partialTick));
                event.setPitch(controller.interpolatedPitch(partialTick));
            }
            event.setRoll(event.getRoll() + controller.interpolatedRoll(partialTick));
        } else {
            float roll = controller.interpolatedRoll(partialTick);
            if (roll != 0.0F) {
                event.setRoll(event.getRoll() + roll);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        CameraController.get().onLoggedOut();
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cameraroll")
                .executes(context -> {
                    CameraController controller = CameraController.get();
                    String line = String.format(Locale.ROOT,
                            "cameraroll: 角速度 %.2f 度/秒，当前 roll %.1f 度，摄像头%s",
                            controller.getRollSpeedDegPerSec(),
                            controller.interpolatedRoll(1.0F),
                            controller.isBound() ? "绑定在箭矢上" : "在玩家身上");
                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.argument("degPerSec", DoubleArgumentType.doubleArg(-3600.0D, 3600.0D))
                        .executes(context -> {
                            CameraController controller = CameraController.get();
                            if (controller.isBound()) {
                                context.getSource().sendFailure(Component.literal(
                                        "摄像头正绑定在箭矢上，/cameraroll 仅在玩家视角下可用"));
                                return 0;
                            }
                            double speed = DoubleArgumentType.getDouble(context, "degPerSec");
                            controller.setRollSpeed(speed);
                            if (speed == 0.0D) {
                                controller.resetRoll();
                            }
                            context.getSource().sendSuccess(() -> Component.literal(
                                    speed == 0.0D
                                            ? "cameraroll：已停止滚转并复位 roll（角速度 0 度/秒）"
                                            : String.format(Locale.ROOT,
                                            "cameraroll：角速度设为 %.2f 度/秒（绕视线轴）", speed)), false);
                            return Command.SINGLE_SUCCESS;
                        })));
    }
}
