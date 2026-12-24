package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.integration.MixinBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks Sable 2.0.x {@code SubLevel#onRemove()} to record sub-level disassembly/removal
 * on the logical server.
 */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.SubLevel", remap = false)
public abstract class SableSublevelRemoveMixin {

    @Inject(method = "onRemove()V", at = @At("HEAD"), require = 0)
    private void csp$onSublevelRemove(CallbackInfo ci) {
        MixinBridge.handleSublevelRemoved(this);
    }
}
