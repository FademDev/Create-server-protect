package dev.fadem.createserverprotect.event;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.integration.CreateItemTransportHook;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Logs environmental grief vectors: explosions (TNT, creepers, wither, projectiles),
 * fluid-created blocks (lava+water), and player fluid tank/basin/drain interactions.
 * Bucket world placement/pickup and flowing fluid block destruction are handled by
 * {@code BucketItemMixin} and {@code FlowingFluidMixin}.
 */
public class EnvironmentEvents {
    private static final Queue<PendingFluidInteraction> PENDING_FLUID_INTERACTIONS = new ConcurrentLinkedQueue<>();

    private record PendingFluidInteraction(
            ServerLevel level,
            BlockPos pos,
            @Nullable Direction face,
            UUID playerUuid,
            String playerName,
            @Nullable SublevelTracker.SublevelContext sublevelCtx,
            Map<String, Integer> beforeFluids
    ) {}

    @SubscribeEvent
    public void onExplosionDetonate(ExplosionEvent.Detonate event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_EXPLOSIONS.get()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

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

            queue.enqueueBlock(new BlockLogRecord(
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
                    queue.enqueueItem(new ItemLogRecord(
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
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockPos pos = event.getPos();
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
                "fluid",
                "Fluid",
                BlockAction.FLUID_PLACE,
                BlockStateCodec.serialize(event.getOriginalState()),
                BlockStateCodec.serialize(event.getNewState()),
                false
        ));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onFluidTankInteract(PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getLevel();
        if (!(level instanceof ServerLevel serverLevel) || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!ProtectConfig.LOG_FLUIDS.get() || ProtectionEvents.isInspecting(player.getUUID())) return;

        ItemStack stack = event.getItemStack();
        if (!isPotentialFluidContainer(stack)) return;

        BlockPos pos = event.getPos();
        Direction face = event.getFace();
        IFluidHandler handler = resolveFluidHandler(serverLevel, pos, face);
        if (handler == null) return;

        Map<String, Integer> before = snapshotFluidHandler(handler);
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(serverLevel, pos);
        PENDING_FLUID_INTERACTIONS.add(new PendingFluidInteraction(
                serverLevel,
                pos.immutable(),
                face,
                player.getUUID(),
                player.getName().getString(),
                ctx,
                before
        ));
    }

    @SubscribeEvent
    public void onServerTickPost(ServerTickEvent.Post event) {
        if (PENDING_FLUID_INTERACTIONS.isEmpty()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) {
            PENDING_FLUID_INTERACTIONS.clear();
            return;
        }
        long now = System.currentTimeMillis();
        PendingFluidInteraction pending;
        while ((pending = PENDING_FLUID_INTERACTIONS.poll()) != null) {
            IFluidHandler handler = resolveFluidHandler(pending.level(), pending.pos(), pending.face());
            if (handler == null) continue;

            Map<String, Integer> after = snapshotFluidHandler(handler);
            Set<String> allFluids = new HashSet<>(pending.beforeFluids().keySet());
            allFluids.addAll(after.keySet());

            SublevelTracker.SublevelContext ctx = pending.sublevelCtx() != null
                    ? pending.sublevelCtx()
                    : SublevelTracker.resolveSublevelContext(pending.level(), pending.pos());
            String dim = pending.level().dimension().location().toString();
            int wx = ctx != null ? ctx.worldX() : pending.pos().getX();
            int wy = ctx != null ? ctx.worldY() : pending.pos().getY();
            int wz = ctx != null ? ctx.worldZ() : pending.pos().getZ();

            for (String fluidId : allFluids) {
                int oldMb = pending.beforeFluids().getOrDefault(fluidId, 0);
                int newMb = after.getOrDefault(fluidId, 0);
                int diff = newMb - oldMb;
                if (diff == 0) continue;

                ItemAction action = diff > 0 ? ItemAction.FLUID_FILL : ItemAction.FLUID_DRAIN;
                queue.enqueueItem(new ItemLogRecord(
                        now, dim, wx, wy, wz,
                        ctx != null ? ctx.sublevelId() : null,
                        ctx != null ? ctx.localX() : null,
                        ctx != null ? ctx.localY() : null,
                        ctx != null ? ctx.localZ() : null,
                        pending.playerUuid().toString(),
                        pending.playerName(),
                        action,
                        fluidId,
                        Math.abs(diff),
                        "fluid_mb"
                ));
            }
        }
    }

    private static boolean isPotentialFluidContainer(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.getItem() instanceof BucketItem) return true;
        if (stack.is(Items.GLASS_BOTTLE) || stack.is(Items.POTION)) return true;
        return stack.getCapability(Capabilities.FluidHandler.ITEM) != null;
    }

    private static @Nullable IFluidHandler resolveFluidHandler(Level level, BlockPos pos, @Nullable Direction face) {
        IFluidHandler handler = face != null ? level.getCapability(Capabilities.FluidHandler.BLOCK, pos, face) : null;
        if (handler == null) {
            handler = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, null);
        }
        return handler;
    }

    private static Map<String, Integer> snapshotFluidHandler(IFluidHandler handler) {
        Map<String, Integer> map = new HashMap<>();
        int tanks = handler.getTanks();
        for (int i = 0; i < tanks; i++) {
            FluidStack fluid = handler.getFluidInTank(i);
            if (!fluid.isEmpty()) {
                String id = BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString();
                map.merge(id, fluid.getAmount(), Integer::sum);
            }
        }
        return map;
    }
}
