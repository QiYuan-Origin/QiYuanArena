package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BedWarsMenuTest {
    private static final List<String> BEDS=List.of(BedWars.KIT,BedWars.ITEMS);

    private static final List<String> OLD=List.of(BedWars.LEGACY,BedWars.LEGACY_ITEMS);

    @Test void modernEntriesAndLegacyChildrenAreIndependent(){
        var admin=Menus.editableKits(List.of("owner-kit"));
        assertTrue(Menus.adminKitCategory(admin,false).containsAll(BEDS));
        assertTrue(Collections.disjoint(Menus.adminKitCategory(admin,true),BEDS));
        assertTrue(Collections.disjoint(ArenaLobby.legacyOptions(true),BEDS));
        assertTrue(ArenaLobby.legacyOptions(true).containsAll(OLD));
        assertTrue(Menus.adminKitCategory(admin,true).containsAll(OLD));
        assertTrue(Collections.disjoint(Menus.adminKitCategory(admin,false),OLD));
        for(String key:OLD){
            assertEquals("legacy",LegacyKits.parent(key));
            assertEquals(key,ArenaLobby.duelCommandKit(new String[]{"player",key}));
            assertFalse(ArenaLobby.responseCommand("accept",key,false,true));
        }
        assertEquals(List.of("legacy","legacy-uhc","legacy-pot"),ArenaLobby.legacyOptions(false));
        for(int mode=0;mode<=4;mode++){
            assertEquals(mode<=1,ArenaLobby.bedWarsAvailable(mode,false));
            assertEquals(mode==1,ArenaLobby.bedWarsAvailable(mode,true));
            var choices=ArenaLobby.choices(mode);
            assertEquals(choices.size(),ArenaLobby.kitIdentities(mode).size());
            assertTrue(Collections.disjoint(choices,OLD));
            for(String key:BEDS)assertEquals(mode<=1?1:0,Collections.frequency(choices,key));
        }
        for(String key:BEDS){
            assertEquals(key,LegacyKits.parent(key));
            assertEquals(key,ArenaLobby.duelCommandKit(new String[]{"player",key}));
            assertFalse(ArenaLobby.responseCommand("accept",key,false,true));
        }
    }

    @Test void publishedQueueAndDuelShowDistinctNativeIconsAndKeepControls()throws Exception{
        var studio=ConfigTest.resource("menus/studio.yml");
        var defaults=ConfigTest.resource("menus/main.yml");
        for(int mode:List.of(0,1)){
            boolean queue=mode==0;
            String id="arena-settings-"+(queue?"queue":"duel");
            var style=Studio.pageStyle(studio,id,0,54);
            var choices=ArenaLobby.choices(mode).stream().filter(k->!Menus.specialAdminKit(k)).toList();
            var controls=queue?Set.of(0,4,29,31,45,53):Set.of(4,29,31,33,38,40,42,45,49);
            var panes=queue?Set.of(8,9,17,36,44,46,52):Set.of(0,8,9,17,36,44,46,52,53);
            var layout=KitMenuLayout.project(style,54,queue?53:-1,queue?-1:49,queue?-1:53,
                    controls,panes,ArenaLobby.kitIdentities(mode),choices,BedWars.ITEMS,-1);
            assertEquals(0,layout.index());
            for(String key:BEDS){
                int logical=ArenaLobby.soloKitSlot(key);
                assertEquals(key,layout.entries().get(logical));
                assertFalse(controls.contains(logical));
                assertFalse(Studio.border(Studio.indexOfSlot(layout.order(),logical),54));
                var patch=style.slot(logical);
                assertTrue(patch==null||!patch.contains("model"));
                String path="arena."+LegacyKits.path(key);
                assertEquals(key.equals(BedWars.KIT)?"RED_BED":"FIRE_CHARGE",defaults.getString(path+".material"));
                assertEquals(key.equals(BedWars.KIT)?"普通起床战争":"道具起床战争",defaults.getString(path+".name"));
                assertFalse(defaults.getString(path+".detail","").isBlank());
            }
            assertEquals(queue?53:49,layout.order()[53]);
        }
    }

    @Test void olderOwnersKeepTheirSlotsAndBothNewEntriesSurviveCollisions()throws Exception{
        var defaults=ConfigTest.resource("menus/main.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",42);
        owner.set("arena.legacy-options.legacy.slot",12);
        owner.set("arena.legacy-options.legacy-uhc.slot",14);
        owner.set("arena.legacy-options.legacy.name","自定义剑斗");
        FilesConfig.merge(owner,defaults);
        var slots=ArenaLobby.legacySlots(owner,ArenaLobby.legacyOptions(true));
        assertEquals(12,slots.get("legacy"));
        assertEquals(14,slots.get("legacy-uhc"));
        assertEquals(5,new HashSet<>(slots.values()).size());
        assertTrue(slots.values().stream().allMatch(n->n>=0&&n<27&&n!=22));
        assertEquals("自定义剑斗",owner.getString("arena.legacy-options.legacy.name"));
        for(String key:BEDS)assertTrue(owner.isString("arena."+LegacyKits.path(key)+".detail"));
        assertTrue(owner.isString("arena.bedwars-map-shape"));
        for(String button:List.of("admin-kit-wins","admin-kit-pvp")){
            var lore=owner.getStringList("buttons."+button+".bedwars-lore");
            assertFalse(lore.isEmpty());
            assertFalse(lore.stream().anyMatch(line->line.contains("双人")));
        }
        var layouts=ConfigTest.resource("menus/layouts.yml");
        var oldLayouts=new YamlConfiguration();
        oldLayouts.set("kits.legacy.label","Classic · UHC · Pot");
        FilesConfig.merge(oldLayouts,layouts);
        assertTrue(oldLayouts.getString("kits.legacy.label","").contains("起床战争"));
        oldLayouts.set("kits.legacy.label","服主的 1.8 套装");
        FilesConfig.merge(oldLayouts,layouts);
        assertEquals("服主的 1.8 套装",oldLayouts.getString("kits.legacy.label"));
    }

    @Test void duelSwitchesOnlyClearIncompatibleMapsAndKeepTheTarget(){
        UUID target=UUID.randomUUID();
        var draft=new ArenaLobby.Choice(1,"sword","rt01",target,false).wins(3);
        assertEquals("rt01",draft.kit("axe").map());
        assertEquals("",draft.kit(BedWars.KIT).map());
        var island=draft.kit(BedWars.KIT).map("bd09").kit(BedWars.ITEMS);
        assertEquals("bd09",island.map());
        assertEquals(target,island.target());
        assertEquals(3,island.wins());
        assertEquals("",island.kit("sword").map());
    }

    @Test void previousSingleMenuKeepsBothCustomIconsAndLegacySlots()throws Exception{
        var defaults=ConfigTest.resource("menus/main.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",45);
        owner.set("arena.legacy-options.bedwars.slot",17);
        owner.set("arena.legacy-options.bedwars.name","普通起床战争");
        owner.set("arena.legacy-options.bedwars.material","YELLOW_BED");
        owner.set("arena.legacy-options.bedwars-items.detail","特殊道具");
        FilesConfig.merge(owner,defaults);
        assertEquals(17,owner.getInt("arena.legacy-options.legacy-bedwars.slot"));
        assertEquals("1.8 普通起床战争",owner.getString("arena.legacy-options.legacy-bedwars.name"));
        assertEquals("YELLOW_BED",owner.getString("arena.legacy-options.legacy-bedwars.material"));
        assertEquals("YELLOW_BED",owner.getString("arena.kits.bedwars.material"));
        assertEquals("特殊道具",owner.getString("arena.kits.bedwars-items.detail"));
        assertTrue(owner.getString("arena.kits.bedwars.detail","").contains("高版本"));
    }

    @Test void rectangleDimensionsUseBothRadiiAndRejectBrokenBounds(){
        var bounds=new YamlConfiguration();
        bounds.set("shape","rectangle");
        bounds.set("radius-x",56);
        assertEquals("unknown",ArenaLobby.dimensions(bounds,"unknown"));
        bounds.set("radius-z",32);
        assertEquals("112 × 64",ArenaLobby.dimensions(bounds,"unknown"));
        bounds.set("radius-x",48);
        bounds.set("radius-z",36);
        assertEquals("96 × 72",ArenaLobby.dimensions(bounds,"unknown"));
        bounds.set("radius-z",48);
        assertEquals("96 × 96",ArenaLobby.dimensions(bounds,"unknown"));
        bounds.set("radius-x",Double.NaN);
        assertEquals("unknown",ArenaLobby.dimensions(bounds,"unknown"));
    }
}
