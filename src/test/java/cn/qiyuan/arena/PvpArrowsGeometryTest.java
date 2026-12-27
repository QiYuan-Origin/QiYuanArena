package cn.qiyuan.arena;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PvpArrowsGeometryTest {
    private static BoundingBox box(double x, double y, double z, double halfWidth, double height) {
        return new BoundingBox(x - halfWidth, y, z - halfWidth,
                x + halfWidth, y + height, z + halfWidth);
    }

    @Test void shieldFacesTheIncomingTrajectoryEvenAfterTheTargetCrossesTheArrow(){
        for(int yaw=-180;yaw<180;yaw+=10){
            var a=Math.toRadians(yaw);
            var incoming=new Vector(Math.sin(a),-.15,-Math.cos(a));
            assertTrue(PvpArrowsGeometry.frontShield(true,0,yaw,incoming));
            assertFalse(PvpArrowsGeometry.frontShield(true,1,yaw,incoming));
            assertFalse(PvpArrowsGeometry.frontShield(false,0,yaw,incoming));
            assertFalse(PvpArrowsGeometry.frontShield(true,0,yaw,incoming.clone().multiply(-1)));
            var center=new Vector(2,70,7);
            var behind=center.clone().add(incoming);
            var contact=PvpArrowsGeometry.shieldContact(behind,center,incoming,yaw);
            assertEquals(behind.getY(),contact.getY());
            assertTrue(contact.subtract(center).setY(0).dot(incoming)<0);
            var ahead=center.clone().subtract(incoming);
            assertSame(ahead,PvpArrowsGeometry.shieldContact(ahead,center,incoming,yaw));
        }
    }

    @Test void incomingMotionCannotTurnAnArrowIntoAPull() {
        var old = new Vector(-1.2, -.12, .6);
        var delta = new Vector(1, .38, -.3); // -1.2/2 + 0.4 = -0.2 before the correction
        var revised = PvpArrowsGeometry.forwardImpact(new Vector(3, -.5, 0), old, delta);
        assertEquals(.4, old.getX() + revised.getX(), 1e-7);
        assertEquals(delta.getZ(), revised.getZ());
        assertEquals(delta.getY(), revised.getY());
        assertEquals(new Vector(1, .38, -.3), delta);
        assertEquals(new Vector(-1.2, -.12, .6), old);
    }

    @Test void diagonalHitsPreserveArmorResistanceAndOnlyCorrectTheReversedAxis() {
        for (int degrees = 0; degrees < 360; degrees += 5) {
            double radians = Math.toRadians(degrees);
            var forward = new Vector(Math.cos(radians), 0, Math.sin(radians));
            var side = new Vector(-forward.getZ(), 0, forward.getX());
            for (double push : new double[]{.24, .4}) {
                var old = forward.clone().multiply(-1.5).add(side.clone().multiply(.7)).setY(.16);
                var delta = old.clone().multiply(-.5).setY(0).add(forward.clone().multiply(push));
                Vector result = old.clone().add(PvpArrowsGeometry.forwardImpact(forward, old, delta));
                assertEquals(push, result.dot(forward), 1e-7);
                assertEquals(.35, result.dot(side), 1e-7);
                assertEquals(.16, result.getY());
            }
        }
    }

    @Test void keepForwardMotionEvenWhenTheDeltaItselfIsNegative() {
        var arrow = new Vector(1, 0, 0);
        var slowing = new Vector(-.2, .1, 0);
        assertSame(slowing, PvpArrowsGeometry.forwardImpact(arrow, new Vector(1.2, 0, 0), slowing));
        var outward = new Vector(.5, 0, 0);
        assertSame(outward, PvpArrowsGeometry.forwardImpact(arrow, new Vector(-.2, 0, 0), outward));
        var reverse = new Vector(-.4, .2, 0);
        assertEquals(.4, PvpArrowsGeometry.forwardImpact(arrow, new Vector(), reverse).getX(), 1e-7);
    }

    @Test void keepVerticalShotsZeroImpulseAndFullResistanceUnchanged() {
        var delta = new Vector(.6, .1, 0);
        var old = new Vector(-1.2, 0, 0);
        assertSame(delta, PvpArrowsGeometry.forwardImpact(new Vector(0, -3, 0), old, delta));
        assertSame(delta, PvpArrowsGeometry.forwardImpact(new Vector(1, 0, 0), old, delta));
        var zero = new Vector();
        assertSame(zero, PvpArrowsGeometry.forwardImpact(new Vector(1, 0, 0), old, zero));
        assertSame(delta, PvpArrowsGeometry.forwardImpact(new Vector(Double.NaN, 0, 0), old, delta));
    }

    @Test void detectsArrowCrossingAPlayerMovingAcrossItsPath() {
        var playerBefore = box(0, 0, -2, .3, 1.8);
        var playerAfter = box(0, 0, 2, .3, 1.8);
        double time = PvpArrowsGeometry.contact(new Vector(-3, 1, 0), new Vector(3, 1, 0),
                playerBefore, playerAfter);
        assertTrue(Double.isFinite(time));
        assertEquals(.45, time, .0001);
    }

    @Test void detectsTheReverseCrossingAtTheSameTime() {
        assertEquals(.45, PvpArrowsGeometry.contact(new Vector(-3, 1, 0), new Vector(3, 1, 0),
                box(0, 0, 2, .3, 1.8), box(0, 0, -2, .3, 1.8)), .0001);
    }

    @Test void doesNotTreatTheUnionOfTwoPlayerPositionsAsAHit() {
        var playerBefore = box(0, 0, 2, .3, 1.8);
        // The arrow passes x=0 halfway through the tick, but the player reaches z=0 at t=.8.
        var playerAfter = box(0, 0, -.5, .3, 1.8);
        double time = PvpArrowsGeometry.contact(new Vector(-3, 1, 0), new Vector(3, 1, 0),
                playerBefore, playerAfter);
        assertTrue(Double.isInfinite(time));
    }

    @Test void detectsStationaryTargetAndContactAtStepBoundary() {
        var stationary = box(1, 0, 0, .3, 1.8);
        double time = PvpArrowsGeometry.contact(new Vector(0, 1, 0), new Vector(.7, 1, 0), stationary, stationary);
        assertEquals(1, time, .0001);
        assertTrue(PvpArrowsGeometry.before(.4, .6));
        assertFalse(PvpArrowsGeometry.before(.6, .4));
        assertFalse(PvpArrowsGeometry.before(.5, .5));
    }

    @Test void refusesShapeChangesAndNonVanillaArrowSteps() {
        var standing = box(0, 0, 0, .3, 1.8);
        var crouching = box(0, 0, 0, .3, 1.5);
        assertTrue(Double.isInfinite(PvpArrowsGeometry.contact(new Vector(-1, 1, 0), new Vector(1, 1, 0),
                standing, crouching)));
        assertTrue(PvpArrowsGeometry.ordinaryStep(new Vector(.25, 0, 0), new Vector(.25, 0, 0)));
        assertFalse(PvpArrowsGeometry.ordinaryStep(new Vector(.25, 0, 0), new Vector(.5, 0, 0)));
    }
}
