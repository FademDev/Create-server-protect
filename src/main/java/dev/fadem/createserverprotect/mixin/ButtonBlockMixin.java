package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Logs button presses directly via ButtonBlock#press (covers hand presses and projectile hits).
 */
@Mixin(ButtonBlock.class)
public abstract class ButtonBlockMixin {

    @Inject(method = "press", at = @At("HEAD"), require = 0)
    private void csp$onButtonPress(BlockState state, Level level, BlockPos pos, @Nullable Player player, CallbackInfo ci) {
        if (level == null || level.isClientSide()) return;
        if (!ProtectConfig.LOG_BLOCKS.get()) return;
        if (state.getValue(ButtonBlock.POWERED)) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        String dim = level.dimension().location().toString();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();

        String actorUuid = player != null ? player.getUUID().toString() : "environment";
        String actorName = player != null ? player.getName().getString() : "Environment";
        BlockState pressedState = state.setValue(ButtonBlock.POWERED, true);

        queue.enqueueBlock(new BlockLogRecord(
                System.currentTimeMillis(),
                dim, wx, wy, wz,
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                actorUuid,
                actorName,
                BlockAction.INTERACT,
                BlockStateCodec.serialize(state),
                BlockStateCodec.serialize(pressedState),
                false
        ));
    }
}
