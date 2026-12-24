package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.integration.CreateStockKeeperHook;
import dev.fadem.createserverprotect.integration.MixinBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Server-side Mixin targeting Create 6.0.x {@code StockTickerBlockEntity#broadcastPackageRequest}.
 * Logs each requested stack with the player captured by {@link PackageOrderRequestPacketMixin}.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.logistics.stockTicker.StockTickerBlockEntity", remap = false)
public abstract class StockTickerMixin {

    @Inject(
            method = "broadcastPackageRequest(Lcom/simibubi/create/content/logistics/packagerLink/LogisticallyLinkedBehaviour$RequestType;Lcom/simibubi/create/content/logistics/stockTicker/PackageOrderWithCrafts;Lcom/simibubi/create/content/logistics/packager/IdentifiedInventory;Ljava/lang/String;)Z",
            at = @At("RETURN"),
            require = 0
    )
    private void csp$onBroadcastPackageRequest(
            @Coerce Object type,
            @Coerce Object order,
            @Coerce Object ignoredHandler,
            @Nullable String address,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!Boolean.TRUE.equals(cir.getReturnValue()) || !ProtectConfig.LOG_CREATE_STOCK_KEEPER.get()) {
            return;
        }
        List<ItemStack> stacks = MixinBridge.extractOrderStacks(order);
        if (stacks.isEmpty()) return;

        Player requester = MixinBridge.getStockRequester();
        for (ItemStack stack : stacks) {
            csp$forwardStockOrder(requester, stack, address);
        }
    }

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
