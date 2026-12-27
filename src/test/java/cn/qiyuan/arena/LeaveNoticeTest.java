package cn.qiyuan.arena;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LeaveNoticeTest {
    private static Room room(){
        Room room=new Room("test",UUID.randomUUID(),true,new YamlConfiguration());
        room.state=Room.State.PLAYING;
        return room;
    }

    @Test void notifiesEachRemainingTeammateAndOpponentOnce(){
        Room room=room();
        UUID leaving=UUID.randomUUID(),teammate=UUID.randomUUID(),opponent=UUID.randomUUID();
        room.members.put(leaving,0);room.members.put(teammate,0);room.members.put(opponent,1);

        Map<UUID,String> notices=Games.leaveNotices(room,leaving,true);

        assertEquals(2,notices.size());
        assertEquals("match-teammate-left",notices.get(teammate));
        assertEquals("match-opponent-left",notices.get(opponent));
        assertFalse(notices.containsKey(leaving));
    }

    @Test void excludesSpectatorsFromChatRecipients(){
        Room room=room();
        UUID leaving=UUID.randomUUID(),opponent=UUID.randomUUID(),spectator=UUID.randomUUID();
        room.members.put(leaving,0);room.members.put(opponent,1);
        room.spectators.add(spectator);

        Map<UUID,String> notices=Games.leaveNotices(room,leaving,true);

        assertEquals(Map.of(opponent,"match-opponent-left"),notices);
    }

    @Test void silentCleanupAndNonPlayingPhasesDoNotNotify(){
        Room room=room();
        UUID leaving=UUID.randomUUID(),opponent=UUID.randomUUID();
        room.members.put(leaving,0);room.members.put(opponent,1);

        assertTrue(Games.leaveNotices(room,leaving,false).isEmpty());
        for(Room.State state:new Room.State[]{Room.State.WAITING,Room.State.COUNTDOWN,Room.State.COPYING,Room.State.RESETTING}){
            room.state=state;
            assertTrue(Games.leaveNotices(room,leaving,true).isEmpty(),state.name());
        }
    }

    @Test void spectatorAndQueueOnlyPlayersDoNotTriggerMatchNotices(){
        Room room=room();
        UUID opponent=UUID.randomUUID(),spectator=UUID.randomUUID(),queued=UUID.randomUUID();
        room.members.put(opponent,0);room.spectators.add(spectator);

        assertTrue(Games.leaveNotices(room,spectator,true).isEmpty());
        assertTrue(Games.leaveNotices(room,queued,true).isEmpty());
    }

    @Test void defaultMessagesKeepColorCodesAndPlayerPlaceholder()throws Exception{
        var messages=ConfigTest.resource("messages.yml");

        assertEquals("&e对手 &f{player} &e已退出比赛。",messages.getString("match-opponent-left"));
        assertEquals("&e队友 &f{player} &e已退出比赛。",messages.getString("match-teammate-left"));
        assertEquals(23,messages.getInt("config_version"));
    }

    @Test void messageMigrationAddsDefaultsAndPreservesOwnerText()throws Exception{
        var defaults=ConfigTest.resource("messages.yml");
        var existing=new YamlConfiguration();
        existing.set("config_version",11);
        existing.set("match-opponent-left","服主自定义对手通知");

        FilesConfig.merge(existing,defaults);

        assertEquals("服主自定义对手通知",existing.getString("match-opponent-left"));
        assertEquals(defaults.getString("match-teammate-left"),existing.getString("match-teammate-left"));
        assertEquals(23,existing.getInt("config_version"));
    }
}
