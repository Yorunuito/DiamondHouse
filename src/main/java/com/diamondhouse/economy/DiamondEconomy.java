package com.diamondhouse.economy;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.HashMap;

/**
 * Handles the physical diamond economy with configurable block conversion ratios.
 * Supports exact change, inventory space checks, and lossless overflow handling.
 */
public final class DiamondEconomy {

    public static final int DEFAULT_DIAMONDS_PER_BLOCK = 9;
    public static final int DIAMONDS_PER_BLOCK = DEFAULT_DIAMONDS_PER_BLOCK;

    /** Configured ratio for the single-argument convenience methods. */
    private static volatile int configuredDiamondsPerBlock = DEFAULT_DIAMONDS_PER_BLOCK;

    private DiamondEconomy() {}

    public static void setConfiguredDiamondsPerBlock(int value) {
        configuredDiamondsPerBlock = value > 0 ? value : DEFAULT_DIAMONDS_PER_BLOCK;
    }

    public static int getConfiguredDiamondsPerBlock() {
        return configuredDiamondsPerBlock;
    }

    // =========================================================================
    // DIAMOND CURRENCY
    // =========================================================================

    public static int getBalance(Player player) {
        return getBalance(player, configuredDiamondsPerBlock);
    }

    /** Only plain diamonds/blocks count as currency; never consume custom/quest items. */
    public static boolean isPlainCurrency(ItemStack item) {
        if (item == null || item.getAmount() <= 0) return false;
        Material type = item.getType();
        if (type != Material.DIAMOND && type != Material.DIAMOND_BLOCK) return false;
        if (!item.hasItemMeta()) return true;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return true;
        return !meta.hasDisplayName()
                && !meta.hasLore()
                && !meta.hasEnchants()
                && !meta.hasCustomModelData()
                && meta.getPersistentDataContainer().isEmpty();
    }

