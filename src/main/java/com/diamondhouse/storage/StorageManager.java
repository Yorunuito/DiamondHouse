package com.diamondhouse.storage;

import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.model.Bid;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.logging.Level;

/**
 * Thread-safe file persistence using Bukkit YamlConfiguration and atomic file writes.
 */
public class StorageManager {

    private final Plugin plugin;
    private final File dataFolder;
    private final File stateFile;
    private final File listingsFile;
    private final File accountsFile;
    private final File bansFile;
    private final File blacklistFile;
    private final File mutedFile;
    /** Records the last data-format version already migrated for the YAML backend. */
    private final File schemaFile;

    /** Combined snapshot so listings and accounts cannot diverge after a crash. */
    public record State(Map<UUID, AuctionItem> listings, Map<UUID, AccountData> accounts) {}

    public StorageManager(Plugin plugin) {
        this.plugin = plugin;
        this.dataFolder = new File(plugin.getDataFolder(), "data");
        if (!dataFolder.exists()) {
            dataFolder.mkdirs();
        }
        this.stateFile = new File(dataFolder, "state.yml");
        this.listingsFile = new File(dataFolder, "listings.yml");
        this.accountsFile = new File(dataFolder, "accounts.yml");
        this.bansFile = new File(dataFolder, "bans.yml");
        this.blacklistFile = new File(dataFolder, "blacklist.yml");
        this.mutedFile = new File(dataFolder, "muted.yml");
        this.schemaFile = new File(dataFolder, "schema.yml");
    }

    // =========================================================================
    // COMBINED STATE (preferred for the YAML backend)
    // =========================================================================

    public synchronized State loadState() {
        migrateFiles();
        return readState();
    }

