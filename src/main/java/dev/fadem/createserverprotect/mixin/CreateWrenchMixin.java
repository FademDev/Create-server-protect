package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.integration.CreateMechanismHook;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks Create's WrenchItem.useOn to record rotations and sneak-removals that bypass
 * vanilla BlockEvent.BreakEvent. Safely gated by {@link ProtectMixinPlugin}.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.equipment.wrench.WrenchItem", remap = false)
public abstract class CreateWrenchMixin {
    @Unique
    private static final ThreadLocal<BlockState> CSP_WRENCH_BEFORE = new ThreadLocal<>();

    @Inject(method = "useOn", at = @At("HEAD"), require = 0)
    private void csp$captureBeforeWrench(UseOnContext context, CallbackInfoReturnable<InteractionResult> cir) {
        if (!ProtectConfig.LOG_CREATE_WRENCH.get()) {
            CSP_WRENCH_BEFORE.remove();
            return;
        }
        Level level = context.getLevel();
        if (level.isClientSide()) {
            CSP_WRENCH_BEFORE.remove();
            return;
        }
        CSP_WRENCH_BEFORE.set(level.getBlockState(context.getClickedPos()));
        CreateMechanismHook.beginWrenchUse();
    }

    @Inject(method = "useOn", at = @At("RETURN"), require = 0)
    private void csp$logAfterWrench(UseOnContext context, CallbackInfoReturnable<InteractionResult> cir) {
        BlockState before = CSP_WRENCH_BEFORE.get();
        CSP_WRENCH_BEFORE.remove();
        CreateMechanismHook.endWrenchUse();
        if (before == null || !ProtectConfig.LOG_CREATE_WRENCH.get()) return;

        InteractionResult result = cir.getReturnValue();
        if (result == null || !result.consumesAction()) return;

        Level level = context.getLevel();
        if (level.isClientSide()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockPos pos = context.getClickedPos();
        BlockState after = level.getBlockState(pos);
        if (after.equals(before)) return;

        Player player = context.getPlayer();
        boolean removed = after.isAir();
        CreateMechanismHook.markWrenchModified(level, pos);
        CreateMechanismHook.recordWrenchAction(queue, level, pos, player, before, removed ? null : after, removed);
    }
}