    public static int getBalance(Player player, int diamondsPerBlock) {
        if (player == null) return 0;
        long total = 0;
        // getContents() covers storage + off-hand; armor slots can never hold currency.
        for (ItemStack item : player.getInventory().getContents()) {
            if (!isPlainCurrency(item)) continue;
            if (item.getType() == Material.DIAMOND) {
                total += item.getAmount();
            } else if (item.getType() == Material.DIAMOND_BLOCK) {
                total += (long) item.getAmount() * diamondsPerBlock;
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    public static boolean hasEnough(Player player, int amount) {
        return hasEnough(player, amount, configuredDiamondsPerBlock);
    }

    public static boolean hasEnough(Player player, int amount, int diamondsPerBlock) {
        return amount > 0 && getBalance(player, diamondsPerBlock) >= amount;
    }

    public static synchronized boolean withdraw(Player player, int amount) {
        return withdraw(player, amount, configuredDiamondsPerBlock);
    }

    public static synchronized boolean withdraw(Player player, int amount, int diamondsPerBlock) {
        if (player == null || amount <= 0 || !hasEnough(player, amount, diamondsPerBlock)) {
            return false;
        }

        int remaining = amount;
        ItemStack[] contents = player.getInventory().getStorageContents();

        // Pass 1: Deduct from raw diamonds first
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack item = contents[i];
            if (isPlainCurrency(item) && item.getType() == Material.DIAMOND) {
                int take = Math.min(item.getAmount(), remaining);
                item.setAmount(item.getAmount() - take);
                if (item.getAmount() <= 0) {
                    contents[i] = null;
                }
                remaining -= take;
            }
        }

        // Pass 2: Break diamond blocks if remaining > 0
        int changeDiamonds = 0;
        if (remaining > 0) {
            for (int i = 0; i < contents.length && remaining > 0; i++) {
                ItemStack item = contents[i];
                if (isPlainCurrency(item) && item.getType() == Material.DIAMOND_BLOCK) {
                    while (item.getAmount() > 0 && remaining > 0) {
                        item.setAmount(item.getAmount() - 1);
                        if (item.getAmount() <= 0) {
                            contents[i] = null;
                        }

                        if (remaining <= diamondsPerBlock) {
                            changeDiamonds += (diamondsPerBlock - remaining);
                            remaining = 0;
                            break;
                        } else {
                            remaining -= diamondsPerBlock;
                        }
                    }
                }
            }
        }

        player.getInventory().setStorageContents(contents);

        // Pass 3: the off-hand slot (counted by getBalance, so it must be spendable too)
        if (remaining > 0) {
            ItemStack off = player.getInventory().getItemInOffHand();
            if (isPlainCurrency(off) && off.getType() == Material.DIAMOND) {
                int take = Math.min(off.getAmount(), remaining);
                off.setAmount(off.getAmount() - take);
                player.getInventory().setItemInOffHand(off.getAmount() > 0 ? off : new ItemStack(Material.AIR));
                remaining -= take;
            }
            if (remaining > 0 && isPlainCurrency(off) && off.getType() == Material.DIAMOND_BLOCK) {
                while (off.getAmount() > 0 && remaining > 0) {
                    off.setAmount(off.getAmount() - 1);
                    if (remaining <= diamondsPerBlock) {
                        changeDiamonds += (diamondsPerBlock - remaining);
                        remaining = 0;
                    } else {
                        remaining -= diamondsPerBlock;
                    }
                }
                player.getInventory().setItemInOffHand(off.getAmount() > 0 ? off : new ItemStack(Material.AIR));
            }
        }

        if (changeDiamonds > 0) {
            giveChunkedOrDrop(player, Material.DIAMOND, changeDiamonds);
        }

        return remaining == 0;
    }

    public static int deposit(Player player, int amount) {
        return deposit(player, amount, configuredDiamondsPerBlock);
    }

    public static int deposit(Player player, int amount, int diamondsPerBlock) {
        if (player == null || amount <= 0) return 0;

        int blocks = amount / diamondsPerBlock;
        int singles = amount % diamondsPerBlock;
        int failedDiamonds = 0;

        if (blocks > 0) {
            int maxStack = Math.max(1, Material.DIAMOND_BLOCK.getMaxStackSize());
            int remainingBlocks = blocks;
            while (remainingBlocks > 0) {
                int chunk = Math.min(maxStack, remainingBlocks);
                HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(
                        new ItemStack(Material.DIAMOND_BLOCK, chunk));
                for (ItemStack left : leftover.values()) {
                    failedDiamonds += left.getAmount() * diamondsPerBlock;
                }
                remainingBlocks -= chunk;
            }
        }

        if (singles > 0) {
            int maxStack = Math.max(1, Material.DIAMOND.getMaxStackSize());
            int remainingSingles = singles;
            while (remainingSingles > 0) {
                int chunk = Math.min(maxStack, remainingSingles);
                HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(
                        new ItemStack(Material.DIAMOND, chunk));
                for (ItemStack left : leftover.values()) {
                    failedDiamonds += left.getAmount();
                }
                remainingSingles -= chunk;
            }
        }

        return failedDiamonds;
    }

    /** Gives an arbitrary count split into legal ItemStack chunks, dropping overflow. */
    public static void giveChunkedOrDrop(Player player, Material material, int amount) {
        if (player == null || material == null || amount <= 0) return;
        int maxStack = Math.max(1, material.getMaxStackSize());
        int remaining = amount;
        while (remaining > 0) {
            int chunk = Math.min(maxStack, remaining);
            giveOrDrop(player, new ItemStack(material, chunk));
            remaining -= chunk;
        }
    }

    public static void giveOrDrop(Player player, ItemStack item) {
        if (player == null || item == null || item.getAmount() <= 0) return;
        HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(item);
        if (!leftover.isEmpty()) {
            for (ItemStack drop : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
        }
    }
}
