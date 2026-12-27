package cn.qiyuan.arena;

import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityExhaustionEvent.ExhaustionReason;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent.RegainReason;
import org.junit.jupiter.api.Test;
import static org.bukkit.event.entity.EntityExhaustionEvent.ExhaustionReason.*;
import static org.junit.jupiter.api.Assertions.*;

final class LegacyFoodTest {
    private static final float EPS = 1e-6f;

    private static Room playing(String key) {
        Room room = new Room("food", UUID.randomUUID(), false, new YamlConfiguration());
        room.matchMode = 0;
        room.matchKey = key;
        room.state = Room.State.PLAYING;
        return room;
    }

    private static EntityExhaustionEvent charge(Room room, ExhaustionReason reason, float amount) {
        var event = new EntityExhaustionEvent(null, reason, amount);
        LegacyFood.exhaust(room, event);
        return event;
    }

    private static EntityRegainHealthEvent heal(Room room, RegainReason reason, boolean fast) {
        var event = new EntityRegainHealthEvent(null, .25, reason, fast);
        LegacyFood.regain(room, event);
        return event;
    }

    @Test void bothSaturationBranchesUseOneHalfHeartAndOneChargeEveryFourSeconds() {
        assertEquals(80, LegacyFood.REGEN_TICKS);
        for (String key : LegacyKits.ALL) {
            if (LegacyKits.UHC.equals(key)) continue;
            Room room = playing(key);
            for (boolean fast : new boolean[]{true, false}) {
                var pulse = heal(room, RegainReason.SATIATED, fast);
                assertFalse(pulse.isCancelled());
                assertEquals(1, pulse.getAmount());
                assertEquals(3, charge(room, REGEN, fast ? .5f : 6f).getExhaustion());
            }
        }
    }

    @Test void uhcDoesNotPayForBlockedRegenAndStillGetsAppleAndPotionHealing() {
        Room room = playing(LegacyKits.UHC);
        assertTrue(heal(room, RegainReason.SATIATED, true).isCancelled());
        assertTrue(heal(room, RegainReason.SATIATED, false).isCancelled());
        assertTrue(charge(room, REGEN, 6f).isCancelled());
        for (var reason : new RegainReason[]{RegainReason.MAGIC_REGEN, RegainReason.MAGIC, RegainReason.CUSTOM}) {
            var pulse = heal(room, reason, false);
            assertFalse(pulse.isCancelled());
            assertEquals(.25, pulse.getAmount());
        }
        assertEquals(.3f, charge(room, ATTACK, .1f).getExhaustion());
    }

    @Test void actionsUseLegacyCostsWithoutChargingExemptDamageOrOtherEffects() {
        Room room = playing(LegacyKits.CLASSIC);
        assertEquals(.2f, charge(room, JUMP, .05f).getExhaustion());
        assertEquals(.8f, charge(room, JUMP_SPRINT, .2f).getExhaustion());
        assertEquals(.3f, charge(room, ATTACK, .1f).getExhaustion());
        assertEquals(.3f, charge(room, DAMAGED, .1f).getExhaustion());
        assertEquals(0, charge(room, DAMAGED, 0).getExhaustion());
        assertEquals(.025f, charge(room, BLOCK_MINED, .005f).getExhaustion());
        assertEquals(.025f, charge(room, HUNGER_EFFECT, .005f).getExhaustion(), EPS);
        assertEquals(.075f, charge(room, HUNGER_EFFECT, .015f).getExhaustion(), EPS);
        assertEquals(2f, charge(room, ENCHANTMENT_EFFECT, 2).getExhaustion());
        assertEquals(.4f, charge(room, UNKNOWN, .4f).getExhaustion());
    }

    @Test void movementUsesActualCentimetresIncludingVerticalDistanceOnlyWhenSubmerged() {
        assertEquals(.01f, LegacyFood.movementCost(WALK, 1, 15, 0), EPS);
        assertEquals(.0024f, LegacyFood.movementCost(CROUCH, .239 * .239, 1, 0), EPS);
        assertEquals(.1f, LegacyFood.movementCost(SPRINT, 1, 0, .1f), EPS);
        assertEquals(.045f, LegacyFood.movementCost(WALK_ON_WATER, 9, 4, .03f), EPS);
        assertEquals(.075f, LegacyFood.movementCost(WALK_UNDERWATER, 9, -4, .05f), EPS);
        assertEquals(.075f, LegacyFood.movementCost(SWIM, 9, 4, .05f), EPS);
        assertEquals(.005f, LegacyFood.movementCost(SWIM, 0, 0, .005f));
        assertEquals(0f, LegacyFood.movementCost(WALK, Double.NaN, 0, 0));
    }

    @Test void otherModesPreparationAndSettlementKeepNativeExhaustionAndHealth() {
        for (String key : new String[]{"sword", "uhc", "pot", "rogue-draft", "bedwars"}) {
            Room room = playing(key);
            assertEquals(.25, heal(room, RegainReason.SATIATED, true).getAmount());
            assertEquals(.05f, charge(room, JUMP, .05f).getExhaustion());
            assertFalse(charge(room, REGEN, 6).isCancelled());
        }
        Room room = playing(LegacyKits.UHC);
        room.preparation = new RoundReady();
        assertFalse(heal(room, RegainReason.SATIATED, false).isCancelled());
        assertEquals(.05f, charge(room, JUMP, .05f).getExhaustion());
        room.preparation = null;
        room.state = Room.State.RESETTING;
        assertFalse(charge(room, REGEN, 6).isCancelled());
        assertEquals(.1f, charge(room, ATTACK, .1f).getExhaustion());
    }

    @Test void previouslyCancelledEventsStayUntouched() {
        Room room = playing(LegacyKits.POT);
        var pulse = new EntityRegainHealthEvent(null, .5, RegainReason.SATIATED);
        pulse.setCancelled(true);
        LegacyFood.regain(room, pulse);
        assertTrue(pulse.isCancelled());
        assertEquals(.5, pulse.getAmount());
        var cost = new EntityExhaustionEvent(null, JUMP_SPRINT, .2f);
        cost.setCancelled(true);
        LegacyFood.exhaust(room, cost);
        assertTrue(cost.isCancelled());
        assertEquals(.2f, cost.getExhaustion());
    }
}
