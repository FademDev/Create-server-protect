package dev.fadem.createserverprotect.integration;

import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * Logs automated item transfers through vanilla hoppers and Create logistics
 * (Funnel, Chute, Belt). Uses {@link AsyncLogQueue#enqueueAggregatedItem} to collapse
 * high-frequency transfers into compact batches.
 */
public final class CreateItemTransportHook {
    private CreateItemTransportHook() {}

    public static void recordTransfer(
            AsyncLogQueue queue,
            Level level,
            BlockPos pos,
            ItemAction action,
            String sourceLabel,
            ItemStack stack,
            @Nullable String extraData
    ) {
        if (stack.isEmpty()) return;
        boolean isVanillaHopper = (action == ItemAction.HOPPER_EXTRACT || action == ItemAction.HOPPER_INSERT);
        if (isVanillaHopper && !ProtectConfig.LOG_HOPPERS.get()) return;
        if (!isVanillaHopper && !ProtectConfig.LOG_CREATE_LOGISTICS.get()) return;

        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();

        queue.enqueueAggregatedItem(new ItemLogRecord(
                System.currentTimeMillis(),
                level.dimension().location().toString(),
                ctx != null ? ctx.worldX() : pos.getX(),
                ctx != null ? ctx.worldY() : pos.getY(),
                ctx != null ? ctx.worldZ() : pos.getZ(),
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                "logistics:" + sourceLabel.toLowerCase(),
                sourceLabel,
                action,
                itemId,
                stack.getCount(),
                extraData
        ));
    }
}
