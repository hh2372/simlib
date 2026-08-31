package com.verr1.simlib.forge;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.verr1.simlib.forge.hud.SimlibHudRenderer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client-side diagnostic commands. In singleplayer the integrated server shares the client JVM,
 * so toggling {@link SimlibForgeMod#serverWorkEnabled} from a client command takes effect on the
 * server tick immediately — an A/B test for whether SimLib server-side work (terrain ingest,
 * entity sync, ship surface scan) is involved in stalls such as the VS physics-queue warnings,
 * without rebuilds or restarts.
 */
@Mod.EventBusSubscriber(modid = SimlibForgeMod.MOD_ID, value = Dist.CLIENT)
public final class SimlibClientCommands {

    private SimlibClientCommands() {
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("simlibtick")
                .executes(context -> {
                    String line = String.format(
                            "simlibtick: 服务端工作=%s，HUD=%s（用法：simlibtick on|off）",
                            SimlibForgeMod.serverWorkEnabled ? "开" : "关",
                            SimlibHudRenderer.hudEnabled ? "开" : "关");
                    context.getSource().sendSuccess(() -> Component.literal(line), false);
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.literal("on").executes(context -> setEnabled(context, true)))
                .then(Commands.literal("off").executes(context -> setEnabled(context, false))));
    }

    private static int setEnabled(CommandContext<CommandSourceStack> context, boolean enabled) {
        SimlibForgeMod.serverWorkEnabled = enabled;
        context.getSource().sendSuccess(() -> Component.literal(
                enabled
                        ? "simlibtick: 服务端工作已开启（关闭期间未接入的区块建议重进世界补齐）"
                        : "simlibtick: 服务端工作已关闭（SimLib 停止逐 tick/事件接入，可用于 A/B 定位卡顿）"), false);
        return Command.SINGLE_SUCCESS;
    }
}
