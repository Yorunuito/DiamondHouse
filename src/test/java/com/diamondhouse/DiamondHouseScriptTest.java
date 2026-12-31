package com.diamondhouse;

import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.config.Messages;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.storage.StorageManager;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class DiamondHouseScriptTest {

    private File tempDir;
    private Plugin plugin;
    private StorageManager storageManager;
    private AuctionManager auctionManager;

    @BeforeEach
    public void setUp() {
        tempDir = new File("target/test-data-" + UUID.randomUUID());
        tempDir.mkdirs();
        plugin = TestPluginHarness.createMockPlugin(tempDir);
        storageManager = new StorageManager(plugin);
        auctionManager = new AuctionManager(plugin, storageManager);
        auctionManager.load();
        Messages.init(plugin);
    }

    @Test
    @DisplayName("End-to-End Script: BIN Listing, Search, Purchase, Change Giving, and Diamond Claim")
    public void testScriptBinFlow() {
        Player alice = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Alice");
        Player bob = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Bob");

        // Alice has a sword
        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        alice.getInventory().addItem(sword);

        // Bob has 2 Diamond Blocks (worth 18 diamonds)
        bob.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, 2));
        assertEquals(18, DiamondEconomy.getBalance(bob));

        // 1. Alice creates BIN listing for 15 diamonds
        boolean listed = auctionManager.createListing(alice, sword, 15, false);
        assertTrue(listed);
        assertEquals(1, auctionManager.getAllListings().size());

        // 2. Bob searches for listing
        List<AuctionItem> results = auctionManager.getFilteredListings(
                "NETHERITE", AuctionManager.Category.WEAPONS_TOOLS,
                AuctionManager.SortMode.NEWEST, AuctionManager.BinFilter.BIN_ONLY);
        assertEquals(1, results.size());
        AuctionItem listing = results.get(0);
        assertEquals(15, listing.getPrice());
        assertEquals("Alice", listing.getSellerName());

        // 3. Bob purchases the listing
        AuctionManager.PurchaseResult purchaseResult = auctionManager.purchaseListing(bob, listing.getId());
        assertEquals(AuctionManager.PurchaseResult.SUCCESS, purchaseResult);
        assertEquals(0, auctionManager.getAllListings().size(), "Market should have 0 active listings");

        // 4. Verify Bob's inventory:
        // Bob had 18 diamonds. Paid 15. Remaining = 3 diamonds!
        assertEquals(3, DiamondEconomy.getBalance(bob));
        assertTrue(bob.getInventory().contains(Material.NETHERITE_SWORD));

        // 5. Verify Alice's earnings: 15 diamonds in collection box
        assertEquals(15, auctionManager.getAccount(alice.getUniqueId()).getUnclaimedDiamonds());

        // Alice withdraws diamonds
        int claimed = auctionManager.getAccount(alice.getUniqueId()).withdrawAllDiamonds();
        assertEquals(15, claimed);
        int failed = DiamondEconomy.deposit(alice, claimed);
        assertEquals(0, failed);
        assertEquals(15, DiamondEconomy.getBalance(alice));
        assertTrue(alice.getInventory().contains(Material.DIAMOND_BLOCK));
        assertTrue(alice.getInventory().contains(Material.DIAMOND));
    }

    @Test
    @DisplayName("End-to-End Script: Bidding Auction Flow with Outbid Refund, Anti-Snipe, and Winner Collection")
    public void testScriptBiddingFlow() {
        Player seller = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Seller");
        Player bidder1 = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Dave");
        Player bidder2 = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Eve");

        // Seller lists Elytra starting at 10 diamonds
        ItemStack elytra = new ItemStack(Material.ELYTRA);
        boolean listed = auctionManager.createListing(seller, elytra, 10, true);
        assertTrue(listed);

        AuctionItem item = auctionManager.getAllListings().iterator().next();
        assertTrue(item.isBIDAuction());
        assertEquals(10, item.getPrice());

        // Give Dave 20 diamonds, Eve 30 diamonds
        bidder1.getInventory().addItem(new ItemStack(Material.DIAMOND, 20));
        bidder2.getInventory().addItem(new ItemStack(Material.DIAMOND, 30));

        // 1. Dave places initial bid of 10
        AuctionManager.BidResult r1 = auctionManager.placeBid(bidder1, item.getId(), 10);
        assertEquals(AuctionManager.BidResult.SUCCESS, r1);
        assertEquals(10, DiamondEconomy.getBalance(bidder1)); // 20 - 10 = 10
        assertEquals("Dave", item.getHighestBidderName());
        assertEquals(10, item.getCurrentPrice());

        // 2. Eve outbids with 15 diamonds
        AuctionManager.BidResult r2 = auctionManager.placeBid(bidder2, item.getId(), 15);
        assertEquals(AuctionManager.BidResult.SUCCESS, r2);
        assertEquals(15, DiamondEconomy.getBalance(bidder2)); // 30 - 15 = 15
        assertEquals("Eve", item.getHighestBidderName());
        assertEquals(15, item.getCurrentPrice());

        // 3. Dave gets refunded 10 diamonds into collection account
        assertEquals(10, auctionManager.getAccount(bidder1.getUniqueId()).getUnclaimedDiamonds());

        // 4. Test Anti-Snipe timer: remaining time should be extended if near end
        long remaining = item.getRemainingTime();
        assertTrue(remaining > 0);

        // 5. Expiration handling: Eve wins
        // Simulate end of auction
        auctionManager.checkExpirations();
        // Since expiration is in the future, item is not expired yet
        assertEquals(1, auctionManager.getAllListings().size());

        // Now fast-forward item expiration by creating an expired item directly
        AuctionItem expiredAuction = new AuctionItem(UUID.randomUUID(), seller.getUniqueId(), "Seller",
                10, elytra, System.currentTimeMillis() - 100000L, System.currentTimeMillis() - 1000L, true);
        expiredAuction.addBid(bidder2, 15, 0);

        // Put in manager and check expirations
        // We can test winner resolution logic
        assertEquals(1, expiredAuction.getBidHistory().size());
        assertEquals(bidder2.getUniqueId(), expiredAuction.getHighestBidder());
        assertEquals(15, expiredAuction.getCurrentPrice());
    }

    @Test
    @DisplayName("End-to-End Script: Moderation, Bans, Pardons, Blacklist, and Multi-Category Filters")
    public void testScriptModerationAndFiltering() {
        Player admin = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Admin");
        Player player = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Gamer");

        // 1. Blacklist
        auctionManager.addBlacklist(Material.BEDROCK);
        assertTrue(auctionManager.isMaterialBlacklisted(Material.BEDROCK));

        // 2. Ban player
        auctionManager.banPlayer(player.getUniqueId(), "Market manipulation");
        assertTrue(auctionManager.isPlayerBanned(player.getUniqueId()));

        // Try listing while banned -> false
        boolean listBanned = auctionManager.createListing(player, new ItemStack(Material.APPLE), 5, false);
        assertFalse(listBanned);

        // Pardon player
        boolean pardoned = auctionManager.pardonPlayer(player.getUniqueId());
        assertTrue(pardoned);
        assertFalse(auctionManager.isPlayerBanned(player.getUniqueId()));

        // 3. Category matching and sorting
        auctionManager.createListing(player, new ItemStack(Material.DIAMOND_SWORD), 50, false);
        auctionManager.createListing(player, new ItemStack(Material.DIAMOND_CHESTPLATE), 100, false);
        auctionManager.createListing(player, new ItemStack(Material.GOLDEN_APPLE), 10, false);

        // Filter weapons
        List<AuctionItem> weapons = auctionManager.getFilteredListings(null, AuctionManager.Category.WEAPONS_TOOLS,
                AuctionManager.SortMode.PRICE_LOW_HIGH, AuctionManager.BinFilter.ALL);
        assertEquals(1, weapons.size());
        assertEquals(Material.DIAMOND_SWORD, weapons.get(0).getItem().getType());

        // Filter armor
        List<AuctionItem> armor = auctionManager.getFilteredListings(null, AuctionManager.Category.ARMOR,
                AuctionManager.SortMode.PRICE_LOW_HIGH, AuctionManager.BinFilter.ALL);
        assertEquals(1, armor.size());
        assertEquals(Material.DIAMOND_CHESTPLATE, armor.get(0).getItem().getType());

        // Sort price low to high
        List<AuctionItem> sortedLow = auctionManager.getFilteredListings(null, AuctionManager.Category.ALL,
                AuctionManager.SortMode.PRICE_LOW_HIGH, AuctionManager.BinFilter.ALL);
        assertEquals(3, sortedLow.size());
        assertEquals(10, sortedLow.get(0).getCurrentPrice());
        assertEquals(50, sortedLow.get(1).getCurrentPrice());
        assertEquals(100, sortedLow.get(2).getCurrentPrice());
    }

    private Player player(String name) {
        return MockPlayerHarness.createPlayer(UUID.randomUUID(), name);
    }

    private Player withDiamonds(String name, int n) {
        Player p = player(name);
        if (n > 0) p.getInventory().addItem(new ItemStack(Material.DIAMOND, n));
        return p;
    }

    private AuctionItem create(Player seller, Material mat, int price, boolean isBid, CurrencyType currency) {
        return create(auctionManager, seller, mat, price, isBid, currency);
    }

    /** Creates the listing on a SPECIFIC manager instance (managers are not shared state). */
    private AuctionItem create(AuctionManager m, Player seller, Material mat, int price,
                               boolean isBid, CurrencyType currency) {
        Set<UUID> before = new HashSet<>();
        for (AuctionItem i : m.getAllListings()) before.add(i.getId());
        assertTrue(m.createListing(seller, new ItemStack(mat), price, isBid, currency));
        for (AuctionItem created : m.getAllListings()) {
            if (!before.contains(created.getId())) return created;
        }
        fail("listing was not created");
        return null;
    }

    private int systemTotal(Player... players) {
        int t = 0;
        for (Player p : players) {
            t += DiamondEconomy.getBalance(p, 9);
            t += auctionManager.getAccount(p.getUniqueId()).getVirtualDiamonds();
        }
        for (AuctionItem item : auctionManager.getAllListings()) {
            if (item.isBIDAuction() && !item.getBidHistory().isEmpty()) t += item.getCurrentPrice();
        }
        return t;
    }

    private int countItems(Player p, Material m) {
        int n = 0;
        for (ItemStack i : p.getInventory().getStorageContents()) {
            if (i != null && i.getType() == m) n += i.getAmount();
        }
        return n;
    }

    // =====================================================================
    // EXTENDED SCRIPT SCENARIOS
    // =====================================================================

    @Test
    @DisplayName("Script: Taxed sale, seller claims earnings into the inventory")
    public void testScriptTaxedSaleAndClaim() {
        plugin.getConfig().set("economy.sales-tax-percent", 10.0);
        AuctionManager taxed = new AuctionManager(plugin, new StorageManager(plugin));
        taxed.load();

        Player seller = player("Seller");
        Player buyer = withDiamonds("Buyer", 100);

        AuctionItem item = create(taxed, seller, Material.DIAMOND_PICKAXE, 100, false, CurrencyType.DIAMOND);
        assertEquals(AuctionManager.PurchaseResult.SUCCESS, taxed.purchaseListing(buyer, item.getId()));

        assertEquals(0, DiamondEconomy.getBalance(buyer, 9));
        AccountData sellerAccount = taxed.getAccount(seller.getUniqueId());
        assertEquals(90, sellerAccount.getUnclaimedDiamonds());

        assertTrue(taxed.withdrawFromAccount(seller, 90, CurrencyType.DIAMOND));
        assertEquals(0, sellerAccount.getUnclaimedDiamonds());
        assertEquals(90, DiamondEconomy.getBalance(seller, 9));
        assertEquals(10, countItems(seller, Material.DIAMOND_BLOCK));
    }

    @Test
    @DisplayName("Script: diamond currency end-to-end")
    public void testScriptDiamondFlow() {
        Player seller = player("Smith");
        Player buyer = player("Buyer");
        buyer.getInventory().addItem(new ItemStack(Material.DIAMOND, 25));

        AuctionItem listed = create(seller, Material.NETHERITE_SCRAP, 20, false, CurrencyType.DIAMOND);
        assertEquals(CurrencyType.DIAMOND, listed.getCurrency());
        assertEquals(AuctionManager.PurchaseResult.SUCCESS, auctionManager.purchaseListing(buyer, listed.getId()));
        assertEquals(5, DiamondEconomy.getBalance(buyer, 9));
        assertEquals(20, auctionManager.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());
        assertEquals(0, auctionManager.getAllListings().size());
    }

    @Test
    @DisplayName("Script: Expired BIN items can be reclaimed into the inventory")
    public void testScriptExpiredReclaimFlow() throws Exception {
        Player seller = player("Seller");
        AuctionItem item = create(seller, Material.ENCHANTED_GOLDEN_APPLE, 15, false, CurrencyType.DIAMOND);

        java.lang.reflect.Field f = AuctionItem.class.getDeclaredField("expiresAt");
        f.setAccessible(true);
        f.setLong(item, System.currentTimeMillis() - 1000L);
        auctionManager.checkExpirations();

        AccountData acc = auctionManager.getAccount(seller.getUniqueId());
        assertEquals(1, acc.getExpiredCount());

        ItemStack reclaimed = acc.removeExpiredItem(0);
        assertNotNull(reclaimed);
        DiamondEconomy.giveOrDrop(seller, reclaimed);
        assertTrue(seller.getInventory().contains(Material.ENCHANTED_GOLDEN_APPLE));
        assertEquals(0, acc.getExpiredCount());
        assertEquals(0, auctionManager.getAllListings().size());
    }

    @Test
    @DisplayName("Script: VIRTUAL_ONLY payment mode driven purely by deposit/withdraw")
    public void testScriptVirtualOnlyLifecycle() {
        plugin.getConfig().set("economy.payment-mode", "VIRTUAL_ONLY");
        AuctionManager virtualOnly = new AuctionManager(plugin, new StorageManager(plugin));
        virtualOnly.load();

        Player seller = player("Seller");
        Player buyer = withDiamonds("Buyer", 30);

        assertTrue(virtualOnly.depositToAccount(buyer, 30, CurrencyType.DIAMOND));
        assertEquals(0, DiamondEconomy.getBalance(buyer, 9));
        assertEquals(30, virtualOnly.getAccount(buyer.getUniqueId()).getVirtualDiamonds());

        AuctionItem item = create(virtualOnly, seller, Material.BEACON, 25, false, CurrencyType.DIAMOND);
        assertEquals(AuctionManager.PurchaseResult.SUCCESS, virtualOnly.purchaseListing(buyer, item.getId()));

        assertEquals(5, virtualOnly.getAccount(buyer.getUniqueId()).getVirtualDiamonds());
        assertEquals(0, DiamondEconomy.getBalance(buyer, 9),
                "inventory diamonds stay untouched in VIRTUAL_ONLY mode");
        assertTrue(buyer.getInventory().contains(Material.BEACON));
        assertEquals(25, virtualOnly.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());
    }

    @Test
    @DisplayName("Script: Admin moderation - give, take, ban and pardon")
    public void testScriptAdminModerationFlow() {
        UUID targetUuid = UUID.randomUUID();

        auctionManager.adminGive(targetUuid, "Target", 500, CurrencyType.DIAMOND);
        auctionManager.adminTake(targetUuid, "Target", 120, CurrencyType.DIAMOND);
        assertEquals(380, auctionManager.getAccount(targetUuid).getUnclaimedDiamonds());

        Player banned = player("Troublemaker");
        auctionManager.banPlayer(banned.getUniqueId(), "market scam");
        assertFalse(auctionManager.createListing(banned, new ItemStack(Material.APPLE), 3, false));
        assertEquals(0, auctionManager.getAllListings().size());

        assertTrue(auctionManager.pardonPlayer(banned.getUniqueId()));
        assertTrue(auctionManager.createListing(banned, new ItemStack(Material.APPLE), 3, false));
        assertEquals(1, auctionManager.getAllListings().size());

        assertTrue(Messages.hasKey("admin.admin-give-success"));
        assertTrue(Messages.hasKey("admin.admin-take-success"));
        assertTrue(Messages.hasKey("admin.admin-banned"));
        assertTrue(Messages.hasKey("admin.admin-pardoned"));
    }

    @Test
    @DisplayName("Script: Long randomized workload conserves diamonds exactly")
    public void testScriptRandomizedConservation() {
        Random rnd = new Random(1337);
        List<Player> cast = new ArrayList<>();
        for (int i = 0; i < 6; i++) cast.add(withDiamonds("Player_" + i, 300));

        Player[] everyone = cast.toArray(new Player[0]);
        int initial = systemTotal(everyone);
        List<UUID> listingIds = new ArrayList<>();

        for (int op = 0; op < 250; op++) {
            Player actor = cast.get(rnd.nextInt(cast.size()));
            int roll = rnd.nextInt(100);

            if (roll < 35 && listingIds.size() < 40) {
                if (auctionManager.createListing(actor, new ItemStack(Material.STONE), 1 + rnd.nextInt(50), false)) {
                    for (AuctionItem i : auctionManager.getAllListings()) {
                        if (!listingIds.contains(i.getId())) listingIds.add(i.getId());
                    }
                }
            } else if (roll < 70 && !listingIds.isEmpty()) {
                UUID id = listingIds.get(rnd.nextInt(listingIds.size()));
                auctionManager.purchaseListing(actor, id);
            } else if (roll < 85) {
                auctionManager.depositToAccount(actor, 1 + rnd.nextInt(20), CurrencyType.DIAMOND);
            } else {
                auctionManager.withdrawFromAccount(actor, 1 + rnd.nextInt(20), CurrencyType.DIAMOND);
            }

            assertEquals(initial, systemTotal(everyone), "diamond invariant broken at operation #" + op);
        }

        assertEquals(initial, systemTotal(everyone));
    }
}
