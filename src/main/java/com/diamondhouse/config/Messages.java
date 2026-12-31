package com.diamondhouse.config;

import com.diamondhouse.util.TextUtil;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Universal Messages & Localization manager.
 * Loads all player-visible text from messages.yml with placeholder replacement
 * and color parsing, falling back to bundled defaults when a key is missing.
 */
public final class Messages {

    private static Plugin plugin;
    private static File messagesFile;
    private static FileConfiguration messagesConfig;
    private static FileConfiguration defaultsConfig;

    private Messages() {}

    public static void init(Plugin pl) {
        plugin = pl;
        messagesFile = new File(plugin.getDataFolder(), "messages.yml");
        try {
            if (!messagesFile.exists() && plugin.getDataFolder().exists()) {
                plugin.saveResource("messages.yml", false);
            }
        } catch (Throwable ignored) {}
        reload();
    }

    public static void reload() {
        if (plugin == null) return;

        // Bundled defaults always load from the plugin jar classpath
        defaultsConfig = loadClasspathDefaults();

        if (messagesFile != null && messagesFile.exists()) {
            messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
            messagesConfig.setDefaults(defaultsConfig);
        } else {
            messagesConfig = defaultsConfig;
        }
    }

    private static FileConfiguration loadClasspathDefaults() {
        try (InputStream defStream = Messages.class.getClassLoader().getResourceAsStream("messages.yml")) {
            if (defStream != null) {
                return YamlConfiguration.loadConfiguration(
                        new InputStreamReader(defStream, StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
        try (InputStream defStream = plugin.getResource("messages.yml")) {
            if (defStream != null) {
                return YamlConfiguration.loadConfiguration(
                        new InputStreamReader(defStream, StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
        return new YamlConfiguration();
    }

    /**
     * Gets a message by key, replaces placeholders, and colorizes it.
     * @param key Dotted key in messages.yml (e.g. "payments.pay-sent")
     * @param placeholders Pairs of placeholder + value, e.g. "%amount%", 50, "%player%", "Notch"
     */
    public static String get(String key, Object... placeholders) {
        String msg = null;
        if (messagesConfig != null) {
            msg = messagesConfig.getString(key);
        }
        if (msg == null && defaultsConfig != null) {
            msg = defaultsConfig.getString(key);
        }
        if (msg == null) {
            msg = ""; // Unknown key renders empty rather than leaking raw keys in game
        }

        // Auto-inject configured prefix
        String prefix = "&b[DiamondHouse] ";
        if (messagesConfig != null) {
            prefix = messagesConfig.getString("prefix", prefix);
        }
        if (msg.contains("%prefix%")) {
            msg = msg.replace("%prefix%", prefix);
        }

        if (placeholders != null && placeholders.length >= 2) {
            for (int i = 0; i + 1 < placeholders.length; i += 2) {
                msg = msg.replace(String.valueOf(placeholders[i]), String.valueOf(placeholders[i + 1]));
            }
        }

        return TextUtil.color(msg);
    }

    public static void send(CommandSender sender, String key, Object... placeholders) {
        if (sender == null) return;
        String formatted = get(key, placeholders);
        if (!formatted.trim().isEmpty()) {
            sender.sendMessage(formatted);
        }
    }

    public static boolean hasKey(String key) {
        if (messagesConfig != null && messagesConfig.contains(key)) return true;
        return defaultsConfig != null && defaultsConfig.contains(key);
    }

    /**
     * Gets a list of message lines (e.g. help pages) with prefix injection and colorization.
     */
    public static java.util.List<String> getList(String key) {
        java.util.List<String> raw = null;
        if (messagesConfig != null) raw = messagesConfig.getStringList(key);
        if ((raw == null || raw.isEmpty()) && defaultsConfig != null) {
            raw = defaultsConfig.getStringList(key);
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) return out;
        String prefix = (messagesConfig != null) ? messagesConfig.getString("prefix", "&b[DiamondHouse] ") : "&b[DiamondHouse] ";
        for (String line : raw) {
            if (line == null) continue;
            out.add(TextUtil.color(line.replace("%prefix%", prefix)));
        }
        return out;
    }
}
