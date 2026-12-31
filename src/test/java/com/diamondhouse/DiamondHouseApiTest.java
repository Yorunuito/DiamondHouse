package com.diamondhouse;

import com.diamondhouse.api.DiamondHouseAPI;
import com.diamondhouse.api.DiamondHouseApiImpl;
import com.diamondhouse.api.event.DiamondHouseAuctionEndEvent;
import com.diamondhouse.api.event.DiamondHouseBidEvent;
import com.diamondhouse.api.event.DiamondHouseCancelEvent;
import com.diamondhouse.api.event.DiamondHouseListEvent;
import com.diamondhouse.api.event.DiamondHousePurchaseEvent;
import com.diamondhouse.api.event.DiamondHouseSoldEvent;
import com.diamondhouse.config.Messages;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.storage.StorageManager;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end coverage of the public plugin API and its event bus:
 * service facade semantics, event firing, and event cancellation.
 */
public class DiamondHouseApiTest {

    private File tempDir;
    private Plugin plugin;
    private AuctionManager am;
    private DiamondHouseAPI api;

    @BeforeEach
    public void setUp() {
        tempDir = new File("target/test-api-" + UUID.randomUUID());
        tempDir.mkdirs();
        plugin = TestPluginHarness.createMockPlugin(tempDir);
        am = new AuctionManager(plugin, new StorageManager(plugin));
        am.load();
        Messages.init(plugin);
        api = new DiamondHouseApiImpl(am, new PluginConfig(plugin), "1.0.0-test");
        TestPluginHarness.resetCapturedEvents();
        TestPluginHarness.setCancelEvents(false);
    }

    private Player player(String name) {
        return MockPlayerHarness.createPlayer(UUID.randomUUID(), name);
    }

    private Player withDiamonds(String name, int diamonds) {
        Player p = player(name);
        if (diamonds > 0) p.getInventory().addItem(new ItemStack(Material.DIAMOND, diamonds));
        return p;
    }

    private <T extends Event> long count(Class<T> type) {
        return TestPluginHarness.getCapturedEvents().stream().filter(type::isInstance).count();
    }

    private static void forceExpire(AuctionItem item) throws Exception {
        Field f = AuctionItem.class.getDeclaredField("expiresAt");
        f.setAccessible(true);
        f.setLong(item, System.currentTimeMillis() - 1_000L);
    }

    @Test
    @DisplayName("API: list, read, count and filter through the facade")
    public void apiListsAndReads() {
        Player seller = player("Seller");
        assertTrue(api.createListing(seller, new ItemStack(Material.DIAMOND_SWORD), 25, false, CurrencyType.DIAMOND));
        assertEquals(1, api.getActiveListingCount());
        assertEquals(1, api.getPlayerActiveListingCount(seller.getUniqueId()));

        AuctionItem item = api.getListings().iterator().next();
        Optional<AuctionItem> fetched = api.getListing(item.getId());
        assertTrue(fetched.isPresent());
        assertEquals(25, fetched.get().getPrice());
        assertFalse(api.getListing(UUID.randomUUID()).isPresent());

        assertEquals(1, api.getFilteredListings("diamond", AuctionManager.Category.ALL,
                AuctionManager.SortMode.NEWEST, AuctionManager.BinFilter.ALL).size());
        assertEquals(0, api.getFilteredListings("nope", AuctionManager.Category.ALL,
                AuctionManager.SortMode.NEWEST, AuctionManager.BinFilter.BIN_ONLY).size());
        assertTrue(api.getMaxListings(seller) >= 10);
        assertEquals("1.0.0-test", api.getVersion());
        assertNotNull(api.getPluginConfig());
    }

