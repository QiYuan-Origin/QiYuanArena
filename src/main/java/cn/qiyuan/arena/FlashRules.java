package cn.qiyuan.arena;

import java.util.List;
import java.util.Set;

/** Combat formulae ported from GameFunXiao's FlashModeManager (normal Flash rules). */
final class FlashRules {
    private FlashRules() {}

    static final List<String> LOADOUTS = List.of("standard", "hunter-normal", "hunter-tank",
            "hunter-mace", "hunter-explosive", "prey-mace", "prey-runner");
    static final List<String> RETIRED_LOADOUTS = List.of("arsenal", "mace");
    static final Set<String> RETIRED_KIT_KEYS = Set.of("flash-arsenal", "flash-mace");

    /** Sample once per airborne tick. Compare against a fixed point so slow flight accumulates movement. */
    static final class ArrowStall {
        private static final int STILL_TICKS = 40;
        private static final double RADIUS_SQUARED = 0.05 * 0.05;
        private double anchorX, anchorY, anchorZ;
        private int stillTicks;

        ArrowStall(double x, double y, double z) {
            anchorX = x;
            anchorY = y;
            anchorZ = z;
        }

        boolean stalled(double x, double y, double z) {
            double dx = x - anchorX, dy = y - anchorY, dz = z - anchorZ;
            if (dx * dx + dy * dy + dz * dz > RADIUS_SQUARED) {
                anchorX = x;
                anchorY = y;
                anchorZ = z;
                stillTicks = 0;
                return false;
            }
            return ++stillTicks >= STILL_TICKS;
        }
    }

    static String presetKey(String id) {
        if (!LOADOUTS.contains(id)) throw new IllegalArgumentException("闪光装备方案不存在。");
        return "standard".equals(id) ? "flash" : "flash-" + id;
    }

    static float cloudMaxRadius(float radius, int duration) {
        return Math.min(48f, Math.max(0.1f, radius) + Math.max(20, duration) / 40f);
    }

    static int virtualBowSlot(int empty, java.util.function.IntPredicate reserveWind) {
        if (empty >= 0 && empty < 36) return empty;
        for (int slot = 35; slot >= 9; slot--) if (reserveWind.test(slot)) return slot;
        return -1;
    }

    static int swordReturnDelay(int loyalty) {
        return switch (Math.clamp(loyalty, 0, 3)) {
            case 1 -> 400;
            case 2 -> 200;
            case 3 -> 60;
            default -> 600;
        };
    }

    static double axeMultiplier(int materialPieces) {
        return materialPieces > 0 ? (1.0 + axeBonusRemaining(0.40, materialPieces)) / 1.40 : 1.40;
    }

    static double cappedComboDamage(double damage, double targetHealth) {
        double limit = Math.max(0.0, targetHealth - 1.0);
        return damage >= limit ? damage : Math.min(limit, damage * 1.25);
    }

    static double quickSwapLimit(double base, int sharpness, int strength, int weakness, boolean critical) {
        double damage = base + (sharpness > 0 ? 0.5 + sharpness * 0.5 : 0.0) + 3.0 * strength - 4.0 * weakness;
        double expected = Math.max(0.5, damage) * (critical ? 1.5 : 1.0);
        return Math.max(expected + 0.85, expected * 1.20);
    }

    static double waveFalloff(double initialMultiplier, double travelled, double maximum) {
        double progress = Math.clamp(Math.max(0.0, travelled) / Math.max(0.01, maximum), 0.0, 1.0);
        return Math.max(0.0, initialMultiplier) * Math.max(0.25, 1.0 - progress * 2.5);
    }

    static double shieldDashStrength(boolean grounded, int coreCharges) {
        return (grounded ? 1.02 : 0.86) * 1.65 * (coreCharges == 0 ? 1.0 : 0.65 * Math.clamp(coreCharges, 1, 5));
    }

    static double airBounceChance(int used) { return 1.0 / (1 << Math.clamp(used, 0, 12)); }
    static double armorReduction(int pieces) { return Math.min(0.10, Math.max(0, pieces) * 0.025); }
    static double axeBonusRemaining(double bonus, int pieces) { return Math.max(0.0, bonus - Math.max(0, pieces) * 0.175); }
    static double kineticBonus(double spearDamage, double damageMultiplier, double minSpeed, double relativeSpeed, int stormPieces) {
        if (relativeSpeed < minSpeed) return 0.0;
        return Math.max(0.0, spearDamage + Math.floor(Math.min(48.0, relativeSpeed) * damageMultiplier))
                * 0.40 * (1.0 - Math.min(0.50, Math.max(0, stormPieces) * 0.125));
    }
}
