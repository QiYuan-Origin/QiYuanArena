package cn.qiyuan.arena;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MaceKitMigrationTest {
    private static final String SLOT = "pages.kit-mace.slots.18";

    @Test void stockPageMigratesToTheActualFlightEquipment() throws Exception {
        var defaults = studio();
        var legacy = legacy();
        FilesConfig.migrateMaceStudio(legacy, defaults);

        assertEquals("firework_rocket", legacy.getString(SLOT + ".material"));
        assertEquals(32, legacy.getInt(SLOT + ".count"));
        assertEquals(1, legacy.getInt(SLOT + ".flight"));
        var page = legacy.getConfigurationSection("pages.kit-mace");
        assertEquals(18, Studio.order(page, 41)[18]);
        assertEquals(16, legacy.getInt("pages.kit-mace.slots.4.count"));
        assertEquals(16, legacy.getInt("pages.kit-mace.slots.9.count"));
    }

    @Test void existingOwnerPageRemainsUnchanged() throws Exception {
        var defaults = studio();
        var legacy = legacy();
        legacy.set("pages.kit-mace.slots.0.count", 2);
        String before = legacy.saveToString();
        FilesConfig.migrateMaceStudio(legacy, defaults);
        assertEquals(before, legacy.saveToString());
        assertFalse(legacy.contains(SLOT + ".flight"));
    }

    private static YamlConfiguration studio() throws Exception {
        var yaml = new YamlConfiguration();
        try (var stream = Objects.requireNonNull(MaceKitMigrationTest.class.getResourceAsStream("/menus/studio.yml"));
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            yaml.load(reader);
        }
        return yaml;
    }

    private static YamlConfiguration legacy() throws Exception {
        var yaml = studio();
        yaml.set("config_version", 2);
        yaml.set(SLOT + ".material", "ender_pearl");
        yaml.set(SLOT + ".count", 16);
        yaml.set(SLOT + ".flight", null);
        return yaml;
    }
}
