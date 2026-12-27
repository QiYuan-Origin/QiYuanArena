package cn.qiyuan.arena;

import java.util.List;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class LegacyInteractionsTest {
    @Test void axesCannotStripVanillaLogsStemsOrBamboo() {
        for (Material block : List.of(Material.OAK_LOG, Material.PALE_OAK_WOOD, Material.BAMBOO_BLOCK,
                Material.CRIMSON_HYPHAE, Material.WARPED_STEM, Material.DARK_OAK_LOG)) {
            assertTrue(LegacyInteractions.toolAction(Material.IRON_AXE, block, BlockFace.DOWN));
            assertFalse(LegacyInteractions.toolAction(Material.IRON_PICKAXE, block, BlockFace.UP));
        }
        for (Material block : List.of(Material.STRIPPED_BAMBOO_BLOCK, Material.STRIPPED_OAK_WOOD,
                Material.MUSHROOM_STEM, Material.MELON_STEM, Material.STRIPPED_CRIMSON_HYPHAE)) {
            assertFalse(LegacyInteractions.toolAction(Material.DIAMOND_AXE, block, BlockFace.UP));
        }
    }

    @Test void oxidationAndWaxRemovalAreToolActionsIncludingCutCopperAndGrates() {
        for (Material block : List.of(Material.EXPOSED_COPPER, Material.OXIDIZED_CUT_COPPER_STAIRS,
                Material.WEATHERED_CHISELED_COPPER, Material.WAXED_COPPER_BLOCK,
                Material.WAXED_WEATHERED_COPPER_GRATE, Material.WAXED_COPPER_CHEST)) {
            assertTrue(LegacyInteractions.toolAction(Material.WOODEN_AXE, block, BlockFace.SOUTH));
            assertFalse(LegacyInteractions.toolAction(Material.COPPER_SHOVEL, block, BlockFace.UP));
        }
    }

    @Test void shovelOnlyAffectsPathAndCampfireTargetsFromEligibleFaces() {
        for (Material block : List.of(Material.GRASS_BLOCK, Material.DIRT, Material.PODZOL, Material.COARSE_DIRT,
                Material.MYCELIUM, Material.ROOTED_DIRT, Material.CAMPFIRE, Material.SOUL_CAMPFIRE)) {
            assertTrue(LegacyInteractions.toolAction(Material.DIAMOND_SHOVEL, block, BlockFace.UP));
            assertTrue(LegacyInteractions.toolAction(Material.GOLDEN_SHOVEL, block, BlockFace.WEST));
            assertFalse(LegacyInteractions.toolAction(Material.DIAMOND_SHOVEL, block, BlockFace.DOWN));
            assertFalse(LegacyInteractions.toolAction(Material.IRON_HOE, block, BlockFace.UP));
        }
    }

    @Test void ordinaryStorageDoorsAndOtherBlocksKeepNormalItemUse() {
        for (Material block : List.of(Material.CHEST, Material.BARREL, Material.ENDER_CHEST, Material.OAK_DOOR,
                Material.COPPER_CHEST, Material.COPPER_DOOR, Material.COPPER_ORE, Material.DIRT_PATH, Material.STONE)) {
            assertFalse(LegacyInteractions.toolAction(Material.DIAMOND_AXE, block, BlockFace.UP));
            assertFalse(LegacyInteractions.toolAction(Material.DIAMOND_SHOVEL, block, BlockFace.UP));
        }
    }

    @Test void armorCanStillBeEquippedInEmptySlots() {
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            assertTrue(LegacyInteractions.replacesArmor(slot, false));
            assertFalse(LegacyInteractions.replacesArmor(slot, true));
        }
        for (var other : List.of(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.BODY)) {
            assertFalse(LegacyInteractions.replacesArmor(other, false));
        }
    }

    @Test void onlyNewUnderwaterSprintDivesAreBlocked() {
        assertTrue(LegacyInteractions.sprintDive(true, true, true));
        assertFalse(LegacyInteractions.sprintDive(false, true, true));
        assertFalse(LegacyInteractions.sprintDive(true, false, true));
        assertFalse(LegacyInteractions.sprintDive(true, true, false));
        assertFalse(LegacyInteractions.sprintDive(false, false, false));
    }
}
