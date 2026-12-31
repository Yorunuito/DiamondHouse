package com.diamondhouse.model;

import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Player account data: the virtual diamond bank and the collection box.
 *
 * <p>Every mutation also accumulates a pending delta (and pending claim-box
 * additions/removals) so the database can persist changes with SQL increments
 * instead of overwriting another server's state with a stale snapshot.</p>
 */
public class AccountData {

    /** One claim-box item with a stable database identity. */
    public static final class ExpiredEntry {
        private final UUID id;
        private final ItemStack item;
        private final long createdAt;

        public ExpiredEntry(UUID id, ItemStack item, long createdAt) {
            this.id = id != null ? id : UUID.randomUUID();
            this.item = item != null ? item.clone() : new ItemStack(org.bukkit.Material.AIR);
            this.createdAt = createdAt;
        }

        public UUID getId() { return id; }
        public ItemStack getItem() { return item.clone(); }
        public long getCreatedAt() { return createdAt; }

        @Override
        public boolean equals(Object o) {
            return o instanceof ExpiredEntry other && id.equals(other.id);
        }

        @Override
        public int hashCode() { return id.hashCode(); }
    }

    /** Immutable copy of everything that needs to be written to the database. */
    public static final class PendingSnapshot {
        private final int diamonds;
        private final double autoSellXp;
        private final List<ExpiredEntry> adds;
        private final Set<UUID> removes;

        private PendingSnapshot(int diamonds, double autoSellXp,
                                List<ExpiredEntry> adds, Set<UUID> removes) {
            this.diamonds = diamonds;
            this.autoSellXp = autoSellXp;
            this.adds = adds;
            this.removes = removes;
        }

        public int getDiamonds() { return diamonds; }
        public double getAutoSellXp() { return autoSellXp; }
        public List<ExpiredEntry> getAdds() { return adds; }
        public Set<UUID> getRemoves() { return removes; }

        public boolean isEmpty() {
            return diamonds == 0 && autoSellXp == 0.0
                    && adds.isEmpty() && removes.isEmpty();
        }
    }

    private final UUID playerUuid;
    private int unclaimedDiamonds; // Virtual Diamond Bank Balance
    /** Lifetime XP earned from the auto-sell system; the GUI bar uses total % threshold. */
    private double autoSellXp;

    private final List<ExpiredEntry> expiredItems = new ArrayList<>();
    private final List<ExpiredEntry> pendingExpiredAdds = new ArrayList<>();
    private final Set<UUID> pendingExpiredRemoves = new HashSet<>();

    private int pendingDiamonds;
    private double pendingAutoSellXp;
    private volatile Runnable dirtyListener;

    public AccountData(UUID playerUuid) {
        this.playerUuid = playerUuid;
    }

    /** Attaches a callback invoked only when this account is actually mutated. */
    public void setDirtyListener(Runnable dirtyListener) {
        this.dirtyListener = dirtyListener;
    }

    private void notifyDirty() {
        Runnable listener = this.dirtyListener;
        if (listener != null) listener.run();
    }

    /**
     * Creates a not-yet-persisted account. Used by tests and by the YAML
     * backend (where a full snapshot is written); the balance and claim-box
     * items are therefore queued as pending database changes.
     */
    public AccountData(UUID playerUuid, int unclaimedDiamonds, List<ItemStack> expired) {
        this.playerUuid = playerUuid;
        this.unclaimedDiamonds = Math.max(0, unclaimedDiamonds);
        this.pendingDiamonds = this.unclaimedDiamonds;
        if (expired != null) {
            for (ItemStack item : expired) {
                if (item != null) {
                    ExpiredEntry entry = new ExpiredEntry(UUID.randomUUID(), item, System.currentTimeMillis());
                    this.expiredItems.add(entry);
                    this.pendingExpiredAdds.add(entry);
                }
            }
        }
    }

    /** Creates an account whose values are already persisted in the database. */
    public static AccountData fromDatabase(UUID playerUuid, int unclaimedDiamonds,
                                           double autoSellXp, List<ExpiredEntry> expired) {
        AccountData account = new AccountData(playerUuid);
        account.unclaimedDiamonds = Math.max(0, unclaimedDiamonds);
        account.autoSellXp = Math.max(0.0, autoSellXp);
        if (expired != null) {
            account.expiredItems.addAll(expired);
        }
        return account;
    }

