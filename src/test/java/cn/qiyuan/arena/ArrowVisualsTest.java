package cn.qiyuan.arena;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArrowVisualsTest {
    @Test void ordinaryAndUnknownFlightsKeepTheirVelocity() {
        for (double ticks : new double[]{0, -1, 2.16, 5, Double.NaN, Double.POSITIVE_INFINITY})
            assertEquals(1, ArrowVisuals.Timing.pace(ticks));
    }

    @Test void closeShotsStayInFrontOfTheTargetForThreeTicks() {
        for (double ticks : new double[]{0.4, 0.8, 1, 1.5, 2, 2.15}) {
            double speed = ArrowVisuals.Timing.pace(ticks);
            assertTrue(speed > 0 && speed * 3 < ticks);
            assertEquals(ticks, speed * 4, 1e-8);
        }
    }

    @Test void gapsCanStartJustAfterLaunchButMustOverlapTheOpeningFlight() {
        long start = 1_000_000_000L;
        assertTrue(ArrowVisuals.Timing.missedStart(start, start-150_000_000, start+290_000_000));
        assertTrue(ArrowVisuals.Timing.missedStart(start, start+60_000_000, start+260_000_000));
        assertFalse(ArrowVisuals.Timing.missedStart(start, start-150_000_000, start-1));
        assertFalse(ArrowVisuals.Timing.missedStart(start, start+130_000_000, start+300_000_000));
        assertFalse(ArrowVisuals.Timing.missedStart(start, start, start+60_000_000));
    }

    @Test void visualWindowIsBoundedAndDoesNotHoldLateRemovals(){
        long window = ArrowVisuals.Timing.VISIBLE_NANOS;
        assertEquals(120_000_000L, window);
        assertEquals(window, ArrowVisuals.Timing.remaining(0));
        assertEquals(70_000_000L, ArrowVisuals.Timing.remaining(50_000_000L));
        assertEquals(1L, ArrowVisuals.Timing.remaining(window-1));
        assertEquals(0L, ArrowVisuals.Timing.remaining(window));
        assertEquals(0L, ArrowVisuals.Timing.remaining(Long.MAX_VALUE));
        assertEquals(0L, ArrowVisuals.Timing.remaining(-1));
    }
}
