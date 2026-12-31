package com.diamondhouse.trade;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.Messages;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.util.SchedulerUtil;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

public class TradeSession {

    private final DiamondHouse plugin;
    private final RemoteTradeManager manager;
    private final Player player1;
    private final Player player2;
    private final Inventory inventory;

    private int p1Diamonds = 0;
    private int p2Diamonds = 0;
    private boolean p1Ready = false;
    private boolean p2Ready = false;

    private Object countdownTask = null;
    private int countdownSeconds = 3;
    private volatile boolean completed = false;

    // Strict slot definitions
    private static final Set<Integer> P1_SLOTS = Set.of(0, 1, 2, 3, 9, 10, 11, 12, 18, 19, 20, 21, 27, 28, 29, 30);
    private static final Set<Integer> P2_SLOTS = Set.of(5, 6, 7, 8, 14, 15, 16, 17, 23, 24, 25, 26, 32, 33, 34, 35);
    private static final Set<Integer> SEPARATOR_SLOTS = Set.of(4, 13, 22, 31, 40, 47, 48, 50, 51);

    public TradeSession(DiamondHouse plugin, RemoteTradeManager manager, Player player1, Player player2) {
        this.plugin = plugin;
        this.manager = manager;
        this.player1 = player1;
        this.player2 = player2;
        this.inventory = Bukkit.createInventory(null, 54, TextUtil.colorize("&8Trade: &b" + player1.getName() + " &8& &e" + player2.getName()));

        setupGui();
        // Open on each player's own region thread (Folia-safe); never open a cancelled session.
        SchedulerUtil.runPlayer(plugin, player1, () -> {
            if (!completed && player1.isOnline()) player1.openInventory(inventory);
        });
        SchedulerUtil.runPlayer(plugin, player2, () -> {
            if (!completed && player2.isOnline()) player2.openInventory(inventory);
        });
    }

    private void setupGui() {
        ItemStack divider = createGuiItem(Material.GRAY_STAINED_GLASS_PANE, "&7");
        for (int slot : SEPARATOR_SLOTS) {
            inventory.setItem(slot, divider);
        }

        // P1 Controls
        inventory.setItem(36, createGuiItem(Material.DIAMOND, "&b+1 ♦", "&7+1 ♦ be trade"));
        inventory.setItem(37, createGuiItem(Material.DIAMOND, "&b+5 ♦", "&7+5 ♦ be trade"));
        inventory.setItem(38, createGuiItem(Material.DIAMOND, "&b+10 ♦", "&7+10 ♦ be trade"));
        inventory.setItem(39, createGuiItem(Material.DIAMOND_BLOCK, "&b+64 ♦", "&7+64 ♦ be trade"));
        inventory.setItem(45, createGuiItem(Material.BARRIER, "&cReset diamond", "&7Reset diamond ha"));

        // P2 Controls
        inventory.setItem(41, createGuiItem(Material.DIAMOND, "&b+1 ♦", "&7+1 ♦ be trade"));
        inventory.setItem(42, createGuiItem(Material.DIAMOND, "&b+5 ♦", "&7+5 ♦ be trade"));
        inventory.setItem(43, createGuiItem(Material.DIAMOND, "&b+10 ♦", "&7+10 ♦ be trade"));
        inventory.setItem(44, createGuiItem(Material.DIAMOND_BLOCK, "&b+64 ♦", "&7+64 ♦ be trade"));
        inventory.setItem(53, createGuiItem(Material.BARRIER, "&cReset diamond", "&7Reset diamond ha"));

        updateStatusButtons();
    }

