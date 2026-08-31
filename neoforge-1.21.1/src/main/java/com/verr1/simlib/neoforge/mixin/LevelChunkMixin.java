package com.verr1.simlib.neoforge.mixin;

import com.verr1.simlib.neoforge.SableBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Reports every block change inside a chunk to the Sable bridge; the bridge resolves whether
 * the chunk belongs to a sub-level plot and ignores normal world chunks. No Sable type appears
 * here so the mixin stays loadable when Sable is absent.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {

    @Inject(method = "setBlockState", at = @At("TAIL"))
    private void simlib$afterSetBlockState(
            BlockPos pos,
            BlockState state,
            boolean moving,
            CallbackInfoReturnable<BlockState> cir
    ) {
        BlockState previous = cir.getReturnValue();
        if (previous == null || previous == state || previous.equals(state)) {
            return;
        }
        Level level = ((LevelChunk) (Object) this).getLevel();
        SableBridge.onBlockStateChanged(level, pos.immutable(), previous, state);
    }
}
