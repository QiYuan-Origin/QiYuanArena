package cn.qiyuan.arena;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Prevents repeated permission-denied notices from flooding a player's chat. */
final class PermissionNoticeGate {
    private static final long INTERVAL_NANOS=3_000_000_000L;
    private static final long STALE_NANOS=60_000_000_000L;
    private final Map<UUID,Long> lastNotice=new ConcurrentHashMap<>();

    boolean allow(UUID player,long nowNanos){
        boolean[] allowed={false};
        lastNotice.compute(player,(ignored,last)->{
            if(last==null||nowNanos-last>=INTERVAL_NANOS){
                allowed[0]=true;
                return nowNanos;
            }
            return last;
        });
        if(lastNotice.size()>512)lastNotice.entrySet().removeIf(entry->nowNanos-entry.getValue()>STALE_NANOS);
        return allowed[0];
    }
}
