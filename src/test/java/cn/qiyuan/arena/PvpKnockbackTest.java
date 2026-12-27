package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.papermc.paper.event.entity.EntityKnockbackEvent.Cause;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

final class PvpKnockbackTest {
    private final Vector impulse = new Vector(.4, .2, -.3);
    private final Vector velocity = new Vector(.1, .15, -.1);

    @Test void modesPreserveNativeMagnitudeOrScaleTheOriginalImpulse() {
        check(impulse, adjusted(PvpRules.Kb.preset(PvpRules.KbMode.VANILLA), false, true));
        check(impulse, adjusted(PvpRules.Kb.preset(PvpRules.KbMode.SYNC), true, false));
        check(new Vector(.32, .18, -.24), adjusted(PvpRules.Kb.preset(PvpRules.KbMode.LOW), true, false));
        check(new Vector(.48, .22, -.36), adjusted(PvpRules.Kb.preset(PvpRules.KbMode.HIGH), true, false));
        check(new Vector(.4, .2, -.3), impulse);
    }

    @Test void sprintAndAirMultiplyOnlyTheAppropriateNativeImpulses() {
        var custom = new PvpRules.Kb(PvpRules.KbMode.CUSTOM, false, 125, 50, 150, 80);
        check(new Vector(.5, .1, -.375), adjusted(custom, true, false));
        // 125% horizontal * 80% airborne = 100%. Sprint does not scale the basic impulse.
        check(new Vector(.4, .08, -.3), adjusted(custom, false, false));
        Vector extra = PvpKnockback.adjustedSprintImpulse(new Vector(.5, 0, 0), new Vector(1, 0, 0), 0, 150);
        check(new Vector(.75, 0, 0), PvpKnockback.adjustedImpulse(extra, new Vector(), custom, false, false));
    }

    @Test void sprintScalesOnlyTheNativeExtraHorizontalImpulse() {
        Vector direction = new Vector(1, 0, 0);
        Vector withBaseEnchantAndSprint = new Vector(.9, .24, .3);
        check(new Vector(.4, .24, .3), PvpKnockback.adjustedSprintImpulse(
                withBaseEnchantAndSprint, direction, 0, 0));
        check(new Vector(.65, .24, .3), PvpKnockback.adjustedSprintImpulse(
                withBaseEnchantAndSprint, direction, 0, 50));
        check(new Vector(1.15, .24, .3), PvpKnockback.adjustedSprintImpulse(
                withBaseEnchantAndSprint, direction, 0, 150));
        check(new Vector(1.4, .24, .3), PvpKnockback.adjustedSprintImpulse(
                withBaseEnchantAndSprint, direction, 0, 200));
        // Resistance reduces the server's 0.5 sprint term before it reaches the event.
        check(new Vector(.5, .24, .3), PvpKnockback.adjustedSprintImpulse(
                new Vector(.9, .24, .3), direction, .2, 0));
        check(new Vector(.9, .24, .3), PvpKnockback.adjustedSprintImpulse(
                new Vector(.9, .24, .3), direction, 0, 100));
        check(new Vector(.9, .24, .3), PvpKnockback.adjustedSprintImpulse(
                new Vector(.9, .24, .3), new Vector(), 0, 0));
    }

    @Test void nearLandingUsesTheOriginalForceAndNoOtherMotionIsBoosted() {
        var sync = PvpRules.Kb.preset(PvpRules.KbMode.SYNC);
        Vector falling = new Vector(0, -.12, 0);
        Vector nativeAir = new Vector(.4, 0, 0);
        check(new Vector(.4, .52, 0), PvpKnockback.adjustedImpulse(nativeAir, falling, sync, false, true));
        check(nativeAir, PvpKnockback.adjustedImpulse(nativeAir, falling, sync, false, false));
        check(new Vector(.15, .27, 0), PvpKnockback.adjustedImpulse(new Vector(.15, 0, 0), falling, sync, false, true));
        check(new Vector(.4, .6, 0), PvpKnockback.adjustedImpulse(nativeAir, new Vector(0, -.8, 0), sync, false, true));
        check(new Vector(), PvpKnockback.adjustedImpulse(new Vector(), falling, sync, false, true));
    }

