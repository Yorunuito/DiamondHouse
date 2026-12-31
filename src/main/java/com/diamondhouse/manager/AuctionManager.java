package com.diamondhouse.manager;

import com.diamondhouse.api.event.DiamondHouseAuctionEndEvent;
import com.diamondhouse.api.event.DiamondHouseBidEvent;
import com.diamondhouse.api.event.DiamondHouseCancelEvent;
import com.diamondhouse.api.event.DiamondHouseListEvent;
import com.diamondhouse.api.event.DiamondHousePurchaseEvent;
import com.diamondhouse.api.event.DiamondHouseSoldEvent;
import com.diamondhouse.config.Messages;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.database.DatabaseManager;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.hooks.EssentialsHook;
import com.diamondhouse.hooks.LuckPermsHook;
import com.diamondhouse.model.*;
import com.diamondhouse.storage.StorageManager;
import com.diamondhouse.util.DiscordWebhook;
import com.diamondhouse.util.SchedulerUtil;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Enterprise manager for active listings, databases, transactions, filters, and multi-currencies.
 */
public class AuctionManager {

    public enum PurchaseResult {
        SUCCESS,
        NOT_FOUND,
        CANNOT_BUY_OWN,
        INSUFFICIENT_FUNDS,
        BANNED,
        CANCELLED
    }

    public enum BidResult {
        SUCCESS,
        NOT_FOUND,
        EXPIRED,
        NOT_BID_AUCTION,
        CANNOT_BID_OWN,
        ALREADY_TOP_BID,
        BID_TOO_LOW,
        BID_TOO_HIGH,
        INSUFFICIENT_FUNDS,
        BANNED,
        CANCELLED
    }

    public enum BinFilter {
        ALL("Hame"),
        BIN_ONLY("Faghat BIN"),
        BIDS_ONLY("Faghat haraj");

