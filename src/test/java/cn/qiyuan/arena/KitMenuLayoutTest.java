package cn.qiyuan.arena;

import java.util.*;
import java.util.stream.IntStream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KitMenuLayoutTest {
    private static final Set<Integer> TEAM_FRAME=Set.of(0,1,2,3,5,6,7,8,9,17,18,26,27,35,36,44,46,47,48,49,50,51,52,53);
    private static final Set<Integer> FRAME=Set.of(0,8,9,17,36,44,46,52,53);
    private static final Set<Integer> DUEL=Set.of(4,29,31,33,38,40,42,45,49);
    private static KitMenuLayout view(int mode,YamlConfiguration page,List<String> available,String selected,int requested){
        String id=switch(mode){
            case 0->"arena-settings-queue";
            case 1->"arena-settings-duel";
            case 2->"arena-settings-team";
            default->throw new IllegalArgumentException("Unknown layout");
        };
        return KitMenuLayout.project(new Studio.PageStyle(id,false,page,null),54,mode==0?53:-1,mode==1?49:-1,53,
                mode==1?DUEL:mode==0?Set.of(4,45,53):Set.of(4,45),
                mode==2?TEAM_FRAME:FRAME,ArenaLobby.kitIdentities(mode),available,selected,requested);
    }
    private static List<String> extras(int mode,int count){
        var kits=new ArrayList<>(ArenaLobby.choices(mode));
        kits.add("bow");
        IntStream.range(1,count).forEach(i->kits.add("extra"+i));
        return kits;
    }
    private static int physical(KitMenuLayout page,int slot){
        for(int i=0;i<page.order().length;i++)if(page.order()[i]==slot)return i;
        return -1;
    }
    private static void position(KitMenuLayout page,int logical,int raw,String kit){
        assertEquals(logical,page.order()[raw]);
        assertEquals(kit,page.entries().get(logical));
    }
    private static void assertFirstScreen(KitMenuLayout page,String expected){
        assertEquals(1,page.count());
        assertEquals(-1,page.next());
        assertEquals(-1,page.previous());
        assertEquals(54,Arrays.stream(page.order()).distinct().count());
        var visible=Arrays.stream(page.order()).mapToObj(page.entries()::get).filter(Objects::nonNull).toList();
        assertEquals(List.of(expected.split(" ")),visible);
    }

    @Test void teamCartFollowsSpearAndAnExplicitHoleIsNotFilled(){
        var page=new YamlConfiguration();
        var draft=List.of(38,1,2,3,4,5,6,7,8,9,12,11,19,24,14,15,13,17,18,10,16,23,21,20,31,0,26,
                27,28,48,30,53,32,33,34,35,36,37,25,52,40,44,42,43,49,45,46,47,39,22,41,51,29,50);
        page.set("order",draft);
        for(int n:List.of(0,3,5,44,48,50,52,53))page.set("slots."+n+".deleted",true);
        page.set("slots.22.model","minecraft:shield");
        var first=view(2,page,extras(2,1),"",0);
        assertFirstScreen(first,"axe sword mace spearmace pot neth uhc vanilla smp flash spear legacy kakeng rogue-draft cart bow");
        position(first,31,23,"legacy");
        position(first,30,24,"kakeng");
        position(first,32,28,"rogue-draft");
        position(first,25,30,"cart");
        assertEquals(0,first.order()[25]);
        assertFalse(first.entries().containsKey(0));
        position(first,28,32,"bow");
        assertFalse(first.entries().containsKey(22));
        assertEquals(draft,page.getIntegerList("order"));
    }
    @Test void duelKeepsPvpRoundsAndMapInFooterAndUsesTheFourteenthCell(){
        var page=new YamlConfiguration();
        page.set("order",List.of(38,46,2,3,4,5,6,36,33,9,13,12,14,22,19,15,20,17,18,11,21,10,24,23,16,26,52,
                27,28,35,30,51,32,43,34,8,37,1,7,39,25,41,47,0,44,45,53,48,42,31,40,50,29,49));
        for(int n:List.of(0,47))page.set("slots."+n+".deleted",true);
        for(int n:List.of(48,50)){
            page.set("slots."+n+".decoration",true);
            page.set("slots."+n+".model","minecraft:gray_stained_glass_pane");
        }
        var first=view(1,page,extras(1,1),"bow",-1);
        assertFirstScreen(first,"axe sword uhc mace spearmace pot neth vanilla smp cart flash spear bedwars bedwars-items kakeng rogue-draft legacy bow");
        position(first,28,24,"bedwars");
        position(first,30,25,"bedwars-items");
        position(first,32,28,"kakeng");
        position(first,34,29,"rogue-draft");
        position(first,25,30,"legacy");
        position(first,26,31,"bow");
        assertArrayEquals(new int[]{45,53,48,42,31,40,50,29,49},Arrays.copyOfRange(first.order(),45,54));
        var more=view(1,page,extras(1,55),"",1);
        assertEquals(46,physical(more,more.previous()));
        assertEquals(51,physical(more,more.next()));
        assertTrue(more.plain().containsAll(more.entries().keySet()));
    }
    @Test void queueDoesNotApplyRetiredSpecialModelsToSpearCartOrCustomKits(){
        var page=new YamlConfiguration();
        page.set("order",List.of(0,1,2,3,4,5,6,7,31,9,13,12,14,22,19,15,20,17,18,11,21,10,16,23,24,25,26,
                27,28,46,30,8,32,33,34,35,36,37,38,39,40,41,42,43,44,45,52,47,48,49,50,51,29,53));
        page.set("slots.23.model","minecraft:pufferfish_bucket");
        page.set("slots.24.model","minecraft:red_banner");
        var first=view(0,page,extras(0,1),"",-1);
        assertFirstScreen(first,"axe sword uhc mace spearmace pot neth vanilla smp cart spear bedwars bedwars-items kakeng bow");
        position(first,10,21,"cart");
        position(first,16,22,"spear");
        position(first,28,23,"bedwars");
        position(first,30,24,"bedwars-items");
        position(first,32,25,"kakeng");
        position(first,25,28,"bow");
        assertEquals(53,first.order()[53]);
        var full=view(0,page,extras(0,40),"",0);
        assertTrue(full.plain().containsAll(Set.of(23,24)));
    }
    @Test void monsterPickerKeepsItsOwnControlsAndExcludesUnsupportedModes()throws Exception{
        var studio=ConfigTest.resource("menus/studio.yml");
        var menu=ConfigTest.resource("menus/main.yml");
        var controls=new HashSet<>(Set.of(4,menu.getInt("pvp.entry.slot")));
        for(String id:List.of("option","edit","map","match-rounds","start","back"))
            assertTrue(controls.add(menu.getInt("arena.slots."+id)),id);
        var choices=ArenaLobby.choices(4);
        assertTrue(choices.contains("flash"));
        assertTrue(Collections.disjoint(choices,List.of("legacy","kakeng","rogue-draft","bedwars","bedwars-items")));
        var regular=choices.stream().filter(k->!Menus.specialAdminKit(k)).toList();
        var style=Studio.pageStyle(studio,"arena-settings-monsters",0,54);
        var page=KitMenuLayout.project(style,54,-1,-1,-1,controls,FRAME,
                ArenaLobby.kitIdentities(4),regular,"sword",-1);
        assertEquals(Set.of("sword","axe","uhc","mace","spearmace","pot","neth","vanilla","smp","cart","spear"),
                Set.copyOf(page.entries().values()));
        assertEquals(regular.size(),page.entries().size());
        assertTrue(Collections.disjoint(controls,page.entries().keySet()));
    }
    @Test void oldKitSlotsCannotRepublishRetiredChoicesOrReskinDynamicEntries(){
        for(int mode:List.of(1,2)){
            int slot=mode==1?23:21;
            var page=new YamlConfiguration();
            page.set("slots."+slot+".model","minecraft:nether_star");
            var kits=extras(mode,60);
            kits.addAll(List.of("hop","hoplite","hop-old"));
            var first=view(mode,page,kits,"hop",-1);
            assertEquals(0,first.index());
            assertTrue(first.plain().contains(slot));
            var seen=new HashSet<String>();
            for(int n=0;n<first.count();n++){
                var projected=view(mode,page,kits,"",n);
                for(String id:projected.entries().values())assertTrue(seen.add(id),id);
            }
            assertEquals(Set.copyOf(extras(mode,60)),seen);
        }
    }
    @Test void pagesUseVisibleCapacityAndReturnToTheSelectedKit() throws Exception {
        var file=ConfigTest.resource("menus/studio.yml");
        assertEquals(6,file.getInt("pages.arena-settings-team.rows"));
        var page=new YamlConfiguration();
        page.set("rows",5);
        page.set("order",IntStream.range(0,54).map(i->i<36?i:i<45?i+9:i-9).boxed().toList());
        var kits=extras(2,50);
        for(int rows:List.of(5,6)){
            if(rows==6){page.set("rows",6);page.set("order",null);}
            int capacity=(rows-2)*7;
            var first=view(2,page,kits,"",-1);
            assertEquals(capacity,first.capacity());
            assertEquals(-1,first.previous());
            assertEquals(rows*9-4,physical(first,first.next()));
            var seen=new HashSet<String>();
            for(int i=0;i<first.count();i++){
                var current=view(2,page,kits,"",i);
                assertEquals(54,Arrays.stream(current.order()).distinct().count());
                assertEquals(i>0,current.previous()>=0);
                assertEquals(i+1<first.count(),current.next()>=0);
                if(i>0)assertEquals(rows*9-6,physical(current,current.previous()));
                if(i+1<first.count())assertEquals(capacity,current.entries().size());
                for(var e:current.entries().entrySet()){
                    assertTrue(seen.add(e.getValue()));
                    assertFalse(Studio.border(physical(current,e.getKey()),rows*9));
                }
                String selected=current.entries().values().iterator().next();
                assertEquals(i,view(2,page,kits,selected,-1).index());
            }
            assertEquals(Set.copyOf(kits),seen);
            assertEquals(first.count()-1,view(2,page,kits,"",999).index());
        }
    }
    @Test void oneNavigationCellCanServeTwoPagesButNotAMiddlePage(){
        var page=new YamlConfiguration();
        for(int n=46;n<=53;n++)if(n!=50)page.set("slots."+n+".deleted",true);
        var two=extras(2,25);
        assertEquals(50,view(2,page,two,"",0).next());
        assertEquals(50,view(2,page,two,"",1).previous());
        assertThrows(IllegalArgumentException.class,()->view(2,page,extras(2,50),"",0));
    }

    @Test void permissionsCustomControlsAndDecorationsStayAttachedToTheirOwnSlots(){
        var page=new YamlConfiguration();
        page.set("slots.11.deleted",true);
        page.set("slots.12.decoration",true);
        page.set("slots.28.source",10);
        page.set("slots.29.left","arena-main");
        page.set("slots.15.right","layout-edit");
        var kits=extras(2,3);
        kits.remove("axe");
        kits.remove("mace");
        var view=view(2,page,kits,"",0);
        assertFalse(view.entries().containsValue("axe"));
        assertFalse(view.entries().containsValue("mace"));
        assertEquals(23,view.capacity());
        position(view,15,15,"neth");
        for(int slot:List.of(11,12,28,29))assertEquals(slot,view.order()[slot]);
        assertFalse(view.entries().containsKey(28));
        assertFalse(view.entries().containsKey(29));
        assertEquals("uhc",view.entries().get(view.order()[13]));
    }

    @Test void duelSendStaysInLastVisibleSlotThroughStudioAndPagination()throws Exception{
        var config=ConfigTest.resource("menus/main.yml");
        config.set("arena.slots.start",48); // Old owner config puts generic start on a Studio decoration.
        int control=ArenaLobby.DUEL_SEND_SOURCE,position=config.getInt("arena.slots.duel-send");
        assertNotEquals(config.getInt("arena.slots.start"),control);
        var studio=ConfigTest.resource("menus/studio.yml");
        for(boolean published:List.of(true,false))for(int rows:List.of(6,5)){
            var page=published?studio.getConfigurationSection("pages.arena-settings-duel"):new YamlConfiguration();
            page.set("rows",rows);
            var style=new Studio.PageStyle("arena-settings-duel",false,page,null);
            for(int index:List.of(0,1,2)){
                var projected=KitMenuLayout.project(style,54,-1,control,position,DUEL,FRAME,
                        ArenaLobby.kitIdentities(1),extras(1,55),"",index);
                assertEquals(rows*9-1,physical(projected,control));
                for(var click:org.bukkit.event.inventory.ClickType.values()){
                    boolean submit=click==org.bukkit.event.inventory.ClickType.LEFT||click==org.bukkit.event.inventory.ClickType.RIGHT;
                    for(int raw=-1;raw<=rows*9;raw++)
                        assertEquals(submit&&raw==rows*9-1,ArenaLobby.duelSendClick(click,raw,projected.order()));
                }
                assertNotEquals(control,projected.previous());
                assertNotEquals(control,projected.next());
                assertFalse(projected.entries().containsKey(control));
                assertEquals(54,Arrays.stream(projected.order()).distinct().count());
            }
        }
    }
}
