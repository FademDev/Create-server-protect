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

/**
 * Logs block modifications performed by Create mechanisms (Drill, Deployer, Harvester,
 * Contraptions) and Create's Wrench (rotation and sneak-removal).
 */
public final class CreateMechanismHook {
    private CreateMechanismHook() {}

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
        queue.enqueueBlock(new BlockLogRecord(
                System.currentTimeMillis(),
                level.dimension().location().toString(),
                ctx != null ? ctx.worldX() : pos.getX(),
                ctx != null ? ctx.worldY() : pos.getY(),
                ctx != null ? ctx.worldZ() : pos.getZ(),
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
        String actorUuid = ownerUuid != null && !ownerUuid.isBlank() ? ownerUuid : "contraption:" + mechanismName;
        String actorName = ownerName != null && !ownerName.isBlank()
                ? ownerName + " (" + mechanismName + ")"
                : "Create:" + mechanismName;

        queue.enqueueBlock(new BlockLogRecord(
                System.currentTimeMillis(),
                level.dimension().location().toString(),
                ctx != null ? ctx.worldX() : pos.getX(),
                ctx != null ? ctx.worldY() : pos.getY(),
                ctx != null ? ctx.worldZ() : pos.getZ(),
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