    private void updateStatusButtons() {
        // P1 Ready Button
        Material m1 = p1Ready ? Material.GREEN_WOOL : Material.RED_WOOL;
        String title1 = p1Ready ? "&a&l" + player1.getName() + " AMADE ast" : "&c&l" + player1.getName() + " Amade nist";
        inventory.setItem(46, createGuiItem(m1, title1, "&7Pishnahad: &b" + p1Diamonds + " ♦ diamond", p1Ready ? "&aMontazer hamteam..." : "&eClick: READY"));

        // P2 Ready Button
        Material m2 = p2Ready ? Material.GREEN_WOOL : Material.RED_WOOL;
        String title2 = p2Ready ? "&a&l" + player2.getName() + " AMADE ast" : "&c&l" + player2.getName() + " Amade nist";
        inventory.setItem(52, createGuiItem(m2, title2, "&7Pishnahad: &b" + p2Diamonds + " ♦ diamond", p2Ready ? "&aMontazer hamteam..." : "&eClick: READY"));

        // Center Countdown / Status
        if (p1Ready && p2Ready) {
            inventory.setItem(49, createGuiItem(Material.NETHER_STAR, "&a&lTrade ta " + countdownSeconds + "s...", "&7Har do taeed kardan!"));
        } else {
            inventory.setItem(49, createGuiItem(Material.CLOCK, "&e&lMontazer taeed", "&7Har do bayad READY bezanan."));
        }
    }

    public synchronized void handleClick(InventoryClickEvent event, Player clicker) {
        if (completed) {
            event.setCancelled(true);
            return;
        }
        int rawSlot = event.getRawSlot();
        boolean isP1 = clicker.getUniqueId().equals(player1.getUniqueId());
        boolean isP2 = clicker.getUniqueId().equals(player2.getUniqueId());

        if (!isP1 && !isP2) return;

        // Prevent stealing items from the other player's slots via double-click collect.
        ClickType click = event.getClick();
        InventoryAction action = event.getAction();
        if (click == ClickType.DOUBLE_CLICK || action == InventoryAction.COLLECT_TO_CURSOR) {
            event.setCancelled(true);
            return;
        }
        // Block hotbar number-key / offhand swaps on protected or opponent slots.
        if (rawSlot < 54 && (click == ClickType.NUMBER_KEY || click == ClickType.SWAP_OFFHAND
                || action == InventoryAction.HOTBAR_SWAP || action == InventoryAction.HOTBAR_MOVE_AND_READD)) {
            boolean ownSlot = (isP1 && P1_SLOTS.contains(rawSlot)) || (isP2 && P2_SLOTS.contains(rawSlot));
            if (!ownSlot) {
                event.setCancelled(true);
                return;
            }
            resetReadyStatus();
            return;
        }

        // Custom Safe Shift-Click handling
        if (event.isShiftClick()) {
            event.setCancelled(true);
            if (rawSlot >= 54) {
                // Moving from player inventory into trade slots
                ItemStack current = event.getCurrentItem();
                if (current == null || current.getType().isAir()) return;

                Set<Integer> targetSlots = isP1 ? P1_SLOTS : P2_SLOTS;
                for (int slot : targetSlots) {
                    ItemStack inSlot = inventory.getItem(slot);
                    if (inSlot == null || inSlot.getType().isAir()) {
                        inventory.setItem(slot, current.clone());
                        event.setCurrentItem(null);
                        resetReadyStatus();
                        TextUtil.playSound(clicker, "ENTITY_ITEM_PICKUP");
                        return;
                    }
                }
                Messages.send(clicker, "trade.slots-full");
                TextUtil.playSound(clicker, "ENTITY_VILLAGER_NO");
            } else {
                // Moving from trade window back to player inventory
                if ((isP1 && P1_SLOTS.contains(rawSlot)) || (isP2 && P2_SLOTS.contains(rawSlot))) {
                    ItemStack current = event.getCurrentItem();
                    if (current != null && !current.getType().isAir()) {
                        var left = clicker.getInventory().addItem(current);
                        if (left.isEmpty()) {
                            inventory.setItem(rawSlot, null);
                        } else {
                            inventory.setItem(rawSlot, left.values().iterator().next());
                        }
                        resetReadyStatus();
                        TextUtil.playSound(clicker, "ENTITY_ITEM_PICKUP");
                    }
                }
            }
            return;
        }

        // Inside bottom player inventory (normal clicks allowed)
        if (rawSlot >= 54) {
            ItemStack current = event.getCurrentItem();
            ItemStack cursor = event.getCursor();
            boolean emptyClick = (current == null || current.getType().isAir())
                    && (cursor == null || cursor.getType().isAir())
                    && click != ClickType.NUMBER_KEY && click != ClickType.SWAP_OFFHAND;
            if (!emptyClick) {
                resetReadyStatus();
            }
            return;
        }

        // Separator slots or center status
        if (SEPARATOR_SLOTS.contains(rawSlot) || rawSlot == 49) {
            event.setCancelled(true);
            return;
        }

        // P1 Item Slots
        if (P1_SLOTS.contains(rawSlot)) {
            if (!isP1) {
                event.setCancelled(true);
                return;
            }
            resetReadyStatus();
            return;
        }

        // P2 Item Slots
        if (P2_SLOTS.contains(rawSlot)) {
            if (!isP2) {
                event.setCancelled(true);
                return;
            }
            resetReadyStatus();
            return;
        }

        // Control Buttons
        event.setCancelled(true);

        // P1 Buttons
        if (isP1) {
            if (rawSlot == 36) addDiamonds(player1, 1, true);
            else if (rawSlot == 37) addDiamonds(player1, 5, true);
            else if (rawSlot == 38) addDiamonds(player1, 10, true);
            else if (rawSlot == 39) addDiamonds(player1, 64, true);
            else if (rawSlot == 45) { p1Diamonds = 0; resetReadyStatus(); TextUtil.playSound(player1, "UI_BUTTON_CLICK"); }
            else if (rawSlot == 46) {
                p1Ready = !p1Ready;
                if (!p1Ready) stopCountdown();
                TextUtil.playSound(player1, p1Ready ? "ENTITY_EXPERIENCE_ORB_PICKUP" : "UI_BUTTON_CLICK");
                checkBothReady();
            }
        }

        // P2 Buttons
        if (isP2) {
            if (rawSlot == 41) addDiamonds(player2, 1, false);
            else if (rawSlot == 42) addDiamonds(player2, 5, false);
            else if (rawSlot == 43) addDiamonds(player2, 10, false);
            else if (rawSlot == 44) addDiamonds(player2, 64, false);
            else if (rawSlot == 53) { p2Diamonds = 0; resetReadyStatus(); TextUtil.playSound(player2, "UI_BUTTON_CLICK"); }
            else if (rawSlot == 52) {
                p2Ready = !p2Ready;
                if (!p2Ready) stopCountdown();
                TextUtil.playSound(player2, p2Ready ? "ENTITY_EXPERIENCE_ORB_PICKUP" : "UI_BUTTON_CLICK");
                checkBothReady();
            }
        }
    }

