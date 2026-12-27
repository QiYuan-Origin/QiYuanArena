package cn.qiyuan.arena;

final class PvpCombatSoundRules {
    private PvpCombatSoundRules() {}

    static boolean needsShieldBlockSound(boolean skipVanillaDamageTickWhenShieldBlocked,
                                         double blockingDamage, double finalDamage) {
        return skipVanillaDamageTickWhenShieldBlocked
                && Double.isFinite(blockingDamage) && blockingDamage < 0
                && Double.isFinite(finalDamage) && finalDamage <= 0;
    }

    static boolean nativeDisableSoundWillPlay(boolean eventCancelled, boolean hasDisableSound) {
        return !eventCancelled && hasDisableSound;
    }
}
