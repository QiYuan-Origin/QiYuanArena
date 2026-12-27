package cn.qiyuan.arena;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WatchRosterTest {
    @Test void liveListsCoverMatchSpectatorAndPartyViews(){
        assertTrue(ArenaLobby.isWatchPage("arena-watch"));
        assertFalse(ArenaLobby.isWatchPage("arena-watch-queue"));
        assertFalse(ArenaLobby.isWatchPage("arena-watch-special"));
        assertNull(ArenaLobby.canonicalWatchTarget("arena-special"));
        assertTrue(ArenaLobby.isLiveListPage("arena-watch"));
        assertTrue(ArenaLobby.isLiveListPage("arena-party"));
        assertTrue(ArenaLobby.isLiveListPage("party-players"));
        assertFalse(ArenaLobby.isLiveListPage("arena-settings-team"));
    }

    @Test void sidesUsePlayerNamesAndOnlyCountVisibleTeammates(){
        var sides=new LinkedHashMap<UUID,Integer>();
        var names=new HashMap<UUID,String>();
        for(String name:List.of("Alex","Sam","Jan","Lee","","Chris","Pat")){
            var id=UUID.randomUUID();
            sides.put(id,name.equals("Alex")?0:1);
            names.put(id,name);
        }
        assertEquals("Alex vs Sam、Jan、另 3 人",ArenaLobby.watchRoster(sides,names::get));
        assertEquals("",ArenaLobby.watchRoster(sides,id->null));
    }

    @Test void longNamesWrapBeforeTheNextOpponent(){
        var sides=new LinkedHashMap<UUID,Integer>();
        var names=new HashMap<UUID,String>();
        for(String name:List.of("LongNameForRed01","LongNameForBlue1","LongNameForBlue2")){
            var id=UUID.randomUUID();
            sides.put(id,name.contains("Red")?0:1);
            names.put(id,name);
        }
        assertEquals("LongNameForRed01\nvs LongNameForBlue1\n  LongNameForBlue2",ArenaLobby.watchRoster(sides,names::get));
    }
}
