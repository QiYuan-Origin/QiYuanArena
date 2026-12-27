package cn.qiyuan.arena;

import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TeamBattleTest {
    @Test void bundledMediumCourtsUseConfiguredPublishedChoicesAndPreserveSeries()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        var maps=ConfigTest.resource("maps.yml");
        var allowed=Games.roundPool(config.getStringList("duels.map-pool"),"",
                maps.getConfigurationSection("maps").getKeys(false));
        var bundled=MatchFlow.mediumCourts(allowed,config);
        assertEquals(77,bundled.size());
        assertTrue(bundled.stream().allMatch(id->maps.getBoolean("maps."+id+".published")
                &&Maps.point(maps.get("maps."+id+".published-spawns.0"))
                &&Maps.point(maps.get("maps."+id+".published-spawns.1"))
                &&Maps.point(maps.get("maps."+id+".published-spectator"))));
        config.set("duels.boundaries.sq02.enabled",false);
        var choices=MatchFlow.mediumCourts(List.of("rt01","sq01","sq02","r06","bd01","m01","c01","rt99"),config);
        assertEquals(List.of("rt01","sq01"),choices);
        for(int mode:List.of(0,2,4)){
            var match=room(mode,"sword");
            MatchFlow.assignMap(match,choices.getFirst(),config,presets);
            match.roundsToWin=2;
            MatchFlow.rotateRound(match,choices);
            assertEquals("sq01",match.map);
            assertEquals("",match.preset);
            assertEquals(2,match.roundsToWin);
            assertFalse(match.build);
        }
        var explicit=room(0,"sword");
        explicit.queuePool=AdminKitDraft.Pool.MACE;
        assertThrows(IllegalArgumentException.class,()->MatchFlow.assignMap(explicit,"sq01",config,presets));
        assertThrows(IllegalArgumentException.class,()->MatchFlow.assignMap(room(2,"vanilla"),"sq01",config,presets));
        assertThrows(IllegalArgumentException.class,()->MatchFlow.assignMap(room(2,"sword"),"bd01",config,presets));
        var kitSettings=new YamlConfiguration();
        kitSettings.set("admin-disabled-maps.sword.duo",List.of("sq01"));
        assertEquals(List.of("rt01"),MatchFlow.filterQueueMaps(kitSettings,"sword",choices,true));
    }
    private static Room room(int mode,String kit){
        Room room=new Room("test",UUID.randomUUID(),true,new YamlConfiguration());
        room.matchMode=mode;room.matchKey=kit;room.duo=mode==0;room.anyMap=true;
        return room;
    }
    @Test void everyTeamEntryAndRoundUsesTheLargePoolWithoutReplacingItsKit()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        for(int mode:new int[]{0,2,4})for(String key:List.of("sword","axe","uhc","pot","smp","neth","flash","flash-arsenal","legacy-uhc","mace","spearmace","cart","vanilla")){
            Room room=room(mode,key);
            if(key.startsWith("flash")){room.duel=Room.Duel.FLASH;room.flashLarge=false;}
            var pool=key.equals("cart")||key.equals("vanilla")?Games.LargeMode.CRYSTAL:Games.LargeMode.MACE;
            assertSame(pool,Games.largeMode(room),key);
            MatchFlow.assignMap(room,pool.maps.getFirst(),config,presets);
            assertEquals(pool.build||LegacyKits.uhc(key),room.build,key);
            assertEquals(key,Games.layoutKey(room));
            assertEquals(pool.preset(room.map),room.preset);
            int wins=room.roundsToWin;
            MatchFlow.rotateRound(room,pool.maps);
            assertNotEquals(pool.maps.getFirst(),room.map);
            assertEquals(wins,room.roundsToWin);
            assertEquals(pool.preset(room.map),room.preset);
            String before=room.map;
            assertThrows(IllegalArgumentException.class,()->MatchFlow.rotateRound(room,List.of("r06")));
            assertEquals(before,room.map);
            assertThrows(IllegalArgumentException.class,()->MatchFlow.rotateRound(room,List.of()));
        }
    }
    @Test void soloModesRetainTheirOwnPools(){
        for(int mode:new int[]{0,1}){
            var solo=room(mode,"sword");solo.duo=false;
            assertFalse(solo.teamFight());assertNull(Games.largeMode(solo));
            solo.duel=Room.Duel.FLASH;solo.matchKey="flash";solo.flashLarge=false;
            assertNull(Games.largeMode(solo));
            solo.flashLarge=true;assertSame(Games.LargeMode.MACE,Games.largeMode(solo));
        }
    }
    @Test void teamUhcProtectsTheFloorButSupportsEverySquareCorner()throws Exception{
        var defaults=ConfigTest.resource("config.yml");
        var maps=ConfigTest.resource("maps.yml");
        var presets=ConfigTest.resource("presets.yml");
        for(String id:Games.LargeMode.MACE.maps){
            var geometry=defaults.getConfigurationSection("duels.boundaries."+id);
            var room=room(2,"uhc");
            room.teams=8;
            MatchFlow.assignMap(room,id,defaults,presets);
            for(int i=0;i<2;i++)room.matchSpawns.put(i,maps.getDoubleList("maps."+id+".published-spawns."+i));
            FreeForAll.expand(room.matchSpawns,8);
            var bounds=Duels.matchBounds(room,geometry,-64,320);
            assertTrue(bounds.square());
            for(int x:new int[]{-64,63})for(int z:new int[]{-64,63})assertTrue(bounds.editable(x,80,z));
            assertFalse(bounds.editable(-65,80,0));assertFalse(bounds.editable(64,80,0));
            assertFalse(bounds.editable(0,79,0));assertFalse(bounds.editable(0,320,0));
            assertFalse(Duels.uhcGeometry(geometry));
            assertFalse(ArenaBounds.read(geometry,-64,320).buildEnabled());
            assertEquals(2,room.roundsToWin);
        }
    }
    @Test void tabAndHeadUseAllEightLocatorColorsForMembersAndSpectatorsOnly(){
        Room r=room(2,"sword");
        var viewer=UUID.randomUUID();
        r.spectators.add(viewer);r.members.put(r.host,0);
        assertFalse(PlateRules.teamView(r,r.host));
        r.state=Room.State.PLAYING;
        assertTrue(PlateRules.teamView(r,r.host));assertTrue(PlateRules.teamView(r,viewer));
        assertFalse(PlateRules.teamView(r,UUID.randomUUID()));
        assertEquals(-1,PlateRules.visibleSide(r,viewer));
        var colors=List.of(NamedTextColor.RED,NamedTextColor.BLUE,NamedTextColor.GREEN,NamedTextColor.YELLOW,
                NamedTextColor.LIGHT_PURPLE,NamedTextColor.AQUA,NamedTextColor.GOLD,NamedTextColor.WHITE);
        for(int i=0;i<8;i++){
            UUID id=UUID.randomUUID();r.members.put(id,i);
            assertEquals(i,PlateRules.visibleSide(r,id));
            assertEquals(colors.get(i),PlateRules.tabName(null,"Player",i).color());
            var original=Component.text("[VIP] ",NamedTextColor.GOLD).append(Component.text("Player",NamedTextColor.WHITE));
            var colored=PlateRules.tabName(original,"Player",i);
            assertEquals("[VIP] Player",PlainTextComponentSerializer.plainText().serialize(colored));
            assertEquals(NamedTextColor.GOLD,colored.color());
            assertEquals(colors.get(i),colored.children().getFirst().color());
            assertEquals(NamedTextColor.WHITE,original.children().getFirst().color());
            r.exited.add(id);assertEquals(-1,PlateRules.visibleSide(r,id));
        }
        r.state=Room.State.RESETTING;assertFalse(PlateRules.teamView(r,viewer));
    }
}
