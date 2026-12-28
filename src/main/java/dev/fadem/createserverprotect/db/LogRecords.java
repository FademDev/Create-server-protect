package dev.fadem.createserverprotect.db;

import org.jetbrains.annotations.Nullable;

public final class LogRecords {
    private LogRecords() {}

    public enum BlockAction {
        PLACE,
        BREAK,
        EXPLODE,
        FLUID_PLACE,
        FLUID_PICKUP,
        WRENCH_REMOVE,
        WRENCH_ROTATE,
        CONTRAPTION_BREAK,
        CONTRAPTION_PLACE,
        PISTON_MOVE,
        INTERACT,
        FIRE_BURN,
        SIGN_EDIT,
        ENTITY_PLACE,
        ENTITY_BREAK,
        ENTITY_KILL
    }

    public enum ItemAction {
        TAKE,
        PUT,
        DROP_ON_BREAK,
        HOPPER_EXTRACT,
        HOPPER_INSERT,
        FUNNEL_EXTRACT,
        FUNNEL_INSERT,
        CHUTE_TRANSFER,
        BELT_TRANSFER,
        STOCK_REQUEST,
        FLUID_FILL,
        FLUID_DRAIN
    }

    public record BlockLogRecord(
            long id,
            long timestamp,
            String dimension,
            int worldX,
            int worldY,
            int worldZ,
            @Nullable String sublevelId,
            @Nullable Integer localX,
            @Nullable Integer localY,
            @Nullable Integer localZ,
            String actorUuid,
            String actorName,
            BlockAction action,
            @Nullable String oldBlockState,
            @Nullable String newBlockState,
            boolean rolledBack,
            @Nullable String targetUuid,
            @Nullable String targetName
    ) {
        public BlockLogRecord(
                long id,
                long timestamp,
                String dimension,
                int worldX,
                int worldY,
                int worldZ,
                @Nullable String sublevelId,
                @Nullable Integer localX,
                @Nullable Integer localY,
                @Nullable Integer localZ,
                String actorUuid,
                String actorName,
                BlockAction action,
                @Nullable String oldBlockState,
                @Nullable String newBlockState,
                boolean rolledBack
        ) {
            this(id, timestamp, dimension, worldX, worldY, worldZ,
                    sublevelId, localX, localY, localZ,
                    actorUuid, actorName, action, oldBlockState, newBlockState, rolledBack,
                    null, null);
        }

        public BlockLogRecord(
                long timestamp,
                String dimension,
                int worldX,
                int worldY,
                int worldZ,
                @Nullable String sublevelId,
                @Nullable Integer localX,
                @Nullable Integer localY,
                @Nullable Integer localZ,
                String actorUuid,
                String actorName,
                BlockAction action,
                @Nullable String oldBlockState,
                @Nullable String newBlockState,
                boolean rolledBack
        ) {
            this(0L, timestamp, dimension, worldX, worldY, worldZ,
                    sublevelId, localX, localY, localZ,
                    actorUuid, actorName, action, oldBlockState, newBlockState, rolledBack,
                    null, null);
        }

        public BlockLogRecord(
                long timestamp,
                String dimension,
                int worldX,
                int worldY,
                int worldZ,
                @Nullable String sublevelId,
                @Nullable Integer localX,
                @Nullable Integer localY,
                @Nullable Integer localZ,
                String actorUuid,
                String actorName,
                BlockAction action,
                @Nullable String oldBlockState,
                @Nullable String newBlockState,
                boolean rolledBack,
                @Nullable String targetUuid,
                @Nullable String targetName
        ) {
            this(0L, timestamp, dimension, worldX, worldY, worldZ,
                    sublevelId, localX, localY, localZ,
                    actorUuid, actorName, action, oldBlockState, newBlockState, rolledBack,
                    targetUuid, targetName);
        }
    }

    public record ItemLogRecord(
            long id,
            long timestamp,
            String dimension,
            int worldX,
            int worldY,
            int worldZ,
            @Nullable String sublevelId,
            @Nullable Integer localX,
            @Nullable Integer localY,
            @Nullable Integer localZ,
            String actorUuid,
            String actorName,
            ItemAction action,
            String itemId,
            int count,
            @Nullable String extraData
    ) {
        public ItemLogRecord(
                long timestamp,
                String dimension,
                int worldX,
                int worldY,
                int worldZ,
                @Nullable String sublevelId,
                @Nullable Integer localX,
                @Nullable Integer localY,
                @Nullable Integer localZ,
                String actorUuid,
                String actorName,
                ItemAction action,
                String itemId,
                int count,
                @Nullable String extraData
        ) {
            this(0L, timestamp, dimension, worldX, worldY, worldZ,
                    sublevelId, localX, localY, localZ,
                    actorUuid, actorName, action, itemId, count, extraData);
        }
    }

    public record SublevelRecord(
            String sublevelId,
            String dimension,
            String creatorUuid,
            String creatorName,
            double originX,
            double originY,
            double originZ,
            double currentX,
            double currentY,
            double currentZ,
            long createdAt,
            long updatedAt,
            boolean active,
            @Nullable String disassembledByUuid,
            @Nullable String disassembledByName,
            @Nullable Long disassembledAt
    ) {}

    public record LookupQuery(
            String dimension,
            @Nullable Integer centerX,
            @Nullable Integer centerY,
            @Nullable Integer centerZ,
            @Nullable Integer radius,
            @Nullable String actorName,
            @Nullable String sublevelId,
            @Nullable String itemFilter,
            @Nullable Long sinceMillis,
            @Nullable String actionFilter,
            int limit,
            int offset
    ) {}

    public record ContainerSnapshotRecord(
            long id,
            long timestamp,
            String dimension,
            int worldX,
            int worldY,
            int worldZ,
            @Nullable String sublevelId,
            @Nullable Integer localX,
            @Nullable Integer localY,
            @Nullable Integer localZ,
            String blockEntityNbt,
            boolean restored
    ) {
        public ContainerSnapshotRecord(
                long timestamp,
                String dimension,
                int worldX,
                int worldY,
                int worldZ,
                @Nullable String sublevelId,
                @Nullable Integer localX,
                @Nullable Integer localY,
                @Nullable Integer localZ,
                String blockEntityNbt,
                boolean restored
        ) {
            this(0L, timestamp, dimension, worldX, worldY, worldZ,
                    sublevelId, localX, localY, localZ, blockEntityNbt, restored);
        }
    }
}
