package com.verr1.simlib.neoforge;

import com.verr1.simlib.core.radar.RadarRwrAlert;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Optional Sable entry point. The NeoForge platform must keep working when Sable is not
 * installed, so every call routes through a lazily resolved delegate: Sable-specific classes
 * are only class-loaded after the mod presence check succeeds.
 */
public final class SableBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger(SableBridge.class);
    private static volatile Hooks hooks;

    private SableBridge() {
    }

    public static boolean isSubLevel(Level level,BlockPos pos) {
        return hooks().isSubLevel(level,pos);
    }

    private interface Hooks {
        default boolean isSubLevel(Level level,BlockPos pos) { return false; }

        long tick(MinecraftServer server, long budgetNanos);

        void onBlockStateChanged(Level level, BlockPos pos, BlockState previousState, BlockState newState);

        void onPotentialBlockChanged(LevelAccessor level, BlockPos pos);

        boolean markRwrReceiverCell(ServerLevel level, BlockPos pos);

        boolean clearRwrReceiverCell(ServerLevel level, BlockPos pos);

        List<RadarRwrAlert> lastRwrAlerts();

        String formatDebugLine();

        void reset();
    }

    private static Hooks hooks() {
        Hooks result = hooks;
        if (result == null) {
            synchronized (SableBridge.class) {
                result = hooks;
                if (result == null) {
                    result = resolve();
                    hooks = result;
                }
            }
        }
        return result;
    }

    private static Hooks resolve() {
        try {
            if (ModList.get().isLoaded("sable")) {
                LOGGER.info("simlib: Sable detected, enabling sub-level ship import");
                return new SableHooks();
            }
        } catch (Throwable error) {
            LOGGER.warn("simlib: failed to enable Sable integration: {}", error.toString());
        }
        return new NoopHooks();
    }

    public static void tick(MinecraftServer server) {
        tick(server, 500_000L);
    }

    public static long tick(MinecraftServer server, long budgetNanos) {
        return hooks().tick(server, budgetNanos);
    }

    public static void onBlockStateChanged(Level level, BlockPos pos, BlockState previousState, BlockState newState) {
        hooks().onBlockStateChanged(level, pos, previousState, newState);
    }

    public static void onPotentialBlockChanged(LevelAccessor level, BlockPos pos) {
        hooks().onPotentialBlockChanged(level, pos);
    }

    public static boolean markRwrReceiverCell(ServerLevel level, BlockPos pos) {
        return hooks().markRwrReceiverCell(level, pos);
    }

    public static boolean clearRwrReceiverCell(ServerLevel level, BlockPos pos) {
        return hooks().clearRwrReceiverCell(level, pos);
    }

    public static List<RadarRwrAlert> lastRwrAlerts() {
        return hooks().lastRwrAlerts();
    }

    public static String formatDebugLine() {
        return hooks().formatDebugLine();
    }

    public static void reset() {
        hooks().reset();
    }

    /** Delegate bound to {@link SableShipSurfaceTracker}; only loaded when Sable is present. */
    private static final class SableHooks implements Hooks {
        @Override public boolean isSubLevel(Level level,BlockPos pos) {
            return dev.ryanhcode.sable.Sable.HELPER.getContaining(level,pos)!=null;
        }

        @Override
        public long tick(MinecraftServer server, long budgetNanos) {
            return SableShipSurfaceTracker.tick(server, budgetNanos);
        }

        @Override
        public void onBlockStateChanged(Level level, BlockPos pos, BlockState previousState, BlockState newState) {
            dev.ryanhcode.sable.sublevel.SubLevel subLevel =
                    dev.ryanhcode.sable.Sable.HELPER.getContaining(level, pos);
            if (subLevel != null) {
                SableShipSurfaceTracker.onSableBlockStateChanged(level, pos, previousState, newState, subLevel);
            } else {
                SimlibNeoForgeMod.onTerrainBlockChanged(level, pos);
            }
        }

        @Override
        public void onPotentialBlockChanged(LevelAccessor level, BlockPos pos) {
            SableShipSurfaceTracker.onPotentialSableBlockChanged(level, pos);
        }

        @Override
        public boolean markRwrReceiverCell(ServerLevel level, BlockPos pos) {
            return SableShipSurfaceTracker.markRwrReceiverCell(level, pos);
        }

        @Override
        public boolean clearRwrReceiverCell(ServerLevel level, BlockPos pos) {
            return SableShipSurfaceTracker.clearRwrReceiverCell(level, pos);
        }

        @Override
        public List<RadarRwrAlert> lastRwrAlerts() {
            return SableShipSurfaceTracker.lastRwrAlerts();
        }

        @Override
        public String formatDebugLine() {
            return SableShipSurfaceTracker.formatDebugLine();
        }

        @Override
        public void reset() {
            SableShipSurfaceTracker.reset();
        }
    }

    private static final class NoopHooks implements Hooks {
        @Override
        public long tick(MinecraftServer server, long budgetNanos) {
            return 0;
        }

        @Override
        public void onBlockStateChanged(Level level, BlockPos pos, BlockState previousState, BlockState newState) {
            SimlibNeoForgeMod.onTerrainBlockChanged(level, pos);
        }

        @Override
        public void onPotentialBlockChanged(LevelAccessor level, BlockPos pos) {
        }

        @Override
        public boolean markRwrReceiverCell(ServerLevel level, BlockPos pos) {
            return false;
        }

        @Override
        public boolean clearRwrReceiverCell(ServerLevel level, BlockPos pos) {
            return false;
        }

        @Override
        public List<RadarRwrAlert> lastRwrAlerts() {
            return List.of();
        }

        @Override
        public String formatDebugLine() {
            return "sableShips=disabled";
        }

        @Override
        public void reset() {
        }
    }
}
