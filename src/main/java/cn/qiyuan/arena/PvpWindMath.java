package cn.qiyuan.arena;

/** Small, allocation-free collision math shared by the wind-charge checks and tests. */
final class PvpWindMath {
    private PvpWindMath() { }

    record Point(double x, double y, double z) { }

    /**
     * Returns the first fraction where the pearl enters the moving wind-charge box,
     * or NaN when the swept paths do not intersect. Bounds are relative to the
     * wind-charge position, matching an entity AABB that can be vertically offset.
     */
    static double firstIntersection(Point pearlFrom, Point pearlTo, Point windFrom, Point windTo,
                                    double minX, double minY, double minZ,
                                    double maxX, double maxY, double maxZ, double expansion) {
        if (!valid(pearlFrom) || !valid(pearlTo) || !valid(windFrom) || !valid(windTo)
                || !Double.isFinite(expansion) || expansion < 0
                || !Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)
                || minX > maxX || minY > maxY || minZ > maxZ) return Double.NaN;

        double x0 = pearlFrom.x - windFrom.x, y0 = pearlFrom.y - windFrom.y, z0 = pearlFrom.z - windFrom.z;
        double dx = (pearlTo.x - windTo.x) - x0;
        double dy = (pearlTo.y - windTo.y) - y0;
        double dz = (pearlTo.z - windTo.z) - z0;
        double[] interval = {0, 1};
        if (!axis(x0, dx, minX - expansion, maxX + expansion, interval)
                || !axis(y0, dy, minY - expansion, maxY + expansion, interval)
                || !axis(z0, dz, minZ - expansion, maxZ + expansion, interval)) return Double.NaN;
        return interval[0];
    }

    static boolean momentumResetEligible(double verticalVelocity, float pitch, double groundDistance) {
        return Double.isFinite(verticalVelocity) && verticalVelocity <= -0.75
                && Float.isFinite(pitch) && pitch >= 75 && pitch <= 90
                && (groundDistance == Double.POSITIVE_INFINITY
                || Double.isFinite(groundDistance) && groundDistance > 2.5);
    }

    /** Matches the 1.21.11 client explosion sound pitch before resource-entry pitch is applied. */
    static float vanillaWindBurstPitch(float firstRandom, float secondRandom) {
        return (1.0f + (firstRandom - secondRandom) * 0.2f) * 0.7f;
    }

    private static boolean axis(double start, double delta, double min, double max, double[] interval) {
        if (Math.abs(delta) < 1.0E-12) return start >= min && start <= max;
        double first = (min - start) / delta;
        double last = (max - start) / delta;
        if (first > last) {
            double swap = first;
            first = last;
            last = swap;
        }
        interval[0] = Math.max(interval[0], first);
        interval[1] = Math.min(interval[1], last);
        return interval[0] <= interval[1] && interval[1] >= 0 && interval[0] <= 1;
    }

    private static boolean valid(Point point) {
        return point != null && Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z);
    }
}
