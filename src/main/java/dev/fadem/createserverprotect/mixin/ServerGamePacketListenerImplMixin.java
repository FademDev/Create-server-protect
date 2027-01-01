package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.integration.MixinBridge;
import net.minecraft.network.protocol.game.ServerboundSetBeaconPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tracks the player sending a beacon effect update packet so BeaconMenuMixin can attribute it.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleSetBeaconPacket", at = @At("HEAD"), require = 0)
    private void csp$beforeBeaconPacket(ServerboundSetBeaconPacket packet, CallbackInfo ci) {
        MixinBridge.setBeaconEditor(this.player);
    }

    @Inject(method = "handleSetBeaconPacket", at = @At("RETURN"), require = 0)
    private void csp$afterBeaconPacket(ServerboundSetBeaconPacket packet, CallbackInfo ci) {
        MixinBridge.clearBeaconEditor();
    }
}
