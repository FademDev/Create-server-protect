package dev.fadem.createserverprotect.event;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ContainerSnapshotRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.integration.CreateItemTransportHook;
import dev.fadem.createserverprotect.integration.CreateMechanismHook;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ConduitBlock;
import net.minecraft.world.level.block.DecoratedPotBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.TrialSpawnerBlock;
import net.minecraft.world.level.block.VaultBlock;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.entity.TrialSpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.IItemHandler;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class ProtectionEvents {
    private static final Set<UUID> INSPECT_MODE = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, ContainerSnapshot> OPEN_CONTAINERS = new ConcurrentHashMap<>();
    private static final java.util.Queue<PendingInteract> PENDING_INTERACTS = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final Map<String, Long> RECENT_PLACES = new ConcurrentHashMap<>();

    private record PendingInteract(
            String dimension,
            BlockPos pos,
            BlockState beforeState,
            String actorUuid,
            String actorName,
            @org.jetbrains.annotations.Nullable SublevelTracker.SublevelContext sublevelCtx,
            long timestamp,
            int ticksLeft,
            @org.jetbrains.annotations.Nullable String handItemId,
            int handItemCount,
            boolean isSpawnEgg,
            @org.jetbrains.annotations.Nullable String beforePotItemId,
            int beforePotItemCount,
            @org.jetbrains.annotations.Nullable String beforeJukeboxRecordId,
            @org.jetbrains.annotations.Nullable Map<String, Integer> beforeCampfireCounts,
            @org.jetbrains.annotations.Nullable String beforeTrialSpawnerEntity
    ) {
        PendingInteract withTicksLeft(int nextTicksLeft) {
            return new PendingInteract(
                    dimension, pos, beforeState, actorUuid, actorName, sublevelCtx, timestamp, nextTicksLeft,
                    handItemId, handItemCount, isSpawnEgg, beforePotItemId, beforePotItemCount,
                    beforeJukeboxRecordId, beforeCampfireCounts, beforeTrialSpawnerEntity
            );
        }
    }

    private static String posKey(String dim, BlockPos pos) {
        return dim + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    public static void markRecentlyPlaced(String dim, BlockPos pos, long timestamp) {
        RECENT_PLACES.put(posKey(dim, pos), timestamp);
    }

    private static boolean isRecentlyPlaced(String dim, BlockPos pos, long interactTs) {
        Long placedTs = RECENT_PLACES.get(posKey(dim, pos));
        if (placedTs == null) return false;
        long diff = placedTs - interactTs;
        return diff >= -100L && diff <= 500L;
    }

    private static void pruneRecentPlaces(long now) {
        if (RECENT_PLACES.size() > 64) {
            RECENT_PLACES.entrySet().removeIf(e -> now - e.getValue() > 1000L);
        }
    }

    private static @org.jetbrains.annotations.Nullable String readTrialSpawnerEntityId(Level level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof TrialSpawnerBlockEntity)) return null;
        try {
            CompoundTag nbt = be.saveWithoutMetadata(level.registryAccess());
            if (nbt.contains("spawn_data", 10)) {
                CompoundTag spawnData = nbt.getCompound("spawn_data");
                if (spawnData.contains("entity", 10)) {
                    CompoundTag entity = spawnData.getCompound("entity");
                    if (entity.contains("id", 8)) {
                        return entity.getString("id");
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static Map<String, Integer> snapshotCampfire(CampfireBlockEntity campfire) {
        Map<String, Integer> map = new HashMap<>();
        for (ItemStack s : campfire.getItems()) {
            addStack(map, s);
        }
        return map;
    }

    private static boolean onlyWaterloggedChanged(BlockState before, BlockState after) {
        if (!before.hasProperty(BlockStateProperties.WATERLOGGED) || !after.hasProperty(BlockStateProperties.WATERLOGGED)) {
            return false;
        }
        if (before.getValue(BlockStateProperties.WATERLOGGED).equals(after.getValue(BlockStateProperties.WATERLOGGED))) {
            return false;
        }
        for (Property<?> prop : before.getProperties()) {
            if (prop == BlockStateProperties.WATERLOGGED) continue;
            if (!after.hasProperty(prop)) return false;
            if (!before.getValue(prop).equals(after.getValue(prop))) {
                return false;
            }
        }
        return true;
    }
    private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    private record ContainerSnapshot(
            String dimension,
            BlockPos pos,
            @org.jetbrains.annotations.Nullable SublevelTracker.SublevelContext sublevelCtx,
            Map<String, Integer> counts
    ) {}

    public static boolean toggleInspectMode(UUID playerId) {
        if (INSPECT_MODE.remove(playerId)) {
            return false;
        }
        INSPECT_MODE.add(playerId);
        return true;
    }

    public static boolean isInspecting(UUID playerId) {
        return INSPECT_MODE.contains(playerId);
    }

    @SubscribeEvent
    public void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        INSPECT_MODE.remove(id);
        OPEN_CONTAINERS.remove(id);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (!INSPECT_MODE.contains(player.getUUID())) return;

        event.setCanceled(true);
        sendInspectReport(player, level, event.getPos(), 1);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onBlockBreakInspect(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof Level level) || level.isClientSide()) return;
        if (event.getPlayer() instanceof ServerPlayer serverPlayer && INSPECT_MODE.contains(serverPlayer.getUUID())) {
            event.setCanceled(true);
            sendInspectReport(serverPlayer, level, event.getPos(), 1);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof Level level) || level.isClientSide()) return;
        Player player = event.getPlayer();
        BlockPos pos = event.getPos();

        if (player instanceof ServerPlayer serverPlayer && INSPECT_MODE.contains(serverPlayer.getUUID())) {
            return;
        }
        if (!ProtectConfig.LOG_BLOCKS.get() && !ProtectConfig.LOG_CONTAINER_BREAK_DROPS.get()) return;
        var queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();
        String actorUuid = player.getUUID().toString();
        String actorName = player.getName().getString();
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();

        if (ProtectConfig.LOG_BLOCKS.get()) {
            CreateItemTransportHook.clearBlockOwner(dim, wx, wy, wz, ctx);
            BlockState oldState = event.getState();
            queue.enqueueBlock(new BlockLogRecord(
                    now, dim, wx, wy, wz,
                    ctx != null ? ctx.sublevelId() : null,
                    ctx != null ? ctx.localX() : null,
                    ctx != null ? ctx.localY() : null,
                    ctx != null ? ctx.localZ() : null,
                    actorUuid, actorName,
                    BlockAction.BREAK,
                    BlockStateCodec.serialize(oldState),
                    null,
                    false
            ));
        }

        // Snapshot container contents BEFORE block removal (supports both vanilla Container and NeoForge IItemHandler like Create Vaults)
        if (ProtectConfig.LOG_CONTAINER_BREAK_DROPS.get()) {
            saveContainerSnapshot(level, pos, now, dim, wx, wy, wz, ctx);
            Map<String, Integer> counts = snapshotBlockInventory(level, pos);
            for (Map.Entry<String, Integer> entry : counts.entrySet()) {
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
                        "container_broken"
                ));
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof Level level) || level.isClientSide()) return;
        if (!ProtectConfig.LOG_BLOCKS.get()) return;
        var queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        BlockPos pos = event.getPos();
        if (CreateMechanismHook.shouldSuppressPlaceForWrench(level, pos, event.getBlockSnapshot().getState(), event.getPlacedBlock())) {
            return;
        }
        Entity entity = event.getEntity();
        String actorUuid = entity != null ? entity.getUUID().toString() : "environment";
        String actorName = entity != null ? entity.getName().getString() : "Environment";

        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        String dim = level.dimension().location().toString();
        long now = System.currentTimeMillis();
        markRecentlyPlaced(dim, pos, now);
        int wx = ctx != null ? ctx.worldX() : pos.getX();
        int wy = ctx != null ? ctx.worldY() : pos.getY();
        int wz = ctx != null ? ctx.worldZ() : pos.getZ();
        CreateItemTransportHook.recordBlockPlaced(dim, wx, wy, wz, ctx, actorUuid, actorName);
        queue.enqueueBlock(new BlockLogRecord(
                now,
                dim, wx, wy, wz,
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                actorUuid,
                actorName,
                BlockAction.PLACE,
                BlockStateCodec.serialize(event.getBlockSnapshot().getState()),
                BlockStateCodec.serialize(event.getPlacedBlock()),
                false
        ));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onRightClickBlockInspect(PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (INSPECT_MODE.contains(player.getUUID())) {
            event.setCanceled(true);
            if (event.getHand() == InteractionHand.MAIN_HAND) {
                sendInspectReport(player, level, event.getPos(), 1);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getLevel();
        if (level.isClientSide() || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (INSPECT_MODE.contains(player.getUUID())) return;
        if (event.getHand() != InteractionHand.MAIN_HAND) return;

        // Avoid recording stale container snapshots when shift-right-clicking to place a block on a container
        if (player.isSecondaryUseActive() && (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty())) {
            return;
        }

        BlockPos pos = event.getPos();
        if (ProtectConfig.LOG_BLOCKS.get() && !event.isCanceled() && event.getUseBlock() != TriState.FALSE) {
            BlockState beforeState = level.getBlockState(pos);
            ItemStack mainHand = player.getMainHandItem();
            boolean isBucket = mainHand.getItem() instanceof BucketItem;
            if (!beforeState.isAir()
                    && !isBucket
                    && !(beforeState.getBlock() instanceof ButtonBlock)
                    && !(beforeState.getBlock() instanceof ConduitBlock)) {
                SublevelTracker.SublevelContext ictx = SublevelTracker.resolveSublevelContext(level, pos);
                String handItemId = mainHand.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(mainHand.getItem()).toString();
                int handItemCount = mainHand.isEmpty() ? 0 : mainHand.getCount();
                boolean isSpawnEgg = mainHand.getItem() instanceof SpawnEggItem;

                String beforePotItemId = null;
                int beforePotItemCount = 0;
                String beforeJukeboxRecordId = null;
                Map<String, Integer> beforeCampfireCounts = null;
                String beforeTrialSpawnerEntity = null;

                BlockEntity be = level.getBlockEntity(pos);
                if (be instanceof DecoratedPotBlockEntity pot) {
                    ItemStack potItem = pot.getTheItem();
                    if (!potItem.isEmpty()) {
                        beforePotItemId = BuiltInRegistries.ITEM.getKey(potItem.getItem()).toString();
                        beforePotItemCount = potItem.getCount();
                    }
                } else if (be instanceof JukeboxBlockEntity jukebox) {
                    ItemStack rec = jukebox.getTheItem();
                    if (!rec.isEmpty()) {
                        beforeJukeboxRecordId = BuiltInRegistries.ITEM.getKey(rec.getItem()).toString();
                    }
                } else if (be instanceof CampfireBlockEntity campfire) {
                    beforeCampfireCounts = snapshotCampfire(campfire);
                } else if (be instanceof TrialSpawnerBlockEntity) {
                    beforeTrialSpawnerEntity = readTrialSpawnerEntityId(level, pos);
                }

                PENDING_INTERACTS.add(new PendingInteract(
                        level.dimension().location().toString(),
                        pos.immutable(),
                        beforeState,
                        player.getUUID().toString(),
                        player.getName().getString(),
                        ictx,
                        System.currentTimeMillis(),
                        2,
                        handItemId,
                        handItemCount,
                        isSpawnEgg,
                        beforePotItemId,
                        beforePotItemCount,
                        beforeJukeboxRecordId,
                        beforeCampfireCounts,
                        beforeTrialSpawnerEntity
                ));
            }
        }
        if (ProtectConfig.LOG_CONTAINERS.get()) {
            Map<String, Integer> snapshot = snapshotBlockInventory(level, pos);
            if (!snapshot.isEmpty() || level.getBlockEntity(pos) instanceof Container
                    || level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null) != null) {
                SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
                OPEN_CONTAINERS.put(player.getUUID(), new ContainerSnapshot(
                        level.dimension().location().toString(),
                        pos.immutable(),
                        ctx,
                        snapshot
                ));
            }
        }
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        if (PENDING_INTERACTS.isEmpty()) return;
        pruneRecentPlaces(System.currentTimeMillis());
        var queue = CreateServerProtect.getQueue();
        if (queue == null) {
            PENDING_INTERACTS.clear();
            return;
        }
        List<PendingInteract> retry = new ArrayList<>();
        PendingInteract p;
        while ((p = PENDING_INTERACTS.poll()) != null) {
            net.minecraft.resources.ResourceLocation dimLoc = net.minecraft.resources.ResourceLocation.tryParse(p.dimension());
            if (dimLoc == null) continue;
            net.minecraft.resources.ResourceKey<Level> key = net.minecraft.resources.ResourceKey.create(
                    net.minecraft.core.registries.Registries.DIMENSION, dimLoc);
            Level lvl = event.getServer().getLevel(key);
            if (lvl == null) continue;

            SublevelTracker.SublevelContext ctx = p.sublevelCtx();
            int wx = ctx != null ? ctx.worldX() : p.pos().getX();
            int wy = ctx != null ? ctx.worldY() : p.pos().getY();
            int wz = ctx != null ? ctx.worldZ() : p.pos().getZ();
            String subId = ctx != null ? ctx.sublevelId() : null;
            Integer lx = ctx != null ? ctx.localX() : null;
            Integer ly = ctx != null ? ctx.localY() : null;
            Integer lz = ctx != null ? ctx.localZ() : null;

            BlockState after = lvl.getBlockState(p.pos());
            BlockEntity afterBe = lvl.getBlockEntity(p.pos());

            // 1. Decorated pot (BlockState does not change when inserting/taking items)
            if (p.beforeState().getBlock() instanceof DecoratedPotBlock && afterBe instanceof DecoratedPotBlockEntity pot) {
                ItemStack afterItem = pot.getTheItem();
                String afterId = afterItem.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(afterItem.getItem()).toString();
                int afterCount = afterItem.isEmpty() ? 0 : afterItem.getCount();
                if (afterCount != p.beforePotItemCount() || !java.util.Objects.equals(afterId, p.beforePotItemId())) {
                    if (afterCount > p.beforePotItemCount() && afterId != null) {
                        queue.enqueueItem(new ItemLogRecord(
                                p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                                p.actorUuid(), p.actorName(), ItemAction.PUT, afterId,
                                afterCount - p.beforePotItemCount(), "decorated_pot"
                        ));
                    } else if (p.beforePotItemCount() > afterCount && p.beforePotItemId() != null) {
                        queue.enqueueItem(new ItemLogRecord(
                                p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                                p.actorUuid(), p.actorName(), ItemAction.TAKE, p.beforePotItemId(),
                                p.beforePotItemCount() - afterCount, "decorated_pot"
                        ));
                    }
                    continue;
                }
            }

            // 2. Campfire cooking items (BlockState does not change when placing food)
            if (p.beforeCampfireCounts() != null && afterBe instanceof CampfireBlockEntity campfire) {
                Map<String, Integer> afterCounts = snapshotCampfire(campfire);
                boolean changed = false;
                for (Map.Entry<String, Integer> entry : afterCounts.entrySet()) {
                    int diff = entry.getValue() - p.beforeCampfireCounts().getOrDefault(entry.getKey(), 0);
                    if (diff > 0) {
                        changed = true;
                        queue.enqueueItem(new ItemLogRecord(
                                p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                                p.actorUuid(), p.actorName(), ItemAction.PUT, entry.getKey(), diff, "campfire"
                        ));
                    }
                }
                if (changed) continue;
            }

            // 3. Trial spawner spawn egg insertion (BlockState does not change)
            if (p.beforeState().getBlock() instanceof TrialSpawnerBlock && afterBe instanceof TrialSpawnerBlockEntity) {
                String afterEntity = readTrialSpawnerEntityId(lvl, p.pos());
                if (afterEntity != null && !afterEntity.equals(p.beforeTrialSpawnerEntity())) {
                    String itemId = p.handItemId() != null ? p.handItemId() : afterEntity;
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.PUT, itemId, 1,
                            "trial_spawner:" + afterEntity
                    ));
                    continue;
                }
            }

            // 4. Cake last bite (becomes air)
            if (p.beforeState().getBlock() instanceof CakeBlock && after.isAir()) {
                queue.enqueueItem(new ItemLogRecord(
                        p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                        p.actorUuid(), p.actorName(), ItemAction.TAKE, "minecraft:cake", 1, "cake_eat"
                ));
                queue.enqueueBlock(new BlockLogRecord(
                        p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                        p.actorUuid(), p.actorName(), BlockAction.INTERACT,
                        BlockStateCodec.serialize(p.beforeState()), BlockStateCodec.serialize(after), false,
                        null, "cake_eat"
                ));
                continue;
            }

            if (after.isAir()) continue;

            // Suppress false INTERACT if a block was placed at this exact position right after RightClickBlock
            if (isRecentlyPlaced(p.dimension(), p.pos(), p.timestamp())) continue;

            if (after.equals(p.beforeState())) {
                if (p.ticksLeft() > 1) {
                    retry.add(p.withTicksLeft(p.ticksLeft() - 1));
                }
                continue;
            }

            // 5. Flower pot plant / take
            if (p.beforeState().getBlock() instanceof FlowerPotBlock beforePot
                    && after.getBlock() instanceof FlowerPotBlock afterPot) {
                boolean wasEmpty = beforePot == Blocks.FLOWER_POT;
                boolean isEmpty = afterPot == Blocks.FLOWER_POT;
                if (wasEmpty && !isEmpty) {
                    String plantId = BuiltInRegistries.BLOCK.getKey(afterPot.getPotted()).toString();
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.PUT, plantId, 1, "flower_pot"
                    ));
                    queue.enqueueBlock(new BlockLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), BlockAction.INTERACT,
                            BlockStateCodec.serialize(p.beforeState()), BlockStateCodec.serialize(after), false,
                            null, "flower_pot_put"
                    ));
                } else if (!wasEmpty && isEmpty) {
                    String plantId = BuiltInRegistries.BLOCK.getKey(beforePot.getPotted()).toString();
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.TAKE, plantId, 1, "flower_pot"
                    ));
                    queue.enqueueBlock(new BlockLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), BlockAction.INTERACT,
                            BlockStateCodec.serialize(p.beforeState()), BlockStateCodec.serialize(after), false,
                            null, "flower_pot_take"
                    ));
                }
                continue;
            }

            // Ignore block replacement (not an interaction with the same block)
            if (p.beforeState().getBlock() != after.getBlock()) continue;

            // 6. Waterlogged state toggle (flooding / draining)
            if (onlyWaterloggedChanged(p.beforeState(), after)) {
                boolean flooded = Boolean.TRUE.equals(after.getValue(BlockStateProperties.WATERLOGGED));
                queue.enqueueBlock(new BlockLogRecord(
                        p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                        p.actorUuid(), p.actorName(),
                        flooded ? BlockAction.FLUID_PLACE : BlockAction.FLUID_PICKUP,
                        BlockStateCodec.serialize(p.beforeState()), BlockStateCodec.serialize(after), false
                ));
                continue;
            }

            // 7. Lectern book placement / removal
            if (p.beforeState().getBlock() instanceof LecternBlock) {
                boolean hadBook = Boolean.TRUE.equals(p.beforeState().getValue(LecternBlock.HAS_BOOK));
                boolean hasBook = Boolean.TRUE.equals(after.getValue(LecternBlock.HAS_BOOK));
                if (!hadBook && hasBook) {
                    String bookId = p.handItemId() != null ? p.handItemId() : "minecraft:book";
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.PUT, bookId, 1, "lectern"
                    ));
                    continue;
                } else if (hadBook && !hasBook) {
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.TAKE, "minecraft:book", 1, "lectern"
                    ));
                    continue;
                }
            }

            // 8. Jukebox disc insert / eject (ignore empty jukebox clicks)
            if (p.beforeState().getBlock() instanceof JukeboxBlock) {
                boolean hadRec = Boolean.TRUE.equals(p.beforeState().getValue(JukeboxBlock.HAS_RECORD));
                boolean hasRec = Boolean.TRUE.equals(after.getValue(JukeboxBlock.HAS_RECORD));
                if (!hadRec && hasRec) {
                    String recId = p.handItemId() != null ? p.handItemId() : "minecraft:music_disc";
                    if (afterBe instanceof JukeboxBlockEntity jukebox && !jukebox.getTheItem().isEmpty()) {
                        recId = BuiltInRegistries.ITEM.getKey(jukebox.getTheItem().getItem()).toString();
                    }
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.PUT, recId, 1, "jukebox"
                    ));
                } else if (hadRec && !hasRec) {
                    String recId = p.beforeJukeboxRecordId() != null ? p.beforeJukeboxRecordId() : "minecraft:music_disc";
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.TAKE, recId, 1, "jukebox"
                    ));
                }
                continue;
            }

            // 9. Cake eat bite
            if (p.beforeState().getBlock() instanceof CakeBlock) {
                int beforeBites = p.beforeState().getValue(CakeBlock.BITES);
                int afterBites = after.getValue(CakeBlock.BITES);
                if (afterBites > beforeBites) {
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.TAKE, "minecraft:cake", 1, "cake_eat"
                    ));
                    queue.enqueueBlock(new BlockLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), BlockAction.INTERACT,
                            BlockStateCodec.serialize(p.beforeState()), BlockStateCodec.serialize(after), false,
                            null, "cake_eat"
                    ));
                }
                continue;
            }

            // 10. Vault unlock with trial key
            if (p.beforeState().getBlock() instanceof VaultBlock) {
                if (p.handItemId() != null && p.handItemId().contains("trial_key")) {
                    queue.enqueueItem(new ItemLogRecord(
                            p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                            p.actorUuid(), p.actorName(), ItemAction.PUT, p.handItemId(), 1, "vault_unlock"
                    ));
                }
                queue.enqueueBlock(new BlockLogRecord(
                        p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                        p.actorUuid(), p.actorName(), BlockAction.INTERACT,
                        BlockStateCodec.serialize(p.beforeState()), BlockStateCodec.serialize(after), false,
                        null, "vault_unlock"
                ));
                continue;
            }

            queue.enqueueBlock(new BlockLogRecord(
                    p.timestamp(), p.dimension(), wx, wy, wz, subId, lx, ly, lz,
                    p.actorUuid(), p.actorName(),
                    BlockAction.INTERACT,
                    BlockStateCodec.serialize(p.beforeState()),
                    BlockStateCodec.serialize(after),
                    false
            ));
        }
        if (!retry.isEmpty()) {
            PENDING_INTERACTS.addAll(retry);
        }
    }

    @SubscribeEvent
    public void onContainerClose(PlayerContainerEvent.Close event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (!ProtectConfig.LOG_CONTAINERS.get()) return;

        ContainerSnapshot before = OPEN_CONTAINERS.remove(player.getUUID());
        if (before == null) return;

        Level level = player.level();
        if (!before.dimension().equals(level.dimension().location().toString())) return;
        var queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        Map<String, Integer> after = snapshotBlockInventory(level, before.pos());
        SublevelTracker.SublevelContext ctx = before.sublevelCtx() != null
                ? before.sublevelCtx()
                : SublevelTracker.resolveSublevelContext(level, before.pos());
        long now = System.currentTimeMillis();

        Set<String> allKeys = new HashSet<>(before.counts().keySet());
        allKeys.addAll(after.keySet());

        int wx = ctx != null ? ctx.worldX() : before.pos().getX();
        int wy = ctx != null ? ctx.worldY() : before.pos().getY();
        int wz = ctx != null ? ctx.worldZ() : before.pos().getZ();

        for (String itemId : allKeys) {
            int oldCount = before.counts().getOrDefault(itemId, 0);
            int newCount = after.getOrDefault(itemId, 0);
            int diff = newCount - oldCount;
            if (diff == 0) continue;

            ItemAction action = diff > 0 ? ItemAction.PUT : ItemAction.TAKE;
            String blockPath = BuiltInRegistries.BLOCK.getKey(level.getBlockState(before.pos()).getBlock()).getPath();
            String extra = (diff > 0 && (blockPath.contains("vault") || blockPath.contains("packager")))
                    ? "stock_restock" : null;
            queue.enqueueItem(new ItemLogRecord(
                    now, before.dimension(),
                    wx, wy, wz,
                    ctx != null ? ctx.sublevelId() : null,
                    ctx != null ? ctx.localX() : null,
                    ctx != null ? ctx.localY() : null,
                    ctx != null ? ctx.localZ() : null,
                    player.getUUID().toString(),
                    player.getName().getString(),
                    action,
                    itemId,
                    Math.abs(diff),
                    extra
            ));
        }
    }

    public static void sendInspectReport(ServerPlayer player, Level level, BlockPos pos, int page) {
        var db = CreateServerProtect.getDatabase();
        if (db == null) {
            player.sendSystemMessage(Component.literal("§c[Protect] База данных ещё не инициализирована."));
            return;
        }
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
        int queryX = ctx != null ? ctx.worldX() : pos.getX();
        int queryY = ctx != null ? ctx.worldY() : pos.getY();
        int queryZ = ctx != null ? ctx.worldZ() : pos.getZ();

        String dim = level.dimension().location().toString();
        int limit = ProtectConfig.DEFAULT_LOOKUP_LIMIT.get();
        int offset = Math.max(0, page - 1) * limit;

        CompletableFuture.runAsync(() -> {
            var queue = CreateServerProtect.getQueue();
            if (queue != null) {
                queue.flush(false);
            }
            List<BlockLogRecord> blocks;
            List<ItemLogRecord> items;
            if (ctx != null) {
                blocks = db.queryBlocksInSublevel(
                        ctx.sublevelId(), ctx.localX(), ctx.localY(), ctx.localZ(), limit, offset);
                items = db.queryItemsInSublevel(
                        ctx.sublevelId(), ctx.localX(), ctx.localY(), ctx.localZ(), limit, offset);
            } else {
                blocks = db.queryBlocksAt(dim, queryX, queryY, queryZ, limit, offset);
                items = db.queryItemsAt(dim, queryX, queryY, queryZ, limit, offset);
            }

            player.getServer().execute(() -> {
                String header = "§6[Protect] §eИстория блока §f" + queryX + " " + queryY + " " + queryZ + " §7(стр. " + page + ")";
                if (ctx != null) {
                    header += " §b[sub:" + ctx.sublevelId() + " local:" + ctx.localX() + "," + ctx.localY() + "," + ctx.localZ() + "]";
                }
                player.sendSystemMessage(Component.literal(header));

                if (blocks.isEmpty() && items.isEmpty()) {
                    player.sendSystemMessage(Component.literal("§7Записей не найдено."));
                    return;
                }
                record TimelineEntry(long ts, long id, MutableComponent line) {}
                List<TimelineEntry> timeline = new ArrayList<>(blocks.size() + items.size());
                for (BlockLogRecord r : blocks) {
                    timeline.add(new TimelineEntry(r.timestamp(), r.id(), formatBlockRecord(r)));
                }
                for (ItemLogRecord r : items) {
                    timeline.add(new TimelineEntry(r.timestamp(), r.id(), formatItemRecord(r)));
                }
                timeline.sort(Comparator.comparingLong(TimelineEntry::ts).reversed()
                        .thenComparing(Comparator.comparingLong(TimelineEntry::id).reversed()));
                for (TimelineEntry entry : timeline) {
                    player.sendSystemMessage(entry.line());
                }
                if (blocks.size() == limit || items.size() == limit) {
                    MutableComponent nav = Component.literal("§e[След. стр. ▶]")
                            .withStyle(style -> style
                                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                                            "/protect inspectpos " + queryX + " " + queryY + " " + queryZ + " " + (page + 1)))
                                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                            Component.literal("Открыть страницу " + (page + 1)))));
                    player.sendSystemMessage(nav);
                }
            });
        });
    }

    public static MutableComponent formatBlockRecord(BlockLogRecord r) {
        String stateName;
        if (r.action() == BlockAction.SIGN_EDIT) {
            stateName = "[" + (r.oldBlockState() != null ? r.oldBlockState() : "sign") + "] \"" + (r.newBlockState() != null ? r.newBlockState() : "") + "\"";
        } else if (r.action() == BlockAction.BREAK
                || r.action() == BlockAction.EXPLODE
                || r.action() == BlockAction.FIRE_BURN
                || r.action() == BlockAction.WRENCH_REMOVE
                || r.action() == BlockAction.CONTRAPTION_BREAK
                || r.action() == BlockAction.FLUID_PICKUP
                || r.action() == BlockAction.ENTITY_BREAK
                || r.action() == BlockAction.ENTITY_KILL) {
            stateName = BlockStateCodec.shortName(r.oldBlockState());
        } else {
            stateName = BlockStateCodec.shortName(r.newBlockState() != null ? r.newBlockState() : r.oldBlockState());
        }
        String sub = r.sublevelId() != null ? " §b[sub:" + r.sublevelId() + "]" : "";
        String target = (r.targetName() != null && !r.targetName().isBlank())
                ? " §c[цель: " + r.targetName() + "]" : "";
        String rb = r.rolledBack() ? " §8(откачено)" : "";

        MutableComponent line = Component.literal(
                "§7" + TIME_FMT.format(new Date(r.timestamp())) + " §f" + r.actorName()
                        + " §e" + r.action() + " §f" + stateName
                        + " §8(" + r.worldX() + "," + r.worldY() + "," + r.worldZ() + ")" + sub + target + rb
        );
        if (r.sublevelId() != null) {
            line.withStyle(style -> style
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/protect sublevel " + r.sublevelId()))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            Component.literal("Нажмите, чтобы узнать текущие координаты саблевела " + r.sublevelId()))));
        }
        return line;
    }

    public static MutableComponent formatItemRecord(ItemLogRecord r) {
        String sub = r.sublevelId() != null ? " §b[sub:" + r.sublevelId() + "]" : "";
        boolean isFluid = r.action() == ItemAction.FLUID_FILL || r.action() == ItemAction.FLUID_DRAIN
                || "fluid_mb".equals(r.extraData());
        String amountStr = isFluid ? "§e" + r.count() + " mB" : "§ex" + r.count();
        String extra = r.extraData() != null && !r.extraData().isBlank() && !"fluid_mb".equals(r.extraData())
                ? " §8[" + r.extraData() + "]" : "";
        MutableComponent line = Component.literal(
                "§7" + TIME_FMT.format(new Date(r.timestamp())) + " §f" + r.actorName()
                        + " §a" + r.action() + " §f" + r.itemId() + " " + amountStr
                        + " §8(" + r.worldX() + "," + r.worldY() + "," + r.worldZ() + ")" + sub + extra
        );
        if (r.sublevelId() != null) {
            line.withStyle(style -> style
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/protect sublevel " + r.sublevelId()))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            Component.literal("Нажмите, чтобы узнать текущие координаты саблевела " + r.sublevelId()))));
        }
        return line;
    }

    public static void saveContainerSnapshot(
            Level level,
            BlockPos pos,
            long timestamp,
            String dimension,
            int worldX,
            int worldY,
            int worldZ,
            @org.jetbrains.annotations.Nullable SublevelTracker.SublevelContext ctx
    ) {
        var queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return;
        boolean alwaysSaveNbt = be instanceof SignBlockEntity
                || be instanceof BannerBlockEntity
                || be instanceof CampfireBlockEntity
                || be instanceof TrialSpawnerBlockEntity
                || be instanceof SpawnerBlockEntity
                || be instanceof BrushableBlockEntity
                || be instanceof DecoratedPotBlockEntity
                || be instanceof LecternBlockEntity
                || be instanceof JukeboxBlockEntity
                || be instanceof SkullBlockEntity
                || be instanceof BeaconBlockEntity
                || be instanceof BeehiveBlockEntity
                || be instanceof EnchantingTableBlockEntity;
        boolean isContainer = (be instanceof Container)
                || level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null) != null;
        if (!isContainer && !alwaysSaveNbt) return;

        if (!alwaysSaveNbt) {
            Map<String, Integer> counts = snapshotBlockInventory(level, pos);
            if (counts.isEmpty()) return;
        }

        try {
            CompoundTag nbt = be.saveWithoutMetadata(level.registryAccess());
            if (nbt != null && !nbt.isEmpty()) {
                queue.enqueueContainerSnapshot(new ContainerSnapshotRecord(
                        timestamp,
                        dimension,
                        worldX, worldY, worldZ,
                        ctx != null ? ctx.sublevelId() : null,
                        ctx != null ? ctx.localX() : null,
                        ctx != null ? ctx.localY() : null,
                        ctx != null ? ctx.localZ() : null,
                        nbt.toString(),
                        false
                ));
            }
        } catch (Throwable ignored) {
            // Fall back to DROP_ON_BREAK item records if BlockEntity NBT serialization fails
        }
    }

    public static Map<String, Integer> snapshotBlockInventory(Level level, BlockPos pos) {
        Map<String, Integer> map = new HashMap<>();
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock chestBlock) {
            Container combined = ChestBlock.getContainer(chestBlock, state, level, pos, true);
            if (combined != null) {
                for (int i = 0; i < combined.getContainerSize(); i++) {
                    addStack(map, combined.getItem(i));
                }
                return map;
            }
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container container) {
            for (int i = 0; i < container.getContainerSize(); i++) {
                ItemStack stack = container.getItem(i);
                addStack(map, stack);
            }
            return map;
        }
        IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
        if (handler != null) {
            for (int i = 0; i < handler.getSlots(); i++) {
                ItemStack stack = handler.getStackInSlot(i);
                addStack(map, stack);
            }
        }
        return map;
    }

    private static void addStack(Map<String, Integer> map, ItemStack stack) {
        if (!stack.isEmpty()) {
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            map.merge(id, stack.getCount(), Integer::sum);
        }
    }
}
