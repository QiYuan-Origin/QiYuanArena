package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class ArenaPlayerHeadsTest {
    @Test void onlyRegisteredPlayerProfilesAreMappedToRefreshSlots() {
        UUID playerId = UUID.randomUUID();
        UUID unrelatedPlayerId = UUID.randomUUID();
        Map<Integer, UUID> profileTargets = new HashMap<>();
        profileTargets.put(0, playerId);
        profileTargets.put(1, playerId);
        profileTargets.put(2, unrelatedPlayerId);

        assertEquals(Map.of(0, playerId, 1, playerId),
                PlayerHeadSlots.registeredPlayers(profileTargets, Set.of(playerId)));
        assertEquals(Map.of(), PlayerHeadSlots.registeredPlayers(profileTargets, Set.of()));
    }
}
