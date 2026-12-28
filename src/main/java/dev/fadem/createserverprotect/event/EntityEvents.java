package dev.fadem.createserverprotect.event;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.Painting;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logs non-block entities: armor stands, item frames, paintings (place/break)
 * and mob/villager kills with killer attribution and target recorded separately.
 */
public class EntityEvents {
    private record PendingEntityPlace(String dim, BlockPos pos, String uuid, String name, String itemType, long ts) {}

    private static final Map<UUID, PendingEntityPlace> PENDING_PLACES = new ConcurrentHashMap<>();

    @SubscribeEvent
    public void onRightClickPlaceEntity(PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) return;
        Player player = event.getEntity();
        if (ProtectionEvents.isInspecting(player.getUUID())) return;

        ItemStack stack = event.getItemStack();
        String itemType = null;
        if (stack.is(Items.ARMOR_STAND)) itemType = "armor_stand";
        else if (stack.is(Items.ITEM_FRAME)) itemType = "item_frame";
        else if (stack.is(Items.GLOW_ITEM_FRAME)) itemType = "glow_item_frame";
        else if (stack.is(Items.PAINTING)) itemType = "painting";

        if (itemType == null) return;
        BlockPos pos = event.getFace() != null ? event.getPos().relative(event.getFace()) : event.getPos();
        PENDING_PLACES.put(player.getUUID(), new PendingEntityPlace(
                level.dimension().location().toString(),
                pos.immutable(),
                player.getUUID().toString(),
                player.getName().getString(),
                itemType,
                System.currentTimeMillis()
        ));
    }

    @SubscribeEvent
    public void onEntityJoin(EntityJoinLevelEvent event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) return;
        Entity entity = event.getEntity();
        if (!(entity instanceof ArmorStand || entity instanceof ItemFrame || entity instanceof Painting)) {
            return;
        }
        long now = System.currentTimeMillis();
        String dim = level.dimension().location().toString();
        PENDING_PLACES.entrySet().removeIf(e -> now - e.getValue().ts() > 3000L);

        BlockPos ePos = entity.blockPosition();
        PendingEntityPlace matched = null;
        UUID matchedKey = null;
        for (Map.Entry<UUID, PendingEntityPlace> entry : PENDING_PLACES.entrySet()) {
            PendingEntityPlace p = entry.getValue();
            if (!p.dim().equals(dim)) continue;
            if (p.pos().distSqr(ePos) <= 9.0) {
                matched = p;
                matchedKey = entry.getKey();
                break;
            }
        }
        if (matched == null) return;
        PENDING_PLACES.remove(matchedKey);

        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, ePos);
        String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        queue.enqueueBlock(new BlockLogRecord(
                now, dim,
                ctx != null ? ctx.worldX() : ePos.getX(),
                ctx != null ? ctx.worldY() : ePos.getY(),
                ctx != null ? ctx.worldZ() : ePos.getZ(),
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                matched.uuid(), matched.name(),
                BlockAction.ENTITY_PLACE,
                null,
                entityId,
                false
        ));
    }

    @SubscribeEvent
    public void onAttackHangingEntity(AttackEntityEvent event) {
        Level level = event.getEntity().level();
        if (level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) return;
        Entity target = event.getTarget();
        if (!(target instanceof HangingEntity)) return;

        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        Player player = event.getEntity();
        BlockPos pos = target.blockPosition();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).toString();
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
                player.getUUID().toString(),
                player.getName().getString(),
                BlockAction.ENTITY_BREAK,
                entityId,
                null,
                false
        ));
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        Entity victim = event.getEntity();
        Level level = victim.level();
        if (level.isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        Entity killer = event.getSource().getEntity();
        String actorUuid = killer != null ? killer.getUUID().toString() : "environment";
        String actorName = killer != null ? killer.getName().getString() : event.getSource().getMsgId();

        BlockPos pos = victim.blockPosition();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType()).toString();

        if (victim instanceof ArmorStand) {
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
                    actorUuid, actorName,
                    BlockAction.ENTITY_BREAK,
                    entityId,
                    null,
                    false
            ));
            return;
        }

        if (victim instanceof Player) return;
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
                actorUuid, actorName,
                BlockAction.ENTITY_KILL,
                entityId,
                null,
                false,
                victim.getUUID().toString(),
                victim.getName().getString()
        ));
    }
}
