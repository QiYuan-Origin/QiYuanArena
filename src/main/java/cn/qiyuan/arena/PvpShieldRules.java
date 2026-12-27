package cn.qiyuan.arena;

import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;

final class PvpShieldRules {
    private PvpShieldRules() {}

    static boolean sameMatch(Room firstRoom, int firstGeneration,
                             Room secondRoom, int secondGeneration) {
        return firstRoom == secondRoom && firstGeneration == secondGeneration;
    }

    static boolean shouldSyncShieldUse(boolean hasActiveItem, Material activeMaterial,
                                       EquipmentSlot activeHand, boolean shieldCooldown,
                                       boolean activeHandStillHasShield) {
        return hasActiveItem && activeMaterial == Material.SHIELD && activeHand != null
                && activeHandStillHasShield && !shieldCooldown;
    }

    static int compensationMillis(int pingMs, int maximumMs) {
        if (pingMs <= 0 || maximumMs <= 0) return 0;
        return Math.min(pingMs / 2, maximumMs);
    }

    static int compensationTicks(int pingMs, int maximumMs) {
        return compensationMillis(pingMs, maximumMs) / 50;
    }

    static int compensationTicks(int pingMs, int maximumMs, int originalDelayTicks,
                                 int alreadyUsedTicks) {
        if (originalDelayTicks <= 1 || alreadyUsedTicks < 0) return 0;
        int remainingBeforeBlock = originalDelayTicks - alreadyUsedTicks - 1;
        if (remainingBeforeBlock <= 0) return 0;
        return Math.min(compensationTicks(pingMs, maximumMs), remainingBeforeBlock);
    }

    static int restoreRemainingTime(int currentRemainingTicks, int appliedTicks,
                                    int itemDurationTicks) {
        long restored = (long) Math.max(0, currentRemainingTicks) + Math.max(0, appliedTicks);
        return (int) Math.min(Math.max(0, itemDurationTicks), restored);
    }

    static boolean deadlineReached(long nowNanos, long deadlineNanos) {
        return nowNanos - deadlineNanos >= 0;
    }
}
