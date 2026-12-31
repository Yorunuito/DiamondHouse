package com.diamondhouse;

import com.diamondhouse.economy.DiamondEconomy;
import com.diamondhouse.manager.AuctionManager;
import com.diamondhouse.model.AuctionItem;
import com.diamondhouse.util.TextUtil;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class DiamondEconomySelfCheck {

    @Test
    public void testDiamondFormatting() {
        assertEquals("5 Diamonds", TextUtil.formatDiamonds(5));
        assertEquals("9 Diamonds (1x Block)", TextUtil.formatDiamonds(9));
        assertEquals("15 Diamonds (1x Block + 6x Diamond)", TextUtil.formatDiamonds(15));
        assertEquals("18 Diamonds (2x Block)", TextUtil.formatDiamonds(18));
    }

    @Test
    public void testDurationFormatting() {
        assertEquals("Monteghi", TextUtil.formatDuration(0));
        assertEquals("Monteghi", TextUtil.formatDuration(-500));
        assertTrue(TextUtil.formatDuration(1000L * 60 * 60 * 2).contains("2h"));
        assertTrue(TextUtil.formatDuration(1000L * 60 * 5).contains("5m"));
    }

    @Test
    public void testBlockConversionMath() {
        int price = 14;
        int blocks = price / DiamondEconomy.DIAMONDS_PER_BLOCK;
        int singles = price % DiamondEconomy.DIAMONDS_PER_BLOCK;
        assertEquals(1, blocks);
        assertEquals(5, singles);

        int change = DiamondEconomy.DIAMONDS_PER_BLOCK - singles;
        assertEquals(4, change);
    }

    @Test
    public void testCategoryMatching() {
        assertTrue(AuctionManager.Category.WEAPONS_TOOLS.matches(Material.DIAMOND_SWORD));
        assertTrue(AuctionManager.Category.WEAPONS_TOOLS.matches(Material.BOW));
        assertTrue(AuctionManager.Category.ARMOR.matches(Material.NETHERITE_CHESTPLATE));
        assertTrue(AuctionManager.Category.ARMOR.matches(Material.SHIELD));
        assertTrue(AuctionManager.Category.BLOCKS.matches(Material.STONE));
        assertTrue(AuctionManager.Category.CONSUMABLES.matches(Material.GOLDEN_APPLE));
        assertTrue(AuctionManager.Category.ALL.matches(Material.DIRT));
    }

    @Test
    public void testBidCalculation() {
        // Auction item with starting price 10
        ItemStack dummy = new ItemStack(Material.DIAMOND_SWORD);
        AuctionItem item = new AuctionItem(UUID.randomUUID(), UUID.randomUUID(), "Seller", 10, dummy,
                System.currentTimeMillis(), System.currentTimeMillis() + 100000L, true);

        // Before any bids: next min bid is starting price (10)
        assertEquals(10, item.getNextMinBid(25.0));
    }
}
