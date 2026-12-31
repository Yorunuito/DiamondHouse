package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.Messages;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * 27-slot GUI for confirming and placing a bid on an auction.
 */
public class ConfirmBidGui implements InventoryHolder {

    private final DiamondHouse plugin;
    private final Player player;
    private final UUID listingId;
    private final Inventory inventory;

    public ConfirmBidGui(DiamondHouse plugin, Player player, UUID listingId) {
        this.plugin = plugin;
        this.player = player;
        this.listingId = listingId;
        String title = (plugin != null && plugin.getPluginConfig() != null) ?
                plugin.getPluginConfig().getTitleConfirmBid() : TextUtil.color("&8Bid dadan");
        this.inventory = Bukkit.createInventory(this, 27, title);
        render();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public UUID getListingId() {
        return listingId;
    }

    public void render() {
        inventory.clear();

        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 27; i++) {
            inventory.setItem(i, filler);
        }

        AuctionItem item = plugin.getAuctionManager().getListing(listingId);
        if (item == null || item.isExpired()) {
            Messages.send(player, "listings.listing-not-available");
            player.closeInventory();
            return;
        }

        double increasePercent = plugin.getPluginConfig().getBidIncreasePercent();
        int minBid = item.getNextMinBid(increasePercent);

        // Center item display (slot 13)
        ItemStack display = item.getItem();
        ItemMeta meta = display.getItemMeta();
        if (meta != null) {
            List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            lore.add(TextUtil.color("&8&m------------------------"));
            lore.add(TextUtil.color("&7Forushande: &e" + item.getSellerName()));
            lore.add(TextUtil.color("&7Arz: &f" + item.getCurrency().getDefaultName()));
            lore.add(TextUtil.color("&7Balatarin bid: &b" + item.formatPrice(item.getCurrentPrice())));
            lore.add(TextUtil.color("&7Balatarin bidder: &e" + (item.getHighestBidderName() == null ? "None" : item.getHighestBidderName())));
            lore.add(TextUtil.color("&7Hadaghal bid badi: &a" + item.formatPrice(minBid)));
            lore.add(TextUtil.color("&7" + fundsLabel() + ": &b" + fundsDisplay()));
            lore.add(TextUtil.color("&8&m------------------------"));
            meta.setLore(lore);
            display.setItemMeta(meta);
        }
        inventory.setItem(13, display);

        // Minimum Bid button (slot 11)
        inventory.setItem(11, createItem(Material.LIME_STAINED_GLASS_PANE, "&a&lBid hadaghal",
                TextUtil.color("&7Bid hadaghal:"),
                TextUtil.color("&b" + item.formatPrice(minBid))));

        // Custom Bid button (slot 12)
        inventory.setItem(12, createItem(Material.CYAN_STAINED_GLASS_PANE, "&b&lBid delkhah",
                TextUtil.color("&7Bid delkhah dar chat."),
                TextUtil.color("&7Hadaghal: &e" + item.formatPrice(minBid))));

        // Cancel button (slot 15)
        inventory.setItem(15, createItem(Material.RED_STAINED_GLASS_PANE, "&c&lCancel",
                TextUtil.color("&7Bazgasht be bazar.")));
    }

    private String fundsLabel() {
        String mode = plugin.getPluginConfig().getPaymentMode();
        if (mode.equals("VIRTUAL_ONLY")) return "Diamond bank";
        if (mode.equals("INVENTORY_ONLY")) return "Diamond jib";
        return "Diamond (bank + jib)";
    }

    private String fundsDisplay() {
        PluginConfig cfg = plugin.getPluginConfig();
        AccountData acc = plugin.getAuctionManager().getAccountReadOnly(player.getUniqueId());
        int pocket = DiamondEconomy.getBalance(player, cfg.getDiamondsPerBlock());
        String mode = cfg.getPaymentMode();
        if (mode.equals("VIRTUAL_ONLY")) {
            return TextUtil.formatDiamonds(acc.getVirtualDiamonds(), cfg.getDiamondsPerBlock());
        }
        if (mode.equals("INVENTORY_ONLY")) {
            return TextUtil.formatDiamonds(pocket, cfg.getDiamondsPerBlock());
        }
        return TextUtil.formatDiamonds(acc.getVirtualDiamonds() + pocket, cfg.getDiamondsPerBlock());
    }

    private ItemStack createItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(TextUtil.color(name));
            if (lore != null && lore.length > 0) {
                meta.setLore(Arrays.asList(lore));
            }
            item.setItemMeta(meta);
        }
        return item;
    }
}
