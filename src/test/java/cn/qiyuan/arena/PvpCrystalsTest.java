package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

final class PvpCrystalsTest {
    @Test
    void onlyVanillaCrystalSupportsAreEligible(){
        assertTrue(PvpCrystalRules.support(Material.OBSIDIAN));
        assertTrue(PvpCrystalRules.support(Material.BEDROCK));
        assertFalse(PvpCrystalRules.support(Material.RESPAWN_ANCHOR));
        assertFalse(PvpCrystalRules.support(Material.CRYING_OBSIDIAN));
        assertFalse(PvpCrystalRules.support(Material.AIR));
    }

    @Test
    void staleEntityReplayIsBoundedToSixServerTicks(){
        assertTrue(PvpCrystalRules.recent(14,14));
        assertTrue(PvpCrystalRules.recent(20,14));
        assertFalse(PvpCrystalRules.recent(21,14));
        assertFalse(PvpCrystalRules.recent(13,14));
    }

    @Test
    void replacementCrystalMustPrecedeTheCurrentTick(){
        assertFalse(PvpCrystalRules.matureReplacement(8,8));
        assertTrue(PvpCrystalRules.matureReplacement(8,7));
        assertTrue(PvpCrystalRules.matureReplacement(8,6));
    }
}
