package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.PluginConfig;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.*;

/**
 * 54-slot Main Auction House GUI with advanced rarity, enchant, and custom model data filters.
 *
 * The Inventory object is recreated on every render() so the title's %page%/%pages%
 * placeholders are always accurate (Bukkit titles are immutable after creation);
 * GuiManager reopens the fresh inventory after each state change.
 */
public class MainAuctionGui implements InventoryHolder {

    /** Snapshot of every filter/page field, used to restore state across reopens. */
    public record MainState(String search, int page, AuctionManager.Category category,
                            AuctionManager.SortMode sortMode, AuctionManager.BinFilter binFilter,
                            AuctionManager.RarityFilter rarityFilter, AuctionManager.SpecialFilter specialFilter) {}

    private final DiamondHouse plugin;
    private final Player player;
    private Inventory inventory;

    private int page = 0;
    private String search = null;
    private AuctionManager.Category category = AuctionManager.Category.ALL;
    private AuctionManager.SortMode sortMode = AuctionManager.SortMode.NEWEST;
    private AuctionManager.BinFilter binFilter = AuctionManager.BinFilter.ALL;
    private AuctionManager.RarityFilter rarityFilter = AuctionManager.RarityFilter.ALL;
    private AuctionManager.SpecialFilter specialFilter = AuctionManager.SpecialFilter.ALL;

    private final Map<Integer, UUID> slotListingMap = new HashMap<>();

    public MainAuctionGui(DiamondHouse plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
        render();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = Math.max(0, page);
        render();
    }

    public String getSearch() {
        return search;
    }

    public void setSearch(String search) {
        this.search = search;
        this.page = 0;
        render();
    }

    public void cycleCategory() {
        this.category = this.category.next();
        this.page = 0;
        render();
    }

    public void cycleBinFilter() {
        this.binFilter = this.binFilter.next();
        this.page = 0;
        render();
    }

    public void cycleRarity() {
        this.rarityFilter = this.rarityFilter.next();
        this.page = 0;
        render();
    }

    public void cycleSpecial() {
        this.specialFilter = this.specialFilter.next();
        this.page = 0;
        render();
    }

    public void cycleSort() {
        this.sortMode = this.sortMode.next();
        render();
    }

    public MainState captureState() {
        return new MainState(search, page, category, sortMode, binFilter, rarityFilter, specialFilter);
    }

    public void applyState(MainState state) {
        if (state == null) return;
        this.search = state.search();
        this.page = state.page();
        this.category = state.category() != null ? state.category() : AuctionManager.Category.ALL;
        this.sortMode = state.sortMode() != null ? state.sortMode() : AuctionManager.SortMode.NEWEST;
        this.binFilter = state.binFilter() != null ? state.binFilter() : AuctionManager.BinFilter.ALL;
        this.rarityFilter = state.rarityFilter() != null ? state.rarityFilter() : AuctionManager.RarityFilter.ALL;
        this.specialFilter = state.specialFilter() != null ? state.specialFilter() : AuctionManager.SpecialFilter.ALL;
    }

    public UUID getListingAt(int slot) {
        return slotListingMap.get(slot);
    }

