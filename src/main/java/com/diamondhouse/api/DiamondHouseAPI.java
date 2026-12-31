package com.diamondhouse.api;

import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.OfflinePlayer;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Public facade for other plugins.
 *
 * Obtain it without a compile-time dependency on DiamondHouse:
 * <pre>{@code
 * DiamondHouseAPI api = Bukkit.getServicesManager().load(Class.forName("com.diamondhouse.api.DiamondHouseAPI"));
 * }</pre>
 * or, with a normal dependency on the plugin jar:
 * <pre>{@code
 * DiamondHouseAPI api = Bukkit.getServicesManager().load(DiamondHouseAPI.class);
 * // or DiamondHouse.getAPI();
 * }</pre>
 *
 * All market actions go through the same code paths as the in-game commands and
 * GUI, and fire the {@link com.diamondhouse.api.event} events, so protection or
 * logging plugins observe everything uniformly.
 */
public interface DiamondHouseAPI {

    // =====================================================================
    // Market reads
    // =====================================================================

    /** A single active listing, if it still exists and has not expired. */
    Optional<AuctionItem> getListing(UUID listingId);

    /** Live view of every active listing. Do not mutate the returned items. */
    Collection<AuctionItem> getListings();

    /** Filtered + sorted snapshot of the market (same engine the GUI uses). */
    List<AuctionItem> getFilteredListings(String search, AuctionManager.Category category,
                                          AuctionManager.SortMode sort, AuctionManager.BinFilter binFilter);

    /** Same as above with the rarity and special (enchant / custom model) filters. */
    List<AuctionItem> getFilteredListings(String search, AuctionManager.Category category,
                                          AuctionManager.SortMode sort, AuctionManager.BinFilter binFilter,
                                          AuctionManager.RarityFilter rarityFilter, AuctionManager.SpecialFilter specialFilter);

    /** Number of listings currently on the market. */
    int getActiveListingCount();

    /** How many of those listings belong to the given player. */
    int getPlayerActiveListingCount(UUID playerUuid);

    /** Effective listing cap for a player (permissions included). */
    int getMaxListings(Player player);

    // =====================================================================
    // Accounts (collection box / virtual bank)
    // =====================================================================

    /**
     * The player's account object. All mutators keep the persistence layer
     * consistent; prefer {@link #give} / {@link #take} for plain balance changes
     * because they are audit-logged.
     */
    AccountData getAccount(UUID playerUuid);

    /** Collection-box balance in the given currency. */
    int getBalance(UUID playerUuid, CurrencyType currency);

    /** Audit-logged credit into the player's collection account. */
    void give(UUID playerUuid, String playerName, int amount, CurrencyType currency);

    /** Audit-logged debit; positive amounts only. Returns false when refused. */
    boolean take(UUID playerUuid, String playerName, int amount, CurrencyType currency);

    /** Audit-logged absolute balance set (0 clears the balance). */
    boolean set(UUID playerUuid, String playerName, int amount, CurrencyType currency);

    // =====================================================================
    // Market actions (fire API events; identical semantics to /dh commands)
    // =====================================================================

    /**
     * Creates a listing. The item is NOT removed from the caller's inventory —
     * whoever calls the API owns inventory handling. Listing fees are a command
     * layer concern and are not charged here.
     *
     * @return true when the listing went live; false when validation failed or a
     *         {@link com.diamondhouse.api.event.DiamondHouseListEvent} cancelled it
     */
    boolean createListing(Player seller, ItemStack item, int price, boolean bidding, CurrencyType currency);

    /** Purchases a Buy-It-Now listing. */
    AuctionManager.PurchaseResult purchase(Player buyer, UUID listingId);

    /** Places a bid on a timed auction. */
    AuctionManager.BidResult placeBid(Player bidder, UUID listingId, int amount);

    /** Cancels a listing (seller or admin); the item returns to the seller's claim box. */
    boolean cancelListing(Player actor, UUID listingId);

    /**
     * Admin removal of a listing.
     * @param returnItem true = force-expire (item back to seller), false = delete (destroyed)
     */
    boolean cancelListingAsAdmin(Player admin, UUID listingId, boolean returnItem);

    // =====================================================================
    // Banking
    // =====================================================================

    /** Sends currency to another player (online inventory, else collection box). */
    boolean pay(Player sender, OfflinePlayer receiver, int amount, CurrencyType currency);

    /** Inventory -> collection box. */
    boolean deposit(Player player, int amount, CurrencyType currency);

    /** Collection box -> inventory (overflow stays in the box). */
    boolean withdraw(Player player, int amount, CurrencyType currency);

    // =====================================================================
    // Moderation and analytics
    // =====================================================================

    boolean isBanned(UUID playerUuid);

    void ban(UUID playerUuid, String reason);

    boolean pardon(UUID playerUuid);

    /** Live market analytics: total_volume, total_sales, total_tax, average_price. */
    Map<String, Object> getMarketAnalytics();

    /** Recent audit rows; pass null for the whole market. */
    List<TransactionRecord> getRecentTransactions(UUID playerUuidOrNull, int limit);

    // =====================================================================
    // Meta
    // =====================================================================

    /** Effective plugin configuration (read-only use recommended). */
    PluginConfig getPluginConfig();

    /** Plugin version string from plugin.yml. */
    String getVersion();
}
