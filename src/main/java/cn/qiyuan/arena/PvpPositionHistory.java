package cn.qiyuan.arena;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/** Small, match-scoped position ring. It stores immutable samples only. */
final class PvpPositionHistory {
    static final int MAX_FRAMES = 8;
    private final Deque<Frame> frames = new ArrayDeque<>();

    void add(Frame frame, long nowNanos, int windowMs) {
        if (windowMs <= 0) {
            clear();
            return;
        }
        long windowNanos = windowMs * 1_000_000L;
        frames.removeIf(old -> !sameMatch(old, frame)
                || nowNanos - old.capturedNanos() > windowNanos);
        frames.addLast(frame);
        while (frames.size() > MAX_FRAMES) frames.removeFirst();
    }

    /** Choose the closest in-window sample captured before receipt, never a later movement. */
    Frame closest(Room room, int generation, UUID worldId, long receivedNanos,
                  long desiredAgeNanos, long nowNanos, int windowMs) {
        long windowNanos = windowMs * 1_000_000L;
        if (windowMs <= 0 || desiredAgeNanos <= 0 || desiredAgeNanos > windowNanos
                || nowNanos - receivedNanos < 0 || nowNanos - receivedNanos > windowNanos) return null;
        Frame selected = null;
        long best = Long.MAX_VALUE;
        for (Frame frame : frames) {
            long age = receivedNanos - frame.capturedNanos();
            if (frame.room() != room || frame.generation() != generation
                    || !frame.worldId().equals(worldId) || age < 0
                    || nowNanos - frame.capturedNanos() > windowNanos) continue;
            long error = Math.abs(age - desiredAgeNanos);
            // Late ticks must not turn an old, unrelated position into a valid hit.
            if (error > 50_000_000L || error > best) continue;
            selected = frame;
            best = error;
        }
        return selected;
    }

    void clear() {
        frames.clear();
    }

    int size() {
        return frames.size();
    }

    static boolean rewindHookRequired(int rewindMs, boolean limiterOverride) {
        return rewindMs > 0 && !limiterOverride;
    }

    static long requestedHistoryAgeNanos(int rewindMs, int attackerPingMs) {
        if (rewindMs <= 0 || attackerPingMs <= 0) return 0;
        return Math.min(rewindMs, attackerPingMs / 2) * 1_000_000L;
    }

    private static boolean sameMatch(Frame first, Frame second) {
        return first.room() == second.room() && first.generation() == second.generation()
                && first.worldId().equals(second.worldId());
    }

    record Frame(Room room, int generation, UUID worldId, long capturedNanos,
                 double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        Frame {
            if (room == null || worldId == null || maxX < minX || maxY < minY || maxZ < minZ)
                throw new IllegalArgumentException("invalid PvP position frame");
        }

    }
}
