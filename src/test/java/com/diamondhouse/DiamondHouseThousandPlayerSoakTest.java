package com.diamondhouse;

import com.diamondhouse.config.Messages;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.Bid;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.storage.StorageManager;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Heavy 1,000-concurrent-player soak & chaos test against real SQLite WAL storage
 * and two simulated network nodes (Server A + Server B) sharing one database.
 *
 * Verifies exact diamond conservation, zero deadlocks, zero uncaught exceptions,
 * zero negative balances, zero over-stacked items, and cross-server convergence.
 */
public class DiamondHouseThousandPlayerSoakTest {

    private static final int PLAYER_COUNT = 1_000;
    private static final int WORKER_THREADS = 32;
    private static final int OPERATIONS_PER_PLAYER = 8; // 8,000 mixed concurrent ops
    private static final int DIAMONDS_PER_BLOCK = 9;

    private static void forceExpire(AuctionItem item) {
        try {
            Field f = AuctionItem.class.getDeclaredField("expiresAt");
            f.setAccessible(true);
            f.setLong(item, System.currentTimeMillis() - 1_000L);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Player adminPlayer() {
        UUID id = UUID.nameUUIDFromBytes("soak-admin".getBytes(StandardCharsets.UTF_8));
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getName", "getDisplayName" -> "SoakAdmin";
                    case "hasPermission" -> "diamondhouse.admin".equals(args[0])
                            || "diamondhouse.use".equals(args[0])
                            || "diamondhouse.sell".equals(args[0]);
                    case "getEffectivePermissions" -> Collections.emptySet();
                    case "isOnline" -> true;
                    case "hashCode" -> id.hashCode();
                    case "equals" -> args[0] == proxy;
                    default -> null;
                });
    }

