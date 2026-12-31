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
 * 27-slot Purchase Confirmation GUI.
 */
public class ConfirmBuyGui implements InventoryHolder {

    private final DiamondHouse plugin;
    private final Player buyer;
    private final UUID listingId;
    private final Inventory inventory;

    public ConfirmBuyGui(DiamondHouse plugin, Player buyer, UUID listingId) {
        this.plugin = plugin;
        this.buyer = buyer;
        this.listingId = listingId;
        String title = (plugin != null && plugin.getPluginConfig() != null) ?
                plugin.getPluginConfig().getTitleConfirmBuy() : TextUtil.color("&8Taeed kharid");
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
            Messages.send(buyer, "listings.listing-not-available");
            buyer.closeInventory();
            return;
        }

        // Confirm buttons (slots 11, 12)
        ItemStack confirm = createItem(Material.LIME_STAINED_GLASS_PANE, "&a&lTaeed kharid",
                TextUtil.color("&7Kharid in item ba:"),
                TextUtil.color("&b" + item.formatPrice(item.getPrice())));
        inventory.setItem(11, confirm);
        inventory.setItem(12, confirm);

        // Center item display (slot 13)
        ItemStack display = item.getItem();
        ItemMeta meta = display.getItemMeta();
        if (meta != null) {
            List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
            lore.add(TextUtil.color("&8&m------------------------"));
            lore.add(TextUtil.color("&7Forushande: &e" + item.getSellerName()));
            lore.add(TextUtil.color("&7Gheymat kol: &b" + item.formatPrice(item.getPrice())));
            lore.add(TextUtil.color("&7" + fundsLabel() + ": &b" + fundsDisplay()));
            lore.add(TextUtil.color("&8&m------------------------"));
            meta.setLore(lore);
            display.setItemMeta(meta);
        }
        inventory.setItem(13, display);

        // Cancel buttons (slots 14, 15)
        ItemStack cancel = createItem(Material.RED_STAINED_GLASS_PANE, "&c&lCancel",
                TextUtil.color("&7Bazgasht be bazar."));
        inventory.setItem(14, cancel);
        inventory.setItem(15, cancel);
    }

    private String fundsLabel() {
        String mode = plugin.getPluginConfig().getPaymentMode();
        if (mode.equals("VIRTUAL_ONLY")) return "Diamond bank";
        if (mode.equals("INVENTORY_ONLY")) return "Diamond jib";
        return "Diamond (bank + jib)";
    }

    private String fundsDisplay() {
        PluginConfig cfg = plugin.getPluginConfig();
        AccountData acc = plugin.getAuctionManager().getAccountReadOnly(buyer.getUniqueId());
        int pocket = DiamondEconomy.getBalance(buyer, cfg.getDiamondsPerBlock());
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
