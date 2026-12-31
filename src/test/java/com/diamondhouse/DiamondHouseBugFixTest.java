package com.diamondhouse;

import com.diamondhouse.config.Messages;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.database.DatabaseManager;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.storage.StorageManager;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Targeted regression tests for the full 53-bug debug pass.
 */
public class DiamondHouseBugFixTest {

    private File tempDir;
    private Plugin sqlPlugin;
    private YamlConfiguration sqlCfg;

    @BeforeEach
    public void setUp() {
        tempDir = new File("target/test-bugfix-" + UUID.randomUUID());
        tempDir.mkdirs();
        sqlPlugin = TestPluginHarness.createMockPlugin(tempDir);
        sqlCfg = (YamlConfiguration) sqlPlugin.getConfig();
        sqlCfg.set("database.type", "SQLITE");
        sqlCfg.set("database.sqlite.file", "bugfix.db");
        sqlCfg.set("economy.payment-mode", "HYBRID");
        sqlCfg.set("economy.bid-increase-percent", 25.0);
        Messages.init(sqlPlugin);
    }

    private AuctionManager newManager() {
        AuctionManager m = new AuctionManager(sqlPlugin, new StorageManager(sqlPlugin));
        m.load();
        return m;
    }

    private Player player(String name) {
        return MockPlayerHarness.createPlayer(UUID.randomUUID(), name);
    }

    @Test
    @DisplayName("BugFix #53: Cross-server atomicPlaceBid prevents double-refund and lost funds")
    public void atomicCrossServerBidRace() {
        AuctionManager serverA = newManager();
        AuctionManager serverB = newManager();

        Player seller = player("Seller");
        Player initial = player("Initial");
        Player racerA = player("RacerA");
        Player racerB = player("RacerB");

        // Fund bidders in virtual bank (persisted to shared SQLite)
        serverA.getAccount(initial.getUniqueId()).addDiamonds(100);
        serverA.getAccount(racerA.getUniqueId()).addDiamonds(200);
        serverA.getAccount(racerB.getUniqueId()).addDiamonds(200);
        serverA.save(true);

        assertTrue(serverA.createListing(seller, new ItemStack(Material.ELYTRA), 50, true, CurrencyType.DIAMOND));
        AuctionItem listing = serverA.getAllListings().iterator().next();

        // Both servers sync the listing and accounts
        serverB.syncFromDatabase();

        // Initial bidder places 100 on serverA
        assertEquals(AuctionManager.BidResult.SUCCESS, serverA.placeBid(initial, listing.getId(), 100));
        assertEquals(0, serverA.getAccountReadOnly(initial.getUniqueId()).getVirtualDiamonds());

        // Sync both servers to the exact same state (top = Initial @ 100)
        serverB.syncFromDatabase();

        // Server A and Server B both try to outbid Initial with 150 (stale view race!)
        AuctionManager.BidResult resA = serverA.placeBid(racerA, listing.getId(), 150);
        AuctionManager.BidResult resB = serverB.placeBid(racerB, listing.getId(), 150);

        assertEquals(AuctionManager.BidResult.SUCCESS, resA, "first server must win the atomic bid");
        assertEquals(AuctionManager.BidResult.BID_TOO_LOW, resB, "second server must lose the race cleanly");

        // Reload fresh from SQLite and verify exact conservation of diamonds
        AuctionManager fresh = newManager();
        assertEquals(100, fresh.getAccountReadOnly(initial.getUniqueId()).getVirtualDiamonds(),
                "previous top bidder must be refunded EXACTLY ONCE");
        assertEquals(50, fresh.getAccountReadOnly(racerA.getUniqueId()).getVirtualDiamonds(),
                "winning bidder paid 150");
        assertEquals(200, fresh.getAccountReadOnly(racerB.getUniqueId()).getVirtualDiamonds(),
                "losing racer must keep ALL 200 diamonds");
    }

    @Test
    @DisplayName("BugFix #47: Integer overflow clamps AccountData balance and nextMinBid")
    public void integerOverflowClamping() {
        AccountData acc = new AccountData(UUID.randomUUID());
        acc.addDiamonds(Integer.MAX_VALUE - 5);
        acc.addDiamonds(100);
        assertEquals(Integer.MAX_VALUE, acc.getVirtualDiamonds(), "overflow must clamp, never wrap to 0");

        acc.addCurrencyPersisted(CurrencyType.DIAMOND, 50);
        assertEquals(Integer.MAX_VALUE, acc.getVirtualDiamonds());

        AuctionItem high = new AuctionItem(UUID.randomUUID(), UUID.randomUUID(), "Rich",
                Integer.MAX_VALUE - 10, new ItemStack(Material.DRAGON_EGG),
                System.currentTimeMillis(), System.currentTimeMillis() + 60_000L, true);
        high.loadHistoricalBid(new com.diamondhouse.model.Bid(UUID.randomUUID(), "Top",
                Integer.MAX_VALUE - 10, System.currentTimeMillis()));
        assertEquals(Integer.MAX_VALUE, high.getNextMinBid(25.0), "nextMinBid must clamp instead of wrapping negative");
    }

