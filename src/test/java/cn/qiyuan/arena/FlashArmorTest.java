package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;
import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;

final class FlashArmorTest {
    private static final FlashArmor.Profile NONE = new FlashArmor.Profile(false, 0, 0, false, false);

    @Test void appleBonusesArePerSlotTotalsAndRoutesCannotMix() {
        assertEquals(1, FlashArmor.nextAppleLevel(null, 0, "normal"));
        assertEquals(2, FlashArmor.nextAppleLevel("normal", 1, "normal"));
        assertEquals(3, FlashArmor.nextAppleLevel("normal", 2, "normal"));
        assertEquals(0, FlashArmor.nextAppleLevel("normal", 3, "normal"));
        assertEquals(0, FlashArmor.nextAppleLevel("normal", 1, "enchanted"));
        assertEquals(0, FlashArmor.nextAppleLevel("enchanted", 1, "normal"));
        assertEquals(0, FlashArmor.nextAppleLevel("enchanted", 2, "enchanted"));
        assertEquals(3, FlashArmor.bonus("normal", 1));
        assertEquals(8, FlashArmor.bonus("normal", 2));
        assertEquals(12, FlashArmor.bonus("normal", 3));
        assertEquals(5, FlashArmor.bonus("enchanted", 1));
        assertEquals(14, FlashArmor.bonus("enchanted", 2));
    }

    @Test void normalMeleeOnlyIncludesMaxedPiecesAndUsesStrictHealthThresholds() {
        var two = new FlashArmor.Profile(false, 2, 0, true, false);
        assertEquals(1.410, two.multiplier(false, 0.1999, NONE), 1e-12);
        assertEquals(1.210, two.multiplier(false, 0.20, NONE), 1e-12);
        assertEquals(1.210, two.multiplier(false, 0.4999, NONE), 1e-12);
        assertEquals(1, two.multiplier(false, 0.50, NONE), 1e-12);
        assertEquals(1.240, two.multiplier(true, 0.50, NONE), 1e-12);
    }

    @Test void evenUnfinishedArmorReducesOnlyItsOwnRouteOnTheAttacker() {
        var both = new FlashArmor.Profile(false, 1, 2, true, true);
        var unfinished = new FlashArmor.Profile(false, 0, 0, true, false);
        var onlyEnchanted = new FlashArmor.Profile(false, 0, 0, false, true);
        assertEquals(1, unfinished.multiplier(true, 0.1, both), 1e-12);
        assertEquals(1.62, both.multiplier(true, 1, NONE), 1e-12);
        assertEquals(1.59, both.multiplier(true, 1, unfinished), 1e-12);
        assertEquals(1.495, both.multiplier(true, 1, onlyEnchanted), 1e-12);
        assertEquals(1.465, both.multiplier(true, 1, both), 1e-12);
        assertEquals(1.15375, both.multiplier(false, 0.1, unfinished), 1e-12);
    }

    @Test void totemMultiplierAppliesOnceBeforeAppleBonuses() {
        var armor = new FlashArmor.Profile(true, 1, 1, true, true);
        assertEquals(0.9, armor.multiplier(false, 1, NONE), 1e-12);
        assertEquals(0.9 * 1.205, armor.multiplier(false, 0.1, NONE), 1e-12);
        assertEquals(1.15 * 1.37, armor.multiplier(true, 1, NONE), 1e-12);
    }

    @Test void totemRequiresStrictlyMoreThanHalfDurability() {
        assertTrue(FlashArmor.canRescue(49, 100));
        assertFalse(FlashArmor.canRescue(50, 100));
        assertTrue(FlashArmor.canRescue(50, 101));
        assertFalse(FlashArmor.canRescue(51, 101));
        assertFalse(FlashArmor.canRescue(100, 100));
    }

    @Test void tntHasFortyLayersPerPieceAndEightyPercentOverallCap() {
        assertEquals(0, FlashArmor.resistance(-1), 1e-12);
        assertEquals(0.005, FlashArmor.resistance(1), 1e-12);
        assertEquals(0.2, FlashArmor.resistance(40), 1e-12);
        assertEquals(0.8, FlashArmor.resistance(160), 1e-12);
        assertEquals(0.8, FlashArmor.resistance(Integer.MAX_VALUE), 1e-12);
    }

    @Test void materialInfusionRequiresWearableEquipmentAndMatchingCatalyst() {
        assertNull(FlashArmor.slot(Material.NETHERITE_SWORD));
        assertNull(FlashArmor.slot(Material.PAPER));
        assertEquals(EquipmentSlot.HEAD, FlashArmor.slot(Material.TURTLE_HELMET));
        assertEquals(EquipmentSlot.CHEST, FlashArmor.slot(Material.ELYTRA));
        assertEquals(EquipmentSlot.CHEST, FlashArmor.slot(Material.NETHERITE_CHESTPLATE));
        assertEquals(EquipmentSlot.LEGS, FlashArmor.slot(Material.COPPER_LEGGINGS));
        assertEquals(EquipmentSlot.FEET, FlashArmor.slot(Material.DIAMOND_BOOTS));
        assertEquals(Material.PHANTOM_MEMBRANE, FlashArmor.matchingMaterial(Material.ELYTRA));
        assertEquals(Material.COPPER_BLOCK, FlashArmor.matchingMaterial(Material.COPPER_LEGGINGS));
        assertEquals(Material.DIAMOND_BLOCK, FlashArmor.matchingMaterial(Material.DIAMOND_BOOTS));
        assertEquals(Material.NETHERITE_INGOT, FlashArmor.matchingMaterial(Material.NETHERITE_CHESTPLATE));
        assertEquals(Material.IRON_NUGGET, FlashArmor.matchingMaterial(Material.CHAINMAIL_HELMET));
    }
}
