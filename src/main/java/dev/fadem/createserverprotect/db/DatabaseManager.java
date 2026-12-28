package dev.fadem.createserverprotect.db;

import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ContainerSnapshotRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.LookupQuery;
import dev.fadem.createserverprotect.db.LogRecords.SublevelRecord;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class DatabaseManager implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseManager.class);

    private final String jdbcUrl;
    private final String prefix;
    private final Object writeLock = new Object();

    public DatabaseManager(Path serverRoot) {
        this.prefix = sanitizePrefix(ProtectConfig.TABLE_PREFIX.get());
        Path dbPath = serverRoot.resolve(ProtectConfig.SQLITE_FILE.get());
        try {
            if (dbPath.getParent() != null) {
                Files.createDirectories(dbPath.getParent());
            }
        } catch (Exception e) {
            LOGGER.warn("Could not create parent directories for SQLite DB at {}", dbPath, e);
        }
        this.jdbcUrl = "jdbc:sqlite:" + dbPath.toAbsolutePath();
    }

    private static String sanitizePrefix(String raw) {
        if (raw == null || raw.isBlank()) {
            return "csp_";
        }
        return raw.replaceAll("[^a-zA-Z0-9_]", "");
    }

    private Connection openConnection() throws SQLException {
        Connection conn = DriverManager.getConnection(jdbcUrl);
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL;");
            st.execute("PRAGMA synchronous=NORMAL;");
            st.execute("PRAGMA busy_timeout=5000;");
            st.execute("PRAGMA foreign_keys=ON;");
        }
        return conn;
    }

    public void initialize() throws SQLException {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver not found on classpath", e);
        }

        String blocksSql = "CREATE TABLE IF NOT EXISTS " + prefix + "blocks ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "ts INTEGER NOT NULL, "
                + "dimension TEXT NOT NULL, "
                + "world_x INTEGER NOT NULL, "
                + "world_y INTEGER NOT NULL, "
                + "world_z INTEGER NOT NULL, "
                + "sublevel_id TEXT NULL, "
                + "local_x INTEGER NULL, "
                + "local_y INTEGER NULL, "
                + "local_z INTEGER NULL, "
                + "actor_uuid TEXT NOT NULL, "
                + "actor_name TEXT NOT NULL, "
                + "action TEXT NOT NULL, "
                + "old_state TEXT NULL, "
                + "new_state TEXT NULL, "
                + "rolled_back INTEGER NOT NULL DEFAULT 0, "
                + "target_uuid TEXT NULL, "
                + "target_name TEXT NULL"
                + ");";

        String itemsSql = "CREATE TABLE IF NOT EXISTS " + prefix + "items ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "ts INTEGER NOT NULL, "
                + "dimension TEXT NOT NULL, "
                + "world_x INTEGER NOT NULL, "
                + "world_y INTEGER NOT NULL, "
                + "world_z INTEGER NOT NULL, "
                + "sublevel_id TEXT NULL, "
                + "local_x INTEGER NULL, "
                + "local_y INTEGER NULL, "
                + "local_z INTEGER NULL, "
                + "actor_uuid TEXT NOT NULL, "
                + "actor_name TEXT NOT NULL, "
                + "action TEXT NOT NULL, "
                + "item_id TEXT NOT NULL, "
                + "item_count INTEGER NOT NULL, "
                + "extra_data TEXT NULL"
                + ");";

        String sublevelsSql = "CREATE TABLE IF NOT EXISTS " + prefix + "sublevels ("
                + "sublevel_id TEXT PRIMARY KEY, "
                + "dimension TEXT NOT NULL, "
                + "creator_uuid TEXT NOT NULL, "
                + "creator_name TEXT NOT NULL, "
                + "origin_x REAL NOT NULL, "
                + "origin_y REAL NOT NULL, "
                + "origin_z REAL NOT NULL, "
                + "current_x REAL NOT NULL, "
                + "current_y REAL NOT NULL, "
                + "current_z REAL NOT NULL, "
                + "created_at INTEGER NOT NULL, "
                + "updated_at INTEGER NOT NULL, "
                + "active INTEGER NOT NULL DEFAULT 1, "
                + "disassembled_by_uuid TEXT NULL, "
                + "disassembled_by_name TEXT NULL, "
                + "disassembled_at INTEGER NULL"
                + ");";

        String containerSnapshotsSql = "CREATE TABLE IF NOT EXISTS " + prefix + "container_snapshots ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "ts INTEGER NOT NULL, "
                + "dimension TEXT NOT NULL, "
                + "world_x INTEGER NOT NULL, "
                + "world_y INTEGER NOT NULL, "
                + "world_z INTEGER NOT NULL, "
                + "sublevel_id TEXT NULL, "
                + "local_x INTEGER NULL, "
                + "local_y INTEGER NULL, "
                + "local_z INTEGER NULL, "
                + "block_entity_nbt TEXT NOT NULL, "
                + "restored INTEGER NOT NULL DEFAULT 0"
                + ");";

        synchronized (writeLock) {
            try (Connection conn = openConnection(); Statement st = conn.createStatement()) {
                st.execute(blocksSql);
                st.execute(itemsSql);
                st.execute(sublevelsSql);
                st.execute(containerSnapshotsSql);

                // Forward-compatible column migrations for existing DB files
                addColumnQuietly(st, prefix + "blocks", "target_uuid TEXT NULL");
                addColumnQuietly(st, prefix + "blocks", "target_name TEXT NULL");
                addColumnQuietly(st, prefix + "sublevels", "disassembled_by_uuid TEXT NULL");
                addColumnQuietly(st, prefix + "sublevels", "disassembled_by_name TEXT NULL");
                addColumnQuietly(st, prefix + "sublevels", "disassembled_at INTEGER NULL");

                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "blocks_pos ON " + prefix + "blocks (dimension, world_x, world_y, world_z, ts);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "blocks_sublevel ON " + prefix + "blocks (sublevel_id, ts);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "blocks_sublevel_local ON " + prefix + "blocks (sublevel_id, local_x, local_y, local_z, ts);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "blocks_actor ON " + prefix + "blocks (actor_name, ts);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "blocks_rollback ON " + prefix + "blocks (dimension, rolled_back, sublevel_id, ts);");

                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "items_pos ON " + prefix + "items (dimension, world_x, world_y, world_z, ts);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "items_sublevel ON " + prefix + "items (sublevel_id, ts);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "items_sublevel_local ON " + prefix + "items (sublevel_id, local_x, local_y, local_z, ts);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "items_actor ON " + prefix + "items (actor_name, ts);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "items_item ON " + prefix + "items (item_id, ts);");

                st.execute("CREATE INDEX IF NOT EXISTS idx_" + prefix + "csnap_pos ON " + prefix + "container_snapshots (dimension, world_x, world_y, world_z, restored, ts);");
            }
        }

        int retentionDays = ProtectConfig.RETENTION_DAYS.get();
        if (retentionDays > 0) {
            pruneOlderThan(System.currentTimeMillis() - (retentionDays * 86_400_000L));
        }

        LOGGER.info("Create Server Protect SQLite database initialized at {}", jdbcUrl);
    }

    private void addColumnQuietly(Statement st, String table, String columnDef) {
        try {
            st.execute("ALTER TABLE " + table + " ADD COLUMN " + columnDef);
        } catch (SQLException ignored) {
            // Column already exists
        }
    }

    public void pruneOlderThan(long cutoffMillis) {
        synchronized (writeLock) {
            try (Connection conn = openConnection()) {
                int bDel;
                int iDel;
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + prefix + "blocks WHERE ts < ?")) {
                    ps.setLong(1, cutoffMillis);
                    bDel = ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + prefix + "items WHERE ts < ?")) {
                    ps.setLong(1, cutoffMillis);
                    iDel = ps.executeUpdate();
                }
                if (bDel > 0 || iDel > 0) {
                    LOGGER.info("Pruned {} old block logs and {} old item logs.", bDel, iDel);
                }
            } catch (SQLException e) {
                LOGGER.warn("Failed to prune old log records", e);
            }
        }
    }

    public void insertBlocksBatch(List<BlockLogRecord> records) {
        if (records.isEmpty()) return;
        String sql = "INSERT INTO " + prefix + "blocks "
                + "(ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, old_state, new_state, rolled_back, target_uuid, target_name) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        synchronized (writeLock) {
            try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
                conn.setAutoCommit(false);
                for (BlockLogRecord r : records) {
                    ps.setLong(1, r.timestamp());
                    ps.setString(2, r.dimension());
                    ps.setInt(3, r.worldX());
                    ps.setInt(4, r.worldY());
                    ps.setInt(5, r.worldZ());
                    setNullableString(ps, 6, r.sublevelId());
                    setNullableInt(ps, 7, r.localX());
                    setNullableInt(ps, 8, r.localY());
                    setNullableInt(ps, 9, r.localZ());
                    ps.setString(10, r.actorUuid());
                    ps.setString(11, r.actorName());
                    ps.setString(12, r.action().name());
                    setNullableString(ps, 13, r.oldBlockState());
                    setNullableString(ps, 14, r.newBlockState());
                    ps.setInt(15, r.rolledBack() ? 1 : 0);
                    setNullableString(ps, 16, r.targetUuid());
                    setNullableString(ps, 17, r.targetName());
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException e) {
                LOGGER.error("Failed to insert block log batch ({} records)", records.size(), e);
            }
        }
    }

    public void insertItemsBatch(List<ItemLogRecord> records) {
        if (records.isEmpty()) return;
        String sql = "INSERT INTO " + prefix + "items "
                + "(ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, item_id, item_count, extra_data) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        synchronized (writeLock) {
            try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
                conn.setAutoCommit(false);
                for (ItemLogRecord r : records) {
                    ps.setLong(1, r.timestamp());
                    ps.setString(2, r.dimension());
                    ps.setInt(3, r.worldX());
                    ps.setInt(4, r.worldY());
                    ps.setInt(5, r.worldZ());
                    setNullableString(ps, 6, r.sublevelId());
                    setNullableInt(ps, 7, r.localX());
                    setNullableInt(ps, 8, r.localY());
                    setNullableInt(ps, 9, r.localZ());
                    ps.setString(10, r.actorUuid());
                    ps.setString(11, r.actorName());
                    ps.setString(12, r.action().name());
                    ps.setString(13, r.itemId());
                    ps.setInt(14, r.count());
                    setNullableString(ps, 15, r.extraData());
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException e) {
                LOGGER.error("Failed to insert item log batch ({} records)", records.size(), e);
            }
        }
    }

    public void upsertSublevelsBatch(List<SublevelRecord> records) {
        if (records.isEmpty()) return;
        String sql = "INSERT INTO " + prefix + "sublevels "
                + "(sublevel_id, dimension, creator_uuid, creator_name, origin_x, origin_y, origin_z, current_x, current_y, current_z, created_at, updated_at, active, disassembled_by_uuid, disassembled_by_name, disassembled_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(sublevel_id) DO UPDATE SET "
                + "dimension=excluded.dimension, current_x=excluded.current_x, current_y=excluded.current_y, current_z=excluded.current_z, "
                + "updated_at=excluded.updated_at, active=excluded.active, "
                + "disassembled_by_uuid=COALESCE(excluded.disassembled_by_uuid, " + prefix + "sublevels.disassembled_by_uuid), "
                + "disassembled_by_name=COALESCE(excluded.disassembled_by_name, " + prefix + "sublevels.disassembled_by_name), "
                + "disassembled_at=COALESCE(excluded.disassembled_at, " + prefix + "sublevels.disassembled_at)";

        synchronized (writeLock) {
            try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
                conn.setAutoCommit(false);
                for (SublevelRecord r : records) {
                    ps.setString(1, r.sublevelId());
                    ps.setString(2, r.dimension());
                    ps.setString(3, r.creatorUuid());
                    ps.setString(4, r.creatorName());
                    ps.setDouble(5, r.originX());
                    ps.setDouble(6, r.originY());
                    ps.setDouble(7, r.originZ());
                    ps.setDouble(8, r.currentX());
                    ps.setDouble(9, r.currentY());
                    ps.setDouble(10, r.currentZ());
                    ps.setLong(11, r.createdAt());
                    ps.setLong(12, r.updatedAt());
                    ps.setInt(13, r.active() ? 1 : 0);
                    setNullableString(ps, 14, r.disassembledByUuid());
                    setNullableString(ps, 15, r.disassembledByName());
                    setNullableLong(ps, 16, r.disassembledAt());
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException e) {
                LOGGER.error("Failed to upsert sublevel batch ({} records)", records.size(), e);
            }
        }
    }

    public List<BlockLogRecord> queryBlocksAt(String dimension, int x, int y, int z, int limit, int offset) {
        String sql = "SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, old_state, new_state, rolled_back, target_uuid, target_name "
                + "FROM " + prefix + "blocks WHERE dimension = ? AND world_x = ? AND world_y = ? AND world_z = ? "
                + "ORDER BY ts DESC, id DESC LIMIT ? OFFSET ?";
        List<BlockLogRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dimension);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            ps.setInt(5, limit);
            ps.setInt(6, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readBlockRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to query block logs at {} {},{},{}", dimension, x, y, z, e);
        }
        return out;
    }

    public List<BlockLogRecord> queryBlocksInSublevel(String sublevelId, int localX, int localY, int localZ, int limit, int offset) {
        String sql = "SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, old_state, new_state, rolled_back, target_uuid, target_name "
                + "FROM " + prefix + "blocks WHERE sublevel_id = ? AND local_x = ? AND local_y = ? AND local_z = ? "
                + "ORDER BY ts DESC, id DESC LIMIT ? OFFSET ?";
        List<BlockLogRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sublevelId);
            ps.setInt(2, localX);
            ps.setInt(3, localY);
            ps.setInt(4, localZ);
            ps.setInt(5, limit);
            ps.setInt(6, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readBlockRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to query block logs in sublevel {} local {},{},{}", sublevelId, localX, localY, localZ, e);
        }
        return out;
    }

    public List<ItemLogRecord> queryItemsAt(String dimension, int x, int y, int z, int limit, int offset) {
        String sql = "SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, item_id, item_count, extra_data "
                + "FROM " + prefix + "items WHERE dimension = ? AND world_x = ? AND world_y = ? AND world_z = ? "
                + "ORDER BY ts DESC, id DESC LIMIT ? OFFSET ?";
        List<ItemLogRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dimension);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            ps.setInt(5, limit);
            ps.setInt(6, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readItemRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to query item logs at {} {},{},{}", dimension, x, y, z, e);
        }
        return out;
    }

    public List<ItemLogRecord> queryItemsInSublevel(String sublevelId, int localX, int localY, int localZ, int limit, int offset) {
        String sql = "SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, item_id, item_count, extra_data "
                + "FROM " + prefix + "items WHERE sublevel_id = ? AND local_x = ? AND local_y = ? AND local_z = ? "
                + "ORDER BY ts DESC, id DESC LIMIT ? OFFSET ?";
        List<ItemLogRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sublevelId);
            ps.setInt(2, localX);
            ps.setInt(3, localY);
            ps.setInt(4, localZ);
            ps.setInt(5, limit);
            ps.setInt(6, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readItemRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to query item logs in sublevel {} local {},{},{}", sublevelId, localX, localY, localZ, e);
        }
        return out;
    }

    public List<BlockLogRecord> lookupBlocks(LookupQuery q) {
        StringBuilder sql = new StringBuilder("SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, old_state, new_state, rolled_back, target_uuid, target_name ")
                .append("FROM ").append(prefix).append("blocks WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        appendCommonFilters(sql, params, q, false);
        sql.append("ORDER BY ts DESC, id DESC LIMIT ? OFFSET ?");
        params.add(q.limit());
        params.add(q.offset());

        List<BlockLogRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            bindParams(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readBlockRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to lookup block logs", e);
        }
        return out;
    }

    public List<ItemLogRecord> lookupItems(LookupQuery q) {
        StringBuilder sql = new StringBuilder("SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, item_id, item_count, extra_data ")
                .append("FROM ").append(prefix).append("items WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        appendCommonFilters(sql, params, q, true);
        sql.append("ORDER BY ts DESC, id DESC LIMIT ? OFFSET ?");
        params.add(q.limit());
        params.add(q.offset());

        List<ItemLogRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            bindParams(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readItemRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to lookup item logs", e);
        }
        return out;
    }

    private static void appendCommonFilters(StringBuilder sql, List<Object> params, LookupQuery q, boolean isItems) {
        if (q.sublevelId() != null && !q.sublevelId().isBlank()) {
            sql.append("AND sublevel_id = ? ");
            params.add(q.sublevelId());
        } else {
            sql.append("AND dimension = ? ");
            params.add(q.dimension());
        }

        if (q.radius() != null && q.centerX() != null && q.centerY() != null && q.centerZ() != null) {
            int r = q.radius();
            sql.append("AND world_x BETWEEN ? AND ? AND world_y BETWEEN ? AND ? AND world_z BETWEEN ? AND ? ");
            params.add(q.centerX() - r);
            params.add(q.centerX() + r);
            params.add(q.centerY() - r);
            params.add(q.centerY() + r);
            params.add(q.centerZ() - r);
            params.add(q.centerZ() + r);
        }
        if (q.actorName() != null && !q.actorName().isBlank()) {
            sql.append("AND LOWER(actor_name) = LOWER(?) ");
            params.add(q.actorName());
        }
        if (q.sinceMillis() != null) {
            sql.append("AND ts >= ? ");
            params.add(q.sinceMillis());
        }
        if (q.actionFilter() != null && !q.actionFilter().isBlank()) {
            sql.append("AND UPPER(action) = UPPER(?) ");
            params.add(q.actionFilter());
        }
        if (isItems && q.itemFilter() != null && !q.itemFilter().isBlank()) {
            sql.append("AND LOWER(item_id) LIKE LOWER(?) ");
            params.add("%" + q.itemFilter() + "%");
        }
    }

    private static void bindParams(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            Object p = params.get(i);
            if (p instanceof Integer iv) ps.setInt(i + 1, iv);
            else if (p instanceof Long lv) ps.setLong(i + 1, lv);
            else ps.setString(i + 1, String.valueOf(p));
        }
    }

    public List<BlockLogRecord> queryRollbackCandidates(
            String dimension,
            int centerX, int centerY, int centerZ,
            int radius,
            long sinceMillis,
            @Nullable String actorName,
            int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, old_state, new_state, rolled_back, target_uuid, target_name ")
                .append("FROM ").append(prefix).append("blocks ")
                .append("WHERE dimension = ? AND sublevel_id IS NULL AND rolled_back = 0 ")
                .append("AND action NOT IN ('WRENCH_ROTATE', 'PISTON_MOVE', 'SIGN_EDIT', 'ENTITY_PLACE', 'ENTITY_BREAK', 'ENTITY_KILL') ")
                .append("AND world_x BETWEEN ? AND ? AND world_y BETWEEN ? AND ? AND world_z BETWEEN ? AND ? ")
                .append("AND ts >= ? ");
        if (actorName != null && !actorName.isBlank()) {
            sql.append("AND LOWER(actor_name) = LOWER(?) ");
        }
        sql.append("ORDER BY ts DESC, id DESC LIMIT ?");

        List<BlockLogRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int idx = 1;
            ps.setString(idx++, dimension);
            ps.setInt(idx++, centerX - radius);
            ps.setInt(idx++, centerX + radius);
            ps.setInt(idx++, centerY - radius);
            ps.setInt(idx++, centerY + radius);
            ps.setInt(idx++, centerZ - radius);
            ps.setInt(idx++, centerZ + radius);
            ps.setLong(idx++, sinceMillis);
            if (actorName != null && !actorName.isBlank()) {
                ps.setString(idx++, actorName);
            }
            ps.setInt(idx, limit);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readBlockRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to query rollback candidates", e);
        }
        return out;
    }

    public int countRollbackCandidates(
            String dimension,
            int centerX, int centerY, int centerZ,
            int radius,
            long sinceMillis,
            @Nullable String actorName
    ) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ").append(prefix).append("blocks ")
                .append("WHERE dimension = ? AND sublevel_id IS NULL AND rolled_back = 0 ")
                .append("AND action NOT IN ('WRENCH_ROTATE', 'PISTON_MOVE', 'SIGN_EDIT', 'ENTITY_PLACE', 'ENTITY_BREAK', 'ENTITY_KILL') ")
                .append("AND world_x BETWEEN ? AND ? AND world_y BETWEEN ? AND ? AND world_z BETWEEN ? AND ? ")
                .append("AND ts >= ? ");
        if (actorName != null && !actorName.isBlank()) {
            sql.append("AND LOWER(actor_name) = LOWER(?) ");
        }
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            int idx = 1;
            ps.setString(idx++, dimension);
            ps.setInt(idx++, centerX - radius);
            ps.setInt(idx++, centerX + radius);
            ps.setInt(idx++, centerY - radius);
            ps.setInt(idx++, centerY + radius);
            ps.setInt(idx++, centerZ - radius);
            ps.setInt(idx++, centerZ + radius);
            ps.setLong(idx++, sinceMillis);
            if (actorName != null && !actorName.isBlank()) {
                ps.setString(idx, actorName);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to count rollback candidates", e);
            return 0;
        }
    }

    public void insertContainerSnapshotsBatch(List<ContainerSnapshotRecord> records) {
        if (records.isEmpty()) return;
        String sql = "INSERT INTO " + prefix + "container_snapshots "
                + "(ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, block_entity_nbt, restored) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        synchronized (writeLock) {
            try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
                conn.setAutoCommit(false);
                for (ContainerSnapshotRecord r : records) {
                    ps.setLong(1, r.timestamp());
                    ps.setString(2, r.dimension());
                    ps.setInt(3, r.worldX());
                    ps.setInt(4, r.worldY());
                    ps.setInt(5, r.worldZ());
                    setNullableString(ps, 6, r.sublevelId());
                    setNullableInt(ps, 7, r.localX());
                    setNullableInt(ps, 8, r.localY());
                    setNullableInt(ps, 9, r.localZ());
                    ps.setString(10, r.blockEntityNbt());
                    ps.setInt(11, r.restored() ? 1 : 0);
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException e) {
                LOGGER.error("Failed to insert container snapshot batch ({} records)", records.size(), e);
            }
        }
    }

    public Optional<ContainerSnapshotRecord> findContainerSnapshotForRollback(
            String dimension, int x, int y, int z, long targetTimestamp
    ) {
        long minTs = targetTimestamp - 2000L;
        long maxTs = targetTimestamp + 2000L;
        String sql = "SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, block_entity_nbt, restored "
                + "FROM " + prefix + "container_snapshots "
                + "WHERE dimension = ? AND sublevel_id IS NULL AND world_x = ? AND world_y = ? AND world_z = ? "
                + "AND restored = 0 AND ts BETWEEN ? AND ? "
                + "ORDER BY ABS(ts - ?) ASC, id DESC LIMIT 1";
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dimension);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            ps.setLong(5, minTs);
            ps.setLong(6, maxTs);
            ps.setLong(7, targetTimestamp);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(new ContainerSnapshotRecord(
                            rs.getLong("id"),
                            rs.getLong("ts"),
                            rs.getString("dimension"),
                            rs.getInt("world_x"),
                            rs.getInt("world_y"),
                            rs.getInt("world_z"),
                            rs.getString("sublevel_id"),
                            getNullableInt(rs, "local_x"),
                            getNullableInt(rs, "local_y"),
                            getNullableInt(rs, "local_z"),
                            rs.getString("block_entity_nbt"),
                            rs.getInt("restored") != 0
                    ));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to find container snapshot at {} {},{},{}", dimension, x, y, z, e);
        }
        return Optional.empty();
    }

    public void markContainerSnapshotRestored(long id) {
        String sql = "UPDATE " + prefix + "container_snapshots SET restored = 1 WHERE id = ?";
        synchronized (writeLock) {
            try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, id);
                ps.executeUpdate();
            } catch (SQLException e) {
                LOGGER.error("Failed to mark container snapshot {} as restored", id, e);
            }
        }
    }

    public List<ItemLogRecord> findDropOnBreakItemsNearTimestamp(
            String dimension, int x, int y, int z, long targetTimestamp
    ) {
        long minTs = targetTimestamp - 2000L;
        long maxTs = targetTimestamp + 2000L;
        String sql = "SELECT id, ts, dimension, world_x, world_y, world_z, sublevel_id, local_x, local_y, local_z, actor_uuid, actor_name, action, item_id, item_count, extra_data "
                + "FROM " + prefix + "items "
                + "WHERE dimension = ? AND sublevel_id IS NULL AND world_x = ? AND world_y = ? AND world_z = ? "
                + "AND action = 'DROP_ON_BREAK' AND ts BETWEEN ? AND ? "
                + "ORDER BY id ASC";
        List<ItemLogRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dimension);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            ps.setLong(5, minTs);
            ps.setLong(6, maxTs);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readItemRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to query DROP_ON_BREAK items at {} {},{},{}", dimension, x, y, z, e);
        }
        return out;
    }

    public record OwnerInfo(String uuid, String name) {}

    public Optional<OwnerInfo> findLastBlockPlacer(String dimension, int x, int y, int z) {
        String sql = "SELECT actor_uuid, actor_name, action FROM " + prefix + "blocks "
                + "WHERE dimension = ? AND sublevel_id IS NULL AND world_x = ? AND world_y = ? AND world_z = ? "
                + "AND action IN ('PLACE', 'BREAK', 'EXPLODE', 'WRENCH_REMOVE', 'CONTRAPTION_BREAK', 'CONTRAPTION_PLACE') "
                + "ORDER BY ts DESC, id DESC LIMIT 1";
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, dimension);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String action = rs.getString("action");
                    if ("PLACE".equals(action) || "CONTRAPTION_PLACE".equals(action)) {
                        return Optional.of(new OwnerInfo(rs.getString("actor_uuid"), rs.getString("actor_name")));
                    }
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to find last placer at {} {},{},{}", dimension, x, y, z, e);
        }
        return Optional.empty();
    }

    public Optional<OwnerInfo> findLastBlockPlacerInSublevel(String sublevelId, int localX, int localY, int localZ) {
        String sql = "SELECT actor_uuid, actor_name, action FROM " + prefix + "blocks "
                + "WHERE sublevel_id = ? AND local_x = ? AND local_y = ? AND local_z = ? "
                + "AND action IN ('PLACE', 'BREAK', 'EXPLODE', 'WRENCH_REMOVE', 'CONTRAPTION_BREAK', 'CONTRAPTION_PLACE') "
                + "ORDER BY ts DESC, id DESC LIMIT 1";
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sublevelId);
            ps.setInt(2, localX);
            ps.setInt(3, localY);
            ps.setInt(4, localZ);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String action = rs.getString("action");
                    if ("PLACE".equals(action) || "CONTRAPTION_PLACE".equals(action)) {
                        return Optional.of(new OwnerInfo(rs.getString("actor_uuid"), rs.getString("actor_name")));
                    }
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to find last placer in sublevel {} local {},{},{}", sublevelId, localX, localY, localZ, e);
        }
        return Optional.empty();
    }

    public void markBlockIdsRolledBack(List<Long> ids) {
        if (ids.isEmpty()) return;
        String sql = "UPDATE " + prefix + "blocks SET rolled_back = 1 WHERE id = ?";
        synchronized (writeLock) {
            try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
                conn.setAutoCommit(false);
                for (Long id : ids) {
                    ps.setLong(1, id);
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException e) {
                LOGGER.error("Failed to mark {} blocks as rolled back", ids.size(), e);
            }
        }
    }

    public Optional<SublevelRecord> findSublevel(String sublevelId) {
        String sql = "SELECT sublevel_id, dimension, creator_uuid, creator_name, origin_x, origin_y, origin_z, "
                + "current_x, current_y, current_z, created_at, updated_at, active, "
                + "disassembled_by_uuid, disassembled_by_name, disassembled_at "
                + "FROM " + prefix + "sublevels WHERE sublevel_id = ?";
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sublevelId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(readSublevelRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to find sublevel {}", sublevelId, e);
        }
        return Optional.empty();
    }

    public List<SublevelRecord> listRecentSublevels(int limit, int offset) {
        String sql = "SELECT sublevel_id, dimension, creator_uuid, creator_name, origin_x, origin_y, origin_z, "
                + "current_x, current_y, current_z, created_at, updated_at, active, "
                + "disassembled_by_uuid, disassembled_by_name, disassembled_at "
                + "FROM " + prefix + "sublevels ORDER BY updated_at DESC LIMIT ? OFFSET ?";
        List<SublevelRecord> out = new ArrayList<>();
        try (Connection conn = openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            ps.setInt(2, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readSublevelRecord(rs));
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to list sublevels", e);
        }
        return out;
    }

    private BlockLogRecord readBlockRecord(ResultSet rs) throws SQLException {
        BlockAction action;
        try {
            action = BlockAction.valueOf(rs.getString("action"));
        } catch (IllegalArgumentException e) {
            action = BlockAction.BREAK;
        }
        return new BlockLogRecord(
                rs.getLong("id"),
                rs.getLong("ts"),
                rs.getString("dimension"),
                rs.getInt("world_x"),
                rs.getInt("world_y"),
                rs.getInt("world_z"),
                rs.getString("sublevel_id"),
                getNullableInt(rs, "local_x"),
                getNullableInt(rs, "local_y"),
                getNullableInt(rs, "local_z"),
                rs.getString("actor_uuid"),
                rs.getString("actor_name"),
                action,
                rs.getString("old_state"),
                rs.getString("new_state"),
                rs.getInt("rolled_back") != 0,
                rs.getString("target_uuid"),
                rs.getString("target_name")
        );
    }

    private ItemLogRecord readItemRecord(ResultSet rs) throws SQLException {
        ItemAction action;
        try {
            action = ItemAction.valueOf(rs.getString("action"));
        } catch (IllegalArgumentException e) {
            action = ItemAction.TAKE;
        }
        return new ItemLogRecord(
                rs.getLong("id"),
                rs.getLong("ts"),
                rs.getString("dimension"),
                rs.getInt("world_x"),
                rs.getInt("world_y"),
                rs.getInt("world_z"),
                rs.getString("sublevel_id"),
                getNullableInt(rs, "local_x"),
                getNullableInt(rs, "local_y"),
                getNullableInt(rs, "local_z"),
                rs.getString("actor_uuid"),
                rs.getString("actor_name"),
                action,
                rs.getString("item_id"),
                rs.getInt("item_count"),
                rs.getString("extra_data")
        );
    }

    private SublevelRecord readSublevelRecord(ResultSet rs) throws SQLException {
        return new SublevelRecord(
                rs.getString("sublevel_id"),
                rs.getString("dimension"),
                rs.getString("creator_uuid"),
                rs.getString("creator_name"),
                rs.getDouble("origin_x"),
                rs.getDouble("origin_y"),
                rs.getDouble("origin_z"),
                rs.getDouble("current_x"),
                rs.getDouble("current_y"),
                rs.getDouble("current_z"),
                rs.getLong("created_at"),
                rs.getLong("updated_at"),
                rs.getInt("active") != 0,
                rs.getString("disassembled_by_uuid"),
                rs.getString("disassembled_by_name"),
                getNullableLong(rs, "disassembled_at")
        );
    }

    private static void setNullableString(PreparedStatement ps, int index, @Nullable String value) throws SQLException {
        if (value == null) ps.setNull(index, Types.VARCHAR);
        else ps.setString(index, value);
    }

    private static void setNullableInt(PreparedStatement ps, int index, @Nullable Integer value) throws SQLException {
        if (value == null) ps.setNull(index, Types.INTEGER);
        else ps.setInt(index, value);
    }

    private static void setNullableLong(PreparedStatement ps, int index, @Nullable Long value) throws SQLException {
        if (value == null) ps.setNull(index, Types.BIGINT);
        else ps.setLong(index, value);
    }

    private static @Nullable Integer getNullableInt(ResultSet rs, String col) throws SQLException {
        int val = rs.getInt(col);
        return rs.wasNull() ? null : val;
    }

    private static @Nullable Long getNullableLong(ResultSet rs, String col) throws SQLException {
        long val = rs.getLong(col);
        return rs.wasNull() ? null : val;
    }

    @Override
    public void close() {
        // SQLite connections are opened per operation under writeLock for safe WAL concurrency
    }
}
