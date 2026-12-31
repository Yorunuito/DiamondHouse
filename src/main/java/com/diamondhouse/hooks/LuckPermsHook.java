package com.diamondhouse.hooks;

import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;

import java.util.Set;

/**
 * Handles dynamic LuckPerms and Bukkit permission queries for limits and progressive taxes.
 */
public final class LuckPermsHook {

    /** Honour hooks.luckperms: when false, every query falls back to defaults. */
    private static volatile boolean enabled = true;

    private LuckPermsHook() {}

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static int getMaxSlots(Player player, int defaultLimit) {
        if (!enabled || player == null) return defaultLimit;
        if (player.hasPermission("diamondhouse.admin")) return 100;

        Set<PermissionAttachmentInfo> perms = player.getEffectivePermissions();
        if (perms == null) return defaultLimit;

        int highest = defaultLimit;
        for (PermissionAttachmentInfo perm : perms) {
            // Negated nodes (value=false) must not grant a limit.
            if (perm == null || perm.getPermission() == null || !perm.getValue()) continue;
            String p = perm.getPermission().toLowerCase();
            if (p.startsWith("diamondhouse.max.")) {
                try {
                    int val = Integer.parseInt(p.substring("diamondhouse.max.".length()));
                    if (val > highest) {
                        highest = val;
                    }
                } catch (NumberFormatException ignored) {}
            }
        }
        return highest;
    }

    public static double getPlayerTaxRate(Player player, double defaultTax) {
        if (!enabled || player == null) return defaultTax;
        if (player.hasPermission("diamondhouse.admin") || player.hasPermission("diamondhouse.tax.0")) {
            return 0.0;
        }

        Set<PermissionAttachmentInfo> perms = player.getEffectivePermissions();
        if (perms == null) return defaultTax;

        double lowestTax = defaultTax;
        for (PermissionAttachmentInfo perm : perms) {
            // Negated nodes (value=false) must not grant a tax discount.
            if (perm == null || perm.getPermission() == null || !perm.getValue()) continue;
            String p = perm.getPermission().toLowerCase();
            if (p.startsWith("diamondhouse.tax.")) {
                try {
                    double rate = Double.parseDouble(p.substring("diamondhouse.tax.".length()));
                    if (rate < lowestTax) {
                        lowestTax = rate;
                    }
                } catch (NumberFormatException ignored) {}
            }
        }
        return lowestTax;
    }

    /**
     * Resolves a tax rate for an offline seller via LuckPerms' cached/loaded API
     * (reflection-only, zero hard dependency). Falls back to {@code defaultTax}.
     */
    public static double getOfflinePlayerTaxRate(java.util.UUID uuid, double defaultTax) {
        if (!enabled || uuid == null) return defaultTax;
        try {
            Class<?> providerClass = Class.forName("net.luckperms.api.LuckPermsProvider");
            Object lp = providerClass.getMethod("get").invoke(null);
            Object userManager = lp.getClass().getMethod("getUserManager").invoke(lp);
            Object user = userManager.getClass().getMethod("getUser", java.util.UUID.class).invoke(userManager, uuid);
            if (user == null) return defaultTax;
            Object cachedData = user.getClass().getMethod("getCachedData").invoke(user);
            Object permData = cachedData.getClass().getMethod("getPermissionData").invoke(cachedData);
            java.util.Map<?, ?> permMap = (java.util.Map<?, ?>) permData.getClass().getMethod("getPermissionMap").invoke(permData);
            if (permMap == null) return defaultTax;
            if (Boolean.TRUE.equals(permMap.get("diamondhouse.admin"))
                    || Boolean.TRUE.equals(permMap.get("diamondhouse.tax.0"))) {
                return 0.0;
            }
            double lowestTax = defaultTax;
            for (java.util.Map.Entry<?, ?> entry : permMap.entrySet()) {
                if (!Boolean.TRUE.equals(entry.getValue()) || entry.getKey() == null) continue;
                String p = entry.getKey().toString().toLowerCase();
                if (p.startsWith("diamondhouse.tax.")) {
                    try {
                        double rate = Double.parseDouble(p.substring("diamondhouse.tax.".length()));
                        if (rate < lowestTax) lowestTax = rate;
                    } catch (NumberFormatException ignored) {}
                }
            }
            return lowestTax;
        } catch (Throwable ignored) {
            return defaultTax;
        }
    }

    public static boolean hasFeeBypass(Player player) {
        if (!enabled || player == null) return false;
        return player.hasPermission("diamondhouse.admin") || player.hasPermission("diamondhouse.fee.bypass");
    }
}
