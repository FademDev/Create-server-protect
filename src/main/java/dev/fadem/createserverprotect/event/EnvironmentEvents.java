package dev.fadem.createserverprotect.event;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

import java.util.Map;

/**
 * Logs environmental grief vectors: explosions (TNT, creepers, wither, projectiles)
 * and fluids (lava/water bucket placement and pickup, fluid-created blocks).
 */
public class EnvironmentEvents {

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
        BlockPos targetPos = event.getFace() != null ? clickedPos.relative(event.getFace()) : clickedPos;
        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();

        if (stack.is(Items.BUCKET)) {
            BlockState clickedState = level.getBlockState(clickedPos);
            Fluid fluid = clickedState.getFluidState().getType();
            BlockPos pickupPos = clickedPos;
            if (fluid == Fluids.EMPTY) {
                BlockState targetState = level.getBlockState(targetPos);
                fluid = targetState.getFluidState().getType();
                pickupPos = targetPos;
            }
            if (fluid != Fluids.EMPTY) {
                SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pickupPos);
                String fluidId = BuiltInRegistries.FLUID.getKey(fluid).toString();
                CreateServerProtect.getQueue().enqueueBlock(new BlockLogRecord(
                        now, dim,
                        ctx != null ? ctx.worldX() : pickupPos.getX(),
                        ctx != null ? ctx.worldY() : pickupPos.getY(),
                        ctx != null ? ctx.worldZ() : pickupPos.getZ(),
                        ctx != null ? ctx.sublevelId() : null,
                        ctx != null ? ctx.localX() : null,
                        ctx != null ? ctx.localY() : null,
                        ctx != null ? ctx.localZ() : null,
                        player.getUUID().toString(),
                        player.getName().getString(),
                        BlockAction.FLUID_PICKUP,
                        fluidId,
                        "minecraft:air",
                        false
                ));
            }
        } else {
            Fluid fluid = bucket.content;
            if (fluid != Fluids.EMPTY) {
                SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, targetPos);
                BlockState oldState = level.getBlockState(targetPos);
                String fluidId = BuiltInRegistries.FLUID.getKey(fluid).toString();
                CreateServerProtect.getQueue().enqueueBlock(new BlockLogRecord(
                        now, dim,
                        ctx != null ? ctx.worldX() : targetPos.getX(),
                        ctx != null ? ctx.worldY() : targetPos.getY(),
                        ctx != null ? ctx.worldZ() : targetPos.getZ(),
                        ctx != null ? ctx.sublevelId() : null,
                        ctx != null ? ctx.localX() : null,
                        ctx != null ? ctx.localY() : null,
                        ctx != null ? ctx.localZ() : null,
                        player.getUUID().toString(),
                        player.getName().getString(),
                        BlockAction.FLUID_PLACE,
                        BlockStateCodec.serialize(oldState),
                        fluidId,
                        false
                ));
            }
        }
    }
}