    public synchronized void handleDrag(InventoryDragEvent event, Player player) {
        if (completed) {
            event.setCancelled(true);
            return;
        }
        boolean isP1 = player.getUniqueId().equals(player1.getUniqueId());
        boolean isP2 = player.getUniqueId().equals(player2.getUniqueId());
        if (!isP1 && !isP2) return;

        Set<Integer> allowed = isP1 ? P1_SLOTS : P2_SLOTS;
        for (int slot : event.getRawSlots()) {
            if (slot < 54 && !allowed.contains(slot)) {
                event.setCancelled(true);
                return;
            }
        }
        resetReadyStatus();
    }

    private synchronized void addDiamonds(Player player, int amount, boolean isP1) {
        int current = isP1 ? p1Diamonds : p2Diamonds;
        long target = (long) current + amount;
        if (amount <= 0 || target > Integer.MAX_VALUE) {
            TextUtil.playSound(player, "ENTITY_VILLAGER_NO");
            return;
        }
        int perBlock = plugin.getPluginConfig().getDiamondsPerBlock();
        int available = plugin.getAuctionManager().getAccountReadOnly(player.getUniqueId()).getVirtualDiamonds()
                + com.diamondhouse.economy.DiamondEconomy.getBalance(player, perBlock);
        if (!plugin.getAuctionManager().hasPlayerFunds(player, (int) target, CurrencyType.DIAMOND)) {
            Messages.send(player, "trade.insufficient-diamonds", "%available%", available);
            TextUtil.playSound(player, "ENTITY_VILLAGER_NO");
            return;
        }
        if (isP1) p1Diamonds = (int) target;
        else p2Diamonds = (int) target;

        TextUtil.playSound(player, "ENTITY_ITEM_PICKUP");
        resetReadyStatus();
    }

