package dev.fadem.createserverprotect.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Common server-side configuration for Create Server Protect.
 */
public final class ProtectConfig {
    public static final ModConfigSpec SPEC;

    // Database & Queue
    public static final ModConfigSpec.ConfigValue<String> SQLITE_FILE;
    public static final ModConfigSpec.ConfigValue<String> TABLE_PREFIX;
    public static final ModConfigSpec.IntValue RETENTION_DAYS;
    public static final ModConfigSpec.IntValue FLUSH_BATCH_SIZE;
    public static final ModConfigSpec.IntValue HOPPER_AGGREGATION_MS;
    public static final ModConfigSpec.IntValue SUBLEVEL_SYNC_INTERVAL_SECONDS;

    // Commands & Rollback
    public static final ModConfigSpec.IntValue COMMAND_PERMISSION_LEVEL;
    public static final ModConfigSpec.IntValue DEFAULT_LOOKUP_LIMIT;
    public static final ModConfigSpec.IntValue ROLLBACK_MAX_BLOCKS;

    // Feature Toggles
    public static final ModConfigSpec.BooleanValue LOG_BLOCKS;
    public static final ModConfigSpec.BooleanValue LOG_CONTAINERS;
    public static final ModConfigSpec.BooleanValue LOG_CONTAINER_BREAK_DROPS;
    public static final ModConfigSpec.BooleanValue LOG_EXPLOSIONS;
    public static final ModConfigSpec.BooleanValue LOG_FLUIDS;
    public static final ModConfigSpec.BooleanValue LOG_HOPPERS;
    public static final ModConfigSpec.BooleanValue LOG_CREATE_WRENCH;
    public static final ModConfigSpec.BooleanValue LOG_CREATE_LOGISTICS;
    public static final ModConfigSpec.BooleanValue LOG_CREATE_CONTRAPTIONS;
    public static final ModConfigSpec.BooleanValue LOG_CREATE_STOCK_KEEPER;
    public static final ModConfigSpec.BooleanValue LOG_SUBLEVELS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.push("database");
        SQLITE_FILE = builder
                .comment("SQLite database file path relative to the world root directory.")
                .define("sqliteFile", "create_server_protect.db");
        TABLE_PREFIX = builder
                .comment("Prefix for SQLite table names.")
                .define("tablePrefix", "csp_");
        RETENTION_DAYS = builder
                .comment("Days to retain logs before automatic purge (0 = keep forever).")
                .defineInRange("retentionDays", 30, 0, 3650);
        FLUSH_BATCH_SIZE = builder
                .comment("Maximum number of queued log records flushed per batch.")
                .defineInRange("flushBatchSize", 500, 10, 10000);
        HOPPER_AGGREGATION_MS = builder
                .comment("Aggregation window in milliseconds for high-frequency hopper/Create item transfers.")
                .defineInRange("hopperAggregationMs", 5000, 250, 60000);
        SUBLEVEL_SYNC_INTERVAL_SECONDS = builder
                .comment("Minimum interval in seconds between persisting updated Sable sub-level coordinates.")
                .defineInRange("sublevelSyncIntervalSeconds", 10, 1, 300);
        builder.pop();

        builder.push("commands");
        COMMAND_PERMISSION_LEVEL = builder
                .comment("Required OP permission level for /csp commands.")
                .defineInRange("permissionLevel", 2, 0, 4);
        DEFAULT_LOOKUP_LIMIT = builder
                .comment("Default number of rows returned by lookup queries.")
                .defineInRange("defaultLookupLimit", 20, 1, 200);
        ROLLBACK_MAX_BLOCKS = builder
                .comment("Maximum number of blocks restored in a single rollback command.")
                .defineInRange("rollbackMaxBlocks", 10000, 1, 250000);
        builder.pop();

        builder.push("logging");
        LOG_BLOCKS = builder.define("logBlocks", true);
        LOG_CONTAINERS = builder.define("logContainers", true);
        LOG_CONTAINER_BREAK_DROPS = builder.define("logContainerBreakDrops", true);
        LOG_EXPLOSIONS = builder.define("logExplosions", true);
        LOG_FLUIDS = builder.define("logFluids", true);
        LOG_HOPPERS = builder.define("logHoppers", true);
        LOG_CREATE_WRENCH = builder.define("logCreateWrench", true);
        LOG_CREATE_LOGISTICS = builder.define("logCreateLogistics", true);
        LOG_CREATE_CONTRAPTIONS = builder.define("logCreateContraptions", true);
        LOG_CREATE_STOCK_KEEPER = builder.define("logCreateStockKeeper", true);
        LOG_SUBLEVELS = builder.define("logSublevels", true);
        builder.pop();

        SPEC = builder.build();
    }

    private ProtectConfig() {}
}
