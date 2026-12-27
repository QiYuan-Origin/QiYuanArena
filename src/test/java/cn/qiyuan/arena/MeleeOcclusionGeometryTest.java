package cn.qiyuan.arena;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MeleeOcclusionGeometryTest {
    private static final MeleeOcclusionGeometry.Point ORIGIN = new MeleeOcclusionGeometry.Point(0, 1, 0);
    private static final MeleeOcclusionGeometry.Point FORWARD = new MeleeOcclusionGeometry.Point(0, 0, 1);
    private static final MeleeOcclusionGeometry.Box TARGET = new MeleeOcclusionGeometry.Box(-0.3, 0, 4, 0.3, 2, 4.6);

    @Test
    void contactAtTheSameDistanceDoesNotOccludeTheTarget() {
        var aligned = new MeleeOcclusionGeometry.Box(-0.5, 0, 4, 0.5, 2, 5);
        assertFalse(MeleeOcclusionGeometry.isBlocked(ORIGIN, FORWARD, 5, TARGET, List.of(aligned)));
        assertFalse(Double.isFinite(MeleeOcclusionGeometry.hitDistance(ORIGIN, FORWARD, 3.99, aligned)));
    }

    @Test
    void originInsideAnInterveningHitboxHasZeroEntryDistance() {
        var overlap = new MeleeOcclusionGeometry.Box(-0.5, 0.5, -0.5, 0.5, 1.5, 0.5);
        assertTrue(MeleeOcclusionGeometry.isBlocked(ORIGIN, FORWARD, 5, TARGET, List.of(overlap)));
        org.junit.jupiter.api.Assertions.assertEquals(0.0,
                MeleeOcclusionGeometry.hitDistance(ORIGIN, FORWARD, 0, overlap));
    }

    @Test
    void diagonalRayEntersACornerButClearsLowHitboxes() {
        var low = new MeleeOcclusionGeometry.Box(-1, 0, 1, 1, 0.5, 2);
        var corner = new MeleeOcclusionGeometry.Box(1, 0, 1.9, 2, 2, 2.9);
        assertFalse(Double.isFinite(MeleeOcclusionGeometry.hitDistance(ORIGIN, FORWARD, 4, low)));
        assertFalse(Double.isFinite(MeleeOcclusionGeometry.hitDistance(ORIGIN, FORWARD, 4, corner)));
        var diagonal = new MeleeOcclusionGeometry.Point(1, 0, 1);
        org.junit.jupiter.api.Assertions.assertEquals(1.9 * Math.sqrt(2),
                MeleeOcclusionGeometry.hitDistance(ORIGIN, diagonal, 4, corner), 1e-8);
    }

    @Test
    void lookingAwayAndOutOfReachHaveNoTargetEntry() {
        assertFalse(Double.isFinite(MeleeOcclusionGeometry.hitDistance(ORIGIN, FORWARD, 3, TARGET)));
        assertFalse(Double.isFinite(MeleeOcclusionGeometry.hitDistance(ORIGIN,
                new MeleeOcclusionGeometry.Point(0, 0, -1), 5, TARGET)));
    }

    @Test
    void frontPlayerBlocksTheTargetBehindThem() {
        var frontPlayer = new MeleeOcclusionGeometry.Box(-0.3, 0, 2, 0.3, 2, 2.6);

        assertTrue(MeleeOcclusionGeometry.isBlocked(ORIGIN, FORWARD, 5, TARGET, List.of(frontPlayer)));
    }

    @Test
    void playerBehindTheTargetDoesNotBlockIt() {
        var rearPlayer = new MeleeOcclusionGeometry.Box(-0.3, 0, 4.8, 0.3, 2, 5.4);

        assertFalse(MeleeOcclusionGeometry.isBlocked(ORIGIN, FORWARD, 5, TARGET, List.of(rearPlayer)));
    }

    @Test
    void playerOutsideTheRayDoesNotBlockIt() {
        var sidePlayer = new MeleeOcclusionGeometry.Box(0.5, 0, 2, 1.1, 2, 2.6);

        assertFalse(MeleeOcclusionGeometry.isBlocked(ORIGIN, FORWARD, 5, TARGET, List.of(sidePlayer)));
    }

    @Test
    void sweepProjectileAndLegalPiercingRemainUncancelled() {
        assertFalse(MeleeOcclusionGeometry.shouldCancel(false, false, true));
        assertFalse(MeleeOcclusionGeometry.shouldCancel(true, true, true));
    }

    @Test
    void ordinaryDirectMeleeIsCancelledWhenOccluded() {
        assertTrue(MeleeOcclusionGeometry.shouldCancel(true, false, true));
        assertFalse(MeleeOcclusionGeometry.shouldCancel(true, false, false));
    }
}