    private synchronized void resetReadyStatus() {
        stopCountdown();
        p1Ready = false;
        p2Ready = false;
        updateStatusButtons();
    }

    private synchronized void stopCountdown() {
        if (countdownTask != null) {
            SchedulerUtil.cancelTask(countdownTask);
            countdownTask = null;
        }
        countdownSeconds = 3;
    }

    private synchronized void checkBothReady() {
        updateStatusButtons();
        if (!(p1Ready && p2Ready)) {
            stopCountdown();
            return;
        }
        stopCountdown();
        countdownSeconds = 3;
        countdownTask = SchedulerUtil.runGlobalTimer(plugin, this::tickCountdown, 1L, 20L);
    }

    private void tickCountdown() {
        boolean shouldComplete = false;
        synchronized (this) {
            if (completed) {
                stopCountdown();
                return;
            }
            if (countdownSeconds <= 0) {
                stopCountdown();
                shouldComplete = true;
            } else {
                int sec = countdownSeconds--;
                SchedulerUtil.runPlayer(plugin, player1,
                        () -> player1.playSound(player1.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.5f));
                SchedulerUtil.runPlayer(plugin, player2,
                        () -> player2.playSound(player2.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.5f));
                Runnable updateIcon = () -> {
                    if (!completed) {
                        inventory.setItem(49, createGuiItem(Material.NETHER_STAR,
                                "&a&lTrade ta " + sec + "s...", "&7Takan nakhor!"));
                    }
                };
                if (SchedulerUtil.isFolia()) {
                    SchedulerUtil.runPlayer(plugin, player1, updateIcon);
                } else {
                    updateIcon.run();
                }
            }
        }
        if (shouldComplete) {
            if (SchedulerUtil.isFolia()) {
                // On Folia, hop across player1's region -> player2's region so neither
                // thread ever touches the other player's inventory cross-region.
                SchedulerUtil.runPlayer(plugin, player1, this::completeTradeFoliaStep1);
            } else {
                completeTrade();
            }
        }
    }

    /** Folia step 1 (player1's region): verify & deduct player1's diamonds, then hop to player2. */
    private void completeTradeFoliaStep1() {
        final int[] split1 = new int[2];
        final boolean p1Deducted;
        final int offer1;
        synchronized (this) {
            if (completed) return;
            if (player1 == null || player2 == null || !player1.isOnline() || !player2.isOnline()) {
                cancelTrade(Messages.get("trade.cancelled-disconnect"));
                return;
            }
            offer1 = p1Diamonds;
            if (offer1 > 0) {
                if (!plugin.getAuctionManager().hasPlayerFunds(player1, offer1, CurrencyType.DIAMOND)
                        || !plugin.getAuctionManager().deductPlayerFunds(player1, offer1, CurrencyType.DIAMOND, split1)) {
                    cancelTrade(Messages.get("trade.cancelled-funds"));
                    return;
                }
                p1Deducted = true;
            } else {
                p1Deducted = false;
            }
        }
        SchedulerUtil.runPlayer(plugin, player2, () -> completeTradeFoliaStep2(offer1, split1, p1Deducted));
    }

