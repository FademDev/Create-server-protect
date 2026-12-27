package dev.fadem.createserverprotect.event;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.integration.CreateItemTransportHook;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logs environmental grief vectors: explosions (TNT, creepers, wither, projectiles)
 * and fluids (lava/water bucket placement and pickup, fluid-created blocks).
 */
public class EnvironmentEvents {
    private static final Map<String, Long> RECENT_BUCKET_EVENTS = new ConcurrentHashMap<>();
    private static final long BUCKET_DEDUP_WINDOW_MS = 150L;

    @SubscribeEvent
    public void onExplosionDetonate(ExplosionEvent.Detonate event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_EXPLOSIONS.get()) return;

        Explosion explosion = event.getExplosion();
        LivingEntity indirect = explosion.getIndirectSourceEntity();
        Entity direct = explosion.getDirectSourceEntity();

        String actorUuid;
        String actorName;
        if (indirect != null) {
            actorUuid = indirect.getUUID().toString();
            actorName = indirect.getName().getString() + " (explosion)";
        } else if (direct != null) {
            actorUuid = direct.getUUID().toString();
            actorName = direct.getName().getString() + " (explosion)";
        } else {
            actorUuid = "explosion";
            actorName = "Explosion";
        }

        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();

        for (BlockPos pos : event.getAffectedBlocks()) {
            BlockState oldState = level.getBlockState(pos);
            if (oldState.isAir()) continue;

            SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
            int wx = ctx != null ? ctx.worldX() : pos.getX();
            int wy = ctx != null ? ctx.worldY() : pos.getY();
            int wz = ctx != null ? ctx.worldZ() : pos.getZ();
            CreateItemTransportHook.clearBlockOwner(dim, wx, wy, wz, ctx);

            CreateServerProtect.getQueue().enqueueBlock(new BlockLogRecord(
                    now, dim, wx, wy, wz,
                    ctx != null ? ctx.sublevelId() : null,
                    ctx != null ? ctx.localX() : null,
                    ctx != null ? ctx.localY() : null,
                    ctx != null ? ctx.localZ() : null,
                    actorUuid, actorName,
                    BlockAction.EXPLODE,
                    BlockStateCodec.serialize(oldState),
                    null,
                    false
            ));

            if (ProtectConfig.LOG_CONTAINER_BREAK_DROPS.get()) {
                ProtectionEvents.saveContainerSnapshot(level, pos, now, dim, wx, wy, wz, ctx);
                Map<String, Integer> contents = ProtectionEvents.snapshotBlockInventory(level, pos);
                for (Map.Entry<String, Integer> entry : contents.entrySet()) {
                    CreateServerProtect.getQueue().enqueueItem(new ItemLogRecord(
                            now, dim, wx, wy, wz,
                            ctx != null ? ctx.sublevelId() : null,
                            ctx != null ? ctx.localX() : null,
                            ctx != null ? ctx.localY() : null,
                            ctx != null ? ctx.localZ() : null,
                            actorUuid, actorName,
                            ItemAction.DROP_ON_BREAK,
                            entry.getKey(),
                            entry.getValue(),
                            "container_exploded"
                    ));
                }
            }
        }
    }

    @SubscribeEvent
    public void onFluidPlaceBlock(BlockEvent.FluidPlaceBlockEvent event) {
        if (!(event.getLevel() instanceof Level level) || level.isClientSide()) return;
        if (!ProtectConfig.LOG_FLUIDS.get()) return;

        BlockPos pos = event.getPos();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        CreateServerProtect.getQueue().enqueueBlock(new BlockLogRecord(
                System.currentTimeMillis(),
                level.dimension().location().toString(),
                ctx != null ? ctx.worldX() : pos.getX(),
                ctx != null ? ctx.worldY() : pos.getY(),
                ctx != null ? ctx.worldZ() : pos.getZ(),
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                "fluid",
                "Fluid",
                BlockAction.FLUID_PLACE,
                BlockStateCodec.serialize(event.getOriginalState()),
                BlockStateCodec.serialize(event.getNewState()),
                false
        ));
    }

    @SubscribeEvent
    public void onBucketUse(PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_FLUIDS.get()) return;
        Player player = event.getEntity();
        if (ProtectionEvents.isInspecting(player.getUUID())) return;
        ItemStack stack = event.getItemStack();
        if (!(stack.getItem() instanceof BucketItem bucket)) return;
        BlockPos clickedPos = event.getPos();
        BlockState clickedState = level.getBlockState(clickedPos);
        BlockPos placePos = clickedState.canBeReplaced() || event.getFace() == null
                ? clickedPos : clickedPos.relative(event.getFace());
        handleBucketInteraction(level, player, stack, bucket, clickedPos, placePos);
    }

    @SubscribeEvent
    public void onBucketRightClickItem(PlayerInteractEvent.RightClickItem event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_FLUIDS.get()) return;
        Player player = event.getEntity();
        if (ProtectionEvents.isInspecting(player.getUUID())) return;
        ItemStack stack = event.getItemStack();
        if (!(stack.getItem() instanceof BucketItem bucket)) return;
        Vec3 eyePos = player.getEyePosition();
        Vec3 endPos = eyePos.add(player.getViewVector(1.0F).scale(player.blockInteractionRange()));
        ClipContext.Fluid mode = stack.is(Items.BUCKET) ? ClipContext.Fluid.SOURCE_ONLY : ClipContext.Fluid.NONE;
        BlockHitResult hit = level.clip(new ClipContext(eyePos, endPos, ClipContext.Block.OUTLINE, mode, player));
        if (hit.getType() != HitResult.Type.BLOCK) return;
        BlockPos clickedPos = hit.getBlockPos();
        BlockState clickedState = level.getBlockState(clickedPos);
        BlockPos placePos = clickedState.canBeReplaced() ? clickedPos : clickedPos.relative(hit.getDirection());
        handleBucketInteraction(level, player, stack, bucket, clickedPos, placePos);
    }

    private static void handleBucketInteraction(
            Level level, Player player, ItemStack stack, BucketItem bucket, BlockPos clickedPos, BlockPos targetPos
    ) {
        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();
        if (stack.is(Items.BUCKET)) {
            Fluid fluid = level.getBlockState(clickedPos).getFluidState().getType();
            BlockPos pickupPos = clickedPos;
            if (fluid == Fluids.EMPTY) {
                fluid = level.getBlockState(targetPos).getFluidState().getType();
                pickupPos = targetPos;
            }
            if (fluid != Fluids.EMPTY && allowBucketLog(dim, player, pickupPos, BlockAction.FLUID_PICKUP, now)) {
                SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pickupPos);
                CreateServerProtect.getQueue().enqueueBlock(new BlockLogRecord(
                        now, dim,
                        ctx != null ? ctx.worldX() : pickupPos.getX(),
                        ctx != null ? ctx.worldY() : pickupPos.getY(),
                        ctx != null ? ctx.worldZ() : pickupPos.getZ(),
                        ctx != null ? ctx.sublevelId() : null,
                        ctx != null ? ctx.localX() : null,
                        ctx != null ? ctx.localY() : null,
                        ctx != null ? ctx.localZ() : null,
                        player.getUUID().toString(), player.getName().getString(),
                        BlockAction.FLUID_PICKUP,
                        BuiltInRegistries.FLUID.getKey(fluid).toString(), "minecraft:air", false
                ));
            }
        } else if (bucket.content != Fluids.EMPTY && allowBucketLog(dim, player, targetPos, BlockAction.FLUID_PLACE, now)) {
            SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, targetPos);
            BlockState oldState = level.getBlockState(targetPos);
            CreateServerProtect.getQueue().enqueueBlock(new BlockLogRecord(
                    now, dim,
                    ctx != null ? ctx.worldX() : targetPos.getX(),
                    ctx != null ? ctx.worldY() : targetPos.getY(),
                    ctx != null ? ctx.worldZ() : targetPos.getZ(),
                    ctx != null ? ctx.sublevelId() : null,
                    ctx != null ? ctx.localX() : null,
                    ctx != null ? ctx.localY() : null,
                    ctx != null ? ctx.localZ() : null,
                    player.getUUID().toString(), player.getName().getString(),
                    BlockAction.FLUID_PLACE,
                    BlockStateCodec.serialize(oldState),
                    BuiltInRegistries.FLUID.getKey(bucket.content).toString(), false
            ));
        }
    }

    private static boolean allowBucketLog(String dim, Player player, BlockPos pos, BlockAction action, long now) {
        String key = dim + "|" + player.getUUID() + "|" + action.name() + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
        Long prev = RECENT_BUCKET_EVENTS.put(key, now);
        if (RECENT_BUCKET_EVENTS.size() > 256) {
            long cutoff = now - BUCKET_DEDUP_WINDOW_MS * 4;
            RECENT_BUCKET_EVENTS.entrySet().removeIf(e -> e.getValue() < cutoff);
        }
        return prev == null || (now - prev) > BUCKET_DEDUP_WINDOW_MS;
    }
}
