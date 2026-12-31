package com.diamondhouse.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.function.Consumer;

/**
 * Universal scheduler wrapper for Paper, Folia, and Spigot with unit-test safety.
 * ponytail: Reflection-based Folia detection avoids hard compile-time binding while supporting Folia 1.20+.
 */
public final class SchedulerUtil {

    private static final boolean IS_FOLIA;
    private static Object globalRegionScheduler;
    private static Object regionScheduler;
    private static Object asyncScheduler;

    static {
        boolean folia = false;
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            folia = true;
            Method getGlobal = Bukkit.class.getMethod("getGlobalRegionScheduler");
            globalRegionScheduler = getGlobal.invoke(null);
            Method getRegion = Bukkit.class.getMethod("getRegionScheduler");
            regionScheduler = getRegion.invoke(null);
            Method getAsync = Bukkit.class.getMethod("getAsyncScheduler");
            asyncScheduler = getAsync.invoke(null);
        } catch (Throwable ignored) {
            folia = false;
            globalRegionScheduler = null;
            regionScheduler = null;
            asyncScheduler = null;
        }
        IS_FOLIA = folia;
    }

    private SchedulerUtil() {}

    public static boolean isFolia() {
        return IS_FOLIA;
    }

    public static void runGlobal(Plugin plugin, Runnable task) {
        if (Bukkit.getServer() == null || Bukkit.getScheduler() == null) {
            task.run();
            return;
        }
        if (IS_FOLIA && globalRegionScheduler != null) {
            try {
                Method run = globalRegionScheduler.getClass().getMethod("run", Plugin.class, Consumer.class);
                run.invoke(globalRegionScheduler, plugin, (Consumer<Object>) o -> task.run());
                return;
            } catch (Throwable ignored) {}
        }
        try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (Throwable t) {
            // Plugin disabling or no scheduler: run inline so work is not lost.
            task.run();
        }
    }

    /**
     * Schedules a repeating global task and returns a handle that can be passed
     * to {@link #cancelTask(Object)} (BukkitTask on Paper/Spigot, ScheduledTask on
     * Folia, or null when no scheduler is available).
     */
    public static Object runGlobalTimer(Plugin plugin, Runnable task, long delayTicks, long periodTicks) {
        if (Bukkit.getServer() == null || Bukkit.getScheduler() == null) {
            return null;
        }
        // Folia strictly requires initialDelayTicks >= 1 and periodTicks >= 1.
        long safeDelay = Math.max(1L, delayTicks);
        long safePeriod = Math.max(1L, periodTicks);
        if (IS_FOLIA && globalRegionScheduler != null) {
            try {
                Method runAtFixedRate = globalRegionScheduler.getClass().getMethod(
                        "runAtFixedRate", Plugin.class, Consumer.class, long.class, long.class);
                return runAtFixedRate.invoke(globalRegionScheduler, plugin, (Consumer<Object>) o -> task.run(), safeDelay, safePeriod);
            } catch (Throwable ignored) {}
        }
        try {
            return Bukkit.getScheduler().runTaskTimer(plugin, task, safeDelay, safePeriod);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Schedules a task on the region thread owning {@code location} (Folia-safe block access). */
    public static void runLocation(Plugin plugin, Location location, Runnable task) {
        if (location == null || Bukkit.getServer() == null || Bukkit.getScheduler() == null) {
            task.run();
            return;
        }
        if (IS_FOLIA && regionScheduler != null) {
            try {
                Method run = regionScheduler.getClass().getMethod(
                        "run", Plugin.class, Location.class, Consumer.class);
                run.invoke(regionScheduler, plugin, location, (Consumer<Object>) o -> task.run());
                return;
            } catch (Throwable ignored) {}
        }
        try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (Throwable t) {
            task.run();
        }
    }

    /** Cancels a task previously returned by {@link #runGlobalTimer}. Safe on null/foreign handles. */
    public static void cancelTask(Object handle) {
        if (handle == null) return;
        try {
            Method cancel = handle.getClass().getMethod("cancel");
            cancel.invoke(handle);
        } catch (Throwable ignored) {
            // Already-cancelled or unknown handle type — nothing to do
        }
    }

    public static void runPlayer(Plugin plugin, Player player, Runnable task) {
        if (Bukkit.getServer() == null || Bukkit.getScheduler() == null) {
            task.run();
            return;
        }
        if (IS_FOLIA) {
            try {
                Method getScheduler = player.getClass().getMethod("getScheduler");
                Object entityScheduler = getScheduler.invoke(player);
                Method run = entityScheduler.getClass().getMethod("run", Plugin.class, Consumer.class, Runnable.class);
                run.invoke(entityScheduler, plugin, (Consumer<Object>) o -> task.run(), null);
                return;
            } catch (Throwable ignored) {}
        }
        try {
            Bukkit.getScheduler().runTask(plugin, task);
        } catch (Throwable t) {
            task.run();
        }
    }

    public static void runAsync(Plugin plugin, Runnable task) {
        if (Bukkit.getServer() == null || Bukkit.getScheduler() == null) {
            task.run();
            return;
        }
        if (IS_FOLIA && asyncScheduler != null) {
            try {
                Method runNow = asyncScheduler.getClass().getMethod("runNow", Plugin.class, Consumer.class);
                runNow.invoke(asyncScheduler, plugin, (Consumer<Object>) o -> task.run());
                return;
            } catch (Throwable ignored) {}
        }
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, task);
        } catch (Throwable t) {
            task.run();
        }
    }
}
