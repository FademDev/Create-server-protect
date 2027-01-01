package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.integration.MixinBridge;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Logs taking a book out of a lectern via the GUI "Take Book" button.
 */
@Mixin(LecternBlockEntity.class)
public abstract class LecternBlockEntityMixin {

    @Shadow
    ItemStack book;

    @Inject(method = "onBookItemRemove", at = @At("HEAD"), require = 0)
    private void csp$onBookRemoved(CallbackInfo ci) {
        if (!ProtectConfig.LOG_BLOCKS.get()) return;
        Player taker = MixinBridge.getLecternTaker();
        if (taker == null) return;
        LecternBlockEntity self = (LecternBlockEntity) (Object) this;
        Level level = self.getLevel();
        if (level == null || level.isClientSide()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        String bookId = (this.book != null && !this.book.isEmpty())
                ? BuiltInRegistries.ITEM.getKey(this.book.getItem()).toString()
                : "minecraft:book";
        BlockPos pos = self.getBlockPos();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();

        queue.enqueueItem(new ItemLogRecord(
                System.currentTimeMillis(),
                level.dimension().location().toString(),
                wx, wy, wz,
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                taker.getUUID().toString(),
                taker.getName().getString(),
                ItemAction.TAKE,
                bookId,
                1,
                "lectern"
        ));
    }
}
