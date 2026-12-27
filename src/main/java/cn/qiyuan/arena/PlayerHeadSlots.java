package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Pure UUID-to-slot filtering for registered live-player menu heads. */
final class PlayerHeadSlots {
    private PlayerHeadSlots() { }

    static Map<Integer, UUID> registeredPlayers(Map<Integer, UUID> profileTargets, Set<UUID> candidates) {
        if (profileTargets.isEmpty() || candidates.isEmpty()) return Map.of();
        Map<Integer, UUID> slots = new HashMap<>();
        profileTargets.forEach((slot, playerId) -> {
            if (slot != null && playerId != null && candidates.contains(playerId)) {
                slots.put(slot, playerId);
            }
        });
        return slots;
    }
}
