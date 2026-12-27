package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MonsterTeamsTest {
    @Test void monsterSpawnSearchStaysAtHomeAndUsesNearestCellsFirst(){
        var cells=FlashMonsterWave.spawnCells();
        assertEquals(new FlashMonsterWave.Offset(0,0),cells.getFirst());
        assertEquals(cells.size(),new HashSet<>(cells).size());
        var home=new org.bukkit.Location(null,12.5,73,-5.5);
        var away=new org.bukkit.Location(null,12.5,73,4.5);
        int last=-1;
        for(var cell:cells){
            int d=cell.x()*cell.x()+cell.z()*cell.z();
            assertTrue(d>=last&&d<=36);
            last=d;
        }
        assertTrue(FlashMonsterWave.ownSide(12.5,-5.5,home,away));
        assertTrue(FlashMonsterWave.ownSide(12.5,4.5,away,home));
        assertFalse(FlashMonsterWave.ownSide(12.5,-.5,home,away));
        assertFalse(FlashMonsterWave.ownSide(12.5,1,home,away));
    }
    @Test void generatedMonsterMatchHasAnOppositeBaseWithOnlyOneHuman(){
        for(int size:List.of(64,128,256,512)){
            var map=new OverworldMap(size,"plains");
            var plan=map.plan(Map.of(UUID.randomUUID(),0),2);
            assertEquals(1,plan.size());
            assertEquals(plan.getFirst().cell(),map.teamAnchor(0,2));
            assertEquals(new OverworldMap.Cell(-size/4,0),map.teamAnchor(1,2));
        }
    }
    @Test void ownMonsterCanFinishAfterLastPlayerFalls(){
        assertEquals(-2,FlashMonsterWave.result(0,1,1));
        assertEquals(0,FlashMonsterWave.result(0,1,0));
        assertEquals(0,FlashMonsterWave.result(1,0,0));
        assertEquals(1,FlashMonsterWave.result(0,0,1));
        assertEquals(-1,FlashMonsterWave.result(0,0,0));
    }

    @Test void damageRequiresOppositeTeams(){
        for(int source=-1;source<=1;source++)for(int victim=-1;victim<=1;victim++)
            assertEquals(source>=0&&victim>=0&&source!=victim,FlashMonsterWave.enemies(source,victim));
    }

    @Test void capKeepsBothSidesInPlay(){
        int[] active={0,0};
        for(int n=0;n<48;n++){
            int team=FlashMonsterWave.nextSide(1,100,100,active[0],active[1],48);
            active[team]++;
            assertTrue(Math.abs(active[0]-active[1])<=1);
        }
        assertEquals(-1,FlashMonsterWave.nextSide(0,2,3,24,24,48));
        assertEquals(1,FlashMonsterWave.nextSide(0,2,3,24,23,48));
        assertEquals(0,FlashMonsterWave.nextSide(1,1,0,24,1,48));
        assertEquals(1,FlashMonsterWave.nextSide(0,0,3,0,100,0));
    }

    @Test void monstersAreNotHumanSlotsAndEmptyOpponentIsRejected(){
        UUID captain=UUID.randomUUID();
        Room room=new Room("teams",captain,true,new YamlConfiguration());
        room.members.put(captain,0);
        room.matchMode=4;
        room.matchKey="sword";
        room.teamSize=1;
        var plan=new FlashMonsterPlan(Map.of(),0);
        plan=plan.withSide(true,plan.side(true).withCount(EntityType.ZOMBIE,8).withFlash(false));
        room.monsters=plan;
        assertThrows(IllegalArgumentException.class,()->new MatchFlow(null).validate(room));
        room.monsters=plan.withSide(false,plan.side(false).withCount(EntityType.SKELETON,5));
        assertEquals(0,room.teamCapacity(1));
        assertEquals(1,room.capacity());
        assertEquals(1,room.teamCapacity(0));
        assertEquals(9,Hud.displayCapacity(room,0));
        assertEquals(5,Hud.displayCapacity(room,1));
    }

    @Test void groupedPlayersAndTheirAlliedMonstersAreCountedSeparately(){
        UUID captain=UUID.randomUUID();
        Room room=new Room("team",captain,true,new YamlConfiguration());
        room.matchMode=4;
        room.teamSize=2;
        room.members.put(captain,0);
        room.members.put(UUID.randomUUID(),0);
        var plan=new FlashMonsterPlan(Map.of(),0)
                .withSide(true,new FlashMonsterPlan.Side(Map.of(EntityType.ZOMBIE,2),0,false))
                .withSide(false,new FlashMonsterPlan.Side(Map.of(EntityType.SKELETON,3),0,true));
        room.monsters=plan;
        assertEquals(2,room.capacity());
        assertEquals(2,room.teamCapacity(0));
        assertEquals(0,room.teamCapacity(1));
        assertEquals(4,Hud.displayCapacity(room,0));
        assertEquals(3,Hud.displayCapacity(room,1));
        assertEquals("红队",Hud.sidebarTeam(room,0));
        assertEquals("蓝队",Hud.sidebarTeam(room,1));
        assertEquals("闪光怪物",FreeForAll.winner(room,1));
        room.monsters=plan.withSide(false,plan.enemy().withFlash(false));
        assertEquals("普通怪物",FreeForAll.winner(room,1));
    }

    @Test void playerOnlySideNeedsNoAlliedMonsters(){
        UUID captain=UUID.randomUUID();
        Room room=new Room("team",captain,true,new YamlConfiguration());
        room.matchMode=4;
        room.teamSize=2;
        room.members.put(captain,0);
        room.members.put(UUID.randomUUID(),0);
        room.monsters=new FlashMonsterPlan(Map.of(EntityType.ZOMBIE,2),0);
        assertEquals(2,room.capacity());
        assertEquals(2,room.displayCapacity(0));
        assertEquals(2,room.displayCapacity(1));
    }
}
