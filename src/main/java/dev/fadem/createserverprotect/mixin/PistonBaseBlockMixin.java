package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.integration.CreateItemTransportHook;
import dev.fadem.createserverprotect.integration.MixinBridge.PistonMoveSnapshot;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Tracks blocks moved by pistons so ownership metadata and inspection history
 * follow blocks across piston pushes/pulls.
 */
@Mixin(PistonBaseBlock.class)
public abstract class PistonBaseBlockMixin {
    @Unique
    private static final ThreadLocal<List<PistonMoveSnapshot>> CSP_PISTON_SNAPSHOT = new ThreadLocal<>();

    @Inject(method = "moveBlocks(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Z)Z", at = @At("HEAD"))
    private void csp$captureBeforeMove(
            Level level,
            BlockPos pos,
            Direction facing,
            boolean extending,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) {
            CSP_PISTON_SNAPSHOT.remove();
            return;
        }
        PistonStructureResolver resolver = new PistonStructureResolver(level, pos, facing, extending);
        if (!resolver.resolve()) {
            CSP_PISTON_SNAPSHOT.remove();
            return;
        }
        Direction moveDir = extending ? facing : facing.getOpposite();
        List<BlockPos> toPush = resolver.getToPush();
        if (toPush.isEmpty()) {
            CSP_PISTON_SNAPSHOT.remove();
            return;
        }
        List<PistonMoveSnapshot> list = new ArrayList<>(toPush.size());
        for (BlockPos from : toPush) {
            BlockState state = level.getBlockState(from);
            if (!state.isAir()) {
                list.add(new PistonMoveSnapshot(from.immutable(), from.relative(moveDir).immutable(), state));
            }
        }
        if (list.isEmpty()) {
            CSP_PISTON_SNAPSHOT.remove();
        } else {
            CSP_PISTON_SNAPSHOT.set(list);
        }
    }

    @Inject(method = "moveBlocks(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Z)Z", at = @At("RETURN"))
    private void csp$logAfterMove(
            Level level,
            BlockPos pos,
            Direction facing,
            boolean extending,
            CallbackInfoReturnable<Boolean> cir
    ) {
        List<PistonMoveSnapshot> snapshots = CSP_PISTON_SNAPSHOT.get();
        CSP_PISTON_SNAPSHOT.remove();
        if (snapshots == null || level.isClientSide() || !Boolean.TRUE.equals(cir.getReturnValue())) {
            return;
        }
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();

        for (PistonMoveSnapshot snap : snapshots) {
            SublevelTracker.SublevelContext fromCtx = SublevelTracker.resolveSublevelContext(level, snap.from());
            SublevelTracker.SublevelContext toCtx = SublevelTracker.resolveSublevelContext(level, snap.to());

            CreateItemTransportHook.moveBlockOwner(dim, snap.from(), snap.to(), fromCtx, toCtx);

            int toX = toCtx != null ? toCtx.worldX() : snap.to().getX();
            int toY = toCtx != null ? toCtx.worldY() : snap.to().getY();
            int toZ = toCtx != null ? toCtx.worldZ() : snap.to().getZ();

            queue.enqueueBlock(new BlockLogRecord(
                    now, dim, toX, toY, toZ,
                    toCtx != null ? toCtx.sublevelId() : null,
                    toCtx != null ? toCtx.localX() : null,
                    toCtx != null ? toCtx.localY() : null,
                    toCtx != null ? toCtx.localZ() : null,
                    "piston",
                    "Piston (" + snap.from().toShortString() + " -> " + snap.to().toShortString() + ")",
                    BlockAction.PISTON_MOVE,
                    BlockStateCodec.serialize(snap.state()),
                    BlockStateCodec.serialize(snap.state()),
                    false
            ));
        }
    }
}
