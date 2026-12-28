package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.event.ProtectionEvents;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Logs blocks burned away by fire via {@code FireBlock#tryCatchFire} so rollbacks
 * can restore them (including container/sign NBT snapshots).
 */
@Mixin(FireBlock.class)
public abstract class FireBlockMixin {
    @Unique
    private static final ThreadLocal<BlockState> CSP_BEFORE_BURN = new ThreadLocal<>();

    @Inject(method = "tryCatchFire", at = @At("HEAD"), require = 0)
    private void csp$captureBeforeBurn(
            Level level,
            BlockPos pos,
            int chance,
            RandomSource random,
            int age,
            Direction face,
            CallbackInfo ci
    ) {
        if (level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) {
            CSP_BEFORE_BURN.remove();
            return;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            CSP_BEFORE_BURN.remove();
            return;
        }
        CSP_BEFORE_BURN.set(state);
    }

    @Inject(method = "tryCatchFire", at = @At("RETURN"), require = 0)
    private void csp$logAfterBurn(
            Level level,
            BlockPos pos,
            int chance,
            RandomSource random,
            int age,
            Direction face,
            CallbackInfo ci
    ) {
        BlockState before = CSP_BEFORE_BURN.get();
        CSP_BEFORE_BURN.remove();
        if (before == null || level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) {
            return;
        }
        BlockState after = level.getBlockState(pos);
        if (after.equals(before)) return;

        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();

        if (ProtectConfig.LOG_CONTAINER_BREAK_DROPS.get()) {
            ProtectionEvents.saveContainerSnapshot(level, pos, now, dim, wx, wy, wz, ctx);
        }

        queue.enqueueBlock(new BlockLogRecord(
                now, dim, wx, wy, wz,
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                "fire",
                "Fire",
                BlockAction.FIRE_BURN,
                BlockStateCodec.serialize(before),
                after.isAir() ? null : BlockStateCodec.serialize(after),
                false
        ));
    }
}
