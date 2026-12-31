package com.diamondhouse.database;

import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.Bid;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.util.ItemSerializer;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.logging.Level;

/**
 * Universal Database Manager supporting both SQLite and MySQL backends.
 * ponytail: Pure JDBC implementation utilizes drivers already bundled in Paper/Spigot without external ORM dependencies.
 */
public class DatabaseManager {

    /**
     * Extra settlement SQL executed inside the same transaction as a listing
     * delete, so a crash can never leave "row gone but credit missing".
     */
    /**
     * Settlement callback that receives the authoritative top bid read from
     * {@code dh_bids} INSIDE the lock before the bid rows are deleted.
     */
    @FunctionalInterface
    public interface SettleWithBidOps {
        void apply(Connection conn, Bid dbTopBid) throws SQLException;
    }

    private static final long ANALYTICS_TTL_MS = 5_000L;
    private static final int MYSQL_POOL_SIZE = 8;

    private final Plugin plugin;
    private final String type; // SQLITE or MYSQL
    private final String url;
    private final String username;
    private final String password;
    private final BlockingQueue<Connection> mysqlPool;
    private volatile Connection sqliteConn;

    // Short-lived cache so stats GUIs / placeholders do not hammer the DB.
    private volatile Map<String, Object> analyticsCache;
    private volatile long analyticsCacheAt;

    public DatabaseManager(Plugin plugin) {
        this.plugin = plugin;
        String configuredType = plugin.getConfig().getString("database.type", "SQLITE");
        this.type = configuredType != null ? configuredType.toUpperCase().trim() : "SQLITE";

        if (this.type.equals("MYSQL")) {
            String host = plugin.getConfig().getString("database.mysql.host", "localhost");
            int port = plugin.getConfig().getInt("database.mysql.port", 3306);
            String db = plugin.getConfig().getString("database.mysql.database", "diamondhouse");
            boolean ssl = plugin.getConfig().getBoolean("database.mysql.ssl", false);
            this.url = "jdbc:mysql://" + host + ":" + port + "/" + db + "?useSSL=" + ssl + "&characterEncoding=utf8";
            this.username = plugin.getConfig().getString("database.mysql.username", "root");
            this.password = plugin.getConfig().getString("database.mysql.password", "");
            this.mysqlPool = new ArrayBlockingQueue<>(MYSQL_POOL_SIZE);
        } else {
            File dataFolder = new File(plugin.getDataFolder(), "data");
            if (!dataFolder.exists()) dataFolder.mkdirs();
            File dbFile = new File(dataFolder, plugin.getConfig().getString("database.sqlite.file", "diamondhouse.db"));
            this.url = "jdbc:sqlite:" + dbFile.getAbsolutePath();
            this.username = null;
            this.password = null;
            this.mysqlPool = null;
        }

        // Fail early with an actionable message instead of "No suitable driver" on first save.
        try {
            Class.forName(this.type.equals("MYSQL") ? "com.mysql.cj.jdbc.Driver" : "org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            plugin.getLogger().severe("JDBC driver for " + this.type + " is not on the classpath. " +
                    "The drivers are bundled into the plugin jar; rebuild the shaded jar " +
                    "(mvn package) or add the driver jar to your server.");
        }

        initTables();
    }

    /** Returns a borrowed connection wrapper that returns to the pool instead of tearing down TCP/files. */
    private Connection getConnection() throws SQLException {
        if (type.equals("MYSQL")) {
            Connection pooled = mysqlPool.poll();
            if (pooled != null) {
                try {
                    if (!pooled.isClosed() && pooled.isValid(2)) {
                        return wrapPooled(pooled, true);
                    }
                } catch (SQLException ignored) {
                    closeQuietly(pooled);
                }
            }
            Connection fresh = DriverManager.getConnection(url, username, password);
            return wrapPooled(fresh, true);
        }

        // SQLite: reuse a single connection (all DatabaseManager methods are synchronized)
        Connection current = sqliteConn;
        try {
            if (current != null && !current.isClosed()) {
                return wrapPooled(current, false);
            }
        } catch (SQLException ignored) {
            closeQuietly(current);
        }
        Connection fresh = DriverManager.getConnection(url);
        try (Statement stmt = fresh.createStatement()) {
            stmt.execute("PRAGMA busy_timeout=5000");
        } catch (SQLException ignored) {
            // Non-fatal if driver rejects pragma
        }
        sqliteConn = fresh;
        return wrapPooled(fresh, false);
    }

