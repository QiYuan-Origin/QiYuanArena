package cn.qiyuan.arena;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverworldMapTest {
    @Test void validatesAllSupportedWorldTokens(){
        for(int size:List.of(64,128,256,512))for(String biome:OverworldMap.biomes()){
            var map=new OverworldMap(size,biome);
            assertEquals(map,OverworldMap.parse(map.id()));
            assertEquals(size>=256,map.adminOnly());
            assertEquals(size<256,map.allowed(null));
        }
        for(String invalid:List.of("ow-16-plains","ow-512-nether_wastes","ow-64-the_end","ow-64-the_void",
                "ow-064-plains","ow-64-MINECRAFT:PLAINS","ow-128-invalid","../ow-128-plains","r02"))assertNull(OverworldMap.parse(invalid));
    }
    @Test void buildsExactlyTheSelectedSquareThroughNativeWorldHeight(){
        for(int size:List.of(64,128,256,512)){
            var bounds=new OverworldMap(size,"plains").bounds(-64,320);
            assertTrue(bounds.square());
            assertTrue(bounds.editable(-size/2,-64,size/2-1));
            assertTrue(bounds.editable(size/2-1,319,-size/2));
            assertFalse(bounds.editable(size/2,0,0));
            assertFalse(bounds.editable(0,0,-size/2-1));
            assertFalse(bounds.editable(0,320,0));
            assertFalse(bounds.editable(0,-65,0));
        }
    }
    @Test void allocatesDeterministicDistinctSpawnsToAsymmetricSquadsAndFfa(){
        var map=new OverworldMap(64,"plains");
        var roster=new LinkedHashMap<UUID,Integer>();
        roster.put(new UUID(0,0),0);
        for(int member=1;member<=64;member++)roster.put(new UUID(0,member),1);
        var plan=map.plan(roster,2);
        assertEquals(roster.size(),plan.size());
        assertEquals(plan, map.plan(roster,2));
        assertEquals(plan.size(),plan.stream().map(OverworldMap.Spawn::cell).distinct().count());
        assertEquals(16,plan.getFirst().cell().x());
        assertEquals(-16,plan.get(1).cell().x());
        for(var spawn:plan){
            assertTrue(map.bounds(-64,320).horizontal(spawn.cell().x()+.5,spawn.cell().z()+.5));
            assertEquals(roster.get(spawn.member()),spawn.team());
        }
        roster.clear();
        for(int team=0;team<8;team++)roster.put(new UUID(0,team),team);
        var ffa=map.plan(roster,8);
        assertEquals(8,ffa.stream().map(OverworldMap.Spawn::cell).distinct().count());
    }
}
