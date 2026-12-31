package com.diamondhouse.api.event;

import com.diamondhouse.model.AuctionItem;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Fired just before a Buy-It-Now purchase is charged. Cancel to block the trade
 * (nothing is spent and the listing stays on the market).
 */
public class DiamondHousePurchaseEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player buyer;
    private final AuctionItem listing;
    private boolean cancelled;

    public DiamondHousePurchaseEvent(Player buyer, AuctionItem listing) {
        this.buyer = buyer;
        this.listing = listing;
    }

    public Player getBuyer() { return buyer; }

    public AuctionItem getListing() { return listing; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
