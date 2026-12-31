package com.diamondhouse.model;

import java.util.UUID;

/**
 * Represents a bid placed on an auction listing.
 */
public class Bid {

    private final UUID bidderUuid;
    private final String bidderName;
    private final int amount;
    private final long timestamp;

    public Bid(UUID bidderUuid, String bidderName, int amount, long timestamp) {
        this.bidderUuid = bidderUuid;
        this.bidderName = bidderName;
        this.amount = amount;
        this.timestamp = timestamp;
    }

    public UUID getBidderUuid() {
        return bidderUuid;
    }

    public String getBidderName() {
        return bidderName;
    }

    public int getAmount() {
        return amount;
    }

    public long getTimestamp() {
        return timestamp;
    }
}
