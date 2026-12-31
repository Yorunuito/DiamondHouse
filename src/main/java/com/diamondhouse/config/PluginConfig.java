package com.diamondhouse.config;

import com.diamondhouse.util.TextUtil;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;

import java.util.*;

/**
 * Type-safe configuration holder allowing server owners complete control.
 */
public class PluginConfig {

    private final Plugin plugin;

    // Economy & Currency
    private int diamondsPerBlock;
    private String currencyName;
    private double salesTaxPercent;
    private int listingFeeFixed;
    private double listingFeePercent;
    private int minBinPrice;
    private int maxBinPrice;
    private int minBidPrice;
    private int maxBidPrice;
    private double bidIncreasePercent;
    private int lastBidExtraTimeSeconds;
    private boolean autoClaimDiamonds;
    private String paymentMode; // "HYBRID", "VIRTUAL_ONLY", "INVENTORY_ONLY"

    // Database & Cross-Server Sync
    private boolean crossServerSyncEnabled;
    private int crossServerSyncIntervalSeconds;
    private boolean asyncIo;

    // Durations & Limits
    private long binDurationHours;
    private long bidDurationHours;
    private int defaultMaxListings;
    private int expirationCheckIntervalSeconds;
    private int autoSaveIntervalMinutes;

    // Feature toggles (features.*)
    private boolean marketStatsEnabled;
    private boolean transactionHistoryEnabled;
    private boolean shulkerInspectionEnabled;
    private boolean bundleInspectionEnabled;
    private boolean advancedFiltersEnabled;

    // Automatic item selling
    private boolean autoSellEnabled;
    private int autoSellXpPerDiamond;
    private double autoSellBlockDefaultXp;
    private double autoSellItemDefaultXp;
    private double autoSellEnchantedMultiplier;
    private double autoSellMinDurabilityMultiplier;
    private boolean autoSellSkipCustomItems;

    // Soft-dependency toggles (hooks.*)
    private boolean hookVault;
    private boolean hookPlaceholderApi;
    private boolean hookLuckPerms;
    private boolean hookEssentials;

    // Item Filters & Restrictions
    private final Set<String> blacklistedMaterials = new HashSet<>();
    private final List<String> blacklistedLoreKeywords = new ArrayList<>();
    private final List<String> blacklistedNameKeywords = new ArrayList<>();
    private boolean allowDamagedItems;
    private int minDurabilityPercent;

    // GUI Titles
    private String titleMain;
    private String titleConfirmBuy;
    private String titleConfirmBid;
    private String titleMyListings;
    private String titleMyBids;
    private String titleExpired;
    private String titleAdmin;
    private String titleShulkerPreview;
    private String titleBundlePreview;
    private String titleMarketStats;
    private String titleTransactionHistory;
    private String titleAutoSell;
    // GUI Slots
    private int slotProfile;
    private int slotSearch;
    private int slotFilter;
    private int slotPreviousPage;
    private int slotRefresh;
    private int slotNextPage;
    private int slotMyListings;
    private int slotExpired;
    private int slotCollectionBox;

    // Broadcasts & Discord
    private boolean broadcastBinSell;
    private boolean broadcastBidSell;
    private boolean broadcastItemSold;
    private boolean broadcastAuctionWon;
    private String discordWebhookUrl;

    // Sounds
    private String soundOpenGui;
    private String soundPurchase;
    private String soundBid;
    private String soundOutbid;
    private String soundListed;
    private String soundSold;
    private String soundCancel;
    private String soundError;
    private String soundPageTurn;

