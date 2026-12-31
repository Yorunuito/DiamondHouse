package com.diamondhouse;

import com.diamondhouse.autosell.AutoSellManager;
import com.diamondhouse.config.Messages;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.command.DiamondHouseCommand;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.storage.StorageManager;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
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
 * Regression suite locking in the fixes for the tracked bug list:
 * ban enforcement/persistence, admin cancel routing, per-currency auto-claim,
 * source-faithful refunds, zero-balance persistence, configured bid increments,
 * stripped search and broadcast muting.
 */
public class DiamondHouseRegressionTest {

    private File tempDir;
    private Plugin plugin;
    private org.bukkit.configuration.file.YamlConfiguration cfg;
    private AuctionManager am;

    @BeforeEach
    public void setUp() {
        tempDir = new File("target/test-regression-" + UUID.randomUUID());
        tempDir.mkdirs();
        plugin = TestPluginHarness.createMockPlugin(tempDir);
        cfg = (org.bukkit.configuration.file.YamlConfiguration) plugin.getConfig();
        am = new AuctionManager(plugin, new StorageManager(plugin));
        am.load();
        Messages.init(plugin);
    }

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

    /** A Player proxy that holds diamondhouse.admin (inventory methods unused by admin cancel). */
    private Player adminWithPermission() {
        return (Player) java.lang.reflect.Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> UUID.nameUUIDFromBytes("reg-admin".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    case "getName", "getDisplayName" -> "Admin";
                    case "hasPermission" -> "diamondhouse.admin".equals(args[0]);
                    case "getEffectivePermissions" -> java.util.Collections.emptySet();
                    case "isOnline" -> true;
                    case "hashCode" -> "reg-admin".hashCode();
                    case "equals" -> args[0] == proxy;
                    default -> null;
                });
    }

    @Test
    @DisplayName("Regression: banned players can neither buy nor bid")
    public void bannedPlayerCannotTrade() {
        Player seller = player("Seller");
        assertTrue(am.createListing(seller, new ItemStack(Material.BEACON), 10, false));
        AuctionItem bin = am.getAllListings().iterator().next();
        assertTrue(am.createListing(seller, new ItemStack(Material.BOW), 10, true));
        AuctionItem bidAuction = am.getAllListings().stream()
                .filter(AuctionItem::isBIDAuction).findFirst().orElseThrow();

        Player banned = withDiamonds("Banned", 100);
        am.banPlayer(banned.getUniqueId(), "test");

        assertEquals(AuctionManager.PurchaseResult.BANNED, am.purchaseListing(banned, bin.getId()));
        assertEquals(AuctionManager.BidResult.BANNED, am.placeBid(banned, bidAuction.getId(), 10));
        assertEquals(100, com.diamondhouse.economy.DiamondEconomy.getBalance(banned, 9),
                "a rejected trade must not spend anything");
        assertEquals(2, am.getAllListings().size());

        am.pardonPlayer(banned.getUniqueId());
        assertEquals(AuctionManager.PurchaseResult.SUCCESS, am.purchaseListing(banned, bin.getId()));
    }

    @Test
    @DisplayName("Regression: bans survive a save/load cycle (restart)")
    public void bansPersistAcrossRestart() {
        Player banned = player("Cheater");
        am.banPlayer(banned.getUniqueId(), "duping");
        am.save(true);

        AuctionManager reloaded = freshManager();
        assertTrue(reloaded.isPlayerBanned(banned.getUniqueId()), "ban must survive restart");
        assertEquals("duping", reloaded.getBanReason(banned.getUniqueId()));
        assertFalse(reloaded.createListing(banned, new ItemStack(Material.APPLE), 3, false));

        reloaded.pardonPlayer(banned.getUniqueId());
        reloaded.save(true);
        AuctionManager twice = freshManager();
        assertFalse(twice.isPlayerBanned(banned.getUniqueId()), "pardon must survive restart");
    }

    @Test
    @DisplayName("Regression: admin force-expire returns the item to the seller's claim box")
    public void adminExpireReturnsItemToSeller() {
        Player seller = player("Seller");
        AuctionItem item = null;
        assertTrue(am.createListing(seller, new ItemStack(Material.DIAMOND_CHESTPLATE), 7, false));
        for (AuctionItem i : am.getAllListings()) item = i;
        assertNotNull(item);

        // Admin bypasses ownership through the diamondhouse.admin permission
        Player admin = adminWithPermission();
        assertTrue(am.cancelListing(admin, item.getId(), true, "ADMIN_EXPIRE"),
                "admins may force-expire any listing");

        assertNull(am.getListing(item.getId()), "listing must be gone");
        AccountData sellerAcc = am.getAccount(seller.getUniqueId());
        assertEquals(1, sellerAcc.getExpiredCount(), "item must land in the SELLER's claim box");
        assertEquals(Material.DIAMOND_CHESTPLATE, sellerAcc.getExpiredItems().get(0).getType());
    }

    @Test
    @DisplayName("Regression: admin delete destroys the item and records ADMIN_DELETE")
    public void adminDeleteDestroysItem() {
        Player seller = player("Seller");
        assertTrue(am.createListing(seller, new ItemStack(Material.NETHERITE_SWORD), 5, false));
        AuctionItem item = am.getAllListings().iterator().next();

        Player admin = adminWithPermission();
        assertTrue(am.cancelListing(admin, item.getId(), false, "ADMIN_DELETE"));

        assertNull(am.getListing(item.getId()));
        assertEquals(0, am.getAccount(seller.getUniqueId()).getExpiredCount(),
                "a delete must NOT hand the item back");

        List<TransactionRecord> log = am.getDatabaseManager().getTransactions(null, 50);
        assertTrue(log.stream().anyMatch(t -> "ADMIN_DELETE".equals(t.getActionType())),
                "audit log must distinguish ADMIN_DELETE from a plain CANCEL");
    }

    @Test
    @DisplayName("Regression: auto-claim pays a diamond auction in diamonds")
    public void autoClaimPaysInAuctionCurrency() {
        cfg.set("economy.auto-claim-diamonds-to-inventory", true);
        AuctionManager m = freshManager();

        Player seller = player("Seller");
        Player buyer = player("Buyer");
        buyer.getInventory().addItem(new ItemStack(Material.DIAMOND, 25));

        assertTrue(m.createListing(seller, new ItemStack(Material.SHULKER_BOX), 20, false, CurrencyType.DIAMOND));
        AuctionItem item = m.getAllListings().iterator().next();

        assertEquals(AuctionManager.PurchaseResult.SUCCESS, m.purchaseListing(buyer, item.getId()));

        assertEquals(0, m.getAccount(seller.getUniqueId()).getUnclaimedDiamonds(),
                "auto-claim must drain the credit into the inventory");
        assertEquals(20, com.diamondhouse.economy.DiamondEconomy.getBalance(seller, 9),
                "seller must receive diamonds");
    }

    @Test
    @DisplayName("Regression: refunds return to the exact source in INVENTORY_ONLY mode")
    public void refundFollowsPaymentMode() {
        cfg.set("economy.payment-mode", "INVENTORY_ONLY");
        AuctionManager m = freshManager();

        Player p = withDiamonds("Refunder", 20);
        m.getAccount(p.getUniqueId()).addDiamonds(50); // bank money must stay untouched

        int[] split = new int[2];
        assertTrue(m.deductPlayerFunds(p, 20, CurrencyType.DIAMOND, split));
        assertEquals(0, split[0], "INVENTORY_ONLY must not touch the bank");
        assertEquals(20, split[1], "the whole amount came from the pocket");
        assertEquals(0, com.diamondhouse.economy.DiamondEconomy.getBalance(p, 9));
        assertEquals(50, m.getAccount(p.getUniqueId()).getVirtualDiamonds());

        m.refundPlayerFunds(p, 20, CurrencyType.DIAMOND, split);
        assertEquals(20, com.diamondhouse.economy.DiamondEconomy.getBalance(p, 9),
                "refund must land back in the inventory");
        assertEquals(50, m.getAccount(p.getUniqueId()).getVirtualDiamonds(),
                "refund must never inflate the bank");
    }

    @Test
    @DisplayName("Regression: a drained account persists its zero balance (no money resurrection)")
    public void drainedAccountStaysDrainedAfterReload() {
        Player p = player("Saver");
        AccountData acc = am.getAccount(p.getUniqueId());
        acc.addDiamonds(10);
        am.save(true);

        // Drain to zero, then save again — the zero MUST reach disk
        assertEquals(10, acc.withdrawAllDiamonds());
        am.save(true);

        AuctionManager reloaded = freshManager();
        assertEquals(0, reloaded.getAccount(p.getUniqueId()).getVirtualDiamonds(),
                "a fully drained account must not resurrect its old balance");
    }

    @Test
    @DisplayName("Regression: economy.bid-increase-percent drives the real minimum bid")
    public void configuredBidIncrementEnforced() {
        cfg.set("economy.bid-increase-percent", 50.0);
        AuctionManager m = freshManager();

        Player seller = player("S");
        assertTrue(m.createListing(seller, new ItemStack(Material.BOW), 100, true));
        AuctionItem item = m.getAllListings().iterator().next();

        Player first = withDiamonds("A", 500);
        Player second = withDiamonds("B", 500);

        assertEquals(AuctionManager.BidResult.SUCCESS, m.placeBid(first, item.getId(), 100));
        // 50% of 100 = 150 minimum — not the default 25% (125)
        assertEquals(150, item.getNextMinBid(m.getConfig().getBidIncreasePercent()));
        assertEquals(AuctionManager.BidResult.BID_TOO_LOW, m.placeBid(second, item.getId(), 149));
        assertEquals(AuctionManager.BidResult.SUCCESS, m.placeBid(second, item.getId(), 150));
        assertEquals(150, item.getCurrentPrice());
    }

    @Test
    @DisplayName("Regression: TextUtil.strip removes legacy and hex color codes for search")
    public void searchStripsColorCodes() {
        assertEquals("MagicBlade", com.diamondhouse.util.TextUtil.strip("&aMagicBlade"));
        assertEquals("MagicBlade", com.diamondhouse.util.TextUtil.strip("§aMagicBlade"));
        assertEquals("LEGENDARY weapon", com.diamondhouse.util.TextUtil.strip("&6&lLEGENDARY weapon"));
        assertEquals("Red", com.diamondhouse.util.TextUtil.strip("&#FF0000Red"));
        assertEquals("", com.diamondhouse.util.TextUtil.strip(null));

        // The filter uses strip() on names/lore: a stripped query still matches plain text
        assertTrue(am.createListing(player("Finder"), new ItemStack(Material.NETHERITE_SWORD), 9, false));
        assertEquals(1, am.getFilteredListings("netherite", AuctionManager.Category.ALL,
                AuctionManager.SortMode.NEWEST, AuctionManager.BinFilter.ALL).size());
        assertEquals(0, am.getFilteredListings("§c", AuctionManager.Category.ALL,
                AuctionManager.SortMode.NEWEST, AuctionManager.BinFilter.ALL).size());
    }

    @Test
    @DisplayName("Regression: broadcast mute toggle flips state and broadcast is null-safe")
    public void broadcastMuteToggle() {
        Player p = player("Muter");
        assertFalse(am.isBroadcastMuted(p.getUniqueId()));
        assertTrue(am.toggleBroadcastMute(p.getUniqueId()), "first toggle mutes");
        assertTrue(am.isBroadcastMuted(p.getUniqueId()));
        assertFalse(am.toggleBroadcastMute(p.getUniqueId()), "second toggle unmutes");
        assertFalse(am.isBroadcastMuted(p.getUniqueId()));

        // Mocked server has no online-player list: broadcast must be a safe no-op
        assertDoesNotThrow(() -> am.broadcast("hello", p));
        assertDoesNotThrow(() -> am.broadcast(null, null));
    }

    @Test
    @DisplayName("Regression: unknown payment-mode falls back to HYBRID")
    public void invalidPaymentModeRejected() {
        cfg.set("economy.payment-mode", "hybred"); // typo
        AuctionManager m = freshManager();
        assertEquals("HYBRID", m.getConfig().getPaymentMode());
    }

    @Test
    @DisplayName("Regression: /pay spends the virtual bank, not only the pocket")
    public void payUsesVirtualBank() {
        Player sender = player("BankSender");
        Player receiver = player("BankReceiver");
        am.getAccount(sender.getUniqueId()).addDiamonds(20);

        assertTrue(am.transferCurrency(sender, receiver, 15, CurrencyType.DIAMOND));
        assertEquals(5, am.getAccount(sender.getUniqueId()).getVirtualDiamonds());
        assertEquals(15, com.diamondhouse.economy.DiamondEconomy.getBalance(receiver, 9),
                "the online receiver gets the delivered diamonds");
        assertEquals(0, am.getAccount(receiver.getUniqueId()).getVirtualDiamonds());
    }

    @Test
    @DisplayName("Regression: full inventory sends purchased items to the claim box, never the ground")
    public void giveOrClaimNeverDrops() {
        Player full = player("FullInventory");
        ItemStack[] contents = new ItemStack[36];
        for (int i = 0; i < contents.length; i++) {
            contents[i] = new ItemStack(Material.COBBLESTONE, 64);
        }
        full.getInventory().setStorageContents(contents);

        am.giveOrClaim(full, new ItemStack(Material.DIAMOND, 5));
        assertEquals(1, am.getAccount(full.getUniqueId()).getExpiredCount());
        assertEquals(Material.DIAMOND, am.getAccount(full.getUniqueId()).getExpiredItems().get(0).getType());
    }

    @Test
    @DisplayName("Regression: filtering with a null sort mode uses the default instead of throwing")
    public void nullSortIsSafe() {
        assertTrue(am.createListing(player("Sorter"), new ItemStack(Material.APPLE), 3, false));
        assertEquals(1, am.getFilteredListings(null, null, null, null, null, null).size());
    }

    @Test
    @DisplayName("Regression: admin set is absolute (0 clears the balance) and rejects negatives")
    public void adminSetIsAbsolute() {
        UUID target = UUID.randomUUID();
        am.adminGive(target, "Target", 100, CurrencyType.DIAMOND);
        assertEquals(100, am.getAccount(target).getVirtualDiamonds());

        assertTrue(am.adminSet(target, "Target", 40, CurrencyType.DIAMOND));
        assertEquals(40, am.getAccount(target).getVirtualDiamonds());

        assertTrue(am.adminSet(target, "Target", 0, CurrencyType.DIAMOND));
        assertEquals(0, am.getAccount(target).getVirtualDiamonds());

        assertFalse(am.adminSet(target, "Target", -5, CurrencyType.DIAMOND));
        assertEquals(0, am.getAccount(target).getVirtualDiamonds());
    }

    @Test
    @DisplayName("Regression: tab completion suggests the argument the command actually expects")
    public void tabCompletionContext() {
        CommandSender sender = (CommandSender) java.lang.reflect.Proxy.newProxyInstance(
                CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "hasPermission" -> true;
                    case "getName" -> "Tester";
                    case "sendMessage" -> null;
                    default -> null;
                });

        Command command = new Command("diamondhouse") {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                return true;
            }

            @Override
            public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
                return List.of();
            }
        };

        DiamondHouseCommand handler = new DiamondHouseCommand(null);

        assertTrue(handler.onTabComplete(sender, command, "dh", new String[]{"admin"}).contains("admin"));
        List<String> adminSubs = handler.onTabComplete(sender, command, "dh", new String[]{"admin", ""});
        assertTrue(adminSubs.contains("reset"));
        assertFalse(adminSubs.contains("zero"));

        List<String> prices = handler.onTabComplete(sender, command, "dh", new String[]{"sell", ""});
        assertTrue(prices.contains("100"));
        assertFalse(prices.contains("DIAMOND"), "the price position must not suggest currencies");

        List<String> amounts = handler.onTabComplete(sender, command, "dh", new String[]{"sell", "100", ""});
        assertTrue(amounts.contains("all"));
        assertFalse(amounts.contains("DIAMOND"), "the amount position must not suggest currencies");

        List<String> currencies = handler.onTabComplete(sender, command, "dh", new String[]{"sell", "100", "16", ""});
        assertTrue(currencies.isEmpty(), "there is no currency argument anymore");
    }

    @Test
    @DisplayName("Regression: auto-sell XP converts every 100 XP into one diamond and persists")
    public void autoSellXpConvertsAndPersists() {
        UUID id = UUID.randomUUID();

        AuctionManager.AutoSellResult first = am.addAutoSellXp(id, 60);
        assertEquals(0, first.diamonds());
        assertEquals(60, first.progress(), 0.001);

        AuctionManager.AutoSellResult second = am.addAutoSellXp(id, 50);
        assertEquals(1, second.diamonds());
        assertEquals(10, second.progress(), 0.001);
        assertEquals(1, am.getAccount(id).getVirtualDiamonds());

        AuctionManager.AutoSellResult third = am.addAutoSellXp(id, 240);
        assertEquals(2, third.diamonds());
        assertEquals(50, third.progress(), 0.001);
        assertEquals(3, am.getAccount(id).getVirtualDiamonds());

        am.save(true);
        AuctionManager reloaded = freshManager();
        assertEquals(350, reloaded.getAccount(id).getAutoSellXp(), 0.001);
        assertEquals(50, reloaded.getAccount(id).getAutoSellProgress(100), 0.001);
    }

    @Test
    @DisplayName("Regression: auto-sell values cover blocks, protect bedrock and skip custom items")
    public void autoSellValues() {
        AutoSellManager values = new AutoSellManager(plugin, new PluginConfig(plugin), am);
        assertEquals(200, values.getValue(new ItemStack(Material.DIAMOND, 2)), 0.001);
        assertEquals(0.5, values.getValue(new ItemStack(Material.DIRT, 10)), 0.001);
        assertEquals(0.0, values.getValue(new ItemStack(Material.BEDROCK)), 0.001);
        assertEquals(0.0, values.getValue(new ItemStack(Material.AIR)), 0.001);
        // Whole-list coverage: every vanilla family has a value, not the fallback 0.
        assertEquals(0.2, values.getValue(new ItemStack(Material.OAK_BOAT)), 0.001);
        assertEquals(0.2, values.getValue(new ItemStack(Material.WHITE_BED)), 0.001);
        assertEquals(0.1, values.getValue(new ItemStack(Material.WHITE_CANDLE)), 0.001);
        assertEquals(0.2, values.getValue(new ItemStack(Material.BLACK_DYE)), 0.001);
        assertEquals(0.05, values.getValue(new ItemStack(Material.COBBLESTONE_WALL)), 0.001);
        assertEquals(0.15, values.getValue(new ItemStack(Material.BRICKS)), 0.001);
        assertEquals(0.1, values.getValue(new ItemStack(Material.OAK_SIGN)), 0.001);
        assertEquals(9.0, values.getValue(new ItemStack(Material.CUT_COPPER)), 0.001);
        assertEquals(4.5, values.getValue(new ItemStack(Material.CUT_COPPER_SLAB)), 0.001);
        assertEquals(6.0, values.getValue(new ItemStack(Material.CUT_COPPER_STAIRS)), 0.001);
        assertEquals(10.0, values.getValue(new ItemStack(Material.CHAINMAIL_HELMET)), 0.001);
        assertEquals(120.0, values.getValue(new ItemStack(Material.DIAMOND_SWORD)), 0.001);
        assertEquals(5.0, values.getValue(new ItemStack(Material.MUSIC_DISC_13)), 0.001);
        assertEquals(5.0, values.getValue(new ItemStack(Material.CREEPER_BANNER_PATTERN)), 0.001);
        assertEquals(2.0, values.getValue(new ItemStack(Material.ANGLER_POTTERY_SHERD)), 0.001);
        assertEquals(0.3, values.getValue(new ItemStack(Material.COOKIE)), 0.001);
        assertEquals(0.15, values.getValue(new ItemStack(Material.MUD_BRICKS)), 0.001);
        assertEquals(0.9, values.getValue(new ItemStack(Material.NETHER_WART_BLOCK)), 0.001);
        assertEquals(0.3, values.getValue(new ItemStack(Material.CHAIN)), 0.001);
        assertEquals(0.0, values.getValue(new ItemStack(Material.PIG_SPAWN_EGG)), 0.001);
    }

    @Test
    @DisplayName("Regression: messages.yml ships every key the new fixes reference")
    public void newMessageKeysExist() {
        Messages.init(plugin);
        assertTrue(Messages.hasKey("general.feature-disabled"));
        assertTrue(Messages.hasKey("general.item-durability-low"));
        assertTrue(Messages.hasKey("banking.expired-claim-full"));
        assertEquals("", Messages.get("general.feature-disabled-nonexistent"));
    }
}
