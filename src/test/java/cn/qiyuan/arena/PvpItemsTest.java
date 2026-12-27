package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

final class PvpItemsTest {
    @Test
    void aReadOnlyObserverDoesNotDisableTotemProtection() {
        assertFalse(PvpItemRules.mayChangeResurrection(org.bukkit.event.EventPriority.MONITOR));
        assertTrue(PvpItemRules.mayChangeResurrection(org.bukkit.event.EventPriority.HIGHEST));
    }

    @Test
    void acceptedSwapProtectionIsLimitedToItsRoomGenerationAndAdjacentTick() {
        Room room = new Room("items", UUID.randomUUID(), false, new YamlConfiguration());
        Room other = new Room("other", UUID.randomUUID(), false, new YamlConfiguration());

        assertTrue(PvpItemRules.swapMatches(room, 7, room, 7, 101, 100));
        assertTrue(PvpItemRules.swapMatches(room, 7, room, 7, 101, 101));
        assertFalse(PvpItemRules.swapMatches(room, 7, room, 7, 101, 102));
        assertFalse(PvpItemRules.swapMatches(room, 7, room, 8, 101, 100));
        assertFalse(PvpItemRules.swapMatches(room, 7, other, 7, 101, 100));
        assertFalse(PvpItemRules.swapMatches(null, 7, null, 7, 101, 100));
    }
}
