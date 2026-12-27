package cn.qiyuan.arena;

import org.bukkit.Location;
import org.bukkit.util.Vector;

/** First outward crossing along a swept segment. The side wall has no horizontal ceiling. */
record BarrierContact(double fraction, double nx, double nz) {
    static BarrierContact first(ArenaBounds area, Location from, Location to) {
        double x = from.getX(), z = from.getZ(), dx = to.getX() - x, dz = to.getZ() - z;
        if (!area.bounded() || !area.horizontal(x, z) || !Double.isFinite(dx) || !Double.isFinite(dz)
                || (dx == 0 && dz == 0)) return null;
        if (!area.square() && area.blockEdge()) return columns(area, x, z, dx, dz);
        if (area.horizontal(to.getX(), to.getZ())) return null;
        double rx = x - area.centerX(), rz = z - area.centerZ();
        if (area.square()) {
            double tx = dx == 0 ? Double.POSITIVE_INFINITY : (Math.copySign(area.radiusX(), dx) - rx) / dx;
            double tz = dz == 0 ? Double.POSITIVE_INFINITY : (Math.copySign(area.radiusZ(), dz) - rz) / dz;
            return face(tx, tz, dx, dz);
        }
        double radius = area.radius();
        double len2 = dx * dx + dz * dz, dot = dx * rx + dz * rz;
        double disc = dot * dot + len2 * (radius * radius - rx * rx - rz * rz);
        double t = Math.clamp((Math.sqrt(Math.max(0, disc)) - dot) / len2, 0, 1);
        return new BarrierContact(t, (rx + t * dx) / radius, (rz + t * dz) / radius);
    }

    // Walk actual column edges instead of sampling the endpoint. A fast glancing
    // pearl can leave and re-enter a stepped circular rim within a single tick.
    private static BarrierContact columns(ArenaBounds area, double x, double z, double dx, double dz) {
        double cellX = Math.floor(x), cellZ = Math.floor(z);
        double sx = Math.signum(dx), sz = Math.signum(dz);
        double tx = dx == 0 ? Double.POSITIVE_INFINITY : (cellX + (sx > 0 ? 1 : 0) - x) / dx;
        double tz = dz == 0 ? Double.POSITIVE_INFINITY : (cellZ + (sz > 0 ? 1 : 0) - z) / dz;
        double stepX = Math.abs(1 / dx), stepZ = Math.abs(1 / dz);
        // Also bound work if another plugin teleports a projectile across the world.
        for (int i = 0; i < 512 && Math.min(tx, tz) <= 1; i++) {
            boolean crossX = tx <= tz, crossZ = tz <= tx;
            if (tx == 1 && sx < 0) crossX = false;
            if (tz == 1 && sz < 0) crossZ = false;
            if (crossX) cellX += sx;
            if (crossZ) cellZ += sz;
            if (!area.horizontal(cellX + .5, cellZ + .5)) {
                if (crossX && crossZ) {
                    boolean xFace = !area.horizontal(cellX + .5, cellZ + .5 - sz);
                    boolean zFace = !area.horizontal(cellX + .5 - sx, cellZ + .5);
                    if (xFace != zFace) return new BarrierContact(tx, xFace ? sx : 0, zFace ? sz : 0);
                }
                return new BarrierContact(Math.min(tx, tz), crossX ? sx : 0, crossZ ? sz : 0);
            }
            if (Math.min(tx, tz) == 1) break;
            if (crossX) tx += stepX;
            if (crossZ) tz += stepZ;
        }
        return null;
    }

    private static BarrierContact face(double tx, double tz, double dx, double dz) {
        return new BarrierContact(Math.min(tx, tz), tx <= tz ? Math.signum(dx) : 0, tz <= tx ? Math.signum(dz) : 0);
    }

    Vector reflect(Vector velocity) {
        Vector result = velocity.clone();
        // A square corner strikes two perpendicular faces at once.
        if (Math.abs(nx) == 1 && Math.abs(nz) == 1) return result.setX(-velocity.getX()).setZ(-velocity.getZ());
        double projection = 2 * (velocity.getX() * nx + velocity.getZ() * nz);
        return result.setX(velocity.getX() - projection * nx).setZ(velocity.getZ() - projection * nz);
    }

    Location impact(Location from, Location to) {
        return from.clone().add((to.getX() - from.getX()) * fraction, (to.getY() - from.getY()) * fraction,
                (to.getZ() - from.getZ()) * fraction);
    }
}
