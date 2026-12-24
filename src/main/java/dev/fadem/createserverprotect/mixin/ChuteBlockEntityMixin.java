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
 * Hooks Create 6.0.x {@code ChuteBlockEntity#setItem(ItemStack, float)} to log
 * new item entries into chutes without double-counting partial output remainders.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.logistics.chute.ChuteBlockEntity", remap = false)
public abstract class ChuteBlockEntityMixin {

    @Inject(method = "setItem(Lnet/minecraft/world/item/ItemStack;F)V", at = @At("HEAD"), require = 0)
    private void csp$onChuteSetItem(ItemStack stack, float insertionPos, CallbackInfo ci) {
        if (!ProtectConfig.LOG_CREATE_LOGISTICS.get() || stack == null || stack.isEmpty()) {
            return;
        }
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        if ((Object) this instanceof BlockEntity be) {
            Level level = be.getLevel();
            BlockPos pos = be.getBlockPos();
            if (level == null || level.isClientSide()) return;

            // Ignore remainder writes when output shrinks the existing held stack
            ItemStack current = MixinBridge.getChuteItem(this);
            if (!current.isEmpty()
                    && ItemStack.isSameItemSameComponents(current, stack)
                    && stack.getCount() <= current.getCount()) {
                return;
            }
            CreateItemTransportHook.recordTransfer(queue, level, pos, ItemAction.CHUTE_TRANSFER, "Chute", stack, null);
        }
    }
}