        private final String displayName;
        BinFilter(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
        public BinFilter next() {
            BinFilter[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }
    }

    public enum RarityFilter {
        ALL("Hame"),
        COMMON("Addi"),
        UNCOMMON("Kamyaab"),
        RARE("Nader"),
        EPIC("Epic");

        private final String displayName;
        RarityFilter(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
        public RarityFilter next() {
            RarityFilter[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }

        public boolean matches(ItemStack item) {
            if (this == ALL || item == null) return true;
            ItemMeta meta = item.getItemMeta();
            if (meta != null && meta.hasCustomModelData()) return this == EPIC;
            String name = item.getType().name();
            if (name.equals("DRAGON_EGG") || name.equals("HEAVY_CORE") || name.equals("MACE")) return this == EPIC;
            if (name.equals("ELYTRA") || name.equals("BEACON") || name.equals("CONDUIT") ||
                    name.equals("TRIDENT") || name.equals("ENCHANTED_GOLDEN_APPLE")) return this == RARE;
            if (meta != null && (meta.hasEnchants() || meta.hasDisplayName())) return this == UNCOMMON;
            return this == COMMON;
        }
    }

    public enum SpecialFilter {
        ALL("Hame"),
        ENCHANTED_ONLY("Faghat enchanted"),
        CUSTOM_MODEL_DATA_ONLY("Faghat custom model");

        private final String displayName;
        SpecialFilter(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
        public SpecialFilter next() {
            SpecialFilter[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }

        public boolean matches(ItemStack item) {
            if (this == ALL || item == null) return true;
            ItemMeta meta = item.getItemMeta();
            if (this == ENCHANTED_ONLY) {
                return meta != null && (meta.hasEnchants() || item.getType() == Material.ENCHANTED_BOOK);
            }
            if (this == CUSTOM_MODEL_DATA_ONLY) {
                return meta != null && meta.hasCustomModelData();
            }
            return true;
        }
    }

    public enum SortMode {
        NEWEST("Jadid tarin"),
        OLDEST("Ghadim tarin"),
        PRICE_LOW_HIGH("Gheymat: kam be ziad"),
        PRICE_HIGH_LOW("Gheymat: ziad be kam"),
        ENDING_SOON("Nazdik be payan");

        private final String displayName;
        SortMode(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
        public SortMode next() {
            SortMode[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }
    }

    public enum Category {
        ALL("Hame"),
        WEAPONS_TOOLS("Aslahe va abzar"),
        ARMOR("Armor"),
        BLOCKS("Block"),
        CONSUMABLES("Khordani"),
        MISC("Mokhtalef");

        private final String displayName;
        Category(String displayName) { this.displayName = displayName; }
        public String getDisplayName() { return displayName; }
        public Category next() {
            Category[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }

        public boolean matches(Material material) {
            if (this == ALL) return true;
            String name = material.name();
            switch (this) {
                case WEAPONS_TOOLS:
                    return name.endsWith("_SWORD") || name.endsWith("_AXE") || name.endsWith("_PICKAXE") ||
                            name.endsWith("_SHOVEL") || name.endsWith("_HOE") || name.equals("BOW") ||
                            name.equals("CROSSBOW") || name.equals("TRIDENT") || name.equals("MACE") ||
                            name.equals("FISHING_ROD") || name.equals("SHEARS");
                case ARMOR:
                    return name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE") ||
                            name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS") ||
                            name.equals("SHIELD") || name.equals("ELYTRA");
                case BLOCKS:
                    return material.isBlock();
                case CONSUMABLES:
                    return material.isEdible() || name.endsWith("_POTION") || name.equals("POTION") ||
                            name.equals("SPLASH_POTION") || name.equals("LINGERING_POTION") ||
                            name.equals("ENCHANTED_GOLDEN_APPLE") || name.equals("GOLDEN_APPLE");
                case MISC:
                default:
                    return !Category.WEAPONS_TOOLS.matches(material) &&
                            !Category.ARMOR.matches(material) &&
                            !Category.BLOCKS.matches(material) &&
                            !Category.CONSUMABLES.matches(material);
            }
        }
    }

    public record AutoSellResult(int diamonds, double totalXp, double progress, double xpPerDiamond) {}

    private final Plugin plugin;
    private final StorageManager storageManager;
    private volatile DatabaseManager databaseManager;
    private final PluginConfig config;
    private final Map<UUID, AuctionItem> activeListings = new ConcurrentHashMap<>();
    private final Map<UUID, AccountData> accounts = new ConcurrentHashMap<>();
    private final Map<UUID, String> bannedPlayers = new ConcurrentHashMap<>();
    private final Set<String> blacklistedMaterials = ConcurrentHashMap.newKeySet();
    /** Players who ran /dh announce to mute market broadcasts. */
    private final Set<UUID> mutedBroadcasts = ConcurrentHashMap.newKeySet();
    /** Set by every mutator so idle servers skip redundant full-state writes. */
    private volatile boolean dirty = false;
    private volatile boolean mutedDirty = false;
    /** Monotonic counter so a mutation during an async save is never marked clean. */
    private final java.util.concurrent.atomic.AtomicLong mutationEpoch =
            new java.util.concurrent.atomic.AtomicLong();

    private void markDirty() {
        mutationEpoch.incrementAndGet();
        dirty = true;
    }

    public AuctionManager(Plugin plugin, StorageManager storageManager, PluginConfig config) {
        this.plugin = plugin;
        this.storageManager = storageManager;
        this.config = config != null ? config : new PluginConfig(plugin);
        this.databaseManager = new DatabaseManager(plugin);
    }

    /** Rebuilds DatabaseManager after /dh reload so database.type/host/credential changes apply immediately. */
    public synchronized void reloadDatabase() {
        DatabaseManager old = this.databaseManager;
        this.databaseManager = new DatabaseManager(plugin);
        if (old != null) {
            old.close();
        }
    }

    /** Releases pooled JDBC connections on plugin disable. */
    public synchronized void shutdownDatabase() {
        if (this.databaseManager != null) {
            this.databaseManager.close();
        }
    }

    public AuctionManager(Plugin plugin, StorageManager storageManager) {
        this(plugin, storageManager, new PluginConfig(plugin));
    }

    private String dbType() {
        String type = plugin.getConfig().getString("database.type", "SQLITE");
        return type != null ? type.toUpperCase().trim() : "SQLITE";
    }

    public synchronized void load() {
        // Moderation/config state does not depend on the market snapshot, so it
        // is refreshed even if a transient database read fails below.
        bannedPlayers.clear();
        if (isYamlStorage()) {
            bannedPlayers.putAll(storageManager.loadBans());
        } else {
            Map<UUID, String> dbBans = databaseManager.loadAllBansOrNull();
            if (dbBans != null) {
                bannedPlayers.putAll(dbBans);
                if (dbBans.isEmpty()) {
                    Map<UUID, String> legacy = storageManager.loadBans();
                    if (!legacy.isEmpty()) {
                        legacy.forEach((uuid, reason) -> {
                            bannedPlayers.put(uuid, reason);
                            databaseManager.saveBan(uuid, reason);
                        });
                        storageManager.saveBans(new HashMap<>());
                    }
                }
            } else {
                bannedPlayers.putAll(storageManager.loadBans());
            }
        }

        blacklistedMaterials.clear();
        blacklistedMaterials.addAll(config.getBlacklistedMaterials());
        blacklistedMaterials.addAll(storageManager.loadBlacklistAdded());
        blacklistedMaterials.removeAll(storageManager.loadBlacklistRemoved());

        mutedBroadcasts.clear();
        mutedBroadcasts.addAll(storageManager.loadMuted());

        Map<UUID, AuctionItem> loadedListings;
        Map<UUID, AccountData> loadedAccounts;

        if (dbType().equals("YAML")) {
            StorageManager.State state = storageManager.loadState();
            loadedListings = state.listings();
            loadedAccounts = state.accounts();
        } else {
            loadedListings = databaseManager.loadAllListingsOrNull();
            loadedAccounts = databaseManager.loadAllAccountsOrNull();
            if (loadedListings == null || loadedAccounts == null) {
                // A transient database failure must not wipe the live market.
                plugin.getLogger().severe("Could not load market data from the database; keeping current state.");
                return;
            }
            // First start after switching YAML -> SQL: copy the old market in so
            // an upgrade never looks like "all my auctions disappeared".
            boolean importedLegacy = false;
            if (storageManager.hasUnimportedLegacyData()) {
                StorageManager.State legacy = storageManager.loadState();
                for (Map.Entry<UUID, AuctionItem> e : legacy.listings().entrySet()) {
                    loadedListings.putIfAbsent(e.getKey(), e.getValue());
                }
                for (Map.Entry<UUID, AccountData> e : legacy.accounts().entrySet()) {
                    AccountData imported = e.getValue();
                    AccountData existing = loadedAccounts.get(e.getKey());
                    if (existing == null) {
                        // Queue initial balance, expired items AND autoSellXp as pending DB changes.
                        AccountData migrated = new AccountData(
                                e.getKey(), imported.getUnclaimedDiamonds(), imported.getExpiredItems());
                        if (imported.getAutoSellXp() > 0) {
                            migrated.addAutoSellXp(imported.getAutoSellXp());
                        }
                        loadedAccounts.put(e.getKey(), migrated);
                    } else {
                        // Add only the balance/XP delta the SQL row does not have yet.
                        int delta = imported.getUnclaimedDiamonds() - existing.getUnclaimedDiamonds();
                        if (delta > 0) existing.addDiamonds(delta);
                        double xpDelta = imported.getAutoSellXp() - existing.getAutoSellXp();
                        if (xpDelta > 0) existing.addAutoSellXp(xpDelta);
                        if (existing.getExpiredCount() == 0 && imported.getExpiredCount() > 0) {
                            for (ItemStack item : imported.getExpiredItems()) {
                                existing.addExpiredItem(item);
                            }
                        }
                    }
                }
                storageManager.markLegacyImported();
                importedLegacy = true;
                plugin.getLogger().info("Imported " + legacy.listings().size() + " listing(s) and "
                        + legacy.accounts().size() + " account(s) from the legacy YAML data.");
            }
            activeListings.clear();
            activeListings.putAll(loadedListings);
            accounts.clear();
            for (AccountData acc : loadedAccounts.values()) {
                acc.setDirtyListener(this::markDirty);
                accounts.put(acc.getPlayerUuid(), acc);
            }
            dirty = importedLegacy;
            mutedDirty = false;
            if (importedLegacy) {
                if (!loadedListings.isEmpty()) {
                    databaseManager.saveListings(loadedListings.values());
                }
                save(true);
            }
            checkExpirations();
            return;
        }

        activeListings.clear();
        activeListings.putAll(loadedListings);
        accounts.clear();
        for (AccountData acc : loadedAccounts.values()) {
            acc.setDirtyListener(this::markDirty);
            accounts.put(acc.getPlayerUuid(), acc);
        }

        dirty = false;
        mutedDirty = false;
        checkExpirations();
    }

    public void save() {
        save(false);
    }

    /**
     * @param force write even when no mutator has flagged new data (shutdown/reload).
     */
    public synchronized void save(boolean force) {
        if (!force && !dirty) return;
        long epochAtStart = mutationEpoch.get();

        boolean listingsSaved;
        boolean accountsSaved;
        if (dbType().equals("YAML")) {
            boolean saved = storageManager.saveState(activeListings.values(), accounts.values());
            listingsSaved = saved;
            accountsSaved = saved;
        } else {
            // On SQL backends, listings/bids are persisted atomically on create/bid/delete.
            // Re-inserting activeListings here would resurrect listings already deleted by another server!
            listingsSaved = true;
            accountsSaved = databaseManager.saveAccounts(accounts.values());
        }
        if (isYamlStorage()) {
            storageManager.saveBans(bannedPlayers);
        }
        if (force || mutedDirty) {
            storageManager.saveMuted(mutedBroadcasts);
            mutedDirty = false;
        }

        // A failed write — or a mutation that raced in during the write — must
        // stay dirty so the next save retries it.
        dirty = !(listingsSaved && accountsSaved) || mutationEpoch.get() != epochAtStart;
    }

    /** Records an audit row; honours database.async-io for off-thread writes. */
    private void recordTx(TransactionRecord record) {
        if (config.isAsyncIo()) {
            SchedulerUtil.runAsync(plugin, () -> databaseManager.recordTransaction(record));
        } else {
            databaseManager.recordTransaction(record);
        }
    }

    /**
     * Dispatches an API event to other plugins. Never throws: a broken listener
     * (or a test harness without a PluginManager) must not break market logic —
     * the real server already isolates listener exceptions per-listener.
     */
    private void fireEvent(Event event) {
        try {
            if (Bukkit.getPluginManager() != null) {
                Bukkit.getPluginManager().callEvent(event);
            }
        } catch (Throwable ignored) {
            // Defensive: listeners are third-party code
        }
    }

    public DatabaseManager getDatabaseManager() {
        return databaseManager;
    }

    /** Records an audit row for features outside the auction core (e.g. trade shops). */
    public void logTransaction(TransactionRecord record) {
        recordTx(record);
    }

    public PluginConfig getConfig() {
        return config;
    }

    public boolean isPlayerBanned(UUID uuid) {
        return bannedPlayers.containsKey(uuid);
    }

    public String getBanReason(UUID uuid) {
        return bannedPlayers.getOrDefault(uuid, "No reason specified");
    }

    public void banPlayer(UUID uuid, String reason) {
        bannedPlayers.put(uuid, reason);
        if (isYamlStorage()) {
            SchedulerUtil.runAsync(plugin, () -> storageManager.saveBans(bannedPlayers));
        } else {
            // Synchronous: a ban must survive a crash immediately.
            databaseManager.saveBan(uuid, reason);
        }
    }

    public boolean pardonPlayer(UUID uuid) {
        boolean removed = bannedPlayers.remove(uuid) != null;
        if (removed) {
            if (isYamlStorage()) {
                SchedulerUtil.runAsync(plugin, () -> storageManager.saveBans(bannedPlayers));
            } else {
                databaseManager.deleteBan(uuid);
            }
        }
        return removed;
    }

    // =========================================================================
    // BROADCASTS (per-player mute + AFK skip, null-safe for mocked servers)
    // =========================================================================

    /**
     * Toggles the caller's market-broadcast mute.
     * @return true when broadcasts are now MUTED for this player
     */
    public boolean toggleBroadcastMute(UUID uuid) {
        boolean muted;
        if (mutedBroadcasts.remove(uuid)) {
            muted = false;
        } else {
            mutedBroadcasts.add(uuid);
            muted = true;
        }
        mutedDirty = true;
        SchedulerUtil.runAsync(plugin, () -> {
            storageManager.saveMuted(mutedBroadcasts);
            mutedDirty = false;
        });
        return muted;
    }

    public boolean isBroadcastMuted(UUID uuid) {
        return mutedBroadcasts.contains(uuid);
    }

    /**
     * Sends a market broadcast to everyone except the actor, honoring the
     * /dh announce mute and skipping AFK players when Essentials is hooked.
     */
    public void broadcast(String message, Player exclude) {
        if (message == null || message.isEmpty()) return;
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        if (online == null) return; // defensive: mocked servers may not implement this
        for (Player p : online) {
            if (p == null || p.equals(exclude)) continue;
            if (mutedBroadcasts.contains(p.getUniqueId())) continue;
            if (config.isHookEssentials() && EssentialsHook.isAFK(p)) continue;
            p.sendMessage(message);
        }
    }

    public boolean isMaterialBlacklisted(Material material) {
        return material != null && blacklistedMaterials.contains(material.name().toUpperCase());
    }

    public void addBlacklist(Material material) {
        if (material == null) return;
        String name = material.name().toUpperCase();
        blacklistedMaterials.add(name);
        Set<String> added = storageManager.loadBlacklistAdded();
        Set<String> removed = storageManager.loadBlacklistRemoved();
        added.add(name);
        removed.remove(name);
        // Persisted separately: rewriting config.yml would delete its comments.
        storageManager.saveBlacklistState(added, removed);
    }

    public void removeBlacklist(Material material) {
        if (material == null) return;
        String name = material.name().toUpperCase();
        blacklistedMaterials.remove(name);
        Set<String> added = storageManager.loadBlacklistAdded();
        Set<String> removed = storageManager.loadBlacklistRemoved();
        added.remove(name);
        removed.add(name);
        storageManager.saveBlacklistState(added, removed);
    }

    /** Records a TradeShop sale atomically on SQL backends (or queues pending delta on YAML). */
    public synchronized boolean settleTradeShopSale(UUID ownerUuid, int price, TransactionRecord record) {
        if (ownerUuid == null || price < 0) return false;
        if (!isYamlStorage()) {
            if (!databaseManager.settleTradeShopSale(ownerUuid, price, record)) {
                return false;
            }
            AccountData ownerAcc = getAccount(ownerUuid);
            ownerAcc.addCurrencyPersisted(CurrencyType.DIAMOND, price);
            return true;
        }
        AccountData ownerAcc = getAccount(ownerUuid);
        if (price > 0) ownerAcc.addDiamonds(price);
        if (record != null) recordTx(record);
        SchedulerUtil.runAsync(plugin, this::save);
        return true;
    }

    public AccountData getAccount(UUID playerUuid) {
        return accounts.computeIfAbsent(playerUuid, id -> {
            AccountData acc = new AccountData(id);
            acc.setDirtyListener(this::markDirty);
            return acc;
        });
    }

    /** Read-only account lookup: never inserts empty accounts or triggers dirty saves. */
    public AccountData getAccountReadOnly(UUID playerUuid) {
        if (playerUuid == null) return new AccountData(null);
        AccountData existing = accounts.get(playerUuid);
        return existing != null ? existing : new AccountData(playerUuid);
    }

    public Collection<AuctionItem> getAllListings() {
        return Collections.unmodifiableCollection(activeListings.values());
    }

    public AuctionItem getListing(UUID id) {
        return activeListings.get(id);
    }

    public int getPlayerActiveListingCount(UUID playerUuid) {
        int count = 0;
        for (AuctionItem item : activeListings.values()) {
            if (item.getSellerUuid().equals(playerUuid) && !item.isExpired()) count++;
        }
        return count;
    }

    public int getMaxListings(Player player) {
        return LuckPermsHook.getMaxSlots(player, config.getDefaultMaxListings());
    }

    public double calculateTaxRate(Player seller, int price) {
        if (!plugin.getConfig().getBoolean("economy.progressive-tax.enabled", false)) {
            return LuckPermsHook.getPlayerTaxRate(seller, config.getSalesTaxPercent());
        }
        return LuckPermsHook.getPlayerTaxRate(seller, getProgressiveBracketRate(price));
    }

    /** Offline-aware tax rate lookup so rank discounts still apply when the seller is offline. */
    public double calculateTaxRate(UUID sellerUuid, Player sellerOnline, int price) {
        double base = plugin.getConfig().getBoolean("economy.progressive-tax.enabled", false)
                ? getProgressiveBracketRate(price)
                : config.getSalesTaxPercent();
        if (sellerOnline != null) {
            return LuckPermsHook.getPlayerTaxRate(sellerOnline, base);
        }
        return LuckPermsHook.getOfflinePlayerTaxRate(sellerUuid, base);
    }

    /**
     * Resolves the progressive tax bracket for a price from config.yml
     * (economy.progressive-tax.brackets.*). A tier with max-price: -1 acts as the
     * catch-all bucket for anything above the previous tier.
     */
    public double getProgressiveBracketRate(int price) {
        org.bukkit.configuration.ConfigurationSection section =
                plugin.getConfig().getConfigurationSection("economy.progressive-tax.brackets");
        if (section == null || section.getKeys(false).isEmpty()) {
            return config.getSalesTaxPercent();
        }

        java.util.List<String> tiers = new java.util.ArrayList<>(section.getKeys(false));
        tiers.sort((a, b) -> {
            int ia = tierIndex(a), ib = tierIndex(b);
            return Integer.compare(ia, ib);
        });

        for (String tier : tiers) {
            int maxPrice = section.getInt(tier + ".max-price", -1);
            if (maxPrice == -1 || price <= maxPrice) {
                return section.getDouble(tier + ".tax-percent", 0.0);
            }
        }
        return config.getSalesTaxPercent();
    }

    private static int tierIndex(String name) {
        try {
            return Integer.parseInt(name.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    public synchronized boolean transferCurrency(Player sender, org.bukkit.OfflinePlayer receiver, int amount, CurrencyType currency) {
        if (sender == null || receiver == null || amount <= 0) return false;
        if (sender.getUniqueId().equals(receiver.getUniqueId())) {
            Messages.send(sender, "payments.pay-self-forbidden");
            return false;
        }
        if (isPlayerBanned(sender.getUniqueId())) {
            Messages.send(sender, "general.banned-notice", "%reason%", getBanReason(sender.getUniqueId()));
            return false;
        }
        // Compute payment split without mutating the virtual bank yet on SQL backends.
        int[] split = new int[2];
        if (!isYamlStorage()) {
            AccountData senderAcc = getAccount(sender.getUniqueId());
            if (senderAcc.hasPendingChanges()
                    && !databaseManager.saveAccounts(java.util.Collections.singletonList(senderAcc))) {
                Messages.send(sender, "general.action-error");
                return false;
            }
            if (!computePaymentSplit(sender, senderAcc, amount, split)) {
                Messages.send(sender, "general.insufficient-funds", "%currency%", currency.getDefaultName());
                return false;
            }
            if (split[1] > 0 && !DiamondEconomy.withdraw(sender, split[1], config.getDiamondsPerBlock())) {
                Messages.send(sender, "general.insufficient-funds", "%currency%", currency.getDefaultName());
                return false;
            }
            String receiverName = receiver.getName() != null ? receiver.getName() : "Unknown";
            TransactionRecord record = new TransactionRecord(0, System.currentTimeMillis(), "TRANSFER",
                    null, sender.getUniqueId(), sender.getName(), receiver.getUniqueId(), receiverName,
                    "Direct Payment", 1, amount, currency, 0);
            if (!databaseManager.atomicTransfer(sender.getUniqueId(), split[0], receiver.getUniqueId(), amount, record)) {
                if (split[1] > 0) refundPlayerFunds(sender, split[1], currency, new int[]{0, split[1]});
                Messages.send(sender, "general.insufficient-funds", "%currency%", currency.getDefaultName());
                return false;
            }
            if (split[0] > 0) senderAcc.deductVirtualDiamondsPersisted(split[0]);
            AccountData recAccount = getAccount(receiver.getUniqueId());
            recAccount.addCurrencyPersisted(currency, amount);

            Player onlineRec = (receiver instanceof Player p) ? p : receiver.getPlayer();
            if (onlineRec != null && onlineRec.isOnline()) {
                final String senderName = sender.getName();
                SchedulerUtil.runPlayer(plugin, onlineRec, () -> {
                    int delivered = withdrawFromAccountAmount(onlineRec, amount, currency);
                    if (delivered >= amount) {
                        Messages.send(onlineRec, "payments.pay-received", "%amount%", amount,
                                "%currency%", currency.getDefaultName(), "%sender%", senderName);
                    } else {
                        Messages.send(onlineRec, "payments.pay-received-overflow", "%amount%", delivered,
                                "%currency%", currency.getDefaultName(), "%sender%", senderName,
                                "%overflow%", amount - delivered);
                    }
                    TextUtil.playSound(onlineRec, "ENTITY_ITEM_PICKUP");
                });
            }
            Messages.send(sender, "payments.pay-sent", "%amount%", amount, "%currency%", currency.getDefaultName(), "%receiver%", receiverName);
            TextUtil.playSound(sender, "ENTITY_EXPERIENCE_ORB_PICKUP");
            return true;
        }

        // Use the same funding rules as a purchase: HYBRID may draw from the
        // virtual bank, INVENTORY_ONLY from the pocket, etc.
        if (!deductPlayerFunds(sender, amount, currency)) {
            Messages.send(sender, "general.insufficient-funds", "%currency%", currency.getDefaultName());
            return false;
        }

        // Credit the receiver's collection account first. This is the crash-safe
        // direction: a failed/skipped inventory delivery leaves the money in the
        // bank instead of losing it between two threads.
        AccountData recAccount = getAccount(receiver.getUniqueId());
        recAccount.addCurrency(currency, amount);

        Player onlineRec = (receiver instanceof Player p) ? p : receiver.getPlayer();
        if (onlineRec != null && onlineRec.isOnline()) {
            final String senderName = sender.getName();
            SchedulerUtil.runPlayer(plugin, onlineRec, () -> {
                int delivered = withdrawFromAccountAmount(onlineRec, amount, currency);
                if (delivered >= amount) {
                    Messages.send(onlineRec, "payments.pay-received", "%amount%", amount,
                            "%currency%", currency.getDefaultName(), "%sender%", senderName);
                } else {
                    Messages.send(onlineRec, "payments.pay-received-overflow", "%amount%", delivered,
                            "%currency%", currency.getDefaultName(), "%sender%", senderName,
                            "%overflow%", amount - delivered);
                }
                TextUtil.playSound(onlineRec, "ENTITY_ITEM_PICKUP");
            });
        }

        String receiverName = receiver.getName() != null ? receiver.getName() : "Unknown";
        TransactionRecord record = new TransactionRecord(0, System.currentTimeMillis(), "TRANSFER",
                null, sender.getUniqueId(), sender.getName(), receiver.getUniqueId(), receiverName,
                "Direct Payment", 1, amount, currency, 0);
        recordTx(record);

        Messages.send(sender, "payments.pay-sent", "%amount%", amount, "%currency%", currency.getDefaultName(), "%receiver%", receiverName);
        TextUtil.playSound(sender, "ENTITY_EXPERIENCE_ORB_PICKUP");
        markDirty();
        SchedulerUtil.runAsync(plugin, this::save);
        return true;
    }

    public synchronized boolean depositToAccount(Player player, int amount, CurrencyType currency) {
        if (player == null || amount <= 0) return false;
        boolean withdrawn = DiamondEconomy.withdraw(player, amount, config.getDiamondsPerBlock());

        if (!withdrawn) {
            Messages.send(player, "general.insufficient-funds", "%currency%", currency.getDefaultName());
            return false;
        }

        AccountData acc = getAccount(player.getUniqueId());
        if (!isYamlStorage()) {
            if (!databaseManager.atomicCreditAccount(player.getUniqueId(), amount)) {
                refundPlayerFunds(player, amount, currency, new int[]{0, amount});
                Messages.send(player, "general.action-error");
                return false;
            }
            acc.addCurrencyPersisted(currency, amount);
        } else {
            acc.addCurrency(currency, amount);
            SchedulerUtil.runAsync(plugin, this::save);
        }
        Messages.send(player, "banking.deposit-success", "%amount%", amount, "%currency%", currency.getDefaultName());
        TextUtil.playSound(player, "ENTITY_ITEM_PICKUP");
        return true;
    }

    public synchronized boolean withdrawFromAccount(Player player, int amount, CurrencyType currency) {
        if (player == null || amount <= 0) return false;
        AccountData acc = getAccount(player.getUniqueId());
        int available = acc.getUnclaimedDiamonds();

        if (available < amount) {
            Messages.send(player, "banking.withdraw-insufficient", "%available%", available, "%currency%", currency.getDefaultName());
            return false;
        }

        int delivered = withdrawFromAccountAmount(player, amount, currency);
        if (delivered >= amount) {
            Messages.send(player, "banking.withdraw-success", "%amount%", amount, "%currency%", currency.getDefaultName());
        } else {
            Messages.send(player, "banking.withdraw-overflow", "%amount%", delivered,
                    "%currency%", currency.getDefaultName(), "%overflow%", amount - delivered);
        }

        TextUtil.playSound(player, "ENTITY_ITEM_PICKUP");
        if (isYamlStorage()) {
            SchedulerUtil.runAsync(plugin, this::save);
        }
        return delivered > 0;
    }

    /**
     * Moves up to {@code amount} from the collection account into the player's
     * inventory and returns the amount actually delivered. No messages: callers
     * decide how to report (bank withdraw vs. /pay delivery).
     */
    private synchronized int withdrawFromAccountAmount(Player player, int amount, CurrencyType currency) {
        if (player == null || amount <= 0) return 0;
        AccountData acc = getAccount(player.getUniqueId());
        if (!isYamlStorage()) {
            if (acc.hasPendingChanges()
                    && !databaseManager.saveAccounts(java.util.Collections.singletonList(acc))) {
                return 0;
            }
            int take = Math.min(acc.getUnclaimedDiamonds(), amount);
            if (take <= 0) return 0;
            if (!databaseManager.atomicDebitAccount(player.getUniqueId(), take)) {
                return 0;
            }
            acc.deductVirtualDiamondsPersisted(take);
            int failed = DiamondEconomy.deposit(player, take, config.getDiamondsPerBlock());
            if (failed > 0) {
                if (databaseManager.atomicCreditAccount(player.getUniqueId(), failed)) {
                    acc.addCurrencyPersisted(currency, failed);
                } else {
                    acc.addCurrency(currency, failed);
                }
            }
            return take - failed;
        }
        int take = Math.min(acc.getUnclaimedDiamonds(), amount);
        if (take <= 0) return 0;

        int failed = DiamondEconomy.deposit(player, take, config.getDiamondsPerBlock());
        int delivered = take - failed;
        if (delivered > 0) acc.addCurrency(currency, -delivered);
        return delivered;
    }

    /** Computes {fromVirtual, fromPocket} under the active payment mode without mutating state. */
    private boolean computePaymentSplit(Player player, AccountData acc, int amount, int[] outSplit) {
        String mode = config.getPaymentMode();
        int virtualAvail = acc.getVirtualDiamonds();
        int pocketAvail = DiamondEconomy.getBalance(player, config.getDiamondsPerBlock());
        if (mode.equals("VIRTUAL_ONLY")) {
            if (virtualAvail < amount) return false;
            outSplit[0] = amount;
            outSplit[1] = 0;
            return true;
        }
        if (mode.equals("INVENTORY_ONLY")) {
            if (pocketAvail < amount) return false;
            outSplit[0] = 0;
            outSplit[1] = amount;
            return true;
        }
        int takeVirtual = Math.min(virtualAvail, amount);
        int takePocket = amount - takeVirtual;
        if (pocketAvail < takePocket) return false;
        outSplit[0] = takeVirtual;
        outSplit[1] = takePocket;
        return true;
    }

    public synchronized void adminGive(UUID targetUuid, String targetName, int amount, CurrencyType currency) {
        if (targetUuid == null || currency == null || amount <= 0) return;
        AccountData acc = getAccount(targetUuid);
        acc.addCurrency(currency, amount);
        TransactionRecord record = new TransactionRecord(0, System.currentTimeMillis(), "ADMIN_GIVE",
                null, null, "Console/Admin", targetUuid, targetName, "Currency Credit", 1, amount, currency, 0);
        recordTx(record);
        SchedulerUtil.runAsync(plugin, this::save);
    }

    public synchronized boolean adminTake(UUID targetUuid, String targetName, int amount, CurrencyType currency) {
        if (targetUuid == null || currency == null || amount <= 0) return false;
        AccountData acc = getAccount(targetUuid);
        int available = acc.getCurrencyBalance(currency);
        // Balance clamps at zero; the return value tells API callers whether the
        // full requested amount was actually available.
        boolean fullAmount = amount <= available;

        acc.addDiamonds(-amount);
        TransactionRecord record = new TransactionRecord(0, System.currentTimeMillis(), "ADMIN_TAKE",
                null, targetUuid, targetName, null, "Console/Admin", "Currency Debit", 1, amount, currency, 0);
        recordTx(record);
        SchedulerUtil.runAsync(plugin, this::save);
        return fullAmount;
    }

    /**
     * Sets a currency balance to an absolute value (0 clears it). In database
     * mode the row is updated directly so "set" is exact even on a network.
     *
     * @return true when the new balance was applied
     */
    public synchronized boolean adminSet(UUID targetUuid, String targetName, int amount, CurrencyType currency) {
        if (targetUuid == null || currency == null || amount < 0) return false;

        AccountData acc = getAccount(targetUuid);
        if (isYamlStorage()) {
            acc.setCurrency(currency, amount);
        } else {
            if (!databaseManager.setAccountCurrency(targetUuid, currency, amount)) {
                return false;
            }
            acc.setCurrencyPersisted(currency, amount);
        }

        TransactionRecord record = new TransactionRecord(0, System.currentTimeMillis(), "ADMIN_SET",
                null, null, "Console/Admin", targetUuid,
                targetName != null ? targetName : "Unknown",
                "Balance Set", 1, amount, currency, 0);
        recordTx(record);
        markDirty();
        SchedulerUtil.runAsync(plugin, this::save);
        return true;
    }

    /**
     * Adds auto-sell XP to the lifetime total and converts every full
     * {@code xp-per-diamond} boundary into diamonds in the collection account.
     */
    public synchronized AutoSellResult addAutoSellXp(UUID playerUuid, double xp) {
        int perDiamond = Math.max(1, config.getAutoSellXpPerDiamond());
        if (playerUuid == null || xp <= 0) {
            return new AutoSellResult(0, 0, 0, perDiamond);
        }

        if (isYamlStorage()) {
            AccountData acc = getAccount(playerUuid);
            double beforeTotal = acc.getAutoSellXp();
            double afterTotal = beforeTotal + xp;
            int before = (int) Math.floor((beforeTotal + 1e-6) / perDiamond);
            int after = (int) Math.floor((afterTotal + 1e-6) / perDiamond);
            int diamonds = Math.max(0, after - before);

            acc.addAutoSellXp(xp);
            if (diamonds > 0) acc.addDiamonds(diamonds);

            markDirty();
            SchedulerUtil.runAsync(plugin, this::save);
            return new AutoSellResult(diamonds, afterTotal, afterTotal % perDiamond, perDiamond);
        }

        // Database mode: one atomic row update adds the XP and the diamonds.
        DatabaseManager.AutoSellXpResult db = databaseManager.addAutoSellXp(playerUuid, xp, perDiamond);
        if (db == null) return null;

        AccountData acc = getAccount(playerUuid);
        acc.setAutoSellXpPersisted(db.totalXp());
        if (db.diamonds() > 0) {
            acc.addCurrencyPersisted(CurrencyType.DIAMOND, db.diamonds());
        }
        markDirty();
        SchedulerUtil.runAsync(plugin, this::save);
        return new AutoSellResult(db.diamonds(), db.totalXp(), db.totalXp() % perDiamond, perDiamond);
    }

    public synchronized boolean createListing(Player player, ItemStack item, int price, boolean isBIDAuction) {
        return createListing(player, item, price, isBIDAuction, CurrencyType.DIAMOND);
    }

    public synchronized boolean createListing(Player player, ItemStack item, int price, boolean isBIDAuction, CurrencyType currency) {
        if (player == null || item == null || item.getAmount() <= 0 || price <= 0) return false;

        if (isPlayerBanned(player.getUniqueId())) {
            Messages.send(player, "general.banned-notice", "%reason%", getBanReason(player.getUniqueId()));
            return false;
        }

        int currentCount = getPlayerActiveListingCount(player.getUniqueId());
        if (currentCount >= getMaxListings(player)) {
            Messages.send(player, "general.market-limit-reached", "%limit%", getMaxListings(player));
            return false;
        }

        int minPrice = isBIDAuction ? config.getMinBidPrice() : config.getMinBinPrice();
        int maxPrice = isBIDAuction ? config.getMaxBidPrice() : config.getMaxBinPrice();
        if (price < minPrice || price > maxPrice) {
            Messages.send(player, "general.price-out-of-bounds", "%min%", minPrice, "%max%", maxPrice, "%currency%", currency.getDefaultName());
            return false;
        }

        if (isMaterialBlacklisted(item.getType())) {
            Messages.send(player, "general.item-blacklisted");
            return false;
        }

        if (item.hasItemMeta() && item.getItemMeta().hasLore()) {
            for (String loreLine : item.getItemMeta().getLore()) {
                String plainLine = TextUtil.strip(loreLine).toLowerCase();
                for (String kw : config.getBlacklistedLoreKeywords()) {
                    if (plainLine.contains(kw.toLowerCase())) {
                        Messages.send(player, "general.item-restricted-lore", "%keyword%", kw);
                        return false;
                    }
                }
            }
        }

        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
            String name = TextUtil.strip(item.getItemMeta().getDisplayName()).toLowerCase();
            for (String kw : config.getBlacklistedNameKeywords()) {
                if (name.contains(kw.toLowerCase())) {
                    Messages.send(player, "general.item-restricted-name", "%keyword%", kw);
                    return false;
                }
            }
        }

        // Container contents are part of the traded item: a shulker/bundle must
        // not smuggle blacklisted or restricted items past the checks above.
        String restrictedContent = restrictedContainerContent(item, 0);
        if (restrictedContent != null) {
            Messages.send(player, "general.item-restricted-content", "%keyword%", restrictedContent);
            return false;
        }

        if (!config.isAllowDamagedItems() && item.hasItemMeta() && item.getItemMeta() instanceof Damageable dmg) {
            if (dmg.hasDamage()) {
                Messages.send(player, "general.item-damaged");
                return false;
            }
        }

        // Minimum durability percentage (restrictions.min-durability-percent)
        int minDurability = config.getMinDurabilityPercent();
        if (minDurability > 0 && item.hasItemMeta() && item.getItemMeta() instanceof Damageable dmg
                && dmg.hasDamage()) {
            int maxDurability = item.getType().getMaxDurability();
            if (maxDurability > 0) {
                int remainingPercent = (int) Math.round(((maxDurability - dmg.getDamage()) * 100.0) / maxDurability);
                if (remainingPercent < minDurability) {
                    Messages.send(player, "general.item-durability-low", "%percent%", remainingPercent);
                    return false;
                }
            }
        }

        long durationHours = isBIDAuction ? config.getBidDurationHours() : config.getBinDurationHours();
        long now = System.currentTimeMillis();
        long expiresAt = now + (durationHours * 3600_000L);

        UUID listingId = UUID.randomUUID();
        AuctionItem listing = new AuctionItem(listingId, player.getUniqueId(), player.getName(), price, item, now, expiresAt, isBIDAuction, currency);

        // Give other plugins a chance to approve (or block) the listing
        DiamondHouseListEvent listEvent = new DiamondHouseListEvent(player, item, price, isBIDAuction, currency);
        fireEvent(listEvent);
        if (listEvent.isCancelled()) {
            return false;
        }

        activeListings.put(listingId, listing);
        markDirty();

        // Cross-server mode: the row must exist BEFORE the listing becomes purchasable,
        // otherwise the atomic delete lock would reject legitimate single-server buyers.
        // (Stays synchronous by design — async-io only covers audit/stat writes.)
        if (!isYamlStorage()
                && !databaseManager.saveListings(java.util.Collections.singletonList(listing))) {
            activeListings.remove(listingId);
            Messages.send(player, "general.action-error");
            return false;
        }

        // Record transaction
        String itemName = item.hasItemMeta() && item.getItemMeta().hasDisplayName() ?
                item.getItemMeta().getDisplayName() : item.getType().name();
        TransactionRecord record = new TransactionRecord(0, now, isBIDAuction ? "LIST_BID" : "LIST_BIN",
                listingId, player.getUniqueId(), player.getName(), null, null, itemName, item.getAmount(), price, currency, 0);
        recordTx(record);

        // Discord Webhook
        String desc = player.getName() + " listed " + itemName + " (x" + item.getAmount() + ") for " + price + " " + currency.getDefaultName() + "!";
        DiscordWebhook.sendEmbed(config.getDiscordWebhookUrl(),
                isBIDAuction ? "New Haraj" : "New Item Listed", desc, 0x00FF88);

        SchedulerUtil.runAsync(plugin, this::save);
        return true;
    }

    /**
     * Recursively checks shulker/bundle contents for a blacklisted material or a
     * restricted lore/name keyword. Returns the offending token, or null.
     */
    private String restrictedContainerContent(ItemStack item, int depth) {
        if (item == null || depth > 4) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;

        java.util.List<ItemStack> inner = new java.util.ArrayList<>();
        if (meta instanceof org.bukkit.inventory.meta.BlockStateMeta bsm
                && bsm.getBlockState() instanceof org.bukkit.block.ShulkerBox box) {
            inner.addAll(java.util.Arrays.asList(box.getInventory().getContents()));
        } else if (meta instanceof org.bukkit.inventory.meta.BundleMeta bm) {
            inner.addAll(bm.getItems());
        }

        for (ItemStack child : inner) {
            if (child == null) continue;
            if (isMaterialBlacklisted(child.getType())) return child.getType().name();
            if (child.hasItemMeta()) {
                ItemMeta childMeta = child.getItemMeta();
                if (childMeta.hasDisplayName()) {
                    String childName = TextUtil.strip(childMeta.getDisplayName()).toLowerCase();
                    for (String kw : config.getBlacklistedNameKeywords()) {
                        if (childName.contains(kw.toLowerCase())) return kw;
                    }
                }
                if (childMeta.hasLore()) {
                    for (String line : childMeta.getLore()) {
                        if (line == null) continue;
                        String lower = TextUtil.strip(line).toLowerCase();
                        for (String kw : config.getBlacklistedLoreKeywords()) {
                            if (lower.contains(kw.toLowerCase())) return kw;
                        }
                    }
                }
            }
            String nested = restrictedContainerContent(child, depth + 1);
            if (nested != null) return nested;
        }
        return null;
    }

    /**
     * Delivers an item to the inventory and puts anything that does not fit into
     * the claim box instead of dropping it on the ground.
     */
    public void giveOrClaim(Player player, ItemStack item) {
        if (player == null || item == null || item.getAmount() <= 0) return;
        java.util.HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(item);
        if (leftover.isEmpty()) return;
        int overflow = 0;
        for (ItemStack left : leftover.values()) {
            if (left != null && left.getAmount() > 0) {
                getAccount(player.getUniqueId()).addExpiredItem(left);
                overflow += left.getAmount();
            }
        }
        if (overflow > 0) {
            Messages.send(player, "banking.item-claim-overflow", "%overflow%", overflow);
        }
    }

    /** Display name of a listing's item (custom name if present, else material id). */
    private static String itemNameOf(AuctionItem item) {
        ItemStack is = item.getItem();
        return (is.hasItemMeta() && is.getItemMeta().hasDisplayName())
                ? is.getItemMeta().getDisplayName() : is.getType().name();
    }

    public synchronized boolean cancelListing(Player player, UUID listingId) {
        // Seller-facing cancel: the item returns losslessly to the seller's claim box.
        return cancelListing(player, listingId, true, "CANCEL");
    }

    /**
     * Removes a listing. The listing row, bidder refund, claim-box return and the
     * audit log are settled in ONE database transaction, so a crash or a rival
     * server can never half-apply a cancellation.
     *
     * @param returnItem false destroys the item instead of returning it (admin delete)
     * @param actionType audit action label: CANCEL / ADMIN_EXPIRE / ADMIN_DELETE
     */
    public synchronized boolean cancelListing(Player player, UUID listingId, boolean returnItem, String actionType) {
        AuctionItem item = activeListings.get(listingId);
        if (item == null) return false;
        if (!item.getSellerUuid().equals(player.getUniqueId()) && !player.hasPermission("diamondhouse.admin")) {
            return false;
        }

        if (item.isBIDAuction() && !item.getBidHistory().isEmpty() && !player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "listings.listing-cancel-forbidden-bids");
            return false;
        }

        // Third-party approval before the listing is pulled
        DiamondHouseCancelEvent cancelEvent = new DiamondHouseCancelEvent(player, item);
        fireEvent(cancelEvent);
        if (cancelEvent.isCancelled()) {
            return false;
        }

        if (!item.tryLockPurchase()) {
            return false;
        }

        String itemName = itemNameOf(item);
        Bid topBid = item.getHighestBid();
        boolean refundBidder = item.isBIDAuction() && topBid != null;
        UUID bidderUuid = refundBidder ? item.getHighestBidder() : null;
        int refundAmount = refundBidder ? item.getCurrentPrice() : 0;
        CurrencyType cur = item.getCurrency();

        AccountData.ExpiredEntry[] expiredEntry = new AccountData.ExpiredEntry[1];
        Bid[] dbTopBidHolder = new Bid[1];
        if (!isYamlStorage()) {
            final boolean returnToSeller = returnItem;
            boolean claimed;
            try {
                claimed = databaseManager.atomicDeleteAndSettle(listingId, (conn, dbTopBid) -> {
                    dbTopBidHolder[0] = dbTopBid;
                    if (returnToSeller) {
                        expiredEntry[0] = databaseManager.insertExpiredItem(
                                conn, item.getSellerUuid(), item.getItem());
                    }
                    // Always refund the AUTHORITATIVE DB top bidder (never a stale local view).
                    if (item.isBIDAuction() && dbTopBid != null && dbTopBid.getAmount() > 0) {
                        databaseManager.creditAccount(conn, dbTopBid.getBidderUuid(), dbTopBid.getAmount());
                    }
                    databaseManager.insertTransaction(conn, new TransactionRecord(0, System.currentTimeMillis(), actionType,
                            listingId, item.getSellerUuid(), item.getSellerName(), null, null,
                            itemName, item.getItem().getAmount(), item.getPrice(), cur, 0));
                });
            } catch (DatabaseManager.DatabaseException dbError) {
                // The database was not changed: keep the listing intact.
                item.unlockPurchase();
                return false;
            }
            if (!claimed) {
                // A rival server already bought/settled this listing: return nothing here.
                activeListings.remove(listingId);
                item.unlockPurchase();
                return false;
            }
            if (dbTopBidHolder[0] != null) {
                refundBidder = item.isBIDAuction();
                bidderUuid = dbTopBidHolder[0].getBidderUuid();
                refundAmount = dbTopBidHolder[0].getAmount();
            } else {
                refundBidder = false;
                bidderUuid = null;
                refundAmount = 0;
            }
        } else {
            recordTx(new TransactionRecord(0, System.currentTimeMillis(), actionType,
                    listingId, item.getSellerUuid(), item.getSellerName(), null, null,
                    itemName, item.getItem().getAmount(), item.getPrice(), cur, 0));
        }

        activeListings.remove(listingId);
        markDirty();

        // Refund the top bidder if an admin pulled an auction that had bids.
        // The DB settlement already wrote the credit; only memory must follow.
        if (refundBidder && bidderUuid != null && refundAmount > 0) {
            final int fRefund = refundAmount;
            AccountData bidderAcc = getAccount(bidderUuid);
            if (isYamlStorage()) bidderAcc.addCurrency(cur, fRefund);
            else bidderAcc.addCurrencyPersisted(cur, fRefund);
            Player topBidder = Bukkit.getPlayer(bidderUuid);
            if (topBidder != null && topBidder.isOnline()) {
                SchedulerUtil.runPlayer(plugin, topBidder, () -> {
                    Messages.send(topBidder, "transactions.bid-refund-cancelled",
                            "%price%", fRefund, "%currency%", cur.getDefaultName());
                });
            }
        }

        if (returnItem) {
            // Claim box (not raw inventory): survives full inventories and offline sellers.
            AccountData sellerAcc = getAccount(item.getSellerUuid());
            if (isYamlStorage() || expiredEntry[0] == null) {
                sellerAcc.addExpiredItem(item.getItem());
            } else {
                sellerAcc.addPersistedExpiredItem(expiredEntry[0]);
            }
        }

        SchedulerUtil.runAsync(plugin, this::save);
        return true;
    }

    public synchronized PurchaseResult purchaseListing(Player buyer, UUID listingId) {
        AuctionItem item = activeListings.get(listingId);
        if (item == null || item.isExpired()) {
            return PurchaseResult.NOT_FOUND;
        }

        if (item.isBIDAuction()) {
            return PurchaseResult.NOT_FOUND;
        }

        if (item.getSellerUuid().equals(buyer.getUniqueId())) {
            return PurchaseResult.CANNOT_BUY_OWN;
        }

        // Banned players may browse nothing: neither buy nor bid (listing is gated above).
        if (isPlayerBanned(buyer.getUniqueId())) {
            return PurchaseResult.BANNED;
        }

        // Third-party approval before a single diamond moves
        DiamondHousePurchaseEvent purchaseEvent = new DiamondHousePurchaseEvent(buyer, item);
        fireEvent(purchaseEvent);
        if (purchaseEvent.isCancelled()) {
            return PurchaseResult.CANCELLED;
        }

        CurrencyType cur = item.getCurrency();
        if (!hasPlayerFunds(buyer, item.getPrice(), cur)) {
            return PurchaseResult.INSUFFICIENT_FUNDS;
        }

        if (!item.tryLockPurchase()) {
            return PurchaseResult.NOT_FOUND;
        }

        // Deduct using Virtual Bank Account first (HYBRID) or configured payment-mode.
        // On SQL backends the virtual debit happens atomically inside atomicDeleteAndSettle
        // so two servers can NEVER double-spend the same bank balance.
        int[] split = new int[2];
        String itemName = itemNameOf(item);
        Player seller = Bukkit.getPlayer(item.getSellerUuid());
        double taxPercent = calculateTaxRate(item.getSellerUuid(), seller, item.getPrice());
        int grossPrice = item.getPrice();
        int taxDeducted = (int) Math.round(grossPrice * (taxPercent / 100.0));
        int netEarned = Math.max(0, grossPrice - taxDeducted);

        if (!isYamlStorage()) {
            AccountData buyerAcc = getAccount(buyer.getUniqueId());
            if (buyerAcc.hasPendingChanges()
                    && !databaseManager.saveAccounts(java.util.Collections.singletonList(buyerAcc))) {
                item.unlockPurchase();
                return PurchaseResult.NOT_FOUND;
            }
            if (!computePaymentSplit(buyer, buyerAcc, grossPrice, split)) {
                item.unlockPurchase();
                return PurchaseResult.INSUFFICIENT_FUNDS;
            }
            if (split[1] > 0 && !DiamondEconomy.withdraw(buyer, split[1], config.getDiamondsPerBlock())) {
                item.unlockPurchase();
                return PurchaseResult.INSUFFICIENT_FUNDS;
            }

            final int fGross = grossPrice, fTax = taxDeducted, fNet = netEarned;
            final int fTakeVirtual = split[0];
            final String fItemName = itemName;
            boolean locked;
            try {
                locked = databaseManager.atomicDeleteAndSettle(listingId, (conn, dbTopBid) -> {
                    if (fTakeVirtual > 0 && !databaseManager.debitAccount(conn, buyer.getUniqueId(), fTakeVirtual)) {
                        throw new DatabaseManager.InsufficientFundsDbException();
                    }
                    databaseManager.creditAccount(conn, item.getSellerUuid(), fNet);
                    databaseManager.insertTransaction(conn, new TransactionRecord(0, System.currentTimeMillis(), "BUY",
                            listingId, item.getSellerUuid(), item.getSellerName(), buyer.getUniqueId(), buyer.getName(),
                            fItemName, item.getItem().getAmount(), fGross, cur, fTax));
                });
            } catch (DatabaseManager.DatabaseException dbError) {
                item.unlockPurchase();
                if (split[1] > 0) refundPlayerFunds(buyer, split[1], cur, new int[]{0, split[1]});
                if (dbError.getCause() instanceof DatabaseManager.InsufficientFundsDbException) {
                    return PurchaseResult.INSUFFICIENT_FUNDS;
                }
                return PurchaseResult.NOT_FOUND;
            }
            if (!locked) {
                // The row is gone (another server settled it): drop it locally too.
                activeListings.remove(listingId);
                item.unlockPurchase();
                if (split[1] > 0) refundPlayerFunds(buyer, split[1], cur, new int[]{0, split[1]});
                return PurchaseResult.NOT_FOUND;
            }
            if (fTakeVirtual > 0) {
                buyerAcc.deductVirtualDiamondsPersisted(fTakeVirtual);
            }
        } else {
            boolean success = deductPlayerFunds(buyer, item.getPrice(), cur, split);
            if (!success) {
                item.unlockPurchase();
                return PurchaseResult.INSUFFICIENT_FUNDS;
            }
            recordTx(new TransactionRecord(0, System.currentTimeMillis(), "BUY",
                    listingId, item.getSellerUuid(), item.getSellerName(), buyer.getUniqueId(), buyer.getName(),
                    itemName, item.getItem().getAmount(), grossPrice, cur, taxDeducted));
        }

        activeListings.remove(listingId);
        markDirty();
        // Full inventory: keep the item in the buyer's claim box instead of
        // dropping it on the ground.
        giveOrClaim(buyer, item.getItem());

        // Settlement always lands in the collection account first (crash-safe);
        // auto-claim then transfers it into the inventory in the seller's currency.
        // In DB mode the settlement transaction already wrote the credit.
        AccountData sellerAccount = getAccount(item.getSellerUuid());
        if (isYamlStorage()) sellerAccount.addCurrency(cur, netEarned);
        else sellerAccount.addCurrencyPersisted(cur, netEarned);

        if (config.isAutoClaimDiamonds() && seller != null && seller.isOnline()) {
            final int claimAmount = netEarned;
            SchedulerUtil.runPlayer(plugin, seller, () -> withdrawFromAccount(seller, claimAmount, cur));
        }

        if (seller != null && seller.isOnline()) {
            SchedulerUtil.runPlayer(plugin, seller, () -> {
                String taxMsg = taxDeducted > 0 ? " &7(Tax: &c" + item.formatPrice(taxDeducted) + "&7)" : "";
                Messages.send(seller, "transactions.item-sold-notification",
                        "%item%", itemName, "%buyer%", buyer.getName(),
                        "%price%", netEarned, "%currency%", cur.getDefaultName(), "%tax%", taxMsg);
                if (!config.isAutoClaimDiamonds()) {
                    Messages.send(seller, "transactions.claim-hint");
                }
                TextUtil.playSound(seller, config.getSoundSold());
            });
        }

        // Server-wide "item sold" broadcast (mute-aware, feature-flagged)
        if (config.isBroadcastItemSold()) {
            broadcast(Messages.get("broadcasts.broadcast-item-sold",
                    "%item%", itemName, "%seller%", item.getSellerName(), "%buyer%", buyer.getName(),
                    "%price%", grossPrice, "%currency%", cur.getDefaultName()), buyer);
        }

        // Post-settlement event for logging / quest / shop plugins
        fireEvent(new DiamondHouseSoldEvent(buyer, item, itemName, grossPrice, taxDeducted, netEarned));

        DiscordWebhook.sendEmbed(config.getDiscordWebhookUrl(), "Item Purchased",
                buyer.getName() + " bought " + itemName + " from " + item.getSellerName() + " for " + grossPrice, 0x00AAFF);

        SchedulerUtil.runAsync(plugin, this::save);
        return PurchaseResult.SUCCESS;
    }

    public synchronized BidResult placeBid(Player bidder, UUID listingId, int bidAmount) {
        AuctionItem item = activeListings.get(listingId);
        if (item == null) return BidResult.NOT_FOUND;
        if (item.isExpired()) return BidResult.EXPIRED;
        if (!item.isBIDAuction()) return BidResult.NOT_BID_AUCTION;

        if (item.getSellerUuid().equals(bidder.getUniqueId())) {
            return BidResult.CANNOT_BID_OWN;
        }

        // Banned players cannot participate in auctions either.
        if (isPlayerBanned(bidder.getUniqueId())) {
            return BidResult.BANNED;
        }

        if (bidder.getUniqueId().equals(item.getHighestBidder())) {
            return BidResult.ALREADY_TOP_BID;
        }

        String itemName = itemNameOf(item);

        int minBid = item.getNextMinBid(config.getBidIncreasePercent());
        if (bidAmount < minBid) {
            return BidResult.BID_TOO_LOW;
        }
        if (bidAmount > config.getMaxBidPrice()) {
            return BidResult.BID_TOO_HIGH;
        }

        if (!hasPlayerFunds(bidder, bidAmount, item.getCurrency())) {
            return BidResult.INSUFFICIENT_FUNDS;
        }

        // Third-party approval before the bid is charged
        DiamondHouseBidEvent bidEvent = new DiamondHouseBidEvent(bidder, item, bidAmount);
        fireEvent(bidEvent);
        if (bidEvent.isCancelled()) {
            return BidResult.CANCELLED;
        }

        if (!item.tryLockPurchase()) {
            return BidResult.NOT_FOUND;
        }

        // Snapshot previous top bid before mutating anything
        UUID prevBidderUuid = item.getHighestBidder();
        int prevBidAmount = prevBidderUuid != null ? item.getCurrentPrice() : 0;
        long now = System.currentTimeMillis();
        long newExpiresAt = item.computeBidExpiresAt(config.getLastBidExtraTimeSeconds());
        Bid newBid = new Bid(bidder.getUniqueId(), bidder.getName(), bidAmount, now);
        TransactionRecord record = new TransactionRecord(0, now, "BID_PLACED",
                listingId, item.getSellerUuid(), item.getSellerName(), bidder.getUniqueId(), bidder.getName(),
                itemName, item.getItem().getAmount(), bidAmount, item.getCurrency(), 0);

        int[] split = new int[2];
        if (!isYamlStorage()) {
            // Flush any PRIOR pending changes on this bidder first so SQL sees their true balance.
            AccountData bidderAcc = getAccount(bidder.getUniqueId());
            if (bidderAcc.hasPendingChanges()
                    && !databaseManager.saveAccounts(java.util.Collections.singletonList(bidderAcc))) {
                item.unlockPurchase();
                return BidResult.NOT_FOUND;
            }

            // Compute exact virtual vs pocket split WITHOUT mutating bidderAcc yet.
            if (!computePaymentSplit(bidder, bidderAcc, bidAmount, split)) {
                item.unlockPurchase();
                return BidResult.INSUFFICIENT_FUNDS;
            }
            int takeVirtual = split[0];
            int takePocket = split[1];

            if (takePocket > 0 && !DiamondEconomy.withdraw(bidder, takePocket, config.getDiamondsPerBlock())) {
                item.unlockPurchase();
                return BidResult.INSUFFICIENT_FUNDS;
            }

            DatabaseManager.BidDbResult dbRes;
            try {
                dbRes = databaseManager.atomicPlaceBid(
                        listingId, newBid, newExpiresAt,
                        prevBidderUuid, prevBidAmount, config.getBidIncreasePercent(),
                        bidder.getUniqueId(), takeVirtual, record);
            } catch (DatabaseManager.DatabaseException dbError) {
                item.unlockPurchase();
                if (takePocket > 0) refundPlayerFunds(bidder, takePocket, item.getCurrency(), new int[]{0, takePocket});
                return BidResult.NOT_FOUND;
            }
            if (dbRes != DatabaseManager.BidDbResult.SUCCESS) {
                item.unlockPurchase();
                // DB rolled back takeVirtual; refund ONLY the physical pocket portion.
                if (takePocket > 0) refundPlayerFunds(bidder, takePocket, item.getCurrency(), new int[]{0, takePocket});
                if (dbRes == DatabaseManager.BidDbResult.NOT_FOUND) {
                    activeListings.remove(listingId);
                    return BidResult.NOT_FOUND;
                }
                if (dbRes == DatabaseManager.BidDbResult.EXPIRED) {
                    return BidResult.EXPIRED;
                }
                if (dbRes == DatabaseManager.BidDbResult.INSUFFICIENT_FUNDS) {
                    return BidResult.INSUFFICIENT_FUNDS;
                }
                // RACE_LOST: refresh listing from DB so the bidder sees the real top bid
                AuctionItem refreshed = databaseManager.loadListing(listingId);
                if (refreshed != null) {
                    activeListings.put(listingId, refreshed);
                }
                return BidResult.BID_TOO_LOW;
            }
            // DB committed takeVirtual; reflect in memory without queuing a pending delta.
            if (takeVirtual > 0) {
                bidderAcc.deductVirtualDiamondsPersisted(takeVirtual);
            }
        } else {
            boolean success = deductPlayerFunds(bidder, bidAmount, item.getCurrency(), split);
            if (!success) {
                item.unlockPurchase();
                return BidResult.INSUFFICIENT_FUNDS;
            }
        }

        // Refund previous top bidder (in DB mode, atomicPlaceBid already credited the DB row!)
        if (prevBidderUuid != null) {
            AccountData prevAccount = getAccount(prevBidderUuid);
            if (isYamlStorage()) {
                prevAccount.addCurrency(item.getCurrency(), prevBidAmount);
            } else {
                prevAccount.addCurrencyPersisted(item.getCurrency(), prevBidAmount);
            }

            Player prevBidder = Bukkit.getPlayer(prevBidderUuid);
            if (prevBidder != null && prevBidder.isOnline()) {
                SchedulerUtil.runPlayer(plugin, prevBidder, () -> {
                    // The alert reports the NEW highest bid, not the amount that was refunded.
                    Messages.send(prevBidder, "bids.outbid-alert", "%bidder%", bidder.getName(),
                            "%item%", itemName, "%amount%", bidAmount,
                            "%currency%", item.getCurrency().getDefaultName());
                    TextUtil.playSound(prevBidder, config.getSoundOutbid());
                });
            }
        }

        if (isYamlStorage()) {
            item.addBid(bidder, bidAmount, config.getLastBidExtraTimeSeconds());
            recordTx(record);
        } else {
            item.applyPersistedBid(newBid, newExpiresAt);
        }
        item.unlockPurchase();
        markDirty();

        Messages.send(bidder, "bids.bid-placed-success", "%amount%", bidAmount,
                "%currency%", item.getCurrency().getDefaultName(), "%item%", itemName);
        TextUtil.playSound(bidder, config.getSoundBid());

        Player seller = Bukkit.getPlayer(item.getSellerUuid());
        if (seller != null && seller.isOnline()) {
            SchedulerUtil.runPlayer(plugin, seller, () -> {
                Messages.send(seller, "bids.new-bid-seller-alert", "%amount%", bidAmount,
                        "%currency%", item.getCurrency().getDefaultName(), "%bidder%", bidder.getName(),
                        "%item%", itemName);
            });
        }

        SchedulerUtil.runAsync(plugin, this::save);
        return BidResult.SUCCESS;
    }

    public synchronized void checkExpirations() {
        long now = System.currentTimeMillis();
        List<UUID> toExpire = new ArrayList<>();

        for (AuctionItem item : activeListings.values()) {
            if (now >= item.getExpiresAt()) {
                toExpire.add(item.getId());
            }
        }

        if (toExpire.isEmpty()) return;

        boolean settledAny = false;

        for (UUID id : toExpire) {
            AuctionItem item = activeListings.get(id);
            if (item == null || now < item.getExpiresAt()) continue;

            String itemName = itemNameOf(item);
            boolean bidWon = item.isBIDAuction() && !item.getBidHistory().isEmpty();
            UUID winnerUuid = bidWon ? item.getHighestBidder() : null;
            int winningPrice = bidWon ? item.getCurrentPrice() : 0;
            CurrencyType cur = item.getCurrency();

            int taxDeducted = 0;
            int netEarned = 0;
            String winnerName = null;
            if (bidWon) {
                winnerName = item.getHighestBidderName();
                Player seller = Bukkit.getPlayer(item.getSellerUuid());
                double taxPercent = calculateTaxRate(item.getSellerUuid(), seller, winningPrice);
                taxDeducted = (int) Math.round(winningPrice * (taxPercent / 100.0));
                netEarned = Math.max(0, winningPrice - taxDeducted);
            }

            // Settle using the authoritative DB top bid inside ONE atomic transaction.
            AccountData.ExpiredEntry[] winnerEntry = new AccountData.ExpiredEntry[1];
            AccountData.ExpiredEntry[] sellerEntry = new AccountData.ExpiredEntry[1];
            final int[] settledWin = {winningPrice, taxDeducted, netEarned};
            final boolean[] settledWon = {bidWon};
            final UUID[] settledWinnerUuid = {winnerUuid};
            final String[] settledWinnerName = {winnerName};
            if (!isYamlStorage()) {
                final String fItemName = itemName;
                boolean claimed;
                try {
                    claimed = databaseManager.atomicDeleteAndSettle(id, (conn, dbTopBid) -> {
                        boolean realWon = item.isBIDAuction() && dbTopBid != null;
                        settledWon[0] = realWon;
                        if (realWon) {
                            UUID realWinner = dbTopBid.getBidderUuid();
                            String realWinnerName = dbTopBid.getBidderName();
                            int realPrice = dbTopBid.getAmount();
                            Player seller = Bukkit.getPlayer(item.getSellerUuid());
                            double taxPct = calculateTaxRate(item.getSellerUuid(), seller, realPrice);
                            int realTax = (int) Math.round(realPrice * (taxPct / 100.0));
                            int realNet = Math.max(0, realPrice - realTax);
                            settledWinnerUuid[0] = realWinner;
                            settledWinnerName[0] = realWinnerName;
                            settledWin[0] = realPrice;
                            settledWin[1] = realTax;
                            settledWin[2] = realNet;

                            winnerEntry[0] = databaseManager.insertExpiredItem(conn, realWinner, item.getItem());
                            databaseManager.creditAccount(conn, item.getSellerUuid(), realNet);
                            databaseManager.insertTransaction(conn, new TransactionRecord(0, now, "AUCTION_WON",
                                    id, item.getSellerUuid(), item.getSellerName(), realWinner, realWinnerName,
                                    fItemName, item.getItem().getAmount(), realPrice, cur, realTax));
                        } else {
                            sellerEntry[0] = databaseManager.insertExpiredItem(conn, item.getSellerUuid(), item.getItem());
                            databaseManager.insertTransaction(conn, new TransactionRecord(0, now, "EXPIRE",
                                    id, item.getSellerUuid(), item.getSellerName(), null, null,
                                    fItemName, item.getItem().getAmount(), item.getPrice(), cur, 0));
                        }
                    });
                } catch (DatabaseManager.DatabaseException dbError) {
                    // Keep the listing for the next sweep; nothing was committed.
                    continue;
                }
                if (!claimed) {
                    activeListings.remove(id);
                    continue;
                }
                bidWon = settledWon[0];
                winnerUuid = settledWinnerUuid[0];
                winnerName = settledWinnerName[0];
                winningPrice = settledWin[0];
                taxDeducted = settledWin[1];
                netEarned = settledWin[2];
            } else {
                recordTx(new TransactionRecord(0, now, bidWon ? "AUCTION_WON" : "EXPIRE",
                        id, item.getSellerUuid(), item.getSellerName(), winnerUuid, winnerName,
                        itemName, item.getItem().getAmount(), bidWon ? winningPrice : item.getPrice(), cur, taxDeducted));
            }

            activeListings.remove(id);
            settledAny = true;
            markDirty();

            Player seller = Bukkit.getPlayer(item.getSellerUuid());
            if (bidWon) {
                // Effectively-final copies for the notification lambdas below
                final String wName = winnerName;
                final int net = netEarned;
                final int winPrice = winningPrice;
                final int taxForEvent = taxDeducted;

                AccountData winnerAccount = getAccount(winnerUuid);
                if (isYamlStorage() || winnerEntry[0] == null) winnerAccount.addExpiredItem(item.getItem());
                else winnerAccount.addPersistedExpiredItem(winnerEntry[0]);

                AccountData sellerAccount = getAccount(item.getSellerUuid());
                if (isYamlStorage()) sellerAccount.addCurrency(cur, netEarned);
                else sellerAccount.addCurrencyPersisted(cur, netEarned);

                // Post-settlement event: memory now matches the committed state.
                fireEvent(new DiamondHouseAuctionEndEvent(item, winnerUuid, wName, itemName, winPrice, taxForEvent, net));

                // Auto-claim moves the credit into the seller's inventory — in the
                // auction's own currency, on the seller's own region thread.
                if (config.isAutoClaimDiamonds() && seller != null && seller.isOnline()) {
                    final int claimAmount = netEarned;
                    SchedulerUtil.runPlayer(plugin, seller, () -> withdrawFromAccount(seller, claimAmount, cur));
                }

                Player winner = Bukkit.getPlayer(winnerUuid);
                if (winner != null && winner.isOnline()) {
                    SchedulerUtil.runPlayer(plugin, winner, () -> {
                        Messages.send(winner, "transactions.auction-won-notification", "%item%", itemName,
                                "%price%", winPrice, "%currency%", cur.getDefaultName());
                        TextUtil.playSound(winner, "UI_TOAST_CHALLENGE_COMPLETE");
                    });
                }

                if (seller != null && seller.isOnline()) {
                    SchedulerUtil.runPlayer(plugin, seller, () -> {
                        Messages.send(seller, "transactions.auction-sold-notification", "%item%", itemName,
                                "%buyer%", wName, "%price%", net,
                                "%currency%", cur.getDefaultName());
                        TextUtil.playSound(seller, config.getSoundSold());
                    });
                }

                if (config.isBroadcastAuctionWon() && wName != null) {
                    broadcast(Messages.get("broadcasts.broadcast-auction-won",
                            "%winner%", wName, "%item%", itemName,
                            "%price%", winPrice, "%currency%", cur.getDefaultName()), null);
                }

                DiscordWebhook.sendEmbed(config.getDiscordWebhookUrl(), "Auction Ended",
                        wName + " won " + itemName + " for " + winPrice + " " + cur.getDefaultName(), 0xAA00FF);
            } else {
                AccountData sellerAccount = getAccount(item.getSellerUuid());
                if (isYamlStorage() || sellerEntry[0] == null) sellerAccount.addExpiredItem(item.getItem());
                else sellerAccount.addPersistedExpiredItem(sellerEntry[0]);

                if (seller != null && seller.isOnline()) {
                    SchedulerUtil.runPlayer(plugin, seller, () -> {
                        Messages.send(seller, "listings.listing-expired-alert");
                    });
                }
            }
        }

        if (settledAny) {
            SchedulerUtil.runAsync(plugin, this::save);
        }
    }

    public List<AuctionItem> getFilteredListings(String search, Category category, SortMode sort, BinFilter binFilter) {
        return getFilteredListings(search, category, sort, binFilter, RarityFilter.ALL, SpecialFilter.ALL);
    }

    public List<AuctionItem> getFilteredListings(String search, Category category, SortMode sort, BinFilter binFilter,
                                                RarityFilter rarityFilter, SpecialFilter specialFilter) {
        final SortMode effectiveSort = sort != null ? sort : SortMode.NEWEST;
        return activeListings.values().stream()
                .filter(item -> !item.isExpired())
                .filter(item -> {
                    if (binFilter == BinFilter.BIN_ONLY) return !item.isBIDAuction();
                    if (binFilter == BinFilter.BIDS_ONLY) return item.isBIDAuction();
                    return true;
                })
                .filter(item -> category == null || category.matches(item.getItem().getType()))
                .filter(item -> rarityFilter == null || rarityFilter.matches(item.getItem()))
                .filter(item -> specialFilter == null || specialFilter.matches(item.getItem()))
                .filter(item -> {
                    if (search == null || search.trim().isEmpty()) return true;
                    String q = search.toLowerCase().trim();
                    ItemStack is = item.getItem();
                    if (is.getType().name().toLowerCase().contains(q)) return true;
                    if (item.getSellerName().toLowerCase().contains(q)) return true;
                    if (is.hasItemMeta()) {
                        ItemMeta m = is.getItemMeta();
                        // Strip color codes so §-formatting never leaks into match results
                        if (m.hasDisplayName() && TextUtil.strip(m.getDisplayName()).toLowerCase().contains(q)) return true;
                        if (m.hasLore()) {
                            for (String l : m.getLore()) {
                                if (TextUtil.strip(l).toLowerCase().contains(q)) return true;
                            }
                        }
                    }
                    return false;
                })
                .sorted((a, b) -> {
                    switch (effectiveSort) {
                        case OLDEST:
                            return Long.compare(a.getCreatedAt(), b.getCreatedAt());
                        case PRICE_LOW_HIGH:
                            return Integer.compare(a.getCurrentPrice(), b.getCurrentPrice());
                        case PRICE_HIGH_LOW:
                            return Integer.compare(b.getCurrentPrice(), a.getCurrentPrice());
                        case ENDING_SOON:
                            return Long.compare(a.getRemainingTime(), b.getRemainingTime());
                        case NEWEST:
                        default:
                            return Long.compare(b.getCreatedAt(), a.getCreatedAt());
                    }
                })
                .collect(Collectors.toList());
    }

    private boolean isYamlStorage() {
        return dbType().equals("YAML");
    }

    public boolean hasPlayerFunds(Player player, int amount, CurrencyType currency) {
        if (player == null || amount <= 0) return false;
        AccountData acc = getAccountReadOnly(player.getUniqueId());
        String mode = config.getPaymentMode();

        int virtual = acc.getVirtualDiamonds();
        int pocket = DiamondEconomy.getBalance(player, config.getDiamondsPerBlock());
        if (mode.equals("VIRTUAL_ONLY")) return virtual >= amount;
        if (mode.equals("INVENTORY_ONLY")) return pocket >= amount;
        return ((long) virtual + pocket) >= amount;
    }

    public synchronized boolean deductPlayerFunds(Player player, int amount, CurrencyType currency) {
        return deductPlayerFunds(player, amount, currency, null);
    }

    /**
     * @param outSplit optional {fromVirtualAccount, fromPocket} receipt so a later
     *                 refund can return money to exactly where it came from.
     */
    public synchronized boolean deductPlayerFunds(Player player, int amount, CurrencyType currency, int[] outSplit) {
        if (outSplit != null) {
            outSplit[0] = 0;
            outSplit[1] = 0;
        }
        if (!hasPlayerFunds(player, amount, currency)) return false;

        AccountData acc = getAccount(player.getUniqueId());
        String mode = config.getPaymentMode();

        // DIAMONDS
        if (mode.equals("VIRTUAL_ONLY")) {
            boolean ok = acc.deductVirtualDiamonds(amount);
            if (ok && outSplit != null) outSplit[0] = amount;
            return ok;
        }
        if (mode.equals("INVENTORY_ONLY")) {
            boolean ok = DiamondEconomy.withdraw(player, amount, config.getDiamondsPerBlock());
            if (ok && outSplit != null) outSplit[1] = amount;
            return ok;
        }

        // HYBRID: Virtual Bank Balance first!
        int takeVirtual = Math.min(acc.getVirtualDiamonds(), amount);
        int remainder = amount - takeVirtual;

        if (remainder > 0 && !DiamondEconomy.hasEnough(player, remainder, config.getDiamondsPerBlock())) {
            return false;
        }

        acc.deductVirtualDiamonds(takeVirtual);
        if (remainder > 0) {
            DiamondEconomy.withdraw(player, remainder, config.getDiamondsPerBlock());
        }
        if (outSplit != null) {
            outSplit[0] = takeVirtual;
            outSplit[1] = remainder;
        }
        return true;
    }

    public synchronized void refundPlayerFunds(Player player, int amount, CurrencyType currency) {
        refundPlayerFunds(player, amount, currency, null);
    }

    /**
     * Returns money to the exact sources recorded by
     * {@link #deductPlayerFunds(Player, int, CurrencyType, int[])} so payment-mode
     * invariants hold (INVENTORY_ONLY refunds land in the inventory, not the bank).
     * With no split information the amount goes to the collection account.
     */
    public synchronized void refundPlayerFunds(Player player, int amount, CurrencyType currency, int[] split) {
        if (player == null || amount <= 0) return;

        int fromAccount = split != null ? split[0] : amount;
        int fromPocket = split != null ? split[1] : 0;
        AccountData acc = getAccount(player.getUniqueId());

        if (fromAccount > 0) {
            acc.addCurrency(currency, fromAccount);
        }
        if (fromPocket > 0) {
            int leftover = DiamondEconomy.deposit(player, fromPocket, config.getDiamondsPerBlock());
            if (leftover > 0) {
                acc.addCurrency(currency, leftover);
            }
        }
    }

    public synchronized void syncFromDatabase() {
        if (isYamlStorage()) return;

        try {
            Map<UUID, AuctionItem> dbListings = databaseManager.loadAllListingsOrNull();
            if (dbListings == null) {
                plugin.getLogger().warning("Skipping market sync: the database could not be read.");
                return;
            }
            activeListings.keySet().removeIf(id -> !dbListings.containsKey(id));
            activeListings.putAll(dbListings);

            // Flush this server's account deltas before adopting the network view.
            if (!databaseManager.saveAccounts(accounts.values())) {
                plugin.getLogger().warning("Skipping account sync: local changes could not be flushed.");
                return;
            }
            Map<UUID, AccountData> dbAccounts = databaseManager.loadAllAccountsOrNull();
            if (dbAccounts == null) {
                plugin.getLogger().warning("Skipping account sync: the database could not be read.");
                return;
            }
            for (Map.Entry<UUID, AccountData> entry : dbAccounts.entrySet()) {
                AccountData local = getAccount(entry.getKey());
                // A local mutation raced in after the flush; keep it and let the
                // next sync pick up the remote value.
                if (local.hasPendingChanges()) continue;
                AccountData remote = entry.getValue();
                local.applySnapshot(remote.getUnclaimedDiamonds(),
                        remote.getAutoSellXp(), remote.getExpiredEntries());
            }

            // Keep network-wide bans in sync across MySQL servers
            Map<UUID, String> dbBans = databaseManager.loadAllBansOrNull();
            if (dbBans != null) {
                bannedPlayers.clear();
                bannedPlayers.putAll(dbBans);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to sync auctions from database: " + e.getMessage());
        }
    }
}
