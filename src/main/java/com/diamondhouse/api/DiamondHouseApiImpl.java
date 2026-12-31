package com.diamondhouse.api;

import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Default {@link DiamondHouseAPI} implementation — a thin, side-effect-faithful
 * delegation to {@link AuctionManager} (the same core the commands and GUI use).
 */
public final class DiamondHouseApiImpl implements DiamondHouseAPI {

    private final AuctionManager manager;
    private final PluginConfig config;
    private final String version;

    public DiamondHouseApiImpl(AuctionManager manager, PluginConfig config, String version) {
        this.manager = manager;
        this.config = config;
        this.version = version != null ? version : "unknown";
    }

    // =====================================================================
    // Market reads
    // =====================================================================

    @Override
    public Optional<AuctionItem> getListing(UUID listingId) {
        AuctionItem item = listingId == null ? null : manager.getListing(listingId);
        return (item != null && !item.isExpired()) ? Optional.of(item) : Optional.empty();
    }

    @Override
    public Collection<AuctionItem> getListings() {
        return manager.getAllListings();
    }

    @Override
    public List<AuctionItem> getFilteredListings(String search, AuctionManager.Category category,
                                                 AuctionManager.SortMode sort, AuctionManager.BinFilter binFilter) {
        return manager.getFilteredListings(search, category, sort, binFilter);
    }

    @Override
    public List<AuctionItem> getFilteredListings(String search, AuctionManager.Category category,
                                                 AuctionManager.SortMode sort, AuctionManager.BinFilter binFilter,
                                                 AuctionManager.RarityFilter rarityFilter, AuctionManager.SpecialFilter specialFilter) {
        return manager.getFilteredListings(search, category, sort, binFilter, rarityFilter, specialFilter);
    }

    @Override
    public int getActiveListingCount() {
        return manager.getAllListings().size();
    }

    @Override
    public int getPlayerActiveListingCount(UUID playerUuid) {
        return manager.getPlayerActiveListingCount(playerUuid);
    }

    @Override
    public int getMaxListings(Player player) {
        return manager.getMaxListings(player);
    }

    // =====================================================================
    // Accounts
    // =====================================================================

    @Override
    public AccountData getAccount(UUID playerUuid) {
        return manager.getAccount(playerUuid);
    }

    @Override
    public int getBalance(UUID playerUuid, CurrencyType currency) {
        if (playerUuid == null || currency == null) return 0;
        return manager.getAccount(playerUuid).getCurrencyBalance(currency);
    }

    @Override
    public void give(UUID playerUuid, String playerName, int amount, CurrencyType currency) {
        if (playerUuid == null || currency == null || amount <= 0) return;
        manager.adminGive(playerUuid, playerName != null ? playerName : "API", amount, currency);
    }

    @Override
    public boolean take(UUID playerUuid, String playerName, int amount, CurrencyType currency) {
        if (playerUuid == null || currency == null || amount <= 0) return false;
        return manager.adminTake(playerUuid, playerName != null ? playerName : "API", amount, currency);
    }

    @Override
    public boolean set(UUID playerUuid, String playerName, int amount, CurrencyType currency) {
        if (playerUuid == null || currency == null || amount < 0) return false;
        return manager.adminSet(playerUuid, playerName != null ? playerName : "API", amount, currency);
    }

    // =====================================================================
    // Market actions
    // =====================================================================

    @Override
    public boolean createListing(Player seller, ItemStack item, int price, boolean bidding, CurrencyType currency) {
        return manager.createListing(seller, item, price, bidding, currency != null ? currency : CurrencyType.DIAMOND);
    }

    @Override
    public AuctionManager.PurchaseResult purchase(Player buyer, UUID listingId) {
        return manager.purchaseListing(buyer, listingId);
    }

    @Override
    public AuctionManager.BidResult placeBid(Player bidder, UUID listingId, int amount) {
        return manager.placeBid(bidder, listingId, amount);
    }

    @Override
    public boolean cancelListing(Player actor, UUID listingId) {
        return manager.cancelListing(actor, listingId);
    }

    @Override
    public boolean cancelListingAsAdmin(Player admin, UUID listingId, boolean returnItem) {
        return manager.cancelListing(admin, listingId, returnItem,
                returnItem ? "ADMIN_EXPIRE" : "ADMIN_DELETE");
    }

    // =====================================================================
    // Banking
    // =====================================================================

    @Override
    public boolean pay(Player sender, OfflinePlayer receiver, int amount, CurrencyType currency) {
        return manager.transferCurrency(sender, receiver, amount, currency != null ? currency : CurrencyType.DIAMOND);
    }

    @Override
    public boolean deposit(Player player, int amount, CurrencyType currency) {
        return manager.depositToAccount(player, amount, currency != null ? currency : CurrencyType.DIAMOND);
    }

    @Override
    public boolean withdraw(Player player, int amount, CurrencyType currency) {
        return manager.withdrawFromAccount(player, amount, currency != null ? currency : CurrencyType.DIAMOND);
    }

    // =====================================================================
    // Moderation and analytics
    // =====================================================================

    @Override
    public boolean isBanned(UUID playerUuid) {
        return playerUuid != null && manager.isPlayerBanned(playerUuid);
    }

    @Override
    public void ban(UUID playerUuid, String reason) {
        if (playerUuid == null) return;
        manager.banPlayer(playerUuid, reason != null ? reason : "No reason specified");
    }

    @Override
    public boolean pardon(UUID playerUuid) {
        return playerUuid != null && manager.pardonPlayer(playerUuid);
    }

    @Override
    public Map<String, Object> getMarketAnalytics() {
        return manager.getDatabaseManager().getMarketAnalytics();
    }

    @Override
    public List<TransactionRecord> getRecentTransactions(UUID playerUuidOrNull, int limit) {
        return manager.getDatabaseManager().getTransactions(playerUuidOrNull, Math.max(1, limit));
    }

    // =====================================================================
    // Meta
    // =====================================================================

    @Override
    public PluginConfig getPluginConfig() {
        return config;
    }

    @Override
    public String getVersion() {
        return version;
    }
}
