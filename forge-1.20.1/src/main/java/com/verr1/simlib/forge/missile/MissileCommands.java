package com.verr1.simlib.forge.missile;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarWorldTrack;
import com.verr1.simlib.forge.SimlibWorldIds;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;

/**
 * Debug launcher command: {@code /simlib missile launch <kind> [targetId]} spawns a
 * seeker-driven missile from the player's eye position along their look direction.
 * Kinds: ir, radar, datalink, sarh, passive. When the target id is omitted, the nearest
 * known hostile track inside a 30° look cone is auto-designated.
 */
public final class MissileCommands {

    private MissileCommands() {
    }

    public static ArgumentBuilder<CommandSourceStack, ?> build() {
        ArgumentBuilder<CommandSourceStack, ?> launch = Commands.literal("launch")
                .then(Commands.argument("kind", StringArgumentType.word())
                        .executes(context -> launch(context, null))
                        .then(Commands.argument("targetId", StringArgumentType.string())
                                .executes(context -> launch(
                                        context,
                                        StringArgumentType.getString(context, "targetId")))));
        return Commands.literal("missile").then(launch);
    }

    private static int launch(CommandContext<CommandSourceStack> context, String targetId) {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("simlib missile: must be a player"));
            return 0;
        }
        String kindName = StringArgumentType.getString(context, "kind")
                .toLowerCase(Locale.ROOT);
        int kind = switch (kindName) {
            case "ir" -> SimlibMissileEntity.KIND_IR;
            case "radar" -> SimlibMissileEntity.KIND_RADAR;
            case "datalink" -> SimlibMissileEntity.KIND_DATALINK;
            case "sarh" -> SimlibMissileEntity.KIND_SARH;
            case "passive" -> SimlibMissileEntity.KIND_PASSIVE;
            default -> -1;
        };
        if (kind < 0) {
            source.sendFailure(Component.literal(
                    "simlib missile: unknown kind '" + kindName
                            + "' (ir|radar|datalink|sarh|passive)"));
            return 0;
        }

        ServerLevel level = source.getLevel();
        String worldId = SimlibWorldIds.of(level);
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        Vec3d lookVec = new Vec3d(look.x, look.y, look.z);

        String designation = targetId;
        if ((designation == null || designation.isBlank())
                && kind != SimlibMissileEntity.KIND_PASSIVE
                && kind != SimlibMissileEntity.KIND_IR) {
            designation = autoDesignate(worldId, eye, lookVec);
        }

        SimlibMissileEntity missile = new SimlibMissileEntity(
                level,
                eye.add(look.scale(1.5)),
                look,
                kind,
                designation == null ? "" : designation);
        level.addFreshEntity(missile);

        String kindLabel = kindName.toUpperCase(Locale.ROOT);
        String targetLabel = designation == null || designation.isBlank()
                ? "" : " -> " + designation;
        String finalTargetLabel = targetLabel;
        source.sendSuccess(
                () -> Component.literal("simlib missile: " + kindLabel + finalTargetLabel),
                true);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * Picks the nearest known hostile track inside a 30° look cone from the shared
     * radar target memory; returns null when nothing qualifies.
     */
    private static String autoDesignate(String worldId, Vec3 eye, Vec3d look) {
        var memory = SimlibCore.lodServer().radarTargetMemory(worldId);
        if (memory == null) {
            return null;
        }
        List<RadarWorldTrack> tracks = memory.worldTracks();
        String best = null;
        double bestAngle = Math.toRadians(30.0);
        for (RadarWorldTrack track : tracks) {
            if (track.attributes() != null
                    && track.attributes().faction() == com.verr1.simlib.core.radar.TargetFaction.FRIEND) {
                continue;
            }
            Vec3d offset = new Vec3d(
                    track.position().x() - eye.x,
                    track.position().y() - eye.y,
                    track.position().z() - eye.z);
            double len = length(offset);
            if (len < 1.0) {
                continue;
            }
            double dot = dot(normalize(offset), look);
            double angle = Math.acos(Math.max(-1.0, Math.min(1.0, dot)));
            if (angle < bestAngle) {
                bestAngle = angle;
                best = track.targetId();
            }
        }
        return best;
    }

    private static double length(Vec3d v) {
        return Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
    }

    private static Vec3d normalize(Vec3d v) {
        double len = length(v);
        return len > 1.0e-9
                ? new Vec3d(v.x() / len, v.y() / len, v.z() / len)
                : new Vec3d(0.0, 0.0, 1.0);
    }

    private static double dot(Vec3d a, Vec3d b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }
}
