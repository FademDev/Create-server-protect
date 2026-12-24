package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.integration.CreateMechanismHook;
import dev.fadem.createserverprotect.integration.MixinBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks Create 6.0.x {@code HarvesterMovementBehaviour#visitNewPosition} to log
 * crops and foliage harvested by contraption Harvesters.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.contraptions.actors.harvester.HarvesterMovementBehaviour", remap = false)
public abstract class HarvesterMovementMixin {
    @Unique
    private static final ThreadLocal<BlockState> CSP_BEFORE_HARVEST = new ThreadLocal<>();

    @Inject(
            method = "visitNewPosition(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD"),
            require = 0
    )
    private void csp$captureBeforeHarvest(@Coerce Object context, BlockPos pos, CallbackInfo ci) {
        if (!ProtectConfig.LOG_CREATE_CONTRAPTIONS.get()) {
            CSP_BEFORE_HARVEST.remove();
            return;
        }
        Level level = MixinBridge.getMovementWorld(context);
        if (level == null || level.isClientSide()) {
            CSP_BEFORE_HARVEST.remove();
            return;
        }
        CSP_BEFORE_HARVEST.set(level.getBlockState(pos));
    }

    @Inject(
            method = "visitNewPosition(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;Lnet/minecraft/core/BlockPos;)V",
            at = @At("RETURN"),
            require = 0
    )
    private void csp$logAfterHarvest(@Coerce Object context, BlockPos pos, CallbackInfo ci) {
        BlockState before = CSP_BEFORE_HARVEST.get();
        CSP_BEFORE_HARVEST.remove();
        if (before == null || before.isAir() || !ProtectConfig.LOG_CREATE_CONTRAPTIONS.get()) {
            return;
        }
        Level level = MixinBridge.getMovementWorld(context);
        if (level == null || level.isClientSide()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockState after = level.getBlockState(pos);
        if (after.equals(before)) return;

        MixinBridge.OwnerInfo owner = MixinBridge.resolveContraptionOwner(context, null, level);
        CreateMechanismHook.recordContraptionBlockChange(
                queue, level, pos, "Harvester",
                owner.uuid(), owner.name(),
                before, after.isAir() ? null : after, true
        );
    }
}