    @Test
    @DisplayName("API: purchase fires Purchase + Sold events and settles")
    public void apiPurchaseFiresEvents() {
        Player seller = player("Seller");
        Player buyer = withDiamonds("Buyer", 30);
        long before = count(DiamondHouseListEvent.class);

        assertTrue(api.createListing(seller, new ItemStack(Material.BEACON), 20, false, CurrencyType.DIAMOND));
        assertEquals(before + 1, count(DiamondHouseListEvent.class), "listing must fire ListEvent");

        AuctionItem item = api.getListings().iterator().next();
        long purchases = count(DiamondHousePurchaseEvent.class);
        long solds = count(DiamondHouseSoldEvent.class);

        assertEquals(AuctionManager.PurchaseResult.SUCCESS, api.purchase(buyer, item.getId()));
        assertEquals(purchases + 1, count(DiamondHousePurchaseEvent.class));
        assertEquals(solds + 1, count(DiamondHouseSoldEvent.class), "settled sale must fire SoldEvent");

        assertEquals(10, DiamondEconomy.getBalance(buyer, 9));
        assertTrue(buyer.getInventory().contains(Material.BEACON));
        assertEquals(20, api.getBalance(seller.getUniqueId(), CurrencyType.DIAMOND));

        // The SoldEvent carries the economics of the trade
        DiamondHouseSoldEvent sold = (DiamondHouseSoldEvent) TestPluginHarness.getCapturedEvents()
                .stream().filter(e -> e instanceof DiamondHouseSoldEvent).reduce((a, b) -> b).orElseThrow();
        assertEquals(20, sold.getPricePaid());
        assertEquals(0, sold.getTaxPaid());
        assertEquals(seller.getUniqueId(), sold.getSellerUuid());
    }

    @Test
    @DisplayName("API: a cancelled ListEvent keeps the listing off the market")
    public void cancelledListEventBlocksListing() {
        Player seller = player("Seller");
        seller.getInventory().addItem(new ItemStack(Material.APPLE));
        TestPluginHarness.setCancelEvents(true);

        assertFalse(api.createListing(seller, new ItemStack(Material.APPLE), 5, false, CurrencyType.DIAMOND));
        assertEquals(0, api.getActiveListingCount());
        assertTrue(seller.getInventory().contains(Material.APPLE),
                "API createListing never touches the seller's inventory");

        TestPluginHarness.setCancelEvents(false);
        assertTrue(api.createListing(seller, new ItemStack(Material.APPLE), 5, false, CurrencyType.DIAMOND));
        assertEquals(1, api.getActiveListingCount());
    }

    @Test
    @DisplayName("API: a cancelled PurchaseEvent spends nothing")
    public void cancelledPurchaseEventBlocksTrade() {
        Player seller = player("Seller");
        Player buyer = withDiamonds("Buyer", 50);
        assertTrue(api.createListing(seller, new ItemStack(Material.SHIELD), 20, false, CurrencyType.DIAMOND));
        AuctionItem item = api.getListings().iterator().next();

        TestPluginHarness.setCancelEvents(true);
        assertEquals(AuctionManager.PurchaseResult.CANCELLED, api.purchase(buyer, item.getId()));
        assertEquals(50, DiamondEconomy.getBalance(buyer, 9), "a vetoed purchase must not spend");
        assertTrue(api.getListing(item.getId()).isPresent(), "listing must stay on the market");

        TestPluginHarness.setCancelEvents(false);
        assertEquals(AuctionManager.PurchaseResult.SUCCESS, api.purchase(buyer, item.getId()));
    }

    @Test
    @DisplayName("API: bids fire BidEvent; a cancelled bid is refused; auction end fires AuctionEndEvent")
    public void apiBidLifecycleEvents() {
        Player seller = player("Seller");
        Player bidder = withDiamonds("Bidder", 50);
        assertTrue(api.createListing(seller, new ItemStack(Material.ELYTRA), 10, true, CurrencyType.DIAMOND));
        AuctionItem item = api.getListings().iterator().next();

        // Vetoed bid spends nothing
        TestPluginHarness.setCancelEvents(true);
        assertEquals(AuctionManager.BidResult.CANCELLED, api.placeBid(bidder, item.getId(), 10));
        assertEquals(50, DiamondEconomy.getBalance(bidder, 9));
        TestPluginHarness.setCancelEvents(false);

        long bids = count(DiamondHouseBidEvent.class);
        assertEquals(AuctionManager.BidResult.SUCCESS, api.placeBid(bidder, item.getId(), 10));
        assertEquals(bids + 1, count(DiamondHouseBidEvent.class));

        // Settle the auction and expect the end event
        long ends = count(DiamondHouseAuctionEndEvent.class);
        try {
            forceExpire(item);
        } catch (Exception e) {
            fail(e);
        }
        am.checkExpirations();
        assertEquals(ends + 1, count(DiamondHouseAuctionEndEvent.class));
        assertEquals(1, api.getAccount(bidder.getUniqueId()).getExpiredCount(), "winner item in claim box");
        assertEquals(10, api.getBalance(seller.getUniqueId(), CurrencyType.DIAMOND));

        DiamondHouseAuctionEndEvent end = (DiamondHouseAuctionEndEvent) TestPluginHarness.getCapturedEvents()
                .stream().filter(e -> e instanceof DiamondHouseAuctionEndEvent).reduce((a, b) -> b).orElseThrow();
        assertEquals(bidder.getUniqueId(), end.getWinnerUuid());
        assertEquals(10, end.getWinningPrice());
    }

