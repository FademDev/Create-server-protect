package dev.fadem.createserverprotect.integration;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3dc;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Reflection bridge and ThreadLocal context shared by soft {@code @Pseudo} mixins
 * for Create 6.0.x and Sable 2.0.x. Keeps mixins compile-independent from optional jars.
 */
public final class MixinBridge {
    private static final ThreadLocal<ServerPlayer> STOCK_REQUESTER = new ThreadLocal<>();
    private static final ThreadLocal<ServerPlayer> BEACON_EDITOR = new ThreadLocal<>();
    private static final ThreadLocal<Player> LECTERN_TAKER = new ThreadLocal<>();

    // Cached Create reflection handles
    private static volatile Field ctxWorldField;
    private static volatile Field ctxBlockEntityDataField;
    private static volatile Method orderStacksMethod;
    private static volatile Field bigStackItemField;
    private static volatile Field bigStackCountField;
    private static volatile Method chuteGetItemMethod;

    // Cached Sable reflection handles
    private static volatile Method subLevelGetUniqueIdMethod;
    private static volatile Method subLevelGetLevelMethod;
    private static volatile Method subLevelLogicalPoseMethod;
    private static volatile Method posePositionMethod;

    private MixinBridge() {}

    public record BucketPickupSnapshot(BlockPos pos, BlockState state) {}

    public record PistonMoveSnapshot(BlockPos from, BlockPos to, BlockState state) {}

    // -------------------------------------------------------------------------
    // Stock Ticker requester context
    // -------------------------------------------------------------------------

    public static void setStockRequester(@Nullable ServerPlayer player) {
        if (player == null) {
            STOCK_REQUESTER.remove();
        } else {
            STOCK_REQUESTER.set(player);
        }
    }

    public static @Nullable ServerPlayer getStockRequester() {
        return STOCK_REQUESTER.get();
    }

    public static void clearStockRequester() {
        STOCK_REQUESTER.remove();
    }

    public static void setBeaconEditor(@Nullable ServerPlayer player) {
        if (player == null) {
            BEACON_EDITOR.remove();
        } else {
            BEACON_EDITOR.set(player);
        }
    }

    public static @Nullable ServerPlayer getBeaconEditor() {
        return BEACON_EDITOR.get();
    }

    public static void clearBeaconEditor() {
        BEACON_EDITOR.remove();
    }

    public static void setLecternTaker(@Nullable Player player) {
        if (player == null) {
            LECTERN_TAKER.remove();
        } else {
            LECTERN_TAKER.set(player);
        }
    }

    public static @Nullable Player getLecternTaker() {
        return LECTERN_TAKER.get();
    }

    public static void clearLecternTaker() {
        LECTERN_TAKER.remove();
    }

