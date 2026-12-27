package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.potion.PotionType;
import org.junit.jupiter.api.Test;

class LoadoutsTest {
    @Test void layoutPermutationsCannotDuplicateOrLoseSlots() {
        assertFalse(Loadouts.permutation(null));
        assertFalse(Loadouts.permutation(new int[40]));
        assertFalse(Loadouts.permutation(new int[42]));
        for (int i = 0; i < 41; i++) {
            int[] slots = Loadouts.identity();
            slots[0] = i;
            slots[i] = 0;
            assertTrue(Loadouts.permutation(slots));
            slots[i] = -1;
            assertFalse(Loadouts.permutation(slots));
            slots[i] = 41;
            assertFalse(Loadouts.permutation(slots));
            slots[i] = slots[(i + 1) % 41];
            assertFalse(Loadouts.permutation(slots));
        }
    }

    @Test void allSlotsAndAllKitSelectorsAreDistinct() throws Exception {
        var menu = ConfigTest.resource("menus/layouts.yml");
        var occupied = new HashSet<Integer>();
        for (int i = 0; i < 41; i++) {
            int slot = Loadouts.rawSlot(i);
            assertTrue(slot >= 0 && slot < 45 && occupied.add(slot));
        }
        assertEquals(36, Loadouts.rawSlot(0));
        assertEquals(0, Loadouts.rawSlot(39));
        assertEquals(4, Loadouts.rawSlot(40));
        assertTrue(occupied.add(45));
        for (var k : List.of("choose", "free", "info", "undo", "rename", "reset", "save")) {
            int slot = menu.getInt("buttons." + k + ".slot", -1);
            assertTrue(slot >= 0 && slot < 54 && occupied.add(slot), k);
        }
        assertEquals(menu.getInt("buttons.info.slot"), menu.getInt("buttons.cancel.slot"));
        assertEquals(Set.copyOf(Loadouts.KITS), Objects.requireNonNull(menu.getConfigurationSection("kits")).getKeys(false));
        assertEquals(18, Loadouts.KITS.size());
        assertFalse(Loadouts.KITS.stream().anyMatch(Loadouts::retired));
        occupied.clear();
        occupied.add(49);
        for (String kit : Loadouts.KITS) {
            int slot = menu.getInt("kits." + kit + ".slot", -1);
            if(kit.equals(Loadouts.ROGUE))assertEquals(-1,slot);
            else assertTrue(slot >= 0 && slot < 54 && occupied.add(slot), kit);
            assertNotNull(Material.matchMaterial(menu.getString("kits." + kit + ".material", "")));
            assertFalse(menu.getString("kits." + kit + ".name", "").isBlank());
        }
    }

    @Test void modernAndLegacyBedWarsAreSeparateChoicesAndOnlyModernKitsUseTheTopLevel() throws Exception {
        var layouts = ConfigTest.resource("menus/layouts.yml");
        var studio = ConfigTest.resource("menus/studio.yml");
        var page = new Menus.Page(UUID.randomUUID(), "layout-choose");
        var slots = Loadouts.selectorSlots(page, layouts, Studio.pageStyle(studio, page.studioId, 0, 54));
        var all = Loadouts.choices(List.of("owner-kit"));
        assertEquals(all.size(), new HashSet<>(all).size());
        assertTrue(all.contains("owner-kit"));
        for (var id : List.of(BedWars.KIT, BedWars.ITEMS, BedWars.LEGACY, BedWars.LEGACY_ITEMS)) {
            assertTrue(Loadouts.known(id));
            assertTrue(all.contains(id));
            assertEquals(id, Loadouts.key(id));
            assertEquals(BedWars.modern(id), slots.containsKey(id));
            assertEquals(BedWars.modern(id) ? id : LegacyKits.CLASSIC, LegacyKits.parent(id));
        }
        assertEquals("普通起床战争", layouts.getString("kits.bedwars.name"));
        assertEquals("道具起床战争", layouts.getString("kits.bedwars-items.name"));
        assertEquals(11, Studio.indexOfSlot(page.order, slots.get(BedWars.KIT)));
        assertEquals(19, Studio.indexOfSlot(page.order, slots.get(BedWars.ITEMS)));
        assertEquals(49, Studio.indexOfSlot(page.order, 49));
    }

