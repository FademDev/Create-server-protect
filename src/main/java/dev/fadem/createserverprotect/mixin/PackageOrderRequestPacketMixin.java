package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.integration.MixinBridge;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures the requesting {@link ServerPlayer} while Create's {@code PackageOrderRequestPacket}
 * invokes {@code StockTickerBlockEntity#broadcastPackageRequest}.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.logistics.stockTicker.PackageOrderRequestPacket", remap = false)
public abstract class PackageOrderRequestPacketMixin {

    @Inject(
            method = "applySettings(Lnet/minecraft/server/level/ServerPlayer;Lcom/simibubi/create/content/logistics/stockTicker/StockTickerBlockEntity;)V",
            at = @At("HEAD"),
            require = 0
    )
    private void csp$captureRequester(ServerPlayer player, @Coerce Object be, CallbackInfo ci) {
        MixinBridge.setStockRequester(player);
    }

    @Inject(
            method = "applySettings(Lnet/minecraft/server/level/ServerPlayer;Lcom/simibubi/create/content/logistics/stockTicker/StockTickerBlockEntity;)V",
            at = @At("RETURN"),
            require = 0
    )
    private void csp$clearRequester(ServerPlayer player, @Coerce Object be, CallbackInfo ci) {
        MixinBridge.clearStockRequester();
    }
}
