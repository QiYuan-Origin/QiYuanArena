package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MonsterBattleTest {
    private static Room battle(){
        UUID player=UUID.randomUUID();
        var room=new Room(UUID.randomUUID().toString(),player,true,new YamlConfiguration());
        room.members.put(player,0);
        room.monsters=new FlashMonsterPlan(Map.of(EntityType.ZOMBIE,1),0);
        return room;
    }
    @Test void spectatingHumansDoNotCountAndRoomsRemainIndependent(){
        Room first=battle(),second=battle();
        UUID opponent=UUID.randomUUID(),ally=first.members.keySet().iterator().next();
        first.members.put(opponent,1);
        assertEquals(0,FlashMonsterWave.memberSide(first.members,first.exited,ally));
        assertEquals(1,FlashMonsterWave.memberSide(first.members,first.exited,opponent));
        assertEquals(-1,FlashMonsterWave.memberSide(second.members,second.exited,opponent));
        assertEquals(-2,FlashMonsterWave.battleResult(first,1,1));
        first.alive.add(opponent);
        assertEquals(-2,FlashMonsterWave.battleResult(first,1,0));
        assertEquals(1,FlashMonsterWave.battleResult(first,0,0));
        assertEquals(0,FlashMonsterWave.battleResult(second,1,0));
        first.exited.add(opponent);
        assertEquals(-1,FlashMonsterWave.memberSide(first.members,first.exited,opponent));
        assertEquals(-1,FlashMonsterWave.battleResult(first,0,0));
    }
    @Test void survivingTeammatesCanFinishAfterTheCaptainFalls(){
        var room=battle();
        UUID teammate=UUID.randomUUID();
        room.teamSize=2;
        room.members.put(teammate,0);
        room.alive.addAll(room.members.keySet());
        room.alive.remove(room.host);
        room.spectators.add(room.host);
        assertEquals(-2,FlashMonsterWave.battleResult(room,0,1));
        assertEquals(0,FlashMonsterWave.battleResult(room,0,0));
        room.alive.remove(teammate);
        assertEquals(1,FlashMonsterWave.battleResult(room,0,1));
        assertEquals(-1,FlashMonsterWave.battleResult(room,0,0));
    }
    @Test void singleMonsterEncounterEndsOnDrawButLongerSeriesWaitForTarget(){
        var room=battle();
        room.matchMode=4;
        room.roundsToWin=1;
        assertTrue(Games.matchComplete(room,OptionalInt.empty()));
        assertTrue(Games.matchComplete(room,OptionalInt.of(0)));
        assertTrue(Games.matchComplete(room,OptionalInt.of(1)));
        MatchFlow.applyWinTarget(room,3);
        room.wins.put(0,2);
        assertFalse(Games.matchComplete(room,OptionalInt.empty()));
        assertFalse(Games.matchComplete(room,OptionalInt.of(0)));
        room.wins.put(0,3);
        assertTrue(Games.matchComplete(room,OptionalInt.of(0)));
        room.wins.clear();
        room.monsters=null;
        assertFalse(Games.matchComplete(room,OptionalInt.empty()));
        assertFalse(Games.matchComplete(room,OptionalInt.of(0)));
        room.wins.put(0,3);
        assertTrue(Games.matchComplete(room,OptionalInt.of(0)));
    }
    @Test void previousMessageFileGetsSpectatorOfferWithoutReplacingCustomLines()throws Exception{
        var current=new YamlConfiguration();
        current.set("config_version",14);
        current.set("draw","custom");
        FilesConfig.merge(current,ConfigTest.resource("messages.yml"));
        for(String key:List.of("prompt","button","watching","expired")){
            String line=current.getString("monster-watch."+key,"");
            assertFalse(line.isBlank());
            assertFalse(line.contains("{"));
        }
        assertEquals("custom",current.getString("draw"));
    }
}
