package com.diamondhouse;

import com.diamondhouse.api.DiamondHouseAPI;
import com.diamondhouse.api.DiamondHouseApiImpl;
import com.diamondhouse.command.DiamondHouseCommand;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.gui.GuiManager;
import com.diamondhouse.hooks.LuckPermsHook;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.storage.StorageManager;
import com.diamondhouse.util.SchedulerUtil;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

public class DiamondHouse extends JavaPlugin {

    private static DiamondHouseAPI api;

    private PluginConfig pluginConfig;
    private StorageManager storageManager;
    private AuctionManager auctionManager;
    private GuiManager guiManager;
    private com.diamondhouse.autosell.AutoSellManager autoSellManager;
    private DiamondHouseCommand commandHandler;
    private com.diamondhouse.tradeshop.TradeShopManager tradeShopManager;
    private com.diamondhouse.trade.RemoteTradeManager remoteTradeManager;

    // Periodic task handles so /dh reload can reschedule them with new intervals.
    private Object expirationTask;
    private Object autoSaveTask;
    private Object crossServerTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        com.diamondhouse.config.Messages.init(this);

        this.pluginConfig = new PluginConfig(this);
        com.diamondhouse.economy.DiamondEconomy.setConfiguredDiamondsPerBlock(pluginConfig.getDiamondsPerBlock());
        com.diamondhouse.util.TextUtil.setDiamondsPerBlock(pluginConfig.getDiamondsPerBlock());
        this.storageManager = new StorageManager(this);
        this.auctionManager = new AuctionManager(this, storageManager, pluginConfig);
        this.autoSellManager = new com.diamondhouse.autosell.AutoSellManager(this);
        // Created before the GUI so the GUI's chat-sell flow can reuse the exact
        // command validation, fee and inventory-removal logic.
        this.commandHandler = new DiamondHouseCommand(this);
        this.guiManager = new GuiManager(this);
        this.tradeShopManager = new com.diamondhouse.tradeshop.TradeShopManager(this);
        this.remoteTradeManager = new com.diamondhouse.trade.RemoteTradeManager(this);

        // Load data
        auctionManager.load();

        // Public API for other plugins (Bukkit ServicesManager + static accessor)
        DiamondHouse.api = new DiamondHouseApiImpl(auctionManager, pluginConfig, getDescription().getVersion());
        getServer().getServicesManager().register(DiamondHouseAPI.class, api, this, ServicePriority.Normal);

        // Register GUI & Feature listeners
        getServer().getPluginManager().registerEvents(guiManager, this);
        getServer().getPluginManager().registerEvents(tradeShopManager, this);
        getServer().getPluginManager().registerEvents(remoteTradeManager, this);

        // Initialize Soft-Hooks (each gated by its hooks.* config toggle)
        if (pluginConfig.isHookVault()) {
            com.diamondhouse.hooks.VaultHook.init(this);
        }
        if (pluginConfig.isHookPlaceholderApi()) {
            com.diamondhouse.hooks.PlaceholderHook.register(this);
        }
        if (pluginConfig.isHookEssentials()) {
            com.diamondhouse.hooks.EssentialsHook.init();
        }
        LuckPermsHook.setEnabled(pluginConfig.isHookLuckPerms());

        // Register Standalone Commands (/dh is an alias in plugin.yml)
        registerCommand("diamondhouse", commandHandler);
        registerCommand("auctionhouse", commandHandler);
        registerCommand("ah", commandHandler);
        registerCommand("sell", commandHandler);
        registerCommand("deposit", commandHandler);
        registerCommand("withdraw", commandHandler);
        registerCommand("balance", commandHandler);
        registerCommand("bal", commandHandler);
        registerCommand("pay", commandHandler);
        registerCommand("trade", commandHandler);
        registerCommand("tradeshop", commandHandler);

        // Periodic expiration / auto-save / cross-server sync timers
        scheduleTasks();

