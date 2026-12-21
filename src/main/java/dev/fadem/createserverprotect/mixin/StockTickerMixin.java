package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.integration.CreateStockKeeperHook;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

/**
 * Placeholder server-side Mixin targeting Create's StockTickerBlockEntity.
 *
 * <p>Because Create 6.0.x is not bundled in {@code libs/} during standalone compilation,
 * this mixin is gated by {@link ProtectMixinPlugin} and exposes a helper entry point
 * to forward intercepted package orders (from {@code StockKeeperRequestPacket} /
 * {@code broadcastPackageRequest}) into {@link CreateStockKeeperHook}.</p>
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.logistics.stockTicker.StockTickerBlockEntity", remap = false)
public abstract class StockTickerMixin {

    @Unique
    protected void csp$forwardStockOrder(@Nullable Player requester, ItemStack stack, @Nullable String address) {
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        if ((Object) this instanceof BlockEntity be) {
            Level level = be.getLevel();
            BlockPos pos = be.getBlockPos();
            if (level != null && !level.isClientSide()) {
                CreateStockKeeperHook.recordStockRequest(queue, level, pos, requester, stack, address);
            }
        }
    }
}
