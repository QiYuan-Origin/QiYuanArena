package cn.qiyuan.arena;

import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PartySplitTest {
    private static List<UUID> party(int people){
        return IntStream.range(0,people).mapToObj(i->new UUID(0,i+1)).toList();
    }
    @Test void randomTeamsStayBalancedAndAllowManualAdjustments(){
        for(int count=2;count<=8;count++){
            var roster=party(count);
            var split=PartySplit.initial(roster);
            for(int round=0;round<20;round++){
                var next=split.randomize();
                assertNotEquals(next,split);
                assertEquals(roster,next.roster());
                assertTrue(next.ready());
                assertTrue(Math.abs(next.size(0)-next.size(1))<=1);
                assertEquals(next,next.move(roster.getLast()).move(roster.getLast()));
                split=next;
            }
        }
    }
    @Test void emptySidesAndChangedRostersAreRejected(){
        var ids=party(2);var captain=ids.getFirst();
        var split=PartySplit.initial(ids);
        assertThrows(IllegalArgumentException.class,()->split.move(captain).validate(captain,ids,8));
        assertThrows(IllegalArgumentException.class,()->split.move(ids.getLast()).validate(captain,ids,8));
        assertThrows(IllegalArgumentException.class,()->split.validate(ids.getLast(),ids,8));
        assertThrows(IllegalArgumentException.class,()->split.validate(captain,party(3),8));
        assertThrows(IllegalArgumentException.class,()->split.validate(captain,List.of(captain,UUID.randomUUID()),8));
        assertThrows(IllegalArgumentException.class,()->split.validate(captain,ids,1));
        assertThrows(IllegalArgumentException.class,()->PartySplit.initial(List.of(captain,captain)));
    }
    @Test void privateMatchSupportsOneVersusThreeWithoutWaitingForOtherPlayers()throws Exception{
        var ids=party(4); var split=PartySplit.initial(ids).move(ids.get(2));
        split.validate(ids.getFirst(),ids,8);
        var r=new Room("test",ids.getFirst(),true,ConfigTest.resource("config.yml"));
        r.matchMode=2;r.matchKey="sword";r.partySplit=split;r.teamSize=split.largest();
        for(UUID id:ids)r.members.put(id,split.side(id));
        assertTrue(split.matches(r.members));
        assertEquals(4,r.capacity());
        assertEquals(1,r.teamCapacity(0)); assertEquals(3,r.teamCapacity(1));
        assertEquals(List.of(0.0,-2.0,0.0,2.0),ids.stream().map(split::spawnOffset).toList());
        assertFalse(MatchFlow.accepts(r,2,"sword"));
        r.members.remove(ids.getLast());assertFalse(split.matches(r.members));
        assertEquals(4,r.capacity());
    }
    @Test void everyKitIsSelectableAndFitsTheLiveStudioOrder()throws Exception{
        var config=ConfigTest.resource("menus/studio.yml").getConfigurationSection("pages.arena-settings-team");
        var positions=Arrays.stream(Studio.order(config,54)).limit(9L*config.getInt("rows",6)).boxed().toList();
        var seen=new HashSet<Integer>();
        var choices=ArenaLobby.choices(2);
        assertEquals(15,choices.size());
        assertFalse(choices.stream().anyMatch(Loadouts::retired));
        assertTrue(choices.containsAll(List.of("kakeng","rogue-draft")));
        assertFalse(choices.contains("team"));
        assertFalse(MatchFlow.supports(2,"team"));
        for(String kit:choices){
            int slot=ArenaLobby.partyKitSlot(kit);
            assertTrue(seen.add(slot));
            assertTrue(positions.contains(slot),kit);
            assertFalse(config.getBoolean("slots."+slot+".deleted"),kit);
            assertFalse(config.getBoolean("slots."+slot+".decoration"),kit);
            assertTrue(MatchFlow.supports(2,kit));
        }
        for(String id:FlashRules.LOADOUTS)assertTrue(MatchFlow.supports(2,Loadouts.flashKey(id)));
        assertFalse(MatchFlow.supports(2,"invalid"));
    }
    @Test void teamFrameRetainsSpacingWithoutRetiredControls()throws Exception{
        var studio=ConfigTest.resource("menus/studio.yml");
        var menus=ConfigTest.resource("menus/main.yml");
        var page=studio.getConfigurationSection("pages.arena-settings-team");
        var order=Studio.order(page,54);
        var occupied=new HashSet<>(menus.getIntegerList("arena.team-frame"));
        for(String id:ArenaLobby.choices(2))assertTrue(occupied.add(ArenaLobby.partyKitSlot(id)));
        for(int logical:List.of(4,45))assertTrue(occupied.add(logical));
        assertEquals(20,ArenaLobby.partyKitSlot("spear"));
        assertFalse(occupied.contains(22)); // Retired second Kit picker
        assertEquals(6,page.getInt("rows"));
        assertEquals(54,Arrays.stream(order).distinct().count());
        assertTrue(page.getBoolean("slots."+order[0]+".decoration"));
        assertEquals(4,order[4]);
        for(String id:ArenaLobby.choices(2)){
            int slot=ArenaLobby.partyKitSlot(id);
            assertFalse(page.getBoolean("slots."+slot+".deleted"),id);
            assertFalse(page.getBoolean("slots."+slot+".decoration"),id);
        }
        assertEquals(45,order[36]);
    }
    @Test void archivedSecondPageRemainsReadableForExistingDrafts()throws Exception{
        var studio=ConfigTest.resource("menus/studio.yml");
        var menus=ConfigTest.resource("menus/main.yml");
        var picker=Studio.order(studio.getConfigurationSection("pages.arena-team-kits"),36);
        var second=new HashSet<>(menus.getIntegerList("arena.team-picker-frame"));
        assertTrue(second.add(27));
        // The archived page keeps its original separator at logical slot 20.
        for(String id:Loadouts.KITS)if(!id.equals("spear")&&!LegacyKits.contains(id)&&!BedWars.kit(id)&&!Loadouts.fixedMatch(id))assertTrue(second.add(id.equals("team")?22:ArenaLobby.partyKitSlot(id)));
        assertEquals(35,second.size());
        assertFalse(second.contains(21)); // Retired Kit, never inherit the old Studio icon.
        assertEquals(20,picker[22]); // central separator
    }
    @Test void migrateOnlyTheKnownBrokenTeamLayout()throws Exception{
        var config=ConfigTest.resource("menus/studio.yml");
        var page=config.getConfigurationSection("pages.arena-settings-team");
        var expected=java.util.stream.IntStream.range(0,54).map(i->i<36?i:i<45?i+9:i-9).boxed().toList();
        page.set("rows",5);
        page.set("slots",null);
        var picker=config.getIntegerList("pages.arena-team-kits.order");
        config.set("pages.arena-team-kits",null);
        var legacy=new ArrayList<>(List.of(38,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,0,21,22,23,24,25,26,
            27,28,48,30,53,32,33,34,35,45,46,47,52,31,50,51,29,49,36,37,20,39,40,41,42,43,44));
        for(int n:List.of(0,3,5,48,50,52,53))page.set("slots."+n+".deleted",true);
        page.set("slots.49.model","minecraft:lime_stained_glass_pane");
        page.set("slots.21.name","own");
        Collections.swap(legacy,11,12);
        page.set("order",legacy);
        Studio.migrateTeamMenus(config);
        assertEquals(legacy,page.getIntegerList("order"));
        assertTrue(page.getBoolean("slots.3.deleted"));
        Collections.swap(legacy,11,12);
        page.set("order",legacy);
        Studio.migrateTeamMenus(config);
        assertEquals(expected,page.getIntegerList("order"));
        assertEquals(picker,config.getIntegerList("pages.arena-team-kits.order"));
        assertFalse(page.contains("slots.3"));
        assertFalse(page.contains("slots.49"));
        assertEquals("own",page.getString("slots.21.name"));
        page.set("slots.3.deleted",true);
        Studio.migrateTeamMenus(config);
        assertTrue(page.getBoolean("slots.3.deleted"));
    }
}
