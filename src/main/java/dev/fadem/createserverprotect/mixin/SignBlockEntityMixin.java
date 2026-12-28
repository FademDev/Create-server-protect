package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.event.ProtectionEvents;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.network.FilteredText;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Logs sign text edits and snapshots the sign NBT so text can be inspected and restored.
 */
@Mixin(SignBlockEntity.class)
public abstract class SignBlockEntityMixin {

    @Inject(method = "updateSignText", at = @At("RETURN"), require = 0)
    private void csp$onSignTextUpdated(Player player, boolean isFrontText, List<FilteredText> text, CallbackInfo ci) {
        if (!ProtectConfig.LOG_BLOCKS.get()) return;
        SignBlockEntity self = (SignBlockEntity) (Object) this;
        Level level = self.getLevel();
        if (level == null || level.isClientSide()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockPos pos = self.getBlockPos();
        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();

        String preview = text.stream()
                .map(FilteredText::raw)
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.joining(" | "));
        if (preview.length() > 120) {
            preview = preview.substring(0, 117) + "...";
        }
        String side = isFrontText ? "front" : "back";

        ProtectionEvents.saveContainerSnapshot(level, pos, now, dim, wx, wy, wz, ctx);

        queue.enqueueBlock(new BlockLogRecord(
                now, dim, wx, wy, wz,
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                player.getUUID().toString(),
                player.getName().getString(),
                BlockAction.SIGN_EDIT,
                side,
                preview.isEmpty() ? "(пусто)" : preview,
                false
        ));
    }
}
