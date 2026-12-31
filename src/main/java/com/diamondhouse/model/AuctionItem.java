package com.diamondhouse.model;

import com.diamondhouse.util.TextUtil;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Represents a single listing (BIN or bidding auction).
 */
public class AuctionItem {

    private final UUID id;
    private final UUID sellerUuid;
    private final String sellerName;
    private final int price;
    private final ItemStack item;
    private final long createdAt;
    private long expiresAt;
    private final boolean isBIDAuction;
    private final CurrencyType currency;
    private final List<Bid> bidHistory = new ArrayList<>();
    private final AtomicBoolean purchasing = new AtomicBoolean(false);

    public AuctionItem(UUID id, UUID sellerUuid, String sellerName, int price, ItemStack item,
                       long createdAt, long expiresAt, boolean isBIDAuction) {
        this(id, sellerUuid, sellerName, price, item, createdAt, expiresAt, isBIDAuction, CurrencyType.DIAMOND);
    }

    public AuctionItem(UUID id, UUID sellerUuid, String sellerName, int price, ItemStack item,
                       long createdAt, long expiresAt, boolean isBIDAuction, CurrencyType currency) {
        this.id = id;
        this.sellerUuid = sellerUuid;
        this.sellerName = sellerName;
        this.price = price;
        this.item = item.clone();
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.isBIDAuction = isBIDAuction;
        this.currency = currency != null ? currency : CurrencyType.DIAMOND;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSellerUuid() {
        return sellerUuid;
    }

    public String getSellerName() {
        return sellerName;
    }

    public int getPrice() {
        return price;
    }

    public CurrencyType getCurrency() {
        return currency;
    }

    public ItemStack getItem() {
        return item.clone();
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public boolean isBIDAuction() {
        return isBIDAuction;
    }

    public boolean isExpired() {
        return System.currentTimeMillis() >= expiresAt;
    }

    public long getRemainingTime() {
        return Math.max(0, expiresAt - System.currentTimeMillis());
    }

    public boolean tryLockPurchase() {
        return purchasing.compareAndSet(false, true);
    }

    public void unlockPurchase() {
        purchasing.set(false);
    }

    public synchronized List<Bid> getBidHistory() {
        return Collections.unmodifiableList(new ArrayList<>(bidHistory));
    }

    public synchronized void setBidHistory(List<Bid> bids) {
        bidHistory.clear();
        if (bids != null) {
            bidHistory.addAll(bids);
        }
    }

    public synchronized void loadHistoricalBid(Bid bid) {
        if (bid != null) {
            bidHistory.add(bid);
        }
    }

    public synchronized Bid getHighestBid() {
        if (bidHistory.isEmpty()) return null;
        return bidHistory.get(bidHistory.size() - 1);
    }

    public synchronized UUID getHighestBidder() {
        Bid top = getHighestBid();
        return top != null ? top.getBidderUuid() : null;
    }

    public synchronized String getHighestBidderName() {
        Bid top = getHighestBid();
        return top != null ? top.getBidderName() : null;
    }

    public synchronized int getCurrentPrice() {
        if (!isBIDAuction) return price;
        Bid top = getHighestBid();
        return top != null ? top.getAmount() : price;
    }

    public synchronized int getNextMinBid(double increasePercent) {
        if (!isBIDAuction) return price;
        if (bidHistory.isEmpty()) return price;
        int current = getCurrentPrice();
        long increment = Math.max(1L, (long) Math.ceil(current * (increasePercent / 100.0)));
        return (int) Math.min(Integer.MAX_VALUE, (long) current + increment);
    }

    /** Computes the expiry timestamp a bid placed right now would produce without mutating state. */
    public synchronized long computeBidExpiresAt(int extraTimeSeconds) {
        long now = System.currentTimeMillis();
        long remaining = Math.max(0L, expiresAt - now);
        if (remaining < extraTimeSeconds * 1000L) {
            return now + (extraTimeSeconds * 1000L);
        }
        return expiresAt;
    }

    public synchronized void addBid(Player bidder, int amount, int extraTimeSeconds) {
        bidHistory.add(new Bid(bidder.getUniqueId(), bidder.getName(), amount, System.currentTimeMillis()));
        if (getRemainingTime() < extraTimeSeconds * 1000L) {
            this.expiresAt = System.currentTimeMillis() + (extraTimeSeconds * 1000L);
        }
    }

    /** Records an already-persisted bid with its exact timestamp and expiry. */
    public synchronized void applyPersistedBid(Bid bid, long newExpiresAt) {
        if (bid != null) {
            bidHistory.add(bid);
        }
        this.expiresAt = newExpiresAt;
    }

    public static boolean isShulkerBox(ItemStack item) {
        if (item == null) return false;
        ItemMeta meta = item.getItemMeta();
        return meta instanceof BlockStateMeta bsm && bsm.getBlockState() instanceof ShulkerBox;
    }

    public static boolean isBundle(ItemStack item) {
        if (item == null) return false;
        return item.getItemMeta() instanceof BundleMeta;
    }

    public String formatPrice(int amount) {
        return TextUtil.formatDiamonds(amount);
    }

    public ItemStack createDisplayItem(Player viewer) {
        // ponytail: models carry no config reference, so the default 25% is only
        // a fallback; callers with config access should use the two-arg overload.
        return createDisplayItem(viewer, 25.0);
    }

    public ItemStack createDisplayItem(Player viewer, double bidIncreasePercent) {
        return createDisplayItem(viewer, bidIncreasePercent, true, true);
    }

    public ItemStack createDisplayItem(Player viewer, double bidIncreasePercent,
                                       boolean shulkerInspection, boolean bundleInspection) {
        ItemStack display = item.clone();
        ItemMeta meta = display.getItemMeta();
        if (meta == null) return display;

        List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();

        if (shulkerInspection && isShulkerBox(item)) {
            lore.add(TextUtil.color("&6▶ Right-Click to inspect Shulker Box contents"));
        } else if (bundleInspection && isBundle(item)) {
            lore.add(TextUtil.color("&6▶ Right-Click to inspect Bundle contents"));
        }

        lore.add(TextUtil.color("&8&m------------------------"));
        lore.add(TextUtil.color("&7Forushande: &e" + sellerName));
        lore.add(TextUtil.color("&7Arz: &f" + currency.getDefaultName() + " &7(" + currency.getDefaultSymbol() + "&7)"));

        boolean hasBids;
        int bidCount;
        int currentPrice;
        String topBidderName;
        int nextMinBid;
        synchronized (this) {
            hasBids = !bidHistory.isEmpty();
            bidCount = bidHistory.size();
            currentPrice = getCurrentPrice();
            topBidderName = getHighestBidderName();
            nextMinBid = getNextMinBid(bidIncreasePercent);
        }

        if (!isBIDAuction) {
            lore.add(TextUtil.color("&7Gheymat: &b" + formatPrice(price)));
        } else {
            lore.add(TextUtil.color("&7Type: &6Haraj"));
            if (!hasBids) {
                lore.add(TextUtil.color("&7Starting Bid: &b" + formatPrice(price)));
            } else {
                lore.add(TextUtil.color("&7Current Bid: &b" + formatPrice(currentPrice)));
                lore.add(TextUtil.color("&7Balatarin bidder: &e" + topBidderName + " &7(" + bidCount + " bids)"));
            }
            lore.add(TextUtil.color("&7Next Min Bid: &a" + formatPrice(nextMinBid)));
        }

        lore.add(TextUtil.color("&7Expires in: &e" + TextUtil.formatDuration(getRemainingTime())));
        lore.add(TextUtil.color("&8&m------------------------"));

        if (viewer != null && viewer.getUniqueId().equals(sellerUuid)) {
            if (isBIDAuction && hasBids) {
                lore.add(TextUtil.color("&e▶ Active auction with bids (Cannot cancel)"));
            } else {
                lore.add(TextUtil.color("&c▶ Click: Cancel listing"));
            }
        } else {
            if (!isBIDAuction) {
                lore.add(TextUtil.color("&a▶ Click to Purchase"));
            } else {
                lore.add(TextUtil.color("&a▶ Click to View / Place Bid"));
            }
        }

        meta.setLore(lore);
        display.setItemMeta(meta);
        return display;
    }
}
