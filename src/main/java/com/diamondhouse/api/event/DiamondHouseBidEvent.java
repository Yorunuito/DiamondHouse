package com.diamondhouse.api.event;

import com.diamondhouse.model.AuctionItem;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Fired just before a bid is charged. Cancel to block the bid (nothing is spent).
 */
public class DiamondHouseBidEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player bidder;
    private final AuctionItem listing;
    private final int amount;
    private boolean cancelled;

    public DiamondHouseBidEvent(Player bidder, AuctionItem listing, int amount) {
        this.bidder = bidder;
        this.listing = listing;
        this.amount = amount;
    }

    public Player getBidder() { return bidder; }

    public AuctionItem getListing() { return listing; }

    public int getAmount() { return amount; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
