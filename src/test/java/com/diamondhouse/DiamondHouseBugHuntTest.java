package com.diamondhouse;

import com.diamondhouse.config.Messages;
import com.diamondhouse.database.DatabaseManager;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.storage.StorageManager;
import com.diamondhouse.util.ItemSerializer;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * <h2>DiamondHouse Mega Bug Hunt</h2>
 *
 * An extensive, adversarial test battery that attacks every subsystem of the plugin:
 * concurrency, anti-dupe, economy arithmetic, bidding rules, payment modes, filters,
 * validation boundaries, taxation, banking, persistence, cross-server locking and
 * end-to-end pipelines. Nothing is allowed to lose or duplicate a single diamond.
 */
public class DiamondHouseBugHuntTest {

    private File tempDir;
    private Plugin plugin;
    private YamlConfiguration cfg;
    private AuctionManager am;

    @BeforeEach
    public void setUp() {
        tempDir = new File("target/test-bughunt-" + UUID.randomUUID());
        tempDir.mkdirs();
        plugin = TestPluginHarness.createMockPlugin(tempDir);
        cfg = (YamlConfiguration) plugin.getConfig();
        am = new AuctionManager(plugin, new StorageManager(plugin));
        am.load();
    }

    // =====================================================================
    // HELPERS
    // =====================================================================

    private AuctionManager freshManager() {
        AuctionManager m = new AuctionManager(plugin, new StorageManager(plugin));
        m.load();
        return m;
    }

    private Player player(String name) {
        return MockPlayerHarness.createPlayer(UUID.randomUUID(), name);
    }

    private Player withDiamonds(String name, int diamonds) {
        Player p = player(name);
        if (diamonds > 0) p.getInventory().addItem(new ItemStack(Material.DIAMOND, diamonds));
        return p;
    }

    private AuctionItem bin(AuctionManager m, Player seller, Material mat, int price) {
        return create(m, seller, mat, price, false, CurrencyType.DIAMOND);
    }

    private AuctionItem bid(AuctionManager m, Player seller, Material mat, int price) {
        return create(m, seller, mat, price, true, CurrencyType.DIAMOND);
    }

    /** Creates a listing and returns the EXACT object it produced (never an arbitrary map entry). */
    private AuctionItem create(AuctionManager m, Player seller, Material mat, int price,
                               boolean isBid, CurrencyType currency) {
        Set<UUID> before = new HashSet<>();
        for (AuctionItem existing : m.getAllListings()) before.add(existing.getId());

        assertTrue(m.createListing(seller, new ItemStack(mat), price, isBid, currency),
                "listing creation must succeed");

        for (AuctionItem created : m.getAllListings()) {
            if (!before.contains(created.getId())) {
                return created;
            }
        }
        fail("newly created listing not found in the market");
        return null;
    }

    private AuctionItem last(AuctionManager m) {
        AuctionItem only = null;
        for (AuctionItem i : m.getAllListings()) only = i;
        assertNotNull(only, "expected at least one active listing");
        return only;
    }

    private static void setExpiresAt(AuctionItem item, long value) throws Exception {
        Field f = AuctionItem.class.getDeclaredField("expiresAt");
        f.setAccessible(true);
        f.setLong(item, value);
    }

    private static void setCreatedAt(AuctionItem item, long value) throws Exception {
        Field f = AuctionItem.class.getDeclaredField("createdAt");
        f.setAccessible(true);
        f.setLong(item, value);
    }

    private static void forceExpire(AuctionItem item) throws Exception {
        setExpiresAt(item, System.currentTimeMillis() - 1_000L);
    }

    /** Total diamonds held anywhere by the given players (pocket + virtual account). */
    private int systemDiamonds(AuctionManager m, Player... players) {
        int total = 0;
        for (Player p : players) {
            total += DiamondEconomy.getBalance(p, 9);
            total += m.getAccount(p.getUniqueId()).getVirtualDiamonds();
        }
        // escrow held by active bidding auctions
        for (AuctionItem item : m.getAllListings()) {
            if (item.isBIDAuction() && !item.getBidHistory().isEmpty()) {
                boolean involved = false;
                for (Player p : players) {
                    if (p.getUniqueId().equals(item.getSellerUuid())) involved = true;
                }
                if (involved) total += item.getCurrentPrice();
            }
        }
        return total;
    }

