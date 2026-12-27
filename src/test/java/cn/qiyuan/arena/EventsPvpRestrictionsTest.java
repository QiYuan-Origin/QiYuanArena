package cn.qiyuan.arena;

import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EventsPvpRestrictionsTest {
    @Test void craftingPlacingAndMiningSwitchesAreIndependentAndOnlyApplyDuringPlay(){
        var room=new Room("rules",UUID.randomUUID(),false,new YamlConfiguration());
        room.pvp=PvpRules.defaults().withCrafting(false).withPlacing(true).withMining(false);
        room.matchMode=0;

        assertFalse(Events.craftingBlocked(null));
        assertFalse(Events.placingBlocked(null));
        assertFalse(Events.miningBlocked(null));
        assertFalse(Events.craftingBlocked(room));
        assertFalse(Events.placingBlocked(room));
        assertFalse(Events.miningBlocked(room));

        room.state=Room.State.PLAYING;
        assertTrue(Events.craftingBlocked(room));
        assertFalse(Events.placingBlocked(room));
        assertTrue(Events.miningBlocked(room));
    }
}
