package cn.qiyuan.arena;

import cn.qiyuan.arena.LegacyProjectiles.Shot;
import java.util.List;
import java.util.function.DoubleSupplier;
import org.bukkit.potion.PotionType;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class LegacyProjectilesTest {
    private static final double EPS = 1e-9;
    private static final DoubleSupplier ZERO = () -> 0;

    @Test void bowUsesDrawAndNoAdditionalVelocity() {
        assertVector(new Vector(0, 0, 3), Shot.BOW.velocity(0, 0, 1, ZERO));
        assertVector(new Vector(-1.5, 0, 0), Shot.BOW.velocity(90, 0, .5f, ZERO));
        assertVector(new Vector(0, -3, 0), Shot.BOW.velocity(-77, 90, 1, ZERO));
        assertVector(new Vector(0, 3, 0), Shot.BOW.velocity(122, -90, 1, ZERO));
    }

    @Test void castAndHandThrowsKeepTheirSpeedAtSteepAngles() {
        for (int pitch = -90; pitch <= 90; pitch++) {
            assertEquals(1.5, Shot.HOOK.velocity(45, pitch, 1, ZERO).length(), EPS);
            assertEquals(1.5, Shot.THROW.velocity(45, pitch, 1, ZERO).length(), EPS);
            assertEquals(.5, Shot.SPLASH.velocity(45, pitch, 1, ZERO).length(), EPS);
            assertEquals(.7, Shot.EXPERIENCE.velocity(45, pitch, 1, ZERO).length(), EPS);
        }
        assertVector(new Vector(0, 1.5, 0), Shot.THROW.velocity(0, -90, 1, ZERO));
        assertVector(new Vector(0, -1.5, 0), Shot.THROW.velocity(0, 90, 1, ZERO));
    }

    @Test void newTickOrderDoesNotShortenTheFirstThrownStep() {
        var step = new Vector(.1, -.4, -.2);
        for (boolean water : new boolean[]{false, true}) {
            for (var kind : List.of(Shot.THROW, Shot.SPLASH, Shot.EXPERIENCE)) {
                double gravity = kind == Shot.SPLASH ? .05 : kind == Shot.EXPERIENCE ? .07 : .03;
                var initial = kind.beforeFirstTick(step, water);
                assertVector(step, initial.subtract(new Vector(0, gravity, 0)).multiply(water ? .8f : .99f));
            }
            assertVector(step, Shot.BOW.beforeFirstTick(step, water));
            assertVector(step, Shot.HOOK.beforeFirstTick(step, water));
        }
        assertVector(new Vector(.1, -.4, -.2), step);
    }

    @Test void throwOffsetAffectsOnlyVerticalInputBeforeNormalization() {
        Vector aim = new Vector(0, Math.sin(Math.toRadians(20)), 1).normalize();
        assertVector(aim.clone().multiply(.5), Shot.SPLASH.velocity(0, 0, 1, ZERO));
        assertVector(aim.clone().multiply(.7), Shot.EXPERIENCE.velocity(0, 0, 1, ZERO));
        assertVector(new Vector(0, 0, .5), Shot.SPLASH.velocity(0, 20, 1, ZERO));
        assertTrue(Shot.SPLASH.velocity(0, 90, 1, ZERO).getY() < -.49);
    }

    @Test void independentErrorIsAppliedBeforeScalingWithoutRenormalizing() {
        var error = List.of(1d, -2d, .5d).iterator();
        assertVector(new Vector(.0075, -.015, 1.00375).multiply(1.5),
                Shot.THROW.velocity(0, 0, 1, error::next));
    }

    @Test void handOriginUsesEyeHeightAndFollowsYaw() {
        var eye = new Vector(0, 65.62, 0);
        assertVector(new Vector(-.16, 65.52, 0), LegacyProjectiles.origin(eye, 0, pos -> false));
        assertVector(new Vector(0, 65.52, -.16), LegacyProjectiles.origin(eye, 90, pos -> false));
        assertVector(new Vector(.16, 65.52, 0), LegacyProjectiles.origin(eye, 180, pos -> false));
        assertVector(new Vector(0, 65.52, .16), LegacyProjectiles.origin(eye, -90, pos -> false));
        assertVector(new Vector(0, 65.62, 0), eye);
    }

    @Test void touchingCoverUsesClearEyePositionOrSmallCeilingAdjustment() {
        var eye = new Vector(.30, 65.62, .50);
        assertVector(new Vector(.30, 65.52, .50),
                LegacyProjectiles.origin(eye, 0, pos -> pos.getX() < .25));
        assertVector(new Vector(.30, 65.4575, .50),
                LegacyProjectiles.origin(eye, 0, pos -> pos.getY() + .5 > 66));
        assertVector(new Vector(.30, 65.52, .50),
                LegacyProjectiles.origin(eye, 0, pos -> true));
    }

    @Test void originalSplashDurationsAreRoundedBeforeDistanceFalloff() {
        assertEquals(2701, LegacyProjectiles.splashTicks(PotionType.SWIFTNESS));
        assertEquals(1351, LegacyProjectiles.splashTicks(PotionType.STRONG_STRENGTH));
        assertEquals(7201, LegacyProjectiles.splashTicks(PotionType.LONG_FIRE_RESISTANCE));
        assertEquals(3601, LegacyProjectiles.splashTicks(PotionType.LONG_WEAKNESS));
        assertEquals(676, LegacyProjectiles.splashTicks(PotionType.REGENERATION));
        assertEquals(338, LegacyProjectiles.splashTicks(PotionType.STRONG_REGENERATION));
        assertEquals(1801, LegacyProjectiles.splashTicks(PotionType.LONG_POISON));
    }

    @Test void instantEffectsAndNewerPotionsAreUntouched() {
        for (var type : List.of(PotionType.HEALING, PotionType.STRONG_HEALING, PotionType.HARMING,
                PotionType.STRONG_HARMING, PotionType.WATER, PotionType.STRONG_SLOWNESS,
                PotionType.TURTLE_MASTER, PotionType.SLOW_FALLING))
            assertEquals(0, LegacyProjectiles.splashTicks(type));
        assertEquals(0, LegacyProjectiles.splashTicks(null));
    }

    private static void assertVector(Vector expected, Vector actual) {
        assertEquals(expected.getX(), actual.getX(), EPS);
        assertEquals(expected.getY(), actual.getY(), EPS);
        assertEquals(expected.getZ(), actual.getZ(), EPS);
    }
}
