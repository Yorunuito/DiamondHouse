package com.diamondhouse.api.event;

import com.diamondhouse.model.CurrencyType;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;

/**
 * Fired just before a listing goes live — from commands, the GUI, or the API.
 * Cancel to block the listing (the item stays in the seller's inventory).
 */
public class DiamondHouseListEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final ItemStack item;
    private final int price;
    private final boolean bidding;
    private final CurrencyType currency;
    private boolean cancelled;

    public DiamondHouseListEvent(Player player, ItemStack item, int price, boolean bidding, CurrencyType currency) {
        this.player = player;
        this.item = item != null ? item.clone() : null;
        this.price = price;
        this.bidding = bidding;
        this.currency = currency != null ? currency : CurrencyType.DIAMOND;
    }

    public Player getPlayer() { return player; }

    /** Snapshot of the item being listed. */
    public ItemStack getItem() { return item != null ? item.clone() : null; }

    public int getPrice() { return price; }

    /** true = bidding auction, false = Buy-It-Now. */
    public boolean isBidding() { return bidding; }

    public CurrencyType getCurrency() { return currency; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
