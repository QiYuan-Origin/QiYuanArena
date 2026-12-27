package cn.qiyuan.arena;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ArenaRoundLifecycleTest {
    private static Room room() {
        return new Room("same-id", UUID.randomUUID(), false, new YamlConfiguration());
    }

    @Test void roundClockCountsUpAndStopsAtThirtyMinutesAcrossModes() throws Exception {
        var presets=ConfigTest.resource("presets.yml");
        var shipped=presets.getConfigurationSection("presets");
        assertNotNull(shipped);
        for(String key:shipped.getKeys(false))assertEquals(1800,shipped.getInt(key+".round-seconds"));
        for(Room.Mode mode:Room.Mode.values()){
            Room r=room();r.mode=mode;
            assertEquals(1800,r.duration());
            r.startClock(500);
            assertEquals("00:00",r.elapsed());assertFalse(r.updateClock(500+1_799_999_999_999L));
            assertEquals("29:59",r.elapsed());assertTrue(r.updateClock(500+1_800_000_000_000L));
            assertEquals("30:00",r.elapsed());
            r.startClock(900);assertEquals("00:00",r.elapsed());
            r.roundSeconds=r.scoreSeconds=7200;assertEquals(1800,r.duration());
        }
    }

    @Test void callbackMustOwnBothTheRoomAndItsGeneration() {
        Games games = new Games(null);
        Room original = room();
        games.rooms.put(original.id, original);
        assertTrue(games.currentRound(original, 0));
        original.generation++;
        assertFalse(games.currentRound(original, 0));
        Room replacement = room();
        replacement.generation = original.generation;
        games.rooms.put(replacement.id, replacement);
        assertFalse(games.currentRound(original, 1));
        assertTrue(games.currentRound(replacement, 1));
        games.rooms.clear();
        assertFalse(games.currentRound(replacement, 1));
    }

    @Test void copyAndMainThreadFailuresUseOnlyOneRecoveryPath() {
        var failures = new ArrayList<Throwable>();
        var copyError = new IOException("copy");
        Maps.completeClone(copyError, () -> fail("must not load a partial copy"), failures::add);
        assertEquals(List.of(copyError), failures);
        var startError = new IllegalStateException("arrival denied");
        Maps.completeClone(null, () -> { throw startError; }, failures::add);
        assertEquals(List.of(copyError, startError), failures);
        var events = new ArrayList<String>();
        Maps.completeClone(null, () -> events.add("started"), failures::add);
        assertEquals(List.of("started"), events);
        assertEquals(2, failures.size());
    }
}