    public void render() {
        PluginConfig cfg = plugin.getPluginConfig();

        List<AuctionItem> items = plugin.getAuctionManager().getFilteredListings(
                search, category, sortMode, binFilter, rarityFilter, specialFilter);
        int totalItems = items.size();
        int maxPages = Math.max(1, (int) Math.ceil((double) totalItems / 45));
        if (page >= maxPages) page = maxPages - 1;
        if (page < 0) page = 0;

        // Recreate the inventory so %page%/%pages% in the title are always current
        String title = (cfg != null ? cfg.getTitleMain() : TextUtil.color("&8Diamond House &7(Safhe 1)"))
                .replace("%page%", String.valueOf(page + 1))
                .replace("%pages%", String.valueOf(maxPages));
        inventory = Bukkit.createInventory(this, 54, title);

        int startIndex = page * 45;
        int endIndex = Math.min(startIndex + 45, totalItems);

        // Populate auction items (slots 0-44)
        slotListingMap.clear();
        int slot = 0;
        double bidIncreasePercent = cfg != null ? cfg.getBidIncreasePercent() : 25.0;
        for (int i = startIndex; i < endIndex; i++) {
            AuctionItem item = items.get(i);
            inventory.setItem(slot, item.createDisplayItem(player, bidIncreasePercent,
                    cfg == null || cfg.isShulkerInspectionEnabled(),
                    cfg == null || cfg.isBundleInspectionEnabled()));
            slotListingMap.put(slot, item.getId());
            slot++;
        }

        int slotProfile = cfg != null ? cfg.getSlotProfile() : 45;
        int slotSearch = cfg != null ? cfg.getSlotSearch() : 46;
        int slotFilter = cfg != null ? cfg.getSlotFilter() : 47;
        int slotPrev = cfg != null ? cfg.getSlotPreviousPage() : 48;
        int slotRefresh = cfg != null ? cfg.getSlotRefresh() : 49;
        int slotNext = cfg != null ? cfg.getSlotNextPage() : 50;
        int slotListings = cfg != null ? cfg.getSlotMyListings() : 51;
        int slotExpired = cfg != null ? cfg.getSlotExpired() : 52;
        int slotCollection = cfg != null ? cfg.getSlotCollectionBox() : 53;

        // Player Profile Head
        ItemStack profileHead = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta skullMeta = (SkullMeta) profileHead.getItemMeta();
        if (skullMeta != null) {
            skullMeta.setOwningPlayer(player);
            skullMeta.setDisplayName(TextUtil.color("&b&lHesab to"));
            AccountData acc = plugin.getAuctionManager().getAccountReadOnly(player.getUniqueId());
            int activeCount = plugin.getAuctionManager().getPlayerActiveListingCount(player.getUniqueId());
            int maxAllowed = plugin.getAuctionManager().getMaxListings(player);
            int perBlock = cfg != null ? cfg.getDiamondsPerBlock() : 9;
            List<String> headLore = new ArrayList<>(Arrays.asList(
                    TextUtil.color("&8&m------------------------"),
                    TextUtil.color("&7Listing faal: &e" + activeCount + "&7/&e" + maxAllowed),
                    TextUtil.color("&7Diamond daryaft nashode: &b" + TextUtil.formatDiamonds(acc.getUnclaimedDiamonds(), perBlock)),
                    TextUtil.color("&7Item expire: &c" + acc.getExpiredCount()),
                    TextUtil.color("&7Diamond dar dast: &b" + TextUtil.formatDiamonds(DiamondEconomy.getBalance(player, perBlock), perBlock)),
                    TextUtil.color("&8&m------------------------")
            ));
            headLore.add(TextUtil.color("&a▶ Shift-Click: Forush item dast!"));
            if (cfg == null || cfg.isMarketStatsEnabled()) {
                headLore.add(TextUtil.color("&6▶ Right-Click: Amar bazar"));
            }
            skullMeta.setLore(headLore);
            profileHead.setItemMeta(skullMeta);
        }
        inventory.setItem(slotProfile, profileHead);

        // Search button (strip colour codes so user input cannot inject formatting)
        String safeSearch = search == null ? "None" : TextUtil.strip(search);
        inventory.setItem(slotSearch, createItem(Material.COMPASS, "&e&lSearch listing",
                TextUtil.color("&7Filter: &b" + safeSearch),
                "",
                TextUtil.color("&a▶ Left-Click: Search dar chat"),
                TextUtil.color("&c▶ Right-Click: Pak kardan search")));

        // Advanced Filter button (hidden when the feature toggle is off)
        if (cfg == null || cfg.isAdvancedFiltersEnabled()) {
            inventory.setItem(slotFilter, createItem(Material.HOPPER, "&6&lFilter va Kontrol",
                    TextUtil.color("&7Daste: &e" + category.getDisplayName()),
                    TextUtil.color("&7Noe: &b" + binFilter.getDisplayName()),
                    TextUtil.color("&7Komkyabi: &d" + rarityFilter.getDisplayName()),
                    TextUtil.color("&7Vijeh: &a" + specialFilter.getDisplayName()),
                    "",
                    TextUtil.color("&a▶ Left-Click: Avaz daste"),
                    TextUtil.color("&b▶ Right-Click: Avaz noe"),
                    TextUtil.color("&d▶ Shift-Left: Avaz komkyabi"),
                    TextUtil.color("&e▶ Shift-Right: Vijeh")));
        }

        // Previous Page
        if (page > 0) {
            inventory.setItem(slotPrev, createItem(Material.ARROW, "&a&lSafhe ghabl",
                    TextUtil.color("&7Safhe " + page)));
        } else {
            inventory.setItem(slotPrev, createItem(Material.GRAY_DYE, "&8&lSafhe ghabl",
                    TextUtil.color("&7Safhe aval.")));
        }

        // Refresh & Sort (Clock)
        inventory.setItem(slotRefresh, createItem(Material.CLOCK, "&e&lSafhe " + (page + 1) + " &7/ &e" + maxPages,
                TextUtil.color("&7Sort: &b" + sortMode.getDisplayName()),
                "",
                TextUtil.color("&a▶ Left-Click: Refresh"),
                TextUtil.color("&6▶ Right-Click: Avaz sort")));

        // Next Page
        if (page + 1 < maxPages) {
            inventory.setItem(slotNext, createItem(Material.ARROW, "&a&lSafhe badi",
                    TextUtil.color("&7Safhe " + (page + 2))));
        } else {
            inventory.setItem(slotNext, createItem(Material.GRAY_DYE, "&8&lSafhe badi",
                    TextUtil.color("&7Safhe akhar.")));
        }

        // My Listings & Bids
        int ownListings = plugin.getAuctionManager().getPlayerActiveListingCount(player.getUniqueId());
        inventory.setItem(slotListings, createItem(Material.CHEST, "&a&lListing va bid haye to",
                TextUtil.color("&7Listing faal: &e" + ownListings),
                "",
                TextUtil.color("&a▶ Left-Click: Listing haye to"),
                TextUtil.color("&6▶ Right-Click: Bid haye to"),
                TextUtil.color("&e▶ Shift-Click: Forush item dast!")));

        // Expired Items
        AccountData acc = plugin.getAuctionManager().getAccountReadOnly(player.getUniqueId());
        int perBlock = cfg != null ? cfg.getDiamondsPerBlock() : 9;
        inventory.setItem(slotExpired, createItem(Material.ENDER_CHEST, "&c&lItem haye expire &7(&e" + acc.getExpiredCount() + "&7)",
                TextUtil.color("&7Item haye expire/cancel shode."),
                "",
                TextUtil.color("&a▶ Click: baz kardan va daryaft")));

        // Collection Box
        inventory.setItem(slotCollection, createItem(Material.DIAMOND, "&b&lSandogh daryaft",
                TextUtil.color("&7Diamond daryaft nashode: &b" + TextUtil.formatDiamonds(acc.getUnclaimedDiamonds(), perBlock)),
                "",
                TextUtil.color("&a▶ Click: daryaft diamond")));
    }

    private ItemStack createItem(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(TextUtil.color(name));
            if (lore != null && lore.length > 0) {
                List<String> list = new ArrayList<>();
                for (String l : lore) {
                    list.add(TextUtil.color(l));
                }
                meta.setLore(list);
            }
            item.setItemMeta(meta);
        }
        return item;
    }
}
