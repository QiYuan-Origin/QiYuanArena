package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class FreeKitTest {
    @Test void allBottleAndArrowTemplatesUseNativePotionTypes() throws Exception {
        var cfg = ConfigTest.resource("menus/free-kit.yml");
        var names = FreeKit.brewNames(cfg);
        assertEquals(40, cfg.getConfigurationSection("brewing.effects").getKeys(false).size());
        for (var type : org.bukkit.potion.PotionType.values()) for (Material form : KitItems.POTION_FORMS) {
            assertTrue(names.containsKey(form.name()+"/"+type.name()));
            var spec = KitItems.parse(Map.of("material",form.name(),"potion",type.name()),0);
            assertEquals(type,spec.potion());
        }
        assertTrue(names.containsKey("OMINOUS_BOTTLE/5"));
        var effect = Map.of("type","wither","level",2,"seconds",35);
        var arrow = KitItems.parse(Map.of("material","tipped_arrow","amount",64,"potion","LONG_LEAPING","effects",List.of(effect)),3);
        assertEquals(64,arrow.amount());
        assertEquals(35,arrow.effects().getFirst().seconds());
        assertThrows(IllegalArgumentException.class,()-> KitItems.parse(Map.of("material","arrow","potion","HEALING"),0));
        assertThrows(IllegalArgumentException.class,()-> KitItems.parse(Map.of("material","tipped_arrow","potion","HEALING","potion-stack",99),0));
        assertThrows(IllegalArgumentException.class,()-> KitItems.parse(Map.of("material","potion","potion","WATER","effects",List.of(effect,effect)),0));
    }
    @Test void durabilityUsesRemainingValuesAndRejectsOutOfRangeInput() {
        var spec = KitItems.parse(Map.of("material","diamond_sword","max-durability",1000,"durability",250),0);
        assertEquals(750,spec.durability().damage());
        assertEquals(1000,new KitItems.Durability(1000,0).damage());
        assertEquals(0,KitItems.Durability.parse(Map.of("max-durability",1000)).damage());
        assertNull(KitItems.Durability.parse(Map.of()));
        assertThrows(IllegalArgumentException.class,()->new KitItems.Durability(0,0));
        assertThrows(IllegalArgumentException.class,()->new KitItems.Durability(1,2));
        assertThrows(IllegalArgumentException.class,()->new KitItems.Durability(1,-1));
    }

    @Test void slotsAreUniqueAndControlsStayOutsideTheDraft() {
        var used = new HashSet<>(List.of(6, 7, 8, 45, 47, 49, 50, 51, 53));
        for (int slot = 0; slot < 41; slot++) {
            int cell = FreeKit.position(slot);
            assertTrue(cell >= 0 && cell < 54);
            assertTrue(used.add(cell), "冲突槽位 " + cell);
        }
        assertEquals(0, FreeKit.position(39));
        assertEquals(3, FreeKit.position(36));
        assertEquals(4, FreeKit.position(40));
        assertEquals(36, FreeKit.position(0));
        assertEquals(44, FreeKit.position(8));
        assertThrows(IllegalArgumentException.class, () -> FreeKit.position(41));
    }

    @Test void armorAndOffhandAreDifferentDestinations() {
        assertTrue(FreeKit.fits(40, Material.END_CRYSTAL));
        assertTrue(FreeKit.fits(38, Material.ELYTRA));
        assertTrue(FreeKit.fits(37, Material.NETHERITE_LEGGINGS));
        assertTrue(FreeKit.fits(36, null));
        assertFalse(FreeKit.fits(37, Material.ELYTRA));
        assertFalse(FreeKit.fits(39, Material.TOTEM_OF_UNDYING));
        assertFalse(FreeKit.fits(36, Material.NETHERITE_HELMET));
        assertFalse(FreeKit.fits(-1, Material.TOTEM_OF_UNDYING));
        assertFalse(FreeKit.fits(41, Material.TOTEM_OF_UNDYING));
    }

    @Test void catalogCoversEveryDefaultCrystalSlotAndSpecialConsumable() throws Exception {
        var menu = ConfigTest.resource("menus/free-kit.yml");
        var catalog = Objects.requireNonNull(menu.getConfigurationSection("catalog"));
        var categories = menu.getStringList("categories");
        var types = new HashSet<Material>();
        for (String key : catalog.getKeys(false)) {
            var row = catalog.getStringList(key);
            int group = Integer.parseInt(row.get(0));
            assertTrue(group > 0 && group < categories.size());
            assertFalse(row.get(2).isBlank());
            types.add(Material.valueOf(row.get(1)));
        }
        assertEquals(39, catalog.getKeys(false).size());
        assertEquals("STRONG_HEALING", catalog.getStringList("heal").get(3));
        assertEquals("STRONG_SWIFTNESS", catalog.getStringList("speed").get(3));
        assertEquals("STRONG_STRENGTH", catalog.getStringList("strength").get(3));
        assertEquals("LONG_FIRE_RESISTANCE", catalog.getStringList("fire").get(3));
        assertTrue(types.contains(Material.NETHERITE_SPEAR));
        assertTrue(types.contains(Material.TRIDENT));
        var kits = ConfigTest.resource("kits.yml");
        for (Map<?, ?> row : kits.getMapList("kits.crystal.items")) {
            var spec = KitItems.parse(row, -1);
            assertTrue(types.contains(spec.material()));
            assertTrue(FreeKit.fits(spec.slot(), spec.material()));
        }
    }

    @Test void reloadRestoresMissingControlsAndKeepsOwnerChanges() throws Exception {
        var defaults = ConfigTest.resource("menus/free-kit.yml");
        var current = new YamlConfiguration();
        current.set("buttons.save.name", "保存到对决");
        FilesConfig.merge(current, defaults);
        assertEquals("保存到对决", current.getString("buttons.save.name"));
        assertEquals("EMERALD", current.getString("buttons.save.material"));
        for (int slot = 36; slot <= 40; slot++) assertTrue(current.isString("slots." + slot));
        for (String key : List.of("title","summary","amount","none","fixed","apply","back","invalid","conflict"))
            assertTrue(current.isString("dialog." + key));
        assertEquals("原版测试", FreeKit.clean("  原版§&{测试}\n "));
    }
}
