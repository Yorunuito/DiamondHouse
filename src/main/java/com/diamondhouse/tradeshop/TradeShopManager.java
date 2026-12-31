package com.diamondhouse.tradeshop;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.Messages;
import com.diamondhouse.model.CurrencyType;
import com.diamondhouse.model.TransactionRecord;
import com.diamondhouse.util.SchedulerUtil;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.Chest;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TradeShop chest sign trading powered by DiamondHouse with command & sign creation.
 */
public class TradeShopManager implements Listener {

    private final DiamondHouse plugin;
    private final File dataFile;
    private YamlConfiguration config;
    private final Map<String, TradeShop> shops = new ConcurrentHashMap<>();
    /** Container block key -> the player who placed it (prevents foreign-chest shops). */
    private final Map<String, UUID> containerOwners = new ConcurrentHashMap<>();

    public static class TradeShop {
        public String id;
        public UUID ownerUuid;
        public String ownerName;
        public Location signLoc;
        public Location chestLoc;
        public int priceDiamonds;
        public int amount;
        public ItemStack template;

        public TradeShop(String id, UUID ownerUuid, String ownerName, Location signLoc, Location chestLoc, int priceDiamonds, int amount) {
            this(id, ownerUuid, ownerName, signLoc, chestLoc, priceDiamonds, amount, null);
        }

        public TradeShop(String id, UUID ownerUuid, String ownerName, Location signLoc, Location chestLoc, int priceDiamonds, int amount, ItemStack template) {
            this.id = id;
            this.ownerUuid = ownerUuid;
            this.ownerName = ownerName;
            this.signLoc = signLoc;
            this.chestLoc = chestLoc;
            this.priceDiamonds = priceDiamonds;
            this.amount = amount;
            this.template = template != null ? singleClone(template) : null;
        }
    }

    private static ItemStack singleClone(ItemStack item) {
        ItemStack copy = item.clone();
        copy.setAmount(1);
        return copy;
    }

