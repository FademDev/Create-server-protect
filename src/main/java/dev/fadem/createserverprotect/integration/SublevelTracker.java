package dev.fadem.createserverprotect.integration;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.LogRecords.SublevelRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks physical sub-levels (Create: Aeronautics / Sable):
 * who assembled them, origin coords, live current world coords (cached in memory
 * and flushed periodically to SQLite), and who/when disassembled them.
 */
public final class SublevelTracker {
    private static final Logger LOGGER = LoggerFactory.getLogger(SublevelTracker.class);

    public record SublevelContext(
            String sublevelId,
            int localX,
            int localY,
            int localZ,
            int worldX,
            int worldY,
            int worldZ
    ) {}

    private static final Map<String, SublevelRecord> ACTIVE_SUBLEVELS = new ConcurrentHashMap<>();
    private static final Set<String> DIRTY_SUBLEVELS = ConcurrentHashMap.newKeySet();
    private static final Map<String, Long> LAST_DB_SYNC = new ConcurrentHashMap<>();

    // Cached reflective bindings to Sable Companion (if present at runtime)
    private static volatile boolean sableProbed = false;
    private static volatile boolean sableAvailable = false;
    private static @Nullable Object sableCompanionInstance;
    private static @Nullable Method getContainingMethod;
    private static @Nullable Method logicalPoseMethod;
    private static @Nullable Method uniqueIdMethod;
    private static @Nullable Method transformPosMethod;

    private SublevelTracker() {}

    public static void onSublevelAssembled(
            AsyncLogQueue queue,
            String sublevelId,
            String dimension,
            String creatorUuid,
            String creatorName,
            double originX,
            double originY,
            double originZ
    ) {
        if (!ProtectConfig.LOG_SUBLEVELS.get()) return;
        long now = System.currentTimeMillis();
        SublevelRecord record = new SublevelRecord(
                sublevelId,
                dimension,
                creatorUuid,
                creatorName,
                originX, originY, originZ,
                originX, originY, originZ,
                now, now, true,
                null, null, null
        );
        ACTIVE_SUBLEVELS.put(sublevelId, record);
        DIRTY_SUBLEVELS.remove(sublevelId);
        LAST_DB_SYNC.put(sublevelId, now);
        queue.enqueueSublevel(record);
    }

    public static void updateCurrentPosition(
            AsyncLogQueue queue,
            String sublevelId,
            String dimension,
            double currentX,
            double currentY,
            double currentZ,
            boolean active
    ) {
        if (!ProtectConfig.LOG_SUBLEVELS.get()) return;
        long now = System.currentTimeMillis();
        SublevelRecord existing = ACTIVE_SUBLEVELS.get(sublevelId);
        if (existing == null) {
            // Try hydrating from SQLite if server restarted while sublevel stayed loaded
            existing = CreateServerProtect.getDatabase() != null
                    ? CreateServerProtect.getDatabase().findSublevel(sublevelId).orElse(null)
                    : null;
            if (existing == null) {
                existing = new SublevelRecord(
                        sublevelId, dimension,
                        "unknown", "Unknown",
                        currentX, currentY, currentZ,
                        currentX, currentY, currentZ,
                        now, now, active,
                        null, null, null
                );
            }
        }

        double dx = currentX - existing.currentX();
        double dy = currentY - existing.currentY();
        double dz = currentZ - existing.currentZ();
        boolean movedSignificantly = (dx * dx + dy * dy + dz * dz) >= 0.25;

        SublevelRecord updated = new SublevelRecord(
                existing.sublevelId(),
                dimension,
                existing.creatorUuid(),
                existing.creatorName(),
                existing.originX(), existing.originY(), existing.originZ(),
                currentX, currentY, currentZ,
                existing.createdAt(), now, active,
                existing.disassembledByUuid(),
                existing.disassembledByName(),
                existing.disassembledAt()
        );

        if (active) {
            ACTIVE_SUBLEVELS.put(sublevelId, updated);
            if (movedSignificantly || existing.active() != active) {
                DIRTY_SUBLEVELS.add(sublevelId);
            }
            long lastSync = LAST_DB_SYNC.getOrDefault(sublevelId, 0L);
            long intervalMs = ProtectConfig.SUBLEVEL_SYNC_INTERVAL_SECONDS.get() * 1000L;
            if (now - lastSync >= intervalMs && DIRTY_SUBLEVELS.remove(sublevelId)) {
                LAST_DB_SYNC.put(sublevelId, now);
                queue.enqueueSublevel(updated);
            }
        } else {
            ACTIVE_SUBLEVELS.remove(sublevelId);
            DIRTY_SUBLEVELS.remove(sublevelId);
            LAST_DB_SYNC.remove(sublevelId);
            queue.enqueueSublevel(updated);
        }
    }

    public static void onSublevelDisassembled(
            AsyncLogQueue queue,
            String sublevelId,
            String dimension,
            double lastX,
            double lastY,
            double lastZ,
            String actorUuid,
            String actorName
    ) {
        if (!ProtectConfig.LOG_SUBLEVELS.get()) return;
        long now = System.currentTimeMillis();
        SublevelRecord existing = ACTIVE_SUBLEVELS.remove(sublevelId);
        if (existing == null && CreateServerProtect.getDatabase() != null) {
            existing = CreateServerProtect.getDatabase().findSublevel(sublevelId).orElse(null);
        }
        DIRTY_SUBLEVELS.remove(sublevelId);
        LAST_DB_SYNC.remove(sublevelId);

        SublevelRecord closed = new SublevelRecord(
                sublevelId,
                dimension,
                existing != null ? existing.creatorUuid() : "unknown",
                existing != null ? existing.creatorName() : "Unknown",
                existing != null ? existing.originX() : lastX,
                existing != null ? existing.originY() : lastY,
                existing != null ? existing.originZ() : lastZ,
                lastX, lastY, lastZ,
                existing != null ? existing.createdAt() : now,
                now,
                false,
                actorUuid,
                actorName,
                now
        );
        queue.enqueueSublevel(closed);
    }

