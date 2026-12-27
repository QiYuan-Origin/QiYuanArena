package cn.qiyuan.arena;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Time-of-contact calculation for a point and a moving player hitbox in one tick. */
final class PvpArrowsGeometry {
    private static final double EPSILON = 1.0E-7;

    private PvpArrowsGeometry() { }

    // Native shield direction is calculated from the source position and head yaw.
    // A moving victim may already be on the other side of an interpolated contact.
    static boolean frontShield(boolean blocking, int pierce, double yaw, Vector incoming) {
        if (!blocking || pierce > 0) return false;
        double angle = Math.toRadians(yaw);
        return Math.sin(angle)*incoming.getX() - Math.cos(angle)*incoming.getZ() >= -EPSILON;
    }

    static Vector shieldContact(Vector contact, Vector center, Vector incoming, double yaw) {
        double angle = Math.toRadians(yaw);
        double dx = -Math.sin(angle), dz = Math.cos(angle);
        double lateral = (contact.getX()-center.getX())*dx+(contact.getZ()-center.getZ())*dz;
        if (lateral > EPSILON) return contact;
        double speed = Math.hypot(incoming.getX(), incoming.getZ());
        if (speed <= EPSILON) return new Vector(center.getX()+dx*.31,contact.getY(),center.getZ()+dz*.31);
        return new Vector(center.getX()-.31*incoming.getX()/speed+dx*1e-6,
                contact.getY(),center.getZ()-.31*incoming.getZ()/speed+dz*1e-6);
    }

    static boolean translated(BoundingBox from, BoundingBox to) {
        return Math.abs(from.getWidthX() - to.getWidthX()) < EPSILON
                && Math.abs(from.getHeight() - to.getHeight()) < EPSILON
                && Math.abs(from.getWidthZ() - to.getWidthZ()) < EPSILON;
    }

    static double sweep(Vector from,Vector to,BoundingBox oldBox,BoundingBox newBox,boolean moving,double margin){
        BoundingBox end=newBox.clone().expand(margin);
        return contact(from,to,moving?oldBox.clone().expand(margin):end,end);
    }

    static double contact(Vector from, Vector to, BoundingBox oldBox, BoundingBox newBox) {
        if (!translated(oldBox, newBox)) return Double.POSITIVE_INFINITY;
        // Both paths use the same fraction of the tick. A union of the boxes would
        // report hits where the player and projectile never occupied the same space.
        Vector motion = newBox.getMin().subtract(oldBox.getMin());
        Vector relativeEnd = to.clone().subtract(motion);
        Vector delta = relativeEnd.subtract(from);
        double entry = 0.0, exit = 1.0;
        double[] origins = {from.getX(), from.getY(), from.getZ()};
        double[] changes = {delta.getX(), delta.getY(), delta.getZ()};
        double[] minima = {oldBox.getMinX(), oldBox.getMinY(), oldBox.getMinZ()};
        double[] maxima = {oldBox.getMaxX(), oldBox.getMaxY(), oldBox.getMaxZ()};
        for (int axis = 0; axis < 3; axis++) {
            double origin = origins[axis], change = changes[axis];
            if (Math.abs(change) < EPSILON) {
                if (origin < minima[axis] || origin > maxima[axis]) return Double.POSITIVE_INFINITY;
                continue;
            }
            double first = (minima[axis] - origin) / change;
            double last = (maxima[axis] - origin) / change;
            entry = Math.max(entry, Math.min(first, last));
            exit = Math.min(exit, Math.max(first, last));
            if (entry > exit) return Double.POSITIVE_INFINITY;
        }
        return entry;
    }

    static boolean before(double collision, double obstruction) {
        return Double.isFinite(collision) && collision + EPSILON < obstruction;
    }

    /**
     * Paper supplies a delta, while the actual motion along the arrow is old + delta.
     * In 1.21.11 the base hit retains half of old horizontal motion, so delta + old/2
     * recovers the actual push after resistance. Remove opposing carry only when it
     * would leave the target moving backwards. Never replace lateral or vertical motion.
     */
    static Vector forwardImpact(Vector arrow, Vector old, Vector delta) {
        double length = Math.hypot(arrow.getX(), arrow.getZ());
        // Below this threshold the engine picks an arbitrary horizontal heading.
        if (!Double.isFinite(length) || length * length < 1.0E-5 || delta.lengthSquared() < 1.0E-12) return delta;
        double x = arrow.getX() / length, z = arrow.getZ() / length;
        double incoming = old.getX() * x + old.getZ() * z;
        double change = delta.getX() * x + delta.getZ() * z;
        double result = incoming + change;
        if (!Double.isFinite(result) || result >= -EPSILON) return delta;
        double push = Math.abs(incoming * .5 + change);
        if (push <= EPSILON || push > .40001) return delta;
        double correction = push - result;
        return new Vector(delta.getX() + x * correction, delta.getY(), delta.getZ() + z * correction);
    }

    static boolean ordinaryStep(Vector displacement, Vector expected) {
        return displacement.distanceSquared(expected) < EPSILON * EPSILON;
    }
}
