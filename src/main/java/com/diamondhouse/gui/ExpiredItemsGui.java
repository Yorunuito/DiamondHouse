package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.Messages;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.util.SchedulerUtil;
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
 * 54-slot GUI for claiming expired or cancelled items.
 */
public class ExpiredItemsGui implements InventoryHolder {

    private final DiamondHouse plugin;
    private final Player player;
    private final Inventory inventory;
    private final Map<Integer, UUID> slotEntryMap = new HashMap<>();
    private int page = 0;

    public ExpiredItemsGui(DiamondHouse plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
        String title = (plugin != null && plugin.getPluginConfig() != null) ?
                plugin.getPluginConfig().getTitleExpired() : TextUtil.color("&8Item haye expire");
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

    public UUID getEntryAt(int slot) {
        return slotEntryMap.get(slot);
    }

    public void render() {
        inventory.clear();
        slotEntryMap.clear();

        AccountData account = plugin.getAuctionManager().getAccountReadOnly(player.getUniqueId());
        List<AccountData.ExpiredEntry> entries = account.getExpiredEntries();

        int maxPages = Math.max(1, (int) Math.ceil((double) entries.size() / 45));
        if (page >= maxPages) page = maxPages - 1;
        if (page < 0) page = 0;
        int start = page * 45;
        int end = Math.min(start + 45, entries.size());

        int slot = 0;
        for (int i = start; i < end; i++) {
            AccountData.ExpiredEntry entry = entries.get(i);
            ItemStack display = entry.getItem();
            ItemMeta meta = display.getItemMeta();
            if (meta != null) {
                List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                lore.add(TextUtil.color("&8&m------------------------"));
                lore.add(TextUtil.color("&cVaziat: expire/cancel"));
                lore.add(TextUtil.color("&a▶ Click: bargasht be inventory"));
                lore.add(TextUtil.color("&8&m------------------------"));
                meta.setLore(lore);
                display.setItemMeta(meta);
            }

            inventory.setItem(slot, display);
            slotEntryMap.put(slot, entry.getId());
            slot++;
        }

        // Bottom filler
        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 45; i < 54; i++) {
            inventory.setItem(i, filler);
        }

        // Pagination arrows + back button
        if (page > 0) {
            inventory.setItem(48, createItem(Material.ARROW, "&a&lSafhe ghabl", "&7Safhe " + page));
        }
        inventory.setItem(49, createItem(Material.ARROW, "&e&lBazgasht be bazar",
                TextUtil.color("&7Bazgasht be bazar.")));
        if (page + 1 < maxPages) {
            inventory.setItem(50, createItem(Material.ARROW, "&a&lSafhe badi", "&7Safhe " + (page + 2)));
        }
    }

    /**
     * Reclaims an item without ever dropping it on the ground: the item leaves the
     * claim box only when it fully fits into the inventory.
     */
    public void claimItem(UUID entryId) {
        AccountData account = plugin.getAuctionManager().getAccount(player.getUniqueId());

        // Remove by stable id first: a database sync may have reordered or
        // removed entries while this GUI was open, and an index would then
        // point at the wrong item.
        ItemStack removed = account.removeExpiredEntry(entryId);
        if (removed == null) {
            render();
            return;
        }

        int originalAmount = removed.getAmount();
        HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(removed);
        int leftoverAmount = 0;
        for (ItemStack left : leftover.values()) {
            if (left != null) leftoverAmount += left.getAmount();
        }
        int delivered = originalAmount - leftoverAmount;

        if (delivered <= 0) {
            account.addExpiredItem(removed);
            Messages.send(player, "banking.expired-claim-full");
            TextUtil.playSound(player, "ENTITY_VILLAGER_NO");
            render();
            return;
        }

        if (leftoverAmount > 0) {
            ItemStack remainder = removed.clone();
            remainder.setAmount(leftoverAmount);
            account.addExpiredItem(remainder);
            Messages.send(player, "banking.expired-claim-overflow",
                    "%amount%", delivered, "%overflow%", leftoverAmount);
        } else {
            Messages.send(player, "banking.expired-claimed");
        }
        TextUtil.playSound(player, "ENTITY_ITEM_PICKUP");
        SchedulerUtil.runAsync(plugin, () -> plugin.getAuctionManager().save());
        render();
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