    @Test void layoutMigrationPreservesOwnerSlotsAndAvoidsStudioDecorationsAndHiddenRows() throws Exception {
        var menu = new YamlConfiguration();
        menu.set("config_version", 5);
        menu.set("kits.sword.slot", 20);
        menu.set("kits.sword.name", "自定义剑术");
        FilesConfig.merge(menu, ConfigTest.resource("menus/layouts.yml"));
        var studio = ConfigTest.resource("menus/studio.yml");
        studio.set("pages.layout-choose.slots.19.decoration", true);
        studio.set("pages.layout-choose.slots.25.source", 10);
        studio.set("pages.layout-choose.rows", 4);
        var page = new Menus.Page(UUID.randomUUID(), "layout-choose");
        var slots = Loadouts.selectorSlots(page, menu, Studio.pageStyle(studio, page.studioId, 0, 54));
        assertEquals("自定义剑术", menu.getString("kits.sword.name"));
        assertEquals(20, slots.get("sword"));
        assertEquals(Loadouts.KITS.size() - 2, slots.size());
        assertTrue(slots.containsKey(Loadouts.PIT));
        assertFalse(slots.containsKey(Loadouts.ROGUE));
        assertEquals(slots.size(), new HashSet<>(slots.values()).size());
        assertTrue(slots.values().stream().noneMatch(Set.of(19, 25, 49)::contains));
        for (int n : slots.values()) assertTrue(Studio.indexOfSlot(page.order, n) < 36);
        assertEquals(49, page.order[31]);
        assertEquals(49, studio.getIntegerList("pages.layout-choose.order").get(49));
    }

    @Test void preSplitLayoutsRemainReadableUntilAnIndependentLegacySave() {
        var names = new HashMap<>(Map.of(BedWars.KIT, "普通排布", BedWars.ITEMS, "道具排布"));
        var orders = new HashMap<String,int[]>();
        orders.put(BedWars.KIT, Loadouts.identity());
        orders.put(BedWars.ITEMS, Loadouts.identity());
        for (var pair : Map.of(BedWars.LEGACY, BedWars.KIT, BedWars.LEGACY_ITEMS, BedWars.ITEMS).entrySet()) {
            String legacy = pair.getKey(), old = pair.getValue();
            assertSame(orders.get(old), Loadouts.savedValue(legacy, orders::get));
            assertEquals(names.get(old), Loadouts.savedValue(legacy, names::get));
            int[] swapped = Loadouts.identity();
            swapped[0] = 1;
            swapped[1] = 0;
            orders.put(legacy, swapped);
            assertSame(swapped, Loadouts.savedValue(legacy, orders::get));
            assertArrayEquals(Loadouts.identity(), Loadouts.savedValue(old, orders::get));
            assertEquals(names.get(old), Loadouts.savedValue(legacy, names::get));
            names.put(legacy, "独立排布");
            assertEquals("独立排布", Loadouts.savedValue(legacy, names::get));
            assertNotEquals("独立排布", Loadouts.savedValue(old, names::get));
        }
        assertNull(Loadouts.savedValue("legacy-uhc", names::get));
        assertNull(Loadouts.savedValue(BedWars.KIT, Map.of(BedWars.LEGACY, "1.8")::get));
    }

    @Test void storagePlaceholdersKeepStacksActionsAndOwnerText() throws Exception {
        var menus = ConfigTest.resource("menus/layouts.yml");
        assertEquals("GLASS_PANE", menus.getString("positions.storage-empty.material"));
        var cfg = new YamlConfiguration();
        cfg.set("model","minecraft:glass_pane"); cfg.set("decoration",true);
        cfg.set("count",1); cfg.set("sound","move"); cfg.set("lore",List.of());
        cfg.set("name"," "); cfg.set("left","native");
        for(String kind:List.of("layout-edit","editor","free-kit-editor","arena-invite","arena-flash-preview")){
            var cleaned = Studio.slotSettings(kind,27,cfg,true);
            for(String field:List.of("decoration","model","count","name","lore"))assertFalse(cleaned.contains(field));
            assertEquals("move",cleaned.getString("sound"));
            assertEquals("native",cleaned.getString("left"));
            assertTrue(cfg.getBoolean("decoration"));
            assertNull(Studio.slotSettings(kind,27,cfg,false));
        }
        cfg.set("name","&f背包"); cfg.set("lore",List.of("自定义"));
        assertEquals("&f背包",Studio.slotSettings("layout-edit",36,cfg,true).getString("name"));
        assertSame(cfg,Studio.slotSettings("layout-edit",47,cfg,true));
        assertSame(cfg,Studio.slotSettings("arena-main",27,cfg,true));
        cfg.set("deleted",true);
        assertSame(cfg,Studio.slotSettings("layout-edit",27,cfg,true));
    }

    @Test void allLayoutSlotsSurviveStudioRemapping() throws Exception {
        var cfg=ConfigTest.resource("menus/studio.yml");
        int[] order=Studio.order(cfg.getConfigurationSection("pages.layout-edit"),54);
        var destinations=new HashSet<Integer>();
        for(int n:order){
            int i=Loadouts.equipmentSlot(n);
            if(i>=0){assertEquals(n,Loadouts.rawSlot(i));assertTrue(destinations.add(i));}
        }
        assertEquals(41,destinations.size());
        assertEquals(40,Loadouts.equipmentSlot(order[4]));
        assertEquals(-1,Loadouts.equipmentSlot(order[5]));
        assertEquals(-1,Loadouts.equipmentSlot(54));
        assertEquals(-1,Loadouts.equipmentSlot(-1));
    }

