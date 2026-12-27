package cn.qiyuan.arena;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArenaBoundsTest {
    private static ArenaBounds bounds(YamlConfiguration yaml, String id) {
        return ArenaBounds.read(Objects.requireNonNull(yaml.getConfigurationSection("duels.boundaries." + id)), -64, 320);
    }

    @Test void everyCrystalMapHasAnUnbrokenEditableFootprintFromPitFloorToSurface() throws Exception {
        var config = ConfigTest.resource("config.yml");
        for (String id : List.of("c01", "c02", "c03", "c04")) {
            var arena = bounds(config, id);
            assertTrue(arena.square());
            int editable = 0;
            for (int x = -64; x < 64; x++) for (int z = -64; z < 64; z++) {
                assertFalse(arena.editable(x, -12, z));
                assertFalse(arena.editable(x, -11, z));
                for (int y = -10; y <= 79; y++) {
                    if (arena.editable(x, y, z) && arena.contains(x + .5, y, z + .5)) editable++;
                }
                assertTrue(arena.editable(x, 159, z));
                assertFalse(arena.editable(x, 160, z));
            }
            assertEquals(128 * 128 * 90, editable, id);
            for (int edge : List.of(-65, 64)) for (int y : List.of(-10, -1, 0, 79, 80, 159)) {
                assertFalse(arena.editable(edge, y, 0));
                assertFalse(arena.editable(0, y, edge));
            }
        }
    }

    @Test void squareCornersAndFractionalMovementUseAnExclusiveUpperEdge() throws Exception {
        var arena = bounds(ConfigTest.resource("config.yml"), "c01");
        for (double x : List.of(-64.0, Math.nextDown(64.0))) for (double z : List.of(-64.0, Math.nextDown(64.0))) {
            assertTrue(arena.contains(new Location(null, x, -10, z)));
            assertTrue(arena.contains(x, 319, z));
        }
        for (double outside : List.of(Math.nextDown(-64.0), 64.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertFalse(arena.contains(outside, 80, 0));
            assertFalse(arena.contains(0, 80, outside));
        }
        for (double outside : List.of(Math.nextDown(-10.0), Math.nextUp(319.0), Double.NaN)) {
            assertFalse(arena.contains(0, outside, 0));
        }
    }

    private static YamlConfiguration rectangle(int radiusX, int radiusZ) {
        var config = new YamlConfiguration();
        config.set("shape", "rectangle");
        config.set("radius-x", radiusX);
        config.set("radius-z", radiusZ);
        config.set("min-y", -64);
        config.set("max-y", 319);
        config.set("build-min-y", 62);
        config.set("build-max-y", 95);
        return config;
    }

    @Test void rectangularMovementAndBlockCentersUseIndependentHalfOpenAxes() {
        for (int[] axes : List.of(new int[]{56, 32}, new int[]{48, 36})) {
            int rx = axes[0], rz = axes[1];
            var arena = ArenaBounds.read(rectangle(rx, rz), -64, 320);
            assertTrue(arena.square());
            assertTrue(arena.bounded());
            assertEquals(rx, arena.radiusX());
            assertEquals(rz, arena.radiusZ());
            for (int x = -rx - 1; x <= rx; x++) for (int z = -rz - 1; z <= rz; z++) {
                boolean in = x >= -rx && x < rx && z >= -rz && z < rz;
                assertEquals(in, arena.contains(x, 64, z));
                assertEquals(in, arena.allowsMovement(new Location(null, x + .9999, 350, z + .9999), 320));
                assertEquals(in, arena.editable(x, 62, z));
                assertEquals(in, arena.pvpEditable(x, 95, z));
            }
            assertFalse(arena.horizontal(Math.nextDown(-1.0 * rx), 0));
            assertFalse(arena.horizontal(0, Math.nextDown(-1.0 * rz)));
            assertTrue(arena.allowsMovement(new Location(null, 0, 31.99, 0), 320));
            assertFalse(arena.editable(0, 61, 0));
            assertFalse(arena.pvpEditable(0, 96, 0));
        }
    }

    @Test void bedWarsExplosionRespectsBothAxesAndBuildLayers() {
        var config = rectangle(56, 32);
        var arena = ArenaBounds.read(config, -64, 320);
        Block low = block(-56, 62, -32), high = block(55, 95, 31);
        var blast = new ArrayList<>(List.of(low, high, block(-57, 64, 0), block(56, 64, 0),
                block(0, 64, -33), block(0, 64, 32), block(0, 61, 0), block(0, 96, 0)));
        arena.filterExplosion(blast, true);
        assertEquals(2, blast.size());
        assertSame(low, blast.getFirst());
        assertSame(high, blast.getLast());
        config.set("build-enabled", false);
        var protectedArea = ArenaBounds.read(config, -64, 320);
        protectedArea.filterExplosion(blast, true);
        assertTrue(blast.isEmpty());
        assertFalse(protectedArea.editable(low));
        assertTrue(protectedArea.pvpEditable(low));
        assertFalse(protectedArea.pvpEditable(0, 64, 32));
    }

    @Test void offsetRectanglesFallBackPerAxisAndRejectInvalidDimensions() {
        var config = rectangle(3, 5);
        config.set("shape", "RECTANGLE");
        config.set("center-x", 100);
        config.set("center-z", -20);
        config.set("radius", 5);
        config.set("radius-z", null);
        var area = ArenaBounds.read(config, -64, 320);
        assertEquals(5, area.radius());
        assertTrue(area.horizontal(97, -25));
        assertFalse(area.horizontal(103, -20));
        assertFalse(area.horizontal(100, -15));
        for (String axis : List.of("radius-x", "radius-z")) {
            for (double bad : List.of(0., -1., Double.NaN, Double.POSITIVE_INFINITY)) {
                config.set(axis, bad);
                var invalid = ArenaBounds.read(config, -64, 320);
                assertFalse(invalid.bounded());
                assertFalse(invalid.horizontal(100, -20));
            }
            config.set(axis, 3);
        }
        for (String shape : List.of("square", "circle")) {
            config.set("shape", shape);
            assertEquals(new ArenaBounds(shape.equals("square"), 100, -20, 5, -64, 319, true, 62, 95, false),
                    ArenaBounds.read(config, -64, 320));
        }
    }

    @Test void sweptProjectilesAndWindSlideFollowTheNearestRectangularFace() {
        var area = ArenaBounds.read(rectangle(56, 32), -64, 320);
        for (int sign : List.of(-1, 1)) {
            assertEquals(1.5, area.wallDistance(40, sign * 30.5));
            assertTrue(PvpWindWall.nearRim(area, 0, sign * 30));
            assertFalse(PvpWindWall.nearRim(area, 0, sign * 29.9));
            Location from = new Location(null, 53, 68, sign * 31);
            Location to = new Location(null, 55, 70, sign * 33);
            var contact = BarrierContact.first(area, from, to);
            assertNotNull(contact);
            assertEquals(.5, contact.fraction());
            assertEquals(new Vector(2, 2, -2 * sign), contact.reflect(new Vector(2, 2, 2 * sign)));
            assertEquals(new Location(null, 54, 69, sign * 31.75), PvpWindWall.burst(contact, from, to));
            var slide = PvpWindWall.slide(area, from, to, 320);
            assertNotNull(slide);
            assertTrue(area.contains(slide));
            assertEquals(55, slide.getX(), 1e-8);
            assertEquals(70, slide.getY(), 1e-8);
            var corner = BarrierContact.first(area, from, new Location(null, 59, 70, sign * 33));
            assertNotNull(corner);
            assertEquals(new Vector(-6, 2, -2 * sign), corner.reflect(new Vector(6, 2, 2 * sign)));
        }
    }

    @Test void uhcKeepsTheFullCourtWithoutExpandingTheShortAxisOrOpeningBedWars() {
        var defaults = new YamlConfiguration();
        var room = new Room("uhc-test", java.util.UUID.randomUUID(), false, defaults);
        room.matchMode = 1;
        room.matchKey = "uhc";
        room.build = true;
        room.matchSpawns.put(0, List.of(-30.5, 64., 0., -90., 0.));
        room.matchSpawns.put(1, List.of(30.5, 64., 0., 90., 0.));
        for (String id : List.of("rt01", "sq01", "sc01")) {
            room.map = id;
            var section = defaults.createSection("duels.boundaries." + id);
            boolean rt = id.equals("rt01");
            section.set("shape", rt ? "rectangle" : "square");
            section.set("min-y", 64);
            section.set("max-y", 319);
            section.set("build-enabled", false);
            int rz = rt ? 36 : 48;
            if (rt) {
                section.set("radius-x", 48);
                assertFalse(Duels.uhcGeometry(section));
                section.set("radius-z", rz);
            } else section.set("radius", 48);
            assertTrue(Duels.uhcGeometry(section));
            assertTrue(Duels.uhcGeometry(section, true));
            var playable = Duels.matchBounds(room, section, -64, 320);
            assertTrue(playable.editable(-48, 64, -rz));
            assertTrue(playable.editable(47, 319, rz - 1));
            assertFalse(playable.editable(0, 63, 0));
            assertFalse(playable.editable(0, 64, rz));
            assertFalse(playable.editable(48, 64, 0));
            assertFalse(ArenaBounds.read(section, -64, 320).buildEnabled());
        }
        room.map = "bd01";
        var bd = defaults.createSection("duels.boundaries.bd01", rectangle(56, 32).getValues(false));
        assertFalse(Duels.uhcGeometry(bd));
        assertFalse(Duels.uhcGeometry(bd, true));
        assertThrows(IllegalArgumentException.class, () -> Duels.matchBounds(room, bd, -64, 320));
        assertThrows(IllegalArgumentException.class, () -> Duels.matchBounds(room, rectangle(56, 32), -64, 320));
    }

    @Test void negativeCoordinatesKeepTheBedrockSupportProtectedAndTheCrystalAboveItEditable() throws Exception {
        var config = ConfigTest.resource("config.yml");
        var lore = ConfigTest.resource("menus/main.yml").getStringList("buttons.duel-crystal.lore");
        assertTrue(lore.stream().anyMatch(line -> line.contains("90 层")));
        for (String id : List.of("c01", "c02", "c03", "c04")) {
            var arena = bounds(config, id);
            Location support = new Location(null, -63.5, -10.5, -63.5);
            assertEquals(-11, support.getBlockY());
            assertFalse(arena.editable(support.getBlockX(), support.getBlockY(), support.getBlockZ()));
            Location crystal = support.clone().add(0, .5, 0);
            assertEquals(-10, crystal.getBlockY());
            assertTrue(arena.editable(crystal.getBlockX(), crystal.getBlockY(), crystal.getBlockZ()));
            assertTrue(arena.contains(crystal));
            assertEquals(-1, new Location(null, .5, -.01, .5).getBlockY());
            assertTrue(arena.contains(.5, -.01, .5));
            assertTrue(arena.contains(.5, .01, .5));
        }
    }

    @Test void crystalsAndAnchorBlastsCanOpenThePitWithoutDestroyingTheShell() throws Exception {
        var config = ConfigTest.resource("config.yml");
        var arena = bounds(config, "c02");
        Block floor = block(0, -11, 0), pit = block(0, -10, 0), rim = block(-64, 79, 63), high = block(63, 159, 63);
        var blast = new ArrayList<>(List.of(block(0, -12, 0), floor, pit, rim, high, block(64, 79, 63), block(-65, 78, 0), block(1, 160, 1)));
        arena.filterExplosion(blast, true);
        assertEquals(3, blast.size());
        assertSame(pit, blast.get(0));
        assertSame(rim, blast.get(1));
        assertSame(high, blast.get(2));
        arena.filterExplosion(blast, false);
        assertTrue(blast.isEmpty());
        blast.add(rim);
        bounds(config, "m01").filterExplosion(blast, true);
        assertTrue(blast.isEmpty());
    }

    @Test void maceAllowsLargeVerticalMovesButNoTerrainChangesEvenWithARoomOverride() throws Exception {
        var config = ConfigTest.resource("config.yml");
        for (String id : List.of("m01", "m02", "m03", "m04")) {
            var arena = bounds(config, id);
            assertTrue(arena.square());
            assertFalse(arena.contains(0, Math.nextDown(80.0), 0));
            assertTrue(arena.contains(-63.5, 80, 63.5));
            assertTrue(arena.contains(63.5, 319, -63.5));
            assertFalse(arena.contains(0, 320, 0));
            assertFalse(arena.contains(64, 160, 0));
            assertFalse(arena.buildEnabled());
            for (int y : List.of(48, 79, 80, 159)) assertFalse(arena.editable(0, y, 0));
        }
    }

    @Test void allRoundMapsIncludeExactlyTheir1885CompleteFloorColumns() throws Exception {
        var config = ConfigTest.resource("config.yml");
        for (String id : ArenaMapRotationTest.ROUND_IDS) {
            var arena = bounds(config, id);
            assertFalse(arena.square());
            assertTrue(arena.blockEdge());
            int count = 0;
            for (int x = -26; x <= 26; x++) for (int z = -26; z <= 26; z++) {
                boolean floor = x*x + z*z <= 24.5*24.5;
                assertEquals(floor, arena.contains(x, 64, z), id);
                assertEquals(floor, arena.contains(x + .9999, 319, z + .9999), id);
                if (arena.contains(x + .5, 80, z + .5)) count++;
            }
            assertEquals(1885, count);
        }
        var legacy = bounds(config, "colosseum");
        assertFalse(legacy.blockEdge());
        assertTrue(legacy.contains(legacy.centerX() + legacy.radius(), 80, legacy.centerZ()));
        assertFalse(legacy.contains(legacy.centerX() + legacy.radius(), 80, legacy.centerZ() + 1));
    }

    @Test void pearlBounceSettingIsIsolatedPerRoomAndHonoursOwnerConfiguration() throws Exception {
        var defaults = ConfigTest.resource("config.yml");
        var owner = new YamlConfiguration();
        owner.set("config_version", 6);
        owner.set("duels.barrier.pearl-bounce", false);
        FilesConfig.merge(owner, defaults);
        assertTrue(owner.getBoolean("duels.boundaries.r06.block-edge"));
        var p = java.util.UUID.randomUUID();
        var a = new Room("a", p, false, defaults);
        var b = new Room("b", p, false, defaults);
        assertTrue(a.pearlBounce);
        a.pearlBounce = false;
        assertTrue(b.pearlBounce);
        assertFalse(new Room("owner", p, false, owner).pearlBounce);
    }

    @Test void sideWallsCoverAllMapsAtFloorAndWorldTopAndReflectWithoutChangingHeight() throws Exception {
        var config = ConfigTest.resource("config.yml");
        var ids = Objects.requireNonNull(ConfigTest.resource("maps.yml").getConfigurationSection("maps")).getKeys(false);
        assertEquals(34, ids.stream().filter(id -> id.matches("[rcm][0-9]{2}")).count());
        for (String id : ids) {
            var area = bounds(config, id);
            if (BedWars.island(id) || Games.newCourt(id)) {
                assertTrue(area.square(), id);
                assertEquals(BedWars.island(id) ? 56 : 48, area.radiusX(), id);
                assertEquals(BedWars.island(id) ? 32 : id.startsWith("rt") ? 36 : 48, area.radiusZ(), id);
                assertEquals(!BedWars.island(id), Duels.uhcGeometry(config.getConfigurationSection("duels.boundaries." + id)), id);
                for (int sign : List.of(-1, 1)) {
                    double edge = area.centerZ() + sign * area.radiusZ();
                    var from = new Location(null, .5, 64, edge - sign * .8);
                    var to = new Location(null, .5, 64, edge + sign * 2.2);
                    var hit = BarrierContact.first(area, from, to);
                    assertNotNull(hit, id);
                    assertEquals(edge, hit.impact(from, to).getZ(), 1e-8, id);
                }
            }
            for (double y : List.of(area.minY(), 88., 319.99)) for (int sign : List.of(-1, 1)) {
                double edge = area.square() ? area.centerX() + sign * area.radiusX() : sign == 1 ? 25 : -24;
                var from = new Location(null, edge - sign * .87, y, .5);
                var to = new Location(null, edge + sign * 2.13, y, .5);
                BarrierContact hit = BarrierContact.first(area, from, to);
                assertNotNull(hit, id);
                assertEquals(edge, hit.impact(from, to).getX(), 1e-8, id);
                var velocity = new Vector(3 * sign, .72, -.16);
                assertEquals(new Vector(-3 * sign, .72, -.16), hit.reflect(velocity));
                var inbound = new Location(null, edge - sign * 2.6, y, .5);
                assertNull(BarrierContact.first(area, from, inbound), id);
            }
        }
    }

    @Test void cornerGrazesAndExistingRimBlocksUseTheFirstExitEvenWhenTheEndpointIsInside() throws Exception {
        var config = ConfigTest.resource("config.yml");
        ArenaBounds c = bounds(config, "c01");
        var corner = BarrierContact.first(c, new Location(null, 63, -9, -62), new Location(null, 65, -8, -66));
        assertNotNull(corner);
        assertEquals(.5, corner.fraction(), 1e-9);
        assertEquals(new Vector(-2, 1, 4), corner.reflect(new Vector(2, 1, -4)));
        ArenaBounds r = bounds(config, "r06");
        // Both (24,4) and (23,5) are playable, but (24,5) is part of the barrier.
        var start = new Location(null, 24.85, 65, 4.95);
        var end = new Location(null, 23.85, 65, 5.95);
        assertTrue(r.contains(start));
        assertTrue(r.contains(end));
        var graze = BarrierContact.first(r, start, end);
        assertNotNull(graze);
        assertEquals(.05, graze.fraction(), 1e-9);
        assertEquals(new Vector(-1, 0, -1), graze.reflect(new Vector(-1, 0, 1)));
        assertNull(BarrierContact.first(ArenaBounds.read(null, -64, 320), start, end));
    }

    @Test void theWorldHeightWallDoesNotRubberBandMaceJumpsOrOpenAnEscapeAboveIt() throws Exception {
        var config = ConfigTest.resource("config.yml");
        for (String id : List.of("m01", "r06", "c03")) {
            ArenaBounds area = bounds(config, id);
            assertTrue(area.allowsMovement(new Location(null, 0, 319.9, 0), 320));
            assertTrue(area.allowsMovement(new Location(null, 0, 350, 0), 320));
            assertFalse(area.allowsMovement(new Location(null, 65, 350, 0), 320));
            assertFalse(area.allowsMovement(new Location(null, 0, area.minY() - 1, 0), 320));
        }
        assertFalse(bounds(config, "colosseum").allowsMovement(new Location(null, 0, 165, 0), 320));
    }

    @Test void everyExposedBlockFaceReflectsOnlyTheOutwardVelocity() throws Exception {
        var config = ConfigTest.resource("config.yml");
        for (String id : List.of("r06", "m04", "c04")) {
            var area = bounds(config, id);
            int checked = 0;
            for (int x = -64; x <= 63; x++) for (int z = -64; z <= 63; z++) {
                if (!area.horizontal(x + .5, z + .5)) continue;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) + Math.abs(dz) != 1 || area.horizontal(x + .5 + dx, z + .5 + dz)) continue;
                    Location start = new Location(null, x + .5, area.minY() + 1, z + .5);
                    Location end = start.clone().add(dx, .2, dz);
                    var exit = BarrierContact.first(area, start, end);
                    assertNotNull(exit);
                    assertEquals(.5, exit.fraction(), 1e-9);
                    assertEquals(new Vector(-dx, .2, -dz), exit.reflect(new Vector(dx, .2, dz)));
                    Location rebound = exit.impact(start, end).subtract(exit.nx() * .04, 0, exit.nz() * .04);
                    assertTrue(area.contains(rebound));
                    checked++;
                }
            }
            assertEquals(area.square() ? 512 : 196, checked);
        }
    }

    @Test void publishedCombatAndSpectatorTeleportsLandInsideEachMapsMovementBounds() throws Exception {
        var config = ConfigTest.resource("config.yml");
        var maps = ConfigTest.resource("maps.yml");
        for (String id : Objects.requireNonNull(maps.getConfigurationSection("maps")).getKeys(false)) {
            var arena = bounds(config, id);
            for (String point : List.of("published-spawns.0", "published-spawns.1", "published-spectator")) {
                var xyz = maps.getDoubleList("maps." + id + "." + point);
                assertTrue(arena.contains(xyz.get(0), xyz.get(1), xyz.get(2)), id + " " + point);
            }
        }
    }

    @Test void configuredOffsetsAndDisabledProtectionAreNotHardCodedToTheBundledWorlds() {
        var yaml = new YamlConfiguration();
        var section = yaml.createSection("custom");
        section.set("center-x", 100);
        section.set("center-z", -20);
        section.set("shape", "SQUARE");
        section.set("radius", 3);
        section.set("build-min-y", -14);
        section.set("build-max-y", 27);
        var shifted = ArenaBounds.read(section, -64, 320);
        assertTrue(shifted.editable(97, -14, -23));
        assertTrue(shifted.editable(102, 27, -18));
        assertFalse(shifted.editable(103, 0, -20));
        assertFalse(shifted.editable(100, 28, -20));
        assertTrue(shifted.contains(100, 28, -20));
        section.set("enabled", false);
        for (var unrestricted : List.of(ArenaBounds.read(section, -64, 320), ArenaBounds.read(null, -64, 320))) {
            assertTrue(unrestricted.contains(999, 12, 999));
            assertTrue(unrestricted.editable(-999, 12, -999));
        }
    }

    private static Block block(int x, int y, int z) {
        return (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[]{Block.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getX" -> x;
                    case "getY" -> y;
                    case "getZ" -> z;
                    default -> throw new AssertionError(method.getName());
                });
    }
}
