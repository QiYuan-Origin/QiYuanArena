package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class KitItemsTest {
    private static Map<Integer, KitItems.Spec> layout(String name) throws Exception {
        YamlConfiguration kits = ConfigTest.resource("kits.yml");
        var result = new HashMap<Integer, KitItems.Spec>();
        var items = kits.getList("kits." + name + ".items");
        assertNotNull(items);
        for (int i = 0; i < items.size(); i++) {
            var spec = KitItems.parse((Map<?, ?>) items.get(i), i);
            assertNull(result.put(spec.slot(), spec), "重复槽位 " + spec.slot());
        }
        for (int slot = 36; slot <= 40; slot++) assertTrue(result.containsKey(slot));
        return result;
    }

    @Test void crystalKitHasDiggingBlockPlacementAndSurvivalTools() throws Exception {
        var kit = layout("crystal");
        assertEquals(Material.END_CRYSTAL, kit.get(1).material());
        assertEquals(Material.OBSIDIAN, kit.get(2).material());
        assertEquals(Material.NETHERITE_PICKAXE, kit.get(3).material());
        assertEquals(Material.NETHERITE_SHOVEL, kit.get(9).material());
        for (int slot : List.of(3, 9)) assertEquals(5, kit.get(slot).enchantments().get(NamespacedKey.minecraft("efficiency")));
        assertEquals(Material.TOTEM_OF_UNDYING, kit.get(40).material());
        assertTrue(kit.values().stream().filter(s -> s.material() == Material.TOTEM_OF_UNDYING).count() >= 2);
        assertEquals(4, kit.get(37).enchantments().get(NamespacedKey.minecraft("blast_protection")));
    }

    @Test void maceKitPlacesTheTwoExclusiveEnchantmentsOnSeparateMaces() throws Exception {
        var kit = layout("mace");
        assertEquals(Material.MACE, kit.get(0).material());
        assertEquals(Material.MACE, kit.get(5).material());
        var density = NamespacedKey.minecraft("density");
        var breach = NamespacedKey.minecraft("breach");
        assertEquals(5, kit.get(0).enchantments().get(density));
        assertFalse(kit.get(0).enchantments().containsKey(breach));
        assertEquals(4, kit.get(5).enchantments().get(breach));
        assertFalse(kit.get(5).enchantments().containsKey(density));
        assertEquals(Material.WIND_CHARGE, kit.get(1).material());
        assertEquals(Material.ELYTRA, kit.get(2).material());
        assertEquals(Material.FIREWORK_ROCKET, kit.get(3).material());
        assertEquals(1, kit.get(3).flight());
        assertEquals(Material.DIAMOND_SWORD, layout("team").get(0).material());
    }

    @Test void editorEmptySlotsArePreservedAndCorruptEntriesAreRejected() {
        assertEquals(41, KitItems.read(Collections.nCopies(41, null)).length);
        assertThrows(IllegalArgumentException.class, () -> KitItems.read(List.of("stone")));
        for (var raw : List.of(Map.of("material", "MACE", "slot", 41),
                Map.of("material", "MACE", "slot", -1), Map.of("material", "MACE", "flight", 1),
                Map.of("material", "AIR"), Map.of("material", "INVALID_MATERIAL"),
                Map.of("material", "MACE", "amount", 1.5), Map.of("material", "MACE", "enchantments", Map.of("density", 0))))
            assertThrows(IllegalArgumentException.class, () -> KitItems.parse(raw, 0));
    }

    @Test void leatherColorAcceptsHexAndExplicitClearOnlyForVanillaDyeableArmor() {
        var colored = KitItems.parse(Map.of("material", "LEATHER_HELMET", "leather-color", "#20B0A0"), 0);
        assertEquals("#20B0A0", colored.leatherColor());

        var horse = KitItems.parse(Map.of("material", "LEATHER_HORSE_ARMOR", "leather-color", "#aa00CC"), 0);
        assertEquals(Material.LEATHER_HORSE_ARMOR, horse.material());
        var wolf = KitItems.parse(Map.of("material", "WOLF_ARMOR", "leather-color", ""), 0);
        assertEquals("", wolf.leatherColor());

        var unchanged = KitItems.parse(Map.of("material", "LEATHER_BOOTS"), 0);
        assertNull(unchanged.leatherColor());
        for (var invalid : List.of(Map.of("material", "LEATHER_LEGGINGS", "leather-color", "red"),
                Map.of("material", "IRON_HELMET", "leather-color", "#20B0A0")))
            assertThrows(IllegalArgumentException.class, () -> KitItems.parse(invalid, 0));
    }

    @Test void everyPublishedMapHasMatchingEditorPointsAndAPresetOrMatchPool() throws Exception {
        var config = ConfigTest.resource("config.yml");
        var maps = ConfigTest.resource("maps.yml");
        var presets = ConfigTest.resource("presets.yml");
        assertEquals("r06", config.getString("duels.default-map"));
        assertEquals(ArenaMapRotationTest.DUEL_IDS, config.getStringList("duels.map-pool"));
        assertEquals(ArenaMapRotationTest.ISLANDS, config.getStringList("duels.bedwars-maps"));
        var circles = new HashMap<String,Integer>();
        for (String id : ArenaMapRotationTest.ROUND_IDS) circles.put(id, 24);
        var expected = new java.util.HashSet<>(circles.keySet());
        expected.addAll(Set.of("m01","m02","m03","m04","c01","c02","c03","c04"));
        assertEquals(34,expected.size());
        expected.addAll(ArenaMapRotationTest.COURTS);
        expected.addAll(ArenaMapRotationTest.ISLANDS);
        assertEquals(139,expected.size());
        var boundsIds = new java.util.HashSet<>(expected);
        boundsIds.add("colosseum");
        assertEquals(boundsIds, config.getConfigurationSection("duels.boundaries").getKeys(false));
        assertEquals(expected,java.util.Objects.requireNonNull(maps.getConfigurationSection("maps")).getKeys(false));
        assertEquals(34,java.util.Objects.requireNonNull(presets.getConfigurationSection("presets")).getKeys(false).size());
        for (String id : expected) {
            boolean circle = circles.containsKey(id), crystal = id.startsWith("c");
            String kit = circle ? "team" : crystal ? "crystal" : "mace";
            String path = "maps." + id + ".";
            String rules = "presets." + kit + "_" + id + ".";
            String bounds = "duels.boundaries." + id + ".";
            assertTrue(maps.getBoolean(path + "published"));
            assertFalse(maps.getString(path + "display-name", "").isBlank(), id);
            assertEquals("arena_edit_" + id, maps.getString(path + "world"));
            for (String point : List.of("spawns.0", "spawns.1", "spectator")) {
                assertTrue(Maps.point(maps.get(path + point)));
                assertEquals(maps.get(path + point), maps.get(path + "published-" + point));
            }
            boolean island=ArenaMapRotationTest.ISLANDS.contains(id);
            if(island || ArenaMapRotationTest.COURTS.contains(id)){
                boolean rect=island||id.startsWith("rt");
                assertEquals(rect?"rectangle":"square",config.getString(bounds+"shape"),id);
                assertEquals(island?56.0:48.0,config.getDouble(bounds+(rect?"radius-x":"radius")),id);
                assertEquals(island?32.0:rect?36.0:48.0,config.getDouble(bounds+(rect?"radius-z":"radius")),id);
                assertTrue(config.getBoolean(bounds+"enabled"),id);
                assertEquals(island,config.getBoolean(bounds+"build-enabled"),id);
                assertEquals(island?62:64,config.getInt(bounds+"build-min-y"),id);
                assertEquals(island?95:319,config.getInt(bounds+"build-max-y"),id);
                assertEquals(island?-64.0:64.0,config.getDouble(bounds+"min-y"),id);
                assertEquals(319,config.getInt(bounds+"max-y"),id);
                assertEquals(List.of(island?-30.5:-41.5,64.0,island?3.5:0.5,-90.0,0.0),maps.getDoubleList(path+"published-spawns.0"),id);
                assertEquals(List.of(island?30.5:41.5,64.0,island?3.5:0.5,90.0,0.0),maps.getDoubleList(path+"published-spawns.1"),id);
                assertEquals(island,BedWars.island(id),id);
                assertEquals(!island,Games.newCourt(id),id);
                continue;
            }
            assertTrue(presets.getString(rules + "display-name", "").endsWith(maps.getString(path + "display-name", "")), id);
            assertEquals("CUSTOM", presets.getString(rules + "duel"));
            assertEquals("ELIMINATION", presets.getString(rules + "mode"));
            assertEquals(2, presets.getInt(rules + "teams"));
            assertEquals(circle ? 2 : 1, presets.getInt(rules + "team-size"));
            assertEquals(id, presets.getString(rules + "map"));
            assertEquals(kit, presets.getString(rules + "kit"));
            assertEquals(crystal, presets.getBoolean(rules + "build"));
            assertEquals(circle ? "circle" : "square", config.getString(bounds + "shape"));
            assertEquals(circles.getOrDefault(id, 64).doubleValue(), config.getDouble(bounds + "radius"));
            assertEquals(crystal, config.getBoolean(bounds + "build-enabled"));
            assertEquals(circle ? 64.0 : crystal ? -10.0 : 80.0, config.getDouble(bounds + "min-y"));
            if (!circle) {
                assertEquals(319, config.getInt(bounds + "max-y"));
                assertEquals(crystal ? -10 : 48, config.getInt(bounds + "build-min-y"));
                assertEquals(159, config.getInt(bounds + "build-max-y"));
            }
        }
    }
}
