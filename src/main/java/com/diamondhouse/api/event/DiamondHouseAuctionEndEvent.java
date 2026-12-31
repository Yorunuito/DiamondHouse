package com.diamondhouse.api.event;

import com.diamondhouse.model.AuctionItem;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * Fired after a bidding auction settles: the item has moved to the winner's
 * claim box and the seller has been credited. Not cancellable.
 */
public class DiamondHouseAuctionEndEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final AuctionItem listing;
    private final UUID winnerUuid;
    private final String winnerName;
    private final String itemName;
    private final int winningPrice;
    private final int taxPaid;
    private final int netPaid;

    public DiamondHouseAuctionEndEvent(AuctionItem listing, UUID winnerUuid, String winnerName,
                                       String itemName, int winningPrice, int taxPaid, int netPaid) {
        this.listing = listing;
        this.winnerUuid = winnerUuid;
        this.winnerName = winnerName;
        this.itemName = itemName;
        this.winningPrice = winningPrice;
        this.taxPaid = taxPaid;
        this.netPaid = netPaid;
    }

    public AuctionItem getListing() { return listing; }

    public UUID getWinnerUuid() { return winnerUuid; }

    public String getWinnerName() { return winnerName; }

    public String getItemName() { return itemName; }

    public int getWinningPrice() { return winningPrice; }

    public int getTaxPaid() { return taxPaid; }

    public int getNetPaid() { return netPaid; }

    public UUID getSellerUuid() { return listing.getSellerUuid(); }

    public String getSellerName() { return listing.getSellerName(); }

    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
