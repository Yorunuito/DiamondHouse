package com.diamondhouse.trade;

import com.diamondhouse.DiamondHouse;
import com.diamondhouse.config.Messages;
import com.diamondhouse.util.SchedulerUtil;
import com.diamondhouse.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class RemoteTradeManager implements Listener {

    private final DiamondHouse plugin;
    // Receiver UUID -> Request
    private final Map<UUID, TradeRequest> pendingRequests = new ConcurrentHashMap<>();
    private final List<TradeSession> activeSessions = new CopyOnWriteArrayList<>();
    /** Basic anti-spam: one request per sender every five seconds. */
    private final Map<UUID, Long> lastRequestAt = new ConcurrentHashMap<>();

    public static class TradeRequest {
        public UUID senderUuid;
        public String senderName;
        public long requestTime;

        public TradeRequest(UUID senderUuid, String senderName) {
            this.senderUuid = senderUuid;
            this.senderName = senderName;
            this.requestTime = System.currentTimeMillis();
        }

        public boolean isExpired() {
            return System.currentTimeMillis() - requestTime > 60000L;
        }
    }

    public RemoteTradeManager(DiamondHouse plugin) {
        this.plugin = plugin;
    }

    public boolean requestTrade(Player sender, Player target) {
        if (sender.getUniqueId().equals(target.getUniqueId())) {
            Messages.send(sender, "trade.self-forbidden");
            return false;
        }
        if (plugin.getAuctionManager().isPlayerBanned(sender.getUniqueId())) {
            Messages.send(sender, "trade.sender-banned");
            return false;
        }
        if (plugin.getAuctionManager().isPlayerBanned(target.getUniqueId())) {
            Messages.send(sender, "trade.target-banned", "%player%", target.getName());
            return false;
        }

        if (isInTrade(sender)) {
            Messages.send(sender, "trade.sender-in-trade");
            return false;
        }

        if (isInTrade(target)) {
            Messages.send(sender, "trade.target-in-trade", "%player%", target.getName());
            return false;
        }

        long now = System.currentTimeMillis();
        Long last = lastRequestAt.get(sender.getUniqueId());
        if (last != null && now - last < 5000L) {
            Messages.send(sender, "trade.request-cooldown");
            return false;
        }
        lastRequestAt.put(sender.getUniqueId(), now);

        pendingRequests.put(target.getUniqueId(), new TradeRequest(sender.getUniqueId(), sender.getName()));

        Messages.send(sender, "trade.request-sent", "%player%", target.getName());
        TextUtil.playSound(sender, "BLOCK_NOTE_BLOCK_PLING");

        // Clickable interactive trade notification using native Paper Adventure Components (1.20.4 – 26.4)
        LegacyComponentSerializer legacy = LegacyComponentSerializer.legacySection();
        Component accept = legacy.deserialize(TextUtil.color("&a&l[✔ ACCEPT]"))
                .clickEvent(ClickEvent.runCommand("/trade accept " + sender.getName()))
                .hoverEvent(HoverEvent.showText(legacy.deserialize(TextUtil.color("&aClick: " + sender.getName()))));
        Component deny = legacy.deserialize(TextUtil.color("&c&l[✖ DENY]"))
                .clickEvent(ClickEvent.runCommand("/trade deny"))
                .hoverEvent(HoverEvent.showText(legacy.deserialize(TextUtil.color("&cClick: deny"))));
        Component prompt = legacy.deserialize(TextUtil.color("&7Action: "))
                .append(accept)
                .append(Component.text("   "))
                .append(deny);

        SchedulerUtil.runPlayer(plugin, target, () -> {
            if (!target.isOnline()) return;
            target.sendMessage(TextUtil.color("&8&m--------------------------------------------------"));
            Messages.send(target, "trade.request-incoming", "%player%", sender.getName());
            target.sendMessage(prompt);
            target.sendMessage(TextUtil.color("&8&m--------------------------------------------------"));
            TextUtil.playSound(target, "ENTITY_EXPERIENCE_ORB_PICKUP");
        });
        return true;
    }

    public boolean acceptTrade(Player receiver, String specificPlayer) {
        TradeRequest req = pendingRequests.get(receiver.getUniqueId());
        if (req == null || req.isExpired()) {
            pendingRequests.remove(receiver.getUniqueId());
            Messages.send(receiver, "trade.no-pending");
            return false;
        }

        if (specificPlayer != null && !req.senderName.equalsIgnoreCase(specificPlayer)) {
            Messages.send(receiver, "trade.no-pending-from", "%player%", specificPlayer);
            return false;
        }

        Player sender = Bukkit.getPlayer(req.senderUuid);
        if (sender == null || !sender.isOnline()) {
            Messages.send(receiver, "trade.sender-offline");
            pendingRequests.remove(receiver.getUniqueId());
            return false;
        }

        // The receiver may have entered another trade while this request was pending.
        if (isInTrade(receiver) || isInTrade(sender)) {
            Messages.send(receiver, "trade.already-active");
            pendingRequests.remove(receiver.getUniqueId());
            return false;
        }
        if (plugin.getAuctionManager().isPlayerBanned(receiver.getUniqueId())
                || plugin.getAuctionManager().isPlayerBanned(sender.getUniqueId())) {
            Messages.send(receiver, "trade.banned-unavailable");
            pendingRequests.remove(receiver.getUniqueId());
            return false;
        }

        pendingRequests.remove(receiver.getUniqueId());

        TradeSession session = new TradeSession(plugin, this, sender, receiver);
        activeSessions.add(session);
        return true;
    }

    public boolean denyTrade(Player receiver) {
        TradeRequest req = pendingRequests.remove(receiver.getUniqueId());
        if (req == null || req.isExpired()) {
            Messages.send(receiver, "trade.no-pending");
            return false;
        }

        Player sender = Bukkit.getPlayer(req.senderUuid);
        if (sender != null && sender.isOnline()) {
            final String receiverName = receiver.getName();
            SchedulerUtil.runPlayer(plugin, sender, () -> {
                Messages.send(sender, "trade.declined-sender", "%player%", receiverName);
                TextUtil.playSound(sender, "ENTITY_VILLAGER_NO");
            });
        }
        Messages.send(receiver, "trade.declined-receiver", "%player%", req.senderName);
        return true;
    }

    public boolean isInTrade(Player player) {
        return getSession(player) != null;
    }

    public TradeSession getSession(Player player) {
        for (TradeSession s : activeSessions) {
            if (s.involves(player)) return s;
        }
        return null;
    }

    public void endSession(TradeSession session) {
        activeSessions.remove(session);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        TradeSession session = getSession(player);
        if (session != null) {
            session.handleClick(event, player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        TradeSession session = getSession(player);
        if (session != null) {
            session.handleDrag(event, player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        TradeSession session = getSession(player);
        if (session != null) {
            session.handleClose(event);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        pendingRequests.remove(player.getUniqueId());
        lastRequestAt.remove(player.getUniqueId());
        TradeSession session = getSession(player);
        if (session != null) {
            session.cancelTrade(Messages.get("trade.cancelled-disconnect"));
        }
    }

    /** Returns every open trade's items and clears state (plugin disable/reload). */
    public void shutdown() {
        for (TradeSession session : new ArrayList<>(activeSessions)) {
            session.cancelTrade(Messages.get("trade.cancelled-shutdown"));
        }
        activeSessions.clear();
        pendingRequests.clear();
        lastRequestAt.clear();
    }
}
