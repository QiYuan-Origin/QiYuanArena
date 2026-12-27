package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

final class FlashRulesTest {
    @Test void stalledArrowExpiresOnlyAfterFortyConsecutiveStationaryTicks() {
        var arrow = new FlashRules.ArrowStall(100, 80, -20);
        for (int tick = 1; tick < 40; tick++) assertFalse(arrow.stalled(100, 80, -20));
        assertTrue(arrow.stalled(100, 80, -20));
    }

    @Test void aPauseDoesNotAccumulateAcrossVerticalMovementOrBetweenArrows() {
        var first = new FlashRules.ArrowStall(0, 80, 0);
        var second = new FlashRules.ArrowStall(0, 80, 0);
        for (int tick = 1; tick < 40; tick++) assertFalse(first.stalled(0, 80, 0));
        assertFalse(first.stalled(0, 79.9, 0));
        assertFalse(second.stalled(0, 80, 0));
        for (int tick = 1; tick < 40; tick++) assertFalse(first.stalled(0, 79.9, 0));
        assertTrue(first.stalled(0, 79.9, 0));
        assertFalse(second.stalled(0, 80, 0));
    }

    @Test void slowContinuousFlightUsesTotalThreeDimensionalDisplacement() {
        var arrow = new FlashRules.ArrowStall(0, 80, 0);
        for (int tick = 1; tick <= 1000; tick++) {
            double offset = tick * 0.001;
            assertFalse(arrow.stalled(-offset, 80 + offset, offset));
        }
    }

    @Test void tinyPositionJitterCannotKeepSuspendedArrowsAlive() {
        var arrow = new FlashRules.ArrowStall(-30, 40, 50);
        for (int tick = 1; tick < 40; tick++) {
            assertFalse(arrow.stalled(-30 + (tick % 2 == 0 ? 0.03 : -0.03), 40.01, 50));
        }
        assertTrue(arrow.stalled(-30, 40, 50));
    }

    @Test void sevenFlashPresetsRemainDistinctFromTheRetiredChoices() throws Exception {
        var config = ConfigTest.resource("flash.yml");
        var names=java.util.List.of("闪光风弹盾牌重锤","猎人 · 正常套装","猎人 · Tank","猎人 · Mace",
                "猎人 · 爆炸师","猎物 · Mace","猎物 · runner");
        assertEquals(java.util.List.of("standard","hunter-normal","hunter-tank","hunter-mace","hunter-explosive",
                "prey-mace","prey-runner"),FlashRules.LOADOUTS);
        assertThrows(IllegalArgumentException.class, () -> FlashRules.presetKey("arsenal"));
        assertThrows(IllegalArgumentException.class, () -> FlashRules.presetKey("mace"));
        assertThrows(IllegalArgumentException.class, () -> FlashRules.presetKey("none"));
        for (int i=0;i<names.size();i++) {
            String id=FlashRules.LOADOUTS.get(i);
            assertEquals(i==0?"flash":"flash-"+id,FlashRules.presetKey(id));
            assertEquals(names.get(i),config.getString("loadouts."+id+".name"));
            assertFalse(config.getString("loadouts."+id+".description","").isBlank(),id);
        }
        assertFalse(config.contains("feedback"));
    }

    @Test void comboBonusStopsAtHalfAHeartButNeverReducesLethalDamage() {
        assertEquals(10, FlashRules.cappedComboDamage(8, 20), 1e-10);
        assertEquals(9, FlashRules.cappedComboDamage(8, 10), 1e-10);
        assertEquals(11, FlashRules.cappedComboDamage(11, 10), 1e-10);
    }

    @Test void materialAndStormLayersApplyOnlyTheirRespectiveReduction() {
        assertEquals(1.4, FlashRules.axeMultiplier(0), 1e-10);
        assertEquals(1.225 / 1.4, FlashRules.axeMultiplier(1), 1e-10);
        assertEquals(1 / 1.4, FlashRules.axeMultiplier(4), 1e-10);
        assertEquals(0.1, FlashRules.armorReduction(5), 1e-10);
        assertEquals(0, FlashRules.kineticBonus(4, 2, 5, 4, 0), 1e-10);
        assertEquals(5.6, FlashRules.kineticBonus(4, 2, 5, 5, 0), 1e-10);
        assertEquals(20, FlashRules.kineticBonus(4, 2, 5, 60, 4), 1e-10);
    }

