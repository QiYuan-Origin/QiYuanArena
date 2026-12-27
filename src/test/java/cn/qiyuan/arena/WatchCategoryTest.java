package cn.qiyuan.arena;

import java.util.*;
import java.util.stream.IntStream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WatchCategoryTest {
    @Test void unifiedSpectatorListIncludesEveryWatchableMode(){
        var config=new YamlConfiguration();
        var ordinary=new Room("a-ordinary",UUID.randomUUID(),false,config);
        ordinary.matchMode=0;ordinary.matchKey="sword";
        var special=new Room("b-special",UUID.randomUUID(),false,config);
        special.matchMode=0;special.matchKey="flash";
        var duel=new Room("c-duel",UUID.randomUUID(),false,config);
        duel.matchMode=1;duel.matchKey="sword";
        var privateRoom=new Room("d-private",UUID.randomUUID(),true,config);
        privateRoom.matchMode=-1;privateRoom.matchKey="custom";
        var blocked=new Room("e-blocked",UUID.randomUUID(),false,config);
        var result=ArenaLobby.watchableRooms(List.of(duel,blocked,special,privateRoom,ordinary),r->r!=blocked);
        assertEquals(List.of(ordinary,special,duel,privateRoom),result);
    }

    @Test void mixedPagesShrinkWhenMatchesBecomeUnavailable(){
        var config=new YamlConfiguration();
        var rooms=IntStream.range(0,48).mapToObj(n->{
            var r=new Room("match-"+(100+n),UUID.randomUUID(),false,config);
            r.matchMode=n%6-1;
            r.matchKey=n%2==0?"sword":"axe";
            r.state=Room.State.PLAYING;
            r.allowSpectators=n!=47;
            return r;
        }).toList();
        java.util.function.Predicate<Room> visible=r->r.allowSpectators&&r.state==Room.State.PLAYING;
        var live=ArenaLobby.watchableRooms(rooms,visible);
        assertEquals(45,Menus.pageItems(live,0).size());
        assertEquals(rooms.subList(45,47),Menus.pageItems(live,1));
        rooms.get(45).state=Room.State.RESETTING;
        rooms.get(46).allowSpectators=false;
        assertEquals(rooms.subList(0,45),Menus.pageItems(ArenaLobby.watchableRooms(rooms,visible),1));
        assertTrue(ArenaLobby.watchableRooms(rooms,r->false).isEmpty());
    }

    @Test void oldDefaultsUpgradeWithoutOverwritingCustomLabels()throws Exception{
        var defaults=ConfigTest.resource("menus/main.yml");
        var owner=new YamlConfiguration();
        owner.set("arena.buttons.watch.name","&b旁观对局");
        owner.set("arena.buttons.watch.lore",List.of("自定义说明"));
        owner.set("titles.arena-watch","&8正在进行的对局");
        FilesConfig.merge(owner,defaults);
        assertEquals(defaults.getString("arena.buttons.watch.name"),owner.getString("arena.buttons.watch.name"));
        assertEquals(defaults.getString("titles.arena-watch"),owner.getString("titles.arena-watch"));
        assertEquals(List.of("自定义说明"),owner.getStringList("arena.buttons.watch.lore"));
    }

    @Test void everyLegacySpectatorTargetUsesTheUnifiedMenuAndEntryIsSingle()throws Exception{
        assertEquals("arena-watch",ArenaLobby.canonicalWatchTarget("arena-watch"));
        assertEquals("arena-watch",ArenaLobby.canonicalWatchTarget("arena-watch-queue"));
        assertEquals("arena-watch",ArenaLobby.canonicalWatchTarget("arena-watch-special"));
        var menus=ConfigTest.resource("menus/main.yml");
        assertTrue(menus.getString("arena.buttons.watch.name").contains("所有对局"));
        assertFalse(menus.contains("arena.buttons.watch-queue"));
        assertFalse(menus.contains("arena.buttons.watch-special"));
        // The single entry still opens every match. Only this list has optional live filters.
        assertTrue(menus.contains("arena.buttons.watch-modes"));
        assertTrue(menus.contains("arena.buttons.watch-kakeng"));
        assertTrue(ArenaLobby.isLiveListPage("arena-watch-filtered"));
        assertTrue(menus.getString("titles.arena-watch").contains("旁观所有对局"));
    }

    @Test void reservedWatchEntryTracksTheVisibleBottomRightCorner()throws Exception{
        var file=ConfigTest.resource("menus/studio.yml");
        var menus=ConfigTest.resource("menus/main.yml");
        var pages=file.getConfigurationSection("pages");
        assertNotNull(pages.getConfigurationSection("arena-watch"));
        for(String old:List.of("arena-watch-queue","arena-watch-special")){
            assertTrue(Studio.validAction(old,pages,54));
            assertFalse(pages.contains(old));
        }
        assertTrue(Studio.validAction("arena-watch",pages,54));
        assertEquals("arena-watch-p2",Studio.pageKey("arena-watch",1));
        assertEquals("SPYGLASS",menus.getString("arena.buttons.watch.material"));
        for(String pageId:new String[]{"arena-settings-queue","arena-special"}){
            for(int rows:new int[]{5,6}){
                var order=Studio.order(pages.getConfigurationSection(pageId),54);
                Studio.alignWatchCorner(order,53,rows*9);
                assertEquals(53,order[rows*9-1]);
                assertArrayEquals(IntStream.range(0,54).toArray(),IntStream.of(order).sorted().toArray());
            }
        }

        var page=new Menus.Page(UUID.randomUUID(),"arena-special");
        page.watchSlot=53;
        var stale=new YamlConfiguration();
        stale.set("decoration",true);
        stale.set("model","minecraft:gray_stained_glass_pane");
        assertNull(Studio.pageSlotSettings(page,53,stale,true));
        stale.set("decoration",null);
        stale.set("source",11);
        stale.set("left","arena-watch");
        var nativeStyle=Studio.pageSlotSettings(page,53,stale,true);
        assertFalse(nativeStyle.contains("source"));
        assertFalse(nativeStyle.contains("left"));
    }
}
