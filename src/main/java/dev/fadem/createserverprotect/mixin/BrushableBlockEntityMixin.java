package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Logs brushing suspicious sand/gravel and extracting loot items with a brush.
 */
@Mixin(BrushableBlockEntity.class)
public abstract class BrushableBlockEntityMixin {

    @Shadow
    private ItemStack item;

    @Shadow
    private int brushCount;

    @Unique
    private static final ThreadLocal<ItemStack> CSP_BRUSH_LOOT = new ThreadLocal<>();
    @Unique
    private static final ThreadLocal<BlockState> CSP_BRUSH_BEFORE_STATE = new ThreadLocal<>();

    @Inject(method = "brush", at = @At("HEAD"), require = 0)
    private void csp$onBrushStart(long gameTime, Player player, Direction hitDirection, CallbackInfoReturnable<Boolean> cir) {
        if (!ProtectConfig.LOG_BLOCKS.get()) return;
        BrushableBlockEntity self = (BrushableBlockEntity) (Object) this;
        Level level = self.getLevel();
        if (level == null || level.isClientSide() || this.brushCount != 0) return;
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
                player.getUUID().toString(),
                player.getName().getString(),
                BlockAction.INTERACT,
                stateStr,
                stateStr,
                false,
                null,
                "brush_start"
        ));
    }

    @Inject(method = "brushingCompleted", at = @At("HEAD"), require = 0)
    private void csp$beforeBrushComplete(Player player, CallbackInfo ci) {
        BrushableBlockEntity self = (BrushableBlockEntity) (Object) this;
        Level level = self.getLevel();
        if (level == null || level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) {
            CSP_BRUSH_LOOT.remove();
            CSP_BRUSH_BEFORE_STATE.remove();
            return;
        }
        CSP_BRUSH_LOOT.set(this.item == null || this.item.isEmpty() ? ItemStack.EMPTY : this.item.copy());
        CSP_BRUSH_BEFORE_STATE.set(self.getBlockState());
    }

    @Inject(method = "brushingCompleted", at = @At("RETURN"), require = 0)
    private void csp$afterBrushComplete(Player player, CallbackInfo ci) {
        ItemStack loot = CSP_BRUSH_LOOT.get();
        BlockState before = CSP_BRUSH_BEFORE_STATE.get();
        CSP_BRUSH_LOOT.remove();
        CSP_BRUSH_BEFORE_STATE.remove();
        if (before == null) return;
        BrushableBlockEntity self = (BrushableBlockEntity) (Object) this;
        Level level = self.getLevel();
        if (level == null || level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockPos pos = self.getBlockPos();
        BlockState after = level.getBlockState(pos);
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();
        String subId = ctx != null ? ctx.sublevelId() : null;
        Integer lx = ctx != null ? ctx.localX() : null;
        Integer ly = ctx != null ? ctx.localY() : null;
        Integer lz = ctx != null ? ctx.localZ() : null;
        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();

        queue.enqueueBlock(new BlockLogRecord(
                now, dim, wx, wy, wz, subId, lx, ly, lz,
                player.getUUID().toString(), player.getName().getString(),
                BlockAction.INTERACT,
                BlockStateCodec.serialize(before),
                BlockStateCodec.serialize(after),
                false,
                null,
                "brush_complete"
        ));

        if (loot != null && !loot.isEmpty()) {
            String itemId = BuiltInRegistries.ITEM.getKey(loot.getItem()).toString();
            queue.enqueueItem(new ItemLogRecord(
                    now, dim, wx, wy, wz, subId, lx, ly, lz,
                    player.getUUID().toString(), player.getName().getString(),
                    ItemAction.TAKE, itemId, loot.getCount(), "brush_archaeology"
            ));
        }
    }
}
