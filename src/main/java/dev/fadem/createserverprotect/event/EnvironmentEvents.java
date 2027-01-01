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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logs environmental grief vectors: explosions (TNT, TNT minecarts, creepers, end crystals,
 * mob-triggered TNT) with separate culprit (actor) and mob target attribution, and fluids.
 */
public class EnvironmentEvents {
    private static final String TAG_PLACER_UUID = "csp_placer_uuid";
    private static final String TAG_PLACER_NAME = "csp_placer_name";
    private static final String TAG_IGNITER_UUID = "csp_igniter_uuid";
    private static final String TAG_IGNITER_NAME = "csp_igniter_name";
    private static final String TAG_TARGET_UUID = "csp_target_uuid";
    private static final String TAG_TARGET_NAME = "csp_target_name";

    private record PendingPlacement(String dim, BlockPos pos, String uuid, String name, long ts) {}

    private static final Map<UUID, PendingPlacement> PENDING_TNT_MINECARTS = new ConcurrentHashMap<>();
    private static final Map<UUID, PendingPlacement> PENDING_END_CRYSTALS = new ConcurrentHashMap<>();

    @SubscribeEvent
    public void onEntityInteractTrack(PlayerInteractEvent.EntityInteract event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_EXPLOSIONS.get()) return;
        Player player = event.getEntity();
        ItemStack stack = event.getItemStack();
        Entity target = event.getTarget();

