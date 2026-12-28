package dev.fadem.createserverprotect.integration;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.DatabaseManager;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class CreateItemTransportHook {
    private static final int MAX_OWNER_CACHE_SIZE = 4096;
    private static final CachedOwner NO_OWNER = new CachedOwner(null, null);
    private static final Map<String, CachedOwner> OWNER_CACHE = new ConcurrentHashMap<>();

    private record CachedOwner(@Nullable String uuid, @Nullable String name) {
        boolean isPresent() {
            return uuid != null && name != null && !name.isBlank();
        }
    }

    private CreateItemTransportHook() {}

    public static void recordBlockPlaced(
            String dimension,
            int worldX, int worldY, int worldZ,
            @Nullable SublevelTracker.SublevelContext ctx,
            String actorUuid,
            String actorName
    ) {
        if (OWNER_CACHE.size() > MAX_OWNER_CACHE_SIZE) OWNER_CACHE.clear();
        OWNER_CACHE.put(cacheKey(dimension, worldX, worldY, worldZ, ctx), new CachedOwner(actorUuid, actorName));
    }

    public static void clearBlockOwner(
            String dimension,
            int worldX, int worldY, int worldZ,
            @Nullable SublevelTracker.SublevelContext ctx
    ) {
        OWNER_CACHE.put(cacheKey(dimension, worldX, worldY, worldZ, ctx), NO_OWNER);
    }

    public static void moveBlockOwner(
            String dimension,
            BlockPos from,
            BlockPos to,
            @Nullable SublevelTracker.SublevelContext fromCtx,
            @Nullable SublevelTracker.SublevelContext toCtx
    ) {
        int fx = fromCtx != null ? fromCtx.worldX() : from.getX();
        int fy = fromCtx != null ? fromCtx.worldY() : from.getY();
        int fz = fromCtx != null ? fromCtx.worldZ() : from.getZ();
        int tx = toCtx != null ? toCtx.worldX() : to.getX();
        int ty = toCtx != null ? toCtx.worldY() : to.getY();
        int tz = toCtx != null ? toCtx.worldZ() : to.getZ();

        CachedOwner owner = resolveOwner(dimension, from, fromCtx);
        OWNER_CACHE.put(cacheKey(dimension, fx, fy, fz, fromCtx), NO_OWNER);
        if (owner.isPresent()) {
            if (OWNER_CACHE.size() > MAX_OWNER_CACHE_SIZE) OWNER_CACHE.clear();
            OWNER_CACHE.put(cacheKey(dimension, tx, ty, tz, toCtx), owner);
        }
    }

    public static void recordTransfer(
            AsyncLogQueue queue, Level level, BlockPos pos,
            ItemAction action, String sourceLabel, ItemStack stack, @Nullable String extraData
    ) {
        recordTransfer(queue, level, pos, pos, action, sourceLabel, stack, extraData);
    }

    public static void recordTransfer(
            AsyncLogQueue queue, Level level, BlockPos logPos, BlockPos ownerPos,
            ItemAction action, String sourceLabel, ItemStack stack, @Nullable String extraData
    ) {
        if (stack.isEmpty()) return;
        boolean isVanillaHopper = (action == ItemAction.HOPPER_EXTRACT || action == ItemAction.HOPPER_INSERT);
        if (isVanillaHopper && !ProtectConfig.LOG_HOPPERS.get()) return;
        if (!isVanillaHopper && !ProtectConfig.LOG_CREATE_LOGISTICS.get()) return;

        String dim = level.dimension().location().toString();
        SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, logPos);
        SublevelTracker.SublevelContext ownerCtx = ownerPos.equals(logPos)
                ? ctx : SublevelTracker.resolveSublevelContext(level, ownerPos);

        CachedOwner owner = resolveOwner(dim, ownerPos, ownerCtx);
        String actorUuid = owner.isPresent() ? owner.uuid() : "logistics:" + sourceLabel.toLowerCase();
        String actorName = owner.isPresent() ? owner.name() + " (" + sourceLabel + ")" : sourceLabel;
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();

        queue.enqueueAggregatedItem(new ItemLogRecord(
                System.currentTimeMillis(), dim,
                ctx != null ? ctx.worldX() : logPos.getX(),
                ctx != null ? ctx.worldY() : logPos.getY(),
                ctx != null ? ctx.worldZ() : logPos.getZ(),
                ctx != null ? ctx.sublevelId() : null,
                ctx != null ? ctx.localX() : null,
                ctx != null ? ctx.localY() : null,
                ctx != null ? ctx.localZ() : null,
                actorUuid, actorName, action, itemId, stack.getCount(), extraData
        ));
    }

    private static CachedOwner resolveOwner(String dim, BlockPos pos, @Nullable SublevelTracker.SublevelContext ctx) {
        String key = cacheKey(dim, pos.getX(), pos.getY(), pos.getZ(), ctx);
        CachedOwner cached = OWNER_CACHE.get(key);
        if (cached != null) return cached;

        CachedOwner resolved = NO_OWNER;
        DatabaseManager db = CreateServerProtect.getDatabase();
        if (db != null) {
            Optional<DatabaseManager.OwnerInfo> opt = ctx != null
                    ? db.findLastBlockPlacerInSublevel(ctx.sublevelId(), ctx.localX(), ctx.localY(), ctx.localZ())
                    : db.findLastBlockPlacer(dim, pos.getX(), pos.getY(), pos.getZ());
            if (opt.isPresent()) resolved = new CachedOwner(opt.get().uuid(), opt.get().name());
        }
        if (OWNER_CACHE.size() > MAX_OWNER_CACHE_SIZE) OWNER_CACHE.clear();
        OWNER_CACHE.put(key, resolved);
        return resolved;
    }

    private static String cacheKey(String dim, int wx, int wy, int wz, @Nullable SublevelTracker.SublevelContext ctx) {
        if (ctx != null) return "sub:" + ctx.sublevelId() + "|" + ctx.localX() + "," + ctx.localY() + "," + ctx.localZ();
        return dim + "|" + wx + "," + wy + "," + wz;
    }
}
