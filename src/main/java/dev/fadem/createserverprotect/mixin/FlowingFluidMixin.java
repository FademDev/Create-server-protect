package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Logs blocks (torches, redstone, crops, rails, etc.) washed away by flowing fluids
 * so that {@code /protect rollback} can restore them.
 */
@Mixin(FlowingFluid.class)
public abstract class FlowingFluidMixin {

    @Inject(
            method = "spreadTo(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/material/FluidState;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/material/FlowingFluid;beforeDestroyingBlock(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"
            )
    )
    private void csp$onFluidDestroyBlock(
            LevelAccessor levelAccessor,
            BlockPos pos,
            BlockState state,
            Direction direction,
            FluidState newFluidState,
            CallbackInfo ci
    ) {
        if (!(levelAccessor instanceof Level level) || level.isClientSide() || state.isAir()) {
            return;
        }
        if (!ProtectConfig.LOG_FLUIDS.get()) {
            return;
        }
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockState fluidBlock = newFluidState.createLegacyBlock();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);

        queue.enqueueBlock(new BlockLogRecord(
                System.currentTimeMillis(),
                level.dimension().location().toString(),
                ctx != null ? ctx.worldX() : pos.getX(),
                ctx != null ? ctx.worldY() : pos.getY(),
                ctx != null ? ctx.worldZ() : pos.getZ(),
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                "fluid",
                "Fluid",
                BlockAction.FLUID_PLACE,
                BlockStateCodec.serialize(state),
                BlockStateCodec.serialize(fluidBlock),
                false
        ));
    }
}
