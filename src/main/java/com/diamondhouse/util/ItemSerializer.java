package com.diamondhouse.util;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 100% Lossless ItemStack serialization to/from Base64 preserving all NBT,
 * CustomModelData, PDC tags, trims, skull textures, and enchants.
 */
public final class ItemSerializer {

    private ItemSerializer() {}

    public static String toBase64(ItemStack item) {
        if (item == null) return "";
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("i", item);
            return Base64.getEncoder().encodeToString(yaml.saveToString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return "";
        }
    }

    public static ItemStack fromBase64(String base64) {
        if (base64 == null || base64.trim().isEmpty()) return null;
        try {
            String yamlStr = new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(yamlStr);
            return yaml.getItemStack("i");
        } catch (Exception e) {
            return null;
        }
    }
}
