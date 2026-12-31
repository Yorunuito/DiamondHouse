package com.diamondhouse;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * Creates lightweight mock Plugin and Server instances for isolated tests.
 */
public final class TestPluginHarness {

    /** Every event dispatched through the mocked PluginManager (API event tests). */
    private static final java.util.List<org.bukkit.event.Event> CAPTURED_EVENTS =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    /** When true, callEvent marks every Cancellable event as cancelled. */
    private static volatile boolean cancelEvents = false;

    public static java.util.List<org.bukkit.event.Event> getCapturedEvents() {
        return CAPTURED_EVENTS;
    }

    public static void setCancelEvents(boolean value) {
        cancelEvents = value;
    }

    public static void resetCapturedEvents() {
        CAPTURED_EVENTS.clear();
    }

    public static void setupMockServer() {
        if (Bukkit.getServer() != null) return;

        UnsafeValues mockUnsafe = (UnsafeValues) Proxy.newProxyInstance(
                UnsafeValues.class.getClassLoader(),
                new Class<?>[]{UnsafeValues.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getDataVersion")) return 3700;
                    if (method.getName().equals("getMaterial")) {
                        if (args != null && args.length > 0 && args[0] != null) {
                            String name = args[0].toString();
                            try {
                                return Material.valueOf(name);
                            } catch (IllegalArgumentException e) {
                                return Material.matchMaterial(name);
                            }
                        }
                    }
                    return null;
                }
        );

        ItemFactory mockItemFactory = (ItemFactory) Proxy.newProxyInstance(
                ItemFactory.class.getClassLoader(),
                new Class<?>[]{ItemFactory.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("equals")) {
                        return Objects.equals(args[0], args[1]);
                    }
                    if (method.getName().equals("ensureServerConversions")) {
                        return args != null && args.length > 0 ? args[0] : null;
                    }
                    return null;
                }
        );

        // Minimal PluginManager: records dispatched events and can veto them,
        // so API events and their cancellation paths are testable.
        org.bukkit.plugin.PluginManager mockPluginManager = (org.bukkit.plugin.PluginManager) Proxy.newProxyInstance(
                org.bukkit.plugin.PluginManager.class.getClassLoader(),
                new Class<?>[]{org.bukkit.plugin.PluginManager.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "callEvent":
                            if (args != null && args.length > 0 && args[0] instanceof org.bukkit.event.Event ev) {
                                CAPTURED_EVENTS.add(ev);
                                if (cancelEvents && ev instanceof org.bukkit.event.Cancellable c) {
                                    c.setCancelled(true);
                                }
                            }
                            return null;
                        case "isPluginEnabled": return false;
                        case "getPlugin": return null;
                        default: return null;
                    }
                }
        );

        Server mockServer = (Server) Proxy.newProxyInstance(
                Server.class.getClassLoader(),
                new Class<?>[]{Server.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getUnsafe": return mockUnsafe;
                        case "getItemFactory": return mockItemFactory;
                        case "getLogger": return Logger.getLogger("Minecraft");
                        case "getName": return "MockServer";
                        case "getVersion": return "1.20.4";
                        case "getBukkitVersion": return "1.20.4-R0.1-SNAPSHOT";
                        case "getPluginManager": return mockPluginManager;
                        // Lets production code resolve online players (seller/winner lookups)
                        case "getPlayer":
                            if (args != null && args.length > 0 && args[0] instanceof java.util.UUID id) {
                                return MockPlayerHarness.lookup(id);
                            }
                            return null;
                        default: return null;
                    }
                }
        );

        Bukkit.setServer(mockServer);
    }

    public static Plugin createMockPlugin(File dataFolder) {
        setupMockServer();

        if (!dataFolder.exists()) {
            dataFolder.mkdirs();
        }

        YamlConfiguration config = new YamlConfiguration();
        config.set("database.type", "YAML");
        config.set("economy.diamonds-per-block", 9);
        config.set("economy.currency-name", "Diamonds");
        config.set("economy.currency-symbol", "♦");
        config.set("economy.sales-tax-percent", 0.0);
        config.set("economy.min-bin-price", 1);
        config.set("economy.max-bin-price", 1000000);
        config.set("economy.min-bid-price", 1);
        config.set("economy.max-bid-price", 1000000);
        config.set("economy.bid-increase-percent", 25.0);
        config.set("economy.last-bid-extra-time-seconds", 60);
        config.set("economy.auto-claim-diamonds-to-inventory", false);
        config.set("auction.default-max-listings", 10);
        config.set("auction.bin-duration-hours", 48);
        config.set("auction.bid-duration-hours", 2);
        config.set("restrictions.allow-damaged-items", true);
        config.set("restrictions.min-durability-percent", 0);
        config.set("broadcasts.on-bin-listed", false);
        config.set("broadcasts.on-bid-listed", false);

        Logger logger = Logger.getLogger("DiamondHouseTest");

        return (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(),
                new Class<?>[]{Plugin.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getDataFolder": return dataFolder;
                        case "getConfig": return config;
                        case "getLogger": return logger;
                        case "saveConfig": return null;
                        case "reloadConfig": return null;
                        case "isEnabled": return true;
                        default: return null;
                    }
                }
        );
    }
}