    public UUID getPlayerUuid() {
        return playerUuid;
    }

    // =========================================================================
    // VIRTUAL DIAMOND BANK ACCOUNT
    // =========================================================================

    public synchronized int getUnclaimedDiamonds() {
        return unclaimedDiamonds;
    }

    public synchronized int getVirtualDiamonds() {
        return unclaimedDiamonds;
    }

    public synchronized void addDiamonds(int amount) {
        changeDiamonds(amount);
    }

    public synchronized boolean hasVirtualDiamonds(int amount) {
        return amount > 0 && unclaimedDiamonds >= amount;
    }

    public synchronized boolean deductVirtualDiamonds(int amount) {
        if (amount <= 0 || unclaimedDiamonds < amount) return false;
        changeDiamonds(-amount);
        return true;
    }

    public synchronized int withdrawVirtualDiamonds(int amount) {
        if (amount <= 0) return 0;
        int take = Math.min(unclaimedDiamonds, amount);
        changeDiamonds(-take);
        return take;
    }

    public synchronized int withdrawAllDiamonds() {
        int amount = this.unclaimedDiamonds;
        changeDiamonds(-amount);
        return amount;
    }

    /**
     * Sets the diamond balance to an absolute value (used by /dh admin set
     * and reset). The pending delta is the difference from the local value.
     */
    public synchronized void setCurrency(CurrencyType currency, int amount) {
        int target = Math.max(0, amount);
        int before = unclaimedDiamonds;
        unclaimedDiamonds = target;
        pendingDiamonds += target - before;
        if (target != before) notifyDirty();
    }

    /** Sets the balance to a value already written directly to the database. */
    public synchronized void setCurrencyPersisted(CurrencyType currency, int amount) {
        unclaimedDiamonds = Math.max(0, amount);
        pendingDiamonds = 0;
    }

    public synchronized void addCurrency(CurrencyType currency, int amount) {
        changeDiamonds(amount);
    }