    /**
     * Extracts individual {@link ItemStack}s (preserving requested counts) from a
     * Create {@code PackageOrderWithCrafts} instance.
     */
    public static List<ItemStack> extractOrderStacks(@Nullable Object packageOrderWithCrafts) {
        if (packageOrderWithCrafts == null) return Collections.emptyList();
        try {
            Method stacksMethod = orderStacksMethod;
            if (stacksMethod == null) {
                stacksMethod = packageOrderWithCrafts.getClass().getMethod("stacks");
                orderStacksMethod = stacksMethod;
            }
            Object rawList = stacksMethod.invoke(packageOrderWithCrafts);
            if (!(rawList instanceof List<?> list) || list.isEmpty()) {
                return Collections.emptyList();
            }
            List<ItemStack> result = new ArrayList<>(list.size());
            for (Object entry : list) {
                if (entry == null) continue;
                Field stackField = bigStackItemField;
                Field countField = bigStackCountField;
                if (stackField == null || countField == null) {
                    Class<?> cls = entry.getClass();
                    stackField = cls.getField("stack");
                    countField = cls.getField("count");
                    bigStackItemField = stackField;
                    bigStackCountField = countField;
                }
                Object rawStack = stackField.get(entry);
                int count = countField.getInt(entry);
                if (rawStack instanceof ItemStack base && !base.isEmpty() && count > 0) {
                    ItemStack copy = base.copy();
                    copy.setCount(count);
                    result.add(copy);
                }
            }
            return result;
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }

    // -------------------------------------------------------------------------
    // Create Funnel & Chute helpers
    // -------------------------------------------------------------------------

    public static boolean isFunnelExtracting(BlockState state) {
        for (Property<?> prop : state.getProperties()) {
            if ("extracting".equals(prop.getName())) {
                Object val = state.getValue(prop);
                return Boolean.TRUE.equals(val);
            }
        }
        return false;
    }

    public static ItemStack getChuteItem(Object chuteBlockEntity) {
        try {
            Method m = chuteGetItemMethod;
            if (m == null) {
                m = chuteBlockEntity.getClass().getMethod("getItem");
                chuteGetItemMethod = m;
            }
            Object res = m.invoke(chuteBlockEntity);
            return res instanceof ItemStack s ? s : ItemStack.EMPTY;
        } catch (Throwable ignored) {
            return ItemStack.EMPTY;
        }
    }

    // -------------------------------------------------------------------------
    // Create MovementContext helpers
    // -------------------------------------------------------------------------

    public static @Nullable Level getMovementWorld(@Nullable Object movementContext) {
        if (movementContext == null) return null;
        try {
            Field f = ctxWorldField;
            if (f == null) {
                f = movementContext.getClass().getField("world");
                ctxWorldField = f;
            }
            Object val = f.get(movementContext);
            return val instanceof Level lvl ? lvl : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static @Nullable CompoundTag getMovementBlockEntityData(@Nullable Object movementContext) {
        if (movementContext == null) return null;
        try {
            Field f = ctxBlockEntityDataField;
            if (f == null) {
                f = movementContext.getClass().getField("blockEntityData");
                ctxBlockEntityDataField = f;
            }
            Object val = f.get(movementContext);
            return val instanceof CompoundTag tag ? tag : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public record OwnerInfo(@Nullable String uuid, @Nullable String name) {}

    public static OwnerInfo resolveContraptionOwner(@Nullable Object movementContext, @Nullable Object fakePlayer, Level level) {
        UUID ownerUuid = null;
        CompoundTag beData = getMovementBlockEntityData(movementContext);
        if (beData != null && beData.hasUUID("Owner")) {
            ownerUuid = beData.getUUID("Owner");
        }
        if (ownerUuid != null) {
            String name = resolvePlayerName(level, ownerUuid);
            return new OwnerInfo(ownerUuid.toString(), name);
        }
        if (fakePlayer instanceof Player p) {
            return new OwnerInfo(p.getUUID().toString(), p.getName().getString());
        }
        return new OwnerInfo(null, null);
    }

    private static @Nullable String resolvePlayerName(Level level, UUID uuid) {
        Player online = level.getPlayerByUUID(uuid);
        if (online != null) {
            return online.getName().getString();
        }
        if (level instanceof ServerLevel serverLevel) {
            MinecraftServer server = serverLevel.getServer();
            if (server.getProfileCache() != null) {
                return server.getProfileCache().get(uuid).map(gp -> gp.getName()).orElse(null);
            }
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Sable ServerSubLevel / SubLevel lifecycle helpers
    // -------------------------------------------------------------------------

    public static void handleServerSublevelTick(Object serverSubLevel) {
        if (!ProtectConfig.LOG_SUBLEVELS.get()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        try {
            SubLevelSnapshot snap = readSublevelSnapshot(serverSubLevel);
            if (snap == null || snap.level.isClientSide()) return;

            String dim = snap.level.dimension().location().toString();
            boolean known = SublevelTracker.getCached(snap.subId).isPresent();
            if (!known && CreateServerProtect.getDatabase() != null) {
                known = CreateServerProtect.getDatabase().findSublevel(snap.subId).isPresent();
            }
            if (!known) {
                SublevelTracker.onSublevelAssembled(
                        queue, snap.subId, dim,
                        "sable", "SableSubLevel",
                        snap.x, snap.y, snap.z
                );
            } else {
                SublevelTracker.updateCurrentPosition(
                        queue, snap.subId, dim,
                        snap.x, snap.y, snap.z, true
                );
            }
        } catch (Throwable ignored) {}
    }

    public static void handleSublevelRemoved(Object subLevel) {
        if (!ProtectConfig.LOG_SUBLEVELS.get()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        try {
            SubLevelSnapshot snap = readSublevelSnapshot(subLevel);
            if (snap == null || snap.level.isClientSide()) return;
            String dim = snap.level.dimension().location().toString();
            SublevelTracker.onSublevelDisassembled(
                    queue, snap.subId, dim,
                    snap.x, snap.y, snap.z,
                    "sable", "SableSubLevel"
            );
        } catch (Throwable ignored) {}
    }

    private record SubLevelSnapshot(String subId, Level level, double x, double y, double z) {}

    private static @Nullable SubLevelSnapshot readSublevelSnapshot(Object subLevel) throws Exception {
        Class<?> cls = subLevel.getClass();
        Method idM = subLevelGetUniqueIdMethod;
        if (idM == null) {
            idM = cls.getMethod("getUniqueId");
            subLevelGetUniqueIdMethod = idM;
        }
        Object rawId = idM.invoke(subLevel);
        if (rawId == null) return null;

        Method lvlM = subLevelGetLevelMethod;
        if (lvlM == null) {
            lvlM = cls.getMethod("getLevel");
            subLevelGetLevelMethod = lvlM;
        }
        Object rawLevel = lvlM.invoke(subLevel);
        if (!(rawLevel instanceof Level level)) return null;

        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        Method poseM = subLevelLogicalPoseMethod;
        if (poseM == null) {
            poseM = cls.getMethod("logicalPose");
            subLevelLogicalPoseMethod = poseM;
        }
        Object pose = poseM.invoke(subLevel);
        if (pose != null) {
            Method posM = posePositionMethod;
            if (posM == null) {
                posM = pose.getClass().getMethod("position");
                posePositionMethod = posM;
            }
            Object vec = posM.invoke(pose);
            if (vec instanceof Vector3dc v) {
                x = v.x();
                y = v.y();
                z = v.z();
            }
        }
        return new SubLevelSnapshot(rawId.toString(), level, x, y, z);
    }
}
