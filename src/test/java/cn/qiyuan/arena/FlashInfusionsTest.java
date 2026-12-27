package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

final class FlashInfusionsTest {
    @Test void stormLevelsUseTheOriginalSixAndTwentyFourPercentRanges() {
        assertEquals(3, FlashInfusions.stormLevel(0));
        assertEquals(3, FlashInfusions.stormLevel(Math.nextDown(.06)));
        assertEquals(2, FlashInfusions.stormLevel(.06));
        assertEquals(2, FlashInfusions.stormLevel(Math.nextDown(.30)));
        assertEquals(1, FlashInfusions.stormLevel(.30));
        assertEquals(1, FlashInfusions.stormLevel(Math.nextDown(1.0)));
    }

    @Test void potionSlotsRefillIndependentlyAndNeverReplaceAnActiveCharge() {
        assertEquals(1, FlashInfusions.freeSlot(0, 0));
        assertEquals(2, FlashInfusions.freeSlot(3, 0));
        assertEquals(0, FlashInfusions.freeSlot(1, 3));
        assertEquals(1, FlashInfusions.freeSlot(0, 1));
    }

    @Test void weaponMaterialsMatchBothRoutesAndRejectPlanksAndWrongTiers() {
        check("WOODEN", Material.OAK_LOG, .30, .10, .10, .30);
        check("WOODEN", Material.STRIPPED_BAMBOO_BLOCK, .30, .10, .10, .30);
        check("WOODEN", Material.CRIMSON_HYPHAE, .30, .10, .10, .30);
        check("STONE", Material.COBBLESTONE, .30, .15, .15, .30);
        check("COPPER", Material.COPPER_BLOCK, .30, .10, .10, .30);
        check("GOLDEN", Material.GOLD_BLOCK, .55, .25, .20, .40);
        check("IRON", Material.IRON_BLOCK, .45, .20, .30, .80);
        check("DIAMOND", Material.DIAMOND_BLOCK, .40, .25, .40, 1);
        check("NETHERITE", Material.NETHERITE_INGOT, .35, .30, 1, 2);
        assertNull(FlashInfusions.material(Material.WOODEN_SWORD, Material.OAK_PLANKS));
        assertNull(FlashInfusions.material(Material.DIAMOND_SWORD, Material.DIAMOND));
        assertNull(FlashInfusions.material(Material.NETHERITE_SWORD, Material.DIAMOND_BLOCK));
        assertNull(FlashInfusions.material(Material.NETHERITE_PICKAXE, Material.NETHERITE_INGOT));
    }

    private static void check(String tier, Material catalyst, double speed, double loss, double damage, double cost) {
        assertEquals(new FlashInfusions.Upgrade(speed, loss),
                FlashInfusions.material(Material.valueOf(tier + "_SWORD"), catalyst));
        assertEquals(new FlashInfusions.Upgrade(damage, cost),
                FlashInfusions.material(Material.valueOf(tier + "_AXE"), catalyst));
    }

    @Test void axeResistanceReducesTheActualTierBonus() {
        for (int armor = 0; armor <= 4; armor++)
            assertEquals(FlashRules.axeMultiplier(armor), FlashInfusions.multiplier(.4, armor), 1e-12);
        assertEquals(2, FlashInfusions.multiplier(1, 0));
        assertEquals(.65, FlashInfusions.multiplier(1, 4), 1e-12);
        assertEquals(1 / 1.1, FlashInfusions.multiplier(.1, 1), 1e-12);
    }
}