    public PluginConfig(Plugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void load() {
        FileConfiguration c = plugin.getConfig();

        // Economy
        this.diamondsPerBlock = Math.max(1, c.getInt("economy.diamonds-per-block",
                c.getInt("currencies.diamonds.diamonds-per-block", 9)));
        // Currency display name lives under currencies.diamonds.* in config.yml;
        // the legacy economy.currency-name path is honoured as a fallback.
        this.currencyName = c.getString("currencies.diamonds.name",
                c.getString("economy.currency-name", "Diamonds"));
        this.salesTaxPercent = Math.min(100.0, Math.max(0.0, c.getDouble("economy.sales-tax-percent", 0.0)));
        this.listingFeeFixed = Math.max(0, c.getInt("economy.listing-fee-fixed-diamonds", 0));
        this.listingFeePercent = Math.min(100.0, Math.max(0.0, c.getDouble("economy.listing-fee-percent", 0.0)));
        this.minBinPrice = Math.max(1, c.getInt("economy.min-bin-price", 1));
        this.maxBinPrice = Math.max(this.minBinPrice, c.getInt("economy.max-bin-price", 1000000));
        this.minBidPrice = Math.max(1, c.getInt("economy.min-bid-price", 1));
        this.maxBidPrice = Math.max(this.minBidPrice, c.getInt("economy.max-bid-price", 1000000));
        this.bidIncreasePercent = Math.max(0.0, c.getDouble("economy.bid-increase-percent", 25.0));
        this.lastBidExtraTimeSeconds = Math.max(0, c.getInt("economy.last-bid-extra-time-seconds", 60));
        this.autoClaimDiamonds = c.getBoolean("economy.auto-claim-diamonds-to-inventory", false);
        this.paymentMode = c.getString("economy.payment-mode", "HYBRID").toUpperCase().trim();
        if (!paymentMode.equals("HYBRID") && !paymentMode.equals("VIRTUAL_ONLY") && !paymentMode.equals("INVENTORY_ONLY")) {
            plugin.getLogger().warning("Unknown economy.payment-mode '" + paymentMode + "' — falling back to HYBRID.");
            this.paymentMode = "HYBRID";
        }

        // Database & Cross-Server Sync
        this.crossServerSyncEnabled = c.getBoolean("database.cross-server-sync.enabled", true);
        this.crossServerSyncIntervalSeconds = c.getInt("database.cross-server-sync.interval-seconds", 5);
        this.asyncIo = c.getBoolean("database.async-io", false);

        // Durations
        this.binDurationHours = Math.max(1L, c.getLong("auction.bin-duration-hours", 48));
        this.bidDurationHours = Math.max(1L, c.getLong("auction.bid-duration-hours", 2));
        this.defaultMaxListings = c.getInt("auction.default-max-listings", 10);
        this.expirationCheckIntervalSeconds = Math.max(1, c.getInt("auction.expiration-check-interval-seconds", 60));
        this.autoSaveIntervalMinutes = Math.max(1, c.getInt("auction.auto-save-interval-minutes", 5));

        // Feature toggles
        this.marketStatsEnabled = c.getBoolean("features.market-stats-enabled", true);
        this.transactionHistoryEnabled = c.getBoolean("features.transaction-history-enabled", true);
        this.shulkerInspectionEnabled = c.getBoolean("features.shulker-inspection-enabled", true);
        this.bundleInspectionEnabled = c.getBoolean("features.bundle-inspection-enabled", true);
        this.advancedFiltersEnabled = c.getBoolean("features.advanced-filters-enabled", true);

        // Automatic selling
        this.autoSellEnabled = c.getBoolean("autosell.enabled", true);
        this.autoSellXpPerDiamond = Math.max(1, c.getInt("autosell.xp-per-diamond", 100));
        this.autoSellBlockDefaultXp = Math.max(0.0, c.getDouble("autosell.block-default-xp", 0.02));
        this.autoSellItemDefaultXp = Math.max(0.0, c.getDouble("autosell.item-default-xp", 0.0));
        this.autoSellEnchantedMultiplier = Math.max(1.0, c.getDouble("autosell.enchanted-multiplier", 1.25));
        this.autoSellMinDurabilityMultiplier = Math.min(1.0, Math.max(0.0,
                c.getDouble("autosell.min-durability-multiplier", 0.1)));
        this.autoSellSkipCustomItems = c.getBoolean("autosell.skip-custom-items", true);

        // Soft-dependency toggles
        this.hookVault = c.getBoolean("hooks.vault", true);
        this.hookPlaceholderApi = c.getBoolean("hooks.placeholderapi", true);
        this.hookLuckPerms = c.getBoolean("hooks.luckperms", true);
        this.hookEssentials = c.getBoolean("hooks.essentials", true);

        // Restrictions
        blacklistedMaterials.clear();
        List<String> bMat = c.getStringList("restrictions.blacklisted-materials");
        if (bMat != null) {
            for (String material : bMat) {
                if (material != null && !material.isBlank()) {
                    blacklistedMaterials.add(material.toUpperCase());
                }
            }
        }

        blacklistedLoreKeywords.clear();
        List<String> bLore = c.getStringList("restrictions.blacklisted-lore-keywords");
        if (bLore != null) blacklistedLoreKeywords.addAll(bLore);

        blacklistedNameKeywords.clear();
        List<String> bName = c.getStringList("restrictions.blacklisted-name-keywords");
        if (bName != null) blacklistedNameKeywords.addAll(bName);

        this.allowDamagedItems = c.getBoolean("restrictions.allow-damaged-items", true);
        this.minDurabilityPercent = Math.min(100, Math.max(0, c.getInt("restrictions.min-durability-percent", 0)));

        // GUI Titles
        this.titleMain = c.getString("gui.titles.main-auction", "&8Diamond House &7(Safhe %page%/%pages%)");
        this.titleConfirmBuy = c.getString("gui.titles.confirm-buy", "&8Taeed kharid");
        this.titleConfirmBid = c.getString("gui.titles.confirm-bid", "&8Bid dadan");
        this.titleMyListings = c.getString("gui.titles.my-listings", "&8Listing haye faal");
        this.titleMyBids = c.getString("gui.titles.my-bids", "&8Bid haye faal");
        this.titleExpired = c.getString("gui.titles.expired-items", "&8Item haye expire");
        this.titleAdmin = c.getString("gui.titles.admin-menu", "&4&lPanel admin");
        this.titleShulkerPreview = c.getString("gui.titles.shulker-preview", "&8Pishnamayesh shulker");
        this.titleBundlePreview = c.getString("gui.titles.bundle-preview", "&8Pishnamayesh bundle");
        this.titleMarketStats = c.getString("gui.titles.market-stats", "&8Amar bazar");
        this.titleTransactionHistory = c.getString("gui.titles.transaction-history", "&8Tarikhche");
        this.titleAutoSell = c.getString("gui.titles.autosell", "&8Forush khodkar");

        // GUI Slots (bottom row only: 45-53; invalid/duplicate values fall back)
        java.util.Set<Integer> usedSlots = new java.util.HashSet<>();
        this.slotProfile = readSlot(c, "gui.slots.profile", 45, usedSlots);
        this.slotSearch = readSlot(c, "gui.slots.search", 46, usedSlots);
        this.slotFilter = readSlot(c, "gui.slots.filter", 47, usedSlots);
        this.slotPreviousPage = readSlot(c, "gui.slots.previous-page", 48, usedSlots);
        this.slotRefresh = readSlot(c, "gui.slots.refresh-and-sort", 49, usedSlots);
        this.slotNextPage = readSlot(c, "gui.slots.next-page", 50, usedSlots);
        this.slotMyListings = readSlot(c, "gui.slots.my-listings", 51, usedSlots);
        this.slotExpired = readSlot(c, "gui.slots.expired-items", 52, usedSlots);
        this.slotCollectionBox = readSlot(c, "gui.slots.collection-box", 53, usedSlots);

        // Broadcasts & Discord (defaults mirror the bundled config.yml)
        this.broadcastBinSell = c.getBoolean("broadcasts.on-bin-listed", true);
        this.broadcastBidSell = c.getBoolean("broadcasts.on-bid-listed", true);
        this.broadcastItemSold = c.getBoolean("broadcasts.on-item-sold", false);
        this.broadcastAuctionWon = c.getBoolean("broadcasts.on-auction-won", true);
        this.discordWebhookUrl = c.getString("discord.webhook-url", "");

        // Sounds
        this.soundOpenGui = c.getString("sounds.open-gui", "BLOCK_CHEST_OPEN");
        this.soundPurchase = c.getString("sounds.purchase-success", "ENTITY_PLAYER_LEVELUP");
        this.soundBid = c.getString("sounds.bid-placed", "ENTITY_EXPERIENCE_ORB_PICKUP");
        this.soundOutbid = c.getString("sounds.outbid-alert", "ENTITY_VILLAGER_NO");
        this.soundListed = c.getString("sounds.listing-created", "ENTITY_EXPERIENCE_ORB_PICKUP");
        this.soundSold = c.getString("sounds.item-sold", "ENTITY_PLAYER_LEVELUP");
        this.soundCancel = c.getString("sounds.listing-cancelled", "ENTITY_ITEM_PICKUP");
        this.soundError = c.getString("sounds.action-error", "ENTITY_VILLAGER_NO");
        this.soundPageTurn = c.getString("sounds.page-turn", "ITEM_BOOK_PAGE_TURN");
    }

    public int getDiamondsPerBlock() { return diamondsPerBlock; }
    public String getCurrencyName() { return currencyName; }
    public double getSalesTaxPercent() { return salesTaxPercent; }
    public int getListingFeeFixed() { return listingFeeFixed; }
    public double getListingFeePercent() { return listingFeePercent; }
    public int getMinBinPrice() { return minBinPrice; }
    public int getMaxBinPrice() { return maxBinPrice; }
    public int getMinBidPrice() { return minBidPrice; }
    public int getMaxBidPrice() { return maxBidPrice; }
    public double getBidIncreasePercent() { return bidIncreasePercent; }
    public int getLastBidExtraTimeSeconds() { return lastBidExtraTimeSeconds; }
    public boolean isAutoClaimDiamonds() { return autoClaimDiamonds; }

    public long getBinDurationHours() { return binDurationHours; }
    public long getBidDurationHours() { return bidDurationHours; }
    public int getDefaultMaxListings() { return defaultMaxListings; }
    public int getExpirationCheckIntervalSeconds() { return expirationCheckIntervalSeconds; }
    public int getAutoSaveIntervalMinutes() { return autoSaveIntervalMinutes; }

    public boolean isMarketStatsEnabled() { return marketStatsEnabled; }
    public boolean isTransactionHistoryEnabled() { return transactionHistoryEnabled; }
    public boolean isShulkerInspectionEnabled() { return shulkerInspectionEnabled; }
    public boolean isBundleInspectionEnabled() { return bundleInspectionEnabled; }
    public boolean isAdvancedFiltersEnabled() { return advancedFiltersEnabled; }

    public boolean isHookVault() { return hookVault; }
    public boolean isHookPlaceholderApi() { return hookPlaceholderApi; }
    public boolean isHookLuckPerms() { return hookLuckPerms; }
    public boolean isHookEssentials() { return hookEssentials; }

    public Set<String> getBlacklistedMaterials() { return blacklistedMaterials; }
    public List<String> getBlacklistedLoreKeywords() { return blacklistedLoreKeywords; }
    public List<String> getBlacklistedNameKeywords() { return blacklistedNameKeywords; }
    public boolean isAllowDamagedItems() { return allowDamagedItems; }
    public int getMinDurabilityPercent() { return minDurabilityPercent; }

    public String getTitleMain() { return TextUtil.color(titleMain); }
    public String getTitleConfirmBuy() { return TextUtil.color(titleConfirmBuy); }
    public String getTitleConfirmBid() { return TextUtil.color(titleConfirmBid); }
    public String getTitleMyListings() { return TextUtil.color(titleMyListings); }
    public String getTitleMyBids() { return TextUtil.color(titleMyBids); }
    public String getTitleExpired() { return TextUtil.color(titleExpired); }
    public String getTitleAdmin() { return TextUtil.color(titleAdmin); }
    public String getTitleShulkerPreview() { return TextUtil.color(titleShulkerPreview); }
    public String getTitleBundlePreview() { return TextUtil.color(titleBundlePreview); }
    public String getTitleMarketStats() { return TextUtil.color(titleMarketStats); }
    public String getTitleTransactionHistory() { return TextUtil.color(titleTransactionHistory); }
    public String getTitleAutoSell() { return TextUtil.color(titleAutoSell); }

    public boolean isAutoSellEnabled() { return autoSellEnabled; }
    public int getAutoSellXpPerDiamond() { return autoSellXpPerDiamond; }
    public double getAutoSellBlockDefaultXp() { return autoSellBlockDefaultXp; }
    public double getAutoSellItemDefaultXp() { return autoSellItemDefaultXp; }
    public double getAutoSellEnchantedMultiplier() { return autoSellEnchantedMultiplier; }
    public double getAutoSellMinDurabilityMultiplier() { return autoSellMinDurabilityMultiplier; }
    public boolean isAutoSellSkipCustomItems() { return autoSellSkipCustomItems; }

    /** Reads a bottom-row slot, rejecting values that would overlap the 45 item slots. */
    private int readSlot(FileConfiguration c, String path, int fallback, java.util.Set<Integer> used) {
        int value = c.getInt(path, fallback);
        if (value < 45 || value > 53 || !used.add(value)) {
            plugin.getLogger().warning("Invalid or duplicate GUI slot '" + path + "' (" + value
                    + "); using " + fallback + ".");
            value = fallback;
            if (!used.add(value)) {
                value = firstFreeSlot(used);
                used.add(value);
            }
        }
        return value;
    }

    private static int firstFreeSlot(java.util.Set<Integer> used) {
        for (int slot = 45; slot <= 53; slot++) {
            if (!used.contains(slot)) return slot;
        }
        return 53;
    }

    public int getSlotProfile() { return slotProfile; }
    public int getSlotSearch() { return slotSearch; }
    public int getSlotFilter() { return slotFilter; }
    public int getSlotPreviousPage() { return slotPreviousPage; }
    public int getSlotRefresh() { return slotRefresh; }
    public int getSlotNextPage() { return slotNextPage; }
    public int getSlotMyListings() { return slotMyListings; }
    public int getSlotExpired() { return slotExpired; }
    public int getSlotCollectionBox() { return slotCollectionBox; }

    public boolean isBroadcastBinSell() { return broadcastBinSell; }
    public boolean isBroadcastBidSell() { return broadcastBidSell; }
    public boolean isBroadcastItemSold() { return broadcastItemSold; }
    public boolean isBroadcastAuctionWon() { return broadcastAuctionWon; }
    public String getDiscordWebhookUrl() { return discordWebhookUrl; }

    public String getSoundOpenGui() { return soundOpenGui; }
    public String getSoundPurchase() { return soundPurchase; }
    public String getSoundBid() { return soundBid; }
    public String getSoundOutbid() { return soundOutbid; }
    public String getSoundListed() { return soundListed; }
    public String getSoundSold() { return soundSold; }
    public String getSoundCancel() { return soundCancel; }
    public String getSoundError() { return soundError; }
    public String getSoundPageTurn() { return soundPageTurn; }

    public String getPaymentMode() { return paymentMode; }
    public boolean isCrossServerSyncEnabled() { return crossServerSyncEnabled; }
    public int getCrossServerSyncIntervalSeconds() { return crossServerSyncIntervalSeconds; }
    public boolean isAsyncIo() { return asyncIo; }
}
