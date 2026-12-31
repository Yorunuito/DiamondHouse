package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Arrays;
import java.util.List;

/**
 * GUI previewing the contents of a Bundle on auction.
 */
public class BundleViewGui implements InventoryHolder {

    private final DiamondHouse plugin;
    private final Player player;
    private final Inventory inventory;

    public BundleViewGui(DiamondHouse plugin, Player player, ItemStack bundleItem) {
        this.plugin = plugin;
        this.player = player;
        String title = (plugin != null && plugin.getPluginConfig() != null) ?
                plugin.getPluginConfig().getTitleBundlePreview() : TextUtil.color("&8Pishnamayesh bundle");
        this.inventory = Bukkit.createInventory(this, 36, title);

        int totalEntries = 0;
        if (bundleItem.getItemMeta() instanceof BundleMeta bm) {
            List<ItemStack> items = bm.getItems();
            totalEntries = items.size();
            for (int i = 0; i < items.size() && i < 27; i++) {
                if (items.get(i) != null) {
                    inventory.setItem(i, items.get(i).clone());
                }
            }
        }

        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 27; i < 36; i++) {
            inventory.setItem(i, filler);
        }

        if (totalEntries > 27) {
            inventory.setItem(27, createItem(Material.PAPER,
                    "&e+" + (totalEntries - 27) + " item digar",
                    "&7Faghat 27 item aval.",
                    "&7Kol bundle yek item ast."));
        }

        inventory.setItem(31, createItem(Material.ARROW, "&e&lBazgasht be bazar",
                TextUtil.color("&7Bazgasht be bazar.")));
    }

    @Override
    public Inventory getInventory() {
        return inventory;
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