    /** Folia step 2 (player2's region): verify & deduct player2's diamonds, commit or rollback player1. */
    private void completeTradeFoliaStep2(int offer1, int[] split1, boolean p1Deducted) {
        final int[] split2 = new int[2];
        final int offer2;
        final List<ItemStack> p1Items;
        final List<ItemStack> p2Items;
        synchronized (this) {
            if (completed) {
                if (p1Deducted) {
                    SchedulerUtil.runPlayer(plugin, player1, () ->
                            plugin.getAuctionManager().refundPlayerFunds(player1, offer1, CurrencyType.DIAMOND, split1));
                }
                return;
            }
            if (player1 == null || player2 == null || !player1.isOnline() || !player2.isOnline()) {
                if (p1Deducted) {
                    SchedulerUtil.runPlayer(plugin, player1, () ->
                            plugin.getAuctionManager().refundPlayerFunds(player1, offer1, CurrencyType.DIAMOND, split1));
                }
                cancelTrade(Messages.get("trade.cancelled-disconnect"));
                return;
            }
            offer2 = p2Diamonds;
            if (offer2 > 0) {
                if (!plugin.getAuctionManager().hasPlayerFunds(player2, offer2, CurrencyType.DIAMOND)
                        || !plugin.getAuctionManager().deductPlayerFunds(player2, offer2, CurrencyType.DIAMOND, split2)) {
                    if (p1Deducted) {
                        SchedulerUtil.runPlayer(plugin, player1, () ->
                                plugin.getAuctionManager().refundPlayerFunds(player1, offer1, CurrencyType.DIAMOND, split1));
                    }
                    cancelTrade(Messages.get("trade.cancelled-funds"));
                    return;
                }
            }

            // Both sides deducted safely on their own region threads -> commit!
            completed = true;
            stopCountdown();

            if (offer1 > 0) {
                plugin.getAuctionManager().getAccount(player2.getUniqueId()).addDiamonds(offer1);
            }
            if (offer2 > 0) {
                plugin.getAuctionManager().getAccount(player1.getUniqueId()).addDiamonds(offer2);
            }
            p1Items = collectSlots(P1_SLOTS);
            p2Items = collectSlots(P2_SLOTS);
            deliverSafely(player2, p1Items);
            TextUtil.playSound(player2, "ENTITY_PLAYER_LEVELUP");
            Messages.send(player2, "trade.completed", "%player%", player1.getName());
            player2.closeInventory();
        }

        SchedulerUtil.runPlayer(plugin, player1, () -> {
            deliverSafely(player1, p2Items);
            TextUtil.playSound(player1, "ENTITY_PLAYER_LEVELUP");
            Messages.send(player1, "trade.completed", "%player%", player2.getName());
            player1.closeInventory();
        });
        manager.endSession(this);
        SchedulerUtil.runAsync(plugin, () -> plugin.getAuctionManager().save());
    }

    private synchronized void completeTrade() {
        if (completed) return;
        if (player1 == null || player2 == null || !player1.isOnline() || !player2.isOnline()) {
            cancelTrade(Messages.get("trade.cancelled-disconnect"));
            return;
        }

        // Deduct both sides first with exact source splits; rollback p1 if p2 fails.
        int[] split1 = new int[2];
        int[] split2 = new int[2];
        boolean p1Deducted = false;
        boolean p2Deducted = false;
        try {
            if (!plugin.getAuctionManager().hasPlayerFunds(player1, p1Diamonds, CurrencyType.DIAMOND)
                    || !plugin.getAuctionManager().hasPlayerFunds(player2, p2Diamonds, CurrencyType.DIAMOND)) {
                cancelTrade(Messages.get("trade.cancelled-funds"));
                return;
            }

            if (p1Diamonds > 0) {
                if (!plugin.getAuctionManager().deductPlayerFunds(player1, p1Diamonds, CurrencyType.DIAMOND, split1)) {
                    cancelTrade(Messages.get("trade.cancelled-transfer"));
                    return;
                }
                p1Deducted = true;
            }
            if (p2Diamonds > 0) {
                if (!plugin.getAuctionManager().deductPlayerFunds(player2, p2Diamonds, CurrencyType.DIAMOND, split2)) {
                    plugin.getAuctionManager().refundPlayerFunds(player1, p1Diamonds, CurrencyType.DIAMOND, split1);
                    p1Deducted = false;
                    cancelTrade(Messages.get("trade.cancelled-transfer"));
                    return;
                }
                p2Deducted = true;
            }
        } catch (Throwable t) {
            if (p1Deducted) {
                plugin.getAuctionManager().refundPlayerFunds(player1, p1Diamonds, CurrencyType.DIAMOND, split1);
            }
            if (p2Deducted) {
                plugin.getAuctionManager().refundPlayerFunds(player2, p2Diamonds, CurrencyType.DIAMOND, split2);
            }
            // Folia can reject cross-region inventory access; cancel safely.
            cancelTrade(Messages.get("trade.cancelled-transfer"));
            return;
        }

        // Committed from here: no more clicks may change the offer.
        completed = true;
        stopCountdown();

        if (p1Diamonds > 0) {
            plugin.getAuctionManager().getAccount(player2.getUniqueId()).addDiamonds(p1Diamonds);
        }
        if (p2Diamonds > 0) {
            plugin.getAuctionManager().getAccount(player1.getUniqueId()).addDiamonds(p2Diamonds);
        }

        List<ItemStack> p1Items = collectSlots(P1_SLOTS);
        List<ItemStack> p2Items = collectSlots(P2_SLOTS);
        deliverSafely(player2, p1Items);
        deliverSafely(player1, p2Items);

        SchedulerUtil.runPlayer(plugin, player1, () -> {
            player1.playSound(player1.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.5f);
            Messages.send(player1, "trade.completed", "%player%", player2.getName());
            player1.closeInventory();
        });
        SchedulerUtil.runPlayer(plugin, player2, () -> {
            player2.playSound(player2.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.5f);
            Messages.send(player2, "trade.completed", "%player%", player1.getName());
            player2.closeInventory();
        });

        manager.endSession(this);
        SchedulerUtil.runAsync(plugin, () -> plugin.getAuctionManager().save());
    }