    @Test void landingPredictionIsLimitedToAReasonablePingAndFallingMotion() {
        assertEquals(0, PvpKnockback.predictionTicks(-100));
        assertEquals(1, PvpKnockback.predictionTicks(50));
        assertEquals(3, PvpKnockback.predictionTicks(1500));
        assertNull(PvpKnockback.landingDisplacement(new Vector(.1, .1, 0), 100));
        assertNull(PvpKnockback.landingDisplacement(new Vector(.1, -.8, 0), 100));
        assertNull(PvpKnockback.landingDisplacement(new Vector(2, -.1, 0), 100));
        assertNull(PvpKnockback.landingDisplacement(new Vector(.1, -.1, 0), 0));
        Vector prediction = PvpKnockback.landingDisplacement(new Vector(.1, -.1, 0), 100);
        assertNotNull(prediction);
        assertEquals(.2, prediction.getX(), 1e-12);
        assertEquals(-.47, prediction.getY(), 1e-12);
        assertTrue(PvpKnockback.landingDisplacement(new Vector(.4, -.4, 0), 1500).length() < 1.1);
    }

    @Test void ordinaryHitFilteringExcludesProjectileExplosionAndSpecialMovementAttacks() {
        assertTrue(PvpKnockback.ordinaryDamage(DamageCause.ENTITY_ATTACK));
        assertTrue(PvpKnockback.ordinaryDamage(DamageCause.ENTITY_SWEEP_ATTACK));
        assertFalse(PvpKnockback.ordinaryDamage(DamageCause.PROJECTILE));
        assertFalse(PvpKnockback.ordinaryDamage(DamageCause.ENTITY_EXPLOSION));
        assertTrue(PvpKnockback.ordinaryImpulse(Cause.ENTITY_ATTACK));
        assertTrue(PvpKnockback.ordinaryImpulse(Cause.SWEEP_ATTACK));
        assertFalse(PvpKnockback.ordinaryImpulse(Cause.EXPLOSION));
        assertFalse(PvpKnockback.ordinaryImpulse(Cause.SHIELD_BLOCK));
        assertFalse(PvpKnockback.ordinaryImpulse(Cause.PUSH));
        assertTrue(PvpKnockback.specialWeapon(Material.MACE, 4, false));
        assertFalse(PvpKnockback.specialWeapon(Material.MACE, 0, false));
        assertTrue(PvpKnockback.specialWeapon(Material.NETHERITE_SPEAR, 0, true));
        assertFalse(PvpKnockback.specialWeapon(Material.NETHERITE_SPEAR, 0, false));
    }

    @Test void roundIdentityCannotBeReusedAfterRoundRotationOrRoomExit() {
        Room first = new Room("first", UUID.randomUUID(), false, new YamlConfiguration());
        Room second = new Room("second", UUID.randomUUID(), false, new YamlConfiguration());
        first.generation = 3;
        second.generation = 3;
        assertTrue(PvpKnockback.sameRound(first, 3, first));
        assertFalse(PvpKnockback.sameRound(first, 3, second));
        assertFalse(PvpKnockback.sameRound(first, 2, first));
        assertFalse(PvpKnockback.sameRound(first, 3, null));
    }

    private Vector adjusted(PvpRules.Kb kb, boolean grounded, boolean landing) {
        return PvpKnockback.adjustedImpulse(impulse, velocity, kb, grounded, landing);
    }

    private static void check(Vector expected, Vector actual) {
        assertEquals(expected.getX(), actual.getX(), 1e-12);
        assertEquals(expected.getY(), actual.getY(), 1e-12);
        assertEquals(expected.getZ(), actual.getZ(), 1e-12);
    }
}
