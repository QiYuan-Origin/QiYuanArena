package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Keeps one active loan per holder and one outstanding loan per owner. */
final class LobbyLoanClaims {
    private final Map<UUID, UUID> ownersByHolder = new HashMap<>();
    private final Map<UUID, UUID> holdersByOwner = new HashMap<>();

    boolean claim(UUID holder, UUID owner) {
        if (holder.equals(owner) || ownersByHolder.containsKey(holder) || holdersByOwner.containsKey(owner)) {
            return false;
        }
        ownersByHolder.put(holder, owner);
        holdersByOwner.put(owner, holder);
        return true;
    }

    boolean borrowing(UUID holder) {
        return ownersByHolder.containsKey(holder);
    }

    boolean ownerUnavailable(UUID owner) {
        return holdersByOwner.containsKey(owner);
    }

    void releaseHolder(UUID holder) {
        ownersByHolder.remove(holder);
    }

    void cancel(UUID holder, UUID owner) {
        ownersByHolder.remove(holder, owner);
        holdersByOwner.remove(owner, holder);
    }

    void finishOwner(UUID owner) {
        UUID holder = holdersByOwner.remove(owner);
        if (holder != null) {
            ownersByHolder.remove(holder, owner);
        }
    }
}
