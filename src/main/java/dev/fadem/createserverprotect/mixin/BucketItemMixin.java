package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.integration.MixinBridge.BucketPickupSnapshot;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BucketItem.class)
public abstract class BucketItemMixin {
    @Shadow
    @Final
    public Fluid content;

    @Unique
    private static final ThreadLocal<BlockState> CSP_BEFORE_EMPTY = new ThreadLocal<>();

    @Unique
    private static final ThreadLocal<BucketPickupSnapshot> CSP_BEFORE_PICKUP = new ThreadLocal<>();

    @Inject(method = "emptyContents(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;)Z", at = @At("HEAD"))
    private void csp$captureBeforeEmpty(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            @Nullable BlockHitResult hitResult,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (level.isClientSide() || !ProtectConfig.LOG_FLUIDS.get()) {
            CSP_BEFORE_EMPTY.remove();
            return;
        }
        CSP_BEFORE_EMPTY.set(level.getBlockState(pos));
    }

    @Inject(method = "emptyContents(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;)Z", at = @At("RETURN"))
    private void csp$logAfterEmpty(
            @Nullable Player player,
            Level level,
            BlockPos pos,
            @Nullable BlockHitResult hitResult,
            CallbackInfoReturnable<Boolean> cir
    ) {
        BlockState before = CSP_BEFORE_EMPTY.get();
        CSP_BEFORE_EMPTY.remove();
        if (before == null || level.isClientSide() || !ProtectConfig.LOG_FLUIDS.get()) {
            return;
        }
        if (!Boolean.TRUE.equals(cir.getReturnValue())) {
            return;
        }
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockState after = level.getBlockState(pos);
        if (after.equals(before)) return;

        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        String actorUuid = player != null ? player.getUUID().toString() : "dispenser";
        String actorName = player != null ? player.getName().getString() : "Dispenser";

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
                BlockAction.FLUID_PLACE,
                BlockStateCodec.serialize(before),
                BlockStateCodec.serialize(after),
                false
        ));
    }

    @Inject(method = "use(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResultHolder;", at = @At("HEAD"))
    private void csp$captureBeforePickup(
            Level level,
            Player player,
            InteractionHand hand,
            CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir
    ) {
        if (level.isClientSide() || this.content != Fluids.EMPTY || !ProtectConfig.LOG_FLUIDS.get()) {
            CSP_BEFORE_PICKUP.remove();
            return;
        }
        Vec3 eyePos = player.getEyePosition();
        Vec3 endPos = eyePos.add(player.getViewVector(1.0F).scale(player.blockInteractionRange()));
        BlockHitResult hit = level.clip(new ClipContext(eyePos, endPos, ClipContext.Block.OUTLINE, ClipContext.Fluid.SOURCE_ONLY, player));
        if (hit.getType() != HitResult.Type.BLOCK) {
            CSP_BEFORE_PICKUP.remove();
            return;
        }
        BlockPos hitPos = hit.getBlockPos();
        BlockState state = level.getBlockState(hitPos);
        if (state.getFluidState().isEmpty()) {
            CSP_BEFORE_PICKUP.remove();
            return;
        }
        CSP_BEFORE_PICKUP.set(new BucketPickupSnapshot(hitPos.immutable(), state));
    }

    @Inject(method = "use(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResultHolder;", at = @At("RETURN"))
    private void csp$logAfterPickup(
            Level level,
            Player player,
            InteractionHand hand,
            CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir
    ) {
        BucketPickupSnapshot snap = CSP_BEFORE_PICKUP.get();
        CSP_BEFORE_PICKUP.remove();
        if (snap == null || level.isClientSide() || !ProtectConfig.LOG_FLUIDS.get()) {
            return;
        }
        InteractionResultHolder<ItemStack> result = cir.getReturnValue();
        if (result == null || !result.getResult().consumesAction()) {
            return;
        }
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockState after = level.getBlockState(snap.pos());
        if (after.equals(snap.state())) return;

        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, snap.pos());
        queue.enqueueBlock(new BlockLogRecord(
                System.currentTimeMillis(),
                level.dimension().location().toString(),
                ctx != null ? ctx.worldX() : snap.pos().getX(),
                ctx != null ? ctx.worldY() : snap.pos().getY(),
                ctx != null ? ctx.worldZ() : snap.pos().getZ(),
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                player.getUUID().toString(),
                player.getName().getString(),
                BlockAction.FLUID_PICKUP,
                BlockStateCodec.serialize(snap.state()),
                BlockStateCodec.serialize(after),
                false
        ));
    }
}
