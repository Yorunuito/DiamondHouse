package com.diamondhouse.model;


import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.UUID;

/**
 * Represents an immutable transaction record for auditing, logs, and player history.
 */
public class TransactionRecord {

    // SimpleDateFormat is not thread-safe: one instance per thread avoids corrupted dates.
    private static final ThreadLocal<SimpleDateFormat> DATE_FORMAT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"));

    private final long id;
    private final long timestamp;
    private final String actionType;
    private final UUID listingId;
    private final UUID sellerUuid;
    private final String sellerName;
    private final UUID buyerUuid;
    private final String buyerName;
    private final String itemName;
    private final int amount;
    private final int price;
    private final CurrencyType currency;
    private final int taxPaid;

    public TransactionRecord(long id, long timestamp, String actionType, UUID listingId,
                             UUID sellerUuid, String sellerName, UUID buyerUuid, String buyerName,
                             String itemName, int amount, int price, CurrencyType currency, int taxPaid) {
        this.id = id;
        this.timestamp = timestamp;
        this.actionType = actionType;
        this.listingId = listingId;
        this.sellerUuid = sellerUuid;
        this.sellerName = sellerName;
        this.buyerUuid = buyerUuid;
        this.buyerName = buyerName;
        this.itemName = itemName;
        this.amount = amount;
        this.price = price;
        this.currency = currency != null ? currency : CurrencyType.DIAMOND;
        this.taxPaid = taxPaid;
    }

    public long getId() { return id; }
    public long getTimestamp() { return timestamp; }
    public String getActionType() { return actionType; }
    public UUID getListingId() { return listingId; }
    public UUID getSellerUuid() { return sellerUuid; }
    public String getSellerName() { return sellerName; }
    public UUID getBuyerUuid() { return buyerUuid; }
    public String getBuyerName() { return buyerName; }
    public String getItemName() { return itemName; }
    public int getAmount() { return amount; }
    public int getPrice() { return price; }
    public CurrencyType getCurrency() { return currency; }
    public int getTaxPaid() { return taxPaid; }

    public String getFormattedDate() {
        return DATE_FORMAT.get().format(new Date(timestamp));
    }

    public String toLogString() {
        return String.format("[%s] [%s] Item: %s (x%d) | Seller: %s | Buyer: %s | Price: %d %s | Tax: %d",
                getFormattedDate(), actionType, itemName, amount, sellerName,
                (buyerName != null ? buyerName : "N/A"), price, currency.getDefaultName(), taxPaid);
    }
}
