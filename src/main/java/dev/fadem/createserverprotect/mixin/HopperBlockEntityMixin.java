package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.integration.CreateItemTransportHook;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(HopperBlockEntity.class)
public abstract class HopperBlockEntityMixin {
    @Unique
    private static final ThreadLocal<ItemStack> CSP_PENDING_STACK = new ThreadLocal<>();

    @Inject(method = "tryMoveInItem", at = @At("HEAD"))
    private static void csp$captureBeforeMove(
            @Nullable Container source,
            Container destination,
            ItemStack stack,
            int slot,
            @Nullable Direction direction,
            CallbackInfoReturnable<ItemStack> cir
    ) {
        if (!ProtectConfig.LOG_HOPPERS.get() || stack.isEmpty()) {
            CSP_PENDING_STACK.remove();
            return;
        }
        CSP_PENDING_STACK.set(stack.copy());
    }

    @Inject(method = "tryMoveInItem", at = @At("RETURN"))
    private static void csp$logAfterMove(
            @Nullable Container source,
            Container destination,
            ItemStack stack,
            int slot,
            @Nullable Direction direction,
            CallbackInfoReturnable<ItemStack> cir
    ) {
        ItemStack before = CSP_PENDING_STACK.get();
        CSP_PENDING_STACK.remove();
        if (before == null || before.isEmpty() || !ProtectConfig.LOG_HOPPERS.get()) {
            return;
        }
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        ItemStack remaining = cir.getReturnValue();
        int moved = before.getCount() - (remaining == null || remaining.isEmpty() ? 0 : remaining.getCount());
        if (moved <= 0) return;

        ItemStack movedStack = before.copy();
        movedStack.setCount(moved);

        if (destination instanceof HopperBlockEntity hopperDest) {
            Level level = hopperDest.getLevel();
            if (level == null || level.isClientSide()) return;
            BlockPos hopperPos = hopperDest.getBlockPos();
            BlockPos sourcePos = source instanceof BlockEntity be ? be.getBlockPos() : hopperPos;
            CreateItemTransportHook.recordTransfer(
                    queue, level, sourcePos, hopperPos,
                    ItemAction.HOPPER_EXTRACT, "Hopper",
                    movedStack,
                    "to=" + hopperPos.toShortString()
            );
        } else if (source instanceof HopperBlockEntity hopperSource) {
            Level level = hopperSource.getLevel();
            if (level == null || level.isClientSide()) return;
            BlockPos hopperPos = hopperSource.getBlockPos();
            BlockPos destPos = destination instanceof BlockEntity be ? be.getBlockPos() : hopperPos;
            CreateItemTransportHook.recordTransfer(
                    queue, level, destPos, hopperPos,
                    ItemAction.HOPPER_INSERT, "Hopper",
                    movedStack,
                    "from=" + hopperPos.toShortString()
            );
        }
    }
}
