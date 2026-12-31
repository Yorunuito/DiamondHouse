package com.diamondhouse;

import com.diamondhouse.config.Messages;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.database.DatabaseManager;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.hooks.LuckPermsHook;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.storage.StorageManager;
import com.diamondhouse.util.DiscordWebhook;
import com.diamondhouse.util.ItemSerializer;
import com.diamondhouse.util.SchedulerUtil;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.ArrayList;
import java.lang.reflect.Proxy;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class DiamondHouseEnterpriseTest {

    private File tempDir;
    private Plugin plugin;

    @BeforeEach
    public void setUp() {
        tempDir = new File("target/test-enterprise-" + UUID.randomUUID());
        tempDir.mkdirs();
        TestPluginHarness.setupMockServer();

        YamlConfiguration config = new YamlConfiguration();
        config.set("database.type", "SQLITE");
        config.set("database.sqlite.file", "test.db");
        config.set("economy.diamonds-per-block", 9);
        config.set("economy.sales-tax-percent", 5.0);

        plugin = (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(),
                new Class<?>[]{Plugin.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getDataFolder": return tempDir;
                        case "getConfig": return config;
                        case "getLogger": return java.util.logging.Logger.getLogger("Test");
                        default: return null;
                    }
                }
        );
    }

    @Test
    @DisplayName("Enterprise: 100% Lossless Item Serialization to/from Base64")
    public void testItemSerializerFidelity() {
        ItemStack item = new ItemStack(Material.NETHERITE_SWORD, 3);

        String base64 = ItemSerializer.toBase64(item);
        assertNotNull(base64);
        assertFalse(base64.isEmpty());

        ItemStack restored = ItemSerializer.fromBase64(base64);
        assertNotNull(restored);
        assertEquals(Material.NETHERITE_SWORD, restored.getType());
        assertEquals(3, restored.getAmount());
    }

    @Test
    @DisplayName("Enterprise: SQLite Database CRUD, Transactions & Market Analytics")
    public void testDatabaseManagerSQLite() {
        DatabaseManager db = new DatabaseManager(plugin);

        UUID listingId = UUID.randomUUID();
        UUID sellerUuid = UUID.randomUUID();
        ItemStack diamondSword = new ItemStack(Material.DIAMOND_SWORD);

        AuctionItem item = new AuctionItem(listingId, sellerUuid, "Merchant", 100, diamondSword,
                System.currentTimeMillis(), System.currentTimeMillis() + 100000L, false, CurrencyType.DIAMOND);

        db.saveListings(Collections.singletonList(item));

        Map<UUID, AuctionItem> loaded = db.loadAllListings();
        assertEquals(1, loaded.size());
        AuctionItem retrieved = loaded.get(listingId);
        assertNotNull(retrieved);
        assertEquals(100, retrieved.getPrice());
        assertEquals("Merchant", retrieved.getSellerName());
        assertEquals(CurrencyType.DIAMOND, retrieved.getCurrency());

        AccountData acc = new AccountData(sellerUuid, 50, Arrays.asList(new ItemStack(Material.GOLDEN_APPLE)));
        db.saveAccounts(Collections.singletonList(acc));

        Map<UUID, AccountData> loadedAccounts = db.loadAllAccounts();
        assertEquals(1, loadedAccounts.size());
        AccountData retrievedAcc = loadedAccounts.get(sellerUuid);
        assertNotNull(retrievedAcc);
        assertEquals(50, retrievedAcc.getUnclaimedDiamonds());
        assertEquals(1, retrievedAcc.getExpiredCount());

        TransactionRecord tx = new TransactionRecord(0, System.currentTimeMillis(), "BUY",
                listingId, sellerUuid, "Merchant", UUID.randomUUID(), "Buyer",
                "Diamond Sword", 1, 100, CurrencyType.DIAMOND, 5);
        db.recordTransaction(tx);

        List<TransactionRecord> history = db.getTransactions(sellerUuid, 10);
        assertEquals(1, history.size());
        assertEquals("BUY", history.get(0).getActionType());
        assertEquals(100, history.get(0).getPrice());
        assertEquals(5, history.get(0).getTaxPaid());

        Map<String, Object> stats = db.getMarketAnalytics();
        assertEquals(1, ((Number) stats.get("total_sales")).intValue());
        assertEquals(100L, ((Number) stats.get("total_volume")).longValue());
        assertEquals(5L, ((Number) stats.get("total_tax")).longValue());
        assertEquals(100.0, ((Number) stats.get("average_price")).doubleValue(), 0.1);
    }

    @Test
    @DisplayName("Enterprise: LuckPerms Permission Hooks for Max Slots and Tax Discounts")
    public void testLuckPermsPermissionsHook() {
        Set<PermissionAttachmentInfo> perms = new HashSet<>();

        Player player = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hasPermission":
                            String p = (String) args[0];
                            return p.equals("diamondhouse.max.35") || p.equals("diamondhouse.tax.2.5");
                        case "getEffectivePermissions":
                            return perms;
                        default: return null;
                    }
                }
        );

        perms.add(new PermissionAttachmentInfo(player, "diamondhouse.max.35", null, true));
        perms.add(new PermissionAttachmentInfo(player, "diamondhouse.tax.2.5", null, true));

        int slots = LuckPermsHook.getMaxSlots(player, 10);
        assertEquals(35, slots);

        double tax = LuckPermsHook.getPlayerTaxRate(player, 5.0);
        assertEquals(2.5, tax, 0.01);
    }

    @Test
    @DisplayName("Enterprise: Peer-to-Peer Diamond Payment (/dh pay)")
    public void testPeerToPeerPayment() {
        StorageManager sm = new StorageManager(plugin);
        AuctionManager am = new AuctionManager(plugin, sm);
        am.load();

        Player alice = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Alice");
        Player bob = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Bob");

        // Alice has 2 Diamond Blocks (18 diamonds)
        alice.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, 2));
        assertEquals(18, DiamondEconomy.getBalance(alice));

        // Alice sends 15 diamonds to Bob
        boolean paid = am.transferCurrency(alice, bob, 15, CurrencyType.DIAMOND);
        assertTrue(paid);

        // Alice paid 15 -> has 3 diamonds left
        assertEquals(3, DiamondEconomy.getBalance(alice));

        // Bob received 15 diamonds (1 block + 6 diamonds)
        assertEquals(15, DiamondEconomy.getBalance(bob));
        assertTrue(bob.getInventory().contains(Material.DIAMOND_BLOCK));
        assertTrue(bob.getInventory().contains(Material.DIAMOND));
    }

    @Test
    @DisplayName("Enterprise: Diamond Banking Deposit and Withdraw (/dh deposit & /dh withdraw)")
    public void testBankingDepositAndWithdraw() {
        StorageManager sm = new StorageManager(plugin);
        AuctionManager am = new AuctionManager(plugin, sm);
        am.load();

        Player player = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Banker");
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 30));

        // Deposit 20 diamonds into Collection Box
        boolean dep = am.depositToAccount(player, 20, CurrencyType.DIAMOND);
        assertTrue(dep);
        assertEquals(10, DiamondEconomy.getBalance(player));
        assertEquals(20, am.getAccount(player.getUniqueId()).getUnclaimedDiamonds());

        // Withdraw 11 diamonds back into inventory
        boolean with = am.withdrawFromAccount(player, 11, CurrencyType.DIAMOND);
        assertTrue(with);
        assertEquals(9, am.getAccount(player.getUniqueId()).getUnclaimedDiamonds());
        assertEquals(21, DiamondEconomy.getBalance(player)); // 10 + 11 = 21
    }

    @Test
    @DisplayName("Enterprise: Admin Give and Take Currency Commands")
    public void testAdminGiveAndTake() {
        StorageManager sm = new StorageManager(plugin);
        AuctionManager am = new AuctionManager(plugin, sm);
        am.load();

        UUID target = UUID.randomUUID();

        // Admin gives 100 diamonds
        am.adminGive(target, "Lucky", 100, CurrencyType.DIAMOND);
        assertEquals(100, am.getAccount(target).getUnclaimedDiamonds());

        // Admin takes 40 diamonds
        am.adminTake(target, "Lucky", 40, CurrencyType.DIAMOND);
        assertEquals(60, am.getAccount(target).getUnclaimedDiamonds());
    }

    @Test
    @DisplayName("Enterprise: Hybrid Virtual Diamond Account & Pocket Change Payment")
    public void testHybridPaymentVirtualAndPhysical() {
        StorageManager sm = new StorageManager(plugin);
        AuctionManager am = new AuctionManager(plugin, sm);
        am.load();

        Player seller = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Seller");
        Player buyer = MockPlayerHarness.createPlayer(UUID.randomUUID(), "SmartBuyer");

        // Seller lists an item for 20 diamonds
        ItemStack shield = new ItemStack(Material.SHIELD);
        am.createListing(seller, shield, 20, false);
        AuctionItem item = am.getAllListings().iterator().next();

        // Buyer has 12 diamonds in Virtual Bank Account
        am.getAccount(buyer.getUniqueId()).addDiamonds(12);

        // Buyer has 1 Diamond Block (worth 9) in pocket inventory
        buyer.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, 1));

        // Total buyer funds = 12 virtual + 9 physical = 21 diamonds
        assertEquals(12, am.getAccount(buyer.getUniqueId()).getVirtualDiamonds());
        assertEquals(9, DiamondEconomy.getBalance(buyer));

        // Buyer buys item costing 20 diamonds
        AuctionManager.PurchaseResult res = am.purchaseListing(buyer, item.getId());
        assertEquals(AuctionManager.PurchaseResult.SUCCESS, res);

        // In Hybrid mode:
        // 12 diamonds deducted from virtual bank -> virtual balance becomes 0
        assertEquals(0, am.getAccount(buyer.getUniqueId()).getVirtualDiamonds());

        // Remaining 8 diamonds deducted from pocket (1 block consumed, 1 change diamond given!)
        assertEquals(1, DiamondEconomy.getBalance(buyer));
        assertTrue(buyer.getInventory().contains(Material.DIAMOND));
        assertTrue(buyer.getInventory().contains(Material.SHIELD));

        // Seller received 20 diamonds (or net after tax)
        assertTrue(am.getAccount(seller.getUniqueId()).getVirtualDiamonds() > 0);
    }

    @Test
    @DisplayName("Enterprise: Cross-Server Atomic Delete Database Concurrency Lock")
    public void testCrossServerAtomicLockRaceCondition() {
        DatabaseManager db = new DatabaseManager(plugin);

        UUID listingId = UUID.randomUUID();
        AuctionItem item = new AuctionItem(listingId, UUID.randomUUID(), "Seller", 50,
                new ItemStack(Material.BOW), System.currentTimeMillis(), System.currentTimeMillis() + 100000L, false);

        // Save to database
        db.saveListings(Collections.singletonList(item));

        // Server A tries to delete (purchase) the listing
        boolean serverA = db.atomicDeleteListing(listingId);
        assertTrue(serverA, "First server to claim must succeed");

        // Server B tries to delete the SAME listing simultaneously
        boolean serverB = db.atomicDeleteListing(listingId);
        assertFalse(serverB, "Second server must be safely rejected with 0 network duplication!");
    }

    @Test
    @DisplayName("Enterprise: Full Messages.yml Localization & Placeholder Substitution")
    public void testMessagesLocalization() {
        com.diamondhouse.config.Messages.init(plugin);

        String msg = com.diamondhouse.config.Messages.get("payments.pay-sent", "%amount%", 50, "%currency%", "Diamonds", "%receiver%", "Notch");
        assertNotNull(msg);
        assertTrue(msg.contains("50"));
        assertTrue(msg.contains("Diamonds"));
        assertTrue(msg.contains("Notch"));

        // Prefix injection works (the configured prefix is colourised at send time)
        assertFalse(msg.contains("%prefix%"));
        assertTrue(msg.contains(com.diamondhouse.config.Messages.get("prefix")));

        // List messages (help pages) are loadable and non-empty
        assertFalse(com.diamondhouse.config.Messages.getList("help.page1-lines").isEmpty());

        // Missing keys must not render raw keys in game
        assertEquals("", com.diamondhouse.config.Messages.get("this.key.does.not.exist"));
    }

    @Test
    @DisplayName("Enterprise: Every message key referenced in source code exists in messages.yml")
    public void testEveryReferencedMessageKeyExists() {
        com.diamondhouse.config.Messages.init(plugin);

        File srcDir = new File("src/main/java");
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "Messages\\.(?:send|get|getList)\\(\\s*(?:[A-Za-z_][A-Za-z0-9_]*\\s*,\\s*)?\"([a-z][a-zA-Z0-9_.\\-]+)\"");

        collectKeys(srcDir, pattern, keys);

        assertFalse(keys.isEmpty(), "Expected to find message keys in source code");

        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String key : keys) {
            if (!com.diamondhouse.config.Messages.hasKey(key)) {
                missing.add(key);
            }
        }

        assertTrue(missing.isEmpty(), "Missing message keys in messages.yml: " + missing);
    }

    private void collectKeys(File dir, java.util.regex.Pattern pattern, java.util.Set<String> out) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) {
                collectKeys(f, pattern, out);
            } else if (f.getName().endsWith(".java")) {
                try {
                    String content = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                    java.util.regex.Matcher m = pattern.matcher(content);
                    while (m.find()) {
                        out.add(m.group(1));
                    }
                } catch (Exception ignored) {}
            }
        }
    }

    // =====================================================================
    // CONFIGURATION SYSTEM
    // =====================================================================

    @Test
    @DisplayName("Enterprise: PluginConfig parses defaults and every tuned value")
    public void testPluginConfigParsing() {
        plugin.getConfig().set("economy.payment-mode", "virtual_only");
        plugin.getConfig().set("economy.sales-tax-percent", 7.5);
        plugin.getConfig().set("auction.bin-duration-hours", 12);
        plugin.getConfig().set("auction.bid-duration-hours", 3);
        plugin.getConfig().set("auction.default-max-listings", 25);
        plugin.getConfig().set("economy.min-bin-price", 5);
        plugin.getConfig().set("economy.max-bin-price", 9999);
        plugin.getConfig().set("economy.bid-increase-percent", 10.0);
        plugin.getConfig().set("economy.last-bid-extra-time-seconds", 45);
        plugin.getConfig().set("database.cross-server-sync.enabled", false);
        plugin.getConfig().set("database.cross-server-sync.interval-seconds", 15);
        plugin.getConfig().set("restrictions.blacklisted-materials",
                new ArrayList<>(java.util.Arrays.asList("BEDROCK", "BARRIER")));
        plugin.getConfig().set("gui.titles.main-auction", "&cCustom Title");
        plugin.getConfig().set("gui.slots.collection-box", 40);
        plugin.getConfig().set("economy.auto-claim-diamonds-to-inventory", true);

        PluginConfig pc = new PluginConfig(plugin);

        assertEquals("VIRTUAL_ONLY", pc.getPaymentMode(), "payment mode must be normalised to upper case");
        assertEquals(7.5, pc.getSalesTaxPercent(), 0.001);
        assertEquals(12, pc.getBinDurationHours());
        assertEquals(3, pc.getBidDurationHours());
        assertEquals(25, pc.getDefaultMaxListings());
        assertEquals(5, pc.getMinBinPrice());
        assertEquals(9999, pc.getMaxBinPrice());
        assertEquals(10.0, pc.getBidIncreasePercent(), 0.001);
        assertEquals(45, pc.getLastBidExtraTimeSeconds());
        assertFalse(pc.isCrossServerSyncEnabled());
        assertEquals(15, pc.getCrossServerSyncIntervalSeconds());
        assertTrue(pc.getBlacklistedMaterials().contains("BEDROCK"));
        assertTrue(pc.getBlacklistedMaterials().contains("BARRIER"));
        assertTrue(pc.getTitleMain().contains("Custom Title"), "titles must be colorized");
        // Slots below 45 would overlap the 45 listing slots; the config guards
        // against that by falling back to the default bottom-row slot.
        assertEquals(53, pc.getSlotCollectionBox());
        assertTrue(pc.isAutoClaimDiamonds());
        assertEquals(9, pc.getDiamondsPerBlock());
        assertEquals("Diamonds", pc.getCurrencyName());
    }

    @Test
    @DisplayName("Enterprise: PluginConfig falls back safely on an empty configuration")
    public void testPluginConfigDefaults() {
        PluginConfig pc = new PluginConfig(plugin);
        assertEquals("HYBRID", pc.getPaymentMode());
        assertTrue(pc.isCrossServerSyncEnabled());
        assertTrue(pc.getBlacklistedMaterials().isEmpty());
        assertEquals(10, pc.getDefaultMaxListings());
        assertEquals(48, pc.getBinDurationHours());
        assertEquals(53, pc.getSlotCollectionBox());
        assertEquals(45, pc.getSlotProfile());
        assertFalse(pc.isAutoClaimDiamonds());
        assertEquals(9, pc.getDiamondsPerBlock());
        assertNotNull(pc.getTitleMain());
        assertNotNull(pc.getSoundPurchase());
    }

    // =====================================================================
    // DATABASE EDGE CASES
    // =====================================================================

    @Test
    @DisplayName("Enterprise: Empty market analytics report clean zeroes")
    public void testEmptyMarketAnalytics() {
        DatabaseManager db = new DatabaseManager(plugin);
        Map<String, Object> stats = db.getMarketAnalytics();
        assertEquals(0, ((Number) stats.get("total_sales")).intValue());
        assertEquals(0L, ((Number) stats.get("total_volume")).longValue());
        assertEquals(0L, ((Number) stats.get("total_tax")).longValue());
        assertEquals(0.0, ((Number) stats.get("average_price")).doubleValue(), 0.001);
        assertTrue(db.getTransactions(UUID.randomUUID(), 10).isEmpty());
    }

    @Test
    @DisplayName("Enterprise: Transaction logging survives nulls and unknown players")
    public void testNullSafeTransactionLogging() {
        DatabaseManager db = new DatabaseManager(plugin);

        TransactionRecord withNulls = new TransactionRecord(0, System.currentTimeMillis(), "CANCEL",
                null, null, null, null, null, "Weird Item", 1, 10, CurrencyType.DIAMOND, 0);
        db.recordTransaction(withNulls);

        String log = withNulls.toLogString();
        assertNotNull(log);
        assertTrue(log.contains("CANCEL"));
        assertTrue(log.contains("N/A"), "missing buyer must render as N/A instead of throwing");

        assertTrue(db.getTransactions(null, 10).size() >= 1, "global query must include the record");
        assertTrue(db.getTransactions(UUID.randomUUID(), 10).isEmpty(), "unknown player has no history");

        // deleting a listing that does not exist must not throw
        assertFalse(db.atomicDeleteListing(UUID.randomUUID()));
        assertNull(db.loadListing(UUID.randomUUID()));
    }

    @Test
    @DisplayName("Enterprise: Transaction query honours the row limit")
    public void testTransactionLimit() {
        DatabaseManager db = new DatabaseManager(plugin);
        UUID seller = UUID.randomUUID();
        for (int i = 0; i < 25; i++) {
            db.recordTransaction(new TransactionRecord(0, System.currentTimeMillis() + i, "BUY",
                    UUID.randomUUID(), seller, "Seller", UUID.randomUUID(), "Buyer",
                    "Item" + i, 1, i + 1, CurrencyType.DIAMOND, 0));
        }
        assertEquals(5, db.getTransactions(seller, 5).size());
        assertEquals(25, db.getTransactions(seller, 100).size());
        assertEquals(10, db.getTransactions(seller, 10).size());
    }

    // =====================================================================
    // STORAGE MANAGER EDGE CASES
    // =====================================================================

    @Test
    @DisplayName("Enterprise: StorageManager round-trips empty state without errors")
    public void testEmptyStorageRoundTrip() {
        StorageManager sm = new StorageManager(plugin);
        assertTrue(sm.loadListings().isEmpty());
        assertTrue(sm.loadAccounts().isEmpty());

        sm.saveListings(new ArrayList<>());
        sm.saveAccounts(new ArrayList<>());
        assertTrue(sm.loadListings().isEmpty());
        assertTrue(sm.loadAccounts().isEmpty());
    }

    @Test
    @DisplayName("Enterprise: Expired items and multi-currency balances survive YAML storage")
    public void testStorageExpiringAndBalances() {
        StorageManager sm = new StorageManager(plugin);
        UUID uuid = UUID.randomUUID();

        AccountData acc = new AccountData(uuid);
        acc.addDiamonds(33);
        acc.addExpiredItem(new ItemStack(Material.DIAMOND, 16));
        acc.addExpiredItem(new ItemStack(Material.APPLE, 1));
        sm.saveAccounts(java.util.Collections.singletonList(acc));

        Map<UUID, AccountData> loaded = sm.loadAccounts();
        AccountData back = loaded.get(uuid);
        assertNotNull(back);
        assertEquals(33, back.getUnclaimedDiamonds());
        assertEquals(2, back.getExpiredCount());
        assertEquals(Material.DIAMOND, back.getExpiredItems().get(0).getType());
        assertEquals(16, back.getExpiredItems().get(0).getAmount());
    }

    // =====================================================================
    // DATA MIGRATIONS
    // =====================================================================

    @Test
    @DisplayName("Migration: legacy YAML netherite/vault balances convert to diamonds once")
    public void testYamlLegacyBalanceMigration() {
        File dataDir = new File(tempDir, "data");
        assertTrue(dataDir.mkdirs());
        UUID uuid = UUID.randomUUID();

        YamlConfiguration legacy = new YamlConfiguration();
        legacy.set("accounts." + uuid + ".unclaimedDiamonds", 10);
        legacy.set("accounts." + uuid + ".unclaimedNetherite", 9);
        legacy.set("accounts." + uuid + ".unclaimedVault", 250.0);
        legacy.set("accounts." + uuid + ".autosellXp", 60.0);
        try {
            legacy.save(new File(dataDir, "state.yml"));
        } catch (Exception e) {
            fail(e);
        }

        StorageManager sm = new StorageManager(plugin);
        Map<UUID, AccountData> accounts = sm.loadState().accounts();
        // 9 ingots / 4 = 2 diamonds, 250 coins / 100 = 2 diamonds, plus the 10 kept.
        assertEquals(14, accounts.get(uuid).getUnclaimedDiamonds());
        assertEquals(60.0, accounts.get(uuid).getAutoSellXp(), 0.001);

        assertTrue(new File(dataDir, "schema.yml").exists(), "the applied version must be recorded");

        // Running again must not convert the same money twice.
        Map<UUID, AccountData> second = new StorageManager(plugin).loadState().accounts();
        assertEquals(14, second.get(uuid).getUnclaimedDiamonds());
    }

    @Test
    @DisplayName("Migration: YAML market is imported into SQL once when the backend switches")
    public void testYamlToSqlImport() {
        File dataDir = new File(tempDir, "data");
        assertTrue(dataDir.mkdirs());
        UUID seller = UUID.randomUUID();
        UUID listingId = UUID.randomUUID();

        YamlConfiguration legacy = new YamlConfiguration();
        legacy.set("accounts." + seller + ".unclaimedDiamonds", 40);
        legacy.set("listings." + listingId + ".sellerUuid", seller.toString());
        legacy.set("listings." + listingId + ".sellerName", "LegacySeller");
        legacy.set("listings." + listingId + ".price", 25);
        legacy.set("listings." + listingId + ".createdAt", System.currentTimeMillis());
        legacy.set("listings." + listingId + ".expiresAt", System.currentTimeMillis() + 600_000);
        legacy.set("listings." + listingId + ".isBIDAuction", false);
        legacy.set("listings." + listingId + ".currency", "NETHERITE");
        legacy.set("listings." + listingId + ".item", new ItemStack(Material.DIAMOND_SWORD));
        try {
            legacy.save(new File(dataDir, "state.yml"));
        } catch (Exception e) {
            fail(e);
        }

        StorageManager sm = new StorageManager(plugin);
        assertTrue(sm.hasUnimportedLegacyData(), "unsaved YAML data must be detected");

        AuctionManager m = freshManager();
        m.load();
        assertEquals(1, m.getAllListings().size(), "the legacy listing must survive the switch");
        AuctionItem imported = m.getAllListings().iterator().next();
        assertEquals(CurrencyType.DIAMOND, imported.getCurrency());
        assertEquals(40, m.getAccount(seller).getUnclaimedDiamonds());

        assertFalse(new StorageManager(plugin).hasUnimportedLegacyData(),
                "the import must be recorded so it never runs twice");
    }

    private AuctionManager freshManager() {
        return new AuctionManager(plugin, new StorageManager(plugin), new PluginConfig(plugin));
    }

    @Test
    @DisplayName("Migration: legacy SQLite netherite/vault balances and listing currency convert")
    public void testSqliteLegacyMigration() throws Exception {
        File dataDir = new File(tempDir, "data");
        assertTrue(dataDir.mkdirs());
        UUID uuid = UUID.randomUUID();
        UUID listingId = UUID.randomUUID();

        try (java.sql.Connection conn = java.sql.DriverManager.getConnection(
                "jdbc:sqlite:" + new File(dataDir, "test.db").getAbsolutePath());
             java.sql.Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("CREATE TABLE dh_accounts (player_uuid VARCHAR(36) PRIMARY KEY, " +
                    "unclaimed_diamonds INT NOT NULL, unclaimed_netherite INT NOT NULL DEFAULT 0, " +
                    "unclaimed_vault DOUBLE NOT NULL DEFAULT 0.0)");
            stmt.executeUpdate("CREATE TABLE dh_listings (id VARCHAR(36) PRIMARY KEY, " +
                    "seller_uuid VARCHAR(36) NOT NULL, seller_name VARCHAR(64) NOT NULL, price INT NOT NULL, " +
                    "currency VARCHAR(16) NOT NULL, is_bid BOOLEAN NOT NULL, created_at BIGINT NOT NULL, " +
                    "expires_at BIGINT NOT NULL, item_base64 TEXT NOT NULL)");
            stmt.executeUpdate("INSERT INTO dh_accounts VALUES ('" + uuid + "', 10, 9, 250.0)");
            stmt.executeUpdate("INSERT INTO dh_listings VALUES ('" + listingId + "', '" + uuid
                    + "', 'Legacy', 50, 'NETHERITE', 0, 1, " + (System.currentTimeMillis() + 60_000)
                    + ", '" + ItemSerializer.toBase64(new ItemStack(Material.DIAMOND)) + "')");
        }

        DatabaseManager db = new DatabaseManager(plugin);

        AccountData migrated = db.loadAllAccounts().get(uuid);
        assertNotNull(migrated);
        assertEquals(14, migrated.getUnclaimedDiamonds(), "9/4 + floor(250/100) + 10");

        AuctionItem listing = db.loadAllListings().get(listingId);
        assertEquals(CurrencyType.DIAMOND, listing.getCurrency(), "legacy listings must stay buyable");

        // The upgrade is recorded, so a second start must not convert the same
        // money again — that is the whole point of versioning it.
        AccountData secondRun = new DatabaseManager(plugin).loadAllAccounts().get(uuid);
        assertEquals(14, secondRun.getUnclaimedDiamonds(), "migration must run at most once");
    }

    // =====================================================================
    // UTILITY & ENUM CONTRACTS
    // =====================================================================

    @Test
    @DisplayName("Enterprise: CurrencyType parsing covers every alias safely")
    public void testCurrencyTypeParsing() {
        assertEquals(CurrencyType.DIAMOND, CurrencyType.fromString(null));
        assertEquals(CurrencyType.DIAMOND, CurrencyType.fromString(""));
        assertEquals(CurrencyType.DIAMOND, CurrencyType.fromString("diamond"));
        assertEquals(CurrencyType.DIAMOND, CurrencyType.fromString("netherite"));
        assertEquals(CurrencyType.DIAMOND, CurrencyType.fromString("vault"));
        assertEquals(1, CurrencyType.values().length);
        assertNotNull(CurrencyType.DIAMOND.getDefaultName());
        assertNotNull(CurrencyType.DIAMOND.getDefaultSymbol());
    }

    @Test
    @DisplayName("Enterprise: Messages.send never throws with a null receiver or unknown key")
    public void testMessagesSendSafety() {
        Messages.init(plugin);
        assertDoesNotThrow(() -> Messages.send(null, "general.no-permission"));
        assertEquals("", Messages.get("nope.nope.nope"));
        assertTrue(Messages.get("prefix").length() > 0);
    }

    @Test
    @DisplayName("Enterprise: TextUtil covers color codes, diamonds and durations")
    public void testTextUtilContracts() {
        assertEquals("", TextUtil.color((String) null));
        assertEquals("", TextUtil.color(""));
        assertTrue(TextUtil.color(new ArrayList<>()).isEmpty());
        assertFalse(TextUtil.color(java.util.Collections.singletonList("&aHi")).isEmpty());
        assertEquals("0 Diamonds", TextUtil.formatDiamonds(0));
        assertEquals("Monteghi", TextUtil.formatDuration(-1000));
        assertTrue(TextUtil.formatDuration(86_400_000L).contains("1d"));
        assertTrue(TextUtil.formatDuration(45_000L).contains("45s"));
    }

    // =====================================================================
    // INFRASTRUCTURE SAFETY
    // =====================================================================

    @Test
    @DisplayName("Enterprise: Discord webhook never throws on bad or missing URLs")
    public void testDiscordWebhookSafety() {
        assertDoesNotThrow(() -> DiscordWebhook.sendEmbed(null, "T", "D", 0));
        assertDoesNotThrow(() -> DiscordWebhook.sendEmbed("", "T", "D", 0));
        assertDoesNotThrow(() -> DiscordWebhook.sendEmbed("not-a-url", "T", "D", 0));
        assertDoesNotThrow(() -> DiscordWebhook.sendEmbed(
                "https://discord.com/api/webhooks/0/invalid", "He said \"hi\"", "line1\nline2", 0xFF0000));
        assertDoesNotThrow(() -> DiscordWebhook.sendEmbed("https://example.invalid", null, null, 0));
    }

    @Test
    @DisplayName("Enterprise: Scheduler falls back to direct execution without a server scheduler")
    public void testSchedulerFallback() {
        java.util.concurrent.atomic.AtomicBoolean ranAsync = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicBoolean ranGlobal = new java.util.concurrent.atomic.AtomicBoolean();

        SchedulerUtil.runAsync(plugin, () -> ranAsync.set(true));
        SchedulerUtil.runGlobal(plugin, () -> ranGlobal.set(true));

        assertTrue(ranAsync.get(), "async task must run when no scheduler is available");
        assertTrue(ranGlobal.get(), "global task must run when no scheduler is available");

        // timers must be a silent no-op instead of crashing
        assertDoesNotThrow(() -> SchedulerUtil.runGlobalTimer(plugin, () -> {}, 20L, 20L));
        assertFalse(SchedulerUtil.isFolia(), "tests do not run on Folia");
    }

    @Test
    @DisplayName("Enterprise: AuctionItem locking prevents double spend on a single listing")
    public void testAuctionItemLock() {
        AuctionItem item = new AuctionItem(UUID.randomUUID(), UUID.randomUUID(), "S", 10,
                new ItemStack(Material.STONE), System.currentTimeMillis(),
                System.currentTimeMillis() + 60_000L, false);

        assertTrue(item.tryLockPurchase(), "first acquisition wins");
        assertFalse(item.tryLockPurchase(), "second acquisition must fail while locked");
        item.unlockPurchase();
        assertTrue(item.tryLockPurchase(), "the lock must be releasable");
        item.unlockPurchase();
    }

    @Test
    @DisplayName("Enterprise: AccountData clamps every balance at zero")
    public void testAccountClamping() {
        AccountData acc = new AccountData(UUID.randomUUID());
        acc.addDiamonds(-50);
        assertEquals(0, acc.getUnclaimedDiamonds());

        acc.addCurrency(CurrencyType.DIAMOND, 12);
        assertEquals(12, acc.getCurrencyBalance(CurrencyType.DIAMOND));

        assertTrue(acc.deductCurrency(CurrencyType.DIAMOND, 12));
        assertFalse(acc.deductCurrency(CurrencyType.DIAMOND, 1));
        assertFalse(acc.deductCurrency(CurrencyType.DIAMOND, 0));
        assertFalse(acc.deductCurrency(CurrencyType.DIAMOND, -5));

        assertNull(acc.removeExpiredItem(0), "out of range removal must be null-safe");
        assertNull(acc.removeExpiredItem(-1));
        assertTrue(acc.getExpiredItems().isEmpty());
    }
}
