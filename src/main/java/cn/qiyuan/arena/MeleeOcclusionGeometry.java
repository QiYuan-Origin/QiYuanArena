package cn.qiyuan.arena;

import java.util.List;

/** Intersection tests for direct melee and intervening hitboxes. */
final class MeleeOcclusionGeometry {
    private static final double PARALLEL_EPSILON = 1.0e-9;
    private static final double HIT_EPSILON = 1.0e-6;

    private MeleeOcclusionGeometry() {
    }

    static boolean isBlocked(Point origin, Point direction, double maxDistance, Box target, List<Box> blockers) {
        double targetDistance = hitDistance(origin, direction, maxDistance, target);
        if (!Double.isFinite(targetDistance)) {
            return false;
        }

        for (Box blocker : blockers) {
            double blockerDistance = hitDistance(origin, direction, targetDistance, blocker);
            if (Double.isFinite(blockerDistance) && blockerDistance + HIT_EPSILON < targetDistance) {
                return true;
            }
        }
        return false;
    }

    static boolean shouldCancel(boolean directMelee, boolean legalPiercing, boolean blocked) {
        return directMelee && !legalPiercing && blocked;
    }

    static double hitDistance(Point origin, Point direction, double maxDistance, Box box) {
        if (maxDistance < 0.0) {
            return Double.POSITIVE_INFINITY;
        }

        double directionLength = Math.sqrt(direction.x * direction.x + direction.y * direction.y
                + direction.z * direction.z);
        if (directionLength < PARALLEL_EPSILON) {
            return Double.POSITIVE_INFINITY;
        }

        double[] start = {origin.x, origin.y, origin.z};
        double[] unit = {direction.x / directionLength, direction.y / directionLength, direction.z / directionLength};
        double[] min = {box.minX, box.minY, box.minZ};
        double[] max = {box.maxX, box.maxY, box.maxZ};
        double entry = 0.0;
        double exit = maxDistance;

        for (int axis = 0; axis < start.length; axis++) {
            if (Math.abs(unit[axis]) < PARALLEL_EPSILON) {
                if (start[axis] < min[axis] || start[axis] > max[axis]) {
                    return Double.POSITIVE_INFINITY;
                }
                continue;
            }

            double near = (min[axis] - start[axis]) / unit[axis];
            double far = (max[axis] - start[axis]) / unit[axis];
            if (near > far) {
                double swap = near;
                near = far;
                far = swap;
            }
            entry = Math.max(entry, near);
            exit = Math.min(exit, far);
            if (exit < entry) {
                return Double.POSITIVE_INFINITY;
            }
        }

        return exit < 0.0 || entry > maxDistance ? Double.POSITIVE_INFINITY : Math.max(0.0, entry);
    }

    record Point(double x, double y, double z) {
        Point subtract(Point other) {
            return new Point(x - other.x, y - other.y, z - other.z);
        }

        Point normalize() {
            double length = Math.sqrt(x * x + y * y + z * z);
            return length < PARALLEL_EPSILON ? new Point(0.0, 0.0, 0.0)
                    : new Point(x / length, y / length, z / length);
        }

        double distance(Point other) {
            double dx = x - other.x;
            double dy = y - other.y;
            double dz = z - other.z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        Point atDistance(Point direction, double distance) {
            Point unit = direction.normalize();
            return new Point(x + unit.x * distance, y + unit.y * distance, z + unit.z * distance);
        }
    }

    record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        Point center() {
            return new Point((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5);
        }
    }
}
