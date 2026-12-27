package cn.qiyuan.arena;

import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BlockVector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BedWarsLivesTest {
    private final UUID red=UUID.randomUUID(),blue=UUID.randomUUID();

    private Room playing(String kit,int mode){
        Room room=new Room("bed-test",red,false,new YamlConfiguration());
        room.matchMode=mode;room.matchKey=kit;room.map="bd01";
        room.state=Room.State.PLAYING;room.round=1;
        room.members.put(red,0);room.members.put(blue,1);
        room.startLife(red,1000,2);room.startLife(blue,1000,2);
        room.startResults();
        return room;
    }

    private void die(Room room,UUID id){
        assertTrue(Games.commitDeath(room,id,Games.bedRespawn(room,id),3));
    }

    @Test void deathSnapshotSurvivesBreakBeforeCommitAndOnlyGrantsOneLife(){
        for(String kit:new String[]{BedWars.KIT,BedWars.ITEMS}){
            Room room=playing(kit,0);
            boolean eligible=Games.bedRespawn(room,red);
            assertTrue(eligible);
            room.brokenBeds.add(0);
            assertTrue(Games.commitDeath(room,red,eligible,3));
            assertFalse(Games.commitDeath(room,red,eligible,10));
            assertEquals(Map.of(red,3),room.respawns);
            assertEquals(Set.of(0,1),Games.remainingTeams(room));
            assertFalse(room.protection.containsKey(red));
            assertFalse(room.alive.contains(red));
            assertTrue(room.points.isEmpty());
            assertEquals(room.members,room.pendingResults);
            room.roundStats.put(red,new RoundBriefing.Stats(0,0,0));
            room.startLife(red,5000,2);
            assertFalse(room.roundStats.containsKey(red));
            assertTrue(room.respawns.isEmpty());
            assertEquals(7000L,room.protection.get(red));
            assertFalse(Games.bedRespawn(room,red));
            die(room,red);
            assertTrue(room.respawns.isEmpty());
            assertEquals(OptionalInt.of(1),Rules.soleTeam(Games.remainingTeams(room)));
        }
    }

    @Test void simultaneousDeathsDependOnBothBedsAndNeverOnCommitOrder(){
        for(int broken=0;broken<4;broken++)for(boolean redFirst:new boolean[]{true,false}){
            Room room=playing(BedWars.ITEMS,1);
            if((broken&1)>0)room.brokenBeds.add(0);
            if((broken&2)>0)room.brokenBeds.add(1);
            die(room,redFirst?red:blue);
            die(room,redFirst?blue:red);
            assertTrue(room.alive.isEmpty());
            Set<Integer> expected=switch(broken){
                case 0 -> Set.of(0,1);
                case 1 -> Set.of(1);
                case 2 -> Set.of(0);
                default -> Set.of();
            };
            assertEquals(expected,Games.remainingTeams(room));
            assertEquals(expected.size(),room.respawns.size());
            if(broken==3)assertFalse(Games.matchComplete(room,OptionalInt.empty()));
        }
    }

    @Test void queuedLifeSurvivesBedLossButNotForfeit(){
        Room room=playing(BedWars.KIT,1);
        die(room,red);
        room.brokenBeds.add(0);
        assertEquals(Set.of(0,1),Games.remainingTeams(room));
        room.members.remove(red);
        assertEquals(Set.of(1),Games.remainingTeams(room));
        room.removeLife(red);
        assertFalse(room.respawns.containsKey(red));
        assertFalse(Games.bedRespawn(room,red));
        assertFalse(Games.bedRespawn(room,UUID.randomUUID()));
        assertEquals(OptionalInt.of(1),Rules.soleTeam(room.members.values()));
    }

    @Test void roundResetClearsBedsConstructionAndPendingLivesButKeepsMatchLedger(){
        Room room=playing(BedWars.KIT,0);
        die(room,blue);
        room.brokenBeds.add(1);
        room.bedBlocks.add(new BlockVector(0,64,3));
        room.wins.put(0,1);
        room.state=Room.State.RESETTING;
        assertFalse(Games.commitDeath(room,red,true,3));
        room.resetRoundLives();
        assertTrue(room.brokenBeds.isEmpty());
        assertTrue(room.bedBlocks.isEmpty());
        assertTrue(room.alive.isEmpty());
        assertTrue(room.respawns.isEmpty());
        assertTrue(room.protection.isEmpty());
        assertEquals(Map.of(0,1),room.wins);
        assertEquals(room.members,room.pendingResults);
        room.state=Room.State.PLAYING;
        room.startLife(blue,7000,2);
        assertTrue(Games.bedRespawn(room,blue));
    }

    @Test void regularEliminationAndScoreKeepTheirOwnRules(){
        Room room=playing("sword",0);
        room.map="m01";
        assertFalse(Games.bedRespawn(room,red));
        assertTrue(Games.commitDeath(room,red,true,3));
        assertTrue(room.respawns.isEmpty());
        assertEquals(Set.of(1),Games.remainingTeams(room));
        room.mode=Room.Mode.SCORE;
        die(room,blue);
        assertEquals(Map.of(blue,3),room.respawns);
    }
}
