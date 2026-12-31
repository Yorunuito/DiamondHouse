package com.diamondhouse.hooks;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;

/**
 * Soft dependency hook for EssentialsX checking AFK or muted states.
 */
public final class EssentialsHook {

    private static boolean enabled = false;
    private static Object essentialsInstance = null;
    private static Method getUserMethod = null;

    private EssentialsHook() {}

    public static void init() {
        Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
        if (ess == null) {
            enabled = false;
            return;
        }

        try {
            essentialsInstance = ess;
            getUserMethod = ess.getClass().getMethod("getUser", Player.class);
            enabled = true;
        } catch (Throwable ignored) {
            enabled = false;
        }
    }

    public static boolean isAFK(Player player) {
        if (!enabled || essentialsInstance == null || player == null) return false;
        try {
            Object user = getUserMethod.invoke(essentialsInstance, player);
            if (user != null) {
                Method isAfk = user.getClass().getMethod("isAfk");
                return (boolean) isAfk.invoke(user);
            }
        } catch (Exception ignored) {}
        return false;
    }
}
