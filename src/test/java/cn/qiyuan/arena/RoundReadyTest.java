package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoundReadyTest {
    final UUID a=UUID.randomUUID(), b=UUID.randomUUID();
    final Location spawn=new Location(null,1,64,-2);
    final RoundReady ready=new RoundReady();
    RoundReadyTest(){ready.add(a,spawn);ready.add(b,spawn);}
    @Test void fiveSeconds(){
        for(int i=0;i<100;i++){
            assertEquals(5-i/20,ready.seconds());
            assertEquals(i==99,ready.advance(Set.of(a,b)));
        }
    }
    @Test void onlyRegisteredPlayersVoteOnce(){
        assertFalse(ready.vote(UUID.randomUUID()));
        assertTrue(ready.vote(a));assertFalse(ready.vote(a));
        assertFalse(ready.advance(Set.of(a,b)));
        assertTrue(ready.vote(b));assertTrue(ready.advance(Set.of(a,b)));
        var next=new RoundReady();next.add(a,spawn);
        assertFalse(next.advance(Set.of(a)));
    }
    @Test void leaverDoesNotBlock(){
        assertTrue(ready.vote(a));assertTrue(ready.advance(Set.of(a)));
    }
    @Test void radiusIsPerSpawnAndCircular(){
        var outside=new Location(null,4,65,2,85,25);
        var edge=ready.limit(a,outside);
        assertEquals(1.48,edge.getX(),1e-8);assertEquals(-1.36,edge.getZ(),1e-8);
        assertEquals(85,edge.getYaw());assertEquals(25,edge.getPitch());assertEquals(65,edge.getY());
        assertSame(outside,ready.limit(UUID.randomUUID(),outside));
        var inside=spawn.clone().add(.5,0,.5);
        assertSame(inside,ready.limit(a,inside));
    }
}
