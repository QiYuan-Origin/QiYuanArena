package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Tracks intentional player input while a player is in the lobby. */
final class LobbyActivity {
    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private final Map<UUID, Long> lastInputNanos = new HashMap<>();
    private final Set<UUID> movementHeld = new HashSet<>();

    void enter(UUID player, long nowNanos) {
        lastInputNanos.putIfAbsent(player, nowNanos);
    }

    void leave(UUID player) {
        lastInputNanos.remove(player);
        movementHeld.remove(player);
    }

    void swing(UUID player, long nowNanos) {
        lastInputNanos.put(player, nowNanos);
    }

    boolean movement(UUID player, long nowNanos, boolean forward, boolean backward, boolean left, boolean right) {
        boolean active = forward || backward || left || right;
        boolean wasHeld = movementHeld.contains(player);
        if (active) {
            lastInputNanos.put(player, nowNanos);
            movementHeld.add(player);
        } else if (wasHeld) {
            lastInputNanos.put(player, nowNanos);
            movementHeld.remove(player);
        }
        return active;
    }

    void startAfk(UUID player, long nowNanos) {
        lastInputNanos.put(player, nowNanos);
        movementHeld.remove(player);
    }

    long idleSeconds(UUID player, long nowNanos) {
        long lastInput = lastInputNanos.computeIfAbsent(player, ignored -> nowNanos);
        return elapsedSeconds(lastInput, nowNanos);
    }

    boolean idle(UUID player, long nowNanos, int idleSeconds) {
        if (movementHeld.contains(player)) return false;
        long lastInput = lastInputNanos.computeIfAbsent(player, ignored -> nowNanos);
        return elapsedNanos(lastInput, nowNanos) >= thresholdNanos(idleSeconds);
    }

    private static long thresholdNanos(int seconds) {
        return Math.max(1, seconds) * NANOS_PER_SECOND;
    }

    private static long elapsedSeconds(long thenNanos, long nowNanos) {
        return elapsedNanos(thenNanos, nowNanos) / NANOS_PER_SECOND;
    }

    private static long elapsedNanos(long thenNanos, long nowNanos) {
        return Math.max(0, nowNanos - thenNanos);
    }
}
