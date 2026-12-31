package com.diamondhouse.hooks;

import com.diamondhouse.DiamondHouse;
import org.bukkit.Bukkit;

/**
 * Registers the PlaceholderAPI expansion when PlaceholderAPI is installed.
 * A missing PlaceholderAPI is not an error: the plugin runs without placeholders.
 */
public final class PlaceholderHook {

    private static DiamondHouseExpansion expansion;

    private PlaceholderHook() {}

    public static void register(DiamondHouse plugin) {
        if (expansion != null) return;
        if (Bukkit.getPluginManager() == null
                || Bukkit.getPluginManager().getPlugin("PlaceholderAPI") == null) {
            return;
        }
        try {
            expansion = new DiamondHouseExpansion(plugin);
            expansion.register();
            plugin.getLogger().info("Registered " + expansion.getIdentifier()
                    + " PlaceholderAPI expansion (v" + expansion.getVersion() + ").");
        } catch (Throwable t) {
            expansion = null;
            plugin.getLogger().warning("Could not register the PlaceholderAPI expansion: " + t.getMessage());
        }
    }

    public static void unregister() {
        if (expansion == null) return;
        try {
            expansion.unregister();
        } catch (Throwable ignored) {
            // PlaceholderAPI already disabled/absent.
        }
        expansion = null;
    }

    public static boolean isRegistered() {
        return expansion != null;
    }
}
