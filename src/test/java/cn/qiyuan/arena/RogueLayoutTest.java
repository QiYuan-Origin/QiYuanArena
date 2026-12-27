package cn.qiyuan.arena;

import java.util.Arrays;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RogueLayoutTest {
    private static String[] arranged(RogueLayout layout, String[] issued) {
        int[] order = layout.order(issued);
        assertTrue(Loadouts.permutation(order));
        var result = new String[41];
        for (int i = 0; i < result.length; i++) result[i] = issued[order[i]];
        return result;
    }

    @Test void upgradesRetainHotbarStorageAndOffhandEvenWhenNewGearClaimsThoseDefaults() {
        var layout = new RogueLayout();
        var previous = new String[41];
        previous[1] = RogueLayout.family(Material.WOODEN_AXE, "");
        previous[40] = "BOW";
        previous[23] = "SHIELD";
        previous[38] = RogueLayout.family(Material.LEATHER_CHESTPLATE, "");
        layout.remember(previous);
        var next = new String[41];
        next[0] = RogueLayout.family(Material.IRON_AXE, "");
        next[1] = RogueLayout.family(Material.WOODEN_SWORD, "");
        next[2] = "BOW";
        next[38] = RogueLayout.family(Material.DIAMOND_CHESTPLATE, "");
        next[40] = "SHIELD";
        previous[0] = "SWORD";
        assertArrayEquals(previous, arranged(layout, next));
        assertArrayEquals(next, arranged(new RogueLayout(), next));
    }

    @Test void consumingOneOfThreeBottlesKeepsTheOtherTwoInPlaceAndDoesNotRefillAnything() {
        String speed = RogueLayout.family(Material.POTION, "SWIFTNESS");
        String fire = RogueLayout.family(Material.POTION, "FIRE_RESISTANCE");
        String heal = RogueLayout.family(Material.SPLASH_POTION, "STRONG_HEALING");
        assertNotEquals(speed, fire);
        var layout = new RogueLayout();
        String[] before = new String[41];
        before[1] = before[2] = before[11] = heal;
        before[4] = speed;
        before[3] = fire;
        before[5] = "GOLDEN_APPLE";
        layout.remember(before);
        before[1] = before[5] = null;
        layout.remember(before);
        var issued = new String[41];
        issued[4] = issued[18] = heal;
        issued[7] = speed;
        issued[8] = fire;
        assertArrayEquals(before, arranged(layout, issued));
        issued[3] = "GOLDEN_APPLE";
        assertEquals("GOLDEN_APPLE", arranged(layout, issued)[5]);
    }

    @Test void finalSnapshotOverridesEarlierMovesAndCannotTransferOrDuplicateConsumables() {
        var layout = new RogueLayout();
        String[] previous = new String[41];
        previous[7] = "AXE";
        previous[1] = previous[3] = "ARROW";
        layout.remember(previous);
        previous[7] = "ARROW";
        previous[40] = "AXE";
        previous[1] = previous[3] = null;
        layout.remember(previous);
        var issued = new String[41];
        issued[0] = "AXE";
        issued[10] = "ARROW";
        assertArrayEquals(previous, arranged(layout, issued));
        issued[10] = null;
        previous[7] = null;
        assertArrayEquals(previous, arranged(layout, issued));
    }

    @Test void growthOwnsTheLayoutAndRemovedPlayersCannotReclaimTheirOldPositions() {
        UUID id = UUID.randomUUID();
        Room room = new Room("draft", id, false, new YamlConfiguration());
        room.state = Room.State.PLAYING;
        room.members.put(id, 0);
        room.alive.add(id);
        assertFalse(SlotMemory.draftFighter(room, id));
        room.rogue = new RogueDraft(new RogueCards(null), RogueCards.Pool.FULL);
        var previous = room.rogue.growth(id).layout;
        room.round++;
        room.generation++;
        assertTrue(SlotMemory.draftFighter(room, id));
        assertSame(previous, room.rogue.growth(id).layout);
        assertNotSame(previous, room.rogue.growth(UUID.randomUUID()).layout);
        room.spectators.add(id);
        assertFalse(SlotMemory.draftFighter(room, id));
        room.spectators.clear();
        room.exited.add(id);
        assertFalse(SlotMemory.draftFighter(room, id));
        room.exited.clear();
        room.alive.remove(id);
        assertFalse(SlotMemory.draftFighter(room, id));
        room.rogue.depart(id);
        assertNotSame(previous, room.rogue.growth(id).layout);
    }

    @Test void fullOrPartialInventoriesAlwaysRemainPermutationsWithCompatibleArmorSlots() {
        var random = new Random(20261225);
        var layout = new RogueLayout();
        String[] source = new String[41];
        for (int trial = 0; trial < 500; trial++) {
            String[] previous = new String[41];
            for (int i = 0; i < 41; i++) {
                previous[i] = random.nextBoolean() ? null : "item" + random.nextInt(22);
                source[i] = trial % 2 == 0 || random.nextBoolean() ? "item" + random.nextInt(22) : null;
            }
            layout.remember(previous);
            var actual = arranged(layout, source);
            for (int i = 36; i < 40; i++) {
                if (actual[i] != null) assertEquals(source[i], actual[i], Arrays.toString(actual));
            }
        }
    }
}
