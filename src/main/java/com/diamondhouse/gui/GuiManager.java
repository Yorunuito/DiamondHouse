package com.diamondhouse.gui;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.Messages;
import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AccountData;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.util.SchedulerUtil;
import com.diamondhouse.util.TextUtil;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles inventory events, routing, clicks, bidding, inspections, and chat inputs.
 */
public class GuiManager implements Listener {

    private final DiamondHouse plugin;
    private final Map<UUID, Long> pendingSearchPlayers = new ConcurrentHashMap<>();
    /** Pending sell-hand-item chat prompts: expiry + snapshot of the item that was prompted. */
    private final Map<UUID, PendingSellInput> pendingSellPlayers = new ConcurrentHashMap<>();
    /** Pending custom-bid chat inputs: listing id + expiry timestamp. */
    private final Map<UUID, PendingChatInput> pendingBidPlayers = new ConcurrentHashMap<>();
    /** Last-seen main-GUI filter/page state so reopening the market never resets it. */
    private final Map<UUID, MainAuctionGui.MainState> mainGuiStates = new ConcurrentHashMap<>();
    /** Open auto-sell GUIs, so a shutdown can return their items. */
    private final Set<AutoSellGui> openAutoSellGuis = ConcurrentHashMap.newKeySet();

    private record PendingChatInput(UUID listingId, long expiresAt) {}
    private record PendingSellInput(ItemStack itemSnapshot, long expiresAt) {}

    public GuiManager(DiamondHouse plugin) {
        this.plugin = plugin;
    }

    public void openMainGui(Player player, String initialSearch) {
        if (plugin.getAuctionManager().isPlayerBanned(player.getUniqueId())) {
            Messages.send(player, "general.banned-notice",
                    "%reason%", plugin.getAuctionManager().getBanReason(player.getUniqueId()));
            return;
        }
        MainAuctionGui gui = new MainAuctionGui(plugin, player);
        // Restore the player's previous filters/page (search overrides when given)
        MainAuctionGui.MainState state = mainGuiStates.get(player.getUniqueId());
        if (state != null) {
            gui.applyState(state);
        }
        if (initialSearch != null && !initialSearch.trim().isEmpty()) {
            gui.setSearch(initialSearch.trim());
        } else {
            gui.render();
        }
        player.openInventory(gui.getInventory());
        TextUtil.playSound(player, plugin.getPluginConfig().getSoundOpenGui());
    }

    /** Re-renders an open main GUI (its Inventory object is recreated with a fresh title). */
    private void refreshMainGui(Player player, MainAuctionGui gui) {
        gui.render();
        player.openInventory(gui.getInventory());
        mainGuiStates.put(player.getUniqueId(), gui.captureState());
    }

    public void openAutoSell(Player player) {
        if (!plugin.getPluginConfig().isAutoSellEnabled()) {
            Messages.send(player, "general.feature-disabled");
            return;
        }
        if (plugin.getAuctionManager().isPlayerBanned(player.getUniqueId())) {
            Messages.send(player, "general.banned-notice",
                    "%reason%", plugin.getAuctionManager().getBanReason(player.getUniqueId()));
            return;
        }
        AutoSellGui gui = new AutoSellGui(plugin, player);
        openAutoSellGuis.add(gui);
        player.openInventory(gui.getInventory());
        TextUtil.playSound(player, plugin.getPluginConfig().getSoundOpenGui());
    }

