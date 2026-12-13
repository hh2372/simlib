package com.verr1.simlib.forge.mixin;

import com.verr1.simlib.forge.VsShipSurfaceTracker;
import com.verr1.simlib.forge.SimlibForgeMod;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.common.VSGameUtilsKt;

@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {
    @Shadow
    @Final
    Level level;

    @Inject(method = "setBlockState", at = @At("TAIL"))
    private void simlib$afterSetBlockState(
            BlockPos pos,
            BlockState state,
            boolean moved,
            CallbackInfoReturnable<BlockState> cir
    ) {
        BlockState previous = cir.getReturnValue();
        if (previous == null || previous == state || previous.equals(state)) {
            return;
        }
        if (!SimlibForgeMod.serverWorkEnabled || !(level instanceof net.minecraft.server.level.ServerLevel)) return;
        Ship ship = VSGameUtilsKt.getShipManagingPos(level, pos);
        if (ship != null) {
            VsShipSurfaceTracker.onVsBlockStateChanged(level, pos, previous, state, ship);
        } else {
            SimlibForgeMod.onTerrainBlockChanged(level, pos);
        }
    }
}
