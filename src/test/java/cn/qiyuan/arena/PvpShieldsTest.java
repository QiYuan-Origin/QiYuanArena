package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;

final class PvpShieldsTest {
    @Test
    void onlySynchronizesAnActuallyUsedShieldInItsCurrentHand() {
        assertTrue(PvpShieldRules.shouldSyncShieldUse(true, Material.SHIELD,
                EquipmentSlot.OFF_HAND, false, true));
        assertFalse(PvpShieldRules.shouldSyncShieldUse(false, Material.SHIELD,
                EquipmentSlot.HAND, false, true));
        assertFalse(PvpShieldRules.shouldSyncShieldUse(true, Material.IRON_SWORD,
                EquipmentSlot.HAND, false, true));
        assertFalse(PvpShieldRules.shouldSyncShieldUse(true, Material.SHIELD,
                null, false, true));
        assertFalse(PvpShieldRules.shouldSyncShieldUse(true, Material.SHIELD,
                EquipmentSlot.HAND, false, false));
        assertFalse(PvpShieldRules.shouldSyncShieldUse(true, Material.SHIELD,
                EquipmentSlot.HAND, true, true));
    }

    @Test
    void pingResyncUsesHalfRoundTripAndHonorsTheRoomCap() {
        assertEquals(0, PvpShieldRules.compensationMillis(100, 0));
        assertEquals(0, PvpShieldRules.compensationMillis(-10, 100));
        assertEquals(35, PvpShieldRules.compensationMillis(70, 100));
        assertEquals(40, PvpShieldRules.compensationMillis(120, 40));
    }

    @Test
    void nativeDelayCompensationUsesWholeTicksAndKeepsAtLeastOneBaseTick() {
        assertEquals(0, PvpShieldRules.compensationTicks(99, 150));
        assertEquals(1, PvpShieldRules.compensationTicks(100, 150));
        assertEquals(3, PvpShieldRules.compensationTicks(300, 150));
        assertEquals(0, PvpShieldRules.compensationTicks(300, 150, 5, 4));
        assertEquals(2, PvpShieldRules.compensationTicks(300, 150, 5, 2));
        assertEquals(0, PvpShieldRules.compensationTicks(300, 150, 1, 0));
    }

    @Test
    void restorationUndoesOnlyTheTemporaryUseTimerAdvanceAndClampsToDuration() {
        assertEquals(72000, PvpShieldRules.restoreRemainingTime(71995, 5, 72000));
        assertEquals(72000, PvpShieldRules.restoreRemainingTime(72000, 5, 72000));
        assertEquals(0, PvpShieldRules.restoreRemainingTime(-20, -5, 72000));
    }

    @Test
    void compensationDeadlineUsesMonotonicWrapSafeComparison() {
        assertFalse(PvpShieldRules.deadlineReached(99, 100));
        assertTrue(PvpShieldRules.deadlineReached(100, 100));
        assertTrue(PvpShieldRules.deadlineReached(101, 100));
        assertTrue(PvpShieldRules.deadlineReached(Long.MIN_VALUE + 4, Long.MAX_VALUE - 4));
    }

    @Test
    void cachedShieldStateCannotCrossRoomOrRoundGeneration() {
        Room first = new Room("first", UUID.randomUUID(), false, new YamlConfiguration());
        Room second = new Room("second", UUID.randomUUID(), false, new YamlConfiguration());

        assertTrue(PvpShieldRules.sameMatch(first, 7, first, 7));
        assertFalse(PvpShieldRules.sameMatch(first, 7, first, 8));
        assertFalse(PvpShieldRules.sameMatch(first, 7, second, 7));
    }
}
