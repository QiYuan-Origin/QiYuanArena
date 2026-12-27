package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PermissionNoticeGateTest {
    @Test void suppressesOnlyRepeatedDenialsForTheSamePlayerDuringTheShortWindow(){
        var gate=new PermissionNoticeGate();
        UUID first=UUID.randomUUID(),second=UUID.randomUUID();
        long start=1_000_000_000L;

        assertTrue(gate.allow(first,start));
        assertFalse(gate.allow(first,start+1));
        assertTrue(gate.allow(second,start+1));
        assertTrue(gate.allow(first,start+3_000_000_000L));
    }
}
