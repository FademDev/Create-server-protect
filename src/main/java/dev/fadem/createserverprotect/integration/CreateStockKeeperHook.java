package dev.fadem.createserverprotect.integration;

import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * Entry point for logging Create Stock Keeper / Stock Ticker item requests.
 * Invoked by {@code StockTickerMixin} or direct addon integration.
 */
public final class CreateStockKeeperHook {
    private CreateStockKeeperHook() {}

    public static void recordStockRequest(
            AsyncLogQueue queue,
            Level level,
            BlockPos tickerPos,
            @Nullable Player requester,
            ItemStack requestedStack,
            @Nullable String address
    ) {
        if (!ProtectConfig.LOG_CREATE_STOCK_KEEPER.get() || requestedStack.isEmpty()) {
            return;
        }
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, tickerPos);
        String itemId = BuiltInRegistries.ITEM.getKey(requestedStack.getItem()).toString();
        String extra = address != null && !address.isBlank() ? "address=" + address : "stock_ticker";
        String uuid = requester != null ? requester.getUUID().toString() : "stock_network";
        String name = requester != null ? requester.getName().getString() : "StockKeeper";

        queue.enqueueItem(new ItemLogRecord(
                System.currentTimeMillis(),
                level.dimension().location().toString(),
                ctx != null ? ctx.worldX() : tickerPos.getX(),
                ctx != null ? ctx.worldY() : tickerPos.getY(),
                ctx != null ? ctx.worldZ() : tickerPos.getZ(),
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                uuid,
                name,
                ItemAction.STOCK_REQUEST,
                itemId,
                requestedStack.getCount(),
                extra
        ));
    }
}