    private State readState() {
        if (stateFile.exists()) {
            try {
                YamlConfiguration yaml = YamlConfiguration.loadConfiguration(stateFile);
                return new State(readListings(yaml), readAccounts(yaml));
            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "Failed to read state.yml", e);
            }
        }
        // Backwards compatibility: data written by older versions.
        return new State(loadListings(), loadAccounts());
    }

    public synchronized boolean saveState(Collection<AuctionItem> listings, Collection<AccountData> accounts) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            writeListings(yaml, listings);
            writeAccounts(yaml, accounts);
            File tempFile = new File(dataFolder, "state.yml.tmp");
            yaml.save(tempFile);
            moveAtomic(tempFile, stateFile);
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save state.yml atomically", e);
            return false;
        }
    }

    // =========================================================================
    // DATA FORMAT MIGRATIONS
    // =========================================================================

    /** Bump when a YAML file layout changes; each step below runs at most once. */
    private static final int DATA_VERSION = 1;

    /**
     * Runs every pending YAML data upgrade exactly once, recorded in schema.yml.
     * Reading old files without this would drop a player's legacy balances on
     * the first save, because the new writer only knows the diamond column.
     */
    private synchronized void migrateFiles() {
        int current = 0;
        if (schemaFile.exists()) {
            try {
                current = YamlConfiguration.loadConfiguration(schemaFile).getInt("data-version", 0);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Could not read schema.yml; re-running migrations", e);
            }
        }
        if (current >= DATA_VERSION) return;

        try {
            if (current < 1) {
                int netheritePerDiamond = Math.max(1,
                        plugin.getConfig().getInt("migration.netherite-ingots-per-diamond", 4));
                double vaultPerDiamond = Math.max(0.01,
                        plugin.getConfig().getDouble("migration.vault-coins-per-diamond", 100.0));
                for (File file : new File[]{stateFile, accountsFile}) {
                    collapseLegacyAccounts(file, netheritePerDiamond, vaultPerDiamond);
                }
                for (File file : new File[]{stateFile, listingsFile}) {
                    normaliseListingCurrency(file);
                }
            }

            YamlConfiguration schema = new YamlConfiguration();
            schema.set("data-version", DATA_VERSION);
            schema.set("migrated-at", System.currentTimeMillis());
            File temp = new File(dataFolder, "schema.yml.tmp");
            schema.save(temp);
            moveAtomic(temp, schemaFile);
            plugin.getLogger().info("DiamondHouse YAML data upgraded to format v" + DATA_VERSION + ".");
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE,
                    "Could not upgrade the YAML data files; nothing was deleted and the upgrade will retry next start.", e);
        }
    }

    private void collapseLegacyAccounts(File file, int netheritePerDiamond, double vaultPerDiamond)
            throws IOException {
        if (!file.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yaml.getConfigurationSection("accounts");
        if (sec == null) return;

        boolean changed = false;
        for (String key : sec.getKeys(false)) {
            int netherite = sec.getInt(key + ".unclaimedNetherite", 0);
            double vault = sec.getDouble(key + ".unclaimedVault", 0.0);
            if (netherite <= 0 && vault <= 0.0) continue;

            int converted = netherite / netheritePerDiamond + (int) Math.floor(vault / vaultPerDiamond);
            if (converted > 0) {
                yaml.set("accounts." + key + ".unclaimedDiamonds",
                        sec.getInt(key + ".unclaimedDiamonds", 0) + converted);
                plugin.getLogger().info("Migrated legacy balance of " + key + " into " + converted + " diamonds.");
            }
            yaml.set("accounts." + key + ".unclaimedNetherite", null);
            yaml.set("accounts." + key + ".unclaimedVault", null);
            changed = true;
        }

        if (changed) {
            File temp = new File(file.getParentFile(), file.getName() + ".tmp");
            yaml.save(temp);
            moveAtomic(temp, file);
        }
    }

    private void normaliseListingCurrency(File file) throws IOException {
        if (!file.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yaml.getConfigurationSection("listings");
        if (sec == null) return;

        boolean changed = false;
        for (String key : sec.getKeys(false)) {
            String currency = sec.getString(key + ".currency");
            if (currency != null && !currency.equalsIgnoreCase("DIAMOND")) {
                yaml.set("listings." + key + ".currency", "DIAMOND");
                changed = true;
            }
        }
        if (changed) {
            File temp = new File(file.getParentFile(), file.getName() + ".tmp");
            yaml.save(temp);
            moveAtomic(temp, file);
        }
    }

    /**
     * True when this install still has YAML market data that was never copied
     * into the SQL backend. Used for a one-time import when a server switches
     * from YAML to SQLite/MySQL.
     */
    public synchronized boolean hasUnimportedLegacyData() {
        if (!stateFile.exists() && !listingsFile.exists() && !accountsFile.exists()) return false;
        migrateFiles();
        if (isLegacyImported()) return false;
        State state = readState();
        return !state.listings().isEmpty() || !state.accounts().isEmpty();
    }

    /** Records that the legacy YAML snapshot now lives in the SQL backend. */
    public synchronized void markLegacyImported() {
        try {
            YamlConfiguration schema = schemaFile.exists()
                    ? YamlConfiguration.loadConfiguration(schemaFile) : new YamlConfiguration();
            schema.set("data-version", Math.max(DATA_VERSION, schema.getInt("data-version", 0)));
            schema.set("legacy-imported-at", System.currentTimeMillis());
            File temp = new File(dataFolder, "schema.yml.tmp");
            schema.save(temp);
            moveAtomic(temp, schemaFile);
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Could not record the YAML import marker", e);
        }
    }

    private boolean isLegacyImported() {
        if (!schemaFile.exists()) return false;
        try {
            return YamlConfiguration.loadConfiguration(schemaFile).contains("legacy-imported-at");
        } catch (Exception e) {
            return false;
        }
    }

    // =========================================================================
    // LEGACY SPLIT FILES (still used for reading old installs)
    // =========================================================================

    public synchronized Map<UUID, AuctionItem> loadListings() {
        migrateFiles();
        if (!listingsFile.exists()) return new HashMap<>();
        try {
            return readListings(YamlConfiguration.loadConfiguration(listingsFile));
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to read listings.yml", e);
            return new HashMap<>();
        }
    }

    public synchronized boolean saveListings(Collection<AuctionItem> items) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            writeListings(yaml, items);
            File tempFile = new File(dataFolder, "listings.yml.tmp");
            yaml.save(tempFile);
            moveAtomic(tempFile, listingsFile);
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save listings.yml atomically", e);
            return false;
        }
    }

    public synchronized Map<UUID, AccountData> loadAccounts() {
        migrateFiles();
        if (!accountsFile.exists()) return new HashMap<>();
        try {
            return readAccounts(YamlConfiguration.loadConfiguration(accountsFile));
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to read accounts.yml", e);
            return new HashMap<>();
        }
    }

    public synchronized boolean saveAccounts(Collection<AccountData> accounts) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            writeAccounts(yaml, accounts);
            File tempFile = new File(dataFolder, "accounts.yml.tmp");
            yaml.save(tempFile);
            moveAtomic(tempFile, accountsFile);
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save accounts.yml atomically", e);
            return false;
        }
    }

    // =========================================================================
    // SERIALIZATION HELPERS
    // =========================================================================

    private Map<UUID, AuctionItem> readListings(YamlConfiguration yaml) {
        Map<UUID, AuctionItem> result = new HashMap<>();
        ConfigurationSection sec = yaml.getConfigurationSection("listings");
        if (sec == null) return result;

        for (String key : sec.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                UUID sellerUuid = UUID.fromString(sec.getString(key + ".sellerUuid"));
                String sellerName = sec.getString(key + ".sellerName", "Unknown");
                int price = sec.getInt(key + ".price", 1);
                long createdAt = sec.getLong(key + ".createdAt", System.currentTimeMillis());
                long expiresAt = sec.getLong(key + ".expiresAt", System.currentTimeMillis() + 172800000L);
                boolean isBIDAuction = sec.getBoolean(key + ".isBIDAuction", false);
                com.diamondhouse.model.CurrencyType currency =
                        com.diamondhouse.model.CurrencyType.fromString(sec.getString(key + ".currency", "DIAMOND"));
                ItemStack item = sec.getItemStack(key + ".item");

                if (item != null) {
                    AuctionItem auctionItem = new AuctionItem(id, sellerUuid, sellerName, price, item,
                            createdAt, expiresAt, isBIDAuction, currency);

                    List<Map<?, ?>> bidsList = sec.getMapList(key + ".bids");
                    if (bidsList != null && !bidsList.isEmpty()) {
                        List<Bid> bids = new ArrayList<>();
                        for (Map<?, ?> m : bidsList) {
                            UUID bUuid = UUID.fromString(m.get("bidderUuid").toString());
                            String bName = m.get("bidderName").toString();
                            int bAmount = ((Number) m.get("amount")).intValue();
                            long bTime = ((Number) m.get("timestamp")).longValue();
                            bids.add(new Bid(bUuid, bName, bAmount, bTime));
                        }
                        auctionItem.setBidHistory(bids);
                    }

                    result.put(id, auctionItem);
                }
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Failed to load auction listing: " + key, e);
            }
        }
        return result;
    }

    private void writeListings(YamlConfiguration yaml, Collection<AuctionItem> items) {
        for (AuctionItem item : items) {
            String path = "listings." + item.getId().toString();
            yaml.set(path + ".sellerUuid", item.getSellerUuid().toString());
            yaml.set(path + ".sellerName", item.getSellerName());
            yaml.set(path + ".price", item.getPrice());
            yaml.set(path + ".createdAt", item.getCreatedAt());
            yaml.set(path + ".expiresAt", item.getExpiresAt());
            yaml.set(path + ".isBIDAuction", item.isBIDAuction());
            yaml.set(path + ".currency", item.getCurrency().name());
            yaml.set(path + ".item", item.getItem());

            List<Map<String, Object>> bidsList = new ArrayList<>();
            for (Bid b : item.getBidHistory()) {
                Map<String, Object> bm = new HashMap<>();
                bm.put("bidderUuid", b.getBidderUuid().toString());
                bm.put("bidderName", b.getBidderName());
                bm.put("amount", b.getAmount());
                bm.put("timestamp", b.getTimestamp());
                bidsList.add(bm);
            }
            yaml.set(path + ".bids", bidsList);
        }
    }

    private Map<UUID, AccountData> readAccounts(YamlConfiguration yaml) {
        Map<UUID, AccountData> result = new HashMap<>();
        ConfigurationSection sec = yaml.getConfigurationSection("accounts");
        if (sec == null) return result;

        for (String key : sec.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                int unclaimed = sec.getInt(key + ".unclaimedDiamonds", 0);
                // Legacy single-currency collapse: old builds wrote netherite and
                // Vault balances next to the diamonds. Convert them once instead
                // of deleting a player's money on upgrade.
                int legacyNetherite = sec.getInt(key + ".unclaimedNetherite", 0);
                double legacyVault = sec.getDouble(key + ".unclaimedVault", 0.0);
                if (legacyNetherite > 0 || legacyVault > 0.0) {
                    unclaimed += legacyNetherite / legacyNetheritePerDiamond()
                            + (int) Math.floor(legacyVault / legacyVaultPerDiamond());
                }
                double autoSellXp = sec.getDouble(key + ".autosellXp", 0.0);
                List<ItemStack> expired = new ArrayList<>();
                List<?> list = sec.getList(key + ".expiredItems");
                if (list != null) {
                    for (Object obj : list) {
                        if (obj instanceof ItemStack is) {
                            expired.add(is);
                        }
                    }
                }
                AccountData account = new AccountData(uuid, unclaimed, expired);
                account.setAutoSellXpPersisted(autoSellXp);
                result.put(uuid, account);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Failed to load account: " + key, e);
            }
        }
        return result;
    }

    private void writeAccounts(YamlConfiguration yaml, Collection<AccountData> accounts) {
        // Every account is written, including drained (zero) ones — skipping them
        // would leave a stale non-zero balance on disk that resurrects on restart.
        for (AccountData acc : accounts) {
            String path = "accounts." + acc.getPlayerUuid().toString();
            yaml.set(path + ".unclaimedDiamonds", acc.getUnclaimedDiamonds());
            yaml.set(path + ".autosellXp", acc.getAutoSellXp());
            yaml.set(path + ".expiredItems", acc.getExpiredItems());
        }
    }

    /**
     * Legacy balances were denominated in Netherite ingots and Vault coins.
     * Rates are configurable so the server owner controls the exchange; the
     * defaults (4 ingots / 100 coins per diamond) match the old listing scale.
     */
    private int legacyNetheritePerDiamond() {
        return Math.max(1, plugin.getConfig().getInt("migration.netherite-ingots-per-diamond", 4));
    }

    private double legacyVaultPerDiamond() {
        return Math.max(0.01, plugin.getConfig().getDouble("migration.vault-coins-per-diamond", 100.0));
    }

    /**
     * Atomic rename where the filesystem supports it, with a plain replace
     * fallback so a valid save is not lost on FAT/network shares.
     */
    private void moveAtomic(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // =========================================================================
    // RUNTIME BLACKLIST OVERRIDES
    // =========================================================================

    /**
     * Runtime blacklist overrides live in their own file so /dh blacklist does
     * not rewrite (and strip the comments from) config.yml.
     */
    public synchronized Set<String> loadBlacklistAdded() {
        return loadStringSet("added");
    }

    public synchronized Set<String> loadBlacklistRemoved() {
        return loadStringSet("removed");
    }

    private Set<String> loadStringSet(String key) {
        Set<String> result = new HashSet<>();
        if (!blacklistFile.exists()) return result;
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(blacklistFile);
            for (String value : yaml.getStringList(key)) {
                if (value != null && !value.isBlank()) result.add(value.toUpperCase());
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to read blacklist.yml", e);
        }
        return result;
    }

    public synchronized boolean saveBlacklistState(Collection<String> added, Collection<String> removed) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("added", new ArrayList<>(added));
            yaml.set("removed", new ArrayList<>(removed));
            File tempFile = new File(dataFolder, "blacklist.yml.tmp");
            yaml.save(tempFile);
            moveAtomic(tempFile, blacklistFile);
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save blacklist.yml", e);
            return false;
        }
    }

    // =========================================================================
    // BANS
    // =========================================================================

    /** Players who muted market broadcasts persist across restarts. */
    public synchronized Set<UUID> loadMuted() {
        Set<UUID> result = new HashSet<>();
        if (!mutedFile.exists()) return result;
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(mutedFile);
            for (String value : yaml.getStringList("muted")) {
                try {
                    result.add(UUID.fromString(value));
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to read muted.yml", e);
        }
        return result;
    }

    public synchronized boolean saveMuted(Collection<UUID> muted) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            List<String> values = new ArrayList<>();
            for (UUID uuid : muted) values.add(uuid.toString());
            yaml.set("muted", values);
            File tempFile = new File(dataFolder, "muted.yml.tmp");
            yaml.save(tempFile);
            moveAtomic(tempFile, mutedFile);
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save muted.yml", e);
            return false;
        }
    }

    /**
     * Loads auction-house bans (uuid -> reason) so moderation survives restarts.
     */
    public synchronized Map<UUID, String> loadBans() {
        Map<UUID, String> result = new HashMap<>();
        if (!bansFile.exists()) return result;
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(bansFile);
            ConfigurationSection sec = yaml.getConfigurationSection("bans");
            if (sec != null) {
                for (String key : sec.getKeys(false)) {
                    try {
                        result.put(UUID.fromString(key), sec.getString(key, "No reason specified"));
                    } catch (Exception e) {
                        plugin.getLogger().log(Level.WARNING, "Failed to load ban: " + key, e);
                    }
                }
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to read bans.yml", e);
        }
        return result;
    }

    public synchronized void saveBans(Map<UUID, String> bans) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            for (Map.Entry<UUID, String> entry : bans.entrySet()) {
                yaml.set("bans." + entry.getKey().toString(), entry.getValue());
            }
            File tempFile = new File(dataFolder, "bans.yml.tmp");
            yaml.save(tempFile);
            moveAtomic(tempFile, bansFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save bans.yml atomically", e);
        }
    }
}
