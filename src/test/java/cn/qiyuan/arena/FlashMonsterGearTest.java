package cn.qiyuan.arena;

import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FlashMonsterGearTest {
    private static final class TestStack extends ItemStack {
        private final Material type;
        private final int amount;
        private final int sharpness;
        private final String customData;

        private TestStack(Material type, int amount, int sharpness, String customData) {
            this.type = type;
            this.amount = amount;
            this.sharpness = sharpness;
            this.customData = customData;
        }

        @Override
        public Material getType() {
            return type;
        }

        @Override
        public int getAmount() {
            return amount;
        }

        @Override
        public int getEnchantmentLevel(Enchantment enchantment) {
            return sharpness;
        }

        @Override
        public TestStack withType(Material nextType) {
            return new TestStack(nextType, amount, sharpness, customData);
        }
    }

    @Test
    void qualityWeightDefinesTheUpgradeRollBoundary() {
        assertFalse(FlashMonsterGear.succeedsUpgradeRoll(0, 0));
        assertFalse(FlashMonsterGear.succeedsUpgradeRoll(10, 10));
        assertTrue(FlashMonsterGear.succeedsUpgradeRoll(10, 9));
        assertTrue(FlashMonsterGear.succeedsUpgradeRoll(50, 49));
        assertFalse(FlashMonsterGear.succeedsUpgradeRoll(51, 0));
        assertFalse(FlashMonsterGear.succeedsUpgradeRoll(10, -1));
        assertFalse(FlashMonsterGear.succeedsUpgradeRoll(10, 100));
    }

    @Test
    void armorAndWeaponMaterialsAdvanceOneConfiguredTier() {
        assertEquals(Material.STONE_SWORD, FlashMonsterGear.nextTier(Material.WOODEN_SWORD));
        assertEquals(Material.CHAINMAIL_HELMET, FlashMonsterGear.nextTier(Material.LEATHER_HELMET));
        assertEquals(Material.IRON_CHESTPLATE, FlashMonsterGear.nextTier(Material.CHAINMAIL_CHESTPLATE));
        assertEquals(Material.COPPER_SPEAR, FlashMonsterGear.nextTier(Material.STONE_SPEAR));
        assertEquals(Material.NETHERITE_BOOTS, FlashMonsterGear.nextTier(Material.DIAMOND_BOOTS));
        assertNull(FlashMonsterGear.nextTier(Material.SHIELD));
    }

    @Test
    void tierChangePreservesTheStackAndEnchantmentData() {
        TestStack source = new TestStack(Material.WOODEN_SWORD, 1, 3, "monster-gear");

        ItemStack upgraded = FlashMonsterGear.changeTier(source, Material.STONE_SWORD);

        assertEquals(Material.STONE_SWORD, upgraded.getType());
        assertEquals(source.getAmount(), upgraded.getAmount());
        assertEquals(3, upgraded.getEnchantmentLevel(null));
        assertEquals("monster-gear", ((TestStack) upgraded).customData);
        assertEquals(Material.WOODEN_SWORD, source.getType());
    }

    @Test
    void enchantmentUpgradeAddsOneLevelAndRespectsItsCap() {
        assertEquals(1, FlashMonsterGear.upgradedEnchantmentLevel(0, 5));
        assertEquals(4, FlashMonsterGear.upgradedEnchantmentLevel(3, 5));
        assertEquals(5, FlashMonsterGear.upgradedEnchantmentLevel(5, 5));
        assertEquals(5, FlashMonsterGear.upgradedEnchantmentLevel(10, 5));
    }

    @Test
    void bannedEquipmentIsRemovedOnlyFromItsConfiguredMonsterAndSlot() {
        FlashMonsterPlan.Side side = new FlashMonsterPlan(java.util.Map.of(), 0).side(false)
                .toggle(EntityType.SKELETON, EquipmentSlot.HAND, Material.BOW)
                .toggle(EntityType.SKELETON, EquipmentSlot.OFF_HAND, Material.WIND_CHARGE);
        TestStack bow = new TestStack(Material.BOW, 1, 2, "bow-data");
        TestStack windCharge = new TestStack(Material.WIND_CHARGE, 1, 0, "payload-data");
        TestStack sword = new TestStack(Material.IRON_SWORD, 1, 0, "sword-data");

        assertNull(FlashMonsterGear.filterBanned(side, EntityType.SKELETON, EquipmentSlot.HAND, bow));
        assertNull(FlashMonsterGear.filterBanned(side, EntityType.SKELETON, EquipmentSlot.OFF_HAND, windCharge));
        assertSame(bow, FlashMonsterGear.filterBanned(side, EntityType.STRAY, EquipmentSlot.HAND, bow));
        assertSame(bow, FlashMonsterGear.filterBanned(side, EntityType.SKELETON, EquipmentSlot.OFF_HAND, bow));
        assertSame(sword, FlashMonsterGear.filterBanned(side, EntityType.SKELETON, EquipmentSlot.HAND, sword));
        assertNull(FlashMonsterGear.filterBanned(side, EntityType.SKELETON, EquipmentSlot.HAND, null));
    }
}
