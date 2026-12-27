package dev.fadem.createserverprotect.integration;

import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logs block modifications performed by Create mechanisms (Drill, Deployer, Harvester,
 * Contraptions) and Create's Wrench (rotation and sneak-removal).
 */
public final class CreateMechanismHook {
    private static final ThreadLocal<Boolean> WRENCH_IN_PROGRESS = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Map<String, Long> RECENT_WRENCH_ACTIONS = new ConcurrentHashMap<>();
    private static final long WRENCH_SUPPRESS_WINDOW_MS = 250L;

    private CreateMechanismHook() {}

    public static void beginWrenchUse() {
        WRENCH_IN_PROGRESS.set(Boolean.TRUE);
    }

    public static void endWrenchUse() {
        WRENCH_IN_PROGRESS.remove();
    }

    public static boolean isWrenchInProgress() {
        return Boolean.TRUE.equals(WRENCH_IN_PROGRESS.get());
    }

    public static void markWrenchModified(Level level, BlockPos pos) {
        String key = posKey(level, pos);
        long now = System.currentTimeMillis();
        RECENT_WRENCH_ACTIONS.put(key, now);
        if (RECENT_WRENCH_ACTIONS.size() > 256) {
            long cutoff = now - WRENCH_SUPPRESS_WINDOW_MS * 4;
            RECENT_WRENCH_ACTIONS.entrySet().removeIf(e -> e.getValue() < cutoff);
        }
    }

    public static boolean shouldSuppressPlaceForWrench(Level level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (isWrenchInProgress()) {
            return true;
        }
        Long ts = RECENT_WRENCH_ACTIONS.get(posKey(level, pos));
        if (ts == null) {
            return false;
        }
        long age = System.currentTimeMillis() - ts;
        if (age > WRENCH_SUPPRESS_WINDOW_MS) {
            return false;
        }
        return oldState.getBlock() == newState.getBlock();
    }

    private static String posKey(Level level, BlockPos pos) {
        return level.dimension().location() + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    public static void recordWrenchAction(
            AsyncLogQueue queue,
            Level level,
            BlockPos pos,
            @Nullable Player player,
            BlockState oldState,
            @Nullable BlockState newState,
            boolean removed
    ) {
        if (!ProtectConfig.LOG_CREATE_WRENCH.get()) return;
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        String dim = level.dimension().location().toString();
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();
        if (removed) {
            CreateItemTransportHook.clearBlockOwner(dim, wx, wy, wz, ctx);
        }
        queue.enqueueBlock(new BlockLogRecord(
                System.currentTimeMillis(),
                dim, wx, wy, wz,
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                player != null ? player.getUUID().toString() : "wrench",
                player != null ? player.getName().getString() : "Wrench",
                removed ? BlockAction.WRENCH_REMOVE : BlockAction.WRENCH_ROTATE,
                BlockStateCodec.serialize(oldState),
                newState != null ? BlockStateCodec.serialize(newState) : null,
                false
        ));
    }

    public static void recordContraptionBlockChange(
            AsyncLogQueue queue,
            Level level,
            BlockPos pos,
            String mechanismName,
            @Nullable String ownerUuid,
            @Nullable String ownerName,
            BlockState oldState,
            @Nullable BlockState newState,
            boolean isBreak
    ) {
        if (!ProtectConfig.LOG_CREATE_CONTRAPTIONS.get()) return;
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        String dim = level.dimension().location().toString();
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();
        String actorUuid = ownerUuid != null && !ownerUuid.isBlank() ? ownerUuid : "contraption:" + mechanismName;
        String actorName = ownerName != null && !ownerName.isBlank()
                ? ownerName + " (" + mechanismName + ")"
                : "Create:" + mechanismName;

        if (isBreak) {
            CreateItemTransportHook.clearBlockOwner(dim, wx, wy, wz, ctx);
        } else if (ownerUuid != null && !ownerUuid.isBlank()) {
            CreateItemTransportHook.recordBlockPlaced(dim, wx, wy, wz, ctx, actorUuid, actorName);
        }

        queue.enqueueBlock(new BlockLogRecord(
                System.currentTimeMillis(),
                dim, wx, wy, wz,
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                actorUuid,
                actorName,
                isBreak ? BlockAction.CONTRAPTION_BREAK : BlockAction.CONTRAPTION_PLACE,
                BlockStateCodec.serialize(oldState),
                newState != null ? BlockStateCodec.serialize(newState) : null,
                false
        ));
    }
}
