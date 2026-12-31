package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.Messages;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.util.SchedulerUtil;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * 54-slot automatic-selling GUI:
 * <pre>
 *  0-35  sell area (items the player drops in)
 *  36    XP / payout summary
 *  40    SELL ALL
 *  44    close (returns unsold items)
 *  45-53 nine-slot XP bar
 * </pre>
 */
public class AutoSellGui implements InventoryHolder {

    public static final int SELL_SLOTS = 36;
    public static final int SLOT_INFO = 36;
    public static final int SLOT_SELL = 40;
    public static final int SLOT_CLOSE = 44;
    public static final int SLOT_BAR_START = 45;
    public static final int SLOT_BAR_SIZE = 9;

    private final DiamondHouse plugin;
    private final Player player;
    private final Inventory inventory;
    private boolean closed = false;
    private boolean selling = false;

    public AutoSellGui(DiamondHouse plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
        String title = plugin.getPluginConfig() != null
                ? plugin.getPluginConfig().getTitleAutoSell()
                : TextUtil.color("&8Forush khodkar");
        this.inventory = Bukkit.createInventory(this, 54, title);
        render();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public Player getPlayer() {
        return player;
    }

    public static boolean isSellSlot(int slot) {
        return slot >= 0 && slot < SELL_SLOTS;
    }

    public int firstFreeSellSlot() {
        for (int slot = 0; slot < SELL_SLOTS; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.getType().isAir()) return slot;
        }
        return -1;
    }

    /** Updates the summary, sell button and the nine-slot XP bar (sell area untouched). */
    public void render() {
        if (closed) return;
        int perDiamond = Math.max(1, plugin.getPluginConfig().getAutoSellXpPerDiamond());
        AccountData account = plugin.getAuctionManager().getAccountReadOnly(player.getUniqueId());
        double totalXp = account.getAutoSellXp();
        double progress = account.getAutoSellProgress(perDiamond);

        double sellXp = 0.0;
        int itemCount = 0;
        for (int slot = 0; slot < SELL_SLOTS; slot++) {
            ItemStack item = inventory.getItem(slot);
            double value = plugin.getAutoSellManager().getValue(item);
            if (value > 0.0) {
                sellXp += value;
                itemCount += item.getAmount();
            }
        }
        int before = (int) Math.floor((totalXp + 1e-6) / perDiamond);
        int after = (int) Math.floor((totalXp + sellXp + 1e-6) / perDiamond);
        int diamondsToEarn = Math.max(0, after - before);

        for (int slot = SELL_SLOTS; slot < 54; slot++) {
            inventory.setItem(slot, createItem(Material.GRAY_STAINED_GLASS_PANE, " "));
        }

        inventory.setItem(SLOT_INFO, createItem(Material.EXPERIENCE_BOTTLE, "&a&lForush khodkar",
                TextUtil.color("&7Pishraft: &a" + format(progress) + "&7/&a" + perDiamond + " XP"),
                TextUtil.color("&7Wallet: &b" + account.getVirtualDiamonds() + " ♦"),
                TextUtil.color("&7Item ghabel forush: &f" + itemCount),
                TextUtil.color("&7Arzesh: &b" + format(sellXp) + " XP"),
                TextUtil.color("&7Diamond daryafti: &b" + diamondsToEarn + " ♦"),
                "",
                TextUtil.color("&8Diamond badi: &7" + format(Math.max(0.0, perDiamond - progress)) + " XP")));

        inventory.setItem(SLOT_SELL, createItem(Material.EMERALD_BLOCK, "&a&lFORUSH HAME",
                TextUtil.color("&7Forush kol item haye inja."),
                TextUtil.color("&7Har " + perDiamond + " XP = &b1 ♦ be wallet."),
                "",
                TextUtil.color("&eClick: forush")));

        inventory.setItem(SLOT_CLOSE, createItem(Material.BARRIER, "&c&lBastan",
                TextUtil.color("&7Item haye forukhte nashode bargasht.")));

        double perSlot = perDiamond / (double) SLOT_BAR_SIZE;
        for (int i = 0; i < SLOT_BAR_SIZE; i++) {
            double start = i * perSlot;
            double end = (i + 1) * perSlot;
            Material material;
            String label;
            if (progress >= end) {
                material = Material.LIME_STAINED_GLASS_PANE;
                label = "&a" + (int) Math.ceil(end) + " XP";
            } else if (progress > start) {
                material = Material.YELLOW_STAINED_GLASS_PANE;
                label = "&e" + format(progress) + " XP";
            } else {
                material = Material.GRAY_STAINED_GLASS_PANE;
                label = "&8" + (int) Math.ceil(start) + " XP";
            }
            inventory.setItem(SLOT_BAR_START + i, createItem(material, label));
        }
    }

