package cn.qiyuan.arena;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PvpCombatSoundRulesTest {
    @Test
    void onlyRestoresFullyBlockedDamageWhenPaperSkipsTheVanillaDamageTick() {
        assertTrue(PvpCombatSoundRules.needsShieldBlockSound(true, -4, 0));
        assertFalse(PvpCombatSoundRules.needsShieldBlockSound(true, -4, 1.0e-8));
        assertFalse(PvpCombatSoundRules.needsShieldBlockSound(false, -4, 0));
        assertFalse(PvpCombatSoundRules.needsShieldBlockSound(true, -4, 0.25));
        assertFalse(PvpCombatSoundRules.needsShieldBlockSound(true, 0, 0));
        assertFalse(PvpCombatSoundRules.needsShieldBlockSound(true, Double.NaN, 0));
    }

    @Test
    void nativeShieldDisableSoundSuppressesTheDelayedBlockFallback() {
        assertTrue(PvpCombatSoundRules.nativeDisableSoundWillPlay(false, true));
        assertFalse(PvpCombatSoundRules.nativeDisableSoundWillPlay(true, true));
        assertFalse(PvpCombatSoundRules.nativeDisableSoundWillPlay(false, false));
    }
}