    private static ItemStack findFirstItem(Block chestBlock) {
        if (chestBlock == null || !(chestBlock.getState() instanceof Container container)) return null;
        Inventory inv = container.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack is = inv.getItem(i);
            if (is != null && !is.getType().isAir()) {
                return singleClone(is);
            }
        }
        return null;
    }

    public TradeShopManager(DiamondHouse plugin) {
        this.plugin = plugin;
        this.dataFile = new File(plugin.getDataFolder(), "data/tradeshops.yml");
        loadShops();
    }

    private void loadShops() {
        if (!dataFile.exists()) return;
        config = YamlConfiguration.loadConfiguration(dataFile);
        var sec = config.getConfigurationSection("shops");
        if (sec == null) return;

        for (String key : sec.getKeys(false)) {
            try {
                UUID owner = UUID.fromString(sec.getString(key + ".owner"));
                String name = sec.getString(key + ".owner-name", "Player");
                Location signLoc = sec.getLocation(key + ".sign");
                Location chestLoc = sec.getLocation(key + ".chest");
                int price = sec.getInt(key + ".price", 1);
                int amount = sec.getInt(key + ".amount", 1);
                ItemStack template = sec.getItemStack(key + ".template");
                if (signLoc != null && chestLoc != null
                        && signLoc.getWorld() != null && chestLoc.getWorld() != null) {
                    shops.put(key, new TradeShop(key, owner, name, signLoc, chestLoc, price, amount, template));
                }
            } catch (Exception e) {
                plugin.getLogger().warning("Load tradeshop nashod " + key + ": " + e.getMessage());
            }
        }

        for (String entry : config.getStringList("container-owners")) {
            int split = entry.indexOf('=');
            if (split <= 0) continue;
            try {
                containerOwners.put(entry.substring(0, split),
                        UUID.fromString(entry.substring(split + 1)));
            } catch (Exception ignored) {
            }
        }
    }

    public synchronized void saveShops() {
        if (config == null) config = new YamlConfiguration();
        config.set("shops", null);
        for (TradeShop s : shops.values()) {
            String path = "shops." + s.id;
            config.set(path + ".owner", s.ownerUuid.toString());
            config.set(path + ".owner-name", s.ownerName);
            config.set(path + ".sign", s.signLoc);
            config.set(path + ".chest", s.chestLoc);
            config.set(path + ".price", s.priceDiamonds);
            config.set(path + ".amount", s.amount);
            config.set(path + ".template", s.template);
        }
        List<String> owners = new ArrayList<>();
        for (Map.Entry<String, UUID> entry : containerOwners.entrySet()) {
            owners.add(entry.getKey() + "=" + entry.getValue());
        }
        config.set("container-owners", owners);
        try {
            dataFile.getParentFile().mkdirs();
            File tempFile = new File(dataFile.getParentFile(), "tradeshops.yml.tmp");
            config.save(tempFile);
            try {
                Files.move(tempFile.toPath(), dataFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempFile.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Save tradeshop nashod: " + e.getMessage());
        }
    }

    public void createShopByCommand(Player player, int price, int amount) {
        if (!player.hasPermission("diamondhouse.tradeshop.create")
                && !player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "tradeshop.no-permission");
            return;
        }
        if (plugin.getAuctionManager().isPlayerBanned(player.getUniqueId())) {
            Messages.send(player, "tradeshop.banned");
            return;
        }
        if (price <= 0) {
            Messages.send(player, "tradeshop.invalid-price");
            return;
        }
        if (amount <= 0) amount = 1;

        Block target = player.getTargetBlockExact(5);
        if (target == null) {
            Messages.send(player, "tradeshop.look-at-chest");
            return;
        }

        Block chestBlock = null;
        Block signBlock = null;

        if (target.getState() instanceof Container) {
            chestBlock = target;
            signBlock = findOrCreateSign(player, chestBlock);
        } else if (target.getState() instanceof Sign) {
            signBlock = target;
            chestBlock = getAttachedContainer(signBlock);
        }

        if (chestBlock == null || signBlock == null) {
            Messages.send(player, "tradeshop.sign-place-failed");
            return;
        }

        TradeShop existing = getShopAtChest(chestBlock.getLocation());
        if (!canRegisterChest(player, chestBlock, existing)) {
            return;
        }

        String id = (existing != null) ? existing.id : UUID.randomUUID().toString().substring(0, 8);
        ItemStack lockedTemplate = findFirstItem(chestBlock);
        TradeShop shop = new TradeShop(id, player.getUniqueId(), player.getName(),
                signBlock.getLocation(), chestBlock.getLocation(), price, amount, lockedTemplate);
        shops.put(id, shop);
        recordContainerOwner(chestBlock, player.getUniqueId());
        saveShops();

        // Write Sign (front side, waxed so players cannot silently edit the back/front text)
        if (signBlock.getState() instanceof Sign sign) {
            writeShopSign(sign, amount, price, player.getName());
            sign.update(true);
        }

        Messages.send(player, "tradeshop.created", "%price%", price, "%amount%", amount);
        Messages.send(player, "tradeshop.created-hint");
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.5f);
    }

    public void removeShopByCommand(Player player) {
        Block target = player.getTargetBlockExact(5);
        if (target == null) {
            Messages.send(player, "tradeshop.look-at-chest");
            return;
        }
        TradeShop shop = getShopAtSign(target.getLocation());
        if (shop == null) shop = getShopAtChest(target.getLocation());
        if (shop == null) {
            Messages.send(player, "tradeshop.not-found");
            return;
        }
        if (!shop.ownerUuid.equals(player.getUniqueId()) && !player.hasPermission("diamondhouse.admin")) {
            Messages.send(player, "tradeshop.not-owner");
            return;
        }
        shops.remove(shop.id);
        saveShops();
        clearSign(shop);
        Messages.send(player, "tradeshop.removed");
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.0f, 1.0f);
    }

    /** Writes a shop sign's front side cleanly and waxes it (1.20+). */
    private void writeShopSign(Sign sign, int amount, int price, String ownerName) {
        try {
            org.bukkit.block.sign.SignSide front = sign.getSide(org.bukkit.block.sign.Side.FRONT);
            front.setLine(0, TextUtil.colorize("&b&l[TRADE SHOP]"));
            front.setLine(1, TextUtil.colorize("&fMeghdar: &e" + amount));
            front.setLine(2, TextUtil.colorize("&b" + price + " ♦ diamond"));
            front.setLine(3, TextUtil.colorize("&7" + ownerName));
            sign.setWaxed(true);
        } catch (Throwable ignored) {
            sign.setLine(0, TextUtil.colorize("&b&l[TRADE SHOP]"));
            sign.setLine(1, TextUtil.colorize("&fMeghdar: &e" + amount));
            sign.setLine(2, TextUtil.colorize("&b" + price + " ♦ diamond"));
            sign.setLine(3, TextUtil.colorize("&7" + ownerName));
        }
    }

    /** Clears the shop sign text so a removed shop cannot be mistaken for a live one. */
    private void clearSign(TradeShop shop) {
        if (shop == null || shop.signLoc == null) return;
        if (shop.signLoc.getBlock().getState() instanceof Sign sign) {
            try {
                org.bukkit.block.sign.SignSide front = sign.getSide(org.bukkit.block.sign.Side.FRONT);
                front.setLine(0, "");
                front.setLine(1, "");
                front.setLine(2, "");
                front.setLine(3, "");
                sign.setWaxed(false);
            } catch (Throwable ignored) {
                sign.setLine(0, "");
                sign.setLine(1, "");
                sign.setLine(2, "");
                sign.setLine(3, "");
            }
            sign.update(true);
        }
    }

    private Block findOrCreateSign(Player player, Block chestBlock) {
        // 1. Check existing adjacent signs
        for (BlockFace face : new BlockFace[]{BlockFace.UP, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block rel = chestBlock.getRelative(face);
            if (rel.getState() instanceof Sign) return rel;
        }

        // 2. Try wall sign facing player
        BlockFace facing = getPlayerFacing(player).getOppositeFace();
        Block side = chestBlock.getRelative(facing);
        if (side.getType().isAir()) {
            side.setType(Material.OAK_WALL_SIGN);
            if (side.getBlockData() instanceof WallSign wallSign) {
                wallSign.setFacing(facing);
                side.setBlockData(wallSign);
            }
            return side;
        }

        // 3. Try standing sign on top
        Block top = chestBlock.getRelative(BlockFace.UP);
        if (top.getType().isAir()) {
            top.setType(Material.OAK_SIGN);
            return top;
        }

        // 4. Try any adjacent side
        for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block rel = chestBlock.getRelative(face);
            if (rel.getType().isAir()) {
                rel.setType(Material.OAK_WALL_SIGN);
                if (rel.getBlockData() instanceof WallSign wallSign) {
                    wallSign.setFacing(face);
                    rel.setBlockData(wallSign);
                }
                return rel;
            }
        }
        return null;
    }

    private BlockFace getPlayerFacing(Player player) {
        float yaw = player.getLocation().getYaw();
        yaw = (yaw % 360 + 360) % 360;
        if (yaw >= 45 && yaw < 135) return BlockFace.WEST;
        if (yaw >= 135 && yaw < 225) return BlockFace.NORTH;
        if (yaw >= 225 && yaw < 315) return BlockFace.EAST;
        return BlockFace.SOUTH;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        String line0 = event.getLine(0);
        if (line0 == null) return;
        String clean0 = ChatColor.stripColor(line0).trim().toLowerCase();

        if (clean0.equals("[trade]") || clean0.equals("[shop]") || clean0.equals("[tradeshop]") || clean0.equals("[diamondshop]")) {
            Player player = event.getPlayer();
            if (!player.hasPermission("diamondhouse.tradeshop.create")
                    && !player.hasPermission("diamondhouse.admin")) {
                event.setCancelled(true);
                Messages.send(player, "tradeshop.no-permission");
                return;
            }
            if (plugin.getAuctionManager().isPlayerBanned(player.getUniqueId())) {
                event.setCancelled(true);
                Messages.send(player, "tradeshop.banned");
                return;
            }

            Block signBlock = event.getBlock();
            Block chestBlock = getAttachedContainer(signBlock);

            if (chestBlock == null) {
                event.setCancelled(true);
                Messages.send(player, "tradeshop.sign-on-chest");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                return;
            }

            // Never let a player register somebody else's container.
            TradeShop existing = getShopAtChest(chestBlock.getLocation());
            if (!canRegisterChest(player, chestBlock, existing)) {
                event.setCancelled(true);
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                return;
            }

            int amount = parsePositiveInt(event.getLine(1));
            int price = parsePositiveInt(event.getLine(2));
            if (amount <= 0 || price <= 0) {
                event.setCancelled(true);
                Messages.send(player, "tradeshop.invalid-sign-numbers");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                return;
            }

            // Reuse the id when re-editing the same shop instead of leaking a duplicate.
            String id = existing != null ? existing.id : UUID.randomUUID().toString().substring(0, 8);
            ItemStack lockedTemplate = findFirstItem(chestBlock);
            TradeShop shop = new TradeShop(id, player.getUniqueId(), player.getName(),
                    signBlock.getLocation(), chestBlock.getLocation(), price, amount, lockedTemplate);
            shops.put(id, shop);
            recordContainerOwner(chestBlock, player.getUniqueId());
            saveShops();

            // Format Sign Text (front side + wax on next tick after event applies)
            event.setLine(0, TextUtil.colorize("&b&l[TRADE SHOP]"));
            event.setLine(1, TextUtil.colorize("&fMeghdar: &e" + amount));
            event.setLine(2, TextUtil.colorize("&b" + price + " ♦ diamond"));
            event.setLine(3, TextUtil.colorize("&7" + player.getName()));
            SchedulerUtil.runLocation(plugin, signBlock.getLocation(), () -> {
                if (signBlock.getState() instanceof Sign s) {
                    try {
                        s.setWaxed(true);
                        s.update(true);
                    } catch (Throwable ignored) {}
                }
            });

            Messages.send(player, "tradeshop.created", "%price%", price, "%amount%", amount);
            Messages.send(player, "tradeshop.created-hint");
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.5f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSignInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        if (block == null || !(block.getState() instanceof Sign)) return;

        TradeShop shop = getShopAtSign(block.getLocation());
        if (shop == null) return;

        Player buyer = event.getPlayer();
        event.setCancelled(true);

        // If owner: open chest
        if (buyer.getUniqueId().equals(shop.ownerUuid)) {
            if (shop.chestLoc.getBlock().getState() instanceof Container container) {
                buyer.openInventory(container.getInventory());
                TextUtil.playSound(buyer, "BLOCK_CHEST_OPEN");
            }
            return;
        }

        // Execute Purchase
        buyFromShop(buyer, shop);
    }

    /** Parses a strict positive integer from a sign line; returns -1 on invalid input or overflow. */
    private static int parsePositiveInt(String raw) {
        if (raw == null) return -1;
        String clean = ChatColor.stripColor(raw).trim();
        if (clean.isEmpty() || !clean.matches("[0-9]+")) return -1;
        try {
            int val = Integer.parseInt(clean);
            return val > 0 ? val : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void buyFromShop(Player buyer, TradeShop shop) {
        if (shop.priceDiamonds <= 0 || shop.amount <= 0) {
            Messages.send(buyer, "tradeshop.invalid-config");
            return;
        }
        Block chestBlock = shop.chestLoc.getBlock();
        if (!(chestBlock.getState() instanceof Container container)) {
            Messages.send(buyer, "tradeshop.chest-missing");
            return;
        }
        if (plugin.getAuctionManager().isPlayerBanned(buyer.getUniqueId())) {
            Messages.send(buyer, "tradeshop.banned");
            return;
        }

        Inventory inv = container.getInventory();
        ItemStack template = shop.template != null ? shop.template.clone() : null;
        if (template == null) {
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack is = inv.getItem(i);
                if (is != null && !is.getType().isAir()) {
                    template = singleClone(is);
                    // Lock to the first stocked item so unrelated drops in slot 0 cannot be sold later.
                    shop.template = template.clone();
                    SchedulerUtil.runAsync(plugin, this::saveShops);
                    break;
                }
            }
        }

        if (template == null) {
            TextUtil.send(buyer, com.diamondhouse.config.Messages.get("tradeshop.empty"));
            TextUtil.playSound(buyer, "ENTITY_VILLAGER_NO");
            return;
        }

        int available = 0;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack is = inv.getItem(i);
            if (is != null && is.isSimilar(template)) available += is.getAmount();
        }

        if (available < shop.amount) {
            TextUtil.send(buyer, com.diamondhouse.config.Messages.get("tradeshop.low-stock", "%available%", available));
            TextUtil.playSound(buyer, "ENTITY_VILLAGER_NO");
            return;
        }

        // Charge through the configured payment mode (bank first in HYBRID).
        int[] split = new int[2];
        if (!plugin.getAuctionManager().hasPlayerFunds(buyer, shop.priceDiamonds, CurrencyType.DIAMOND)
                || !plugin.getAuctionManager().deductPlayerFunds(
                        buyer, shop.priceDiamonds, CurrencyType.DIAMOND, split)) {
            Messages.send(buyer, "tradeshop.insufficient-funds", "%price%", shop.priceDiamonds);
            TextUtil.playSound(buyer, "ENTITY_VILLAGER_NO");
            return;
        }

        // Remove exactly the advertised amount, writing each slot back explicitly.
        int needed = shop.amount;
        List<ItemStack> removed = new ArrayList<>();
        for (int i = 0; i < inv.getSize() && needed > 0; i++) {
            ItemStack is = inv.getItem(i);
            if (is == null || !is.isSimilar(template)) continue;
            int take = Math.min(is.getAmount(), needed);
            ItemStack part = is.clone();
            part.setAmount(take);
            removed.add(part);
            if (is.getAmount() <= take) {
                inv.setItem(i, null);
            } else {
                is.setAmount(is.getAmount() - take);
                inv.setItem(i, is);
            }
            needed -= take;
        }

        if (needed > 0) {
            // Stock changed between the check and removal: restore and refund.
            restoreItems(inv, removed);
            plugin.getAuctionManager().refundPlayerFunds(
                    buyer, shop.priceDiamonds, CurrencyType.DIAMOND, split);
            Messages.send(buyer, "tradeshop.empty");
            TextUtil.playSound(buyer, "ENTITY_VILLAGER_NO");
            return;
        }

        // Atomic SQL settlement so a crash after item delivery cannot lose the owner's payment.
        TransactionRecord saleTx = new TransactionRecord(0, System.currentTimeMillis(),
                "TRADE_SHOP_SALE", null, shop.ownerUuid, shop.ownerName,
                buyer.getUniqueId(), buyer.getName(), template.getType().name(),
                shop.amount, shop.priceDiamonds, CurrencyType.DIAMOND, 0);
        if (!plugin.getAuctionManager().settleTradeShopSale(shop.ownerUuid, shop.priceDiamonds, saleTx)) {
            restoreItems(inv, removed);
            plugin.getAuctionManager().refundPlayerFunds(
                    buyer, shop.priceDiamonds, CurrencyType.DIAMOND, split);
            Messages.send(buyer, "tradeshop.failed");
            TextUtil.playSound(buyer, "ENTITY_VILLAGER_NO");
            return;
        }

        for (ItemStack is : removed) {
            plugin.getAuctionManager().giveOrClaim(buyer, is);
        }

        String itemName = formatItemName(template.getType());
        Messages.send(buyer, "tradeshop.bought", "%amount%", shop.amount, "%item%", itemName, "%price%", shop.priceDiamonds);
        buyer.playSound(buyer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.6f);

        Player owner = Bukkit.getPlayer(shop.ownerUuid);
        if (owner != null && owner.isOnline()) {
            final int fAmount = shop.amount;
            final int fPrice = shop.priceDiamonds;
            final String fBuyer = buyer.getName();
            SchedulerUtil.runPlayer(plugin, owner, () -> {
                Messages.send(owner, "tradeshop.sold", "%buyer%", fBuyer, "%amount%", fAmount,
                        "%item%", itemName, "%price%", fPrice);
                TextUtil.playSound(owner, "ENTITY_EXPERIENCE_ORB_PICKUP");
            });
        }
    }

    private void restoreItems(Inventory inventory, List<ItemStack> items) {
        for (ItemStack is : items) {
            var left = inventory.addItem(is);
            for (ItemStack rem : left.values()) {
                Location loc = inventory.getLocation();
                if (loc != null && loc.getWorld() != null) {
                    loc.getWorld().dropItemNaturally(loc, rem);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Player player = event.getPlayer();

        TradeShop signShop = getShopAtSign(block.getLocation());
        if (signShop != null) {
            if (!player.getUniqueId().equals(signShop.ownerUuid) && !player.hasPermission("diamondhouse.admin")) {
                event.setCancelled(true);
                Messages.send(player, "tradeshop.cannot-break-sign");
                return;
            }
            shops.remove(signShop.id);
            saveShops();
            Messages.send(player, "tradeshop.sign-removed");
            return;
        }

        TradeShop chestShop = getShopAtChest(block.getLocation());
        if (chestShop != null) {
            if (!player.getUniqueId().equals(chestShop.ownerUuid) && !player.hasPermission("diamondhouse.admin")) {
                event.setCancelled(true);
                Messages.send(player, "tradeshop.cannot-break-chest");
                return;
            }
            shops.remove(chestShop.id);
            forgetContainerOwner(block);
            saveShops();
            clearSign(chestShop);
            Messages.send(player, "tradeshop.chest-removed");
            return;
        }

        // A plain (non-shop) container: just forget who placed it (async to protect TPS).
        if (block.getState() instanceof Container && containerOwners.remove(blockKey(block)) != null) {
            SchedulerUtil.runAsync(plugin, this::saveShops);
        }
    }

    /** Protects shop containers from hoppers and hopper minecarts stealing stock. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHopperMove(InventoryMoveItemEvent event) {
        Location src = event.getSource().getLocation();
        if (src != null && getShopAtChest(src) != null) {
            event.setCancelled(true);
        }
    }

    /** Protects shop chests and signs from entity explosions (TNT/creeper/etc.). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isProtectedBlock);
    }

    /** Protects shop chests and signs from block explosions (beds/respawn anchors). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isProtectedBlock);
    }

    /** Protects shop chests and signs from piston push. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block block : event.getBlocks()) {
            if (isProtectedBlock(block)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    /** Protects shop chests and signs from piston pull. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block block : event.getBlocks()) {
            if (isProtectedBlock(block)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    private boolean isProtectedBlock(Block block) {
        if (block == null) return false;
        Location loc = block.getLocation();
        return getShopAtSign(loc) != null || getShopAtChest(loc) != null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChestOpen(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        if (block == null || !(block.getState() instanceof Container)) return;

        TradeShop shop = getShopAtChest(block.getLocation());
        if (shop != null) {
            Player player = event.getPlayer();
            if (!player.getUniqueId().equals(shop.ownerUuid) && !player.hasPermission("diamondhouse.admin")) {
                event.setCancelled(true);
                Messages.send(player, "tradeshop.chest-locked", "%owner%", shop.ownerName);
                TextUtil.playSound(player, "ENTITY_VILLAGER_NO");
            }
        }
    }

    private Block getAttachedContainer(Block signBlock) {
        if (signBlock.getBlockData() instanceof WallSign wallSign) {
            Block attached = signBlock.getRelative(wallSign.getFacing().getOppositeFace());
            if (attached.getState() instanceof Container) return attached;
        }
        for (BlockFace face : new BlockFace[]{BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block rel = signBlock.getRelative(face);
            if (rel.getState() instanceof Container) return rel;
        }
        return null;
    }

    public TradeShop getShopAtSign(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        for (TradeShop s : shops.values()) {
            if (s.signLoc != null && sameBlock(s.signLoc, loc)) return s;
        }
        return null;
    }

    public TradeShop getShopAtChest(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        Block block = loc.getBlock();
        for (TradeShop s : shops.values()) {
            if (s.chestLoc == null || s.chestLoc.getWorld() == null) continue;
            if (sameBlock(s.chestLoc, loc)) return s;
            // A double chest is one container: protect/recognise both halves.
            if (isConnectedChestHalf(block, s.chestLoc)) return s;
        }
        return null;
    }

    private String blockKey(Block block) {
        return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    /** Records the placer of a container (only claims connected halves that are unowned or already theirs). */
    private void recordContainerOwner(Block block, UUID owner) {
        if (block == null || owner == null) return;
        containerOwners.put(blockKey(block), owner);
        if (block.getBlockData() instanceof Chest chest && chest.getType() != Chest.Type.SINGLE) {
            for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
                Block relative = block.getRelative(face);
                if (relative.getBlockData() instanceof Chest other
                        && other.getType() != Chest.Type.SINGLE
                        && other.getFacing() == chest.getFacing()) {
                    // Never overwrite another player's existing container half.
                    containerOwners.putIfAbsent(blockKey(relative), owner);
                }
            }
        }
    }

    private void forgetContainerOwner(Block block) {
        if (block == null) return;
        containerOwners.remove(blockKey(block));
        if (block.getBlockData() instanceof Chest chest && chest.getType() != Chest.Type.SINGLE) {
            for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
                Block relative = block.getRelative(face);
                if (relative.getBlockData() instanceof Chest other
                        && other.getType() != Chest.Type.SINGLE
                        && other.getFacing() == chest.getFacing()) {
                    containerOwners.remove(blockKey(relative));
                }
            }
        }
    }

    /**
     * A player may register a container they placed (or one they already own).
     * Containers placed before this plugin was installed require an admin.
     */
    private boolean canRegisterChest(Player player, Block chestBlock, TradeShop existing) {
        if (player.hasPermission("diamondhouse.admin")) return true;
        if (existing != null) {
            if (!existing.ownerUuid.equals(player.getUniqueId())) {
                Messages.send(player, "tradeshop.chest-already-owned", "%owner%", existing.ownerName);
                return false;
            }
            return true;
        }
        UUID owner = containerOwners.get(blockKey(chestBlock));
        if (owner == null) {
            Messages.send(player, "tradeshop.chest-not-yours");
            return false;
        }
        if (!owner.equals(player.getUniqueId())) {
            Messages.send(player, "tradeshop.chest-other-player");
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onContainerPlace(BlockPlaceEvent event) {
        Block placed = event.getBlockPlaced();
        if (!(placed.getState() instanceof Container)) return;

        // Prevent attaching a second chest to another player's registered shop chest.
        if (placed.getBlockData() instanceof Chest chest && chest.getType() != Chest.Type.SINGLE) {
            TradeShop adjacentShop = getShopAtChest(placed.getLocation());
            if (adjacentShop != null
                    && !adjacentShop.ownerUuid.equals(event.getPlayer().getUniqueId())
                    && !event.getPlayer().hasPermission("diamondhouse.admin")) {
                event.setCancelled(true);
                Messages.send(event.getPlayer(), "tradeshop.cannot-attach-chest");
                return;
            }
        }

        recordContainerOwner(placed, event.getPlayer().getUniqueId());
        SchedulerUtil.runAsync(plugin, this::saveShops);
    }

    private boolean sameBlock(Location a, Location b) {
        return a != null && b != null && a.getWorld() != null && b.getWorld() != null
                && a.getWorld().equals(b.getWorld())
                && a.getBlockX() == b.getBlockX()
                && a.getBlockY() == b.getBlockY()
                && a.getBlockZ() == b.getBlockZ();
    }

    /** True when {@code block} is the other half of the registered shop chest. */
    private boolean isConnectedChestHalf(Block block, Location shopChest) {
        if (!(block.getBlockData() instanceof Chest chest) || chest.getType() == Chest.Type.SINGLE) {
            return false;
        }
        for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block relative = block.getRelative(face);
            if (relative.getBlockData() instanceof Chest other
                    && other.getType() != Chest.Type.SINGLE
                    && other.getFacing() == chest.getFacing()
                    && sameBlock(shopChest, relative.getLocation())) {
                return true;
            }
        }
        return false;
    }

    private String formatItemName(Material mat) {
        String[] parts = mat.name().toLowerCase().split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (!p.isEmpty()) sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1)).append(" ");
        }
        return sb.toString().trim();
    }
}