    /** Sells every valued stack in the area and credits the collection account. */
    public void sellAll(Player viewer) {
        if (viewer == null || !viewer.getUniqueId().equals(player.getUniqueId())) return;
        if (closed || selling) return;
        if (!plugin.getPluginConfig().isAutoSellEnabled()) {
            Messages.send(viewer, "general.feature-disabled");
            return;
        }

        selling = true;
        try {
            sellAllInternal(viewer);
        } finally {
            selling = false;
        }
    }

    private void sellAllInternal(Player viewer) {

        double xp = 0.0;
        int itemsSold = 0;
        List<Integer> soldSlots = new ArrayList<>();
        for (int slot = 0; slot < SELL_SLOTS; slot++) {
            ItemStack item = inventory.getItem(slot);
            double value = plugin.getAutoSellManager().getValue(item);
            if (value <= 0.0) continue;
            xp += value;
            itemsSold += item.getAmount();
            soldSlots.add(slot);
        }

        if (xp <= 0.0) {
            Messages.send(viewer, "autosell.no-items");
            TextUtil.playSound(viewer, plugin.getPluginConfig().getSoundError());
            render();
            return;
        }

        AuctionManager.AutoSellResult result = plugin.getAuctionManager()
                .addAutoSellXp(viewer.getUniqueId(), xp);
        if (result == null) {
            // Keep the items in the GUI; nothing was committed.
            Messages.send(viewer, "autosell.failed");
            TextUtil.playSound(viewer, plugin.getPluginConfig().getSoundError());
            render();
            return;
        }

        for (int slot : soldSlots) {
            inventory.setItem(slot, null);
        }

        Messages.send(viewer, "autosell.sold",
                "%items%", itemsSold,
                "%xp%", format(xp),
                "%diamonds%", result.diamonds(),
                "%wallet%", plugin.getAuctionManager().getAccount(viewer.getUniqueId()).getVirtualDiamonds(),
                "%progress%", format(result.progress()),
                "%max%", format(result.xpPerDiamond()));

        if (result.diamonds() > 0) {
            plugin.getAuctionManager().logTransaction(new TransactionRecord(0, System.currentTimeMillis(),
                    "AUTOSELL", null, viewer.getUniqueId(), viewer.getName(),
                    null, "DiamondHouse", "Auto-sell", itemsSold, result.diamonds(),
                    CurrencyType.DIAMOND, 0));
        }

        TextUtil.playSound(viewer, "ENTITY_PLAYER_LEVELUP");
        render();
    }

    /**
     * Returns the sell area to the player. On a normal close it goes to the
     * inventory/claim box; on shutdown ({@code toClaimBox}) straight to the
     * claim box so a server stop cannot lose items.
     */
    public void returnItems(boolean toClaimBox) {
        if (closed) return;
        closed = true;

        int returned = 0;
        for (int slot = 0; slot < SELL_SLOTS; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.getType().isAir()) continue;
            inventory.setItem(slot, null);
            returned += item.getAmount();

            if (toClaimBox || !player.isOnline()) {
                plugin.getAuctionManager().getAccount(player.getUniqueId()).addExpiredItem(item);
            } else {
                plugin.getAuctionManager().giveOrClaim(player, item);
            }
        }

        if (returned > 0) {
            if (player.isOnline()) {
                Messages.send(player, "autosell.returned", "%amount%", returned);
            }
            SchedulerUtil.runAsync(plugin, () -> plugin.getAuctionManager().save());
        }
    }

    private ItemStack createItem(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(TextUtil.color(name));
            if (lore != null && lore.length > 0) {
                List<String> lines = new ArrayList<>();
                for (String line : lore) lines.add(TextUtil.color(line));
                meta.setLore(lines);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 100.0 -> "100", 12.5 -> "12.5". */
    public static String format(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-6) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }
}
