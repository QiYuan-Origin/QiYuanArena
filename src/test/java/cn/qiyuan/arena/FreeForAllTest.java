package cn.qiyuan.arena;

import java.util.*;
import java.util.stream.IntStream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FreeForAllTest {
    @Test void independentSidesPreserveManualSplitAndIgnoreFriendlyTeamControls(){
        for(int n=2;n<=8;n++){
            var ids=IntStream.range(0,n).mapToObj(i->new UUID(12,i)).toList();
            var original=PartySplit.initial(ids).move(ids.getLast());
            var split=original.toggleFfa();
            split.validate(ids.getFirst(),ids,8);
            assertSame(split,split.randomize());assertSame(split,split.move(ids.getLast()));
            assertEquals(n,split.teams());assertEquals(1,split.largest());
            assertTrue(split.ready());assertEquals(original,split.toggleFfa());
            for(int i=0;i<n;i++){
                assertEquals(i,split.side(ids.get(i)));
                assertEquals(1,split.size(i));assertEquals(0,split.spawnOffset(ids.get(i)));
            }
            assertThrows(IllegalArgumentException.class,()->split.validate(ids.getLast(),ids,8));
            assertThrows(IllegalArgumentException.class,()->split.validate(ids.getFirst(),ids.reversed(),8));
        }
    }
    @Test void allPublishedArenaAnchorsYieldDistinctInwardFacingSpawns()throws Exception{
        var maps=ConfigTest.resource("maps.yml").getConfigurationSection("maps");
        int checked=0;
        for(String key:maps.getKeys(false)){
            var map=maps.getConfigurationSection(key);
            if(!map.getBoolean("published"))continue;
            var a=map.getDoubleList("published-spawns.0");var b=map.getDoubleList("published-spawns.1");
            var spectator=map.getDoubleList("published-spectator");
            double x=(a.get(0)+b.get(0))/2,z=(a.get(2)+b.get(2))/2;
            for(int n=2;n<=8;n++){
                var points=new HashMap<>(Map.of(-1,spectator,0,a,1,b));
                FreeForAll.expand(points,n);
                assertSame(spectator,points.get(-1));assertEquals(n+1,points.size());
                if(n==2){assertEquals(a,points.get(0));assertEquals(b,points.get(1));}
                for(int i=0;i<n;i++){
                    var p=points.get(i);assertTrue(Maps.point(p));
                    double yaw=Math.toRadians(p.get(3));
                    assertTrue((x-p.get(0))*-Math.sin(yaw)+(z-p.get(2))*Math.cos(yaw)>0,key);
                    for(int j=0;j<i;j++){
                        var q=points.get(j);
                        assertTrue(Math.hypot(p.get(0)-q.get(0),p.get(2)-q.get(2))>=2,key);
                    }
                }
                checked++;
            }
        }
        assertEquals(139*7,checked);
    }
    @Test void leaversDoNotRenumberSurvivorsOrReceiveADuplicateLoss(){
        var ids=IntStream.range(0,5).mapToObj(i->new UUID(72,i)).toList();
        var r=new Room("match",ids.getFirst(),true,new YamlConfiguration());
        r.matchMode=2;r.partySplit=PartySplit.initial(ids).toggleFfa();r.teams=5;r.teamSize=1;r.round=1;
        ids.forEach(id->r.members.put(id,r.partySplit.side(id)));
        r.startResults();
        for(int i:new int[]{0,2,3}){
            var leaver=ids.get(i);
            assertEquals(i,r.members.remove(leaver));assertEquals(i,r.pendingResults.remove(leaver));
        }
        assertTrue(Rules.soleTeam(r.members.values()).isEmpty());
        assertEquals(4,r.partySplit.side(ids.getLast()));
        r.round++;r.startResults();
        var results=new HashMap<UUID,String>();
        r.finishResults(OptionalInt.of(4),results::put);
        assertEquals(Map.of(ids.get(1),"losses",ids.get(4),"wins"),results);
    }
    @Test void invalidAnchorsRejectCrowding(){
        var p=List.of(.5,80D,.5,0D,0D);
        assertThrows(IllegalArgumentException.class,()->FreeForAll.expand(new HashMap<>(Map.of(0,p,1,p)),8));
        assertThrows(IllegalArgumentException.class,()->FreeForAll.expand(new HashMap<>(Map.of(0,p)),2));
    }
    @Test void lastSurvivorWinsOnceAndNoCareerCombatIsRecorded(){
        var ids=IntStream.range(0,8).mapToObj(i->new UUID(5,i)).toList();
        var r=new Room("match",ids.getFirst(),true,new YamlConfiguration());
        r.matchMode=2;r.partySplit=PartySplit.initial(ids).toggleFfa();r.teams=8;r.teamSize=1;r.round=1;
        for(var id:ids)r.members.put(id,r.partySplit.side(id));
        assertEquals(8,r.capacity());assertTrue(r.ffa());assertFalse(r.countsCareerCombat());
        r.startResults();r.round++;r.startResults();
        assertTrue(Rules.soleTeam(r.members.values()).isEmpty());
        assertTrue(Rules.soleTeam(List.of()).isEmpty());
        var winner=Rules.soleTeam(List.of(6));
        r.roundFighters=List.of(new RoundBriefing.Fighter(ids.get(6),6,"Player6",net.kyori.adventure.text.Component.empty(),false,false));
        assertEquals("Player6",FreeForAll.winner(r,winner.orElseThrow()));
        var results=new HashMap<UUID,String>();
        r.finishResults(winner,results::put);
        assertEquals("wins",results.get(ids.get(6)));
        assertEquals(7,Collections.frequency(results.values(),"losses"));
        r.finishResults(winner,(id,value)->fail("duplicate result"));
    }
}
