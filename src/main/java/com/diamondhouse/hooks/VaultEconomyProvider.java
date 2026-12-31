package com.diamondhouse.hooks;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.CurrencyType;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.Collections;
import java.util.List;

/**
 * Vault Economy Provider implementation powered by DiamondHouse.
 * Exposes physical diamonds and virtual bank accounts to Vault-enabled plugins.
 */
public class VaultEconomyProvider implements Economy {

    private final DiamondHouse plugin;

    public VaultEconomyProvider(DiamondHouse plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean isEnabled() {
        return plugin != null && plugin.isEnabled();
    }

    @Override
    public String getName() {
        return "DiamondHouse";
    }

    @Override
    public boolean hasBankSupport() {
        return false;
    }

    @Override
    public int fractionalDigits() {
        return 0;
    }

    @Override
    public String format(double amount) {
        return String.format("%,d Diamonds", (long) amount);
    }

    @Override
    public String currencyNamePlural() {
        return "Diamonds";
    }

    @Override
    public String currencyNameSingular() {
        return "Diamond";
    }

    @Override
    public boolean hasAccount(String playerName) {
        return true;
    }

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        return true;
    }

    @Override
    public boolean hasAccount(String playerName, String worldName) {
        return hasAccount(playerName);
    }

    @Override
    public boolean hasAccount(OfflinePlayer player, String worldName) {
        return hasAccount(player);
    }

    @Override
    public double getBalance(String playerName) {
        Player p = Bukkit.getPlayerExact(playerName);
        if (p != null) return getBalance(p);
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(playerName);
        return op != null ? getBalance(op) : 0.0;
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        if (player == null) return 0.0;
        int total = 0;
        if (player.isOnline() && player.getPlayer() != null) {
            total += DiamondEconomy.getBalance(player.getPlayer(), plugin.getPluginConfig().getDiamondsPerBlock());
        }
        AccountData acc = plugin.getAuctionManager().getAccountReadOnly(player.getUniqueId());
        if (acc != null) {
            total += acc.getVirtualDiamonds();
        }
        return total;
    }

    @Override
    public double getBalance(String playerName, String world) {
        return getBalance(playerName);
    }

    @Override
    public double getBalance(OfflinePlayer player, String world) {
        return getBalance(player);
    }

    @Override
    public boolean has(String playerName, double amount) {
        return getBalance(playerName) >= amount;
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        return getBalance(player) >= amount;
    }

    @Override
    public boolean has(String playerName, String worldName, double amount) {
        return has(playerName, amount);
    }

    @Override
    public boolean has(OfflinePlayer player, String worldName, double amount) {
        return has(player, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(String playerName, double amount) {
        Player p = Bukkit.getPlayerExact(playerName);
        if (p != null) return withdrawPlayer(p, amount);
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(playerName);
        if (op == null) {
            return new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Player not found");
        }
        return withdrawPlayer(op, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        if (player == null || amount < 0 || !Double.isFinite(amount)) {
            return new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Invalid arguments");
        }
        if (amount == 0) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.SUCCESS, null);
        }

        if (!isWhole(amount)) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE,
                    "Fractional amounts are not supported");
        }
        if (amount > Integer.MAX_VALUE) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE,
                    "Amount exceeds maximum supported balance");
        }
        int intAmount = (int) Math.rint(amount);
        if (!has(player, intAmount)) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE, "Insufficient diamonds");
        }

        if (player.isOnline() && player.getPlayer() != null) {
            // Respect the configured payment mode; never fall back to the bank
            // when INVENTORY_ONLY was requested.
            boolean ok = plugin.getAuctionManager().deductPlayerFunds(player.getPlayer(), intAmount, CurrencyType.DIAMOND);
            return ok
                    ? new EconomyResponse(amount, getBalance(player), EconomyResponse.ResponseType.SUCCESS, null)
                    : new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE, "Withdrawal failed");
        }

        // Offline players can only use the virtual account.
        AccountData acc = plugin.getAuctionManager().getAccount(player.getUniqueId());
        if (acc != null && acc.deductVirtualDiamonds(intAmount)) {
            return new EconomyResponse(amount, getBalance(player), EconomyResponse.ResponseType.SUCCESS, null);
        }

        return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE, "Withdrawal failed");
    }

    @Override
    public EconomyResponse withdrawPlayer(String playerName, String worldName, double amount) {
        return withdrawPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, String worldName, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override
    public EconomyResponse depositPlayer(String playerName, double amount) {
        Player p = Bukkit.getPlayerExact(playerName);
        if (p != null) return depositPlayer(p, amount);
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(playerName);
        if (op == null) {
            return new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Player not found");
        }
        return depositPlayer(op, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        if (player == null || amount < 0 || !Double.isFinite(amount)) {
            return new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Invalid arguments");
        }
        if (amount == 0) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.SUCCESS, null);
        }

        if (!isWhole(amount)) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE,
                    "Fractional amounts are not supported");
        }
        if (amount > Integer.MAX_VALUE) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE,
                    "Amount exceeds maximum supported balance");
        }
        int intAmount = (int) Math.rint(amount);
        AccountData acc = plugin.getAuctionManager().getAccount(player.getUniqueId());
        if (acc != null) {
            acc.addDiamonds(intAmount);
            return new EconomyResponse(amount, getBalance(player), EconomyResponse.ResponseType.SUCCESS, null);
        }

        return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE, "Account not found");
    }

    private static boolean isWhole(double amount) {
        return Math.abs(amount - Math.rint(amount)) < 1e-6;
    }

    @Override
    public EconomyResponse depositPlayer(String playerName, String worldName, double amount) {
        return depositPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, String worldName, double amount) {
        return depositPlayer(player, amount);
    }

    @Override
    public boolean createPlayerAccount(String playerName) { return true; }
    @Override
    public boolean createPlayerAccount(OfflinePlayer player) { return true; }
    @Override
    public boolean createPlayerAccount(String playerName, String worldName) { return true; }
    @Override
    public boolean createPlayerAccount(OfflinePlayer player, String worldName) { return true; }

    @Override
    public EconomyResponse createBank(String name, String player) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse createBank(String name, OfflinePlayer player) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse deleteBank(String name) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse bankBalance(String name) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse bankHas(String name, double amount) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse bankWithdraw(String name, double amount) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse bankDeposit(String name, double amount) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse isBankOwner(String name, String playerName) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse isBankOwner(String name, OfflinePlayer player) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse isBankMember(String name, String playerName) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public EconomyResponse isBankMember(String name, OfflinePlayer player) {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Banks not supported");
    }

    @Override
    public List<String> getBanks() {
        return Collections.emptyList();
    }
}
