package com.diamondhouse.hooks;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import com.diamondhouse.DiamondHouse;

/**
 * Registers DiamondHouse as the server's Vault economy provider (diamond-backed)
 * when no other economy is installed. This exposes the diamond balance to
 * Vault-aware plugins; it does not create a second currency.
 */
public final class VaultHook {

    private static VaultEconomyProvider registeredProvider = null;

    private VaultHook() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static synchronized void init(Plugin plugin) {
        shutdown();
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
            return;
        }

        try {
            Class<?> ecoClass = Class.forName("net.milkbowl.vault.economy.Economy");
            RegisteredServiceProvider<?> rsp = Bukkit.getServicesManager().getRegistration(ecoClass);

            // Only become the server economy when none exists and the hook is
            // enabled. Never hijack another economy plugin.
            if (rsp == null && plugin instanceof DiamondHouse dh
                    && dh.getPluginConfig().isHookVault()) {
                VaultEconomyProvider provider = new VaultEconomyProvider(dh);
                Bukkit.getServicesManager().register((Class) ecoClass, provider, plugin, ServicePriority.Highest);
                registeredProvider = provider;
                plugin.getLogger().info("Registered DiamondHouse as the Vault Economy provider.");
            }
        } catch (Throwable ignored) {
        }
    }

    /** Removes DiamondHouse's own Vault provider (disable / reload with hooks off). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static synchronized void shutdown() {
        if (registeredProvider != null) {
            try {
                Class<?> ecoClass = Class.forName("net.milkbowl.vault.economy.Economy");
                Bukkit.getServicesManager().unregister((Class) ecoClass, registeredProvider);
            } catch (Throwable ignored) {
            }
            registeredProvider = null;
        }
    }
}