    /**
     * Adds currency that was already written by a settlement transaction; it
     * must not be queued again as a pending database change.
     */
    public synchronized void addCurrencyPersisted(CurrencyType currency, int amount) {
        long sum = (long) unclaimedDiamonds + amount;
        unclaimedDiamonds = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, sum));
    }

    /**
     * Deducts currency that was already subtracted in a database transaction;
     * must not be queued again as a pending database change.
     */
    public synchronized void deductVirtualDiamondsPersisted(int amount) {
        if (amount <= 0) return;
        long diff = (long) unclaimedDiamonds - amount;
        unclaimedDiamonds = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, diff));
    }

    public synchronized int getCurrencyBalance(CurrencyType currency) {
        return unclaimedDiamonds;
    }

    public synchronized boolean deductCurrency(CurrencyType currency, int amount) {
        if (amount <= 0) return false;
        return deductVirtualDiamonds(amount);
    }

    private void changeDiamonds(int delta) {
        int before = unclaimedDiamonds;
        long sum = (long) before + delta;
        unclaimedDiamonds = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, sum));
        int applied = unclaimedDiamonds - before;
        if (applied != 0) {
            pendingDiamonds += applied;
            notifyDirty();
        }
    }

    // =========================================================================
    // AUTO-SELL XP
    // =========================================================================

    /** Lifetime auto-sell XP. The bar is {@code total % xpPerDiamond}; 100 XP = 1 diamond by default. */
    public synchronized double getAutoSellXp() {
        return autoSellXp;
    }

    public synchronized double getAutoSellProgress(double xpPerDiamond) {
        if (xpPerDiamond <= 0) return 0.0;
        double remainder = autoSellXp % xpPerDiamond;
        return remainder < 0 ? remainder + xpPerDiamond : remainder;
    }

    /** Adds auto-sell XP (monotonic); diamond conversion happens in the manager. */
    public synchronized void addAutoSellXp(double xp) {
        if (xp <= 0) return;
        autoSellXp += xp;
        pendingAutoSellXp += xp;
        notifyDirty();
    }

    /** Loads a persisted XP total without queuing a database delta. */
    public synchronized void setAutoSellXpPersisted(double xp) {
        autoSellXp = Math.max(0.0, xp);
        pendingAutoSellXp = 0.0;
    }

    // =========================================================================
    // EXPIRED & WON ITEMS COLLECTION
    // =========================================================================

    public synchronized List<ItemStack> getExpiredItems() {
        List<ItemStack> copy = new ArrayList<>(expiredItems.size());
        for (ExpiredEntry entry : expiredItems) {
            copy.add(entry.getItem());
        }
        return copy;
    }

    public synchronized int getExpiredCount() {
        return expiredItems.size();
    }

    /** Immutable copy of the entries (ids included) for database synchronization. */
    public synchronized List<ExpiredEntry> getExpiredEntries() {
        return new ArrayList<>(expiredItems);
    }

    public synchronized void addExpiredItem(ItemStack item) {
        if (item == null) return;
        ExpiredEntry entry = new ExpiredEntry(UUID.randomUUID(), item, System.currentTimeMillis());
        expiredItems.add(entry);
        pendingExpiredAdds.add(entry);
        notifyDirty();
    }

    /** Adds an item whose database row was written by a settlement transaction. */
    public synchronized void addPersistedExpiredItem(ExpiredEntry entry) {
        if (entry == null) return;
        expiredItems.add(entry);
    }

    /** Removes a claim-box entry by stable id (safe across a database sync). */
    public synchronized ItemStack removeExpiredEntry(UUID id) {
        if (id == null) return null;
        for (int i = 0; i < expiredItems.size(); i++) {
            if (expiredItems.get(i).getId().equals(id)) {
                return removeExpiredItem(i);
            }
        }
        return null;
    }

    public synchronized ItemStack removeExpiredItem(int index) {
        if (index < 0 || index >= expiredItems.size()) return null;
        ExpiredEntry entry = expiredItems.remove(index);
        // Always queue the delete: it is harmless if the row was never written,
        // and it prevents a crash window from resurrecting a claimed item.
        pendingExpiredAdds.remove(entry);
        pendingExpiredRemoves.add(entry.getId());
        notifyDirty();
        return entry.getItem();
    }

    // =========================================================================
    // PENDING DATABASE CHANGES
    // =========================================================================

    public synchronized boolean hasPendingChanges() {
        return pendingDiamonds != 0 || pendingAutoSellXp != 0.0
                || !pendingExpiredAdds.isEmpty() || !pendingExpiredRemoves.isEmpty();
    }

    public synchronized PendingSnapshot snapshotPending() {
        return new PendingSnapshot(pendingDiamonds, pendingAutoSellXp,
                new ArrayList<>(pendingExpiredAdds), new HashSet<>(pendingExpiredRemoves));
    }

    /** Marks a successfully written snapshot as persisted without losing newer changes. */
    public synchronized void markPersisted(PendingSnapshot snapshot) {
        if (snapshot == null) return;
        pendingDiamonds -= snapshot.diamonds;
        pendingAutoSellXp -= snapshot.autoSellXp;
        for (ExpiredEntry entry : snapshot.adds) {
            pendingExpiredAdds.remove(entry);
            // Claimed while the insert was in flight: delete it on the next save.
            if (!expiredItems.contains(entry)) {
                pendingExpiredRemoves.add(entry.getId());
            }
        }
        pendingExpiredRemoves.removeAll(snapshot.removes);
    }

    /**
     * Replaces this account with a fresh database snapshot. Only call after
     * flushing pending changes; pending state is cleared.
     */
    public synchronized void applySnapshot(int diamonds, double autoSellXp, List<ExpiredEntry> items) {
        this.unclaimedDiamonds = Math.max(0, diamonds);
        this.autoSellXp = Math.max(0.0, autoSellXp);
        this.pendingDiamonds = 0;
        this.pendingAutoSellXp = 0.0;
        this.expiredItems.clear();
        if (items != null) this.expiredItems.addAll(items);
        this.pendingExpiredAdds.clear();
        this.pendingExpiredRemoves.clear();
    }

    @Override
    public synchronized String toString() {
        return "AccountData{" + playerUuid + ", diamonds=" + unclaimedDiamonds
                + ", autoSellXp=" + autoSellXp
                + ", expired=" + expiredItems.size() + ", pending=" + hasPendingChanges() + '}';
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(playerUuid);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof AccountData other && Objects.equals(playerUuid, other.playerUuid);
    }
}
