package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.integration.MixinBridge;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.LecternMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tracks the player clicking the "Take Book" button (id=3) in a lectern GUI.
 */
@Mixin(LecternMenu.class)
public abstract class LecternMenuMixin {

    @Inject(method = "clickMenuButton", at = @At("HEAD"), require = 0)
    private void csp$beforeClick(Player player, int id, CallbackInfoReturnable<Boolean> cir) {
        if (id == 3 && !player.level().isClientSide()) {
            MixinBridge.setLecternTaker(player);
        }
    }

    @Inject(method = "clickMenuButton", at = @At("RETURN"), require = 0)
    private void csp$afterClick(Player player, int id, CallbackInfoReturnable<Boolean> cir) {
        if (id == 3) {
            MixinBridge.clearLecternTaker();
        }
    }
}