    private List<ItemStack> collectSlots(Set<Integer> slots) {
        List<ItemStack> items = new ArrayList<>();
        for (int slot : slots) {
            ItemStack is = inventory.getItem(slot);
            if (is != null && !is.getType().isAir()) {
                items.add(is);
                inventory.setItem(slot, null);
            }
        }
        return items;
    }

    /** Delivers to the inventory; if that is impossible, the claim box keeps the item. */
    private void deliverSafely(Player player, List<ItemStack> items) {
        if (player == null) return;
        for (ItemStack is : items) {
            if (!player.isOnline()) {
                plugin.getAuctionManager().getAccount(player.getUniqueId()).addExpiredItem(is);
                continue;
            }
            try {
                plugin.getAuctionManager().giveOrClaim(player, is);
            } catch (Throwable t) {
                plugin.getAuctionManager().getAccount(player.getUniqueId()).addExpiredItem(is);
            }
        }
    }

    public synchronized void cancelTrade(String reason) {
        if (completed) return;
        completed = true;

        stopCountdown();

        returnItems(player1, P1_SLOTS);
        returnItems(player2, P2_SLOTS);

        SchedulerUtil.runPlayer(plugin, player1, () -> {
            TextUtil.send(player1, reason);
            player1.closeInventory();
        });
        SchedulerUtil.runPlayer(plugin, player2, () -> {
            TextUtil.send(player2, reason);
            player2.closeInventory();
        });

        manager.endSession(this);
    }

    /** Returns slots to a player on their own region thread, falling back to the claim box when offline. */
    private void returnItems(Player player, Set<Integer> slots) {
        List<ItemStack> toReturn = collectSlots(slots);
        if (player == null || toReturn.isEmpty()) return;
        if (!player.isOnline()) {
            for (ItemStack is : toReturn) {
                plugin.getAuctionManager().getAccount(player.getUniqueId()).addExpiredItem(is);
            }
            return;
        }
        SchedulerUtil.runPlayer(plugin, player, () -> deliverSafely(player, toReturn));
    }

    public void handleClose(InventoryCloseEvent event) {
        if (!completed) {
            cancelTrade(Messages.get("trade.cancelled-closed"));
        }
    }

    public boolean involves(Player player) {
        return player.getUniqueId().equals(player1.getUniqueId()) || player.getUniqueId().equals(player2.getUniqueId());
    }

    private ItemStack createGuiItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(TextUtil.colorize(name));
            if (lore.length > 0) {
                List<String> list = new ArrayList<>();
                for (String l : lore) list.add(TextUtil.colorize(l));
                meta.setLore(list);
            }
            item.setItemMeta(meta);
        }
        return item;
    }
}
