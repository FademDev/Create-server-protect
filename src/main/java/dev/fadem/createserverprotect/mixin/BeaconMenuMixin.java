package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * Logs beacon primary/secondary effect selection and changes.
 */
@Mixin(BeaconMenu.class)
public abstract class BeaconMenuMixin {

    @Shadow
    @Final
    private ContainerLevelAccess access;

    @Inject(method = "updateEffects", at = @At("HEAD"), require = 0)
    private void csp$onUpdateEffects(Optional<Holder<MobEffect>> primary, Optional<Holder<MobEffect>> secondary, CallbackInfo ci) {
        if (!ProtectConfig.LOG_BLOCKS.get()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        Player actor = dev.fadem.createserverprotect.integration.MixinBridge.getBeaconEditor();
        String actorUuid = actor != null ? actor.getUUID().toString() : "player";
        String actorName = actor != null ? actor.getName().getString() : "Player";

        String pName = primary.map(h -> BuiltInRegistries.MOB_EFFECT.getKey(h.value()))
                .map(Object::toString)
                .orElse("none");
        String sName = secondary.map(h -> BuiltInRegistries.MOB_EFFECT.getKey(h.value()))
                .map(Object::toString)
                .orElse("none");
        String summary = "beacon:" + pName + (sName.equals("none") ? "" : "+" + sName);

        this.access.execute((level, pos) -> {
            if (level.isClientSide()) return;
            BlockState state = level.getBlockState(pos);
            String stateStr = BlockStateCodec.serialize(state);
            SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
            int wx = ctx != null ? ctx.worldX() : pos.getX();
            int wy = ctx != null ? ctx.worldY() : pos.getY();
            int wz = ctx != null ? ctx.worldZ() : pos.getZ();

            queue.enqueueBlock(new BlockLogRecord(
                    System.currentTimeMillis(),
                    level.dimension().location().toString(),
                    wx, wy, wz,
                    ctx != null ? ctx.sublevelId() : null,
                    ctx != null ? ctx.localX() : null,
                    ctx != null ? ctx.localY() : null,
                    ctx != null ? ctx.localZ() : null,
                    actorUuid,
                    actorName,
                    BlockAction.INTERACT,
                    stateStr,
                    stateStr,
                    false,
                    null,
                    summary
            ));
        });
    }
}
