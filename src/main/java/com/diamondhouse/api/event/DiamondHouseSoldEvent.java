package com.diamondhouse.api.event;

import com.diamondhouse.model.AuctionItem;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * Fired after a Buy-It-Now purchase has fully settled (item delivered, seller
 * credited). Not cancellable — the trade is already committed atomically.
 */
public class DiamondHouseSoldEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player buyer;
    private final AuctionItem listing;
    private final String itemName;
    private final int pricePaid;
    private final int taxPaid;
    private final int netPaid;

    public DiamondHouseSoldEvent(Player buyer, AuctionItem listing, String itemName,
                                 int pricePaid, int taxPaid, int netPaid) {
        this.buyer = buyer;
        this.listing = listing;
        this.itemName = itemName;
        this.pricePaid = pricePaid;
        this.taxPaid = taxPaid;
        this.netPaid = netPaid;
    }

    public Player getBuyer() { return buyer; }

    public AuctionItem getListing() { return listing; }

    public String getItemName() { return itemName; }

    public UUID getSellerUuid() { return listing.getSellerUuid(); }

    public String getSellerName() { return listing.getSellerName(); }

    /** Gross price the buyer paid. */
    public int getPricePaid() { return pricePaid; }

    /** Tax burned by the sale. */
    public int getTaxPaid() { return taxPaid; }

    /** What the seller actually received. */
    public int getNetPaid() { return netPaid; }

    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
