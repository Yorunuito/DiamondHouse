package com.diamondhouse.util;

import net.md_5.bungee.api.ChatColor;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text formatting, color support (legacy + hex), and sound helpers.
 */
public final class TextUtil {

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");
    private static volatile int diamondsPerBlock = 9;

    private TextUtil() {}

    /** Configured denomination used by the single-argument formatDiamonds helpers. */
    public static void setDiamondsPerBlock(int value) {
        diamondsPerBlock = value > 0 ? value : 9;
    }

    public static String color(String message) {
        if (message == null || message.isEmpty()) return "";
        Matcher matcher = HEX_PATTERN.matcher(message);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String hex = matcher.group(1);
            matcher.appendReplacement(sb, ChatColor.of("#" + hex).toString());
        }
        matcher.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }

    public static List<String> color(List<String> lines) {
        if (lines == null) return new ArrayList<>();
        List<String> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            result.add(color(line));
        }
        return result;
    }

    public static String formatDiamonds(int amount) {
        return formatDiamonds(amount, diamondsPerBlock);
    }

    public static String formatDiamonds(int amount, int diamondsPerBlock) {
        if (diamondsPerBlock <= 0) diamondsPerBlock = 9;
        int blocks = amount / diamondsPerBlock;
        int singles = amount % diamondsPerBlock;
        if (blocks > 0 && singles > 0) {
            return amount + " Diamonds (" + blocks + "x Block + " + singles + "x Diamond)";
        } else if (blocks > 0) {
            return amount + " Diamonds (" + blocks + "x Block)";
        } else {
            return amount + " Diamonds";
        }
    }

    /**
     * Removes legacy (&a / §a) and hex (&#RRGGBB) color codes so raw text can be
     * matched (e.g. search) without hitting invisible formatting characters.
     */
    public static String strip(String message) {
        if (message == null || message.isEmpty()) return "";
        return message
                .replaceAll("(?i)§[0-9A-FK-ORX]", "")
                .replaceAll("(?i)§x(§[0-9A-F]){6}", "")
                .replaceAll("(?i)&#[0-9A-F]{6}", "")
                .replaceAll("(?i)&[0-9A-FK-OR]", "");
    }

    public static String formatDuration(long millis) {
        if (millis <= 0) return "Monteghi";
        long seconds = millis / 1000;
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;

        if (days > 0) {
            return days + "d " + hours + "h " + minutes + "m";
        } else if (hours > 0) {
            return hours + "h " + minutes + "m " + secs + "s";
        } else if (minutes > 0) {
            return minutes + "m " + secs + "s";
        } else {
            return secs + "s";
        }
    }

    public static void playSound(Player player, String soundName) {
        if (player == null || soundName == null || soundName.isEmpty()) return;
        String upper = soundName.toUpperCase(Locale.ROOT).trim();
        if (upper.isEmpty() || upper.equals("NONE")) return;
        try {
            Sound sound = resolveSound(upper);
            if (sound != null) {
                player.playSound(player.getLocation(), sound, 1.0f, 1.0f);
            }
        } catch (Throwable ignored) {
            // Sound not present in current MC version
        }
    }

    /**
     * Resolves a Bukkit sound name across MC 1.20.4 – 26.4.
     * Prefers {@link Registry#SOUNDS} (non-deprecated in 1.21.3+ / 26.x) and falls
     * back to {@link Sound#valueOf(String)} for older enum-based builds.
     */
    @SuppressWarnings("removal")
    public static Sound resolveSound(String soundName) {
        if (soundName == null || soundName.isBlank()) return null;
        String trimmed = soundName.trim();
        if (trimmed.equalsIgnoreCase("NONE")) return null;
        try {
            String keyStr = trimmed.toLowerCase(Locale.ROOT).replace('_', '.');
            NamespacedKey key = NamespacedKey.minecraft(keyStr);
            if (Registry.SOUNDS != null) {
                Sound fromRegistry = Registry.SOUNDS.get(key);
                if (fromRegistry != null) return fromRegistry;
            }
        } catch (Throwable ignored) {}
        try {
            return Sound.valueOf(trimmed.toUpperCase(Locale.ROOT));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String colorize(String message) {
        return color(message);
    }

    public static void send(Player player, String message) {
        if (player != null && message != null) {
            player.sendMessage(color(message));
        }
    }
}
