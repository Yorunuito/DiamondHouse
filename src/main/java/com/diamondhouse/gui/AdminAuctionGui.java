package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.model.AuctionItem;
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
 * 54-slot Admin GUI to inspect, expire, or delete any auction listing on the server.
 */
public class AdminAuctionGui implements InventoryHolder {

    private final DiamondHouse plugin;
    private final Player admin;
    private final Inventory inventory;
    private final Map<Integer, UUID> slotListingMap = new HashMap<>();
    private int page = 0;

    public AdminAuctionGui(DiamondHouse plugin, Player admin) {
        this.plugin = plugin;
        this.admin = admin;
        String title = (plugin != null && plugin.getPluginConfig() != null) ?
                plugin.getPluginConfig().getTitleAdmin() : TextUtil.color("&4&lPanel admin");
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

    public void setPage(int page) {
        this.page = Math.max(0, page);
        render();
    }

    public UUID getListingAt(int slot) {
        return slotListingMap.get(slot);
    }

    public void render() {
        inventory.clear();
        slotListingMap.clear();

        List<AuctionItem> items = new ArrayList<>(plugin.getAuctionManager().getAllListings());

        int maxPages = Math.max(1, (int) Math.ceil((double) items.size() / 45));
        if (page >= maxPages) page = maxPages - 1;
        if (page < 0) page = 0;
        int start = page * 45;
        int end = Math.min(start + 45, items.size());

        int slot = 0;
        for (int i = start; i < end; i++) {
            AuctionItem item = items.get(i);

            ItemStack display = item.getItem();
            ItemMeta meta = display.getItemMeta();
            if (meta != null) {
                List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                lore.add(TextUtil.color("&8&m------------------------"));
                lore.add(TextUtil.color("&c&lKontrol admin"));
                lore.add(TextUtil.color("&7Forushande: &e" + item.getSellerName() + " &8(" + item.getSellerUuid() + ")"));
                lore.add(TextUtil.color("&7Noe: &b" + (item.isBIDAuction() ? "Haraj" : "BIN")));
                lore.add(TextUtil.color("&7Gheymat: &b" + item.formatPrice(item.getCurrentPrice())));
                lore.add(TextUtil.color("&8&m------------------------"));
                lore.add(TextUtil.color("&e▶ Left-Click: Expire (bargasht)"));
                lore.add(TextUtil.color("&c▶ Right-Click: Pak kardan"));
                meta.setLore(lore);
                display.setItemMeta(meta);
            }

            inventory.setItem(slot, display);
            slotListingMap.put(slot, item.getId());
            slot++;
        }

        ItemStack filler = createItem(Material.RED_STAINED_GLASS_PANE, " ");
        for (int i = 45; i < 54; i++) {
            inventory.setItem(i, filler);
        }

        if (page > 0) {
            inventory.setItem(48, createItem(Material.ARROW, "&a&lSafhe ghabl", "&7Safhe " + page));
        }
        inventory.setItem(49, createItem(Material.ARROW, "&e&lBazgasht be bazar",
                TextUtil.color("&7Bazgasht be bazar.")));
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
                meta.setLore(Arrays.asList(lore));
            }
            item.setItemMeta(meta);
        }
        return item;
    }
}
