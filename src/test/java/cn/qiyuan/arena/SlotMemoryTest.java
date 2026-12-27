package cn.qiyuan.arena;

import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SlotMemoryTest {
    private final UUID id=UUID.randomUUID();
    private final Room room=new Room("slot-test",id,false,new YamlConfiguration());

    SlotMemoryTest(){
        room.members.put(id,0);
        room.alive.add(id);
        room.state=Room.State.PLAYING;
        room.round=1;
        room.preparation=new RoundReady();
        room.preparation.add(id,new org.bukkit.Location(null,0,64,0));
    }

    private SlotMemory.Session session(String kit,int[] order){
        return new SlotMemory.Session(room,kit,new ItemStack[41],order);
    }

    @Test void onlyOpeningSwapsReachNextRound(){
        var first=session("uhc",Loadouts.identity());
        String[] issued=new String[41],arranged=new String[41];
        issued[0]="sword";issued[40]="shield";
        arranged[0]="shield";arranged[40]="sword";
        assertTrue(first.accepts(room,id));
        int[] saved=SlotMemory.reorder(first.order,issued,arranged);
        assertEquals(40,saved[0]);
        assertEquals(0,saved[40]);
        // A late offhand swap would otherwise pass all item permutation checks.
        assertArrayEquals(Loadouts.identity(),SlotMemory.reorder(saved,arranged,issued));
        room.preparation=null;
        assertFalse(first.accepts(room,id));
        assertFalse(session("uhc",saved).accepts(room,id),"score-mode respawn");
        room.round++;
        room.preparation=new RoundReady();
        var next=session("uhc",saved);
        assertFalse(first.accepts(room,id));
        assertTrue(next.accepts(room,id));
        assertEquals("shield",issued[next.order[0]]);
        assertEquals("sword",issued[next.order[40]]);
    }

    @Test void earlyReadyEndsRecordingEvenWhileStillPlaying(){
        var s=session("sword",Loadouts.identity());
        assertTrue(room.preparation.vote(id));
        assertTrue(room.preparation.advance(room.alive));
        assertTrue(s.accepts(room,id),"flush a pending completed click before the transition");
        room.preparation=null;
        assertFalse(s.accepts(room,id),"next tick must not save a combat swap");
        room.preparation=new RoundReady();
        assertFalse(s.accepts(room,id),"new preparation must not accept an old callback");
    }

    @Test void membershipAndSettlementAreCheckedAtCommit(){
        var s=session("pot",Loadouts.identity());
        assertTrue(s.accepts(room,id));
        room.alive.clear();
        assertFalse(s.accepts(room,id));
        room.alive.add(id);
        room.spectators.add(id);
        assertFalse(s.accepts(room,id));
        room.spectators.clear();
        room.settling=true;
        assertFalse(s.accepts(room,id));
        room.settling=false;
        room.state=Room.State.RESETTING;
        assertFalse(s.accepts(room,id));
        room.state=Room.State.PLAYING;
        room.members.clear();
        assertFalse(s.accepts(room,id));
    }

    @Test void aDragAlreadyInProgressMayFinishButCannotBeginAnotherCombatTransaction(){
        var s=session("uhc",Loadouts.identity());
        room.preparation=null;
        s.finishing=true;
        assertFalse(s.accepts(room,id),"no opening drag to finish");
        s.before=new ItemStack[41];
        assertTrue(s.accepts(room,id));
        room.generation++;
        assertFalse(s.accepts(room,id),"a different map cannot commit the old transaction");
        room.generation--;
        room.preparation=new RoundReady();
        assertFalse(s.accepts(room,id));
        room.preparation=null;
        s.before=null;
        assertFalse(s.accepts(room,id),"the drag was already committed");
    }

    @Test void oldKitCannotWriteIntoAnotherMatch(){
        var old=session("mace",Loadouts.identity());
        Room other=new Room(room.id,id,false,new YamlConfiguration());
        other.round=room.round;
        other.state=Room.State.PLAYING;
        other.alive.add(id);
        other.members.put(id,0);
        other.preparation=new RoundReady();
        var axe=new SlotMemory.Session(other,"axe",new ItemStack[41],Loadouts.identity());
        assertFalse(old.accepts(other,id));
        assertFalse(axe.accepts(room,id));
        assertTrue(axe.accepts(other,id));
    }
}