    @Test void migrationKeepsExistingKitsAndAddsMissingPresets() throws Exception {
        var defaults = ConfigTest.resource("kits.yml");
        var owner = new YamlConfiguration();
        owner.set("config_version", 2);
        var custom = List.of(Map.of("material", "STONE", "amount", 7));
        for (String kit : List.of("crystal", "axe", "owner-kit")) owner.set("kits." + kit + ".items", custom);
        FilesConfig.mergeCatalog(owner, defaults, "kits");
        for (String kit : List.of("crystal", "axe", "owner-kit"))
            assertEquals(custom, owner.getList("kits." + kit + ".items"));
        for (String kit : List.of("uhc", "pot", "neth", "smp"))
            assertEquals(defaults.getList("kits." + kit + ".items"), owner.getList("kits." + kit + ".items"));
    }

    @Test void kitsMigrationAddsTheIconOverrideSectionAndPreservesOwnerKits() throws Exception {
        var defaults=ConfigTest.resource("kits.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",6);
        owner.set("kits.owner-kit.display-name","服主 Kit");
        owner.set("kits.owner-kit.items",List.of(Map.of("slot",0,"material","STONE","amount",7)));

        FilesConfig.mergeCatalog(owner,defaults,"kits");

        assertEquals(defaults.getInt("config_version"),owner.getInt("config_version"));
        assertTrue(owner.isConfigurationSection("admin-icons"));
        assertEquals("服主 Kit",owner.getString("kits.owner-kit.display-name"));
        assertEquals(List.of(Map.of("slot",0,"material","STONE","amount",7)),owner.getMapList("kits.owner-kit.items"));
    }

    @Test void spearKitMigrationPreservesTheExistingKitAndInstallsTheDefaultForOthers() throws Exception {
        var defaults = ConfigTest.resource("kits.yml");
        var owner = new YamlConfiguration();
        owner.set("config_version", 7);
        var original = List.of(Map.of("slot", 3, "material", "IRON_SPEAR"));
        owner.set("kits.spear.items", original);
        FilesConfig.mergeCatalog(owner, defaults, "kits");
        assertEquals(original, owner.getMapList("kits.spear.items"));

        var fresh = new YamlConfiguration();
        fresh.set("config_version", 7);
        FilesConfig.mergeCatalog(fresh, defaults, "kits");
        assertTrue(fresh.getBoolean("kits.spear.arena-playable"));
        var entries = fresh.getMapList("kits.spear.items");
        assertEquals(List.of(0, 1, 2, 3, 4, 36, 37, 38, 39, 40), entries.stream().map(row -> row.get("slot")).toList());
        assertEquals(Map.of("slot",3,"material","DIAMOND_SPEAR","enchantments",
                Map.of("lunge",3,"sharpness",3,"unbreaking",3)), entries.get(3));
        assertFalse(entries.stream().anyMatch(row -> List.of("MACE", "WIND_CHARGE").contains(row.get("material"))));
    }

    @Test void currentKitsConfigRegainsDeletedIconOverrideSection() throws Exception {
        var defaults=ConfigTest.resource("kits.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",defaults.getInt("config_version"));
        owner.set("kits.owner-kit.items",List.of(Map.of("slot",0,"material","STONE")));

        FilesConfig.mergeCatalog(owner,defaults,"kits");

        assertTrue(owner.isConfigurationSection("admin-icons"));
        assertTrue(owner.contains("kits.owner-kit.items"));
    }

    @Test void newKitPresetsPreserveHealingCountsAndUseActualPotionTypes() throws Exception {
        var defaults = ConfigTest.resource("kits.yml");
        for (String id : List.of("axe", "uhc", "pot", "neth", "smp")) {
            var slots = new HashSet<Integer>();
            int healing = 0;
            for (var row : defaults.getMapList("kits." + id + ".items")) {
                var spec = KitItems.parse(row, 0);
                assertTrue(slots.add(spec.slot()));
                if (spec.material() != Material.SPLASH_POTION) continue;
                assertEquals(PotionType.STRONG_HEALING, spec.potion());
                assertEquals(16, spec.potionStack());
                assertEquals(spec.potionStack(), spec.amount());
                healing += spec.amount();
            }
            assertTrue(slots.containsAll(List.of(0, 36, 37, 38, 39, 40)));
            assertEquals(id.equals("pot") ? 80 : id.equals("neth") ? 64 : 0, healing);
        }
        assertThrows(IllegalArgumentException.class, () -> KitItems.parse(Map.of("material", "STONE", "potion", "WATER"), 0));
        assertThrows(IllegalArgumentException.class, () -> KitItems.parse(Map.of("material", "POTION", "potion", "unknown"), 0));
        assertThrows(IllegalArgumentException.class, () -> KitItems.parse(Map.of("material", "POTION", "potion-stack", 32), 0));
    }
}
