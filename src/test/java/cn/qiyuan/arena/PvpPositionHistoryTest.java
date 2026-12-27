package cn.qiyuan.arena;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PvpPositionHistoryTest {
    @Test
    void evictsOldAndForeignMatchFramesAndKeepsAConstantMemoryBound() {
        var room = new Room("room", UUID.randomUUID(), false, new org.bukkit.configuration.file.YamlConfiguration());
        var nextRoom = new Room("room", UUID.randomUUID(), false, new org.bukkit.configuration.file.YamlConfiguration());
        UUID world = UUID.randomUUID();
        var buffer = new PvpPositionHistory();
        buffer.add(frame(room, 1, world, 0), 0, 150);
        buffer.add(frame(nextRoom, 1, world, 50_000_000L, 1), 50_000_000L, 150);
        assertEquals(1, buffer.size());
        for (int i = 2; i < 20; i++) {
            long time = i * 10_000_000L;
            buffer.add(frame(nextRoom, 1, world, time, i), time, 150);
        }
        assertEquals(PvpPositionHistory.MAX_FRAMES, buffer.size());
        assertNull(buffer.closest(room, 1, world, 200_000_000L, 40_000_000L, 200_000_000L, 150));
    }

    private static PvpPositionHistory.Frame frame(Room room, int generation, UUID world, long time) {
        return frame(room, generation, world, time, 0);
    }

    private static PvpPositionHistory.Frame frame(Room room, int generation, UUID world, long time, double x) {
        return new PvpPositionHistory.Frame(room, generation, world, time,
                x, 0, 0, x + .6, 1.8, .6);
    }
}
