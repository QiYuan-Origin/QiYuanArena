package cn.qiyuan.arena;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;

/** Movement and edits share one footprint. The legacy square flag identifies straight, axis-aligned walls. */
record ArenaBounds(boolean square, double centerX, double centerZ, double radiusX, double radiusZ, double minY, double maxY,
                   boolean buildEnabled, int buildMinY, int buildMaxY, boolean blockEdge) {
    private static final ArenaBounds UNRESTRICTED = new ArenaBounds(false, 0, 0, Double.MAX_VALUE,
            -Double.MAX_VALUE, Double.MAX_VALUE, true, Integer.MIN_VALUE, Integer.MAX_VALUE, false);

    ArenaBounds(boolean square, double centerX, double centerZ, double radius, double minY, double maxY,
                boolean buildEnabled, int buildMinY, int buildMaxY, boolean blockEdge) {
        this(square, centerX, centerZ, radius, radius, minY, maxY, buildEnabled, buildMinY, buildMaxY, blockEdge);
    }

    /** Legacy single-radius queries. For straight wall contacts use the corresponding axis instead. */
    double radius() {
        return Math.max(radiusX, radiusZ);
    }

    static ArenaBounds read(ConfigurationSection section, int worldMin, int worldMax) {
        if (section == null || !section.getBoolean("enabled", true)) return UNRESTRICTED;
        double minY = section.getDouble("min-y", worldMin);
        double maxY = section.getDouble("max-y", worldMax - 2);
        String shape = section.getString("shape", "circle");
        boolean rectangle = "rectangle".equalsIgnoreCase(shape);
        double radius = section.getDouble("radius", 20);
        return new ArenaBounds(rectangle || "square".equalsIgnoreCase(shape),
                section.getDouble("center-x"), section.getDouble("center-z"),
                rectangle ? section.getDouble("radius-x", radius) : radius,
                rectangle ? section.getDouble("radius-z", radius) : radius,
                minY, maxY, section.getBoolean("build-enabled", true),
                section.getInt("build-min-y", (int) Math.ceil(minY)),
                section.getInt("build-max-y", (int) Math.floor(maxY)),
                section.getBoolean("block-edge", false));
    }

    private boolean validRadii() {
        return radiusX > 0 && Double.isFinite(radiusX) && radiusZ > 0 && Double.isFinite(radiusZ);
    }

    boolean bounded() {
        return this != UNRESTRICTED && validRadii()
                && Double.isFinite(centerX) && Double.isFinite(centerZ);
    }

    /** Signed distance to the nearest straight wall or the nominal circular rim. */
    double wallDistance(double x, double z) {
        double dx = x - centerX, dz = z - centerZ;
        return square ? Math.min(radiusX - Math.abs(dx), radiusZ - Math.abs(dz)) : radiusX - Math.hypot(dx, dz);
    }

    boolean horizontal(double x, double z) {
        double dx = x - centerX, dz = z - centerZ;
        if (!Double.isFinite(dx) || !Double.isFinite(dz) || !validRadii()) return false;
        // A half-open interval on each axis keeps both corner blocks and excludes the outer walls.
        if (square) return dx >= -radiusX && dx < radiusX && dz >= -radiusZ && dz < radiusZ;
        double radius = radiusX;
        if (!blockEdge) return dx * dx + dz * dz <= radius * radius;
        // The bundled courts contain every column whose centre lies within 24.5.
        // Using the player's fractional distance to the centre cut off 92 playable cells.
        dx = Math.floor(x) + .5 - centerX;
        dz = Math.floor(z) + .5 - centerZ;
        return dx * dx + dz * dz <= (radius + .5) * (radius + .5);
    }

    boolean contains(double x, double y, double z) {
        return Double.isFinite(y) && y >= minY && y <= maxY && horizontal(x, z);
    }

    boolean contains(Location point) {
        return contains(point.getX(), point.getY(), point.getZ());
    }

    boolean allowsMovement(Location point, int worldMax) {
        // A side wall extending to the build limit is not a ceiling. A mace jump
        // over Y=319 must not rubber-band in midair or bypass the horizontal edge.
        double y = point.getY();
        return Double.isFinite(y) && y >= minY && (y <= maxY || maxY >= worldMax - 1)
                && horizontal(point.getX(), point.getZ());
    }

    boolean editable(int x, int y, int z) {
        return buildEnabled && y >= buildMinY && y <= buildMaxY && horizontal(x + 0.5, z + 0.5);
    }

    /** PvP rule override keeps the map's configured height and footprint without requiring build-enabled. */
    boolean pvpEditable(int x,int y,int z){
        return y>=buildMinY&&y<=buildMaxY&&horizontal(x+.5,z+.5);
    }

    boolean pvpEditable(Block block){
        return pvpEditable(block.getX(),block.getY(),block.getZ());
    }

    boolean editable(Block block) {
        return editable(block.getX(), block.getY(), block.getZ());
    }

    void filterExplosion(List<Block> affected, boolean building) {
        // Keep entity damage, knockback and chain reactions. Only remove protected terrain from the blast.
        if (!building || !buildEnabled) affected.clear();
        else affected.removeIf(block -> !editable(block));
    }
}