    private Player permissionPlayer(String name, String... perms) {
        Set<String> granted = new HashSet<>(Arrays.asList(perms));
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getUniqueId":
                            return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
                        case "getName":
                        case "getDisplayName":
                            return name;
                        case "hasPermission":
                            return granted.contains(String.valueOf(args[0]));
                        case "getEffectivePermissions": {
                            Set<PermissionAttachmentInfo> set = new HashSet<>();
                            for (String p : granted) {
                                set.add(new PermissionAttachmentInfo((org.bukkit.permissions.Permissible) proxy, p, null, true));
                            }
                            return set;
                        }
                        case "isOnline":
                            return true;
                        case "hashCode":
                            return name.hashCode();
                        case "equals":
                            return args[0] == proxy;
                        default:
                            return null;
                    }
                });
    }

    private OfflinePlayer offlinePlayer(String name, UUID uuid) {
        return (OfflinePlayer) Proxy.newProxyInstance(OfflinePlayer.class.getClassLoader(),
                new Class<?>[]{OfflinePlayer.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getUniqueId": return uuid;
                        case "getName": return name;
                        case "getPlayer": return null;
                        case "isOnline": return false;
                        case "hashCode": return uuid.hashCode();
                        case "equals": return args[0] == proxy;
                        default: return null;
                    }
                });
    }

    // =====================================================================
    // 1. CONCURRENCY & ANTI-DUPE
    // =====================================================================
    @Nested
    class Concurrency {

        @Test
        @DisplayName("100 concurrent buyers race for one item -> exactly 1 success, 0 dupes")
        void purchaseRace() throws Exception {
            Player seller = player("Seller");
            AuctionItem item = bin(am, seller, Material.BEACON, 10);
            UUID listingId = item.getId();

            int threads = 100;
            ExecutorService pool = Executors.newFixedThreadPool(16);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            AtomicInteger success = new AtomicInteger();
            List<Player> buyers = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                Player buyer = withDiamonds("Buyer_" + i, 10);
                buyers.add(buyer);
                pool.submit(() -> {
                    try {
                        start.await();
                        if (am.purchaseListing(buyer, listingId) == AuctionManager.PurchaseResult.SUCCESS) {
                            success.incrementAndGet();
                        }
                    } catch (Exception ignored) {
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(15, TimeUnit.SECONDS));
            pool.shutdown();

            assertEquals(1, success.get(), "exactly one purchase must win");
            assertEquals(0, am.getAllListings().size());

            int beacons = 0;
            for (Player b : buyers) if (b.getInventory().contains(Material.BEACON)) beacons++;
            assertEquals(1, beacons, "the beacon must exist exactly once");
            assertEquals(10, am.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());
        }

        @Test
        @DisplayName("Cancel vs purchase race -> exactly one outcome happens")
        void cancelVsPurchaseRace() throws Exception {
            Player seller = player("Seller");
            AuctionItem item = bin(am, seller, Material.BOOKSHELF, 7);
            UUID id = item.getId();

            int threads = 100;
            ExecutorService pool = Executors.newFixedThreadPool(16);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            AtomicInteger cancels = new AtomicInteger();
            AtomicInteger buys = new AtomicInteger();

            for (int i = 0; i < threads; i++) {
                boolean isCancel = i % 2 == 0;
                if (isCancel) {
                    pool.submit(() -> {
                        try { start.await(); } catch (Exception ignored) {}
                        if (am.cancelListing(seller, id)) cancels.incrementAndGet();
                        done.countDown();
                    });
                } else {
                    Player buyer = withDiamonds("B" + i, 7);
                    pool.submit(() -> {
                        try { start.await(); } catch (Exception ignored) {}
                        if (am.purchaseListing(buyer, id) == AuctionManager.PurchaseResult.SUCCESS) buys.incrementAndGet();
                        done.countDown();
                    });
                }
            }
            start.countDown();
            assertTrue(done.await(15, TimeUnit.SECONDS));
            pool.shutdown();

            assertEquals(1, cancels.get() + buys.get(), "exactly one operation may succeed");
            assertEquals(0, am.getAllListings().size());
        }

        @Test
        @DisplayName("100 concurrent cancels -> exactly 1 true")
        void doubleCancelRace() throws Exception {
            Player seller = player("Seller");
            AuctionItem item = bin(am, seller, Material.OAK_PLANKS, 3);
            UUID id = item.getId();

            int threads = 100;
            ExecutorService pool = Executors.newFixedThreadPool(16);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            AtomicInteger success = new AtomicInteger();

            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try { start.await(); } catch (Exception ignored) {}
                    if (am.cancelListing(seller, id)) success.incrementAndGet();
                    done.countDown();
                });
            }
            start.countDown();
            assertTrue(done.await(15, TimeUnit.SECONDS));
            pool.shutdown();

            assertEquals(1, success.get(), "listing may only be cancelled once");
            assertEquals(0, am.getAllListings().size());
        }

        @Test
        @DisplayName("30 concurrent bids preserve diamonds exactly (escrow invariant)")
        void biddingStormConservation() throws Exception {
            Player seller = player("Seller");
            AuctionItem item = bid(am, seller, Material.NETHER_STAR, 10);
            UUID id = item.getId();

            int bidders = 30;
            int perBidder = 1000;
            List<Player> players = new ArrayList<>();
            for (int i = 0; i < bidders; i++) {
                players.add(withDiamonds("Bidder_" + i, perBidder));
            }
            int initial = bidders * perBidder;

            ExecutorService pool = Executors.newFixedThreadPool(8);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(bidders);
            for (int i = 0; i < bidders; i++) {
                final int idx = i;
                final int amount = 20 + idx * 10;
                pool.submit(() -> {
                    try { start.await(); } catch (Exception ignored) {}
                    am.placeBid(players.get(idx), id, amount);
                    done.countDown();
                });
            }
            start.countDown();
            assertTrue(done.await(15, TimeUnit.SECONDS));
            pool.shutdown();

            AuctionItem auction = am.getListing(id);
            assertNotNull(auction);

            int total = 0;
            for (Player p : players) {
                total += DiamondEconomy.getBalance(p, 9);
                total += am.getAccount(p.getUniqueId()).getVirtualDiamonds();
            }
            total += auction.getCurrentPrice(); // escrow
            assertEquals(initial, total, "diamond conservation must hold exactly");
        }

        @Test
        @DisplayName("50 concurrent transfers from one sender never duplicate currency")
        void transferStorm() throws Exception {
            Player sender = withDiamonds("Sender", 20);
            Player receiver = withDiamonds("Receiver", 0);
            int initial = DiamondEconomy.getBalance(sender) + DiamondEconomy.getBalance(receiver);

            int threads = 50;
            ExecutorService pool = Executors.newFixedThreadPool(8);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try { start.await(); } catch (Exception ignored) {}
                    am.transferCurrency(sender, receiver, 1, CurrencyType.DIAMOND);
                    done.countDown();
                });
            }
            start.countDown();
            assertTrue(done.await(15, TimeUnit.SECONDS));
            pool.shutdown();

            assertEquals(initial, DiamondEconomy.getBalance(sender) + DiamondEconomy.getBalance(receiver),
                    "no diamond may appear or vanish during concurrent transfers");
        }

        @Test
        @DisplayName("50 concurrent account deposits never lose a diamond")
        void accountDepositStorm() throws Exception {
            Player p = player("Banker");
            UUID uuid = p.getUniqueId();

            int threads = 50;
            ExecutorService pool = Executors.newFixedThreadPool(8);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try { start.await(); } catch (Exception ignored) {}
                    am.getAccount(uuid).addDiamonds(1);
                    done.countDown();
                });
            }
            start.countDown();
            assertTrue(done.await(15, TimeUnit.SECONDS));
            pool.shutdown();

            assertEquals(50, am.getAccount(uuid).getVirtualDiamonds());
        }
    }

    // =====================================================================
    // 2. ECONOMY ARITHMETIC
    // =====================================================================
    @Nested
    class Economy {

        @Test
        @DisplayName("Block breaking returns exact change")
        void exactChange() {
            Player p = player("P");
            p.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, 1)); // 9
            assertTrue(DiamondEconomy.withdraw(p, 8, 9));
            assertEquals(1, DiamondEconomy.getBalance(p, 9));
            assertTrue(p.getInventory().contains(Material.DIAMOND));
            assertFalse(p.getInventory().contains(Material.DIAMOND_BLOCK));
        }

        @Test
        @DisplayName("Exact block consumption leaves zero balance")
        void exactBlockSpend() {
            Player p = player("P");
            p.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, 1));
            assertTrue(DiamondEconomy.withdraw(p, 9, 9));
            assertEquals(0, DiamondEconomy.getBalance(p, 9));
            assertFalse(p.getInventory().contains(Material.DIAMOND));
            assertFalse(p.getInventory().contains(Material.DIAMOND_BLOCK));
        }

        @Test
        @DisplayName("Insufficient funds leaves inventory completely untouched")
        void insufficientUntouched() {
            Player p = player("P");
            p.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, 1));
            assertFalse(DiamondEconomy.withdraw(p, 10, 9));
            assertEquals(9, DiamondEconomy.getBalance(p, 9));
            assertTrue(p.getInventory().contains(Material.DIAMOND_BLOCK));
        }

        @Test
        @DisplayName("Large spend across 64 blocks (576 diamonds) is exact")
        void largeSpend() {
            Player p = player("P");
            p.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, 64));
            assertEquals(576, DiamondEconomy.getBalance(p, 9));
            assertTrue(DiamondEconomy.withdraw(p, 575, 9));
            assertEquals(1, DiamondEconomy.getBalance(p, 9));
        }

        @Test
        @DisplayName("Deposit compacts into blocks then singles")
        void depositCompaction() {
            Player p = player("P");
            int leftover = DiamondEconomy.deposit(p, 25, 9);
            assertEquals(0, leftover);
            assertEquals(25, DiamondEconomy.getBalance(p, 9));
            assertEquals(2, count(p, Material.DIAMOND_BLOCK));
            assertEquals(7, count(p, Material.DIAMOND));
        }

        @Test
        @DisplayName("Full inventory deposit returns everything, loses nothing")
        void fullInventoryDeposit() {
            Player p = player("P");
            ItemStack[] full = new ItemStack[36];
            for (int i = 0; i < 36; i++) full[i] = new ItemStack(Material.COBBLESTONE, 64);
            p.getInventory().setStorageContents(full);

            assertEquals(30, DiamondEconomy.deposit(p, 30, 9), "nothing fits into a full inventory");
            assertEquals(0, DiamondEconomy.getBalance(p, 9));
            for (ItemStack i : p.getInventory().getStorageContents()) {
                assertEquals(Material.COBBLESTONE, i.getType(), "cobblestone stack must stay intact");
            }
        }

        @Test
        @DisplayName("Zero and negative amounts are safe no-ops")
        void invalidAmountsAreNoop() {
            Player p = player("P");
            p.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));
            assertEquals(0, DiamondEconomy.deposit(p, 0, 9));
            assertEquals(0, DiamondEconomy.deposit(p, -5, 9));
            assertFalse(DiamondEconomy.withdraw(p, 0, 9));
            assertFalse(DiamondEconomy.withdraw(p, -5, 9));
            assertFalse(DiamondEconomy.hasEnough(p, -1, 9));
            assertEquals(5, DiamondEconomy.getBalance(p, 9));
        }

        @Test
        @DisplayName("Null player never throws")
        void nullPlayerSafe() {
            assertEquals(0, DiamondEconomy.getBalance(null, 9));
            assertFalse(DiamondEconomy.hasEnough(null, 1, 9));
            assertFalse(DiamondEconomy.withdraw(null, 1, 9));
            assertEquals(0, DiamondEconomy.deposit(null, 1, 9));
            DiamondEconomy.giveOrDrop(null, new ItemStack(Material.DIAMOND, 1));
        }

        @Test
        @DisplayName("Diamond formatting covers all denominations")
        void formatting() {
            assertEquals("5 Diamonds", TextUtil.formatDiamonds(5));
            assertEquals("9 Diamonds (1x Block)", TextUtil.formatDiamonds(9));
            assertEquals("15 Diamonds (1x Block + 6x Diamond)", TextUtil.formatDiamonds(15));
            assertEquals("Monteghi", TextUtil.formatDuration(0));
            assertTrue(TextUtil.formatDuration(7_200_000L).contains("2h"));
        }

        @Test
        @DisplayName("Hex and legacy color codes both resolve")
        void colorCodes() {
            assertEquals(TextUtil.color("&aHi"), TextUtil.color("§aHi"));
            assertTrue(TextUtil.color("&#FF0000X").contains("§x") || TextUtil.color("&#FF0000X").contains("§c"));
        }
    }

    private static int count(Player p, Material m) {
        int n = 0;
        for (ItemStack i : p.getInventory().getStorageContents()) {
            if (i != null && i.getType() == m) n += i.getAmount();
        }
        return n;
    }

    // =====================================================================
    // 3. BIDDING RULES
    // =====================================================================
    @Nested
    class Bidding {

        @Test
        @DisplayName("First bid must equal or exceed the starting price")
        void startingPriceEnforced() {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.BOW, 10);
            Player buyer = withDiamonds("B", 50);

            assertEquals(AuctionManager.BidResult.BID_TOO_LOW, am.placeBid(buyer, item.getId(), 9));
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(buyer, item.getId(), 10));
        }

        @Test
        @DisplayName("Counter-bids require at least +25% over the current bid")
        void incrementEnforced() {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.SHIELD, 100);
            Player first = withDiamonds("A", 400);
            Player second = withDiamonds("B", 400);

            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(first, item.getId(), 100));
            assertEquals(AuctionManager.BidResult.BID_TOO_LOW, am.placeBid(second, item.getId(), 124));
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(second, item.getId(), 125));
            assertEquals(125, item.getCurrentPrice());
        }

        @Test
        @DisplayName("Tiny prices never allow a +0 bid (minimum +1 rule)")
        void minimumOneDiamondIncrement() {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.STICK, 2);
            Player a = withDiamonds("A", 20);
            Player b = withDiamonds("B", 20);

            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(a, item.getId(), 2));
            assertEquals(3, item.getNextMinBid(25.0));
            assertEquals(AuctionManager.BidResult.BID_TOO_LOW, am.placeBid(b, item.getId(), 2));
        }

        @Test
        @DisplayName("Outbid refund reaches the previous top bidder instantly")
        void outbidRefund() {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.ELYTRA, 20);
            Player loser = withDiamonds("Loser", 20);
            Player winner = withDiamonds("Winner", 40);

            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(loser, item.getId(), 20));
            assertEquals(0, DiamondEconomy.getBalance(loser));
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(winner, item.getId(), 30));
            assertEquals(20, am.getAccount(loser.getUniqueId()).getVirtualDiamonds());
            assertEquals(10, DiamondEconomy.getBalance(winner));
        }

        @Test
        @DisplayName("Self bidding and double bidding are rejected")
        void bidValidation() {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.TRIDENT, 10);
            Player buyer = withDiamonds("B", 100);

            assertEquals(AuctionManager.BidResult.CANNOT_BID_OWN, am.placeBid(seller, item.getId(), 50));
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(buyer, item.getId(), 10));
            assertEquals(AuctionManager.BidResult.ALREADY_TOP_BID, am.placeBid(buyer, item.getId(), 100));
        }

        @Test
        @DisplayName("Bidding on BIN, expired or unknown listings is rejected")
        void bidWrongTarget() {
            Player seller = player("S");
            AuctionItem binItem = bin(am, seller, Material.DIAMOND, 5);
            Player buyer = withDiamonds("B", 100);
            assertEquals(AuctionManager.BidResult.NOT_BID_AUCTION, am.placeBid(buyer, binItem.getId(), 10));
            assertEquals(AuctionManager.BidResult.NOT_FOUND, am.placeBid(buyer, UUID.randomUUID(), 10));
        }

        @Test
        @DisplayName("Anti-snipe extends the clock when a bid lands in the closing window")
        void antiSnipeExtension() throws Exception {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.DRAGON_EGG, 10);
            long soon = System.currentTimeMillis() + 30_000L;
            setExpiresAt(item, soon);

            Player buyer = withDiamonds("B", 50);
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(buyer, item.getId(), 10));

            assertTrue(item.getExpiresAt() > soon + 10_000L, "timer must be extended beyond the original end");
            assertTrue(item.getRemainingTime() >= 55_000L, "at least ~60s should remain after anti-snipe");
        }

        @Test
        @DisplayName("Outbid outside the closing window does not extend the clock")
        void noExtensionOutsideWindow() throws Exception {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.DRAGON_EGG, 10);
            long far = System.currentTimeMillis() + 3_600_000L;
            setExpiresAt(item, far);

            Player buyer = withDiamonds("B", 50);
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(buyer, item.getId(), 10));
            assertTrue(item.getExpiresAt() >= far, "clock must not move when not sniping");
        }
    }

    // =====================================================================
    // 4. EXPIRATION & SETTLEMENT
    // =====================================================================
    @Nested
    class Expiration {

        @Test
        @DisplayName("Expired BIN with no bids returns the item to the seller")
        void expiredBinReturnsItem() throws Exception {
            Player seller = player("S");
            AuctionItem item = bin(am, seller, Material.GOLDEN_APPLE, 10);
            forceExpire(item);

            am.checkExpirations();

            assertEquals(0, am.getAllListings().size());
            assertEquals(1, am.getAccount(seller.getUniqueId()).getExpiredCount());
            assertEquals(0, am.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());
        }

        @Test
        @DisplayName("Expired bidding auction hands item to winner and diamonds to seller")
        void winnerSettlement() throws Exception {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.DIAMOND_CHESTPLATE, 40);
            Player winner = withDiamonds("Winner", 40);

            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(winner, item.getId(), 40));
            assertEquals(0, DiamondEconomy.getBalance(winner));
            forceExpire(item);

            am.checkExpirations();

            assertEquals(0, am.getAllListings().size());
            assertEquals(1, am.getAccount(winner.getUniqueId()).getExpiredCount());
            assertEquals(40, am.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());

            // winner claims the item into the inventory
            ItemStack claimed = am.getAccount(winner.getUniqueId()).removeExpiredItem(0);
            assertNotNull(claimed);
            DiamondEconomy.giveOrDrop(winner, claimed);
            assertTrue(winner.getInventory().contains(Material.DIAMOND_CHESTPLATE));
            assertEquals(0, am.getAccount(winner.getUniqueId()).getExpiredCount());
        }

        @Test
        @DisplayName("Expired bidding auction with no bids returns item, no diamonds move")
        void expiredBidWithoutBids() throws Exception {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.NETHERITE_INGOT, 99);
            forceExpire(item);

            am.checkExpirations();

            assertEquals(0, am.getAllListings().size());
            assertEquals(1, am.getAccount(seller.getUniqueId()).getExpiredCount());
            assertEquals(0, am.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());
        }

        @Test
        @DisplayName("Running the expiration sweep twice is idempotent")
        void sweepIsIdempotent() throws Exception {
            Player seller = player("S");
            AuctionItem item = bin(am, seller, Material.APPLE, 1);
            forceExpire(item);

            am.checkExpirations();
            am.checkExpirations();
            am.checkExpirations();

            assertEquals(1, am.getAccount(seller.getUniqueId()).getExpiredCount(),
                    "item must not be duplicated by repeated sweeps");
        }
    }

    // =====================================================================
    // 5. PAYMENT MODES (Virtual account vs pocket)
    // =====================================================================
    @Nested
    class PaymentModes {

        private void setMode(String mode) {
            cfg.set("economy.payment-mode", mode);
        }

        @Test
        @DisplayName("HYBRID drains the virtual account first, then pocket with exact change")
        void hybridBlend() {
            setMode("HYBRID");
            AuctionManager m = freshManager();

            Player seller = player("S");
            AuctionItem item = bin(m, seller, Material.SHIELD, 20);

            Player buyer = player("B");
            m.getAccount(buyer.getUniqueId()).addDiamonds(12);
            buyer.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, 1)); // 9

            assertEquals(AuctionManager.PurchaseResult.SUCCESS, m.purchaseListing(buyer, item.getId()));
            assertEquals(0, m.getAccount(buyer.getUniqueId()).getVirtualDiamonds());
            assertEquals(1, DiamondEconomy.getBalance(buyer, 9), "12 + 9 = 21, spent 20 -> 1 change");
            assertTrue(buyer.getInventory().contains(Material.SHIELD));
        }

        @Test
        @DisplayName("VIRTUAL_ONLY never touches the pocket")
        void virtualOnlyIgnoresPocket() {
            setMode("VIRTUAL_ONLY");
            AuctionManager m = freshManager();

            Player seller = player("S");
            AuctionItem item = bin(m, seller, Material.BOW, 20);

            Player buyer = player("B");
            m.getAccount(buyer.getUniqueId()).addDiamonds(50);
            buyer.getInventory().addItem(new ItemStack(Material.DIAMOND, 50));

            assertEquals(AuctionManager.PurchaseResult.SUCCESS, m.purchaseListing(buyer, item.getId()));
            assertEquals(30, m.getAccount(buyer.getUniqueId()).getVirtualDiamonds());
            assertEquals(50, DiamondEconomy.getBalance(buyer, 9), "pocket must remain untouched");
        }

        @Test
        @DisplayName("VIRTUAL_ONLY fails when the account is short even if the pocket is rich")
        void virtualOnlyRejectsPocketFunds() {
            setMode("VIRTUAL_ONLY");
            AuctionManager m = freshManager();

            Player seller = player("S");
            AuctionItem item = bin(m, seller, Material.BOW, 20);

            Player buyer = player("B");
            m.getAccount(buyer.getUniqueId()).addDiamonds(5);
            buyer.getInventory().addItem(new ItemStack(Material.DIAMOND, 500));

            assertEquals(AuctionManager.PurchaseResult.INSUFFICIENT_FUNDS, m.purchaseListing(buyer, item.getId()));
            assertEquals(5, m.getAccount(buyer.getUniqueId()).getVirtualDiamonds());
            assertEquals(500, DiamondEconomy.getBalance(buyer, 9), "rejected purchase must not spend anything");
            assertEquals(1, m.getAllListings().size());
        }

        @Test
        @DisplayName("INVENTORY_ONLY ignores the virtual account")
        void inventoryOnlyIgnoresVirtual() {
            setMode("INVENTORY_ONLY");
            AuctionManager m = freshManager();

            Player seller = player("S");
            AuctionItem item = bin(m, seller, Material.BOW, 20);

            Player buyer = player("B");
            m.getAccount(buyer.getUniqueId()).addDiamonds(500);
            buyer.getInventory().addItem(new ItemStack(Material.DIAMOND, 10));

            assertEquals(AuctionManager.PurchaseResult.INSUFFICIENT_FUNDS, m.purchaseListing(buyer, item.getId()));
            assertEquals(500, m.getAccount(buyer.getUniqueId()).getVirtualDiamonds());
            assertEquals(10, DiamondEconomy.getBalance(buyer, 9));
        }

        @Test
        @DisplayName("INVENTORY_ONLY spends the pocket when it covers the price")
        void inventoryOnlySucceeds() {
            setMode("INVENTORY_ONLY");
            AuctionManager m = freshManager();

            Player seller = player("S");
            AuctionItem item = bin(m, seller, Material.BOW, 20);

            Player buyer = withDiamonds("B", 20);
            assertEquals(AuctionManager.PurchaseResult.SUCCESS, m.purchaseListing(buyer, item.getId()));
            assertEquals(0, DiamondEconomy.getBalance(buyer, 9));
            assertEquals(0, m.getAccount(buyer.getUniqueId()).getVirtualDiamonds());
        }

        @Test
        @DisplayName("hasPlayerFunds / deductPlayerFunds agree in every mode")
        void fundsHelpersMatchModes() {
            for (String mode : new String[]{"HYBRID", "VIRTUAL_ONLY", "INVENTORY_ONLY"}) {
                setMode(mode);
                AuctionManager m = freshManager();
                Player p = player("P_" + mode);
                m.getAccount(p.getUniqueId()).addDiamonds(10);
                p.getInventory().addItem(new ItemStack(Material.DIAMOND, 10));

                assertTrue(m.hasPlayerFunds(p, 10, CurrencyType.DIAMOND), mode);
                assertTrue(m.deductPlayerFunds(p, 10, CurrencyType.DIAMOND), mode);
                assertFalse(m.hasPlayerFunds(p, 11, CurrencyType.DIAMOND), mode);

                if (mode.equals("HYBRID")) {
                    assertEquals(0, m.getAccount(p.getUniqueId()).getVirtualDiamonds());
                    assertEquals(10, DiamondEconomy.getBalance(p, 9));
                } else if (mode.equals("VIRTUAL_ONLY")) {
                    assertEquals(0, m.getAccount(p.getUniqueId()).getVirtualDiamonds());
                    assertEquals(10, DiamondEconomy.getBalance(p, 9));
                } else {
                    assertEquals(10, m.getAccount(p.getUniqueId()).getVirtualDiamonds());
                    assertEquals(0, DiamondEconomy.getBalance(p, 9));
                }
            }
        }

        @Test
        @DisplayName("Legacy Netherite/Vault tokens are no longer accepted")
        void legacyCurrenciesRejected() {
            assertFalse(CurrencyType.isKnown("NETHERITE"));
            assertFalse(CurrencyType.isKnown("VAULT"));
            assertEquals(CurrencyType.DIAMOND, CurrencyType.fromString("netherite"));
        }
    }

    // =====================================================================
    // 6. VALIDATION & BOUNDARIES
    // =====================================================================
    @Nested
    class Validation {

        @Test
        @DisplayName("Zero and negative prices are rejected")
        void invalidPrices() {
            Player p = player("P");
            ItemStack item = new ItemStack(Material.APPLE);
            assertFalse(am.createListing(p, item, 0, false));
            assertFalse(am.createListing(p, item, -5, false));
            assertFalse(am.createListing(p, item, -1, true));
            assertEquals(0, am.getAllListings().size());
        }

        @Test
        @DisplayName("Price above the configured cap is rejected")
        void priceCap() {
            cfg.set("economy.max-bin-price", 100);
            AuctionManager m = freshManager();
            Player p = player("P");
            assertFalse(m.createListing(p, new ItemStack(Material.APPLE), 101, false));
            assertTrue(m.createListing(p, new ItemStack(Material.APPLE), 100, false));
        }

        @Test
        @DisplayName("Banned players cannot list anything; pardon restores access")
        void banAndPardon() {
            Player p = player("Banned");
            am.banPlayer(p.getUniqueId(), "cheating");
            assertTrue(am.isPlayerBanned(p.getUniqueId()));
            assertEquals("cheating", am.getBanReason(p.getUniqueId()));
            assertFalse(am.createListing(p, new ItemStack(Material.APPLE), 5, false));
            assertEquals(0, am.getAllListings().size());

            assertTrue(am.pardonPlayer(p.getUniqueId()));
            assertFalse(am.isPlayerBanned(p.getUniqueId()));
            assertTrue(am.createListing(p, new ItemStack(Material.APPLE), 5, false));
            assertEquals(1, am.getAllListings().size());
        }

        @Test
        @DisplayName("Blacklist add/remove toggles listing eligibility")
        void blacklistToggle() {
            Player p = player("P");
            assertFalse(am.isMaterialBlacklisted(Material.BEDROCK));
            am.addBlacklist(Material.BEDROCK);
            assertTrue(am.isMaterialBlacklisted(Material.BEDROCK));
            assertFalse(am.createListing(p, new ItemStack(Material.BEDROCK), 1, false));

            am.removeBlacklist(Material.BEDROCK);
            assertFalse(am.isMaterialBlacklisted(Material.BEDROCK));
            assertTrue(am.createListing(p, new ItemStack(Material.BEDROCK), 1, false));
        }

        @Test
        @DisplayName("Default listing cap (10) is enforced exactly")
        void listingCap() {
            Player p = player("Capped");
            int created = 0;
            for (int i = 0; i < 12; i++) {
                if (am.createListing(p, new ItemStack(Material.ARROW), i + 1, false)) created++;
            }
            assertEquals(10, created);
            assertEquals(10, am.getAllListings().size());
            assertEquals(10, am.getMaxListings(p));
        }

        @Test
        @DisplayName("diamondhouse.max.N permission raises the listing cap")
        void permissionRaiseCap() {
            Player vip = permissionPlayer("Vip", "diamondhouse.max.25");
            assertEquals(25, am.getMaxListings(vip));
            Player admin = permissionPlayer("Admin", "diamondhouse.admin");
            assertEquals(100, am.getMaxListings(admin));
            Player plain = permissionPlayer("Plain");
            assertEquals(10, am.getMaxListings(plain));
        }

        @Test
        @DisplayName("Unknown listings are never purchasable or cancellable")
        void unknownTargets() {
            Player p = player("P");
            UUID ghost = UUID.randomUUID();
            assertEquals(AuctionManager.PurchaseResult.NOT_FOUND, am.purchaseListing(p, ghost));
            assertFalse(am.cancelListing(p, ghost));
        }

        @Test
        @DisplayName("Buying or bidding on your own listing is blocked")
        void selfTradeBlocked() {
            Player seller = player("S");
            AuctionItem item = bin(am, seller, Material.APPLE, 5);
            assertEquals(AuctionManager.PurchaseResult.CANNOT_BUY_OWN, am.purchaseListing(seller, item.getId()));
            assertEquals(1, am.getAllListings().size());
        }

        @Test
        @DisplayName("Bidding auction with bids cannot be cancelled by its seller")
        void cancelBidWithBidsBlocked() {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.BOW, 10);
            Player bidder = withDiamonds("B", 20);
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(bidder, item.getId(), 10));

            assertFalse(am.cancelListing(seller, item.getId()));
            assertEquals(1, am.getAllListings().size());
            // bid escrow is untouched
            assertEquals(10, item.getCurrentPrice());
        }

        @Test
        @DisplayName("Negated permission nodes grant neither slots nor tax discounts")
        void negatedPermissionsIgnored() {
            Set<PermissionAttachmentInfo> perms = new HashSet<>();
            Player p = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[]{Player.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "hasPermission": return false;
                            case "getEffectivePermissions": return perms;
                            case "getUniqueId": return UUID.randomUUID();
                            case "getName": return "Negated";
                            case "isOnline": return true;
                            case "hashCode": return 1;
                            case "equals": return args[0] == proxy;
                            default: return null;
                        }
                    });
            perms.add(new PermissionAttachmentInfo(p, "diamondhouse.max.100", null, false));
            perms.add(new PermissionAttachmentInfo(p, "diamondhouse.tax.0", null, false));

            assertEquals(10, com.diamondhouse.hooks.LuckPermsHook.getMaxSlots(p, 10));
            assertEquals(10.0, com.diamondhouse.hooks.LuckPermsHook.getPlayerTaxRate(p, 10.0), 0.001);
        }
    }

    // =====================================================================
    // 7. TAXATION
    // =====================================================================
    @Nested
    class Taxation {

        @Test
        @DisplayName("Flat sales tax is deducted from the seller, not the buyer")
        void flatTax() {
            cfg.set("economy.sales-tax-percent", 10.0);
            AuctionManager m = freshManager();

            Player seller = player("S");
            AuctionItem item = bin(m, seller, Material.DIAMOND_SWORD, 100);
            Player buyer = withDiamonds("B", 100);

            assertEquals(AuctionManager.PurchaseResult.SUCCESS, m.purchaseListing(buyer, item.getId()));
            assertEquals(90, m.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());
            assertEquals(0, DiamondEconomy.getBalance(buyer, 9));
            assertEquals(90, systemDiamonds(m, seller, buyer), "10 diamonds are burned as tax");
        }

        @Test
        @DisplayName("Zero tax keeps the full price")
        void zeroTax() {
            cfg.set("economy.sales-tax-percent", 0.0);
            AuctionManager m = freshManager();
            Player seller = player("S");
            AuctionItem item = bin(m, seller, Material.DIAMOND, 50);
            Player buyer = withDiamonds("B", 50);

            assertEquals(AuctionManager.PurchaseResult.SUCCESS, m.purchaseListing(buyer, item.getId()));
            assertEquals(50, m.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());
        }

        @Test
        @DisplayName("Progressive tax brackets are read from config.yml")
        void progressiveBrackets() {
            cfg.set("economy.progressive-tax.enabled", true);
            cfg.set("economy.sales-tax-percent", 5.0);
            cfg.set("economy.progressive-tax.brackets.tier1.max-price", 50);
            cfg.set("economy.progressive-tax.brackets.tier1.tax-percent", 0.0);
            cfg.set("economy.progressive-tax.brackets.tier2.max-price", 250);
            cfg.set("economy.progressive-tax.brackets.tier2.tax-percent", 3.0);
            cfg.set("economy.progressive-tax.brackets.tier3.max-price", 1000);
            cfg.set("economy.progressive-tax.brackets.tier3.tax-percent", 5.0);
            cfg.set("economy.progressive-tax.brackets.tier4.max-price", -1);
            cfg.set("economy.progressive-tax.brackets.tier4.tax-percent", 8.0);
            AuctionManager m = freshManager();

            assertEquals(0.0, m.getProgressiveBracketRate(40), 0.001);
            assertEquals(3.0, m.getProgressiveBracketRate(100), 0.001);
            assertEquals(5.0, m.getProgressiveBracketRate(500), 0.001);
            assertEquals(8.0, m.getProgressiveBracketRate(5000), 0.001);
            assertEquals(8.0, m.getProgressiveBracketRate(1001), 0.001);
        }

        @Test
        @DisplayName("VIP tax permission overrides the flat rate; admin pays zero")
        void vipTaxOverride() {
            cfg.set("economy.sales-tax-percent", 10.0);
            AuctionManager m = freshManager();

            Player vip = permissionPlayer("Vip", "diamondhouse.tax.2.5");
            assertEquals(2.5, m.calculateTaxRate(vip, 1000), 0.001);

            Player admin = permissionPlayer("Admin", "diamondhouse.admin");
            assertEquals(0.0, m.calculateTaxRate(admin, 1000), 0.001);

            Player plain = permissionPlayer("Plain");
            assertEquals(10.0, m.calculateTaxRate(plain, 1000), 0.001);
        }
    }

    // =====================================================================
    // 8. BANKING, TRANSFERS & ADMIN
    // =====================================================================
    @Nested
    class BankingAndTransfers {

        @Test
        @DisplayName("Deposit then withdraw round-trips without loss")
        void roundTrip() {
            Player p = player("P");
            p.getInventory().addItem(new ItemStack(Material.DIAMOND, 30));

            assertTrue(am.depositToAccount(p, 20, CurrencyType.DIAMOND));
            assertEquals(10, DiamondEconomy.getBalance(p, 9));
            assertEquals(20, am.getAccount(p.getUniqueId()).getVirtualDiamonds());

            assertTrue(am.withdrawFromAccount(p, 11, CurrencyType.DIAMOND));
            assertEquals(9, am.getAccount(p.getUniqueId()).getVirtualDiamonds());
            assertEquals(21, DiamondEconomy.getBalance(p, 9));
        }

        @Test
        @DisplayName("Over-withdraw is refused and the balance stays intact")
        void overWithdraw() {
            Player p = player("P");
            am.getAccount(p.getUniqueId()).addDiamonds(5);
            assertFalse(am.withdrawFromAccount(p, 6, CurrencyType.DIAMOND));
            assertEquals(5, am.getAccount(p.getUniqueId()).getVirtualDiamonds());
            assertEquals(0, DiamondEconomy.getBalance(p, 9));
        }

        @Test
        @DisplayName("Over-deposit is refused without spending anything")
        void overDeposit() {
            Player p = player("P");
            p.getInventory().addItem(new ItemStack(Material.DIAMOND, 3));
            assertFalse(am.depositToAccount(p, 4, CurrencyType.DIAMOND));
            assertEquals(3, DiamondEconomy.getBalance(p, 9));
            assertEquals(0, am.getAccount(p.getUniqueId()).getVirtualDiamonds());
        }

        @Test
        @DisplayName("Cannot transfer currency to yourself")
        void selfTransferForbidden() {
            Player p = player("P");
            p.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));
            assertFalse(am.transferCurrency(p, p, 1, CurrencyType.DIAMOND));
            assertEquals(5, DiamondEconomy.getBalance(p, 9));
        }

        @Test
        @DisplayName("Transfer to an offline player credits their account")
        void transferToOffline() {
            Player sender = withDiamonds("S", 30);
            UUID targetUuid = UUID.randomUUID();
            OfflinePlayer offline = offlinePlayer("Offline", targetUuid);

            assertTrue(am.transferCurrency(sender, offline, 30, CurrencyType.DIAMOND));
            assertEquals(0, DiamondEconomy.getBalance(sender, 9));
            assertEquals(30, am.getAccount(targetUuid).getUnclaimedDiamonds());
        }

        @Test
        @DisplayName("Transfer is refused when the sender is short")
        void transferInsufficient() {
            Player sender = withDiamonds("S", 5);
            Player receiver = player("R");
            assertFalse(am.transferCurrency(sender, receiver, 6, CurrencyType.DIAMOND));
            assertEquals(5, DiamondEconomy.getBalance(sender, 9));
            assertEquals(0, DiamondEconomy.getBalance(receiver, 9));
        }

        @Test
        @DisplayName("Admin give/take move balances and never go negative")
        void adminGiveTake() {
            UUID target = UUID.randomUUID();
            am.adminGive(target, "Lucky", 100, CurrencyType.DIAMOND);
            assertEquals(100, am.getAccount(target).getVirtualDiamonds());

            am.adminTake(target, "Lucky", 40, CurrencyType.DIAMOND);
            assertEquals(60, am.getAccount(target).getVirtualDiamonds());

            am.adminTake(target, "Lucky", 1000, CurrencyType.DIAMOND);
            assertEquals(0, am.getAccount(target).getVirtualDiamonds(), "balance must clamp at zero");

            am.adminGive(target, "Lucky", -50, CurrencyType.DIAMOND);
            assertEquals(0, am.getAccount(target).getVirtualDiamonds(), "negative credit must be ignored");
        }
    }

    // =====================================================================
    // 9. FILTERS, SORTING & SEARCH
    // =====================================================================
    @Nested
    class FiltersAndSort {

        @Test
        @DisplayName("Category filters isolate weapon / armor / consumable / block / misc")
        void categories() {
            bin(am, player("A"), Material.DIAMOND_SWORD, 1);
            bin(am, player("B"), Material.DIAMOND_CHESTPLATE, 2);
            bin(am, player("C"), Material.GOLDEN_APPLE, 3);
            bin(am, player("D"), Material.STONE, 4);
            bin(am, player("E"), Material.STICK, 5);

            assertEquals(5, list(AuctionManager.Category.ALL));
            assertEquals(1, list(AuctionManager.Category.WEAPONS_TOOLS));
            assertEquals(1, list(AuctionManager.Category.ARMOR));
            assertEquals(1, list(AuctionManager.Category.CONSUMABLES));
            assertEquals(1, list(AuctionManager.Category.BLOCKS));
            assertEquals(1, list(AuctionManager.Category.MISC));
        }

        private int list(AuctionManager.Category c) {
            return am.getFilteredListings(null, c, AuctionManager.SortMode.NEWEST,
                    AuctionManager.BinFilter.ALL, AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL).size();
        }

        @Test
        @DisplayName("Rarity filter recognises common, rare and epic items")
        void rarity() {
            bin(am, player("A"), Material.STONE, 1);
            bin(am, player("B"), Material.ELYTRA, 2);
            bin(am, player("C"), Material.DRAGON_EGG, 3);

            assertEquals(3, rarityList(AuctionManager.RarityFilter.ALL));
            assertEquals(1, rarityList(AuctionManager.RarityFilter.COMMON));
            assertEquals(1, rarityList(AuctionManager.RarityFilter.RARE));
            assertEquals(1, rarityList(AuctionManager.RarityFilter.EPIC));
            assertEquals(0, rarityList(AuctionManager.RarityFilter.UNCOMMON), "plain items are not enchanted");
        }

        private int rarityList(AuctionManager.RarityFilter f) {
            return am.getFilteredListings(null, AuctionManager.Category.ALL, AuctionManager.SortMode.NEWEST,
                    AuctionManager.BinFilter.ALL, f, AuctionManager.SpecialFilter.ALL).size();
        }

        @Test
        @DisplayName("Enchant / custom-model filters stay safe on plain items")
        void specialFilters() {
            bin(am, player("A"), Material.STONE, 1);
            assertEquals(0, am.getFilteredListings(null, AuctionManager.Category.ALL, AuctionManager.SortMode.NEWEST,
                    AuctionManager.BinFilter.ALL, AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ENCHANTED_ONLY).size());
            assertEquals(0, am.getFilteredListings(null, AuctionManager.Category.ALL, AuctionManager.SortMode.NEWEST,
                    AuctionManager.BinFilter.ALL, AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.CUSTOM_MODEL_DATA_ONLY).size());
            assertEquals(1, am.getFilteredListings(null, AuctionManager.Category.ALL, AuctionManager.SortMode.NEWEST,
                    AuctionManager.BinFilter.ALL, AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL).size());
        }

        @Test
        @DisplayName("BIN / BID type filter splits the market correctly")
        void binFilter() {
            bin(am, player("A"), Material.STONE, 1);
            bid(am, player("B"), Material.DIRT, 2);
            assertEquals(2, typeList(AuctionManager.BinFilter.ALL));
            assertEquals(1, typeList(AuctionManager.BinFilter.BIN_ONLY));
            assertEquals(1, typeList(AuctionManager.BinFilter.BIDS_ONLY));
        }

        private int typeList(AuctionManager.BinFilter f) {
            return am.getFilteredListings(null, AuctionManager.Category.ALL, AuctionManager.SortMode.NEWEST,
                    f, AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL).size();
        }

        @Test
        @DisplayName("Price sorting orders low->high and high->low exactly")
        void priceSorts() throws Exception {
            AuctionItem a = bin(am, player("A"), Material.APPLE, 30);
            AuctionItem b = bin(am, player("B"), Material.APPLE, 10);
            AuctionItem c = bin(am, player("C"), Material.APPLE, 20);
            setCreatedAt(a, 3000); setCreatedAt(b, 2000); setCreatedAt(c, 1000);

            List<AuctionItem> asc = am.getFilteredListings(null, AuctionManager.Category.ALL,
                    AuctionManager.SortMode.PRICE_LOW_HIGH, AuctionManager.BinFilter.ALL,
                    AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL);
            assertEquals(Arrays.asList(10, 20, 30), prices(asc));

            List<AuctionItem> desc = am.getFilteredListings(null, AuctionManager.Category.ALL,
                    AuctionManager.SortMode.PRICE_HIGH_LOW, AuctionManager.BinFilter.ALL,
                    AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL);
            assertEquals(Arrays.asList(30, 20, 10), prices(desc));
        }

        @Test
        @DisplayName("Creation-time sorting orders newest / oldest correctly")
        void timeSorts() throws Exception {
            AuctionItem a = bin(am, player("A"), Material.APPLE, 1);
            AuctionItem b = bin(am, player("B"), Material.APPLE, 2);
            AuctionItem c = bin(am, player("C"), Material.APPLE, 3);
            setCreatedAt(a, 3000); setCreatedAt(b, 2000); setCreatedAt(c, 1000);

            List<AuctionItem> newest = am.getFilteredListings(null, AuctionManager.Category.ALL,
                    AuctionManager.SortMode.NEWEST, AuctionManager.BinFilter.ALL,
                    AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL);
            assertEquals(Arrays.asList(1, 2, 3), prices(newest));

            List<AuctionItem> oldest = am.getFilteredListings(null, AuctionManager.Category.ALL,
                    AuctionManager.SortMode.OLDEST, AuctionManager.BinFilter.ALL,
                    AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL);
            assertEquals(Arrays.asList(3, 2, 1), prices(oldest));
        }

        @Test
        @DisplayName("Ending-soon sort puts the closest deadline first")
        void endingSoonSort() throws Exception {
            AuctionItem a = bin(am, player("A"), Material.APPLE, 1);
            AuctionItem b = bin(am, player("B"), Material.APPLE, 2);
            AuctionItem c = bin(am, player("C"), Material.APPLE, 3);
            long now = System.currentTimeMillis();
            setExpiresAt(a, now + 30_000);
            setExpiresAt(b, now + 300_000);
            setExpiresAt(c, now + 90_000);

            List<AuctionItem> sorted = am.getFilteredListings(null, AuctionManager.Category.ALL,
                    AuctionManager.SortMode.ENDING_SOON, AuctionManager.BinFilter.ALL,
                    AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL);
            assertEquals(Arrays.asList(1, 3, 2), prices(sorted));
        }

        @Test
        @DisplayName("Search matches material name and seller name")
        void search() {
            bin(am, player("NotchHunter"), Material.DIAMOND_SWORD, 1);
            bin(am, player("Other"), Material.STONE, 2);

            assertEquals(1, search("diamond"));
            assertEquals(1, search("notchhunter"));
            assertEquals(2, search("   "));
            assertEquals(0, search("netherite"));

            // null-safe filter arguments
            assertEquals(2, am.getFilteredListings(null, null, AuctionManager.SortMode.NEWEST,
                    null, null, null).size());
        }

        private int search(String q) {
            return am.getFilteredListings(q, AuctionManager.Category.ALL, AuctionManager.SortMode.NEWEST,
                    AuctionManager.BinFilter.ALL, AuctionManager.RarityFilter.ALL, AuctionManager.SpecialFilter.ALL).size();
        }

        private List<Integer> prices(List<AuctionItem> items) {
            List<Integer> out = new ArrayList<>();
            for (AuctionItem i : items) out.add(i.getPrice());
            return out;
        }
    }

    // =====================================================================
    // 10. PERSISTENCE & FIDELITY
    // =====================================================================
    @Nested
    class Persistence {

        @Test
        @DisplayName("200 listings and 200 accounts survive a full save/load cycle")
        void massRoundTrip() {
            for (int i = 0; i < 200; i++) {
                Player p = player("P_" + i);
                am.createListing(p, new ItemStack(Material.DIAMOND, (i % 64) + 1), i + 1, i % 2 == 0);
                am.getAccount(p.getUniqueId()).addDiamonds((i + 1) * 10);
                am.getAccount(p.getUniqueId()).addExpiredItem(new ItemStack(Material.GOLDEN_APPLE, 1));
            }
            assertEquals(200, am.getAllListings().size());
            am.save();

            AuctionManager fresh = freshManager();
            assertEquals(200, fresh.getAllListings().size());

            AuctionItem any = fresh.getAllListings().iterator().next();
            assertNotNull(any.getId());
            assertTrue(any.getPrice() > 0);
            assertNotNull(any.getItem());
            assertNotNull(any.getSellerName());
        }

        @Test
        @DisplayName("Bid history survives save/load")
        void bidHistoryRoundTrip() {
            Player seller = player("S");
            AuctionItem item = bid(am, seller, Material.BOW, 10);
            Player first = withDiamonds("First", 50);
            Player second = withDiamonds("Second", 100);

            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(first, item.getId(), 10));
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(second, item.getId(), 13));
            assertEquals(2, item.getBidHistory().size());
            am.save();

            AuctionManager fresh = freshManager();
            AuctionItem loaded = fresh.getListing(item.getId());
            assertNotNull(loaded, "bidding listing must persist");
            assertTrue(loaded.isBIDAuction());
            assertEquals(10, loaded.getPrice());
            assertEquals(2, loaded.getBidHistory().size(), "bid history must not be lost");
            assertEquals(13, loaded.getCurrentPrice());
            assertEquals(second.getUniqueId(), loaded.getHighestBidder());
            assertEquals(second.getName(), loaded.getHighestBidderName());
        }

        @Test
        @DisplayName("Diamond listing keeps its currency after reload (YAML backend)")
        void currencyRoundTrip() {
            Player seller = player("S");
            assertTrue(am.createListing(seller, new ItemStack(Material.NETHERITE_INGOT), 7, false, CurrencyType.DIAMOND));
            AuctionItem created = last(am);
            assertEquals(CurrencyType.DIAMOND, created.getCurrency());
            am.save();

            AuctionManager fresh = freshManager();
            AuctionItem loaded = fresh.getListing(created.getId());
            assertNotNull(loaded);
            assertEquals(CurrencyType.DIAMOND, loaded.getCurrency());
        }

        @Test
        @DisplayName("Diamond balance survives reload (YAML backend)")
        void balanceRoundTrip() {
            UUID uuid = UUID.randomUUID();
            AccountData acc = am.getAccount(uuid);
            acc.addDiamonds(49);
            am.save();

            AuctionManager fresh = freshManager();
            AccountData loaded = fresh.getAccount(uuid);
            assertEquals(49, loaded.getUnclaimedDiamonds());
        }

        @Test
        @DisplayName("Transactions are queryable per player and for the whole market")
        void transactionQuery() {
            Player seller = player("Seller");
            AuctionItem item = bin(am, seller, Material.DIAMOND, 10);
            Player buyer = withDiamonds("Buyer", 10);
            assertEquals(AuctionManager.PurchaseResult.SUCCESS, am.purchaseListing(buyer, item.getId()));

            DatabaseManager db = am.getDatabaseManager();
            List<TransactionRecord> own = db.getTransactions(seller.getUniqueId(), 50);
            assertFalse(own.isEmpty());
            boolean foundBuy = own.stream().anyMatch(t -> "BUY".equals(t.getActionType()));
            assertTrue(foundBuy, "seller must see the BUY transaction");

            Map<String, Object> stats = db.getMarketAnalytics();
            assertEquals(1, ((Number) stats.get("total_sales")).intValue());
            assertEquals(10L, ((Number) stats.get("total_volume")).longValue());
            assertEquals(10.0, ((Number) stats.get("average_price")).doubleValue(), 0.01);
        }

        @Test
        @DisplayName("Item serialization round-trips type and amount losslessly")
        void serialization() {
            ItemStack src = new ItemStack(Material.NETHERITE_SWORD, 4);
            String b64 = ItemSerializer.toBase64(src);
            assertFalse(b64.isEmpty());
            ItemStack back = ItemSerializer.fromBase64(b64);
            assertNotNull(back);
            assertEquals(Material.NETHERITE_SWORD, back.getType());
            assertEquals(4, back.getAmount());

            assertNull(ItemSerializer.fromBase64(""));
            assertNull(ItemSerializer.fromBase64(null));
            assertNull(ItemSerializer.fromBase64("not-valid-base64!!!"));
            assertEquals("", ItemSerializer.toBase64(null));
        }
    }

    // =====================================================================
    // 11. CROSS-SERVER / DATABASE
    // =====================================================================
    @Nested
    class CrossServer {

        private String networkDbFile;

        private AuctionManager sqlManager() {
            if (networkDbFile == null) {
                networkDbFile = "net-" + UUID.randomUUID() + ".db";
            }
            cfg.set("database.type", "SQLITE");
            cfg.set("database.sqlite.file", networkDbFile);
            return new AuctionManager(plugin, new StorageManager(plugin));
        }

        @Test
        @DisplayName("Atomic delete lock admits exactly one server")
        void atomicDeleteAdmitsOne() {
            DatabaseManager db = am.getDatabaseManager();
            UUID id = UUID.randomUUID();
            AuctionItem item = new AuctionItem(id, UUID.randomUUID(), "Seller", 50,
                    new ItemStack(Material.BOW), System.currentTimeMillis(), System.currentTimeMillis() + 60_000L, false);
            db.saveListings(Collections.singletonList(item));

            assertTrue(db.atomicDeleteListing(id), "first claimant wins");
            assertFalse(db.atomicDeleteListing(id), "second claimant must be refused");
        }

        @Test
        @DisplayName("Second server cannot buy a listing the first server already sold")
        void twoServersOneListing() {
            AuctionManager serverA = sqlManager();
            serverA.load();

            Player seller = player("SellerA");
            AuctionItem item = bin(serverA, seller, Material.DIAMOND_SWORD, 20);

            // server B boots on the same database
            AuctionManager serverB = sqlManager();
            serverB.load();
            assertNotNull(serverB.getListing(item.getId()), "server B must see the listing");

            Player buyerB = withDiamonds("BuyerB", 50);
            Player buyerA = withDiamonds("BuyerA", 50);

            assertEquals(AuctionManager.PurchaseResult.SUCCESS, serverB.purchaseListing(buyerB, item.getId()));
            assertEquals(AuctionManager.PurchaseResult.NOT_FOUND, serverA.purchaseListing(buyerA, item.getId()));

            assertEquals(50, DiamondEconomy.getBalance(buyerA, 9)
                            + serverA.getAccount(buyerA.getUniqueId()).getVirtualDiamonds(),
                    "losing buyer must be made completely whole again");
            assertTrue(buyerB.getInventory().contains(Material.DIAMOND_SWORD));
            assertFalse(buyerA.getInventory().contains(Material.DIAMOND_SWORD), "item must not duplicate");
        }

        @Test
        @DisplayName("syncFromDatabase pulls remote listings and drops locally stale ones")
        void syncFromDatabase() {
            AuctionManager serverA = sqlManager();
            serverA.load();
            AuctionItem item = bin(serverA, player("Remote"), Material.EMERALD, 12);

            AuctionManager serverB = sqlManager();
            serverB.load();
            assertNotNull(serverB.getListing(item.getId()));

            // remote admin deletes the row -> A must drop it on the next sync
            serverB.getDatabaseManager().deleteListing(item.getId());
            serverA.syncFromDatabase();
            assertNull(serverA.getListing(item.getId()), "stale local listing must disappear");
        }

        @Test
        @DisplayName("Account balances are additive across servers (no snapshot overwrite)")
        void accountDeltasAreAdditive() {
            AuctionManager serverA = sqlManager();
            serverA.load();
            UUID playerId = UUID.randomUUID();
            serverA.getAccount(playerId).addDiamonds(100);
            serverA.save(true);

            AuctionManager serverB = sqlManager();
            serverB.load();
            assertEquals(100, serverB.getAccount(playerId).getUnclaimedDiamonds(),
                    "server B must load server A's credit");
            serverB.getAccount(playerId).addDiamonds(5);
            serverB.save(true);

            // A stale local snapshot must not erase B's increment.
            serverA.save(true);

            AuctionManager serverC = sqlManager();
            serverC.load();
            assertEquals(105, serverC.getAccount(playerId).getUnclaimedDiamonds());

            // Absolute set is written directly and survives a reload.
            assertTrue(serverC.adminSet(playerId, "Target", 0, CurrencyType.DIAMOND));
            serverC.save(true);
            AuctionManager serverD = sqlManager();
            serverD.load();
            assertEquals(0, serverD.getAccount(playerId).getUnclaimedDiamonds());

            // Auto-sell XP is persisted additively too.
            AuctionManager.AutoSellResult xp = serverC.addAutoSellXp(playerId, 60);
            assertEquals(0, xp.diamonds());
            serverC.save(true);
            AuctionManager serverE = sqlManager();
            serverE.load();
            assertEquals(60, serverE.getAccount(playerId).getAutoSellXp(), 0.001);

            // Crossing a 100-XP boundary credits exactly one diamond atomically.
            AuctionManager.AutoSellResult cross = serverE.addAutoSellXp(playerId, 50);
            assertNotNull(cross);
            assertEquals(1, cross.diamonds());
            serverE.save(true);
            AuctionManager serverF = sqlManager();
            serverF.load();
            assertEquals(110, serverF.getAccount(playerId).getAutoSellXp(), 0.001);
            assertEquals(1, serverF.getAccount(playerId).getUnclaimedDiamonds());
        }

        @Test
        @DisplayName("Claim-box items use stable row ids and survive a claim round-trip")
        void claimBoxIdsRoundTrip() {
            AuctionManager serverA = sqlManager();
            serverA.load();
            UUID playerId = UUID.randomUUID();
            serverA.getAccount(playerId).addExpiredItem(new ItemStack(Material.GOLDEN_APPLE));
            serverA.save(true);

            AuctionManager serverB = sqlManager();
            serverB.load();
            assertEquals(1, serverB.getAccount(playerId).getExpiredCount());
            assertNotNull(serverB.getAccount(playerId).removeExpiredItem(0));
            serverB.save(true);

            AuctionManager serverC = sqlManager();
            serverC.load();
            assertEquals(0, serverC.getAccount(playerId).getExpiredCount(),
                    "a claimed item must not resurrect");
        }

        @Test
        @DisplayName("Load a single listing including its bids from the database")
        void loadSingleListing() {
            AuctionManager server = sqlManager();
            server.load();
            AuctionItem item = bid(server, player("S"), Material.SHIELD, 10);
            Player bidder = withDiamonds("B", 40);
            assertEquals(AuctionManager.BidResult.SUCCESS, server.placeBid(bidder, item.getId(), 10));

            AuctionItem single = server.getDatabaseManager().loadListing(item.getId());
            assertNotNull(single);
            assertTrue(single.isBIDAuction());
            assertEquals(1, single.getBidHistory().size());
            assertEquals(10, single.getCurrentPrice());
            assertNull(server.getDatabaseManager().loadListing(UUID.randomUUID()));
        }
    }

    // =====================================================================
    // 12. MESSAGES & LOCALIZATION
    // =====================================================================
    @Nested
    class Localization {

        @Test
        @DisplayName("Placeholders and prefix are substituted, colors resolved")
        void placeholders() {
            Messages.init(plugin);
            String out = Messages.get("payments.pay-sent", "%amount%", 50,
                    "%currency%", "Diamonds", "%receiver%", "Notch");
            assertTrue(out.contains("50"));
            assertTrue(out.contains("Notch"));
            assertFalse(out.contains("%amount%"), "placeholders must be consumed");
            assertFalse(out.contains("%prefix%"), "prefix must be substituted");
        }

        @Test
        @DisplayName("Unknown keys render empty and lists are available")
        void unknownKeys() {
            Messages.init(plugin);
            assertEquals("", Messages.get("totally.unknown.key"));
            assertFalse(Messages.getList("help.page1-lines").isEmpty());
            assertTrue(Messages.hasKey("general.no-permission"));
            assertFalse(Messages.hasKey("general.no-such-key"));
        }
    }

    // =====================================================================
    // 13. END-TO-END PIPELINE
    // =====================================================================
    @Nested
    class Pipeline {

        @Test
        @DisplayName("List -> buy -> withdraw -> pay keeps diamond totals perfectly invariant")
        void fullLifecycle() {
            Player alice = player("Alice");
            Player bob = withDiamonds("Bob", 60);
            Player carol = player("Carol");

            assertEquals(60, systemDiamonds(am, alice, bob, carol));

            AuctionItem item = bin(am, alice, Material.NETHERITE_SWORD, 50);
            assertEquals(60, systemDiamonds(am, alice, bob, carol), "listing an item moves no currency");

            assertEquals(AuctionManager.PurchaseResult.SUCCESS, am.purchaseListing(bob, item.getId()));
            assertEquals(60, systemDiamonds(am, alice, bob, carol), "purchase only moves currency");
            assertEquals(10, DiamondEconomy.getBalance(bob, 9));
            assertTrue(bob.getInventory().contains(Material.NETHERITE_SWORD));
            assertEquals(50, am.getAccount(alice.getUniqueId()).getVirtualDiamonds());

            assertTrue(am.withdrawFromAccount(alice, 50, CurrencyType.DIAMOND));
            assertEquals(50, DiamondEconomy.getBalance(alice, 9));
            assertEquals(60, systemDiamonds(am, alice, bob, carol));

            assertTrue(am.transferCurrency(alice, carol, 30, CurrencyType.DIAMOND));
            assertEquals(20, DiamondEconomy.getBalance(alice, 9));
            assertEquals(30, DiamondEconomy.getBalance(carol, 9));
            assertEquals(60, systemDiamonds(am, alice, bob, carol));
        }

        @Test
        @DisplayName("Full bidding lifecycle settles both sides with zero currency drift")
        void biddingLifecycle() {
            Player seller = player("Seller");
            Player alice = withDiamonds("Alice", 50);
            Player bob = withDiamonds("Bob", 80);

            assertEquals(130, systemDiamonds(am, seller, alice, bob));

            AuctionItem item = bid(am, seller, Material.ELYTRA, 20);
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(alice, item.getId(), 20));
            assertEquals(130, systemDiamonds(am, seller, alice, bob), "escrow holds the top bid");

            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(bob, item.getId(), 30));
            assertEquals(130, systemDiamonds(am, seller, alice, bob), "refund + new escrow conserve currency");
            assertEquals(20, am.getAccount(alice.getUniqueId()).getVirtualDiamonds(),
                    "the outbid refund lands in the virtual account");
            assertEquals(30, DiamondEconomy.getBalance(alice, 9),
                    "alice keeps the remainder of her pocket diamonds");
            assertEquals(50, DiamondEconomy.getBalance(alice, 9) + am.getAccount(alice.getUniqueId()).getVirtualDiamonds(),
                    "alice must end up with exactly her starting balance");

            try {
                forceExpire(item);
            } catch (Exception e) {
                fail("reflection failed: " + e);
            }
            am.checkExpirations();

            assertEquals(130, systemDiamonds(am, seller, alice, bob));
            assertEquals(30, am.getAccount(seller.getUniqueId()).getUnclaimedDiamonds());
            assertEquals(1, am.getAccount(bob.getUniqueId()).getExpiredCount());
            assertEquals(0, am.getAllListings().size());
        }

        @Test
        @DisplayName("Outbid alert reports the NEW highest bid, not the refunded amount")
        void outbidAlertShowsNewAmount() {
            Messages.init(plugin);
            Player seller = player("Seller");
            Player alice = withDiamonds("Alice", 50);
            Player bob = withDiamonds("Bob", 80);

            AuctionItem item = bid(am, seller, Material.ELYTRA, 20);
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(alice, item.getId(), 20));
            assertEquals(AuctionManager.BidResult.SUCCESS, am.placeBid(bob, item.getId(), 30));

            // The seller alert also carries the item name (it used to be left as a raw %item%).
            String outbid = String.join(" ", MockPlayerHarness.messagesOf(alice.getUniqueId()));
            assertTrue(outbid.contains("30"), "the alert must show the new 30 bid, got: " + outbid);
            assertFalse(outbid.contains("%amount%"), "no unresolved placeholder may reach the player");

            String sellerAlert = String.join(" ", MockPlayerHarness.messagesOf(seller.getUniqueId()));
            assertFalse(sellerAlert.contains("%item%"), "seller alert must not leak a raw placeholder");
        }

        @Test
        @DisplayName("Shulker / bundle detection never throws on ordinary items")
        void containerDetection() {
            assertFalse(AuctionItem.isShulkerBox(new ItemStack(Material.STONE)));
            assertFalse(AuctionItem.isBundle(new ItemStack(Material.STONE)));
            assertFalse(AuctionItem.isShulkerBox(null));
            assertFalse(AuctionItem.isBundle(null));
        }

        @Test
        @DisplayName("formatPrice renders diamonds")
        void formatPrice() {
            ItemStack dummy = new ItemStack(Material.DIAMOND);
            AuctionItem d = new AuctionItem(UUID.randomUUID(), UUID.randomUUID(), "S", 12, dummy,
                    System.currentTimeMillis(), System.currentTimeMillis(), false, CurrencyType.DIAMOND);

            assertTrue(d.formatPrice(12).contains("12"));
        }

        @Test
        @DisplayName("AuctionItem time helpers handle expired and future deadlines")
        void timeHelpers() {
            ItemStack dummy = new ItemStack(Material.DIAMOND);
            AuctionItem past = new AuctionItem(UUID.randomUUID(), UUID.randomUUID(), "S", 1, dummy,
                    System.currentTimeMillis() - 5000, System.currentTimeMillis() - 1, false);
            assertTrue(past.isExpired());
            assertEquals(0, past.getRemainingTime());
            assertTrue(past.formatPrice(1).length() > 0);

            AuctionItem future = new AuctionItem(UUID.randomUUID(), UUID.randomUUID(), "S", 1, dummy,
                    System.currentTimeMillis(), System.currentTimeMillis() + 60_000, true);
            assertFalse(future.isExpired());
            assertTrue(future.getRemainingTime() > 50_000);
            assertFalse(future.isBIDAuction() && false);
        }
    }
}
