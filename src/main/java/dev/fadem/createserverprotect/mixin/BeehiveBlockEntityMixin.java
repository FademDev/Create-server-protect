package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Logs bees entering and leaving beehives/bee nests as well as honey_level changes.
 */
@Mixin(BeehiveBlockEntity.class)
public abstract class BeehiveBlockEntityMixin {

    @Unique
    private static final ThreadLocal<BlockState> CSP_BEFORE_RELEASE = new ThreadLocal<>();

    @Inject(method = "addOccupant", at = @At("HEAD"), require = 0)
    private void csp$onBeeEnter(Entity entity, CallbackInfo ci) {
        if (!ProtectConfig.LOG_BLOCKS.get()) return;
        BeehiveBlockEntity self = (BeehiveBlockEntity) (Object) this;
        Level level = self.getLevel();
        if (level == null || level.isClientSide()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockPos pos = self.getBlockPos();
        BlockState state = self.getBlockState();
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
                entity != null ? entity.getUUID().toString() : "bee",
                entity != null ? entity.getName().getString() : "Bee",
                BlockAction.INTERACT,
                stateStr,
                stateStr,
                false,
                null,
                "bee_enter"
        ));
    }

    @Inject(method = "releaseOccupant", at = @At("HEAD"), require = 0)
    private static void csp$beforeBeeRelease(
            Level level, BlockPos pos, BlockState state, BeehiveBlockEntity.Occupant occupant,
            List<Entity> storedInHives, BeehiveBlockEntity.BeeReleaseStatus releaseStatus, BlockPos savedFlowerPos,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (level == null || level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) {
            CSP_BEFORE_RELEASE.remove();
            return;
        }
        CSP_BEFORE_RELEASE.set(state);
    }

    @Inject(method = "releaseOccupant", at = @At("RETURN"), require = 0)
    private static void csp$afterBeeRelease(
            Level level, BlockPos pos, BlockState state, BeehiveBlockEntity.Occupant occupant,
            List<Entity> storedInHives, BeehiveBlockEntity.BeeReleaseStatus releaseStatus, BlockPos savedFlowerPos,
            CallbackInfoReturnable<Boolean> cir
    ) {
        BlockState before = CSP_BEFORE_RELEASE.get();
        CSP_BEFORE_RELEASE.remove();
        if (before == null || !Boolean.TRUE.equals(cir.getReturnValue())) return;
        if (level == null || level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockState after = level.getBlockState(pos);
        String target = "bee_exit";
        if (before.hasProperty(BeehiveBlock.HONEY_LEVEL) && after.hasProperty(BeehiveBlock.HONEY_LEVEL)) {
            int beforeHoney = before.getValue(BeehiveBlock.HONEY_LEVEL);
            int afterHoney = after.getValue(BeehiveBlock.HONEY_LEVEL);
            if (afterHoney != beforeHoney) {
                target = "bee_exit:honey=" + beforeHoney + "->" + afterHoney;
            }
        }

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
                "bee",
                "Bee",
                BlockAction.INTERACT,
                BlockStateCodec.serialize(before),
                BlockStateCodec.serialize(after),
                false,
                null,
                target
        ));
    }
}