    @Test
    @DisplayName("Soak: 1,000 concurrent players across 2 nodes with SQLite WAL & exact conservation")
    public void thousandPlayerMultiNodeSoakSQLite() throws Exception {
        File tempDir = new File("target/test-soak-" + UUID.randomUUID());
        tempDir.mkdirs();

        Plugin plugin = TestPluginHarness.createMockPlugin(tempDir);
        YamlConfiguration cfg = (YamlConfiguration) plugin.getConfig();
        cfg.set("database.type", "SQLITE");
        cfg.set("database.sqlite.file", "soak1000.db");
        cfg.set("economy.payment-mode", "HYBRID");
        cfg.set("economy.diamonds-per-block", DIAMONDS_PER_BLOCK);
        cfg.set("economy.sales-tax-percent", 5.0);
        cfg.set("economy.bid-increase-percent", 25.0);
        cfg.set("economy.min-bin-price", 1);
        cfg.set("economy.max-bin-price", 100_000);
        cfg.set("economy.min-bid-price", 1);
        cfg.set("economy.max-bid-price", 100_000);
        cfg.set("auction.default-max-listings", 20);
        cfg.set("restrictions.blacklisted-materials", List.of("BEDROCK", "BARRIER"));
        cfg.set("restrictions.blacklisted-name-keywords", List.of("Admin Tool"));
        cfg.set("restrictions.blacklisted-lore-keywords", List.of("Soulbound"));
        Messages.init(plugin);

        AuctionManager serverA = new AuctionManager(plugin, new StorageManager(plugin));
        AuctionManager serverB = new AuctionManager(plugin, new StorageManager(plugin));
        serverA.load();
        serverB.load();

        // Create 1,000 players with mixed physical diamonds/blocks + virtual bank balances
        Player[] players = new Player[PLAYER_COUNT];
        Random setupRng = new Random(42L);
        long initialDiamonds = 0L;

        for (int i = 0; i < PLAYER_COUNT; i++) {
            Player p = MockPlayerHarness.createPlayer(UUID.randomUUID(), "Player" + i);
            players[i] = p;

            int rawPocket = 10 + setupRng.nextInt(40);
            int blocks = setupRng.nextInt(5); // up to 4 blocks (36 diamonds)
            int virtual = 50 + setupRng.nextInt(250);

            p.getInventory().addItem(new ItemStack(Material.DIAMOND, rawPocket));
            if (blocks > 0) {
                p.getInventory().addItem(new ItemStack(Material.DIAMOND_BLOCK, blocks));
            }
            serverA.getAccount(p.getUniqueId()).addDiamonds(virtual);
            initialDiamonds += rawPocket + (blocks * DIAMONDS_PER_BLOCK) + virtual;
        }
        serverA.save(true);
        serverB.syncFromDatabase();

        Player admin = adminPlayer();
        Material[] sellables = {
                Material.DIAMOND_SWORD, Material.ELYTRA, Material.BEACON, Material.SHIELD,
                Material.GOLDEN_APPLE, Material.TOTEM_OF_UNDYING, Material.NETHERITE_INGOT,
                Material.BOW, Material.CROSSBOW, Material.TRIDENT
        };

        // Shared tracking counters
        AtomicLong autoSellMinted = new AtomicLong();
        AtomicLong tradeShopMinted = new AtomicLong();
        AtomicLong adminMinted = new AtomicLong();
        AtomicLong adminBurned = new AtomicLong();

        AtomicInteger binListed = new AtomicInteger();
        AtomicInteger bidListed = new AtomicInteger();
        AtomicInteger blacklistBlocked = new AtomicInteger();
        AtomicInteger binBought = new AtomicInteger();
        AtomicInteger bidsAccepted = new AtomicInteger();
        AtomicInteger bidsRejected = new AtomicInteger();
        AtomicInteger cancelled = new AtomicInteger();
        AtomicInteger adminDeleted = new AtomicInteger();
        AtomicInteger deposits = new AtomicInteger();
        AtomicInteger withdraws = new AtomicInteger();
        AtomicInteger pays = new AtomicInteger();
        AtomicInteger autoSells = new AtomicInteger();
        AtomicInteger shopSales = new AtomicInteger();
        AtomicInteger syncRuns = new AtomicInteger();
        AtomicInteger expireSweeps = new AtomicInteger();
        AtomicInteger bansIssued = new AtomicInteger();
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger claimOps = new AtomicInteger();

        // Track every active listing id created for quick random targeting
        ConcurrentLinkedQueue<UUID> knownListingIds = new ConcurrentLinkedQueue<>();
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean running = new AtomicBoolean(true);

        ExecutorService pool = Executors.newFixedThreadPool(WORKER_THREADS);
        CountDownLatch done = new CountDownLatch(PLAYER_COUNT);
        long startMs = System.currentTimeMillis();

        // Dedicated background maintenance threads: periodic sync, save, expire
        Thread syncThread = new Thread(() -> {
            int tick = 0;
            while (running.get()) {
                try {
                    if (tick % 2 == 0) {
                        serverB.syncFromDatabase();
                    } else {
                        serverA.syncFromDatabase();
                    }
                    syncRuns.incrementAndGet();
                    tick++;
                    Thread.sleep(25);
                } catch (Throwable t) {
                    errors.add(t);
                }
            }
        }, "Soak-Sync");

        Thread expireThread = new Thread(() -> {
            while (running.get()) {
                try {
                    serverA.checkExpirations();
                    serverB.checkExpirations();
                    expireSweeps.incrementAndGet();
                    Thread.sleep(30);
                } catch (Throwable t) {
                    errors.add(t);
                }
            }
        }, "Soak-Expire");

        syncThread.start();
        expireThread.start();

        // Wait for all 1,000 players to execute OPERATIONS_PER_PLAYER randomized actions concurrently
        for (int pIdx = 0; pIdx < PLAYER_COUNT; pIdx++) {
            final int idx = pIdx;
            pool.submit(() -> {
                Random rng = new Random(10_000L + idx);
                Player me = players[idx];
                try {
                    for (int op = 0; op < OPERATIONS_PER_PLAYER; op++) {
                        // Mix both nodes (~80% serverA, ~20% serverB for cross-server races)
                        AuctionManager node = (rng.nextInt(5) == 0) ? serverB : serverA;
                        int action = rng.nextInt(100);

                        if (action < 16) {
                            // Create BIN listing
                            Material mat = sellables[rng.nextInt(sellables.length)];
                            int price = 5 + rng.nextInt(60);
                            if (node.createListing(me, new ItemStack(mat, 1), price, false, CurrencyType.DIAMOND)) {
                                binListed.incrementAndGet();
                                for (AuctionItem ai : node.getAllListings()) {
                                    if (ai.getSellerUuid().equals(me.getUniqueId())) {
                                        knownListingIds.add(ai.getId());
                                        break;
                                    }
                                }
                            }
                        } else if (action < 28) {
                            // Create BID auction
                            Material mat = sellables[rng.nextInt(sellables.length)];
                            int startPrice = 5 + rng.nextInt(30);
                            if (node.createListing(me, new ItemStack(mat, 1), startPrice, true, CurrencyType.DIAMOND)) {
                                bidListed.incrementAndGet();
                                for (AuctionItem ai : node.getAllListings()) {
                                    if (ai.getSellerUuid().equals(me.getUniqueId()) && ai.isBIDAuction()) {
                                        knownListingIds.add(ai.getId());
                                        break;
                                    }
                                }
                            }
                        } else if (action < 31) {
                            // Adversarial: blacklisted material must always be rejected
                            boolean blocked = !node.createListing(me, new ItemStack(Material.BEDROCK), 10, false);
                            if (blocked) blacklistBlocked.incrementAndGet();
                            assertTrue(blocked, "BEDROCK must never be listable");
                        } else if (action < 47) {
                            // Attempt BIN purchase (pile-on races across both nodes!)
                            UUID id = pickListing(knownListingIds, node, rng);
                            if (id != null) {
                                AuctionManager.PurchaseResult res = node.purchaseListing(me, id);
                                if (res == AuctionManager.PurchaseResult.SUCCESS) {
                                    binBought.incrementAndGet();
                                }
                            }
                        } else if (action < 62) {
                            // Attempt BID (concurrent cross-server races!)
                            UUID id = pickListing(knownListingIds, node, rng);
                            if (id != null) {
                                AuctionItem ai = node.getListing(id);
                                if (ai != null && ai.isBIDAuction()) {
                                    int minBid = ai.getNextMinBid(25.0);
                                    int bidAmt = rng.nextBoolean() ? minBid : Math.max(1, minBid - 1);
                                    AuctionManager.BidResult res = node.placeBid(me, id, bidAmt);
                                    if (res == AuctionManager.BidResult.SUCCESS) {
                                        bidsAccepted.incrementAndGet();
                                    } else {
                                        bidsRejected.incrementAndGet();
                                    }
                                }
                            }
                        } else if (action < 68) {
                            // Cancel own listing or admin expire/delete
                            UUID id = pickListing(knownListingIds, node, rng);
                            if (id != null) {
                                if (rng.nextInt(4) == 0) {
                                    if (node.cancelListing(admin, id, false, "ADMIN_DELETE")) {
                                        adminDeleted.incrementAndGet();
                                    }
                                } else {
                                    if (node.cancelListing(me, id)) {
                                        cancelled.incrementAndGet();
                                    }
                                }
                            }
                        } else if (action < 75) {
                            // Deposit pocket -> bank
                            int amt = 1 + rng.nextInt(15);
                            if (node.depositToAccount(me, amt, CurrencyType.DIAMOND)) {
                                deposits.incrementAndGet();
                            }
                        } else if (action < 82) {
                            // Withdraw bank -> pocket
                            int amt = 1 + rng.nextInt(15);
                            if (node.withdrawFromAccount(me, amt, CurrencyType.DIAMOND)) {
                                withdraws.incrementAndGet();
                            }
                        } else if (action < 88) {
                            // Peer-to-peer /pay
                            Player target = players[rng.nextInt(PLAYER_COUNT)];
                            int amt = 1 + rng.nextInt(10);
                            if (node.transferCurrency(me, target, amt, CurrencyType.DIAMOND)) {
                                pays.incrementAndGet();
                            }
                        } else if (action < 92) {
                            // AutoSell XP (fractional float values!)
                            double xp = (rng.nextInt(3) == 0) ? 33.34 : (10.0 + rng.nextInt(120));
                            AuctionManager.AutoSellResult r = node.addAutoSellXp(me.getUniqueId(), xp);
                            if (r != null) {
                                autoSellMinted.addAndGet(r.diamonds());
                                autoSells.incrementAndGet();
                            }
                        } else if (action < 94) {
                            // TradeShop atomic settlement
                            int price = 1 + rng.nextInt(10);
                            TransactionRecord tx = new TransactionRecord(0, System.currentTimeMillis(),
                                    "TRADE_SHOP_SALE", null, me.getUniqueId(), me.getName(),
                                    null, "ShopBuyer", "DIAMOND", 1, price, CurrencyType.DIAMOND, 0);
                            if (node.settleTradeShopSale(me.getUniqueId(), price, tx)) {
                                tradeShopMinted.addAndGet(price);
                                shopSales.incrementAndGet();
                            }
                        } else if (action < 95) {
                            // Force-expire a random listing for expiration race testing
                            UUID id = pickListing(knownListingIds, node, rng);
                            if (id != null) {
                                AuctionItem ai = node.getListing(id);
                                if (ai != null && rng.nextInt(2) == 0) {
                                    forceExpire(ai);
                                    node.checkExpirations();
                                }
                            }
                        } else if (action < 96) {
                            // Ban & pardon cycle
                            if (rng.nextBoolean()) {
                                node.banPlayer(me.getUniqueId(), "soak-test");
                                bansIssued.incrementAndGet();
                            } else {
                                node.pardonPlayer(me.getUniqueId());
                            }
                        } else if (action < 97) {
                            // Claim one expired entry by stable UUID
                            AccountData acc = node.getAccountReadOnly(me.getUniqueId());
                            List<AccountData.ExpiredEntry> entries = acc.getExpiredEntries();
                            if (!entries.isEmpty()) {
                                node.getAccount(me.getUniqueId()).removeExpiredEntry(entries.get(0).getId());
                                claimOps.incrementAndGet();
                            }
                        } else {
                            // Read-only churn: filters, sorts, analytics, read-only account lookup
                            AuctionManager.SortMode[] sorts = AuctionManager.SortMode.values();
                            node.getFilteredListings(
                                    rng.nextBoolean() ? "diamond" : null,
                                    AuctionManager.Category.ALL,
                                    sorts[rng.nextInt(sorts.length)],
                                    AuctionManager.BinFilter.ALL);
                            node.getAccountReadOnly(me.getUniqueId());
                            node.getDatabaseManager().getMarketAnalytics();
                            reads.incrementAndGet();
                        }
                    }
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    done.countDown();
                }
            });
        }

        boolean finished = done.await(180, TimeUnit.SECONDS);
        running.set(false);
        syncThread.join(5_000);
        expireThread.join(5_000);
        pool.shutdownNow();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        long elapsedMs = System.currentTimeMillis() - startMs;

        assertTrue(finished, "1,000-player soak test timed out (possible deadlock!)");
        assertTrue(errors.isEmpty(), "Unexpected errors during soak: " + errors.stream()
                .limit(5).map(Object::toString).toList());

        // Settle all remaining state and force both nodes to flush + converge
        for (Player p : players) {
            serverA.pardonPlayer(p.getUniqueId());
        }
        serverA.save(true);
        serverB.save(true);
        serverA.syncFromDatabase();
        serverB.syncFromDatabase();

        // Reload a completely fresh node from SQLite
        AuctionManager fresh = new AuctionManager(plugin, new StorageManager(plugin));
        fresh.load();

        // Assert Server A and Server B converged identically on listings
        assertEquals(fresh.getAllListings().size(), serverA.getAllListings().size(),
                "Server A listing count must match DB");
        assertEquals(fresh.getAllListings().size(), serverB.getAllListings().size(),
                "Server B listing count must match DB");

        // Compute exact diamond totals from fresh DB + live pockets
        long totalBank = 0L;
        long totalPocket = 0L;
        for (Player p : players) {
            int bank = fresh.getAccountReadOnly(p.getUniqueId()).getVirtualDiamonds();
            assertTrue(bank >= 0, "negative bank balance for " + p.getName());
            totalBank += bank;

            int pocket = DiamondEconomy.getBalance(p, DIAMONDS_PER_BLOCK);
            assertTrue(pocket >= 0, "negative pocket balance for " + p.getName());
            totalPocket += pocket;

            // Verify no over-stacked items in any player's inventory
            for (ItemStack stack : p.getInventory().getStorageContents()) {
                if (stack != null && stack.getAmount() > 0) {
                    assertTrue(stack.getAmount() <= stack.getType().getMaxStackSize(),
                            "over-stacked item " + stack.getType() + " x" + stack.getAmount());
                }
            }
        }

        // Sum escrowed top bids still sitting on active auctions
        long escrowedBids = 0L;
        for (AuctionItem ai : fresh.getAllListings()) {
            if (ai.isBIDAuction()) {
                Bid top = ai.getHighestBid();
                if (top != null) escrowedBids += top.getAmount();
            }
        }

        // Sum tax burned from DB audit log (exact!)
        long taxBurned = 0L;
        long txCount = 0L;
        List<TransactionRecord> allTx = fresh.getDatabaseManager().getTransactions(null, 50_000);
        for (TransactionRecord tr : allTx) {
            taxBurned += tr.getTaxPaid();
            txCount++;
        }

        long expectedTotal = initialDiamonds
                + adminMinted.get()
                - adminBurned.get()
                + autoSellMinted.get()
                + tradeShopMinted.get()
                - taxBurned;
        long actualTotal = totalBank + totalPocket + escrowedBids;

        System.out.println("=== 1,000-PLAYER SOAK TEST SUMMARY ===");
        System.out.printf("Elapsed: %d ms | Ops: %d (%.0f ops/sec)%n",
                elapsedMs, PLAYER_COUNT * OPERATIONS_PER_PLAYER,
                (PLAYER_COUNT * OPERATIONS_PER_PLAYER * 1000.0) / Math.max(1L, elapsedMs));
        System.out.printf("BIN listed=%d bought=%d | BID listed=%d accepted=%d rejected=%d%n",
                binListed.get(), binBought.get(), bidListed.get(), bidsAccepted.get(), bidsRejected.get());
        System.out.printf("cancel=%d adminDel=%d blacklistBlocked=%d expireSweeps=%d syncs=%d%n",
                cancelled.get(), adminDeleted.get(), blacklistBlocked.get(), expireSweeps.get(), syncRuns.get());
        System.out.printf("deposit=%d withdraw=%d pay=%d autoSell=%d (+%d) shop=%d (+%d) claim=%d bans=%d reads=%d%n",
                deposits.get(), withdraws.get(), pays.get(), autoSells.get(), autoSellMinted.get(),
                shopSales.get(), tradeShopMinted.get(), claimOps.get(), bansIssued.get(), reads.get());
        System.out.printf("DB activeListings=%d txRows=%d | taxBurned=%d%n",
                fresh.getAllListings().size(), txCount, taxBurned);
        System.out.printf("Diamonds: initial=%d + autoSell=%d + shop=%d - tax=%d = expected=%d | actual=%d (bank=%d pocket=%d escrow=%d) | diff=%d%n",
                initialDiamonds, autoSellMinted.get(), tradeShopMinted.get(), taxBurned,
                expectedTotal, actualTotal, totalBank, totalPocket, escrowedBids, (actualTotal - expectedTotal));

        // Cleanly release pooled connections
        serverA.shutdownDatabase();
        serverB.shutdownDatabase();
        fresh.shutdownDatabase();

        assertEquals(expectedTotal, actualTotal,
                "DIAMOND CONSERVATION VIOLATED! expected=" + expectedTotal + " actual=" + actualTotal
                        + " diff=" + (actualTotal - expectedTotal)
                        + " (bank=" + totalBank + ", pocket=" + totalPocket
                        + ", escrow=" + escrowedBids + ", tax=" + taxBurned + ")");
    }

    private static UUID pickListing(ConcurrentLinkedQueue<UUID> queue, AuctionManager node, Random rng) {
        Collection<AuctionItem> all = node.getAllListings();
        if (!all.isEmpty() && rng.nextInt(3) != 0) {
            int target = rng.nextInt(all.size());
            int i = 0;
            for (AuctionItem ai : all) {
                if (i++ == target) return ai.getId();
            }
        }
        return queue.peek();
    }
}
