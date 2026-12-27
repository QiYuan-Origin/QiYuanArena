package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PartyCapacityTest {
    @Test void waitingIconsNeverOverlapMapOrBottomRow(){
        for(boolean ffa:new boolean[]{false,true}){
            var slots=new HashSet<Integer>();
            for(int team=0;team<(ffa?8:2);team++)for(int i=0;i<(ffa?1:8);i++){
                int slot=ArenaLobby.waitingMemberSlot(ffa,team,i);
                assertTrue(slot>=9&&slot<45&&slot!=22);
                assertTrue(slots.add(slot));
            }
        }
    }

    @Test void ffaUsesOneTeamAndOneCapacitySlotPerPartyMember(){
        for(int count=2;count<=8;count++){
            List<UUID> roster=java.util.stream.IntStream.range(0,count)
                    .mapToObj(index->UUID.randomUUID()).toList();
            PartySplit split=PartySplit.initial(roster).toggleFfa();
            Room room=new Room("ffa",roster.getFirst(),true,new YamlConfiguration());
            room.matchMode=2;
            room.partySplit=split;
            room.teams=split.teams();
            room.teamSize=1;
            for(UUID id:roster)room.members.put(id,split.side(id));

            assertTrue(room.ffa());
            assertEquals(count,room.teams);
            assertEquals(count,room.capacity());
            assertTrue(split.matches(room.members));
            for(int team=0;team<count;team++)assertEquals(1,room.teamCapacity(team));
            assertEquals("FFA 自由混战 · sword",setMatchTitle(room));
        }
    }

    @Test void ffaExpansionDerivesAllSpawnPointsFromTheTwoPublishedAnchors(){
        Map<Integer,List<Double>> points=new HashMap<>();
        points.put(-1,List.of(0.5D,70D,4.5D,0D,0D));
        points.put(0,List.of(0.5D,64D,0.5D,0D,0D));
        points.put(1,List.of(0.5D,64D,8.5D,180D,0D));

        FreeForAll.expand(points,8);

        assertEquals(Set.of(-1,0,1,2,3,4,5,6,7),points.keySet());
        var positions=java.util.stream.IntStream.range(0,8)
                .mapToObj(team->points.get(team)).toList();
        for(int first=0;first<positions.size();first++)for(int second=first+1;second<positions.size();second++){
            double dx=positions.get(first).get(0)-positions.get(second).get(0);
            double dz=positions.get(first).get(2)-positions.get(second).get(2);
            assertTrue(Math.hypot(dx,dz)>=2D);
        }
    }

    private static String setMatchTitle(Room room){
        room.matchTitle="sword";
        return room.modeName();
    }
}
