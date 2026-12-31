package com.diamondhouse.api.event;

import com.diamondhouse.model.AuctionItem;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Fired just before a listing is cancelled (seller or admin). Cancel to keep the
 * listing on the market.
 */
public class DiamondHouseCancelEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player actor;
    private final AuctionItem listing;
    private boolean cancelled;

    public DiamondHouseCancelEvent(Player actor, AuctionItem listing) {
        this.actor = actor;
        this.listing = listing;
    }

    /** The player performing the cancellation (seller or admin). */
    public Player getActor() { return actor; }

    public AuctionItem getListing() { return listing; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
