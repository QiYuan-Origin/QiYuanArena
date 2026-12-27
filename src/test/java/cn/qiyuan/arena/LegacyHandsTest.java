package cn.qiyuan.arena;

import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class LegacyHandsTest {
    private static final class Stack extends ItemStack {
        private final Material type;
        Stack(Material type) { this.type = type; }
        @Override public Material getType() { return type; }
        @Override public boolean isEmpty() { return type == Material.AIR; }
    }

    @Test void potRetainsEveryOriginalStackIncludingTheSharedShield() throws Exception {
        ItemStack[] items = new ItemStack[41];
        for (var row : ConfigTest.resource("kits.yml").getMapList("kits.pot.items")) {
            int slot = (Integer) row.get("slot");
            items[slot] = new Stack(Material.valueOf(row.get("material").toString()));
        }
        assertEquals(Material.SHIELD, items[40].getType());
        var original = items.clone();
        int[] stored = Loadouts.identity();
        int[] legacy = LegacyHands.order(LegacyKits.POT, items, stored);
        assertEquals(40, legacy[11]);
        assertNull(items[legacy[40]]);
        assertTrue(Loadouts.permutation(legacy));
        for (int i = 0; i < 40; i++) {
            if (i != 11) assertSame(items[i], items[legacy[i]]);
        }
        for (int i = 0; i < 41; i++) assertSame(original[i], items[i]);
        assertArrayEquals(Loadouts.identity(), stored);
        assertSame(stored, LegacyHands.order("pot", items, stored));
        assertSame(legacy, LegacyHands.order(LegacyKits.POT, items, legacy));
    }

    @Test void allFiveLegacyKitsRestoreAnOldSwapWithoutChangingModernLayouts() {
        ItemStack[] items = new ItemStack[41];
        items[1] = new Stack(Material.FISHING_ROD);
        items[40] = new Stack(Material.AIR);
        int[] previous = Loadouts.identity();
        previous[1] = 40;
        previous[40] = 1;
        for (String kit : LegacyKits.ALL) {
            int[] layout = LegacyHands.order(kit, items, previous);
            assertArrayEquals(Loadouts.identity(), layout);
            assertTrue(LegacyHands.locked(kit, 40));
            for (int slot = 0; slot < 40; slot++) assertFalse(LegacyHands.locked(kit, slot));
        }
        for (String kit : List.of("pot", "uhc", "sword", "rogue-draft", "bedwars", "bedwars-items", "custom")) {
            assertSame(previous, LegacyHands.order(kit, items, previous));
            assertFalse(LegacyHands.locked(kit, 40));
        }
        assertEquals(1, previous[40]);
    }

    @Test void randomLayoutsRetainAllOccupiedDestinationsExceptTheOldOffhand() {
        var random = new Random(126827);
        for (int trial = 0; trial < 2048; trial++) {
            int[] old = Loadouts.identity();
            for (int i = 35; i > 0; i--) {
                int j = random.nextInt(i + 1);
                int tmp = old[i];
                old[i] = old[j];
                old[j] = tmp;
            }
            int empty = random.nextInt(36);
            int[] saved = old.clone();
            int[] result = LegacyHands.singleHand(old, i -> i == empty, i -> -1);
            assertTrue(Loadouts.permutation(result));
            assertEquals(empty, result[40]);
            for (int i = 0; i < 40; i++) assertEquals(old[i] == empty ? 40 : old[i], result[i]);
            assertArrayEquals(saved, old);
        }
    }

    @Test void fullStorageCanStillFitAnUnequippedPieceOfArmor() {
        int[] old = Loadouts.identity();
        int[] first = LegacyHands.singleHand(old, i -> i == 37, i -> i == 40 ? 37 : -1);
        assertEquals(40, first[37]);
        assertEquals(37, first[40]);
        int[] second = LegacyHands.singleHand(old, i -> i == 39, i -> i == 4 ? 39 : -1);
        assertEquals(4, second[39]);
        assertEquals(40, second[4]);
        assertEquals(39, second[40]);
        assertTrue(Loadouts.permutation(first));
        assertTrue(Loadouts.permutation(second));
        assertArrayEquals(Loadouts.identity(), old);
    }

    @Test void rejectImpossibleLoadoutBeforeAnItemCanBeLost() {
        int[] slots = Loadouts.identity();
        assertThrows(IllegalArgumentException.class, () -> LegacyHands.singleHand(slots, i -> false, i -> -1));
        assertArrayEquals(Loadouts.identity(), slots);
        assertThrows(IllegalArgumentException.class, () -> LegacyHands.singleHand(slots, i -> i == 39, i -> 36));
        ItemStack[] full = new ItemStack[41];
        Arrays.fill(full, new Stack(Material.GOLDEN_APPLE));
        assertDoesNotThrow(() -> LegacyHands.validate("pot", full));
    }

    @Test void offhandKeyInContainersAndDirectPlayerSlotAreSeparateInputs() {
        assertTrue(LegacyHands.targetsOffHand(ClickType.SWAP_OFFHAND, false, 4));
        assertTrue(LegacyHands.targetsOffHand(ClickType.SWAP_OFFHAND, true, 0));
        for (ClickType click : List.of(ClickType.LEFT, ClickType.RIGHT, ClickType.NUMBER_KEY, ClickType.SHIFT_LEFT)) {
            assertTrue(LegacyHands.targetsOffHand(click, true, 40));
            assertFalse(LegacyHands.targetsOffHand(click, false, 40));
            assertFalse(LegacyHands.targetsOffHand(click, true, 39));
            assertFalse(LegacyHands.targetsOffHand(click, true, 0));
        }
    }
}
