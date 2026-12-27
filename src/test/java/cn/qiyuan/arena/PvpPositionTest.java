package cn.qiyuan.arena;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PvpPositionTest {
    @Test
    void rewindHookIsOnlyRequiredForEnabledPositionRewindWithoutPaperOverride() {
        assertFalse(PvpPositionHistory.rewindHookRequired(0, false));
        assertFalse(PvpPositionHistory.rewindHookRequired(100, true));
        assertTrue(PvpPositionHistory.rewindHookRequired(100, false));
    }

    @Test
    void rewindAgeUsesHalfRoundTripAndHonorsTheFrozenRoomLimit() {
        assertEquals(0, PvpPositionHistory.requestedHistoryAgeNanos(100, 0));
        assertEquals(35_000_000L, PvpPositionHistory.requestedHistoryAgeNanos(100, 70));
        assertEquals(100_000_000L, PvpPositionHistory.requestedHistoryAgeNanos(100, 500));
        assertEquals(0, PvpPositionHistory.requestedHistoryAgeNanos(0, 500));
    }

    @Test
    void historySelectsOnlySameRoomRoundWorldAndBoundedPastFrames() {
        var room = new Room("one", UUID.randomUUID(), false, new org.bukkit.configuration.file.YamlConfiguration());
        var otherRoom = new Room("two", UUID.randomUUID(), false, new org.bukkit.configuration.file.YamlConfiguration());
        UUID world = UUID.randomUUID();
        UUID otherWorld = UUID.randomUUID();
        var buffer = new PvpPositionHistory();
        buffer.add(frame(room, 3, world, 700_000_000L, 1), 700_000_000L, 150);
        buffer.add(frame(room, 3, world, 750_000_000L, 2), 750_000_000L, 150);
        var selected = buffer.closest(room, 3, world, 800_000_000L, 55_000_000L, 805_000_000L, 150);
        assertNotNull(selected);
        assertEquals(750_000_000L, selected.capturedNanos());
        assertEquals(2.0D, selected.minX());
        assertNull(buffer.closest(room, 3, world, 800_000_000L, 55_000_000L, 900_000_001L, 150));
        assertNull(buffer.closest(otherRoom, 3, world, 800_000_000L, 55_000_000L, 805_000_000L, 150));
        assertNull(buffer.closest(room, 4, world, 800_000_000L, 55_000_000L, 805_000_000L, 150));
        assertNull(buffer.closest(room, 3, otherWorld, 800_000_000L, 55_000_000L, 805_000_000L, 150));
        buffer.add(frame(otherRoom, 3, world, 810_000_000L, 3), 810_000_000L, 150);
        assertNull(buffer.closest(room, 3, world, 820_000_000L, 70_000_000L, 820_000_000L, 150));
    }

    @Test
    void fullWindowAcceptsNearestLegalFrameButNeverPostReceiptMovement() {
        var room = new Room("one", UUID.randomUUID(), false, new org.bukkit.configuration.file.YamlConfiguration());
        UUID world = UUID.randomUUID();
        var buffer = new PvpPositionHistory();
        buffer.add(frame(room, 1, world, 710_000_000L, 1), 710_000_000L, 100);
        buffer.add(frame(room, 1, world, 760_000_000L, 2), 760_000_000L, 100);
        buffer.add(frame(room, 1, world, 801_000_000L, 3), 801_000_000L, 100);
        assertEquals(1, buffer.closest(room, 1, world, 800_000_000L, 100_000_000L, 804_000_000L, 100).minX());
        assertEquals(2, buffer.closest(room, 1, world, 800_000_000L, 5_000_000L, 804_000_000L, 100).minX());
        assertNull(buffer.closest(room, 1, world, 800_000_000L, 100_000_000L, 820_000_000L, 100));
        assertNull(buffer.closest(room, 1, world, 800_000_000L, 150_000_000L, 804_000_000L, 100));
    }

    @Test
    void historyIsHardBoundedAndZeroWindowClearsIt() {
        var room = new Room("one", UUID.randomUUID(), false, new org.bukkit.configuration.file.YamlConfiguration());
        UUID world = UUID.randomUUID();
        var buffer = new PvpPositionHistory();
        for (int i = 0; i < PvpPositionHistory.MAX_FRAMES + 4; i++) {
            long time = i * 1_000_000L;
            buffer.add(frame(room, 1, world, time, i), time, 150);
        }
        assertEquals(PvpPositionHistory.MAX_FRAMES, buffer.size());
        buffer.add(frame(room, 1, world, 20_000_000L, 0), 20_000_000L, 0);
        assertEquals(0, buffer.size());
    }

    private static PvpPositionHistory.Frame frame(Room room, int generation, UUID world,
                                                   long time, double x) {
        return new PvpPositionHistory.Frame(room, generation, world, time,
                x, 0, 0, x + .6, 1.8, .6);
    }
}
