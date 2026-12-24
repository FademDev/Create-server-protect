package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.integration.MixinBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Server-side Mixin for Sable 2.0.x {@code ServerSubLevel#tick()}.
 * Registers newly seen sub-levels and periodically tracks their live world coordinates
 * via {@link MixinBridge#handleServerSublevelTick(Object)}.
 */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.ServerSubLevel", remap = false)
public abstract class SableSublevelMixin {
    @Unique
    private int csp$tickCounter = 0;

    @Inject(method = "tick()V", at = @At("TAIL"), require = 0)
    private void csp$onServerSublevelTick(CallbackInfo ci) {
        if ((csp$tickCounter++ % 10) != 0) {
            return;
        }
        MixinBridge.handleServerSublevelTick(this);
    }
}
