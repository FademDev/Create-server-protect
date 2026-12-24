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
 * Hooks Create 6.0.x {@code BlockBreakingMovementBehaviour#destroyBlock}
 * (covers contraption Drills, Saws, and subclasses).
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour", remap = false)
public abstract class BlockBreakingMovementMixin {
    @Unique
    private static final ThreadLocal<BlockState> CSP_BEFORE_BREAK = new ThreadLocal<>();

    @Inject(
            method = "destroyBlock(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD"),
            require = 0
    )
    private void csp$captureBeforeBreak(@Coerce Object context, BlockPos breakingPos, CallbackInfo ci) {
        if (!ProtectConfig.LOG_CREATE_CONTRAPTIONS.get()) {
            CSP_BEFORE_BREAK.remove();
            return;
        }
        Level level = MixinBridge.getMovementWorld(context);
        if (level == null || level.isClientSide()) {
            CSP_BEFORE_BREAK.remove();
            return;
        }
        CSP_BEFORE_BREAK.set(level.getBlockState(breakingPos));
    }

    @Inject(
            method = "destroyBlock(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;Lnet/minecraft/core/BlockPos;)V",
            at = @At("RETURN"),
            require = 0
    )
    private void csp$logAfterBreak(@Coerce Object context, BlockPos breakingPos, CallbackInfo ci) {
        BlockState before = CSP_BEFORE_BREAK.get();
        CSP_BEFORE_BREAK.remove();
        if (before == null || before.isAir() || !ProtectConfig.LOG_CREATE_CONTRAPTIONS.get()) {
            return;
        }
        Level level = MixinBridge.getMovementWorld(context);
        if (level == null || level.isClientSide()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockState after = level.getBlockState(breakingPos);
        if (after.equals(before)) return;

        String mechanism = this.getClass().getSimpleName().replace("MovementBehaviour", "");
        if (mechanism.isBlank() || "BlockBreaking".equals(mechanism)) {
            mechanism = "Drill";
        }
        MixinBridge.OwnerInfo owner = MixinBridge.resolveContraptionOwner(context, null, level);
        CreateMechanismHook.recordContraptionBlockChange(
                queue, level, breakingPos, mechanism,
                owner.uuid(), owner.name(),
                before, after.isAir() ? null : after, true
        );
    }
}
