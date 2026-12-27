package cn.qiyuan.arena;

import cn.qiyuan.arena.LegacyDefense.Protection;
import cn.qiyuan.arena.LegacyDefense.ProtectionTotal;
import com.google.common.base.Function;
import java.lang.reflect.Proxy;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@SuppressWarnings({"deprecation", "removal"})
final class LegacyDefenseTest {
    private static final double EPS = 1e-8;
    private static final IntUnaryOperator LOW = n -> 0;
    private static final IntUnaryOperator HIGH = n -> n - 1;

    @Test void perPieceProtectionFactorsUseThePreCombatUpdateTable() {
        int[][] expected = {{1,2,3,5}, {2,4,6,9}, {5,8,12,18}, {3,5,7,11}, {3,5,7,11}};
        for (var kind : Protection.values()) {
            assertEquals(0, kind.points(0));
            for (int level = 1; level <= 4; ++level) {
                assertEquals(expected[kind.ordinal()][level - 1], kind.points(level), kind + " " + level);
            }
        }
    }

    @Test void rollOnceAfterSummingAndCapBeforeAndAfterTheRoll() {
        var total = new ProtectionTotal();
        assertEquals(0, total.roll(n -> fail("no protection to roll")));
        total.add(Protection.GENERAL, 4);
        assertEquals(3, total.roll(LOW));
        assertEquals(5, total.roll(HIGH));
        for (int i = 1; i < 4; i++) total.add(Protection.GENERAL, 4);
        assertEquals(10, total.roll(LOW));
        assertEquals(20, total.roll(HIGH));
        total.add(Protection.FALL, 4);
        assertEquals(13, total.roll(LOW));
        assertEquals(20, total.roll(HIGH));
        assertEquals(19, total.roll(bound -> { assertEquals(13, bound); return 6; }));
    }

    @Test void stackedCustomKitEnchantmentsReplaceOnlyTheStandardContribution() {
        var total = new ProtectionTotal();
        assertEquals(.2, total.reduction(.2, LOW), EPS);
        total.add(Protection.PROJECTILE, 4);
        total.add(Protection.FIRE, 4);
        // Fireballs can match both types. Four other protection points survive.
        assertEquals(.56, total.reduction(.8, LOW), EPS);
        assertEquals(.8, total.reduction(.8, HIGH), EPS);
        total.add(Protection.GENERAL, 255);
        assertEquals(13, total.roll(LOW));
    }

