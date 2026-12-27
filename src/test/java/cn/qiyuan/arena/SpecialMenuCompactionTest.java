package cn.qiyuan.arena;

import java.util.*;
import java.util.stream.IntStream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpecialMenuCompactionTest {
    private static final List<String> PAGES=List.of("arena-special","arena-watch-modes");

    @Test void existingAndNewMenusPackEveryPermissionCombinationWithoutRebindingSlots() throws Exception {
        var defaults=ConfigTest.resource("menus/main.yml");
        var sources=List.of(10,defaults.getInt("arena.legacy-slot"),defaults.getInt("arena.rogue-slot"));
        assertEquals(List.of(10,12,13),sources);
        var shipped=ConfigTest.resource("menus/studio.yml");
        var older=new YamlConfiguration();
        for(String id:PAGES){
            older.set("pages."+id+".size",54);
            older.set("pages."+id+".slots.11.name","神器");
            older.set("pages."+id+".slots.12.name","原有 1.8");
            older.set("pages."+id+".slots.13.sound","kit");
        }
        FilesConfig.removeRetiredStudio(older);
        for(var studio:List.of(shipped,older))for(String id:PAGES){
            var style=Studio.pageStyle(studio,id,0,54);
            for(int mask=0;mask<8;mask++){
                var actions=new LinkedHashSet<>(Set.of(8,45,53));
                var expected=new ArrayList<Integer>();
                for(int k=0;k<sources.size();k++)if((mask&(1<<k))!=0){
                    actions.add(sources.get(k));
                    expected.add(sources.get(k));
                }
                var order=Studio.order(style.field("order"),54);
                Studio.compactSelectorRows(style,order,54,actions,Set.of());
                assertEquals(expected,Arrays.stream(order,10,10+expected.size()).boxed().toList());
                for(int i=10+expected.size();i<14;i++)assertFalse(actions.contains(order[i]));
                assertEquals(54,Arrays.stream(order).distinct().count());
                for(int fixed:List.of(4,8,45,53))assertEquals(fixed,order[fixed]);
                var before=order.clone();
                Studio.compactSelectorRows(style,order,54,actions,Set.of());
                assertArrayEquals(before,order);
            }
        }
    }

    @Test void reorderedStudioKeepsClickSourcesAndOwnersReservedCells(){
        var studio=new YamlConfiguration();
        String path="pages.arena-special.";
        studio.set(path+"size",54);
        var draft=new ArrayList<>(IntStream.range(0,54).boxed().toList());
        Collections.swap(draft,10,13);
        studio.set(path+"order",draft);
        studio.set(path+"slots.13.right","slot:12");
        studio.set(path+"slots.12.name","原有 1.8");
        var style=Studio.pageStyle(studio,"arena-special",0,54);
        var active=Set.of(10,12,13,45);
        var order=Studio.order(style.field("order"),54);
        Studio.compactSelectorRows(style,order,54,active,Set.of());
        assertArrayEquals(new int[]{13,12,10,11},Arrays.copyOfRange(order,10,14));
        assertEquals("slot:12",style.slot(order[10]).getString("right"));
        assertEquals("原有 1.8",style.slot(order[11]).getString("name"));
        assertEquals(draft,studio.getIntegerList(path+"order"));
        for(var override:List.of(Map.of("decoration",true,"model","minecraft:paper"),Map.of("deleted",true),Map.of("source",12))){
            studio.set(path+"slots.11",null);
            studio.createSection(path+"slots.11",override);
            FilesConfig.removeRetiredStudio(studio);
            order=Studio.order(style.field("order"),54);
            Studio.compactSelectorRows(style,order,54,active,Set.of());
            assertEquals(draft,Arrays.stream(order).boxed().toList());
        }
    }

    @Test void personalLayoutUsesTheVacantCellsAndKeepsLegacyAndFlashActions() throws Exception {
        var menu=ConfigTest.resource("menus/layouts.yml");
        var studio=ConfigTest.resource("menus/studio.yml");
        for(boolean old:List.of(false,true)){
            if(old){
                var order=studio.getIntegerList("pages.layout-choose.order");
                order.subList(30,33).clear();
                order.addAll(30,List.of(21,22,23));
                studio.set("pages.layout-choose.order",order);
                studio.set("pages.layout-choose.slots.21.model","minecraft:pufferfish_bucket");
                FilesConfig.removeRetiredStudio(studio);
            }
            var page=new Menus.Page(UUID.randomUUID(),"layout-choose");
            var style=Studio.pageStyle(studio,page.studioId,0,54);
            var slots=Loadouts.selectorSlots(page,menu,style);
            var actions=new HashSet<>(slots.values());
            actions.add(49);
            Studio.compactSelectorRows(style,page.order,54,actions,Set.of());
            assertEquals(slots.get("legacy").intValue(),page.order[25]);
            assertEquals(slots.get("kakeng").intValue(),page.order[29]);
            assertEquals(slots.get("flash").intValue(),page.order[30]);
            assertEquals("minecraft:red_banner",style.slot(page.order[30]).getString("model"));
            assertEquals(49,page.order[49]);
            actions.remove(slots.get("kakeng"));
            Studio.compactSelectorRows(style,page.order,54,actions,Set.of());
            assertEquals(slots.get("flash").intValue(),page.order[29]);
        }
    }
}
