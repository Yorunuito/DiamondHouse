package com.diamondhouse.command;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.Messages;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.gui.*;
import com.diamondhouse.hooks.LuckPermsHook;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * Enterprise command executor with peer-to-peer payments, balance checks,
 * banking, multi-page help, and administrative tools.
 */
public class DiamondHouseCommand implements CommandExecutor, TabCompleter {

    private final DiamondHouse plugin;

    public DiamondHouseCommand(DiamondHouse plugin) {
        this.plugin = plugin;
    }

    /**
     * Resolves a target by exact online name first, then by cached offline profile.
     * Never invents an offline UUID for a name the server has never seen (in
     * online-mode that would address a phantom player, not the real one).
     */
    private static OfflinePlayer resolveTarget(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        return Bukkit.getOfflinePlayerIfCached(name);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
                plugin.reload();
                Messages.send(sender, "console.reload");
                return true;
            }
            if (args.length >= 3 && args[0].equalsIgnoreCase("give")) {
                OfflinePlayer target = resolveTarget(args[1]);
                if (target == null || target.getName() == null) {
                    Messages.send(sender, "admin.admin-player-not-found");
                    return true;
                }
                try {
                    int amt = Integer.parseInt(args[2]);
                    if (amt <= 0) throw new NumberFormatException();
                    CurrencyType cur = CurrencyType.DIAMOND;
                    plugin.getAuctionManager().adminGive(target.getUniqueId(), target.getName(), amt, cur);
                    Messages.send(sender, "console.given", "%amount%", amt, "%currency%", cur.getDefaultName(), "%player%", target.getName());
                } catch (Exception e) {
                    Messages.send(sender, "console.invalid-amount");
                }
                return true;
            }
            if (args.length >= 3 && args[0].equalsIgnoreCase("take")) {
                OfflinePlayer target = resolveTarget(args[1]);
                if (target == null || target.getName() == null) {
                    Messages.send(sender, "admin.admin-player-not-found");
                    return true;
                }
                try {
                    int amt = Integer.parseInt(args[2]);
                    if (amt <= 0) throw new NumberFormatException();
                    CurrencyType cur = CurrencyType.DIAMOND;
                    int available = Math.max(0, plugin.getAuctionManager()
                            .getAccount(target.getUniqueId()).getCurrencyBalance(cur));
                    boolean full = plugin.getAuctionManager().adminTake(target.getUniqueId(), target.getName(), amt, cur);
                    if (full) {
                        Messages.send(sender, "admin.admin-take-success", "%amount%", amt,
                                "%currency%", cur.getDefaultName(), "%player%", target.getName());
                    } else {
                        Messages.send(sender, "admin.admin-take-partial", "%amount%", Math.min(amt, available),
                                "%requested%", amt, "%currency%", cur.getDefaultName(), "%player%", target.getName());
                    }
                } catch (Exception e) {
                    Messages.send(sender, "console.invalid-amount");
                }
                return true;
            }
            if (args.length >= 3 && args[0].equalsIgnoreCase("set")) {
                OfflinePlayer target = resolveTarget(args[1]);
                if (target == null || target.getName() == null) {
                    Messages.send(sender, "admin.admin-player-not-found");
                    return true;
                }
                try {
                    int amt = Integer.parseInt(args[2]);
                    if (amt < 0) throw new NumberFormatException();
                    CurrencyType cur = CurrencyType.DIAMOND;
                    boolean applied = plugin.getAuctionManager()
                            .adminSet(target.getUniqueId(), target.getName(), amt, cur);
                    if (applied) {
                        Messages.send(sender, "admin.admin-set-success", "%amount%", amt,
                                "%currency%", cur.getDefaultName(), "%player%", target.getName());
                    } else {
                        Messages.send(sender, "admin.admin-set-failed");
                    }
                } catch (Exception e) {
                    Messages.send(sender, "console.invalid-amount");
                }
                return true;
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("reset")) {
                OfflinePlayer target = resolveTarget(args[1]);
                if (target == null || target.getName() == null) {
                    Messages.send(sender, "admin.admin-player-not-found");
                    return true;
                }
                CurrencyType cur = CurrencyType.DIAMOND;
                boolean applied = plugin.getAuctionManager()
                        .adminSet(target.getUniqueId(), target.getName(), 0, cur);
                if (applied) {
                    Messages.send(sender, "admin.admin-set-success", "%amount%", 0,
                            "%currency%", cur.getDefaultName(), "%player%", target.getName());
                } else {
                    Messages.send(sender, "admin.admin-set-failed");
                }
                return true;
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("ban")) {
                OfflinePlayer target = resolveTarget(args[1]);
                if (target == null) {
                    Messages.send(sender, "admin.admin-player-not-found");
                    return true;
                }
                String reason = args.length > 2
                        ? String.join(" ", Arrays.copyOfRange(args, 2, args.length))
                        : "Naqz qanoon bazar";
                plugin.getAuctionManager().banPlayer(target.getUniqueId(), reason);
                Messages.send(sender, "admin.admin-banned", "%player%", args[1], "%reason%", reason);
                return true;
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("pardon")) {
                OfflinePlayer target = resolveTarget(args[1]);
                if (target == null) {
                    Messages.send(sender, "admin.admin-player-not-found");
                    return true;
                }
                boolean unbanned = plugin.getAuctionManager().pardonPlayer(target.getUniqueId());
                Messages.send(sender, unbanned ? "admin.admin-pardoned" : "admin.admin-not-banned",
                        "%player%", args[1]);
                return true;
            }
            Messages.send(sender, "console.only-players");
            return true;
        }

        String cmdName = command.getName().toLowerCase();

        // Standalone /sell: automatic item selling GUI (different from /dh sell)
        if (cmdName.equals("sell") || cmdName.equals("autosell")) {
            if (!player.hasPermission("diamondhouse.sell")) {
                Messages.send(player, "balance.no-permission-sell");
                return true;
            }
            plugin.getGuiManager().openAutoSell(player);
            return true;
        }

        // Standalone /deposit
        if (cmdName.equals("deposit") || cmdName.equals("depo") || cmdName.equals("dep")) {
            if (args.length < 1) {
                Messages.send(player, "usage.deposit");
                return true;
            }
            handleDirectDeposit(player, args[0]);
            return true;
        }

        // Standalone /withdraw
        if (cmdName.equals("withdraw") || cmdName.equals("with")) {
            if (args.length < 1) {
                Messages.send(player, "usage.withdraw");
                return true;
            }
            handleDirectWithdraw(player, args[0]);
            return true;
        }

        // Standalone /balance or /bal or /money
        if (cmdName.equals("balance") || cmdName.equals("bal") || cmdName.equals("money")) {
            handleDirectBalance(player, args.length > 0 ? args[0] : null);
            return true;
        }

        // Standalone /pay
        if (cmdName.equals("pay") || cmdName.equals("transfer")) {
            if (args.length < 2) {
                Messages.send(player, "usage.pay");
                return true;
            }
            handleDirectPay(player, args[0], args[1]);
            return true;
        }

        // Standalone /trade
        if (cmdName.equals("trade")) {
            if (args.length == 0) {
                Messages.send(player, "trade.usage");
                return true;
            }
            String sub = args[0].toLowerCase();
            if (sub.equals("accept")) {
                plugin.getRemoteTradeManager().acceptTrade(player, args.length > 1 ? args[1] : null);
                return true;
            }
            if (sub.equals("deny") || sub.equals("decline")) {
                plugin.getRemoteTradeManager().denyTrade(player);
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null || !target.isOnline()) {
                Messages.send(player, "trade.player-not-found", "%player%", args[0]);
                return true;
            }
            plugin.getRemoteTradeManager().requestTrade(player, target);
            return true;
        }

        // Standalone /tradeshop
        if (cmdName.equals("tradeshop") || cmdName.equals("shop")) {
            if (args.length >= 2 && args[0].equalsIgnoreCase("create")) {
                try {
                    int price = Integer.parseInt(args[1]);
                    int amount = args.length > 2 ? Integer.parseInt(args[2]) : 1;
                    plugin.getTradeShopManager().createShopByCommand(player, price, amount);
                } catch (NumberFormatException e) {
                    TextUtil.send(player, "&cGheymat/meghdar eshtebah! Estefade: &e/tradeshop create <price> [amount]");
                }
                return true;
            }
            if (args.length >= 1 && (args[0].equalsIgnoreCase("remove") || args[0].equalsIgnoreCase("delete"))) {
                plugin.getTradeShopManager().removeShopByCommand(player);
                return true;
            }
            TextUtil.send(player, "&b&l=== Rahnama TradeShop ===");
            TextUtil.send(player, "&8▪ &7Sakht: &e/tradeshop create <price> [amount] &7(be sandogh negah kon)");
            TextUtil.send(player, "&8▪ &7Hazf: &e/tradeshop remove &7(be sign/sandogh negah kon)");
            TextUtil.send(player, "&8▪ &7Ya sign rooye sandogh ba &e[Trade]");
            TextUtil.send(player, "&8▪ &7Diamond ha be bank variz mishan!");
            return true;
        }

        // Standalone /ah or /auctionhouse
        if (cmdName.equals("ah") || cmdName.equals("auctionhouse")) {
            if (args.length == 0) {
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                plugin.getGuiManager().openMainGui(player, null);
                return true;
            }
        }

        if (args.length == 0) {
            if (!player.hasPermission("diamondhouse.use")) {
                Messages.send(player, "general.no-permission");
                return true;
            }
            plugin.getGuiManager().openMainGui(player, null);
            return true;
        }

        String sub = args[0].toLowerCase();

        switch (sub) {
            case "sell":
                handleCreateListing(player, args, false);
                break;
            case "bid":
                handleCreateListing(player, args, true);
                break;
            case "pay":
            case "transfer":
            case "send":
                handlePay(player, args);
                break;
            case "bal":
            case "balance":
            case "money":
                handleBalance(player, args);
                break;
            case "deposit":
            case "dep":
                handleDeposit(player, args);
                break;
            case "withdraw":
            case "with":
            case "cashout":
            case "cash":
                handleWithdraw(player, args);
                break;
            case "search":
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                handleSearch(player, args);
                break;
            case "claim":
            case "collection":
            case "collections":
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                plugin.getGuiManager().claimDiamonds(player);
                break;
            case "expired":
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                player.openInventory(new ExpiredItemsGui(plugin, player).getInventory());
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
                break;
            case "listings":
            case "mylistings":
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                player.openInventory(new MyListingsGui(plugin, player).getInventory());
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
                break;
            case "bids":
            case "mybids":
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                player.openInventory(new MyBidsGui(plugin, player).getInventory());
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
                break;
            case "stats":
            case "analytics":
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                if (!plugin.getPluginConfig().isMarketStatsEnabled()) {
                    Messages.send(player, "general.feature-disabled");
                    return true;
                }
                player.openInventory(new MarketStatsGui(plugin, player).getInventory());
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
                break;
            case "history":
            case "logs":
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                if (!plugin.getPluginConfig().isTransactionHistoryEnabled()) {
                    Messages.send(player, "general.feature-disabled");
                    return true;
                }
                UUID targetUuid = null;
                if (args.length > 1) {
                    if (!player.hasPermission("diamondhouse.admin")) {
                        Messages.send(player, "balance.history-self-only");
                        targetUuid = player.getUniqueId();
                    } else {
                        OfflinePlayer t = resolveTarget(args[1]);
                        if (t == null || t.getName() == null) {
                            Messages.send(player, "admin.admin-player-not-found");
                            return true;
                        }
                        targetUuid = t.getUniqueId();
                    }
                } else if (!player.hasPermission("diamondhouse.admin")) {
                    targetUuid = player.getUniqueId();
                }
                player.openInventory(new TransactionHistoryGui(plugin, player, targetUuid).getInventory());
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
                break;
            case "admin":
                if (!player.hasPermission("diamondhouse.admin")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                if (args.length == 1) {
                    openAdminGui(player);
                } else {
                    handleAdminSubcommand(player, Arrays.copyOfRange(args, 1, args.length));
                }
                break;
            case "announce":
                if (!player.hasPermission("diamondhouse.use")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                boolean muted = plugin.getAuctionManager().toggleBroadcastMute(player.getUniqueId());
                Messages.send(player, muted ? "broadcasts.announcements-disabled" : "broadcasts.announcements-enabled");
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
                break;
            case "give":
                handleAdminGive(player, args);
                break;
            case "take":
                handleAdminTake(player, args);
                break;
            case "set":
                handleAdminSet(player, args);
                break;
            case "reset":
                handleAdminReset(player, args);
                break;
            case "ban":
                handleBan(player, args);
                break;
            case "pardon":
                handlePardon(player, args);
                break;
            case "blacklist":
                handleBlacklist(player, args);
                break;
            case "reload":
                if (!player.hasPermission("diamondhouse.admin")) {
                    Messages.send(player, "general.no-permission");
                    return true;
                }
                plugin.reload();
                Messages.send(player, "admin.reload-success");
                TextUtil.playSound(player, "BLOCK_NOTE_BLOCK_PLING");
                break;
            case "help":
                handleHelp(player, args);
                break;
            default:
                handleHelp(player, new String[]{"help", "1"});
                break;
        }

        return true;
    }

    private void handlePay(Player player, String[] args) {
        if (!player.hasPermission("diamondhouse.use")) {
            Messages.send(player, "general.no-permission");
            return;
        }

        if (args.length < 3) {
            Messages.send(player, "usage.pay");
            return;
        }

        OfflinePlayer target = resolveTarget(args[1]);
        if (target == null || target.getName() == null) {
            Messages.send(player, "admin.admin-player-not-found");
            return;
        }

        int amount;
        try {
            amount = Integer.parseInt(args[2]);
            if (amount <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            Messages.send(player, "balance.invalid-payment");
            return;
        }

        plugin.getAuctionManager().transferCurrency(player, target, amount, CurrencyType.DIAMOND);
    }

    private void handleBalance(Player player, String[] args) {
        OfflinePlayer target = player;
        if (args.length > 1 && player.hasPermission("diamondhouse.admin")) {
            OfflinePlayer t = resolveTarget(args[1]);
            if (t != null && t.getName() != null) target = t;
        }

        AccountData acc = plugin.getAuctionManager().getAccountReadOnly(target.getUniqueId());
        int pocketDiamonds = target.isOnline() && target.getPlayer() != null ?
                DiamondEconomy.getBalance(target.getPlayer(), plugin.getPluginConfig().getDiamondsPerBlock()) : 0;

        Messages.send(player, "balance.header", "%player%", target.getName());
        Messages.send(player, "balance.diamonds-pocket", "%amount%", TextUtil.formatDiamonds(pocketDiamonds));
        Messages.send(player, "balance.diamonds-collection", "%amount%", TextUtil.formatDiamonds(acc.getUnclaimedDiamonds()));
        Messages.send(player, "balance.expired-items", "%count%", acc.getExpiredCount());
        Messages.send(player, "balance.footer");
        TextUtil.playSound(player, "UI_BUTTON_CLICK");
    }

    private void handleDirectDeposit(Player player, String amountArg) {
        if (!player.hasPermission("diamondhouse.use")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        int amt;
        if (amountArg.equalsIgnoreCase("all")) {
            amt = DiamondEconomy.getBalance(player, plugin.getPluginConfig().getDiamondsPerBlock());
            if (amt <= 0) {
                Messages.send(player, "general.insufficient-funds", "%currency%", CurrencyType.DIAMOND.getDefaultName());
                return;
            }
        } else {
            try {
                amt = Integer.parseInt(amountArg);
                if (amt <= 0) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                Messages.send(player, "general.invalid-amount");
                return;
            }
        }
        plugin.getAuctionManager().depositToAccount(player, amt, CurrencyType.DIAMOND);
    }

    private void handleDirectWithdraw(Player player, String amountArg) {
        if (!player.hasPermission("diamondhouse.use")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        int amt;
        AccountData acc = plugin.getAuctionManager().getAccount(player.getUniqueId());
        int avail = acc.getUnclaimedDiamonds();

        if (amountArg.equalsIgnoreCase("all")) {
            amt = avail;
            if (amt <= 0) {
                Messages.send(player, "banking.withdraw-insufficient", "%available%", 0, "%currency%", CurrencyType.DIAMOND.getDefaultName());
                return;
            }
        } else {
            try {
                amt = Integer.parseInt(amountArg);
                if (amt <= 0) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                Messages.send(player, "general.invalid-amount");
                return;
            }
        }
        plugin.getAuctionManager().withdrawFromAccount(player, amt, CurrencyType.DIAMOND);
    }

    private void handleDirectBalance(Player player, String targetName) {
        if (!player.hasPermission("diamondhouse.use")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        handleBalance(player, targetName != null ? new String[]{"bal", targetName} : new String[]{"bal"});
    }

    private void handleDirectPay(Player player, String targetName, String amountArg) {
        if (!player.hasPermission("diamondhouse.use")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        OfflinePlayer target = resolveTarget(targetName);
        if (target == null || target.getName() == null) {
            Messages.send(player, "admin.admin-player-not-found");
            return;
        }
        int amount;
        try {
            amount = Integer.parseInt(amountArg);
            if (amount <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            Messages.send(player, "balance.invalid-payment");
            return;
        }
        plugin.getAuctionManager().transferCurrency(player, target, amount, CurrencyType.DIAMOND);
    }

    private void handleDeposit(Player player, String[] args) {
        if (args.length < 2) {
            Messages.send(player, "usage.deposit");
            return;
        }
        handleDirectDeposit(player, args[1]);
    }

    private void handleWithdraw(Player player, String[] args) {
        if (args.length < 2) {
            Messages.send(player, "usage.withdraw");
            return;
        }
        handleDirectWithdraw(player, args[1]);
    }

    private void handleAdminGive(Player player, String[] args) {
        if (!player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        if (args.length < 3) {
            Messages.send(player, "usage.give");
            return;
        }
        OfflinePlayer target = resolveTarget(args[1]);
        if (target == null || target.getName() == null) {
            Messages.send(player, "admin.admin-player-not-found");
            return;
        }
        try {
            int amt = Integer.parseInt(args[2]);
            if (amt <= 0) throw new NumberFormatException();
            CurrencyType cur = CurrencyType.DIAMOND;
            plugin.getAuctionManager().adminGive(target.getUniqueId(), target.getName(), amt, cur);
            Messages.send(player, "admin.admin-give-success", "%amount%", amt, "%currency%", cur.getDefaultName(), "%player%", target.getName());
            TextUtil.playSound(player, "ENTITY_PLAYER_LEVELUP");
        } catch (NumberFormatException e) {
            Messages.send(player, "general.invalid-amount");
        }
    }

    private void handleAdminTake(Player player, String[] args) {
        if (!player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        if (args.length < 3) {
            Messages.send(player, "usage.take");
            return;
        }
        OfflinePlayer target = resolveTarget(args[1]);
        if (target == null || target.getName() == null) {
            Messages.send(player, "admin.admin-player-not-found");
            return;
        }
        try {
            int amt = Integer.parseInt(args[2]);
            // Reject negatives: /dh take <negative> must never act as a give
            if (amt <= 0) throw new NumberFormatException();
            CurrencyType cur = CurrencyType.DIAMOND;
            int available = Math.max(0, plugin.getAuctionManager()
                    .getAccount(target.getUniqueId()).getCurrencyBalance(cur));
            boolean full = plugin.getAuctionManager().adminTake(target.getUniqueId(), target.getName(), amt, cur);
            if (full) {
                Messages.send(player, "admin.admin-take-success", "%amount%", amt,
                        "%currency%", cur.getDefaultName(), "%player%", target.getName());
            } else {
                Messages.send(player, "admin.admin-take-partial", "%amount%", Math.min(amt, available),
                        "%requested%", amt, "%currency%", cur.getDefaultName(), "%player%", target.getName());
            }
            TextUtil.playSound(player, "BLOCK_ANVIL_USE");
        } catch (NumberFormatException e) {
            Messages.send(player, "general.invalid-amount");
        }
    }

    /** Structured admin namespace: /dh admin <subcommand> ... */
    private void handleAdminSubcommand(Player player, String[] args) {
        if (args.length == 0) {
            openAdminGui(player);
            return;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        String[] rest = Arrays.copyOfRange(args, 1, args.length);

        switch (sub) {
            case "gui":
            case "menu":
            case "list":
                openAdminGui(player);
                return;
            case "give":
                handleAdminGive(player, prepend("give", rest));
                return;
            case "take":
                handleAdminTake(player, prepend("take", rest));
                return;
            case "set":
                handleAdminSet(player, prepend("set", rest));
                return;
            case "reset":
                handleAdminReset(player, prepend("reset", rest));
                return;
            case "balance":
            case "bal":
                if (rest.length == 0) {
                    Messages.send(player, "usage.balance");
                    return;
                }
                handleBalance(player, prepend("bal", rest));
                return;
            case "history":
            case "logs":
                handleAdminHistory(player, rest);
                return;
            case "ban":
                handleBan(player, prepend("ban", rest));
                return;
            case "pardon":
                handlePardon(player, prepend("pardon", rest));
                return;
            case "blacklist":
                handleBlacklist(player, prepend("blacklist", rest));
                return;
            case "reload":
                plugin.reload();
                Messages.send(player, "admin.reload-success");
                TextUtil.playSound(player, "BLOCK_NOTE_BLOCK_PLING");
                return;
            case "help":
                sendHelpPage(player, "page3");
                return;
            default:
                Messages.send(player, "usage.admin");
                sendHelpPage(player, "page3");
        }
    }

    private void openAdminGui(Player player) {
        player.openInventory(new AdminAuctionGui(plugin, player).getInventory());
        TextUtil.playSound(player, "UI_BUTTON_CLICK");
    }

    private void handleAdminSet(Player player, String[] args) {
        if (!player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        if (args.length < 3) {
            Messages.send(player, "usage.set");
            return;
        }
        OfflinePlayer target = resolveTarget(args[1]);
        if (target == null || target.getName() == null) {
            Messages.send(player, "admin.admin-player-not-found");
            return;
        }

        int amount;
        try {
            amount = Integer.parseInt(args[2]);
            if (amount < 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            Messages.send(player, "general.invalid-amount");
            return;
        }

        CurrencyType currency = CurrencyType.DIAMOND;

        boolean applied = plugin.getAuctionManager()
                .adminSet(target.getUniqueId(), target.getName(), amount, currency);
        if (applied) {
            Messages.send(player, "admin.admin-set-success", "%amount%", amount,
                    "%currency%", currency.getDefaultName(), "%player%", target.getName());
            TextUtil.playSound(player, "ENTITY_PLAYER_LEVELUP");
        } else {
            Messages.send(player, "admin.admin-set-failed");
            TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
        }
    }

    private void handleAdminReset(Player player, String[] args) {
        if (args.length < 2) {
            Messages.send(player, "usage.reset");
            return;
        }
        handleAdminSet(player, new String[]{"set", args[1], "0"});
    }

    private void handleAdminHistory(Player player, String[] args) {
        if (!plugin.getPluginConfig().isTransactionHistoryEnabled()) {
            Messages.send(player, "general.feature-disabled");
            return;
        }
        UUID target = null;
        if (args.length > 0) {
            OfflinePlayer t = resolveTarget(args[0]);
            if (t == null || t.getName() == null) {
                Messages.send(player, "admin.admin-player-not-found");
                return;
            }
            target = t.getUniqueId();
        }
        player.openInventory(new TransactionHistoryGui(plugin, player, target).getInventory());
        TextUtil.playSound(player, "UI_BUTTON_CLICK");
    }

    private static String[] prepend(String first, String[] rest) {
        String[] out = new String[rest.length + 1];
        out[0] = first;
        System.arraycopy(rest, 0, out, 1, rest.length);
        return out;
    }

    private void handleHelp(Player player, String[] args) {
        int page = 1;
        if (args.length > 1) {
            try {
                page = Integer.parseInt(args[1]);
            } catch (NumberFormatException ignored) {}
        }

        if (page >= 3) {
            if (player.hasPermission("diamondhouse.admin")) {
                sendHelpPage(player, "page3");
            } else {
                // Page 3 is admin-only: say so instead of silently showing page 1
                Messages.send(player, "general.no-permission");
            }
        } else if (page == 2) {
            sendHelpPage(player, "page2");
        } else {
            sendHelpPage(player, "page1");
        }
        TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
    }

    private void sendHelpPage(Player player, String pageKey) {
        player.sendMessage(Messages.get("help." + pageKey + "-header"));
        for (String line : Messages.getList("help." + pageKey + "-lines")) {
            player.sendMessage(line);
        }
        player.sendMessage(Messages.get("help." + pageKey + "-footer"));
        player.sendMessage(Messages.get("help.separator"));
    }

    /**
     * Lists the item currently in the player's main hand through the exact same
     * validation, permission, fee and inventory-removal path as /ah sell.
     * Used by the GUI chat-prompt flow.
     */
    public void listHandItemFromGui(Player player, int price) {
        handleCreateListing(player, new String[]{"sell", String.valueOf(price)}, false);
    }

    private void handleCreateListing(Player player, String[] args, boolean isBIDAuction) {
        if (!player.hasPermission("diamondhouse.sell")) {
            Messages.send(player, "balance.no-permission-sell");
            return;
        }

        if (args.length < 2) {
            Messages.send(player, isBIDAuction ? "usage.bid" : "usage.sell");
            return;
        }

        int price;
        try {
            price = Integer.parseInt(args[1]);
            if (price <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            Messages.send(player, "general.invalid-price");
            return;
        }

        ItemStack inHand = player.getInventory().getItemInMainHand();
        if (inHand == null || inHand.getType() == Material.AIR) {
            Messages.send(player, "general.no-item-in-hand");
            return;
        }

        // Amount: args[2] is a numeric count or "all" (the whole held stack).
        int amount = inHand.getAmount();
        if (args.length >= 3) {
            if (args[2].equalsIgnoreCase("all")) {
                amount = inHand.getAmount();
            } else if (args[2].matches("-?[0-9]+")) {
                int requested;
                try {
                    requested = Integer.parseInt(args[2]);
                } catch (NumberFormatException e) {
                    Messages.send(player, "general.invalid-amount");
                    return;
                }
                if (requested <= 0 || requested > inHand.getAmount()) {
                    Messages.send(player, "general.invalid-amount");
                    return;
                }
                amount = requested;
            } else {
                Messages.send(player, isBIDAuction ? "usage.bid" : "usage.sell");
                return;
            }
        }

        CurrencyType currency = CurrencyType.DIAMOND;

        // Pre-validate ban, market limit, and price bounds BEFORE charging any listing fee.
        if (plugin.getAuctionManager().isPlayerBanned(player.getUniqueId())) {
            Messages.send(player, "general.banned-notice",
                    "%reason%", plugin.getAuctionManager().getBanReason(player.getUniqueId()));
            return;
        }
        int maxListings = plugin.getAuctionManager().getMaxListings(player);
        if (plugin.getAuctionManager().getPlayerActiveListingCount(player.getUniqueId()) >= maxListings) {
            Messages.send(player, "general.market-limit-reached", "%limit%", maxListings);
            return;
        }
        int minPrice = isBIDAuction ? plugin.getPluginConfig().getMinBidPrice() : plugin.getPluginConfig().getMinBinPrice();
        int maxPrice = isBIDAuction ? plugin.getPluginConfig().getMaxBidPrice() : plugin.getPluginConfig().getMaxBinPrice();
        if (price < minPrice || price > maxPrice) {
            Messages.send(player, "general.price-out-of-bounds", "%min%", minPrice, "%max%", maxPrice, "%currency%", currency.getDefaultName());
            return;
        }

        // Listing Fee (respects configured payment-mode: HYBRID / VIRTUAL_ONLY / INVENTORY_ONLY)
        int feePaid = 0;
        int[] feeSplit = new int[2];
        if (!LuckPermsHook.hasFeeBypass(player)) {
            int feeFixed = plugin.getPluginConfig().getListingFeeFixed();
            double feePct = plugin.getPluginConfig().getListingFeePercent();
            long totalFeeLong = (long) feeFixed + Math.round(price * (feePct / 100.0));
            int totalFee = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, totalFeeLong));

            if (totalFee > 0) {
                if (!plugin.getAuctionManager().deductPlayerFunds(player, totalFee, currency, feeSplit)) {
                    Messages.send(player, "listings.insufficient-listing-fee", "%fee%", TextUtil.formatDiamonds(totalFee));
                    return;
                }
                feePaid = totalFee;
                Messages.send(player, "listings.listing-fee-paid", "%fee%", TextUtil.formatDiamonds(totalFee));
            }
        }

        ItemStack toList = inHand.clone();
        toList.setAmount(amount);

        if (amount >= inHand.getAmount()) {
            player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
        } else {
            inHand.setAmount(inHand.getAmount() - amount);
            player.getInventory().setItemInMainHand(inHand);
        }

        boolean success = plugin.getAuctionManager().createListing(player, toList, price, isBIDAuction, currency);
        if (success) {
            String itemName = (toList.hasItemMeta() && toList.getItemMeta().hasDisplayName() ?
                    toList.getItemMeta().getDisplayName() : toList.getType().name());

            Messages.send(player, isBIDAuction ? "listings.auction-created" : "listings.listing-created",
                        "%item%", itemName, "%amount%", amount, "%price%", price, "%currency%", currency.getDefaultName());
            TextUtil.playSound(player, plugin.getPluginConfig().getSoundListed());

            // Broadcast to everyone (mute-aware) — BIN and bid auctions have their own toggles
            boolean broadcastEnabled = isBIDAuction
                    ? plugin.getPluginConfig().isBroadcastBidSell()
                    : plugin.getPluginConfig().isBroadcastBinSell();
            if (broadcastEnabled) {
                String broadcast = Messages.get(
                        isBIDAuction ? "broadcasts.broadcast-bid-listed" : "broadcasts.broadcast-bin-listed",
                        "%player%", player.getName(), "%item%", itemName, "%amount%", amount,
                        "%price%", price, "%currency%", currency.getDefaultName());
                plugin.getAuctionManager().broadcast(broadcast, player);
            }
        } else {
            plugin.getAuctionManager().giveOrClaim(player, toList);
            // The listing never existed: refund the fee back to the exact source(s).
            if (feePaid > 0) {
                plugin.getAuctionManager().refundPlayerFunds(player, feePaid, currency, feeSplit);
            }
        }
    }

    private void handleSearch(Player player, String[] args) {
        if (args.length < 2) {
            Messages.send(player, "usage.search");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < args.length; i++) {
            if (i > 1) sb.append(" ");
            sb.append(args[i]);
        }
        plugin.getGuiManager().openMainGui(player, sb.toString());
    }

    private void handleBan(Player player, String[] args) {
        if (!player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        if (args.length < 2) {
            Messages.send(player, "usage.ban");
            return;
        }
        OfflinePlayer target = resolveTarget(args[1]);
        if (target == null) {
            Messages.send(player, "admin.admin-player-not-found");
            return;
        }
        UUID targetUuid = target.getUniqueId();
        String reason = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : "Naqz qanoon bazar";

        plugin.getAuctionManager().banPlayer(targetUuid, reason);
        Messages.send(player, "admin.admin-banned", "%player%", args[1], "%reason%", reason);
    }

    private void handlePardon(Player player, String[] args) {
        if (!player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        if (args.length < 2) {
            Messages.send(player, "usage.pardon");
            return;
        }
        OfflinePlayer target = resolveTarget(args[1]);
        if (target == null) {
            Messages.send(player, "admin.admin-player-not-found");
            return;
        }
        UUID targetUuid = target.getUniqueId();

        boolean unbanned = plugin.getAuctionManager().pardonPlayer(targetUuid);
        if (unbanned) {
            Messages.send(player, "admin.admin-pardoned", "%player%", args[1]);
        } else {
            Messages.send(player, "admin.admin-not-banned");
        }
    }

    private void handleBlacklist(Player player, String[] args) {
        if (!player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "general.no-permission");
            return;
        }
        if (args.length < 2) {
            Messages.send(player, "usage.blacklist");
            return;
        }
        String action = args[1].toLowerCase();
        ItemStack inHand = player.getInventory().getItemInMainHand();
        if (inHand == null || inHand.getType() == Material.AIR) {
            Messages.send(player, "balance.blacklist-item-in-hand");
            return;
        }

        if (action.equals("add")) {
            plugin.getAuctionManager().addBlacklist(inHand.getType());
            Messages.send(player, "admin.admin-blacklist-added", "%material%", inHand.getType().name());
        } else if (action.equals("remove")) {
            plugin.getAuctionManager().removeBlacklist(inHand.getType());
            Messages.send(player, "admin.admin-blacklist-removed", "%material%", inHand.getType().name());
        } else {
            Messages.send(player, "usage.blacklist");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String cmd = command.getName().toLowerCase();

        // Autocomplete for standalone /deposit
        if (cmd.equals("deposit") || cmd.equals("depo") || cmd.equals("dep")) {
            if (args.length == 1) return filter(Arrays.asList("all", "1", "9", "18", "64"), args[0]);
            return Collections.emptyList();
        }

        // Autocomplete for standalone /withdraw
        if (cmd.equals("withdraw") || cmd.equals("with")) {
            if (args.length == 1) return filter(Arrays.asList("all", "1", "9", "18", "64"), args[0]);
            return Collections.emptyList();
        }

        // Autocomplete for standalone /pay
        if (cmd.equals("pay") || cmd.equals("transfer")) {
            if (args.length == 1) {
                List<String> players = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) players.add(p.getName());
                return filter(players, args[0]);
            }
            if (args.length == 2) return filter(Arrays.asList("1", "5", "10", "20", "50", "64"), args[1]);
            return Collections.emptyList();
        }

        // Autocomplete for standalone /balance, /bal
        if (cmd.equals("balance") || cmd.equals("bal") || cmd.equals("money")) {
            if (args.length == 1 && sender.hasPermission("diamondhouse.admin")) {
                List<String> players = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) players.add(p.getName());
                return filter(players, args[0]);
            }
            return Collections.emptyList();
        }

        // Autocomplete for standalone /trade
        if (cmd.equals("trade") || cmd.equals("securetrade")) {
            if (args.length == 1) {
                List<String> options = new ArrayList<>(Arrays.asList("accept", "deny"));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (!p.getName().equalsIgnoreCase(sender.getName())) options.add(p.getName());
                }
                return filter(options, args[0]);
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("accept")) {
                List<String> players = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (!p.getName().equalsIgnoreCase(sender.getName())) players.add(p.getName());
                }
                return filter(players, args[1]);
            }
            return Collections.emptyList();
        }

        // Autocomplete for standalone /tradeshop
        if (cmd.equals("tradeshop") || cmd.equals("shop")) {
            if (args.length == 1) {
                return filter(Arrays.asList("create", "remove", "help"), args[0]);
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("create")) {
                return Arrays.asList("1", "5", "10", "20", "50", "64");
            }
            if (args.length == 3 && args[0].equalsIgnoreCase("create")) {
                return Arrays.asList("1", "16", "32", "64");
            }
            return Collections.emptyList();
        }

        // /sell (auto-sell) takes no arguments.
        if (cmd.equals("sell") || cmd.equals("autosell")) {
            return Collections.emptyList();
        }

        // Structured admin namespace
        if (args.length >= 2 && args[0].equalsIgnoreCase("admin")
                && sender.hasPermission("diamondhouse.admin")) {
            if (args.length == 2) {
                return filter(Arrays.asList("gui", "give", "take", "set", "reset", "balance",
                        "history", "ban", "pardon", "blacklist", "reload", "help"), args[1]);
            }
            String sub = args[1].toLowerCase(Locale.ROOT);
            if (args.length == 3 && (sub.equals("give") || sub.equals("take") || sub.equals("set")
                    || sub.equals("reset") || sub.equals("balance") || sub.equals("history")
                    || sub.equals("ban") || sub.equals("pardon"))) {
                List<String> players = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) players.add(p.getName());
                return filter(players, args[2]);
            }
            if (args.length == 3 && sub.equals("blacklist")) {
                return filter(Arrays.asList("add", "remove"), args[2]);
            }
            if (args.length == 4 && (sub.equals("give") || sub.equals("take"))) {
                return filter(Arrays.asList("1", "5", "10", "50", "100"), args[3]);
            }
            if (args.length == 4 && sub.equals("set")) {
                return filter(Arrays.asList("0", "1", "5", "10", "50", "100"), args[3]);
            }
            if (args.length == 4 && sub.equals("reset")) {
                return Collections.emptyList();
            }
            return Collections.emptyList();
        }

        if (args.length == 1) {
            List<String> subs = new ArrayList<>(Arrays.asList("sell", "bid", "pay", "bal", "deposit", "withdraw",
                    "cashout", "search", "claim", "listings", "bids", "stats", "history", "expired", "announce", "help"));
            if (sender.hasPermission("diamondhouse.admin")) {
                subs.addAll(Arrays.asList("admin", "give", "take", "set", "reset",
                        "ban", "pardon", "blacklist", "reload"));
            }
            return filter(subs, args[0]);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("pay") || args[0].equalsIgnoreCase("bal")
                || (sender.hasPermission("diamondhouse.admin")
                    && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("take")
                        || args[0].equalsIgnoreCase("set") || args[0].equalsIgnoreCase("reset")
                        || args[0].equalsIgnoreCase("history") || args[0].equalsIgnoreCase("ban")
                        || args[0].equalsIgnoreCase("pardon"))))) {
            List<String> players = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) players.add(p.getName());
            return filter(players, args[1]);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("deposit")
                || args[0].equalsIgnoreCase("withdraw") || args[0].equalsIgnoreCase("cashout"))) {
            return Arrays.asList("all", "1", "5", "9", "18", "64");
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("sell")
                || args[0].equalsIgnoreCase("bid"))) {
            return Arrays.asList("1", "5", "10", "50", "100", "500", "1000");
        } else if (args.length == 3 && (args[0].equalsIgnoreCase("pay")
                || (sender.hasPermission("diamondhouse.admin")
                    && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("take"))))) {
            return Arrays.asList("1", "5", "10", "20", "50", "100");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("set")
                && sender.hasPermission("diamondhouse.admin")) {
            return Arrays.asList("0", "1", "5", "10", "20", "50", "100");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("reset")
                && sender.hasPermission("diamondhouse.admin")) {
            return Collections.emptyList();
        } else if (args.length == 3 && (args[0].equalsIgnoreCase("sell")
                || args[0].equalsIgnoreCase("bid"))) {
            return Arrays.asList("all", "1", "2", "5", "10", "16", "32", "64");
        } else if (args.length == 4 && (args[0].equalsIgnoreCase("sell") || args[0].equalsIgnoreCase("bid"))) {
            return Collections.emptyList();
        } else if (args.length == 2 && args[0].equalsIgnoreCase("blacklist")
                && sender.hasPermission("diamondhouse.admin")) {
            return Arrays.asList("add", "remove");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("help")) {
            return Arrays.asList("1", "2", "3");
        }
        return Collections.emptyList();
    }

    private List<String> filter(List<String> list, String prefix) {
        List<String> result = new ArrayList<>();
        for (String s : list) {
            if (s.toLowerCase().startsWith(prefix.toLowerCase())) {
                result.add(s);
            }
        }
        return result;
    }
}
