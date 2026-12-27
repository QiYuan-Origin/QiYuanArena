package cn.qiyuan.arena;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FlashMonsterScopeTest {
    @Test
    void monsterScopedEventsMustBelongToCurrentWaveAndCannotReplacePlayerEvents() {
        assertTrue(FlashRuntime.allowsMonsterScopedEvent(true, false));
        assertFalse(FlashRuntime.allowsMonsterScopedEvent(false, false));
        assertFalse(FlashRuntime.allowsMonsterScopedEvent(true, true));
        assertFalse(FlashRuntime.allowsMonsterScopedEvent(false, true));
    }

    @Test
    void monsterWaveTargetsOnlyTheOpposingTeam() {
        assertTrue(FlashMonsterWave.enemies(0, 1));
        assertTrue(FlashMonsterWave.enemies(1, 0));
        assertFalse(FlashMonsterWave.enemies(0, 0));
        assertFalse(FlashMonsterWave.enemies(1, 1));
        assertFalse(FlashMonsterWave.enemies(-1, 0));
        assertFalse(FlashMonsterWave.enemies(0, -1));
    }
}