    /** Returns every open auto-sell GUI's items to the claim box (plugin disable). */
    public void shutdownAutoSell() {
        for (AutoSellGui gui : openAutoSellGuis) {
            gui.returnItems(true);
        }
        openAutoSellGuis.clear();
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof AutoSellGui gui) {
            // Only the 36 sell slots accept items; buttons and the XP bar are protected.
            for (int rawSlot : event.getRawSlots()) {
                if (rawSlot < 54 && rawSlot >= AutoSellGui.SELL_SLOTS) {
                    event.setCancelled(true);
                    return;
                }
            }
            // The drag applies after this event; refresh the summary next tick on the player's region thread.
            SchedulerUtil.runPlayer(plugin, gui.getPlayer(), gui::render);
            return;
        }
        if (event.getView().getTopInventory().getHolder() instanceof MainAuctionGui ||
            event.getView().getTopInventory().getHolder() instanceof ConfirmBuyGui ||
            event.getView().getTopInventory().getHolder() instanceof ConfirmBidGui ||
            event.getView().getTopInventory().getHolder() instanceof MyListingsGui ||
            event.getView().getTopInventory().getHolder() instanceof MyBidsGui ||
            event.getView().getTopInventory().getHolder() instanceof AdminAuctionGui ||
            event.getView().getTopInventory().getHolder() instanceof ShulkerViewGui ||
            event.getView().getTopInventory().getHolder() instanceof BundleViewGui ||
            event.getView().getTopInventory().getHolder() instanceof MarketStatsGui ||
            event.getView().getTopInventory().getHolder() instanceof TransactionHistoryGui ||
            event.getView().getTopInventory().getHolder() instanceof ExpiredItemsGui) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        Object holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof MainAuctionGui mainGui) {
            event.setCancelled(true);
            handleMainGuiClick(player, mainGui, event);
        } else if (holder instanceof ConfirmBuyGui confirmGui) {
            event.setCancelled(true);
            handleConfirmBuyClick(player, confirmGui, event);
        } else if (holder instanceof ConfirmBidGui confirmBidGui) {
            event.setCancelled(true);
            handleConfirmBidClick(player, confirmBidGui, event);
        } else if (holder instanceof MyListingsGui myListingsGui) {
            event.setCancelled(true);
            handleMyListingsClick(player, myListingsGui, event);
        } else if (holder instanceof MyBidsGui myBidsGui) {
            event.setCancelled(true);
            handleMyBidsClick(player, myBidsGui, event);
        } else if (holder instanceof AdminAuctionGui adminGui) {
            event.setCancelled(true);
            handleAdminGuiClick(player, adminGui, event);
        } else if (holder instanceof MarketStatsGui statsGui) {
            event.setCancelled(true);
            if (event.getRawSlot() == 22) {
                openMainGui(player, null);
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
            }
        } else if (holder instanceof TransactionHistoryGui historyGui) {
            event.setCancelled(true);
            if (event.getRawSlot() == 49) {
                openMainGui(player, null);
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
            } else if (event.getRawSlot() == 48 && historyGui.getPage() > 0) {
                historyGui.setPage(historyGui.getPage() - 1);
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            } else if (event.getRawSlot() == 50) {
                int before = historyGui.getPage();
                historyGui.setPage(before + 1);
                if (historyGui.getPage() != before) {
                    TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
                }
            }
        } else if (holder instanceof ShulkerViewGui ||
                   holder instanceof BundleViewGui) {
            event.setCancelled(true);
            if (event.getRawSlot() == 31) {
                openMainGui(player, null);
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
            }
        } else if (holder instanceof ExpiredItemsGui expiredGui) {
            event.setCancelled(true);
            handleExpiredClick(player, expiredGui, event);
        } else if (holder instanceof AutoSellGui autoGui) {
            handleAutoSellClick(player, autoGui, event);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof AutoSellGui gui) {
            gui.returnItems(false);
            openAutoSellGuis.remove(gui);
        }
    }

    private void handleAutoSellClick(Player player, AutoSellGui gui, InventoryClickEvent event) {
        int rawSlot = event.getRawSlot();

        if (rawSlot < AutoSellGui.SELL_SLOTS) {
            if (event.isShiftClick()) {
                event.setCancelled(true);
                ItemStack current = event.getCurrentItem();
                if (current == null || current.getType().isAir()) return;
                var leftover = player.getInventory().addItem(current.clone());
                if (leftover.isEmpty()) {
                    event.setCurrentItem(null);
                } else {
                    int remaining = 0;
                    for (ItemStack left : leftover.values()) remaining += left.getAmount();
                    ItemStack rest = current.clone();
                    rest.setAmount(remaining);
                    event.setCurrentItem(rest);
                }
                gui.render();
            } else {
                // Normal play/remove applies after this event; refresh the summary next tick.
                SchedulerUtil.runPlayer(plugin, player, gui::render);
            }
            return;
        }

        if (rawSlot >= 54) {
            if (event.getClick() == ClickType.DOUBLE_CLICK
                    || event.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
                // Prevent pulling items silently out of SELL_SLOTS without refreshing the preview.
                event.setCancelled(true);
                return;
            }
            if (event.isShiftClick()) {
                event.setCancelled(true);
                ItemStack current = event.getCurrentItem();
                if (current == null || current.getType().isAir()) return;
                int free = gui.firstFreeSellSlot();
                if (free < 0) {
                    Messages.send(player, "autosell.full");
                    return;
                }
                gui.getInventory().setItem(free, current.clone());
                event.setCurrentItem(null);
                gui.render();
            } else {
                SchedulerUtil.runPlayer(plugin, player, gui::render);
            }
            return;
        }

        // Control row and XP bar.
        event.setCancelled(true);
        if (rawSlot == AutoSellGui.SLOT_SELL) {
            gui.sellAll(player);
        } else if (rawSlot == AutoSellGui.SLOT_CLOSE) {
            player.closeInventory();
        }
    }

    private void handleMainGuiClick(Player player, MainAuctionGui gui, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= 54) return;

        if (slot < 45) {
            if (!player.hasPermission("diamondhouse.admin")) {
                Messages.send(player, "general.no-permission");
                player.closeInventory();
                return;
            }
            UUID listingId = gui.getListingAt(slot);
            if (listingId == null) return;

            AuctionItem item = plugin.getAuctionManager().getListing(listingId);
            if (item == null || item.isExpired()) {
                Messages.send(player, "listings.listing-not-available");
                refreshMainGui(player, gui);
                return;
            }

            // Right-click inspection for Shulker Box or Bundle (feature-gated)
            if (event.isRightClick()) {
                if (AuctionItem.isShulkerBox(item.getItem())) {
                    if (!plugin.getPluginConfig().isShulkerInspectionEnabled()) {
                        Messages.send(player, "general.feature-disabled");
                        return;
                    }
                    player.openInventory(new ShulkerViewGui(plugin, player, item.getItem()).getInventory());
                    TextUtil.playSound(player, "BLOCK_SHULKER_BOX_OPEN");
                    return;
                } else if (AuctionItem.isBundle(item.getItem())) {
                    if (!plugin.getPluginConfig().isBundleInspectionEnabled()) {
                        Messages.send(player, "general.feature-disabled");
                        return;
                    }
                    player.openInventory(new BundleViewGui(plugin, player, item.getItem()).getInventory());
                    TextUtil.playSound(player, "ITEM_BUNDLE_DROP_CONTENTS");
                    return;
                }
            }

            if (item.getSellerUuid().equals(player.getUniqueId())) {
                // Own item
                boolean cancelled = plugin.getAuctionManager().cancelListing(player, listingId);
                if (cancelled) {
                    Messages.send(player, "listings.listing-cancelled");
                    TextUtil.playSound(player, plugin.getPluginConfig().getSoundCancel());
                    refreshMainGui(player, gui);
                }
            } else {
                if (item.isBIDAuction()) {
                    // Open Bidding dialog
                    player.openInventory(new ConfirmBidGui(plugin, player, listingId).getInventory());
                    TextUtil.playSound(player, "UI_BUTTON_CLICK");
                } else {
                    // Open Buy confirmation dialog
                    player.openInventory(new ConfirmBuyGui(plugin, player, listingId).getInventory());
                    TextUtil.playSound(player, "UI_BUTTON_CLICK");
                }
            }
            return;
        }

        // Route by the configured slots (validated to 45-53 in PluginConfig).
        com.diamondhouse.config.PluginConfig cfg = plugin.getPluginConfig();

        if (slot == cfg.getSlotProfile()) { // Profile head
            if (event.isRightClick()) {
                if (!cfg.isMarketStatsEnabled()) {
                    Messages.send(player, "general.feature-disabled");
                    return;
                }
                player.openInventory(new MarketStatsGui(plugin, player).getInventory());
            } else if (event.isShiftClick()) {
                promptSellHandItem(player);
                return;
            } else {
                refreshMainGui(player, gui);
            }
            TextUtil.playSound(player, "UI_BUTTON_CLICK");
            return;
        }

        if (slot == cfg.getSlotSearch()) { // Search
            if (event.isRightClick()) {
                gui.setSearch(null);
                refreshMainGui(player, gui);
                TextUtil.playSound(player, "BLOCK_NOTE_BLOCK_PLING");
                Messages.send(player, "broadcasts.search-filter-cleared");
            } else {
                mainGuiStates.put(player.getUniqueId(), gui.captureState());
                pendingSearchPlayers.put(player.getUniqueId(), System.currentTimeMillis() + 30000L);
                player.closeInventory();
                Messages.send(player, "broadcasts.search-prompt");
                TextUtil.playSound(player, "ENTITY_EXPERIENCE_ORB_PICKUP");
            }
            return;
        }

        if (slot == cfg.getSlotFilter()) { // Advanced Filters
            if (!cfg.isAdvancedFiltersEnabled()) {
                return;
            }
            if (event.isShiftClick() && event.isLeftClick()) {
                gui.cycleRarity();
            } else if (event.isShiftClick() && event.isRightClick()) {
                gui.cycleSpecial();
            } else if (event.isRightClick()) {
                gui.cycleBinFilter();
            } else {
                gui.cycleCategory();
            }
            refreshMainGui(player, gui);
            TextUtil.playSound(player, "UI_BUTTON_CLICK");
            return;
        }

        if (slot == cfg.getSlotPreviousPage()) { // Previous Page
            if (gui.getPage() > 0) {
                gui.setPage(gui.getPage() - 1);
                refreshMainGui(player, gui);
                TextUtil.playSound(player, cfg.getSoundPageTurn());
            }
            return;
        }

        if (slot == cfg.getSlotRefresh()) { // Refresh & Sort
            if (event.isRightClick()) {
                gui.cycleSort();
            }
            refreshMainGui(player, gui);
            TextUtil.playSound(player, "UI_BUTTON_CLICK");
            return;
        }

        if (slot == cfg.getSlotNextPage()) { // Next Page
            int before = gui.getPage();
            gui.setPage(before + 1);
            refreshMainGui(player, gui);
            if (gui.getPage() != before) {
                TextUtil.playSound(player, cfg.getSoundPageTurn());
            }
            return;
        }

        if (slot == cfg.getSlotMyListings()) { // My Listings & Bids
            if (event.isShiftClick()) {
                promptSellHandItem(player);
                return;
            }
            if (event.isRightClick()) {
                player.openInventory(new MyBidsGui(plugin, player).getInventory());
            } else {
                player.openInventory(new MyListingsGui(plugin, player).getInventory());
            }
            TextUtil.playSound(player, "UI_BUTTON_CLICK");
            return;
        }

        if (slot == cfg.getSlotExpired()) { // Expired
            player.openInventory(new ExpiredItemsGui(plugin, player).getInventory());
            TextUtil.playSound(player, "UI_BUTTON_CLICK");
            return;
        }

        if (slot == cfg.getSlotCollectionBox()) { // Collection Box
            claimDiamonds(player);
            refreshMainGui(player, gui);
        }
    }

    /** Currency display name of a listing (fallback "Diamonds" when it vanished). */
    private String listingCurrencyName(UUID listingId) {
        AuctionItem item = plugin.getAuctionManager().getListing(listingId);
        return item != null ? item.getCurrency().getDefaultName() : "Diamonds";
    }

    private void handleConfirmBuyClick(Player player, ConfirmBuyGui gui, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        if (slot == 11 || slot == 12) {
            AuctionManager.PurchaseResult result = plugin.getAuctionManager().purchaseListing(player, gui.getListingId());
            switch (result) {
                case SUCCESS:
                    Messages.send(player, "transactions.purchase-success");
                    TextUtil.playSound(player, plugin.getPluginConfig().getSoundPurchase());
                    openMainGui(player, null);
                    break;
                case INSUFFICIENT_FUNDS:
                    Messages.send(player, "general.insufficient-funds", "%currency%", listingCurrencyName(gui.getListingId()));
                    TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
                    player.closeInventory();
                    break;
                case CANNOT_BUY_OWN:
                    Messages.send(player, "listings.cannot-buy-own");
                    player.closeInventory();
                    break;
                case BANNED:
                    Messages.send(player, "general.banned-notice",
                            "%reason%", plugin.getAuctionManager().getBanReason(player.getUniqueId()));
                    TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
                    player.closeInventory();
                    break;
                case CANCELLED:
                    Messages.send(player, "general.action-blocked");
                    TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
                    openMainGui(player, null);
                    break;
                case NOT_FOUND:
                default:
                    Messages.send(player, "listings.listing-not-available");
                    openMainGui(player, null);
                    break;
            }
        } else if (slot == 14 || slot == 15) {
            openMainGui(player, null);
            TextUtil.playSound(player, "UI_BUTTON_CLICK");
        }
    }

    private void handleConfirmBidClick(Player player, ConfirmBidGui gui, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        AuctionItem item = plugin.getAuctionManager().getListing(gui.getListingId());
        if (item == null || item.isExpired()) {
            Messages.send(player, "listings.listing-not-available");
            openMainGui(player, null);
            return;
        }

        if (slot == 11) {
            // Place minimum bid (config key: economy.bid-increase-percent)
            int minBid = item.getNextMinBid(plugin.getPluginConfig().getBidIncreasePercent());
            executeBid(player, gui.getListingId(), minBid);
        } else if (slot == 12) {
            // Place custom bid via chat (30s window)
            pendingBidPlayers.put(player.getUniqueId(), new PendingChatInput(gui.getListingId(), System.currentTimeMillis() + 30000L));
            player.closeInventory();
            int minBid = item.getNextMinBid(plugin.getPluginConfig().getBidIncreasePercent());
            Messages.send(player, "broadcasts.bid-prompt", "%min_bid%", TextUtil.formatDiamonds(minBid));
            TextUtil.playSound(player, "ENTITY_EXPERIENCE_ORB_PICKUP");
        } else if (slot == 15) {
            openMainGui(player, null);
            TextUtil.playSound(player, "UI_BUTTON_CLICK");
        }
    }

    private void executeBid(Player player, UUID listingId, int amount) {
        AuctionManager.BidResult result = plugin.getAuctionManager().placeBid(player, listingId, amount);
        switch (result) {
            case SUCCESS:
                openMainGui(player, null);
                break;
            case INSUFFICIENT_FUNDS:
                Messages.send(player, "general.insufficient-funds", "%currency%", listingCurrencyName(listingId));
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
                player.closeInventory();
                break;
            case BID_TOO_LOW:
                Messages.send(player, "bids.bid-too-low-simple");
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
                break;
            case BID_TOO_HIGH:
                Messages.send(player, "bids.bid-too-high");
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
                break;
            case ALREADY_TOP_BID:
                Messages.send(player, "bids.already-top-bid");
                break;
            case CANNOT_BID_OWN:
                Messages.send(player, "bids.cannot-bid-own");
                player.closeInventory();
                break;
            case BANNED:
                Messages.send(player, "general.banned-notice",
                        "%reason%", plugin.getAuctionManager().getBanReason(player.getUniqueId()));
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
                player.closeInventory();
                break;
            case CANCELLED:
                Messages.send(player, "general.action-blocked");
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundError());
                openMainGui(player, null);
                break;
            case NOT_FOUND:
            case EXPIRED:
            default:
                Messages.send(player, "listings.listing-not-available");
                openMainGui(player, null);
                break;
        }
    }

    private void handleMyListingsClick(Player player, MyListingsGui gui, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        if (slot == 45) {
            promptSellHandItem(player);
            return;
        }
        if (slot == 49) {
            openMainGui(player, null);
            return;
        }
        if (slot == 48 && gui.getPage() > 0) {
            gui.setPage(gui.getPage() - 1);
            TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            return;
        }
        if (slot == 50) {
            int before = gui.getPage();
            gui.setPage(before + 1);
            if (gui.getPage() != before) {
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            }
            return;
        }

        if (slot < 45) {
            if (!player.hasPermission("diamondhouse.admin")) {
                Messages.send(player, "general.no-permission");
                player.closeInventory();
                return;
            }
            UUID listingId = gui.getListingAt(slot);
            if (listingId != null) {
                boolean cancelled = plugin.getAuctionManager().cancelListing(player, listingId);
                if (cancelled) {
                    Messages.send(player, "listings.listing-cancelled");
                    TextUtil.playSound(player, plugin.getPluginConfig().getSoundCancel());
                    gui.render();
                }
            }
        }
    }

    private void handleMyBidsClick(Player player, MyBidsGui gui, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        if (slot == 49) {
            openMainGui(player, null);
            return;
        }
        if (slot == 48 && gui.getPage() > 0) {
            gui.setPage(gui.getPage() - 1);
            TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            return;
        }
        if (slot == 50) {
            int before = gui.getPage();
            gui.setPage(before + 1);
            if (gui.getPage() != before) {
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            }
            return;
        }

        if (slot < 45) {
            if (!player.hasPermission("diamondhouse.admin")) {
                Messages.send(player, "general.no-permission");
                player.closeInventory();
                return;
            }
            UUID listingId = gui.getListingAt(slot);
            if (listingId != null) {
                player.openInventory(new ConfirmBidGui(plugin, player, listingId).getInventory());
                TextUtil.playSound(player, "UI_BUTTON_CLICK");
            }
        }
    }

    private void handleAdminGuiClick(Player player, AdminAuctionGui gui, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        if (slot == 49) {
            openMainGui(player, null);
            return;
        }
        if (slot == 48 && gui.getPage() > 0) {
            gui.setPage(gui.getPage() - 1);
            TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            return;
        }
        if (slot == 50) {
            int before = gui.getPage();
            gui.setPage(before + 1);
            if (gui.getPage() != before) {
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            }
            return;
        }

        if (slot < 45) {
            if (!player.hasPermission("diamondhouse.admin")) {
                Messages.send(player, "general.no-permission");
                player.closeInventory();
                return;
            }
            UUID listingId = gui.getListingAt(slot);
            if (listingId == null) return;

            AuctionItem item = plugin.getAuctionManager().getListing(listingId);
            if (item == null) {
                gui.render();
                return;
            }

            if (event.isRightClick()) {
                // Delete auction permanently (item is destroyed, bidders refunded)
                boolean done = plugin.getAuctionManager().cancelListing(player, listingId, false, "ADMIN_DELETE");
                if (done) {
                    Messages.send(player, "admin.admin-auction-deleted");
                    TextUtil.playSound(player, "ENTITY_ITEM_BREAK");
                }
                gui.render();
            } else {
                // Force expire: item returns to the seller's claim box
                boolean done = plugin.getAuctionManager().cancelListing(player, listingId, true, "ADMIN_EXPIRE");
                if (done) {
                    Messages.send(player, "admin.admin-auction-expired");
                    TextUtil.playSound(player, "BLOCK_ANVIL_USE");
                }
                gui.render();
            }
        }
    }

    private void handleExpiredClick(Player player, ExpiredItemsGui gui, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        if (slot == 49) {
            openMainGui(player, null);
            return;
        }
        if (slot == 48 && gui.getPage() > 0) {
            gui.setPage(gui.getPage() - 1);
            TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            return;
        }
        if (slot == 50) {
            int before = gui.getPage();
            gui.setPage(before + 1);
            if (gui.getPage() != before) {
                TextUtil.playSound(player, plugin.getPluginConfig().getSoundPageTurn());
            }
            return;
        }

        if (slot < 45) {
            UUID entryId = gui.getEntryAt(slot);
            if (entryId != null) {
                gui.claimItem(entryId);
            }
        }
    }

    /**
     * Claims every currency waiting in the collection box into the player's
     * inventory; anything that does not fit stays in the box (never dropped).
     */
    public void claimDiamonds(Player player) {
        AccountData account = plugin.getAuctionManager().getAccount(player.getUniqueId());
        boolean claimedAny = false;
        boolean overflowed = false;

        // Diamonds
        int diamonds = account.withdrawAllDiamonds();
        if (diamonds > 0) {
            claimedAny = true;
            int failed = DiamondEconomy.deposit(player, diamonds, plugin.getPluginConfig().getDiamondsPerBlock());
            if (failed > 0) {
                account.addDiamonds(failed);
                overflowed = true;
            }
            sendClaimResult(player, failed, plugin.getPluginConfig().getCurrencyName(),
                    String.valueOf(diamonds - failed), String.valueOf(failed));
        }

        if (!claimedAny) {
            Messages.send(player, "banking.claim-empty");
            return;
        }

        TextUtil.playSound(player, "ENTITY_ITEM_PICKUP");
        SchedulerUtil.runAsync(plugin, () -> plugin.getAuctionManager().save());
    }

    private void sendClaimResult(Player player, int failed, String currencyName,
                                 String givenDisplay, String overflowDisplay) {
        if (failed > 0) {
            Messages.send(player, "banking.claim-overflow",
                    "%amount%", givenDisplay, "%currency%", currencyName, "%overflow%", overflowDisplay);
        } else {
            Messages.send(player, "banking.claim-success",
                    "%amount%", givenDisplay, "%currency%", currencyName);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        String message = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        UUID uuid = player.getUniqueId();

        // Pending custom bid (30s window)
        PendingChatInput bidInput = pendingBidPlayers.remove(uuid);
        if (bidInput != null) {
            event.setCancelled(true);
            boolean expired = System.currentTimeMillis() > bidInput.expiresAt();
            if (expired) {
                SchedulerUtil.runPlayer(plugin, player, () -> {
                    Messages.send(player, "broadcasts.bid-cancelled");
                    openMainGui(player, null);
                });
                return;
            }
            if (message.equalsIgnoreCase("cancel")) {
                SchedulerUtil.runPlayer(plugin, player, () -> {
                    Messages.send(player, "broadcasts.bid-cancelled");
                    openMainGui(player, null);
                });
                return;
            }
            try {
                int bidAmount = Integer.parseInt(message);
                if (bidAmount <= 0) throw new NumberFormatException();
                UUID pendingBidId = bidInput.listingId();
                SchedulerUtil.runPlayer(plugin, player, () -> executeBid(player, pendingBidId, bidAmount));
            } catch (NumberFormatException e) {
                SchedulerUtil.runPlayer(plugin, player, () -> {
                    Messages.send(player, "general.invalid-amount");
                    openMainGui(player, null);
                });
            }
            return;
        }

        // Pending sell listing (30s window)
        PendingSellInput sellInput = pendingSellPlayers.remove(uuid);
        if (sellInput != null) {
            event.setCancelled(true);
            if (System.currentTimeMillis() > sellInput.expiresAt() || message.equalsIgnoreCase("cancel")) {
                SchedulerUtil.runPlayer(plugin, player, () -> {
                    Messages.send(player, "gui.sell-cancelled");
                    openMainGui(player, null);
                });
                return;
            }
            try {
                int price = Integer.parseInt(message.trim());
                if (price <= 0) throw new NumberFormatException();
                ItemStack expectedItem = sellInput.itemSnapshot();
                // Reuse the command path: it checks diamondhouse.sell, charges the
                // listing fee, removes the item and broadcasts the listing.
                SchedulerUtil.runPlayer(plugin, player, () -> {
                    ItemStack currentHand = player.getInventory().getItemInMainHand();
                    if (currentHand == null || currentHand.getType().isAir()
                            || !currentHand.isSimilar(expectedItem)
                            || currentHand.getAmount() < expectedItem.getAmount()) {
                        Messages.send(player, "gui.sell-hand-changed");
                        openMainGui(player, null);
                        return;
                    }
                    plugin.getCommandHandler().listHandItemFromGui(player, price);
                    openMainGui(player, null);
                });
            } catch (NumberFormatException e) {
                SchedulerUtil.runPlayer(plugin, player, () ->
                        Messages.send(player, "gui.sell-invalid-price"));
                // Keep original expiry so invalid inputs cannot extend the prompt indefinitely.
                pendingSellPlayers.put(uuid, sellInput);
            }
            return;
        }

        // Pending search (30s window)
        Long expiry = pendingSearchPlayers.remove(uuid);
        if (expiry != null) {
            event.setCancelled(true);
            if (System.currentTimeMillis() > expiry) {
                // The prompt timed out: say so and reopen instead of leaking text to chat
                SchedulerUtil.runPlayer(plugin, player, () -> {
                    Messages.send(player, "broadcasts.search-cancelled");
                    openMainGui(player, null);
                });
                return;
            }
            if (message.equalsIgnoreCase("cancel")) {
                SchedulerUtil.runPlayer(plugin, player, () -> {
                    Messages.send(player, "broadcasts.search-cancelled");
                    openMainGui(player, null);
                });
            } else {
                SchedulerUtil.runPlayer(plugin, player, () -> openMainGui(player, message));
            }
        }
    }

    public void promptSellHandItem(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            Messages.send(player, "general.no-item-in-hand");
            TextUtil.playSound(player, "ENTITY_VILLAGER_NO");
            return;
        }

        player.closeInventory();
        pendingSellPlayers.put(player.getUniqueId(), new PendingSellInput(hand.clone(), System.currentTimeMillis() + 30000L));
        Messages.send(player, "gui.sell-prompt", "%item%", formatItemName(hand.getType()));
        TextUtil.playSound(player, "UI_BUTTON_CLICK");
    }

    private String formatItemName(Material mat) {
        String[] parts = mat.name().toLowerCase().split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (!p.isEmpty()) sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1)).append(" ");
        }
        return sb.toString().trim();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof AutoSellGui gui) {
            gui.returnItems(false);
            openAutoSellGuis.remove(gui);
        }
        pendingSearchPlayers.remove(uuid);
        pendingBidPlayers.remove(uuid);
        pendingSellPlayers.remove(uuid);
        mainGuiStates.remove(uuid);
    }
}