    /**
     * Flushes dirty sub-level positions from memory into the async SQLite queue.
     * Invoked periodically by {@link AsyncLogQueue} and on server shutdown.
     */
    public static void flushDirtyPositions(AsyncLogQueue queue) {
        long now = System.currentTimeMillis();
        long intervalMs = ProtectConfig.SUBLEVEL_SYNC_INTERVAL_SECONDS.get() * 1000L;
        for (String id : Set.copyOf(DIRTY_SUBLEVELS)) {
            long lastSync = LAST_DB_SYNC.getOrDefault(id, 0L);
            if (now - lastSync < intervalMs) continue;
            SublevelRecord rec = ACTIVE_SUBLEVELS.get(id);
            if (rec != null && DIRTY_SUBLEVELS.remove(id)) {
                LAST_DB_SYNC.put(id, now);
                queue.enqueueSublevel(rec);
            }
        }
    }

    public static void flushAllPositionsOnShutdown(AsyncLogQueue queue) {
        for (String id : Set.copyOf(DIRTY_SUBLEVELS)) {
            SublevelRecord rec = ACTIVE_SUBLEVELS.get(id);
            if (rec != null) {
                queue.enqueueSublevel(rec);
            }
        }
        DIRTY_SUBLEVELS.clear();
    }

    public static Optional<SublevelRecord> getCached(String sublevelId) {
        return Optional.ofNullable(ACTIVE_SUBLEVELS.get(sublevelId));
    }

    public static Collection<SublevelRecord> getActiveCached() {
        return ACTIVE_SUBLEVELS.values();
    }

    /**
     * Resolves whether the given level/position belongs to a Sable sub-level using
     * Sable Companion reflection if available at runtime. Returns {@code null} for
     * regular world blocks or when Sable is not installed.
     */
    public static @Nullable SublevelContext resolveSublevelContext(Level level, BlockPos pos) {
        if (!ProtectConfig.LOG_SUBLEVELS.get()) return null;
        ensureSableProbed();
        if (!sableAvailable || sableCompanionInstance == null || getContainingMethod == null) {
            return null;
        }
        try {
            Object access = getContainingMethod.invoke(sableCompanionInstance, level, pos);
            if (access == null) {
                return null;
            }
            if (uniqueIdMethod == null) {
                uniqueIdMethod = findNoArgMethod(access.getClass(), "getUniqueId", "uniqueId", "id", "getId");
            }
            if (logicalPoseMethod == null) {
                logicalPoseMethod = findNoArgMethod(access.getClass(), "logicalPose", "getLogicalPose");
            }
            String subId = uniqueIdMethod != null ? String.valueOf(uniqueIdMethod.invoke(access)) : "unknown";

            double wx = pos.getX();
            double wy = pos.getY();
            double wz = pos.getZ();

            if (logicalPoseMethod != null) {
                Object pose = logicalPoseMethod.invoke(access);
                if (pose != null) {
                    if (transformPosMethod == null) {
                        transformPosMethod = findTransformMethod(pose.getClass());
                    }
                    if (transformPosMethod != null) {
                        Vector3d vec = new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                        Object res = transformPosMethod.invoke(pose, vec);
                        if (res instanceof Vector3d out) {
                            wx = out.x;
                            wy = out.y;
                            wz = out.z;
                        } else {
                            wx = vec.x;
                            wy = vec.y;
                            wz = vec.z;
                        }
                    }
                }
            }

            // Refresh cached live position opportunistically when events occur inside the sub-level
            AsyncLogQueue queue = CreateServerProtect.getQueue();
            if (queue != null) {
                updateCurrentPosition(queue, subId, level.dimension().location().toString(), wx, wy, wz, true);
            }

            return new SublevelContext(
                    subId,
                    pos.getX(), pos.getY(), pos.getZ(),
                    (int) Math.floor(wx), (int) Math.floor(wy), (int) Math.floor(wz)
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static synchronized void ensureSableProbed() {
        if (sableProbed) return;
        sableProbed = true;
        try {
            Class<?> companionClass = Class.forName("dev.ryanhcode.sable.companion.SableCompanion");
            Field instanceField = companionClass.getField("INSTANCE");
            sableCompanionInstance = instanceField.get(null);
            for (Method m : companionClass.getMethods()) {
                if (m.getName().equals("getContaining") && m.getParameterCount() == 2) {
                    getContainingMethod = m;
                    break;
                }
            }
            sableAvailable = (sableCompanionInstance != null && getContainingMethod != null);
            if (sableAvailable) {
                LOGGER.info("Detected Sable Companion API; sub-level coordinate resolution enabled.");
            }
        } catch (ClassNotFoundException ignored) {
            sableAvailable = false;
        } catch (Throwable t) {
            LOGGER.warn("Failed to probe Sable Companion API; sub-level reflection disabled.", t);
            sableAvailable = false;
        }
    }

    private static @Nullable Method findNoArgMethod(Class<?> type, String... candidates) {
        for (String name : candidates) {
            try {
                return type.getMethod(name);
            } catch (NoSuchMethodException ignored) {}
        }
        return null;
    }

    private static @Nullable Method findTransformMethod(Class<?> poseClass) {
        for (String name : new String[]{"transformPosition", "transformPos"}) {
            try {
                return poseClass.getMethod(name, Vector3d.class);
            } catch (NoSuchMethodException ignored) {}
        }
        return null;
    }
}
