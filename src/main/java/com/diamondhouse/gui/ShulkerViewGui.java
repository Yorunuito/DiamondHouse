package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Arrays;

/**
 * 36-slot GUI previewing the contents of a Shulker Box on auction.
 */
public class ShulkerViewGui implements InventoryHolder {

    private final DiamondHouse plugin;
    private final Player player;
    private final Inventory inventory;

    public ShulkerViewGui(DiamondHouse plugin, Player player, ItemStack shulkerItem) {
        this.plugin = plugin;
        this.player = player;
        String title = (plugin != null && plugin.getPluginConfig() != null) ?
                plugin.getPluginConfig().getTitleShulkerPreview() : TextUtil.color("&8Pishnamayesh shulker");
        this.inventory = Bukkit.createInventory(this, 36, title);

        // Fill shulker contents (slots 0-26)
        if (shulkerItem.getItemMeta() instanceof BlockStateMeta bsm && bsm.getBlockState() instanceof ShulkerBox box) {
            ItemStack[] contents = box.getInventory().getContents();
            for (int i = 0; i < contents.length && i < 27; i++) {
                if (contents[i] != null) {
                    inventory.setItem(i, contents[i].clone());
                }
            }
        }

        // Bottom separator
        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 27; i < 36; i++) {
            inventory.setItem(i, filler);
        }

        // Back button at slot 31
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