    /** Wraps a real JDBC connection so try-with-resources returns it to the pool without closing it. */
    private Connection wrapPooled(Connection real, boolean returnToMysqlPool) {
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("close".equals(method.getName())) {
                        try {
                            if (!real.isClosed() && !real.getAutoCommit()) {
                                real.setAutoCommit(true);
                            }
                        } catch (SQLException ignored) {}
                        if (returnToMysqlPool) {
                            if (!mysqlPool.offer(real)) {
                                closeQuietly(real);
                            }
                        }
                        return null;
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /** Closes all pooled MySQL connections or the reused SQLite connection (disable / reload). */
    public synchronized void close() {
        if (mysqlPool != null) {
            Connection conn;
            while ((conn = mysqlPool.poll()) != null) {
                closeQuietly(conn);
            }
        }
        if (sqliteConn != null) {
            closeQuietly(sqliteConn);
            sqliteConn = null;
        }
    }

    private static void closeQuietly(Connection conn) {
        if (conn == null) return;
        try {
            conn.close();
        } catch (SQLException ignored) {}
    }

    private void initTables() {
        String autoInc = type.equals("MYSQL") ? "AUTO_INCREMENT" : "AUTOINCREMENT";
        String[] tables = {
                "CREATE TABLE IF NOT EXISTS dh_listings (" +
                        "id VARCHAR(36) PRIMARY KEY, " +
                        "seller_uuid VARCHAR(36) NOT NULL, " +
                        "seller_name VARCHAR(64) NOT NULL, " +
                        "price INT NOT NULL, " +
                        "currency VARCHAR(16) NOT NULL, " +
                        "is_bid BOOLEAN NOT NULL, " +
                        "created_at BIGINT NOT NULL, " +
                        "expires_at BIGINT NOT NULL, " +
                        "item_base64 TEXT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS dh_bids (" +
                        "listing_id VARCHAR(36) NOT NULL, " +
                        "bidder_uuid VARCHAR(36) NOT NULL, " +
                        "bidder_name VARCHAR(64) NOT NULL, " +
                        "amount INT NOT NULL, " +
                        "timestamp BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS dh_accounts (" +
                        "player_uuid VARCHAR(36) PRIMARY KEY, " +
                        "unclaimed_diamonds INT NOT NULL, " +
                        "autosell_xp DOUBLE NOT NULL DEFAULT 0.0)",
                "CREATE TABLE IF NOT EXISTS dh_expired (" +
                        "id VARCHAR(36) PRIMARY KEY, " +
                        "player_uuid VARCHAR(36) NOT NULL, " +
                        "item_base64 TEXT NOT NULL, " +
                        "created_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS dh_bans (" +
                        "player_uuid VARCHAR(36) PRIMARY KEY, " +
                        "reason VARCHAR(255) NOT NULL)",
                "CREATE TABLE IF NOT EXISTS dh_transactions (" +
                        "id INTEGER PRIMARY KEY " + autoInc + ", " +
                        "timestamp BIGINT NOT NULL, " +
                        "action_type VARCHAR(32) NOT NULL, " +
                        "listing_id VARCHAR(36), " +
                        "seller_uuid VARCHAR(36), " +
                        "seller_name VARCHAR(64), " +
                        "buyer_uuid VARCHAR(36), " +
                        "buyer_name VARCHAR(64), " +
                        "item_name VARCHAR(128) NOT NULL, " +
                        "amount INT NOT NULL, " +
                        "price INT NOT NULL, " +
                        "currency VARCHAR(16) NOT NULL, " +
                        "tax_paid INT NOT NULL)"
        };

        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            if (!type.equals("MYSQL")) {
                try {
                    stmt.execute("PRAGMA journal_mode=WAL");
                } catch (SQLException ignored) {
                    // Continue with default journal mode if WAL is unavailable (e.g. read-only/network FS)
                }
            }
            // One failing table must not prevent the remaining tables from being created.
            for (String sql : tables) {
                try {
                    stmt.executeUpdate(sql);
                } catch (SQLException e) {
                    plugin.getLogger().log(Level.SEVERE, "Failed to create a database table (" + type + ")", e);
                }
            }
            ensureColumn(conn, "dh_accounts", "autosell_xp", "DOUBLE NOT NULL DEFAULT 0.0");
            migrateSchema(conn);
            createIndex(conn, "idx_dh_bids_listing", "dh_bids", "listing_id");
            createUniqueIndex(conn, "idx_dh_bids_unique", "dh_bids",
                    "listing_id, bidder_uuid, timestamp, amount");
            createIndex(conn, "idx_dh_transactions_seller", "dh_transactions", "seller_uuid");
            createIndex(conn, "idx_dh_transactions_buyer", "dh_transactions", "buyer_uuid");
            createIndex(conn, "idx_dh_transactions_time", "dh_transactions", "timestamp");
            createIndex(conn, "idx_dh_expired_player", "dh_expired", "player_uuid");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to initialize database tables (" + type + ")", e);
        }
    }

    /** Adds a column to an existing installation; a duplicate column is fine. */
    private void ensureColumn(Connection conn, String table, String column, String definition) {
        String sql = "ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition;
        try (Statement stmt = conn.createStatement()) {
            stmt.executeUpdate(sql);
        } catch (SQLException e) {
            boolean duplicate = e.getErrorCode() == 1060
                    || (e.getMessage() != null && e.getMessage().toLowerCase().contains("duplicate column"));
            if (!duplicate) {
                plugin.getLogger().log(Level.WARNING,
                        "Could not add column " + table + "." + column + ": " + e.getMessage());
            }
        }
    }

    private void createIndex(Connection conn, String name, String table, String column) {
        String sql = type.equals("MYSQL")
                ? "CREATE INDEX " + name + " ON " + table + "(" + column + ")"
                : "CREATE INDEX IF NOT EXISTS " + name + " ON " + table + "(" + column + ")";
        try (Statement stmt = conn.createStatement()) {
            stmt.executeUpdate(sql);
        } catch (SQLException e) {
            // MySQL has no IF NOT EXISTS for indexes; 1061 = duplicate key name.
            if (!type.equals("MYSQL") || e.getErrorCode() != 1061) {
                plugin.getLogger().log(Level.WARNING,
                        "Could not create index " + name + ": " + e.getMessage());
            }
        }
    }

    private void createUniqueIndex(Connection conn, String name, String table, String columns) {
        String sql = type.equals("MYSQL")
                ? "CREATE UNIQUE INDEX " + name + " ON " + table + "(" + columns + ")"
                : "CREATE UNIQUE INDEX IF NOT EXISTS " + name + " ON " + table + "(" + columns + ")";
        try (Statement stmt = conn.createStatement()) {
            stmt.executeUpdate(sql);
        } catch (SQLException e) {
            if (!type.equals("MYSQL") || e.getErrorCode() != 1061) {
                plugin.getLogger().log(Level.WARNING,
                        "Could not create unique index " + name + ": " + e.getMessage());
            }
        }
    }

    /** Raised when a database operation failed (as opposed to "row not found"). */
    public static class DatabaseException extends RuntimeException {
        public DatabaseException(String message, Throwable cause) { super(message, cause); }
    }

    /**
     * Versioned, idempotent schema upgrades. Every release appends a step and
     * bumps SCHEMA_VERSION; a step already applied is recorded and skipped, so an
     * old database is repaired exactly once and re-running is always safe.
     */
    private static final int SCHEMA_VERSION = 2;

    private void migrateSchema(Connection conn) throws SQLException {
        boolean hadSchemaTable = tableExists(conn, "dh_schema");
        try (Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS dh_schema (" +
                    "version INT PRIMARY KEY, applied_at BIGINT NOT NULL)");
        }

        int current = 0;
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT MAX(version) FROM dh_schema")) {
            if (rs.next()) current = rs.getInt(1);
        }
        if (current >= SCHEMA_VERSION) return;

        // A brand-new database has nothing to convert: stamp it instead of
        // replaying every historical upgrade on an empty schema. Anything else
        // (our own old version, or a database that predates dh_schema) migrates.
        boolean freshInstall = !hadSchemaTable
                && isEmpty(conn, "dh_accounts")
                && isEmpty(conn, "dh_listings")
                && isEmpty(conn, "dh_expired")
                && isEmpty(conn, "dh_transactions")
                && isEmpty(conn, "dh_bans");
        if (freshInstall) current = SCHEMA_VERSION;

        boolean autoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            if (!freshInstall) {
                for (int version = current + 1; version <= SCHEMA_VERSION; version++) {
                    applyMigration(conn, version);
                    try (PreparedStatement stmt = conn.prepareStatement(
                            "INSERT INTO dh_schema (version, applied_at) VALUES (?, ?)")) {
                        stmt.setInt(1, version);
                        stmt.setLong(2, System.currentTimeMillis());
                        stmt.executeUpdate();
                    }
                    plugin.getLogger().info("DiamondHouse database schema upgraded to v" + version + ".");
                }
            } else {
                try (PreparedStatement stmt = conn.prepareStatement(
                        "INSERT INTO dh_schema (version, applied_at) VALUES (?, ?)")) {
                    stmt.setInt(1, SCHEMA_VERSION);
                    stmt.setLong(2, System.currentTimeMillis());
                    stmt.executeUpdate();
                }
            }
            conn.commit();
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(autoCommit);
        }
    }

    private static boolean tableExists(Connection conn, String table) throws SQLException {
        java.sql.DatabaseMetaData meta = conn.getMetaData();
        String catalog = conn.getCatalog();
        for (String name : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
            try (ResultSet rs = meta.getTables(catalog, null, name, null)) {
                if (rs.next()) return true;
            }
        }
        return false;
    }

    private static boolean isEmpty(Connection conn, String table) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() && rs.getInt(1) == 0;
        } catch (SQLException missing) {
            return true;
        }
    }

    private void applyMigration(Connection conn, int version) throws SQLException {
        switch (version) {
            case 1 -> ensureColumn(conn, "dh_accounts", "autosell_xp", "DOUBLE NOT NULL DEFAULT 0.0");
            case 2 -> collapseLegacyCurrencies(conn);
            default -> { }
        }
    }

    private static boolean columnExists(Connection conn, String table, String column) throws SQLException {
        java.sql.DatabaseMetaData meta = conn.getMetaData();
        String catalog = conn.getCatalog();
        for (String name : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
            try (ResultSet rs = meta.getColumns(catalog, null, name, null)) {
                while (rs.next()) {
                    if (column.equalsIgnoreCase(rs.getString("COLUMN_NAME"))) return true;
                }
            }
        }
        return false;
    }

    /**
     * v2: the plugin is diamond-only. Any Netherite/Vault balance is converted
     * into diamonds at a documented rate instead of being silently dropped, and
     * legacy listing/audit currencies are normalised so old markets stay usable.
     * Fresh installs never had those columns, so nothing is created here.
     */
    private void collapseLegacyCurrencies(Connection conn) throws SQLException {
        boolean hasNetherite = columnExists(conn, "dh_accounts", "unclaimed_netherite");
        boolean hasVault = columnExists(conn, "dh_accounts", "unclaimed_vault");

        if (hasNetherite || hasVault) {
            int netheritePerDiamond = Math.max(1, plugin.getConfig().getInt(
                    "migration.netherite-ingots-per-diamond", 4));
            double vaultPerDiamond = Math.max(0.01, plugin.getConfig().getDouble(
                    "migration.vault-coins-per-diamond", 100.0));
            String nCol = hasNetherite ? "unclaimed_netherite" : "0";
            String vCol = hasVault ? "unclaimed_vault" : "0.0";

            List<Object[]> rows = new ArrayList<>();
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(
                         "SELECT player_uuid, " + nCol + " AS n, " + vCol + " AS v FROM dh_accounts")) {
                while (rs.next()) {
                    int netherite = rs.getInt("n");
                    double vault = rs.getDouble("v");
                    if (netherite > 0 || vault > 0) {
                        rows.add(new Object[]{rs.getString("player_uuid"), netherite, vault});
                    }
                }
            }
            for (Object[] row : rows) {
                int netherite = (Integer) row[1];
                double vault = (Double) row[2];
                int converted = netherite / netheritePerDiamond
                        + (int) Math.floor(vault / vaultPerDiamond);
                String sql = "UPDATE dh_accounts SET unclaimed_diamonds = unclaimed_diamonds + ?"
                        + (hasNetherite ? ", unclaimed_netherite = 0" : "")
                        + (hasVault ? ", unclaimed_vault = 0.0" : "")
                        + " WHERE player_uuid = ?";
                try (PreparedStatement upd = conn.prepareStatement(sql)) {
                    upd.setInt(1, converted);
                    upd.setString(2, (String) row[0]);
                    upd.executeUpdate();
                }
                if (converted > 0) {
                    plugin.getLogger().info("Migrated " + netherite + " netherite + " + vault
                            + " vault of " + row[0] + " into " + converted + " diamonds.");
                }
            }
        }

        try (Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("UPDATE dh_listings SET currency = 'DIAMOND' " +
                    "WHERE currency IS NOT NULL AND UPPER(currency) <> 'DIAMOND'");
            stmt.executeUpdate("UPDATE dh_transactions SET currency = 'DIAMOND' " +
                    "WHERE currency IS NOT NULL AND UPPER(currency) <> 'DIAMOND'");
        }
    }

    /** Thrown inside a SettleOps lambda to abort & roll back when the DB balance is insufficient. */
    public static class InsufficientFundsDbException extends SQLException {
        public InsufficientFundsDbException() { super("Insufficient database balance"); }
    }

    /**
     * Begins a write transaction. On SQLite this uses {@code BEGIN IMMEDIATE} so
     * two connections never deadlock upgrading SHARED → RESERVED locks (which
     * bypasses busy_timeout and immediately raises SQLITE_BUSY).
     */
    private void beginWriteTx(Connection conn) throws SQLException {
        if (type.equals("MYSQL")) {
            conn.setAutoCommit(false);
        } else {
            conn.setAutoCommit(true);
            try (Statement s = conn.createStatement()) {
                s.execute("BEGIN IMMEDIATE");
            }
        }
    }

    private void commitWriteTx(Connection conn) throws SQLException {
        if (type.equals("MYSQL")) {
            conn.commit();
        } else {
            try (Statement s = conn.createStatement()) {
                s.execute("COMMIT");
            }
        }
    }

    private void rollbackWriteTx(Connection conn) {
        try {
            if (type.equals("MYSQL")) {
                conn.rollback();
            } else {
                try (Statement s = conn.createStatement()) {
                    s.execute("ROLLBACK");
                }
            }
        } catch (SQLException ignored) {}
    }

    private void endWriteTx(Connection conn) {
        try {
            if (!conn.isClosed() && !conn.getAutoCommit()) {
                conn.setAutoCommit(true);
            }
        } catch (SQLException ignored) {}
    }

    private static boolean isBusyError(SQLException e) {
        if (e == null) return false;
        if (e.getErrorCode() == 5 || e.getErrorCode() == 6) return true; // SQLITE_BUSY / SQLITE_LOCKED
        String msg = e.getMessage();
        return msg != null && (msg.contains("SQLITE_BUSY") || msg.contains("database is locked"));
    }

    private static void sleepBackoff(int attempt) {
        try {
            Thread.sleep(Math.min(200L, 15L * (1L << Math.min(attempt, 4))));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    /** Atomically subtracts {@code amount} inside the running transaction iff sufficient funds exist. */
    public boolean debitAccount(Connection conn, UUID playerUuid, int amount) throws SQLException {
        if (amount <= 0) return true;
        try (PreparedStatement stmt = conn.prepareStatement(
                "UPDATE dh_accounts SET unclaimed_diamonds = unclaimed_diamonds - ? " +
                "WHERE player_uuid = ? AND unclaimed_diamonds >= ?")) {
            stmt.setInt(1, amount);
            stmt.setString(2, playerUuid.toString());
            stmt.setInt(3, amount);
            return stmt.executeUpdate() == 1;
        }
    }

    /** Atomically credits a player's virtual bank balance (used by /deposit and refund leftovers). */
    public synchronized boolean atomicCreditAccount(UUID playerUuid, int amount) {
        if (playerUuid == null || amount <= 0) return amount == 0;
        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);
                try {
                    creditAccount(conn, playerUuid, amount);
                    commitWriteTx(conn);
                    return true;
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error crediting account " + playerUuid, e);
                return false;
            }
        }
        return false;
    }

    /** Atomically debits a player's virtual bank balance iff sufficient funds exist (used by /withdraw). */
    public synchronized boolean atomicDebitAccount(UUID playerUuid, int amount) {
        if (playerUuid == null || amount <= 0) return amount == 0;
        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);
                try {
                    boolean ok = debitAccount(conn, playerUuid, amount);
                    if (!ok) {
                        rollbackWriteTx(conn);
                        return false;
                    }
                    commitWriteTx(conn);
                    return true;
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error debiting account " + playerUuid, e);
                return false;
            }
        }
        return false;
    }

    /** Atomically transfers virtual funds from sender to receiver (with optional audit row). */
    public synchronized boolean atomicTransfer(UUID senderUuid, int virtualDeduct,
                                                 UUID receiverUuid, int creditAmount,
                                                 TransactionRecord tx) {
        if (senderUuid == null || receiverUuid == null || creditAmount <= 0) return false;
        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);
                try {
                    if (virtualDeduct > 0 && !debitAccount(conn, senderUuid, virtualDeduct)) {
                        rollbackWriteTx(conn);
                        return false;
                    }
                    creditAccount(conn, receiverUuid, creditAmount);
                    if (tx != null) {
                        insertTransactionRow(conn, tx);
                        analyticsCache = null;
                    }
                    commitWriteTx(conn);
                    return true;
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error transferring funds", e);
                return false;
            }
        }
        return false;
    }

    public synchronized boolean saveListings(Collection<AuctionItem> items) {
        String insertListing = type.equals("MYSQL") ?
                "INSERT INTO dh_listings (id, seller_uuid, seller_name, price, currency, is_bid, created_at, expires_at, item_base64) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE expires_at = VALUES(expires_at), price = VALUES(price)" :
                "INSERT OR REPLACE INTO dh_listings (id, seller_uuid, seller_name, price, currency, is_bid, created_at, expires_at, item_base64) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

        String insertBidSql = type.equals("MYSQL")
                ? "INSERT IGNORE INTO dh_bids (listing_id, bidder_uuid, bidder_name, amount, timestamp) VALUES (?, ?, ?, ?, ?)"
                : "INSERT OR IGNORE INTO dh_bids (listing_id, bidder_uuid, bidder_name, amount, timestamp) VALUES (?, ?, ?, ?, ?)";

        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);

                try (PreparedStatement insertBid = conn.prepareStatement(insertBidSql);
                     PreparedStatement stmt = conn.prepareStatement(insertListing)) {

                    for (AuctionItem item : items) {
                        stmt.setString(1, item.getId().toString());
                        stmt.setString(2, item.getSellerUuid().toString());
                        stmt.setString(3, item.getSellerName());
                        stmt.setInt(4, item.getPrice());
                        stmt.setString(5, item.getCurrency().name());
                        stmt.setBoolean(6, item.isBIDAuction());
                        stmt.setLong(7, item.getCreatedAt());
                        stmt.setLong(8, item.getExpiresAt());
                        stmt.setString(9, ItemSerializer.toBase64(item.getItem()));
                        stmt.addBatch();

                        // Bids are append-only: the unique index ignores duplicates,
                        // so two servers never delete each other's bid history.
                        for (Bid b : item.getBidHistory()) {
                            insertBid.setString(1, item.getId().toString());
                            insertBid.setString(2, b.getBidderUuid().toString());
                            insertBid.setString(3, b.getBidderName());
                            insertBid.setInt(4, b.getAmount());
                            insertBid.setLong(5, b.getTimestamp());
                            insertBid.addBatch();
                        }
                    }

                    stmt.executeBatch();
                    insertBid.executeBatch();
                    commitWriteTx(conn);
                    return true;
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error saving listings", e);
                return false;
            }
        }
        return false;
    }

    public synchronized void deleteListing(UUID listingId) {
        atomicDeleteListing(listingId);
    }

    public synchronized boolean atomicDeleteListing(UUID listingId) {
        try {
            return atomicDeleteAndSettle(listingId, null);
        } catch (DatabaseException e) {
            return false;
        }
    }

    /** Result of an atomic cross-server bid transaction. */
    public enum BidDbResult {
        SUCCESS,
        NOT_FOUND,
        EXPIRED,
        RACE_LOST,
        INSUFFICIENT_FUNDS
    }

    /**
     * Atomically validates the auction state, deducts the bidder's virtual bank
     * portion (if any), inserts the new bid, extends expires_at, refunds the
     * previous high bidder, and writes the audit row in ONE database transaction.
     * Prevents double-refunds and lost bids under concurrent cross-server bidding
     * and eliminates crash windows between bid persistence and refunds.
     */
    public synchronized BidDbResult atomicPlaceBid(UUID listingId, Bid newBid, long newExpiresAt,
                                                   UUID expectedTopBidder, int expectedCurrentPrice,
                                                   double bidIncreasePercent,
                                                   UUID bidderUuid, int virtualDeduct,
                                                   TransactionRecord tx) {
        String lockSuffix = type.equals("MYSQL") ? " FOR UPDATE" : "";
        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);
                try {
                    // 1. Check listing exists and is not expired
                    int startPrice;
                    long dbExpiresAt;
                    boolean isBid;
                    try (PreparedStatement stmt = conn.prepareStatement(
                            "SELECT price, expires_at, is_bid FROM dh_listings WHERE id = ?" + lockSuffix)) {
                        stmt.setString(1, listingId.toString());
                        try (ResultSet rs = stmt.executeQuery()) {
                            if (!rs.next()) {
                                rollbackWriteTx(conn);
                                return BidDbResult.NOT_FOUND;
                            }
                            startPrice = rs.getInt("price");
                            dbExpiresAt = rs.getLong("expires_at");
                            isBid = rs.getBoolean("is_bid");
                        }
                    }
                    if (!isBid) {
                        rollbackWriteTx(conn);
                        return BidDbResult.NOT_FOUND;
                    }
                    long now = System.currentTimeMillis();
                    if (now >= dbExpiresAt) {
                        rollbackWriteTx(conn);
                        return BidDbResult.EXPIRED;
                    }

                    // 2. Check current top bid in DB matches the caller's view
                    UUID dbTopBidder = null;
                    int dbTopAmount = 0;
                    boolean hasBids = false;
                    try (PreparedStatement stmt = conn.prepareStatement(
                            "SELECT bidder_uuid, amount FROM dh_bids WHERE listing_id = ? " +
                            "ORDER BY amount DESC, timestamp DESC LIMIT 1")) {
                        stmt.setString(1, listingId.toString());
                        try (ResultSet rs = stmt.executeQuery()) {
                            if (rs.next()) {
                                hasBids = true;
                                dbTopBidder = UUID.fromString(rs.getString("bidder_uuid"));
                                dbTopAmount = rs.getInt("amount");
                            }
                        }
                    }

                    boolean sameTop = Objects.equals(expectedTopBidder, dbTopBidder)
                            && (!hasBids || expectedCurrentPrice == dbTopAmount);
                    if (!sameTop) {
                        rollbackWriteTx(conn);
                        return BidDbResult.RACE_LOST;
                    }

                    int minRequired;
                    if (!hasBids) {
                        minRequired = startPrice;
                    } else {
                        long inc = Math.max(1L, (long) Math.ceil(dbTopAmount * (bidIncreasePercent / 100.0)));
                        minRequired = (int) Math.min(Integer.MAX_VALUE, (long) dbTopAmount + inc);
                    }
                    if (newBid.getAmount() < minRequired) {
                        rollbackWriteTx(conn);
                        return BidDbResult.RACE_LOST;
                    }

                    // 3. Atomically deduct bidder's virtual bank portion (if any)
                    if (virtualDeduct > 0 && !debitAccount(conn, bidderUuid, virtualDeduct)) {
                        rollbackWriteTx(conn);
                        return BidDbResult.INSUFFICIENT_FUNDS;
                    }

                    // 4. Insert the new bid and update anti-snipe expiry
                    long finalExpiry = Math.max(dbExpiresAt, newExpiresAt);
                    String insertBidSql = type.equals("MYSQL")
                            ? "INSERT IGNORE INTO dh_bids (listing_id, bidder_uuid, bidder_name, amount, timestamp) VALUES (?, ?, ?, ?, ?)"
                            : "INSERT OR IGNORE INTO dh_bids (listing_id, bidder_uuid, bidder_name, amount, timestamp) VALUES (?, ?, ?, ?, ?)";
                    try (PreparedStatement stmt = conn.prepareStatement(insertBidSql)) {
                        stmt.setString(1, listingId.toString());
                        stmt.setString(2, newBid.getBidderUuid().toString());
                        stmt.setString(3, newBid.getBidderName());
                        stmt.setInt(4, newBid.getAmount());
                        stmt.setLong(5, newBid.getTimestamp());
                        if (stmt.executeUpdate() == 0) {
                            rollbackWriteTx(conn);
                            return BidDbResult.RACE_LOST;
                        }
                    }

                    if (finalExpiry != dbExpiresAt) {
                        try (PreparedStatement stmt = conn.prepareStatement(
                                "UPDATE dh_listings SET expires_at = ? WHERE id = ?")) {
                            stmt.setLong(1, finalExpiry);
                            stmt.setString(2, listingId.toString());
                            stmt.executeUpdate();
                        }
                    }

                    // 5. Refund the previous high bidder inside the same transaction
                    if (dbTopBidder != null && dbTopAmount > 0) {
                        creditAccount(conn, dbTopBidder, dbTopAmount);
                    }

                    // 6. Audit row
                    if (tx != null) {
                        insertTransactionRow(conn, tx);
                        analyticsCache = null;
                    }

                    commitWriteTx(conn);
                    return BidDbResult.SUCCESS;
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error during atomic bid on " + listingId, e);
                throw new DatabaseException("Database error during atomic bid on " + listingId, e);
            }
        }
        throw new DatabaseException("Database busy during atomic bid on " + listingId, null);
    }

    /** Atomically credits a TradeShop owner and logs the sale in one transaction. */
    public synchronized boolean settleTradeShopSale(UUID ownerUuid, int price, TransactionRecord tx) {
        if (ownerUuid == null || price < 0) return false;
        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);
                try {
                    if (price > 0) {
                        creditAccount(conn, ownerUuid, price);
                    }
                    if (tx != null) {
                        insertTransactionRow(conn, tx);
                        analyticsCache = null;
                    }
                    commitWriteTx(conn);
                    return true;
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error settling trade shop sale", e);
                return false;
            }
        }
        return false;
    }

    /**
     * Atomically claims a listing for exactly one caller: the DELETE decides the
     * winner (rows==1), and any settlement SQL runs in the SAME transaction so a
     * crash can never delete the row without applying its settlement (or vice
     * versa). Listing row + bid rows + settlement + audit log commit together.
     */
    public synchronized boolean atomicDeleteAndSettle(UUID listingId, SettleWithBidOps settle) {
        String sql = "DELETE FROM dh_listings WHERE id = ?";
        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);
                try {
                    // Read authoritative top bid BEFORE deleting dh_bids so a stale node
                    // can never refund/settle an outdated bidder or price.
                    Bid dbTopBid = null;
                    try (PreparedStatement bidStmt = conn.prepareStatement(
                            "SELECT bidder_uuid, bidder_name, amount, timestamp FROM dh_bids " +
                            "WHERE listing_id = ? ORDER BY amount DESC, timestamp DESC LIMIT 1")) {
                        bidStmt.setString(1, listingId.toString());
                        try (ResultSet brs = bidStmt.executeQuery()) {
                            if (brs.next()) {
                                dbTopBid = new Bid(
                                        UUID.fromString(brs.getString("bidder_uuid")),
                                        brs.getString("bidder_name"),
                                        brs.getInt("amount"),
                                        brs.getLong("timestamp"));
                            }
                        }
                    }

                    int rows;
                    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                        stmt.setString(1, listingId.toString());
                        rows = stmt.executeUpdate();
                    }
                    if (rows == 0) {
                        rollbackWriteTx(conn);
                        return false;
                    }
                    try (PreparedStatement stmt2 = conn.prepareStatement("DELETE FROM dh_bids WHERE listing_id = ?")) {
                        stmt2.setString(1, listingId.toString());
                        stmt2.executeUpdate();
                    }
                    if (settle != null) {
                        settle.apply(conn, dbTopBid);
                    }
                    commitWriteTx(conn);
                    return true;
                } catch (InsufficientFundsDbException ife) {
                    rollbackWriteTx(conn);
                    throw ife;
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }
            } catch (InsufficientFundsDbException ife) {
                throw new DatabaseException("Insufficient database balance for " + listingId, ife);
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error during atomic delete of " + listingId, e);
                throw new DatabaseException("Database error during atomic delete of " + listingId, e);
            }
        }
        throw new DatabaseException("Database busy during atomic delete of " + listingId, null);
    }

    /**
     * Credits a player's collection balance in the running settlement transaction.
     * INSERTs the account when missing and ADDS to it when present.
     */
    public void creditAccount(Connection conn, UUID playerUuid, int amount) throws SQLException {
        if (amount == 0) return;

        String sql = type.equals("MYSQL") ?
                "INSERT INTO dh_accounts (player_uuid, unclaimed_diamonds) " +
                "VALUES (?, ?) ON DUPLICATE KEY UPDATE " +
                "unclaimed_diamonds = unclaimed_diamonds + VALUES(unclaimed_diamonds)" :
                "INSERT INTO dh_accounts (player_uuid, unclaimed_diamonds) " +
                "VALUES (?, ?) ON CONFLICT(player_uuid) DO UPDATE SET " +
                "unclaimed_diamonds = unclaimed_diamonds + excluded.unclaimed_diamonds";

        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, playerUuid.toString());
            stmt.setInt(2, amount);
            stmt.executeUpdate();
        }
    }

    /**
     * Stores an item into a player's claim box inside the running settlement
     * transaction and returns the entry so memory can adopt the same row id.
     */
    public AccountData.ExpiredEntry insertExpiredItem(Connection conn, UUID playerUuid, ItemStack item)
            throws SQLException {
        if (item == null) return null;
        AccountData.ExpiredEntry entry = new AccountData.ExpiredEntry(
                UUID.randomUUID(), item, System.currentTimeMillis());
        try (PreparedStatement stmt = conn.prepareStatement(
                "INSERT INTO dh_expired (id, player_uuid, item_base64, created_at) VALUES (?, ?, ?, ?)")) {
            stmt.setString(1, entry.getId().toString());
            stmt.setString(2, playerUuid.toString());
            stmt.setString(3, ItemSerializer.toBase64(entry.getItem()));
            stmt.setLong(4, entry.getCreatedAt());
            stmt.executeUpdate();
        }
        return entry;
    }

    /** Writes an audit row inside the running settlement transaction. */
    public void insertTransaction(Connection conn, TransactionRecord r) throws SQLException {
        insertTransactionRow(conn, r);
        analyticsCache = null;
    }

    private void insertTransactionRow(Connection conn, TransactionRecord r) throws SQLException {
        String sql = "INSERT INTO dh_transactions " +
                "(timestamp, action_type, listing_id, seller_uuid, seller_name, buyer_uuid, buyer_name, item_name, amount, price, currency, tax_paid) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, r.getTimestamp());
            stmt.setString(2, r.getActionType());
            stmt.setString(3, r.getListingId() != null ? r.getListingId().toString() : null);
            stmt.setString(4, r.getSellerUuid() != null ? r.getSellerUuid().toString() : null);
            stmt.setString(5, r.getSellerName());
            stmt.setString(6, r.getBuyerUuid() != null ? r.getBuyerUuid().toString() : null);
            stmt.setString(7, r.getBuyerName());
            stmt.setString(8, r.getItemName());
            stmt.setInt(9, r.getAmount());
            stmt.setInt(10, r.getPrice());
            stmt.setString(11, r.getCurrency().name());
            stmt.setInt(12, r.getTaxPaid());
            stmt.executeUpdate();
        }
    }

    public synchronized AuctionItem loadListing(UUID listingId) {
        String sql = "SELECT * FROM dh_listings WHERE id = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, listingId.toString());
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    UUID id = UUID.fromString(rs.getString("id"));
                    UUID sellerUuid = UUID.fromString(rs.getString("seller_uuid"));
                    String sellerName = rs.getString("seller_name");
                    int price = rs.getInt("price");
                    CurrencyType currency = CurrencyType.fromString(rs.getString("currency"));
                    boolean isBid = rs.getBoolean("is_bid");
                    long createdAt = rs.getLong("created_at");
                    long expiresAt = rs.getLong("expires_at");
                    ItemStack item = ItemSerializer.fromBase64(rs.getString("item_base64"));
                    if (item != null) {
                        AuctionItem ai = new AuctionItem(id, sellerUuid, sellerName, price, item, createdAt, expiresAt, isBid, currency);
                        try (PreparedStatement bStmt = conn.prepareStatement("SELECT * FROM dh_bids WHERE listing_id = ? ORDER BY timestamp ASC")) {
                            bStmt.setString(1, id.toString());
                            try (ResultSet bRs = bStmt.executeQuery()) {
                                while (bRs.next()) {
                                    UUID bUuid = UUID.fromString(bRs.getString("bidder_uuid"));
                                    String bName = bRs.getString("bidder_name");
                                    int bAmount = bRs.getInt("amount");
                                    long bTime = bRs.getLong("timestamp");
                                    ai.loadHistoricalBid(new Bid(bUuid, bName, bAmount, bTime));
                                }
                            }
                        }
                        return ai;
                    }
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Database error loading listing " + listingId, e);
        }
        return null;
    }

    public synchronized Map<UUID, AuctionItem> loadAllListings() {
        Map<UUID, AuctionItem> loaded = loadAllListingsOrNull();
        return loaded != null ? loaded : new HashMap<>();
    }

    /**
     * Loads every listing, or returns null when the database could not be read.
     * A single malformed row is skipped instead of aborting the whole market.
     */
    public synchronized Map<UUID, AuctionItem> loadAllListingsOrNull() {
        Map<UUID, AuctionItem> result = new HashMap<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM dh_listings")) {

            while (rs.next()) {
                try {
                    UUID id = UUID.fromString(rs.getString("id"));
                    UUID sellerUuid = UUID.fromString(rs.getString("seller_uuid"));
                    String sellerName = rs.getString("seller_name");
                    int price = rs.getInt("price");
                    CurrencyType currency = CurrencyType.fromString(rs.getString("currency"));
                    boolean isBid = rs.getBoolean("is_bid");
                    long createdAt = rs.getLong("created_at");
                    long expiresAt = rs.getLong("expires_at");
                    ItemStack item = ItemSerializer.fromBase64(rs.getString("item_base64"));

                    if (item != null) {
                        AuctionItem auctionItem = new AuctionItem(id, sellerUuid, sellerName, price, item,
                                createdAt, expiresAt, isBid, currency);
                        result.put(id, auctionItem);
                    }
                } catch (Exception rowError) {
                    plugin.getLogger().warning("Skipping corrupt listing row: " + rowError.getMessage());
                }
            }

            // Load bids for listings
            try (Statement bidStmt = conn.createStatement();
                 ResultSet bidRs = bidStmt.executeQuery("SELECT * FROM dh_bids ORDER BY timestamp ASC")) {
                while (bidRs.next()) {
                    try {
                        UUID listingId = UUID.fromString(bidRs.getString("listing_id"));
                        AuctionItem ai = result.get(listingId);
                        if (ai != null) {
                            UUID bUuid = UUID.fromString(bidRs.getString("bidder_uuid"));
                            String bName = bidRs.getString("bidder_name");
                            int bAmount = bidRs.getInt("amount");
                            long bTime = bidRs.getLong("timestamp");
                            ai.loadHistoricalBid(new Bid(bUuid, bName, bAmount, bTime));
                        }
                    } catch (Exception rowError) {
                        plugin.getLogger().warning("Skipping corrupt bid row: " + rowError.getMessage());
                    }
                }
            }
            return result;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Database error loading listings", e);
            return null;
        }
    }

    /**
     * Persists only pending changes: balances use SQL increments (never an
     * absolute snapshot) and claim-box items are inserted/deleted by row id.
     * On a shared database this cannot overwrite another server's credit or
     * wipe another server's collected items.
     */
    public synchronized boolean saveAccounts(Collection<AccountData> accounts) {
        String upsert = type.equals("MYSQL") ?
                "INSERT INTO dh_accounts (player_uuid, unclaimed_diamonds, autosell_xp) " +
                "VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE " +
                "unclaimed_diamonds = GREATEST(0, unclaimed_diamonds + VALUES(unclaimed_diamonds)), " +
                "autosell_xp = GREATEST(0.0, autosell_xp + VALUES(autosell_xp))" :
                "INSERT INTO dh_accounts (player_uuid, unclaimed_diamonds, autosell_xp) " +
                "VALUES (?, ?, ?) ON CONFLICT(player_uuid) DO UPDATE SET " +
                "unclaimed_diamonds = MAX(0, unclaimed_diamonds + excluded.unclaimed_diamonds), " +
                "autosell_xp = MAX(0.0, autosell_xp + excluded.autosell_xp)";

        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);
                java.util.List<Map.Entry<AccountData, AccountData.PendingSnapshot>> written = new ArrayList<>();
                try (PreparedStatement stmt = conn.prepareStatement(upsert);
                     PreparedStatement insExpired = conn.prepareStatement(
                             "INSERT INTO dh_expired (id, player_uuid, item_base64, created_at) VALUES (?, ?, ?, ?)");
                     PreparedStatement delExpired = conn.prepareStatement(
                             "DELETE FROM dh_expired WHERE id = ? AND player_uuid = ?")) {

                    for (AccountData acc : accounts) {
                        AccountData.PendingSnapshot snap = acc.snapshotPending();
                        if (snap.isEmpty()) continue;

                        if (snap.getDiamonds() != 0 || snap.getAutoSellXp() != 0.0) {
                            stmt.setString(1, acc.getPlayerUuid().toString());
                            stmt.setInt(2, snap.getDiamonds());
                            stmt.setDouble(3, snap.getAutoSellXp());
                            stmt.addBatch();
                        }

                        for (AccountData.ExpiredEntry entry : snap.getAdds()) {
                            insExpired.setString(1, entry.getId().toString());
                            insExpired.setString(2, acc.getPlayerUuid().toString());
                            insExpired.setString(3, ItemSerializer.toBase64(entry.getItem()));
                            insExpired.setLong(4, entry.getCreatedAt());
                            insExpired.addBatch();
                        }

                        for (UUID id : snap.getRemoves()) {
                            delExpired.setString(1, id.toString());
                            delExpired.setString(2, acc.getPlayerUuid().toString());
                            delExpired.addBatch();
                        }

                        written.add(new AbstractMap.SimpleImmutableEntry<>(acc, snap));
                    }

                    stmt.executeBatch();
                    insExpired.executeBatch();
                    delExpired.executeBatch();
                    commitWriteTx(conn);
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }

                for (Map.Entry<AccountData, AccountData.PendingSnapshot> entry : written) {
                    entry.getKey().markPersisted(entry.getValue());
                }
                return true;
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error saving accounts", e);
                return false;
            }
        }
        return false;
    }

    public synchronized Map<UUID, AccountData> loadAllAccounts() {
        Map<UUID, AccountData> loaded = loadAllAccountsOrNull();
        return loaded != null ? loaded : new HashMap<>();
    }

    /**
     * Loads every account, or returns null when the database could not be read.
     * Callers must not replace live state with an empty map in that case.
     */
    public synchronized Map<UUID, AccountData> loadAllAccountsOrNull() {
        Map<UUID, AccountData> result = new HashMap<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM dh_accounts")) {

            Map<UUID, Object[]> balances = new HashMap<>();
            while (rs.next()) {
                try {
                    UUID playerUuid = UUID.fromString(rs.getString("player_uuid"));
                    balances.put(playerUuid, new Object[]{
                            rs.getInt("unclaimed_diamonds"),
                            getDoubleSafe(rs, "autosell_xp")});
                } catch (Exception rowError) {
                    plugin.getLogger().warning("Skipping corrupt account row: " + rowError.getMessage());
                }
            }

            Map<UUID, List<AccountData.ExpiredEntry>> expired = new HashMap<>();
            try (Statement expStmt = conn.createStatement();
                 ResultSet expRs = expStmt.executeQuery(
                         "SELECT id, player_uuid, item_base64, created_at FROM dh_expired")) {
                while (expRs.next()) {
                    try {
                        UUID pUuid = UUID.fromString(expRs.getString("player_uuid"));
                        UUID entryId = UUID.fromString(expRs.getString("id"));
                        ItemStack is = ItemSerializer.fromBase64(expRs.getString("item_base64"));
                        if (is != null) {
                            expired.computeIfAbsent(pUuid, k -> new ArrayList<>())
                                    .add(new AccountData.ExpiredEntry(entryId, is, expRs.getLong("created_at")));
                        }
                    } catch (Exception rowError) {
                        plugin.getLogger().warning("Skipping corrupt expired item row: " + rowError.getMessage());
                    }
                }
            }

            Set<UUID> all = new HashSet<>(balances.keySet());
            all.addAll(expired.keySet());
            for (UUID uuid : all) {
                Object[] b = balances.getOrDefault(uuid, new Object[]{0, 0.0});
                result.put(uuid, AccountData.fromDatabase(uuid, (Integer) b[0],
                        (Double) b[1], expired.getOrDefault(uuid, Collections.emptyList())));
            }
            return result;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Database error loading accounts", e);
            return null;
        }
    }

    /** Sets the diamond balance to an absolute value (admin set/reset). */
    public synchronized boolean setAccountCurrency(UUID playerUuid, CurrencyType currency, int amount) {
        if (playerUuid == null) return false;
        int value = Math.max(0, amount);
        String sql = type.equals("MYSQL")
                ? "INSERT INTO dh_accounts (player_uuid, unclaimed_diamonds) " +
                  "VALUES (?, ?) ON DUPLICATE KEY UPDATE unclaimed_diamonds = VALUES(unclaimed_diamonds)"
                : "INSERT INTO dh_accounts (player_uuid, unclaimed_diamonds) " +
                  "VALUES (?, ?) ON CONFLICT(player_uuid) DO UPDATE SET unclaimed_diamonds = excluded.unclaimed_diamonds";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, playerUuid.toString());
            stmt.setInt(2, value);
            stmt.executeUpdate();
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to set account balance", e);
            return false;
        }
    }

    private static double getDoubleSafe(ResultSet rs, String column) {
        try {
            return rs.getDouble(column);
        } catch (SQLException e) {
            return 0.0;
        }
    }

    /** Result of an atomic auto-sell XP conversion. */
    public record AutoSellXpResult(int diamonds, double totalXp) {}

    /**
     * Atomically adds XP to the lifetime total and credits every full
     * xp-per-diamond boundary to unclaimed_diamonds in the same row update.
     * Returns null when the database could not be written.
     */
    public synchronized AutoSellXpResult addAutoSellXp(UUID playerUuid, double xp, int perDiamond) {
        if (playerUuid == null || xp <= 0) return new AutoSellXpResult(0, 0);
        int threshold = Math.max(1, perDiamond);

        String insert = type.equals("MYSQL")
                ? "INSERT IGNORE INTO dh_accounts (player_uuid, unclaimed_diamonds, autosell_xp) " +
                  "VALUES (?, 0, 0)"
                : "INSERT OR IGNORE INTO dh_accounts (player_uuid, unclaimed_diamonds, autosell_xp) " +
                  "VALUES (?, 0, 0)";
        String select = "SELECT autosell_xp FROM dh_accounts WHERE player_uuid = ?"
                + (type.equals("MYSQL") ? " FOR UPDATE" : "");
        String update = "UPDATE dh_accounts SET autosell_xp = ?, unclaimed_diamonds = unclaimed_diamonds + ? " +
                "WHERE player_uuid = ?";

        for (int attempt = 0; attempt < 8; attempt++) {
            try (Connection conn = getConnection()) {
                beginWriteTx(conn);
                try {
                    try (PreparedStatement stmt = conn.prepareStatement(insert)) {
                        stmt.setString(1, playerUuid.toString());
                        stmt.executeUpdate();
                    }

                    double before;
                    try (PreparedStatement stmt = conn.prepareStatement(select)) {
                        stmt.setString(1, playerUuid.toString());
                        try (ResultSet rs = stmt.executeQuery()) {
                            if (!rs.next()) {
                                rollbackWriteTx(conn);
                                return null;
                            }
                            before = rs.getDouble("autosell_xp");
                        }
                    }

                    double after = before + xp;
                    int diamonds = (int) Math.floor((after + 1e-6) / threshold)
                            - (int) Math.floor((before + 1e-6) / threshold);
                    if (diamonds < 0) diamonds = 0;

                    try (PreparedStatement stmt = conn.prepareStatement(update)) {
                        stmt.setDouble(1, after);
                        stmt.setInt(2, diamonds);
                        stmt.setString(3, playerUuid.toString());
                        stmt.executeUpdate();
                    }

                    commitWriteTx(conn);
                    return new AutoSellXpResult(diamonds, after);
                } catch (SQLException ex) {
                    rollbackWriteTx(conn);
                    throw ex;
                } finally {
                    endWriteTx(conn);
                }
            } catch (SQLException e) {
                if (!type.equals("MYSQL") && isBusyError(e) && attempt < 7) {
                    sleepBackoff(attempt);
                    continue;
                }
                plugin.getLogger().log(Level.SEVERE, "Database error during auto-sell", e);
                return null;
            }
        }
        return null;
    }

    /** Loads network-wide bans, or null when the database could not be read. */
    public synchronized Map<UUID, String> loadAllBansOrNull() {
        Map<UUID, String> result = new HashMap<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT player_uuid, reason FROM dh_bans")) {
            while (rs.next()) {
                try {
                    result.put(UUID.fromString(rs.getString("player_uuid")),
                            rs.getString("reason"));
                } catch (Exception rowError) {
                    plugin.getLogger().warning("Skipping corrupt ban row: " + rowError.getMessage());
                }
            }
            return result;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Database error loading bans", e);
            return null;
        }
    }

    public synchronized boolean saveBan(UUID playerUuid, String reason) {
        if (playerUuid == null) return false;
        String sql = type.equals("MYSQL")
                ? "INSERT INTO dh_bans (player_uuid, reason) VALUES (?, ?) " +
                  "ON DUPLICATE KEY UPDATE reason = VALUES(reason)"
                : "INSERT INTO dh_bans (player_uuid, reason) VALUES (?, ?) " +
                  "ON CONFLICT(player_uuid) DO UPDATE SET reason = excluded.reason";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, playerUuid.toString());
            stmt.setString(2, reason != null ? reason : "No reason specified");
            stmt.executeUpdate();
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to persist ban", e);
            return false;
        }
    }

    public synchronized boolean deleteBan(UUID playerUuid) {
        if (playerUuid == null) return false;
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                     "DELETE FROM dh_bans WHERE player_uuid = ?")) {
            stmt.setString(1, playerUuid.toString());
            stmt.executeUpdate();
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to remove ban", e);
            return false;
        }
    }

    public synchronized void recordTransaction(TransactionRecord r) {
        try (Connection conn = getConnection()) {
            insertTransactionRow(conn, r);
            analyticsCache = null;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to record transaction log", e);
        }
    }

    public synchronized List<TransactionRecord> getTransactions(UUID playerUuid, int limit) {
        List<TransactionRecord> list = new ArrayList<>();
        String sql = (playerUuid != null) ?
                "SELECT * FROM dh_transactions WHERE seller_uuid = ? OR buyer_uuid = ? ORDER BY timestamp DESC LIMIT ?" :
                "SELECT * FROM dh_transactions ORDER BY timestamp DESC LIMIT ?";

        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            if (playerUuid != null) {
                stmt.setString(1, playerUuid.toString());
                stmt.setString(2, playerUuid.toString());
                stmt.setInt(3, limit);
            } else {
                stmt.setInt(1, limit);
            }

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long id = rs.getLong("id");
                    long time = rs.getLong("timestamp");
                    String action = rs.getString("action_type");
                    String lId = rs.getString("listing_id");
                    UUID listingId = lId != null ? UUID.fromString(lId) : null;
                    String sUuid = rs.getString("seller_uuid");
                    UUID sellerUuid = sUuid != null ? UUID.fromString(sUuid) : null;
                    String sName = rs.getString("seller_name");
                    String bUuid = rs.getString("buyer_uuid");
                    UUID buyerUuid = bUuid != null ? UUID.fromString(bUuid) : null;
                    String bName = rs.getString("buyer_name");
                    String itemName = rs.getString("item_name");
                    int amount = rs.getInt("amount");
                    int price = rs.getInt("price");
                    CurrencyType cur = CurrencyType.fromString(rs.getString("currency"));
                    int tax = rs.getInt("tax_paid");

                    list.add(new TransactionRecord(id, time, action, listingId, sellerUuid, sName, buyerUuid, bName, itemName, amount, price, cur, tax));
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to query transactions", e);
        }
        return list;
    }

    public synchronized Map<String, Object> getMarketAnalytics() {
        // TTL cache: stats GUIs and placeholders can re-render freely without a
        // blocking query on the main thread every single time.
        Map<String, Object> cached = analyticsCache;
        if (cached != null && System.currentTimeMillis() - analyticsCacheAt < ANALYTICS_TTL_MS) {
            return cached;
        }

        Map<String, Object> stats = new HashMap<>();
        stats.put("total_volume", 0L);
        stats.put("total_sales", 0);
        stats.put("total_tax", 0L);
        stats.put("average_price", 0.0);

        String sql = "SELECT COUNT(*) as sales_count, SUM(price) as total_volume, SUM(tax_paid) as total_tax, AVG(price) as avg_price " +
                "FROM dh_transactions WHERE action_type IN ('BUY', 'AUCTION_WON')";

        try (Connection conn = getConnection(); Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next()) {
                int count = rs.getInt("sales_count");
                long vol = rs.getLong("total_volume");
                long tax = rs.getLong("total_tax");
                double avg = rs.getDouble("avg_price");

                stats.put("total_sales", count);
                stats.put("total_volume", vol);
                stats.put("total_tax", tax);
                stats.put("average_price", count > 0 ? avg : 0.0);
            }
            analyticsCache = stats;
            analyticsCacheAt = System.currentTimeMillis();
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to fetch market analytics", e);
        }
        return stats;
    }
}