    private static <T> T unused(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (object, method, args) -> { throw new AssertionError(method); }));
    }

    private static EntityDamageEvent damage(double amount, Map<DamageModifier, Double> adjustments) {
        var amounts = new EnumMap<DamageModifier, Double>(DamageModifier.class);
        amounts.put(DamageModifier.BASE, amount);
        amounts.putAll(adjustments);
        var functions = new EnumMap<DamageModifier, Function<Double, Double>>(DamageModifier.class);
        for (var key : amounts.keySet()) functions.put(key, n -> 0d);
        return new EntityDamageEvent(unused(Player.class), DamageCause.ENTITY_ATTACK,
                unused(DamageSource.class), amounts, functions);
    }

    @Test void flatArmorIgnoresModernToughnessAndDamageStrength() {
        for (double amount : new double[]{1, 6, 8, 42}) {
            var event = damage(amount, Map.of(DamageModifier.ARMOR, -amount * .55));
            LegacyDefense.reduce(event, 20, false, false, new ProtectionTotal(), 0, LOW);
            assertEquals(amount * .2, event.getFinalDamage(), EPS);
            assertEquals(amount, event.getDamage(), EPS);
        }
    }

    @Test void nativeHurtWindowAndOtherPreArmorModifiersAreAppliedOnlyOnce() {
        var event = damage(16, Map.of(DamageModifier.INVULNERABILITY_REDUCTION, -4d,
                DamageModifier.HARD_HAT, -3d, DamageModifier.BLOCKING, -1d, DamageModifier.ARMOR, -2d));
        LegacyDefense.reduce(event, 15, true, false, new ProtectionTotal(), 0, LOW);
        assertFalse(event.isCancelled());
        assertEquals(-4, event.getDamage(DamageModifier.INVULNERABILITY_REDUCTION), EPS);
        assertEquals(-3, event.getDamage(DamageModifier.HARD_HAT), EPS);
        assertEquals(-1, event.getDamage(DamageModifier.BLOCKING), EPS);
        assertEquals(3.2, event.getFinalDamage(), EPS);
    }

    @Test void loweringModernAxeDamageCannotEraseAnExistingHurtWindow() {
        for (double previous : new double[]{6, 7}) {
            var event = damage(9, Map.of(DamageModifier.INVULNERABILITY_REDUCTION, -previous,
                    DamageModifier.ARMOR, -1d));
            event.setDamage(DamageModifier.BASE, 6);
            event.setDamage(DamageModifier.INVULNERABILITY_REDUCTION, 0);
            LegacyDefense.reduce(event, 15, true, false, new ProtectionTotal(), 0, LOW);
            assertTrue(event.isCancelled());
        }
    }

    @Test void guardReducesOnlyAcceptedDeltaWithoutChangingNativeBlockOrLastHurt() {
        var event = damage(8, Map.of(DamageModifier.INVULNERABILITY_REDUCTION, -4d,
                DamageModifier.BLOCKING, 0d, DamageModifier.ARMOR, -2d));
        LegacyDefense.reduce(event, 15, true, false, new ProtectionTotal(), 0, LOW);
        // Raw 8 minus prior 4. Sword block leaves 2.5, iron armor leaves 1.
        assertEquals(1, event.getFinalDamage(), EPS);
        assertEquals(8, event.getDamage(), EPS);
        assertEquals(0, event.getDamage(DamageModifier.BLOCKING), EPS);
        assertEquals(-4, event.getDamage(DamageModifier.INVULNERABILITY_REDUCTION), EPS);
        assertEquals(-3, event.getDamage(DamageModifier.ARMOR), EPS);
        assertFalse(event.isCancelled());
    }

    @Test void bypassIgnoresBothSwordAndArmorEvenOnFullyEquippedPlayer() {
        var event = damage(6, Map.of(DamageModifier.ARMOR, 0d, DamageModifier.BLOCKING, 0d));
        LegacyDefense.reduce(event, 20, true, true, new ProtectionTotal(), 0, LOW);
        assertEquals(6, event.getFinalDamage(), EPS);
        assertEquals(0, event.getDamage(DamageModifier.ARMOR), EPS);
        assertEquals(0, event.getDamage(DamageModifier.BLOCKING), EPS);
    }

    @Test void armorThenNativeResistanceThenProtectionThenAbsorption() {
        var event = damage(10, Map.of(DamageModifier.ARMOR, -5d, DamageModifier.RESISTANCE, -1d,
                DamageModifier.MAGIC, -.64, DamageModifier.ABSORPTION, -.5));
        var total = new ProtectionTotal();
        total.add(Protection.GENERAL, 4);
        LegacyDefense.reduce(event, 20, false, false, total, .5, HIGH);
        assertEquals(-8, event.getDamage(DamageModifier.ARMOR), EPS);
        assertEquals(-.4, event.getDamage(DamageModifier.RESISTANCE), EPS);
        assertEquals(-.32, event.getDamage(DamageModifier.MAGIC), EPS);
        assertEquals(-.5, event.getDamage(DamageModifier.ABSORPTION), EPS);
        assertEquals(.78, event.getFinalDamage(), EPS);
    }

    @Test void armorBypassStillAllowsFeatherFallingAndDoesNotOverdrawAbsorption() {
        var event = damage(10, Map.of(DamageModifier.ARMOR, 0d, DamageModifier.MAGIC, -4.8,
                DamageModifier.ABSORPTION, -5.2));
        var total = new ProtectionTotal();
        total.add(Protection.FALL, 4);
        LegacyDefense.reduce(event, 20, true, true, total, 12, HIGH);
        assertEquals(0, event.getDamage(DamageModifier.ARMOR), EPS);
        assertEquals(-7.2, event.getDamage(DamageModifier.MAGIC), EPS);
        assertEquals(-2.8, event.getDamage(DamageModifier.ABSORPTION), EPS);
        assertEquals(0, event.getFinalDamage(), EPS);
        assertFalse(event.isCancelled());
    }

    @Test void fullResistanceConsumesNoAbsorptionAndNoProtectionRoll() {
        var event = damage(10, Map.of(DamageModifier.ARMOR, -2d, DamageModifier.RESISTANCE, -8d,
                DamageModifier.MAGIC, 0d, DamageModifier.ABSORPTION, 0d));
        var total = new ProtectionTotal();
        total.add(Protection.GENERAL, 1);
        LegacyDefense.reduce(event, 15, false, false, total, 20, n -> fail("no damage after resistance"));
        assertEquals(0, event.getFinalDamage(), EPS);
        assertEquals(0, event.getDamage(DamageModifier.ABSORPTION), EPS);
    }
}
