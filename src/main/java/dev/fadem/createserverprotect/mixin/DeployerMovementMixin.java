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
 * Hooks Create 6.0.x {@code DeployerMovementBehaviour#activate} to log block
 * placements and breaks performed by mounted Deployers.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.kinetics.deployer.DeployerMovementBehaviour", remap = false)
public abstract class DeployerMovementMixin {
    @Unique
    private static final ThreadLocal<BlockState> CSP_BEFORE_DEPLOY = new ThreadLocal<>();

    @Inject(
            method = "activate(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;Lnet/minecraft/core/BlockPos;Lcom/simibubi/create/content/kinetics/deployer/DeployerFakePlayer;Lcom/simibubi/create/content/kinetics/deployer/DeployerBlockEntity$Mode;)V",
            at = @At("HEAD"),
            require = 0
    )
    private void csp$captureBeforeDeploy(
            @Coerce Object context,
            BlockPos pos,
            @Coerce Object player,
            @Coerce Object mode,
            CallbackInfo ci
    ) {
        if (!ProtectConfig.LOG_CREATE_CONTRAPTIONS.get()) {
            CSP_BEFORE_DEPLOY.remove();
            return;
        }
        Level level = MixinBridge.getMovementWorld(context);
        if (level == null || level.isClientSide()) {
            CSP_BEFORE_DEPLOY.remove();
            return;
        }
        CSP_BEFORE_DEPLOY.set(level.getBlockState(pos));
    }

    @Inject(
            method = "activate(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;Lnet/minecraft/core/BlockPos;Lcom/simibubi/create/content/kinetics/deployer/DeployerFakePlayer;Lcom/simibubi/create/content/kinetics/deployer/DeployerBlockEntity$Mode;)V",
            at = @At("RETURN"),
            require = 0
    )
    private void csp$logAfterDeploy(
            @Coerce Object context,
            BlockPos pos,
            @Coerce Object player,
            @Coerce Object mode,
            CallbackInfo ci
    ) {
        BlockState before = CSP_BEFORE_DEPLOY.get();
        CSP_BEFORE_DEPLOY.remove();
        if (before == null || !ProtectConfig.LOG_CREATE_CONTRAPTIONS.get()) {
            return;
        }
        Level level = MixinBridge.getMovementWorld(context);
        if (level == null || level.isClientSide()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockState after = level.getBlockState(pos);
        if (after.equals(before)) return;

        boolean isBreak = after.isAir();
        MixinBridge.OwnerInfo owner = MixinBridge.resolveContraptionOwner(context, player, level);
        CreateMechanismHook.recordContraptionBlockChange(
                queue, level, pos, "Deployer",
                owner.uuid(), owner.name(),
                before, isBreak ? null : after, isBreak
        );
    }
}
