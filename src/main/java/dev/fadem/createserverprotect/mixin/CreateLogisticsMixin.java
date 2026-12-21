package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.integration.CreateItemTransportHook;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

/**
 * Server-side Mixin scaffold for Create logistics (Funnel / Chute / Belt).
 * Safely gated by {@link ProtectMixinPlugin} until exact Create 6.0.x method
 * descriptors are bound from local jars in {@code libs/}.
 */
@Pseudo
@Mixin(targets = {
        "com.simibubi.create.content.logistics.funnel.FunnelBlockEntity",
        "com.simibubi.create.content.logistics.chute.ChuteBlockEntity"
}, remap = false)
public abstract class CreateLogisticsMixin {

    @Unique
    protected void csp$forwardTransfer(ItemAction action, String sourceLabel, ItemStack stack, @Nullable String extra) {
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        if ((Object) this instanceof BlockEntity be) {
            Level level = be.getLevel();
            BlockPos pos = be.getBlockPos();
            if (level != null && !level.isClientSide()) {
                CreateItemTransportHook.recordTransfer(queue, level, pos, action, sourceLabel, stack, extra);
            }
        }
    }
}