    @Test
    @DisplayName("BugFix #35: DiamondEconomy.deposit chunks stacks above 64 blocks")
    public void diamondEconomyChunksStacks() {
        Player p = player("BigWithdraw");
        int failed = DiamondEconomy.deposit(p, 70 * 9, 9);
        assertEquals(0, failed);
        assertEquals(70 * 9, DiamondEconomy.getBalance(p, 9));
        for (ItemStack stack : p.getInventory().getStorageContents()) {
            if (stack != null) {
                assertTrue(stack.getAmount() <= stack.getType().getMaxStackSize(),
                        "every deposited stack must respect max stack size (64)");
            }
        }
    }

    @Test
    @DisplayName("BugFix #26: getAccountReadOnly never caches empty accounts or dirties state")
    public void readOnlyAccountDoesNotLeakOrDirty() {
        AuctionManager m = newManager();
        UUID stranger = UUID.randomUUID();
        AccountData snap = m.getAccountReadOnly(stranger);
        assertEquals(0, snap.getVirtualDiamonds());
        m.save(false); // must be a clean no-op
        assertEquals(0, m.getDatabaseManager().loadAllAccounts().size(),
                "read-only lookup must not create persisted accounts");
    }

    @Test
    @DisplayName("BugFix #8: PluginConfig clamps min<=max prices, durability 0..100, tax/fee <= 100")
    public void pluginConfigClamping() {
        sqlCfg.set("economy.sales-tax-percent", 150.0);
        sqlCfg.set("economy.listing-fee-percent", 250.0);
        sqlCfg.set("economy.min-bin-price", 500);
        sqlCfg.set("economy.max-bin-price", 10);
        sqlCfg.set("restrictions.min-durability-percent", 140);

        PluginConfig cfg = new PluginConfig(sqlPlugin);
        assertEquals(100.0, cfg.getSalesTaxPercent());
        assertEquals(100.0, cfg.getListingFeePercent());
        assertEquals(500, cfg.getMinBinPrice());
        assertEquals(500, cfg.getMaxBinPrice());
        assertEquals(100, cfg.getMinDurabilityPercent());
    }

    @Test
    @DisplayName("BugFix #49: settleTradeShopSale commits credit and audit row atomically in SQL")
    public void atomicTradeShopSale() {
        AuctionManager m = newManager();
        UUID owner = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        TransactionRecord tx = new TransactionRecord(0, System.currentTimeMillis(),
                "TRADE_SHOP_SALE", null, owner, "Owner", buyer, "Buyer",
                "DIAMOND", 1, 42, CurrencyType.DIAMOND, 0);

        assertTrue(m.settleTradeShopSale(owner, 42, tx));

        AuctionManager reloaded = newManager();
        assertEquals(42, reloaded.getAccountReadOnly(owner).getVirtualDiamonds());
        List<TransactionRecord> logs = reloaded.getDatabaseManager().getTransactions(owner, 10);
        assertEquals(1, logs.size());
        assertEquals("TRADE_SHOP_SALE", logs.get(0).getActionType());
    }

    @Test
    @DisplayName("BugFix #44: syncFromDatabase keeps network bans in sync")
    public void syncFromDatabaseSyncsBans() {
        AuctionManager serverA = newManager();
        AuctionManager serverB = newManager();
        UUID offender = UUID.randomUUID();

        serverA.banPlayer(offender, "network-ban");
        assertFalse(serverB.isPlayerBanned(offender));

        serverB.syncFromDatabase();
        assertTrue(serverB.isPlayerBanned(offender), "serverB must pick up bans from shared DB");
        assertEquals("network-ban", serverB.getBanReason(offender));
    }

    @Test
    @DisplayName("BugFix #17: Fresh SQLite server does not create legacy schema.yml")
    public void freshSqlDoesNotCreateYamlSchemaMarker() {
        StorageManager sm = new StorageManager(sqlPlugin);
        assertFalse(sm.hasUnimportedLegacyData());
        assertFalse(new File(tempDir, "data/schema.yml").exists());
    }
}
