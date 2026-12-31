package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

/**
 * 54-slot GUI showing paginated transaction history and audit logs.
 */
public class TransactionHistoryGui implements InventoryHolder {

    private final DiamondHouse plugin;
    private final Player player;
    private final UUID targetPlayerUuid;
    private final Inventory inventory;
    private int page = 0;

    public TransactionHistoryGui(DiamondHouse plugin, Player player, UUID targetPlayerUuid) {
        this.plugin = plugin;
        this.player = player;
        this.targetPlayerUuid = targetPlayerUuid;
        String baseTitle = (plugin != null && plugin.getPluginConfig() != null) ?
                plugin.getPluginConfig().getTitleTransactionHistory() :
                TextUtil.color("&8Tarikhche");
        String title = (targetPlayerUuid == null) ?
                TextUtil.color("&4&lLog bazar") : baseTitle;
        this.inventory = Bukkit.createInventory(this, 54, title);
        render();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int p) {
        this.page = Math.max(0, p);
        render();
    }

    public void render() {
        inventory.clear();

        List<TransactionRecord> logs = plugin.getAuctionManager().getDatabaseManager()
                .getTransactions(targetPlayerUuid, 250);

        int total = logs.size();
        int maxPages = Math.max(1, (int) Math.ceil((double) total / 45));
        if (page >= maxPages) page = maxPages - 1;
        if (page < 0) page = 0;

        int start = page * 45;
        int end = Math.min(start + 45, total);

        int slot = 0;
        for (int i = start; i < end; i++) {
            TransactionRecord rec = logs.get(i);
            Material icon;
            String typeColor;

            switch (rec.getActionType()) {
                case "BUY":
                case "AUCTION_WON":
                    icon = Material.EMERALD;
                    typeColor = "&a";
                    break;
                case "LIST_BIN":
                case "LIST_BID":
                    icon = Material.GOLD_INGOT;
                    typeColor = "&e";
                    break;
                case "BID_PLACED":
                    icon = Material.DIAMOND;
                    typeColor = "&b";
                    break;
                case "CANCEL":
                case "ADMIN_DELETE":
                    icon = Material.REDSTONE;
                    typeColor = "&c";
                    break;
                default:
                    icon = Material.PAPER;
                    typeColor = "&7";
                    break;
            }

            ItemStack item = new ItemStack(icon);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(TextUtil.color(typeColor + "&l" + rec.getActionType() + " &7#" + rec.getId()));
                meta.setLore(Arrays.asList(
                        TextUtil.color("&8&m------------------------"),
                        TextUtil.color("&7Item: &f" + rec.getItemName() + " &7(x" + rec.getAmount() + ")"),
                        TextUtil.color("&7Gheymat: &b" + rec.getPrice() + " " + rec.getCurrency().getDefaultName()),
                        TextUtil.color("&7Tax: &c" + rec.getTaxPaid() + " " + rec.getCurrency().getDefaultName()),
                        TextUtil.color("&7Forushande: &e" + rec.getSellerName()),
                        TextUtil.color("&7Kharidar: &e" + (rec.getBuyerName() != null ? rec.getBuyerName() : "N/A")),
                        TextUtil.color("&7Tarikh: &8" + rec.getFormattedDate()),
                        TextUtil.color("&8&m------------------------")
                ));
                item.setItemMeta(meta);
            }
            inventory.setItem(slot++, item);
        }

        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 45; i < 54; i++) {
            inventory.setItem(i, filler);
        }

        if (page > 0) {
            inventory.setItem(48, createItem(Material.ARROW, "&a&lSafhe ghabl", "&7Safhe " + page));
        }

        inventory.setItem(49, createItem(Material.ARROW, "&e&lBazgasht be bazar", "&7Bazgasht."));

        if (page + 1 < maxPages) {
            inventory.setItem(50, createItem(Material.ARROW, "&a&lSafhe badi", "&7Safhe " + (page + 2)));
        }
    }

    private ItemStack createItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(TextUtil.color(name));
            if (lore != null && lore.length > 0) {
                meta.setLore(Arrays.stream(lore).map(TextUtil::color).toList());
            }
            item.setItemMeta(meta);
        }
        return item;
    }
}