        if (target instanceof Creeper && (stack.is(Items.FLINT_AND_STEEL) || stack.is(Items.FIRE_CHARGE))) {
            CompoundTag data = target.getPersistentData();
            data.putString(TAG_IGNITER_UUID, player.getUUID().toString());
            data.putString(TAG_IGNITER_NAME, player.getName().getString());
        } else if (target instanceof MinecartTNT && (stack.is(Items.FLINT_AND_STEEL) || stack.is(Items.FIRE_CHARGE))) {
            CompoundTag data = target.getPersistentData();
            data.putString(TAG_IGNITER_UUID, player.getUUID().toString());
            data.putString(TAG_IGNITER_NAME, player.getName().getString());
        }
    }

    @SubscribeEvent
    public void onAttackEntityTrack(AttackEntityEvent event) {
        Level level = event.getEntity().level();
        if (level.isClientSide() || !ProtectConfig.LOG_EXPLOSIONS.get()) return;
        Entity target = event.getTarget();
        if (target instanceof EndCrystal) {
            CompoundTag data = target.getPersistentData();
            data.putString(TAG_IGNITER_UUID, event.getEntity().getUUID().toString());
            data.putString(TAG_IGNITER_NAME, event.getEntity().getName().getString());
        } else if (target instanceof MinecartTNT) {
            CompoundTag data = target.getPersistentData();
            data.putString(TAG_IGNITER_UUID, event.getEntity().getUUID().toString());
            data.putString(TAG_IGNITER_NAME, event.getEntity().getName().getString());
        }
    }

    @SubscribeEvent
    public void onLivingDamageTrack(LivingIncomingDamageEvent event) {
        Level level = event.getEntity().level();
        if (level.isClientSide() || !ProtectConfig.LOG_EXPLOSIONS.get()) return;
        Entity target = event.getEntity();
        Entity attacker = event.getSource().getEntity();
        if (attacker instanceof Mob mob && mob.getTarget() != null && target instanceof Creeper) {
            CompoundTag data = target.getPersistentData();
            data.putString(TAG_TARGET_UUID, mob.getTarget().getUUID().toString());
            data.putString(TAG_TARGET_NAME, mob.getTarget().getName().getString());
        }
    }

    @SubscribeEvent
    public void onEntityJoinTrack(EntityJoinLevelEvent event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_EXPLOSIONS.get()) return;
        Entity entity = event.getEntity();
        long now = System.currentTimeMillis();
        String dim = level.dimension().location().toString();

        if (entity instanceof MinecartTNT) {
            matchPendingPlacement(PENDING_TNT_MINECARTS, entity, dim, now);
        } else if (entity instanceof EndCrystal) {
            matchPendingPlacement(PENDING_END_CRYSTALS, entity, dim, now);
        } else if (entity instanceof Projectile proj && proj.getOwner() instanceof Mob mob) {
            LivingEntity mobTarget = mob.getTarget();
            if (mobTarget != null) {
                CompoundTag pData = proj.getPersistentData();
                pData.putString(TAG_TARGET_UUID, mobTarget.getUUID().toString());
                pData.putString(TAG_TARGET_NAME, mobTarget.getName().getString());
            }
        }
    }

    @SubscribeEvent
    public void onProjectileImpactTrack(ProjectileImpactEvent event) {
        Projectile proj = event.getProjectile();
        if (proj.level().isClientSide() || !ProtectConfig.LOG_EXPLOSIONS.get()) return;
        Entity owner = proj.getOwner();
        CompoundTag pData = proj.getPersistentData();
        String targetUuid = pData.contains(TAG_TARGET_UUID) ? pData.getString(TAG_TARGET_UUID) : null;
        String targetName = pData.contains(TAG_TARGET_NAME) ? pData.getString(TAG_TARGET_NAME) : null;
        if (targetName == null && owner instanceof Mob mob && mob.getTarget() != null) {
            targetUuid = mob.getTarget().getUUID().toString();
            targetName = mob.getTarget().getName().getString();
        }
        if (event.getRayTraceResult() instanceof net.minecraft.world.phys.EntityHitResult ehr) {
            Entity hit = ehr.getEntity();
            if (hit instanceof EndCrystal || hit instanceof MinecartTNT || hit instanceof Creeper || hit instanceof PrimedTnt) {
                CompoundTag hData = hit.getPersistentData();
                if (owner != null) {
                    hData.putString(TAG_IGNITER_UUID, owner.getUUID().toString());
                    hData.putString(TAG_IGNITER_NAME, owner.getName().getString());
                }
                if (targetName != null) {
                    hData.putString(TAG_TARGET_UUID, targetUuid != null ? targetUuid : "unknown");
                    hData.putString(TAG_TARGET_NAME, targetName);
                }
            }
        }
    }

    private static void matchPendingPlacement(Map<UUID, PendingPlacement> map, Entity entity, String dim, long now) {
        map.entrySet().removeIf(e -> now - e.getValue().ts() > 3000L);
        BlockPos ePos = entity.blockPosition();
        for (Map.Entry<UUID, PendingPlacement> entry : map.entrySet()) {
            PendingPlacement p = entry.getValue();
            if (!p.dim().equals(dim)) continue;
            if (p.pos().distSqr(ePos) <= 9.0) {
                CompoundTag data = entity.getPersistentData();
                data.putString(TAG_PLACER_UUID, p.uuid());
                data.putString(TAG_PLACER_NAME, p.name());
                map.remove(entry.getKey());
                break;
            }
        }
    }

    @SubscribeEvent
    public void onExplosionDetonate(ExplosionEvent.Detonate event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_EXPLOSIONS.get()) return;

        Explosion explosion = event.getExplosion();
        LivingEntity indirect = explosion.getIndirectSourceEntity();
        Entity direct = explosion.getDirectSourceEntity();

        String actorUuid = "explosion";
        String actorName = "Explosion";
        String targetUuid = null;
        String targetName = null;

        if (direct instanceof Creeper creeper) {
            CompoundTag data = creeper.getPersistentData();
            if (data.contains(TAG_IGNITER_NAME)) {
                actorUuid = data.getString(TAG_IGNITER_UUID);
                actorName = data.getString(TAG_IGNITER_NAME) + " (creeper)";
            } else {
                actorUuid = creeper.getUUID().toString();
                actorName = creeper.getName().getString() + " (explosion)";
            }
            LivingEntity mobTarget = creeper.getTarget();
            if (mobTarget != null) {
                targetUuid = mobTarget.getUUID().toString();
                targetName = mobTarget.getName().getString();
            } else if (data.contains(TAG_TARGET_NAME)) {
                targetUuid = data.getString(TAG_TARGET_UUID);
                targetName = data.getString(TAG_TARGET_NAME);
            }
        } else if (direct instanceof MinecartTNT cart) {
            CompoundTag data = cart.getPersistentData();
            if (data.contains(TAG_IGNITER_NAME)) {
                actorUuid = data.getString(TAG_IGNITER_UUID);
                actorName = data.getString(TAG_IGNITER_NAME) + " (tnt_minecart)";
            } else if (data.contains(TAG_PLACER_NAME)) {
                actorUuid = data.getString(TAG_PLACER_UUID);
                actorName = data.getString(TAG_PLACER_NAME) + " (tnt_minecart)";
            } else if (indirect != null) {
                actorUuid = indirect.getUUID().toString();
                actorName = indirect.getName().getString() + " (tnt_minecart)";
            } else {
                actorUuid = cart.getUUID().toString();
                actorName = "TNT Minecart (explosion)";
            }
            if (data.contains(TAG_TARGET_NAME)) {
                targetUuid = data.getString(TAG_TARGET_UUID);
                targetName = data.getString(TAG_TARGET_NAME);
            }
        } else if (direct instanceof EndCrystal crystal) {
            CompoundTag data = crystal.getPersistentData();
            String placer = data.contains(TAG_PLACER_NAME) ? data.getString(TAG_PLACER_NAME) : null;
            if (data.contains(TAG_IGNITER_NAME)) {
                actorUuid = data.getString(TAG_IGNITER_UUID);
                actorName = data.getString(TAG_IGNITER_NAME) + " (end_crystal)";
            } else if (indirect != null) {
                actorUuid = indirect.getUUID().toString();
                actorName = indirect.getName().getString() + " (end_crystal)";
            } else if (placer != null) {
                actorUuid = data.getString(TAG_PLACER_UUID);
                actorName = placer + " (end_crystal)";
            } else {
                actorUuid = crystal.getUUID().toString();
                actorName = "End Crystal (explosion)";
            }
            if (placer != null && !actorName.startsWith(placer + " ")) {
                actorName += " [поставил: " + placer + "]";
            }
        } else if (indirect != null) {
            actorUuid = indirect.getUUID().toString();
            actorName = indirect.getName().getString() + " (explosion)";
            if (indirect instanceof Mob mob && mob.getTarget() != null) {
                targetUuid = mob.getTarget().getUUID().toString();
                targetName = mob.getTarget().getName().getString();
            } else if (direct != null && direct.getPersistentData().contains(TAG_TARGET_NAME)) {
                targetUuid = direct.getPersistentData().getString(TAG_TARGET_UUID);
                targetName = direct.getPersistentData().getString(TAG_TARGET_NAME);
            }
        } else if (direct != null) {
            CompoundTag data = direct.getPersistentData();
            if (data.contains(TAG_IGNITER_NAME)) {
                actorUuid = data.getString(TAG_IGNITER_UUID);
                actorName = data.getString(TAG_IGNITER_NAME) + " (explosion)";
            } else {
                actorUuid = direct.getUUID().toString();
                actorName = direct.getName().getString() + " (explosion)";
            }
            if (data.contains(TAG_TARGET_NAME)) {
                targetUuid = data.getString(TAG_TARGET_UUID);
                targetName = data.getString(TAG_TARGET_NAME);
            }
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

            if (ProtectConfig.LOG_CONTAINER_BREAK_DROPS.get()) {
                ProtectionEvents.saveContainerSnapshot(level, pos, now, dim, wx, wy, wz, ctx);
            }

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
                    false,
                    targetUuid, targetName
            ));

            if (ProtectConfig.LOG_CONTAINER_BREAK_DROPS.get()) {
                Map<String, Integer> contents = ProtectionEvents.snapshotBlockInventory(level, pos);
                String extra = targetName != null ? "container_exploded;target=" + targetName : "container_exploded";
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
                            extra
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
        if (level.isClientSide()) return;
        Player player = event.getEntity();
        if (ProtectionEvents.isInspecting(player.getUUID())) return;

        ItemStack stack = event.getItemStack();
        BlockPos clickedPos = event.getPos();
        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();

        // Track TNT minecart and End Crystal placement
        if (ProtectConfig.LOG_EXPLOSIONS.get()) {
            if (stack.is(Items.TNT_MINECART)) {
                PENDING_TNT_MINECARTS.put(player.getUUID(),
                        new PendingPlacement(dim, clickedPos.immutable(), player.getUUID().toString(), player.getName().getString(), now));
            } else if (stack.is(Items.END_CRYSTAL)) {
                PENDING_END_CRYSTALS.put(player.getUUID(),
                        new PendingPlacement(dim, clickedPos.above().immutable(), player.getUUID().toString(), player.getName().getString(), now));
            }
        }

        if (!ProtectConfig.LOG_FLUIDS.get() || !(stack.getItem() instanceof BucketItem bucket)) return;

        BlockState clickedState = level.getBlockState(clickedPos);
        // Waterlogged blocks are logged accurately by BucketItemMixin with before/after BlockState
        if (clickedState.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)) {
            return;
        }

        BlockPos targetPos = event.getFace() != null ? clickedPos.relative(event.getFace()) : clickedPos;
        if (stack.is(Items.BUCKET)) {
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
