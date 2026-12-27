package cn.qiyuan.arena;

import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class BedWarsAudioTest {
    private static final List<String> KITS=List.of(BedWars.KIT,BedWars.ITEMS,BedWars.LEGACY,BedWars.LEGACY_ITEMS);
    private final UUID red=UUID.randomUUID(),blue=UUID.randomUUID(),watcher=UUID.randomUUID();
    private Room room(String key){
        Room room=new Room("islands",red,false,new YamlConfiguration());
        room.matchMode=0;
        room.matchKey=key;
        room.members.put(red,0);
        room.members.put(blue,1);
        room.alive.addAll(Set.of(red,blue));
        room.spectators.add(watcher);
        room.state=Room.State.PLAYING;
        return room;
    }
    @Test void acceptedBreakGivesOneRoleAndCannotLeakToAnotherRound(){
        for(String key:KITS){
            var r=room(key);
            int generation=r.generation;
            assertNull(Audio.bedBreakCue(r,blue,1));
            r.brokenBeds.add(1);
            assertEquals("broken",Audio.bedBreakCue(r,red,1));
            assertEquals("lost",Audio.bedBreakCue(r,blue,1));
            assertEquals("observed",Audio.bedBreakCue(r,watcher,1));
            assertNull(Audio.bedBreakCue(r,UUID.randomUUID(),1));
            r.spectators.remove(watcher);
            assertFalse(Audio.bedListener(r,watcher,generation));
            r.exited.add(red);
            assertFalse(Audio.bedListener(r,red,generation));
            r.generation++;
            assertFalse(Audio.bedListener(r,blue,generation));
            r.state=Room.State.COPYING;
            assertFalse(Audio.bedListener(r,blue,r.generation));
        }
        assertFalse(Audio.bedListener(room("sword"),red,0));
    }
    @Test void aReservedLifeKeepsItsShortCueEvenIfTheBedIsBrokenOneTickLater(){
        for(String key:KITS){
            Room r=room(key);
            assertNull(Audio.bedDeathCue(r,red,true));
            assertTrue(Games.commitDeath(r,red,true,3));
            r.brokenBeds.add(0);
            assertEquals("down",Audio.bedDeathCue(r,red,false));
            assertEquals("kill",Audio.bedDeathCue(r,red,true));
            assertFalse(Games.commitDeath(r,red,false,3));
            r.startLife(red,1000,2);
            assertNull(Audio.bedDeathCue(r,red,false));
            assertTrue(Games.commitDeath(r,red,false,3));
            assertEquals("eliminated",Audio.bedDeathCue(r,red,false));
            assertEquals("final-kill",Audio.bedDeathCue(r,red,true));
            r.state=Room.State.RESETTING;
            var win=OptionalInt.of(1);
            assertEquals("win",Audio.bedResultCue(r,blue,win));
            assertEquals("loss",Audio.bedResultCue(r,red,win));
            assertEquals("result",Audio.bedResultCue(r,watcher,win));
            assertEquals("result",Audio.bedResultCue(r,blue,OptionalInt.empty()));
            r.members.remove(blue);
            assertNull(Audio.bedResultCue(r,blue,win));
        }
    }
    @Test void stockEventsAreNativeAndNaturalWithOptionalQuietCountdown()throws Exception{
        var config=ConfigTest.resource("config.yml");
        assertNull(Audio.configured(config,"bedwars.tick"));
        config.set("sounds.bedwars.tick.enabled",true);
        for(String cue:List.of("broken","lost","observed","kill","final-kill","down","eliminated","tick",
                "respawn","win","loss","result","fireball","tnt","explosion")){
            var sound=Audio.configured(config,"bedwars."+cue);
            assertNotNull(sound,cue);
            assertEquals("minecraft",sound.name().namespace());
            assertEquals(1f,sound.pitch());
            assertTrue(sound.volume()>0&&sound.volume()<=1);
        }
        assertNotEquals(Audio.configured(config,"bedwars.kill").name(),Audio.configured(config,"bedwars.final-kill").name());
        assertTrue(Audio.configured(config,"bedwars.observed").volume()<Audio.configured(config,"bedwars.broken").volume());
        assertTrue(Audio.priority("bedwars.lost")>Audio.priority("bedwars.down"));
        assertTrue(Audio.priority("bedwars.broken")>Audio.priority("bedwars.kill"));
        assertTrue(Audio.priority("bedwars.final-kill")>Audio.priority("click"));
        config.set("sounds.bedwars.enabled",false);
        assertNull(Audio.configured(config,"bedwars.lost"));
        assertNull(Audio.configured(config,"bedwars.fireball"));
        assertNotNull(Audio.configured(config,"kill"));
        config.set("sounds.bedwars.enabled",true);
        config.set("sounds.enabled",false);
        assertNull(Audio.configured(config,"bedwars.respawn"));
    }
    @Test void reloadAddsMissingDefaultsButKeepsCustomEventsAndExplicitMutes()throws Exception{
        var current=new YamlConfiguration();
        current.set("config_version",19);
        current.set("sounds.bedwars.broken.volume",0);
        current.set("sounds.bedwars.lost.event","custom:alert");
        current.set("duels.kit-rounds-to-win.bedwars",4);
        current.set("duels.kit-rounds-to-win.legacy-bedwars-items",7);
        var defaults=ConfigTest.resource("config.yml");
        FilesConfig.merge(current,defaults);
        assertEquals(4,MatchFlow.defaultWins(current,BedWars.LEGACY));
        assertEquals(7,MatchFlow.defaultWins(current,BedWars.LEGACY_ITEMS));
        assertNull(Audio.configured(current,"bedwars.broken"));
        assertEquals("custom:alert",Audio.configured(current,"bedwars.lost").name().asString());
        assertNotNull(Audio.configured(current,"bedwars.respawn"));
        current.set("duels.kit-rounds-to-win.bedwars",9);
        FilesConfig.merge(current,defaults);
        assertEquals(4,MatchFlow.defaultWins(current,BedWars.LEGACY));
    }
}