        getLogger().info("DiamondHouse v" + getDescription().getVersion() + " successfully enabled on " +
                (SchedulerUtil.isFolia() ? "Folia" : "Paper/Spigot") + "!");
    }

    @Override
    public void onDisable() {
        cancelTasks();
        // Return any open trade items before the schedulers die.
        if (remoteTradeManager != null) {
            remoteTradeManager.shutdown();
        }
        if (guiManager != null) {
            guiManager.shutdownAutoSell();
        }
        com.diamondhouse.hooks.PlaceholderHook.unregister();
        com.diamondhouse.hooks.VaultHook.shutdown();

        getServer().getServicesManager().unregisterAll(this);
        api = null;
        if (auctionManager != null) {
            auctionManager.save(true);
            auctionManager.shutdownDatabase();
        }
        if (tradeShopManager != null) {
            tradeShopManager.saveShops();
        }
        getLogger().info("DiamondHouse disabled and all auction data saved.");
    }

    /**
     * Convenience accessor for the registered {@link DiamondHouseAPI}.
     * @return the live API instance, or null while DiamondHouse is disabled
     */
    public static DiamondHouseAPI getAPI() {
        return api;
    }

    /**
     * (Re)schedules the background timers from the current configuration:
     * expiration sweep, auto-save, and the cross-server sync heartbeat.
     */
    private void scheduleTasks() {
        cancelTasks();

        long expireTicks = Math.max(20L, pluginConfig.getExpirationCheckIntervalSeconds() * 20L);
        expirationTask = SchedulerUtil.runGlobalTimer(this,
                () -> auctionManager.checkExpirations(), expireTicks, expireTicks);

        long saveTicks = Math.max(20L, pluginConfig.getAutoSaveIntervalMinutes() * 60L * 20L);
        autoSaveTask = SchedulerUtil.runGlobalTimer(this,
                () -> SchedulerUtil.runAsync(this, () -> auctionManager.save()), saveTicks, saveTicks);

        // Polling a shared database only makes sense for a network backend; a
        // single-server SQLite installation must not reload its whole market
        // every few seconds.
        boolean networkBackend = "MYSQL".equalsIgnoreCase(
                getConfig().getString("database.type", "SQLITE").trim());
        if (pluginConfig.isCrossServerSyncEnabled() && networkBackend) {
            long syncTicks = Math.max(20L, pluginConfig.getCrossServerSyncIntervalSeconds() * 20L);
            crossServerTask = SchedulerUtil.runGlobalTimer(this,
                    () -> SchedulerUtil.runAsync(this, () -> auctionManager.syncFromDatabase()), syncTicks, syncTicks);
        }
    }

    private void cancelTasks() {
        SchedulerUtil.cancelTask(expirationTask);
        SchedulerUtil.cancelTask(autoSaveTask);
        SchedulerUtil.cancelTask(crossServerTask);
        expirationTask = null;
        autoSaveTask = null;
        crossServerTask = null;
    }

    public void reload() {
        // Flush pending changes first so load() cannot discard anything unsaved.
        if (auctionManager != null) {
            auctionManager.save(true);
        }

        reloadConfig();
        com.diamondhouse.config.Messages.reload();
        if (pluginConfig != null) {
            pluginConfig.load();
            com.diamondhouse.economy.DiamondEconomy.setConfiguredDiamondsPerBlock(pluginConfig.getDiamondsPerBlock());
            com.diamondhouse.util.TextUtil.setDiamondsPerBlock(pluginConfig.getDiamondsPerBlock());
        }
        if (autoSellManager != null) {
            autoSellManager.reload();
        }
        if (auctionManager != null) {
            auctionManager.reloadDatabase();
            auctionManager.load();
        }

        // Hooks and timers depend on config: re-evaluate them on every reload.
        if (pluginConfig != null) {
            if (pluginConfig.isHookVault()) {
                com.diamondhouse.hooks.VaultHook.init(this);
            } else {
                com.diamondhouse.hooks.VaultHook.shutdown();
            }
            if (pluginConfig.isHookPlaceholderApi()) {
                com.diamondhouse.hooks.PlaceholderHook.register(this);
            } else {
                com.diamondhouse.hooks.PlaceholderHook.unregister();
            }
            if (pluginConfig.isHookEssentials()) {
                com.diamondhouse.hooks.EssentialsHook.init();
            }
            LuckPermsHook.setEnabled(pluginConfig.isHookLuckPerms());
        }
        scheduleTasks();
    }

    private void registerCommand(String name, DiamondHouseCommand cmd) {
        PluginCommand command = getCommand(name);
        if (command != null) {
            command.setExecutor(cmd);
            command.setTabCompleter(cmd);
        }
    }

    public PluginConfig getPluginConfig() {
        return pluginConfig;
    }

    public StorageManager getStorageManager() {
        return storageManager;
    }

    public AuctionManager getAuctionManager() {
        return auctionManager;
    }

    public GuiManager getGuiManager() {
        return guiManager;
    }

    /** The command handler, reused by GUI flows so validation/fees are identical. */
    public DiamondHouseCommand getCommandHandler() {
        return commandHandler;
    }

    public com.diamondhouse.autosell.AutoSellManager getAutoSellManager() {
        return autoSellManager;
    }

    public com.diamondhouse.tradeshop.TradeShopManager getTradeShopManager() {
        return tradeShopManager;
    }

    public com.diamondhouse.trade.RemoteTradeManager getRemoteTradeManager() {
        return remoteTradeManager;
    }
}
