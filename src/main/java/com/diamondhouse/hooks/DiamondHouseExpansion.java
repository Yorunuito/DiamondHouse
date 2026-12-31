package com.diamondhouse.hooks;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.model.AccountData;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Real PlaceholderAPI expansion.
 *
 * <p>Older builds registered this through a dynamic {@link java.lang.reflect.Proxy}.
 * {@code PlaceholderExpansion} is an abstract class, so Proxy threw and the error
 * was swallowed — the expansion never registered and scoreboard/TAB plugins kept
 * showing stale or empty values. This class is the correctly typed replacement.</p>
 */
public final class DiamondHouseExpansion extends PlaceholderExpansion {

    private final DiamondHouse plugin;

    public DiamondHouseExpansion(DiamondHouse plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "diamondhouse";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Yorunuito";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        return resolve(player, params);
    }

    @Override
    public @Nullable String onPlaceholderRequest(org.bukkit.entity.Player player, @NotNull String params) {
        return resolve(player, params);
    }

    private String resolve(OfflinePlayer player, String params) {
        if (params == null || params.isEmpty()) return null;
        String p = params.toLowerCase();

        if (p.equals("active_listings")) {
            return String.valueOf(plugin.getAuctionManager().getAllListings().size());
        }

        if (p.equals("total_volume") || p.equals("total_sales") || p.equals("average_price")) {
            Map<String, Object> stats = plugin.getAuctionManager().getDatabaseManager().getMarketAnalytics();
            if (p.equals("total_volume")) {
                return String.format("%,d", ((Number) stats.getOrDefault("total_volume", 0L)).longValue());
            }
            if (p.equals("total_sales")) return String.valueOf(stats.getOrDefault("total_sales", 0));
            return String.format("%.1f", ((Number) stats.getOrDefault("average_price", 0.0)).doubleValue());
        }

        if (player == null || player.getUniqueId() == null) return null;
        AccountData acc = plugin.getAuctionManager().getAccountReadOnly(player.getUniqueId());

        int pocket = 0;
        Player online = player.getPlayer();
        if (online != null && online.isOnline()) {
            pocket = com.diamondhouse.economy.DiamondEconomy.getBalance(
                    online, plugin.getPluginConfig().getDiamondsPerBlock());
        }
        int bank = acc.getUnclaimedDiamonds();
        final int pocketAmount = pocket;

        return switch (p) {
            case "my_listings" ->
                    String.valueOf(plugin.getAuctionManager().getPlayerActiveListingCount(player.getUniqueId()));
            case "unclaimed_diamonds" -> String.valueOf(bank);
            case "bank_balance" -> String.valueOf(bank);
            case "pocket_diamonds" -> String.valueOf(pocketAmount);
            case "total_diamonds" -> String.valueOf(bank + pocketAmount);
            case "expired_count" -> String.valueOf(acc.getExpiredCount());
            case "autosell_xp" -> String.valueOf((int) acc.getAutoSellXp());
            case "autosell_progress" ->
                    String.valueOf((int) acc.getAutoSellProgress(plugin.getPluginConfig().getAutoSellXpPerDiamond()));
            default -> null;
        };
    }
}
