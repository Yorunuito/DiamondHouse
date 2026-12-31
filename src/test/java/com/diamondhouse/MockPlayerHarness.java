package com.diamondhouse;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.lang.reflect.Proxy;
import java.util.*;

/**
 * Lightweight, zero-dependency Mock Player and Inventory harness for robust testing.
 */
public final class MockPlayerHarness {

    /** Every mock player ever created, so Bukkit.getPlayer(uuid) can resolve them. */
    private static final java.util.concurrent.ConcurrentHashMap<UUID, Player> REGISTRY =
            new java.util.concurrent.ConcurrentHashMap<>();

    static Player lookup(UUID uuid) {
        return uuid == null ? null : REGISTRY.get(uuid);
    }

    /** Captured chat messages per player, for assertions on player-visible text. */
    private static final java.util.concurrent.ConcurrentHashMap<UUID, List<String>> MESSAGES =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Every message this mock player has been sent (colour codes stripped). */
    public static List<String> messagesOf(UUID uuid) {
        List<String> list = MESSAGES.get(uuid);
        if (list == null) return List.of();
        synchronized (list) {
            return new ArrayList<>(list);
        }
    }

    public static class TestInventoryState {
        private final ItemStack[] contents = new ItemStack[36];

        public synchronized ItemStack[] getContents() {
            ItemStack[] copy = new ItemStack[contents.length];
            for (int i = 0; i < contents.length; i++) {
                copy[i] = contents[i] != null ? contents[i].clone() : null;
            }
            return copy;
        }

        public synchronized void setContents(ItemStack[] newContents) {
            for (int i = 0; i < contents.length; i++) {
                contents[i] = (newContents != null && i < newContents.length && newContents[i] != null) ?
                        newContents[i].clone() : null;
            }
        }

        public synchronized HashMap<Integer, ItemStack> addItem(ItemStack... items) {
            HashMap<Integer, ItemStack> leftover = new HashMap<>();
            if (items == null) return leftover;

            for (int itemIndex = 0; itemIndex < items.length; itemIndex++) {
                ItemStack item = items[itemIndex];
                if (item == null || item.getAmount() <= 0) continue;

                int toAdd = item.getAmount();

                // 1. Stack into existing slots
                for (int i = 0; i < contents.length && toAdd > 0; i++) {
                    ItemStack slot = contents[i];
                    if (slot != null && slot.getType() == item.getType()) {
                        int maxStack = slot.getType().getMaxStackSize();
                        int space = maxStack - slot.getAmount();
                        if (space > 0) {
                            int add = Math.min(space, toAdd);
                            slot.setAmount(slot.getAmount() + add);
                            toAdd -= add;
                        }
                    }
                }

                // 2. Add into empty slots
                for (int i = 0; i < contents.length && toAdd > 0; i++) {
                    if (contents[i] == null) {
                        int maxStack = item.getType().getMaxStackSize();
                        int add = Math.min(maxStack, toAdd);
                        ItemStack newSlot = item.clone();
                        newSlot.setAmount(add);
                        contents[i] = newSlot;
                        toAdd -= add;
                    }
                }

                if (toAdd > 0) {
                    ItemStack left = item.clone();
                    left.setAmount(toAdd);
                    leftover.put(itemIndex, left);
                }
            }
            return leftover;
        }

        public synchronized boolean contains(Material mat) {
            for (ItemStack is : contents) {
                if (is != null && is.getType() == mat && is.getAmount() > 0) return true;
            }
            return false;
        }

        public synchronized int count(Material mat) {
            int total = 0;
            for (ItemStack is : contents) {
                if (is != null && is.getType() == mat) total += is.getAmount();
            }
            return total;
        }
    }

    public static Player createPlayer(UUID uuid, String name) {
        TestInventoryState invState = new TestInventoryState();
        List<String> messages = Collections.synchronizedList(new ArrayList<>());
        Set<String> permissions = new HashSet<>(Arrays.asList("diamondhouse.use", "diamondhouse.sell"));

        World mockWorld = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("dropItemNaturally")) return null;
                    return null;
                }
        );

        Location mockLocation = new Location(mockWorld, 0, 64, 0);

        PlayerInventory mockInventory = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[]{PlayerInventory.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getStorageContents":
                        case "getContents":
                            return invState.getContents();
                        case "setStorageContents":
                        case "setContents":
                            invState.setContents((ItemStack[]) args[0]);
                            return null;
                        case "addItem":
                            return invState.addItem((ItemStack[]) args[0]);
                        case "contains":
                            if (args[0] instanceof Material m) return invState.contains(m);
                            return false;
                        case "getItemInMainHand":
                            return invState.getContents()[0] != null ? invState.getContents()[0] : new ItemStack(Material.AIR);
                        case "setItemInMainHand":
                            ItemStack[] c = invState.getContents();
                            c[0] = (ItemStack) args[0];
                            invState.setContents(c);
                            return null;
                        default:
                            return null;
                    }
                }
        );

        Player player = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getUniqueId": return uuid;
                        case "getName":
                        case "getDisplayName": return name;
                        case "getInventory": return mockInventory;
                        case "sendMessage":
                            if (args != null && args.length > 0 && args[0] != null) {
                                messages.add(args[0].toString());
                            }
                            return null;
                        case "hasPermission":
                            return permissions.contains(args[0].toString()) || permissions.contains("diamondhouse.admin");
                        case "getEffectivePermissions":
                            return Collections.emptySet();
                        case "isOnline": return true;
                        case "getLocation": return mockLocation;
                        case "getWorld": return mockWorld;
                        case "playSound": return null;
                        case "closeInventory": return null;
                        case "openInventory": return null;
                        case "hashCode": return uuid.hashCode();
                        case "equals":
                            if (args[0] instanceof Player other) {
                                return uuid.equals(other.getUniqueId());
                            }
                            return false;
                        default:
                            return null;
                    }
                }
        );
        MESSAGES.put(uuid, messages);
        REGISTRY.put(uuid, player);
        return player;
    }
}