    @Test
    @DisplayName("API: admin cancel fires CancelEvent; force-expire routes to the seller's claim box")
    public void apiAdminCancel() {
        Player seller = player("Seller");
        assertTrue(api.createListing(seller, new ItemStack(Material.NETHERITE_INGOT), 7, false, CurrencyType.DIAMOND));
        AuctionItem item = api.getListings().iterator().next();

        long cancels = count(DiamondHouseCancelEvent.class);
        assertTrue(api.cancelListingAsAdmin(seller, item.getId(), true));
        assertEquals(cancels + 1, count(DiamondHouseCancelEvent.class));
        assertTrue(api.getListing(item.getId()).isEmpty());
        assertEquals(1, api.getAccount(seller.getUniqueId()).getExpiredCount());
    }

    @Test
    @DisplayName("API: give/take/analytics/banking/pay all behave like the commands")
    public void apiAccountsAndBanking() {
        UUID target = UUID.randomUUID();
        api.give(target, "Target", 100, CurrencyType.DIAMOND);
        assertEquals(100, api.getBalance(target, CurrencyType.DIAMOND));
        assertTrue(api.take(target, "Target", 40, CurrencyType.DIAMOND));
        assertEquals(60, api.getBalance(target, CurrencyType.DIAMOND));
        assertFalse(api.take(target, "Target", -50, CurrencyType.DIAMOND), "negative take is refused");
        // Overdraw clamps the balance at zero and reports false (= "not fully available")
        assertFalse(api.take(target, "Target", 999, CurrencyType.DIAMOND));
        assertEquals(0, api.getBalance(target, CurrencyType.DIAMOND));

        // Absolute set (0 clears) through the API
        assertTrue(api.set(target, "Target", 25, CurrencyType.DIAMOND));
        assertEquals(25, api.getBalance(target, CurrencyType.DIAMOND));
        assertTrue(api.set(target, "Target", 0, CurrencyType.DIAMOND));
        assertEquals(0, api.getBalance(target, CurrencyType.DIAMOND));

        // Banking round-trip
        Player banker = withDiamonds("Banker", 30);
        assertTrue(api.deposit(banker, 20, CurrencyType.DIAMOND));
        assertEquals(10, DiamondEconomy.getBalance(banker, 9));
        assertEquals(20, api.getBalance(banker.getUniqueId(), CurrencyType.DIAMOND));
        assertTrue(api.withdraw(banker, 11, CurrencyType.DIAMOND));
        assertEquals(9, api.getBalance(banker.getUniqueId(), CurrencyType.DIAMOND));

        // Peer payment
        Player receiver = player("Receiver");
        assertTrue(api.pay(banker, receiver, 5, CurrencyType.DIAMOND));
        assertEquals(5, DiamondEconomy.getBalance(receiver, 9));

        // Analytics + audit access
        assertFalse(api.getMarketAnalytics().isEmpty());
        assertFalse(api.getRecentTransactions(banker.getUniqueId(), 10).isEmpty());

        // Bans through the API
        assertFalse(api.isBanned(banker.getUniqueId()));
        api.ban(banker.getUniqueId(), "api-test");
        assertTrue(api.isBanned(banker.getUniqueId()));
        assertTrue(api.pardon(banker.getUniqueId()));
        assertFalse(api.isBanned(banker.getUniqueId()));
    }
}
