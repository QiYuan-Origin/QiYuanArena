package cn.qiyuan.arena;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.lang.reflect.Proxy;
import org.bukkit.Color;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StudioSyncTest {
    @Test void pvpSnapshotUsesStudioNumericFieldsAndKitSpecificValues() {
        var rules = new PvpRules(false,
                new PvpRules.Kb(PvpRules.KbMode.CUSTOM, false, 135, 85, 110, 75),
                false, 75, true, true, 125, false, 50, 0.2, 0.05, true,
                new PvpRules.Gameplay(14, 9, false, true, false, 37, false, PvpRules.WindWall.DISABLED));

        Map<String, Object> values = StudioSync.pvpValues(rules);

        assertEquals(0, values.get("crystals"));
        assertEquals(0, values.get("positions"));
        assertEquals(1, values.get("arrows"));
        assertEquals(0, values.get("items"));
        assertEquals(1, values.get("momentum"));
        assertEquals(0, values.get("crafting"));
        assertEquals(1, values.get("placing"));
        assertEquals(0, values.get("mining"));
        assertEquals(14, values.get("startFood"));
        assertEquals(9, values.get("startSaturation"));
        assertEquals(37, values.get("playerDropChance"));
        assertEquals(4, values.get("kb"));
        assertEquals(75, values.get("rewind"));
        assertEquals(50, values.get("totem"));
        assertEquals(2, values.get("shields"));
        assertEquals(125, values.get("shieldLimit"));
        assertEquals(20, values.get("pearl"));
        assertEquals(5, values.get("wind"));
        assertEquals(135, values.get("horizontal"));
        assertEquals(85, values.get("vertical"));
        assertEquals(110, values.get("sprint"));
        assertEquals(75, values.get("air"));
        assertEquals(0, values.get("sync"));
    }

    @Test void nativeMenuItemKeepsItemModelDistinctFromCustomModelData() {
        var config = new YamlConfiguration();
        config.set("material", "MACE");
        config.set("item-model", "arena:heavy_mace");
        config.set("custom-model-data", Map.of("floats", List.of(3.0f)));
        config.set("name", "&d重锤");

        Map<String, Object> item = StudioSync.nativeItem(config);

        assertEquals("minecraft:mace", item.get("model"));
        assertEquals("arena:heavy_mace", item.get("itemModel"));
        assertEquals(Map.of("floats", List.of(3.0f)), item.get("customModelData"));
        assertEquals("&d重锤", item.get("name"));
    }

    @Test void kitFilterHidesRetiredKitsAndKeepsUnplayableConfiguredKits() {
        var config = new YamlConfiguration();
        config.set("items", List.of(Map.of("material", "STONE")));
        config.set("arena-playable", false);

        assertTrue(StudioSync.includeKit("custom-kit", false, config));
        assertFalse(StudioSync.includeKit("flash-mace", false, config));
        assertFalse(StudioSync.includeKit("custom-kit", false, null));
    }

    @Test void upgradedMenusProjectRulesAndPreserveTheOwnersMapNames() throws Exception {
        var menu=ConfigTest.resource("menus/main.yml");
        var old=ConfigTest.resource("menus/main.yml");
        old.set("config_version",38);
        old.set("pvp.rule-layout",null);
        old.set("pvp.maps.types.FLOOR",null);
        old.set("pvp.maps.floor-slots",null);
        old.set("pvp.maps.types.MACE","my map pool");
        old.set("arena.buttons.custom-kit.name","自定义 Kit");
        FilesConfig.merge(old,menu);
        FilesConfig.merge(old,menu);
        assertEquals("my map pool",old.getString("pvp.maps.types.MACE"));
        assertEquals(menu.getString("pvp.maps.types.FLOOR"),old.getString("pvp.maps.types.FLOOR"));
        assertEquals("水晶 · 自定义 Kit",old.getString("arena.buttons.custom-kit.name"));
        assertEquals(List.of(21,23),old.getIntegerList("pvp.maps.floor-slots"));
        var pages=StudioSync.nativePages(old,null);
        var rules=(Map<?,?>)pages.get("arena-match-rules");
        assertEquals(36,rules.get("size"));
        var slots=(Map<?,?>)rules.get("slots");
        assertEquals(7,slots.size());
        assertEquals("playerDropChance",((Map<?,?>)slots.get("22")).get("field"));
        assertEquals("dropSpread",((Map<?,?>)slots.get("24")).get("field"));
        var combat=(Map<?,?>)((Map<?,?>)pages.get("pvp")).get("slots");
        assertTrue(combat.values().stream().noneMatch(it->PvpMenu.matchRule((String)((Map<?,?>)it).get("field"))));
    }

    @Test void nativePagesDoNotProjectTheLegacyMainMenu() {
        var menus = new YamlConfiguration();
        menus.set("buttons.list.slot", 0);
        menus.set("buttons.quick.slot", 1);
        menus.set("pvp.fields.items.slot", 31);
        menus.set("pvp.fields.items.material", "CHEST");
        menus.set("pvp.fields.windWall.slot", 22);
        menus.set("pvp.fields.windWall.options", List.of("关闭", "开启"));
        var studio = new YamlConfiguration();
        studio.set("titles.arena-pvp", "&8PvP 设置");

        Map<String, Object> pages = StudioSync.nativePages(menus, studio);

        assertFalse(pages.containsKey("main"));
        assertTrue(pages.containsKey("pvp"));
        @SuppressWarnings("unchecked")
        Map<String, Object> pvp = (Map<String, Object>) pages.get("pvp");
        @SuppressWarnings("unchecked")
        Map<String, Object> slots = (Map<String, Object>) pvp.get("slots");
        @SuppressWarnings("unchecked")
        Map<String, Object> items = (Map<String, Object>) slots.get("31");
        assertEquals("&8PvP 设置", pvp.get("title"));
        assertEquals("items", items.get("field"));
        assertEquals("minecraft:chest", items.get("model"));
        assertEquals(List.of("关闭", "开启"), ((Map<?, ?>) slots.get("22")).get("options"));
    }

    @Test void potionSnapshotUsesTheStudioKitFieldNames() {
        PotionMeta meta = (PotionMeta) Proxy.newProxyInstance(PotionMeta.class.getClassLoader(),
                new Class<?>[]{PotionMeta.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "hasBasePotionType" -> true;
                    case "getBasePotionType" -> PotionType.STRONG_SWIFTNESS;
                    case "hasColor" -> true;
                    case "getColor" -> Color.fromRGB(0x12ABEF);
                    case "hasCustomEffects" -> false;
                    case "getCustomEffects" -> List.of();
                    default -> null;
                });
        var fields = new LinkedHashMap<String, Object>();

        StudioSync.potion(fields, meta);

        assertEquals("STRONG_SWIFTNESS", fields.get("potion"));
        assertEquals("#12ABEF", fields.get("potion-color"));
        assertFalse(fields.containsKey("effects"));
    }

    @Test void jsonEscapesControlCharactersAndPreservesUnicode() {
        var values = new LinkedHashMap<String, Object>();
        values.put("title", "竞技场 \"Arena\"\n雪");
        var item = new LinkedHashMap<String, Object>();
        item.put("model","minecraft:mace");
        item.put("count",1);
        values.put("slots", Map.of("0", item));

        String json = StudioSync.json(values);

        assertEquals("{\"title\":\"竞技场 \\\"Arena\\\"\\n雪\",\"slots\":{\"0\":{\"model\":\"minecraft:mace\",\"count\":1}}}", json);
        assertTrue(json.startsWith("{"));
        assertTrue(json.endsWith("}"));
    }
}
