package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RoguePitSettingsTest {
    private static Room room(String kit){
        var owner=UUID.randomUUID();
        var room=new Room("test",owner,false,new YamlConfiguration());
        room.matchMode=1;
        room.kit=room.matchKey=kit;
        room.map=Loadouts.PIT.equals(kit)?PitMap.KEY:"r01";
        room.roundsToWin=Loadouts.ROGUE.equals(kit)?9:1;
        room.state=Room.State.PLAYING;
        room.members.put(owner,0);
        room.members.put(UUID.randomUUID(),1);
        return room;
    }

    @Test void staleMapControlsNeverChangeTheTwoFixedPools(){
        for(String kit:List.of(Loadouts.ROGUE,Loadouts.PIT)){
            assertTrue(PvpMenu.poolSelectors(kit).isEmpty());
            assertFalse(PvpMenu.categoryVisible("maps",kit,true));
            assertFalse(PvpMenu.categoryVisible("maps",kit,false));
            assertTrue(PvpMenu.categoryVisible("combat",kit,true));
            var draft=new AdminKitDraft(new ItemStack[41]);
            draft.kitKey=kit;
            var pool=List.of("r01","r02");
            for(boolean right:List.of(true,false))PvpMenu.toggleMap(draft,"r01",pool,pool,right,"last");
            assertTrue(draft.disabledSoloMaps.isEmpty());
            assertTrue(draft.disabledDuoMaps.isEmpty());
            assertDoesNotThrow(()->new PvpMenu(null).validateMapSettings(draft));
        }
        assertTrue(PvpMenu.categoryVisible("maps","sword",true));
        assertFalse(PvpMenu.categoryVisible("maps","sword",false));
    }

    @Test void onlyEffectiveFieldsCanBeEditedInModeRules()throws Exception{
        assertFalse(PvpMenu.categoryVisible("rules",Loadouts.ROGUE,true));
        assertTrue(PvpMenu.categoryVisible("rules",Loadouts.PIT,false));
        var rules=PvpMenu.FIELDS.stream().filter(PvpMenu::matchRule).toList();
        assertTrue(rules.stream().noneMatch(k->PvpMenu.visible(k,Loadouts.ROGUE)));
        assertFalse(PvpMenu.visible("windWall",Loadouts.ROGUE));
        assertEquals(List.of("startFood","startSaturation","crafting","playerDropChance","dropSpread"),
                rules.stream().filter(k->PvpMenu.visible(k,Loadouts.PIT)).toList());
        var incoming=PvpRules.defaults().withMining(false).withPlacing(false).withPlayerDropChance(100)
                .withStartFood(8).withStartSaturation(4).withWindWall(PvpRules.WindWall.ENABLED);
        var pit=PvpRules.forMode(Loadouts.PIT,incoming);
        assertTrue(pit.mining()&&pit.placing());
        assertEquals(100,pit.playerDropChance());
        var rogue=PvpRules.forMode(Loadouts.ROGUE,incoming);
        assertFalse(rogue.crafting()||rogue.placing()||rogue.mining()||rogue.windWallEnabled());
        assertEquals(0,rogue.playerDropChance());
        assertEquals(20,rogue.startFood());
        assertEquals(20,rogue.startSaturation());
        assertEquals(incoming,PvpRules.forMode("sword",incoming));
        var menu=ConfigTest.resource("menus/main.yml");
        assertFalse(menu.getStringList("pvp.categories.rules.kakeng-lore").isEmpty());
    }

    @Test void draftCannotBeLearnedThroughAnyPreviousKitKey(){
        assertFalse(SlotMemory.recordable(room(Loadouts.ROGUE),"sword"));
        assertFalse(SlotMemory.recordable(room("sword"),Loadouts.ROGUE));
        assertFalse(SlotMemory.recordable(room(Loadouts.ROGUE),Loadouts.ROGUE));
        assertTrue(SlotMemory.recordable(room(Loadouts.PIT),Loadouts.PIT));
    }

    @Test void studioShowsTheDraftMenusWithoutExposingItsOpeningEquipment()throws Exception{
        var kits=ConfigTest.resource("kits.yml");
        assertFalse(StudioSync.includeKit(Loadouts.ROGUE,true,kits.getConfigurationSection("mode-kits.rogue-draft")));
        assertTrue(StudioSync.includeKit(Loadouts.PIT,true,null));
        assertEquals(41,kits.getList("mode-kits.kakeng.items",List.of()).size());
        var pages=new LinkedHashMap<String,Object>();
        var config=ConfigTest.resource("config.yml");
        config.set("kakeng.x",78);
        StudioSync.addModePages(pages,ConfigTest.resource("menus/main.yml"),config,new Text(null));
        assertEquals(Set.of("rogue-loadouts","arena-watch-rogue","arena-pit-size","arena-pit-defaults"),pages.keySet());
        for(var entry:pages.entrySet()){
            var page=(Map<?,?>)entry.getValue();
            var slots=(Map<?,?>)page.get("slots");
            assertEquals(27,page.get("size"));
            assertEquals("minecraft:arrow",((Map<?,?>)slots.get("22")).get("model"));
            if(entry.getKey().contains("rogue")){
                assertEquals("minecraft:wooden_axe",((Map<?,?>)slots.get("13")).get("model"));
            }else{
                assertEquals(6,slots.size());
                assertTrue(slots.get("4").toString().contains("78 × 96 × 70"));
                assertTrue(slots.get("20").toString().contains(entry.getKey().endsWith("defaults")?"70 × 96 × 70":"78 × 96 × 70"));
                assertFalse(StudioSync.json(slots).matches(".*\\{[a-z]+}.*"));
            }
        }
    }

    @Test void hudUsesTheFrozenPoolScoreAndDimensionsAndDoesNotLeakToOtherKits()throws Exception{
        var rogue=room(Loadouts.ROGUE);
        rogue.draftPool=RogueCards.Pool.SUPPLIES;
        rogue.wins.put(0,8);
        var pit=room(Loadouts.PIT);
        pit.pit=new PitMap(51,100,81);
        assertEquals("51×100×81",Hud.sidebarMap(pit));
        assertEquals("R01",Hud.sidebarMap(rogue));
        var values=new HashMap<String,Object>();
        assertEquals("hud.top-rogue-draft",Hud.matchTop(rogue,values));
        assertEquals(Map.of("pool","装备补给"),values);
        assertEquals(Map.of("wins",8,"target",9),Hud.rogueWins(rogue,0));
        assertEquals(Map.of("wins",0,"target",9),Hud.rogueWins(rogue,1));
        values.clear();
        assertEquals("hud.top-kakeng",Hud.matchTop(pit,values));
        assertEquals(Map.of("size","51 × 100 × 81"),values);
        values.clear();
        assertEquals("hud.top",Hud.matchTop(room("sword"),values));
        assertTrue(values.isEmpty());
        var config=ConfigTest.resource("config.yml");
        var studio=new YamlConfiguration();
        for(String key:List.of("top-rogue-draft","top-kakeng","rogue-wins","rogue-choosing")){
            assertTrue(config.isString("hud."+key));
            studio.set("hud."+key,config.getString("hud."+key));
        }
        assertDoesNotThrow(()->Hud.validateStudio(studio));
        studio.set("hud.top-kakeng","{pool}");
        assertThrows(IllegalArgumentException.class,()->Hud.validateStudio(studio));
    }

    @Test void selectingCardsPreservesMatchTabAndExcludesForeignSpectators(){
        var rogue=room(Loadouts.ROGUE);
        var pit=room(Loadouts.PIT);
        var watcher=UUID.randomUUID();
        var viewer=rogue.members.keySet().iterator().next();
        var opponent=pit.members.keySet().iterator().next();
        rogue.spectators.add(watcher);
        rogue.state=Room.State.RESETTING;
        var scopes=ArenaTabRules.matchScopes(Map.of("a",rogue,"b",pit));
        assertFalse(ArenaTabRules.shouldUnlist(viewer,watcher,scopes));
        assertTrue(ArenaTabRules.shouldUnlist(opponent,watcher,scopes));
        assertFalse(ArenaTabRules.showPing(rogue,watcher));
        assertTrue(ArenaTabRules.showPing(pit,opponent));
    }
}