    @Test void swapLimitUsesActualAttackEnchantmentsAndEffects() {
        assertEquals(12, FlashRules.quickSwapLimit(7, 5, 0, 0, false), 1e-10);
        assertEquals(23.4, FlashRules.quickSwapLimit(7, 5, 1, 0, true), 1e-10);
        assertEquals(1.35, FlashRules.quickSwapLimit(1, 0, 0, 2, false), 1e-10);
    }

    @Test void lingeringPotionExpandsHalfABlockPerSecondWithAnUpperBound() {
        assertEquals(18f, FlashRules.cloudMaxRadius(3, 600));
        assertEquals(3.5f, FlashRules.cloudMaxRadius(3, 1));
        assertEquals(48f, FlashRules.cloudMaxRadius(3, 10_000));
    }

    @Test void windBowUsesAnEmptySlotOrOnlyBackpackReserveWind() {
        assertEquals(0, FlashRules.virtualBowSlot(0, slot -> fail("empty slot must win")));
        assertEquals(27, FlashRules.virtualBowSlot(-1, slot -> slot == 18 || slot == 27));
        assertEquals(-1, FlashRules.virtualBowSlot(-1, slot -> slot < 9 || slot > 35));
        assertEquals(-1, FlashRules.virtualBowSlot(-1, slot -> false));
    }

    @Test void flyingSwordLoyaltyControlsRecoveryTime() {
        assertEquals(600, FlashRules.swordReturnDelay(0));
        assertEquals(400, FlashRules.swordReturnDelay(1));
        assertEquals(200, FlashRules.swordReturnDelay(2));
        assertEquals(60, FlashRules.swordReturnDelay(3));
        assertEquals(60, FlashRules.swordReturnDelay(4));
    }

    @Test void swordWavePreservesTheSourceCurveAndMinimumDamage() {
        assertEquals(1.0, FlashRules.waveFalloff(1.0, 0, 40), 1e-12);
        assertEquals(0.5, FlashRules.waveFalloff(1.0, 8, 40), 1e-12);
        assertEquals(0.25, FlashRules.waveFalloff(1.0, 12, 40), 1e-12);
        assertEquals(0.25, FlashRules.waveFalloff(1.0, 100, 40), 1e-12);
        assertEquals(0.1875, FlashRules.waveFalloff(0.75, 40, 40), 1e-12);
        assertEquals(0.3125, FlashRules.waveFalloff(1.25, 40, 40), 1e-12);
    }

    @Test void swordWaveHandlesDegenerateDistanceWithoutDividingByZero() {
        assertEquals(1.0, FlashRules.waveFalloff(1.0, -10, 0), 1e-12);
        assertEquals(0.25, FlashRules.waveFalloff(1.0, 1, 0), 1e-12);
        assertEquals(0.0, FlashRules.waveFalloff(-1.0, 4, 40), 1e-12);
    }

    @Test void shieldAirBouncesHalveAfterEachSuccessAndResetOnGround() {
        assertEquals(1.0, FlashRules.airBounceChance(0));
        assertEquals(0.5, FlashRules.airBounceChance(1));
        assertEquals(0.25, FlashRules.airBounceChance(2));
        assertEquals(1.0 / 4096, FlashRules.airBounceChance(100));
        assertEquals(1.0, FlashRules.airBounceChance(-100));
    }

    @Test void normalAndChargedShieldSpeedsUseActualGameFunMultipliers() {
        assertEquals(1.683, FlashRules.shieldDashStrength(true, 0), 1e-12);
        assertEquals(1.419, FlashRules.shieldDashStrength(false, 0), 1e-12);
        assertEquals(3.28185, FlashRules.shieldDashStrength(true, 3), 1e-12);
        assertEquals(5.46975, FlashRules.shieldDashStrength(true, 5), 1e-12);
        assertEquals(4.61175, FlashRules.shieldDashStrength(false, 100), 1e-12);
    }
}
