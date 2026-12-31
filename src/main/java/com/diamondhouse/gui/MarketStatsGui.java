package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Arrays;
import java.util.Map;

/**
 * 27-slot GUI rendering real-time market statistics and trading volume analytics.
 */
public class MarketStatsGui implements InventoryHolder {

    private final DiamondHouse plugin;
    private final Player player;
    private final Inventory inventory;

    public MarketStatsGui(DiamondHouse plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
        String title = (plugin != null && plugin.getPluginConfig() != null) ?
                plugin.getPluginConfig().getTitleMarketStats() : TextUtil.color("&8Amar bazar");
        this.inventory = Bukkit.createInventory(this, 27, title);
        render();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void render() {
        inventory.clear();

        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 27; i++) {
            inventory.setItem(i, filler);
        }

        Map<String, Object> stats = plugin.getAuctionManager().getDatabaseManager().getMarketAnalytics();
        long totalVolume = ((Number) stats.getOrDefault("total_volume", 0L)).longValue();
        int totalSales = ((Number) stats.getOrDefault("total_sales", 0)).intValue();
        long totalTax = ((Number) stats.getOrDefault("total_tax", 0L)).longValue();
        double avgPrice = ((Number) stats.getOrDefault("average_price", 0.0)).doubleValue();
        int activeListings = plugin.getAuctionManager().getAllListings().size();

        // 1. Total Volume
        inventory.setItem(10, createItem(Material.DIAMOND_BLOCK, "&b&lKol hajm",
                "&7Kol arzesh mobadele:",
                "&b" + totalVolume + " Diamonds",
                "",
                "&7Listing faal: &e" + activeListings));

        // 2. Total Sales
        inventory.setItem(12, createItem(Material.CHEST, "&a&lKol moamele",
                "&7Kharid ha:",
                "&e" + totalSales + " forush shode"));

        // 3. Tax Burned / Collected
        inventory.setItem(14, createItem(Material.LAVA_BUCKET, "&c&lKol tax",
                "&7Arzesh kharej shode:",
                "&c" + totalTax + " Diamonds",
                "",
                "&7Baraye kontrol tavarrom."));

        // 4. Average Item Price
        inventory.setItem(16, createItem(Material.CLOCK, "&6&lMiangin gheymat",
                "&7Miangin har moamele:",
                "&e" + String.format("%.1f", avgPrice) + " Diamonds"));

        // 5. Back Button
        inventory.setItem(22, createItem(Material.ARROW, "&e&lBazgasht be bazar",
                "&7Bazgasht be bazar."));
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
