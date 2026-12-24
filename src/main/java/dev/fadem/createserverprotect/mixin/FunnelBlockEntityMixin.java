package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.integration.CreateItemTransportHook;
import dev.fadem.createserverprotect.integration.MixinBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks Create 6.0.x {@code FunnelBlockEntity#onTransfer(ItemStack)} to log
 * funnel extractions and insertions (aggregated via {@link AsyncLogQueue}).
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.logistics.funnel.FunnelBlockEntity", remap = false)
public abstract class FunnelBlockEntityMixin {

    @Inject(method = "onTransfer(Lnet/minecraft/world/item/ItemStack;)V", at = @At("HEAD"), require = 0)
    private void csp$onFunnelTransfer(ItemStack stack, CallbackInfo ci) {
        if (!ProtectConfig.LOG_CREATE_LOGISTICS.get() || stack == null || stack.isEmpty()) {
            return;
        }
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        if ((Object) this instanceof BlockEntity be) {
            Level level = be.getLevel();
            BlockPos pos = be.getBlockPos();
            if (level != null && !level.isClientSide()) {
                boolean extracting = MixinBridge.isFunnelExtracting(be.getBlockState());
                ItemAction action = extracting ? ItemAction.FUNNEL_EXTRACT : ItemAction.FUNNEL_INSERT;
                CreateItemTransportHook.recordTransfer(queue, level, pos, action, "Funnel", stack, null);
            }
        }
    }
}
