package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class PvpWindMathTest {
    private static final PvpWindMath.Point ZERO = new PvpWindMath.Point(0, 0, 0);

    @Test
    void detectsPearlSweepingAcrossStationaryWindCharge() {
        double fraction = intersect(new PvpWindMath.Point(-2, 0, 0), new PvpWindMath.Point(2, 0, 0),
                ZERO, ZERO, 0);
        assertEquals(.375, fraction, 1.0E-9);
    }

    @Test
    void detectsTwoProjectilesCrossingBetweenTickEndpoints() {
        double fraction = intersect(new PvpWindMath.Point(-1, 0, 0), new PvpWindMath.Point(1, 0, 0),
                new PvpWindMath.Point(1, 0, 0), new PvpWindMath.Point(-1, 0, 0), 0);
        assertEquals(.375, fraction, 1.0E-9);
    }

    @Test
    void expandsOnlyByConfiguredRadiusAndVanillaMargin() {
        double noRadius = intersect(new PvpWindMath.Point(-2, .51, 0), new PvpWindMath.Point(2, .51, 0),
                ZERO, ZERO, 0);
        double withRadius = intersect(new PvpWindMath.Point(-2, .51, 0), new PvpWindMath.Point(2, .51, 0),
                ZERO, ZERO, .02);
        assertTrue(Double.isNaN(noRadius));
        assertTrue(Double.isFinite(withRadius));
    }

    @Test
    void parallelPathsOutsideExpandedBoxDoNotHit() {
        double fraction = intersect(new PvpWindMath.Point(-2, .8, 0), new PvpWindMath.Point(2, .8, 0),
                ZERO, ZERO, .1);
        assertTrue(Double.isNaN(fraction));
    }

    @Test
    void overlapAtBeginningAndEndIsCounted() {
        assertEquals(0, intersect(ZERO, new PvpWindMath.Point(1, 0, 0), ZERO, ZERO, 0));
        assertEquals(.5, intersect(new PvpWindMath.Point(-2, 0, 0), ZERO,
                ZERO, ZERO, .5));
    }

    @Test
    void rejectsInvalidGeometryAndNegativeExpansion() {
        assertTrue(Double.isNaN(PvpWindMath.firstIntersection(null, ZERO, ZERO, ZERO,
                -.5, -.5, -.5, .5, .5, .5, 0)));
        assertTrue(Double.isNaN(PvpWindMath.firstIntersection(ZERO, ZERO, ZERO, ZERO,
                -.5, -.5, -.5, .5, .5, .5, -1)));
    }

    @Test
    void momentumRequiresFastDownwardThrowAtLowAngleToFeetAndHeight() {
        assertTrue(PvpWindMath.momentumResetEligible(-.75, 75, 2.5001));
        assertTrue(PvpWindMath.momentumResetEligible(-2, 90, Double.POSITIVE_INFINITY));
        assertFalse(PvpWindMath.momentumResetEligible(-.749, 90, 10));
        assertFalse(PvpWindMath.momentumResetEligible(-2, 74.99f, 10));
        assertFalse(PvpWindMath.momentumResetEligible(-2, 90, 2.5));
        assertFalse(PvpWindMath.momentumResetEligible(-2, 90, Double.NEGATIVE_INFINITY));
        assertFalse(PvpWindMath.momentumResetEligible(0, 90, 10));
    }

    @Test
    void momentumResetWindBurstMatchesVanillaExplosionPitchRange() {
        assertEquals(.7f, PvpWindMath.vanillaWindBurstPitch(.5f, .5f), 1.0E-6f);
        assertEquals(.56f, PvpWindMath.vanillaWindBurstPitch(0, 1), 1.0E-6f);
        assertEquals(.84f, PvpWindMath.vanillaWindBurstPitch(1, 0), 1.0E-6f);
    }

    private static double intersect(PvpWindMath.Point pearlFrom, PvpWindMath.Point pearlTo,
                                    PvpWindMath.Point windFrom, PvpWindMath.Point windTo, double expansion) {
        return PvpWindMath.firstIntersection(pearlFrom, pearlTo, windFrom, windTo,
                -.5, -.5, -.5, .5, .5, .5, expansion);
    }
}
