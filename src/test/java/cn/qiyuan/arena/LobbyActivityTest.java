package cn.qiyuan.arena;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LobbyActivityTest {
    private static final long SECOND = 1_000_000_000L;

    @Test void movementKeysPreventAfkUntilReleasedThenStartTheClock() {
        var activity = new LobbyActivity();
        var player = UUID.randomUUID();
        activity.enter(player, 100 * SECOND);

        assertFalse(activity.movement(player, 200 * SECOND, false, false, false, false));
        assertEquals(100, activity.idleSeconds(player, 200 * SECOND));
        assertTrue(activity.movement(player, 201 * SECOND, true, false, false, false));
        assertFalse(activity.idle(player, 10_000 * SECOND, 600));
        assertTrue(activity.movement(player, 10_000 * SECOND, true, false, false, false));
        assertFalse(activity.idle(player, 10_000 * SECOND, 600));
        assertFalse(activity.movement(player, 10_001 * SECOND, false, false, false, false));
        assertEquals(0, activity.idleSeconds(player, 10_001 * SECOND));
        assertTrue(activity.idle(player, 10_601 * SECOND, 600));
    }

    @Test void everyMovementAxisAndEitherArmSwingCountsAsActivity() {
        var activity = new LobbyActivity();
        var player = UUID.randomUUID();
        activity.enter(player, 100 * SECOND);

        assertTrue(activity.movement(player, 110 * SECOND, false, true, false, false));
        assertFalse(activity.idle(player, 1_000 * SECOND, 600));
        assertTrue(activity.movement(player, 120 * SECOND, false, false, true, false));
        assertFalse(activity.idle(player, 1_000 * SECOND, 600));
        assertTrue(activity.movement(player, 130 * SECOND, false, false, false, true));
        assertFalse(activity.idle(player, 1_000 * SECOND, 600));
        assertFalse(activity.movement(player, 140 * SECOND, false, false, false, false));

        activity.swing(player, 150 * SECOND);
        assertEquals(0, activity.idleSeconds(player, 150 * SECOND));
        assertFalse(activity.idle(player, 749 * SECOND, 600));
        assertTrue(activity.idle(player, 750 * SECOND, 600));
    }

    @Test void lobbyThresholdIsTenMinutesAndUsesWholeElapsedSeconds() {
        var activity = new LobbyActivity();
        var player = UUID.randomUUID();
        activity.enter(player, 10 * SECOND);

        assertFalse(activity.idle(player, 609 * SECOND + 999_999_999L, 600));
        assertTrue(activity.idle(player, 610 * SECOND, 600));
        assertEquals(600, activity.idleSeconds(player, 610 * SECOND));
    }

    @Test void startingAfkBeginsTheTenMinuteTimerAndActualInputRestartsIt() {
        var activity = new LobbyActivity();
        var player = UUID.randomUUID();
        activity.enter(player, 100 * SECOND);
        activity.startAfk(player, 200 * SECOND);

        assertFalse(activity.idle(player, 799 * SECOND + 999_999_999L, 600));
        assertTrue(activity.idle(player, 800 * SECOND, 600));
        assertEquals(600, activity.idleSeconds(player, 800 * SECOND));
        activity.swing(player, 801 * SECOND);
        assertFalse(activity.idle(player, 801 * SECOND, 600));
        assertEquals(0, activity.idleSeconds(player, 801 * SECOND));
    }

    @Test void leavingAndReenteringStartsAFreshLobbySession() {
        var activity = new LobbyActivity();
        var player = UUID.randomUUID();
        activity.enter(player, 100 * SECOND);
        activity.leave(player);

        assertEquals(0, activity.idleSeconds(player, 1_000 * SECOND));
        assertFalse(activity.idle(player, 1_000 * SECOND, 600));
    }
}
