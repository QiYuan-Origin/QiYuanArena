package cn.qiyuan.arena;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ArenaTabListTest {
    private static Room room(String name, UUID player) {
        Room room = new Room(name, player, false, new YamlConfiguration());
        room.members.put(player, 0);
        room.alive.add(player);
        room.state = Room.State.PLAYING;
        return room;
    }

    @Test void sameMatchIncludesTheEliminatedAndAllSpectatorsButNotPlayersWhoExited() {
        UUID alive = UUID.randomUUID(), dead = UUID.randomUUID();
        UUID watching = UUID.randomUUID(), second = UUID.randomUUID(), exited = UUID.randomUUID();
        Room room = room("a", alive);
        room.members.put(dead, 1);
        room.members.put(exited, 0);
        room.exited.add(exited);
        room.spectators.addAll(Set.of(watching, second, dead));
        var scopes = ArenaTabRules.matchScopes(Map.of(room.id, room));
        assertEquals(Set.of(alive, dead, watching, second), scopes.keySet());
        for (UUID viewer : scopes.keySet()) {
            for (UUID target : scopes.keySet()) assertFalse(ArenaTabRules.shouldUnlist(viewer, target, scopes));
            assertTrue(ArenaTabRules.shouldUnlist(viewer, exited, scopes));
        }
        assertTrue(ArenaTabRules.showPing(room, alive));
        assertTrue(ArenaTabRules.showPing(room, dead));
        assertFalse(ArenaTabRules.showPing(room, watching));
    }

    @Test void settlementCopyingAndReturnToLobbyKeepConcurrentMatchesSeparate() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), lobby = UUID.randomUUID();
        UUID watchingA = UUID.randomUUID(), watchingB = UUID.randomUUID();
        Room first = room("a", a), other = room("b", b);
        first.spectators.add(watchingA);
        other.spectators.add(watchingB);
        var rooms = Map.of(first.id, first, other.id, other);
        for (Room.State state : List.of(Room.State.PLAYING, Room.State.RESETTING, Room.State.COPYING,
                Room.State.PLAYING, Room.State.RESETTING, Room.State.WAITING, Room.State.COUNTDOWN)) {
            first.state = state;
            var scopes = ArenaTabRules.matchScopes(rooms);
            boolean isolated = state == Room.State.PLAYING || state == Room.State.RESETTING;
            assertFalse(ArenaTabRules.shouldUnlist(a, watchingA, scopes));
            assertEquals(isolated, ArenaTabRules.shouldUnlist(lobby, watchingA, scopes));
            assertEquals(isolated, ArenaTabRules.shouldUnlist(a, lobby, scopes));
            assertEquals(isolated, ArenaTabRules.shouldUnlist(lobby, a, scopes));
            assertEquals(state == Room.State.PLAYING, ArenaTabRules.showPing(first, a));
            for (UUID viewer : Set.of(a, watchingA, lobby)) {
                for (UUID target : Set.of(b, watchingB)) {
                    assertTrue(ArenaTabRules.shouldUnlist(viewer, target, scopes));
                    assertTrue(ArenaTabRules.shouldUnlist(target, viewer, scopes));
                }
            }
        }
        first.state = Room.State.RESETTING;
        var remaining = ArenaTabRules.matchScopes(Map.of(other.id, other));
        assertFalse(ArenaTabRules.shouldUnlist(a, lobby, remaining));
        assertTrue(ArenaTabRules.shouldUnlist(a, b, remaining));
        assertFalse(ArenaTabRules.shouldUnlist(a, b, Map.of()));
    }

    @Test void forfeitingPlayersCanReturnToWatchAndSwitchMatchesWithoutAStalePing() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), viewer = UUID.randomUUID();
        Room first = room("a", a), other = room("b", b);
        var rooms = Map.of(first.id, first, other.id, other);
        first.exited.add(viewer);
        first.spectators.add(viewer);
        var watching = ArenaTabRules.matchScopes(rooms);
        assertFalse(ArenaTabRules.shouldUnlist(a, viewer, watching));
        assertFalse(ArenaTabRules.showPing(first, viewer));
        first.spectators.remove(viewer);
        other.spectators.add(viewer);
        var switched = ArenaTabRules.matchScopes(rooms);
        assertTrue(ArenaTabRules.shouldUnlist(a, viewer, switched));
        assertFalse(ArenaTabRules.shouldUnlist(b, viewer, switched));
        assertFalse(ArenaTabRules.showPing(other, viewer));
    }

    @Test void pingKeepsTheExistingNameComponentAndAddsAnIndependentNumericSuffix() {
        var original = Component.text("[VIP] ", NamedTextColor.GOLD)
                .append(Component.text("Custom Nick", NamedTextColor.RED).decorate(TextDecoration.BOLD))
                .clickEvent(ClickEvent.suggestCommand("/msg Player "));
        var row = ArenaTabRules.pingName(original, 128);
        assertEquals("[VIP] Custom Nick 128 ms", PlainTextComponentSerializer.plainText().serialize(row));
        assertEquals(original, row.children().getFirst());
        assertEquals(NamedTextColor.GRAY, row.children().getLast().color());
        assertNull(row.children().getLast().clickEvent());
        assertEquals("[VIP] Custom Nick 0 ms", PlainTextComponentSerializer.plainText().serialize(ArenaTabRules.pingName(original, 0)));
        assertSame(original, ArenaTabRules.pingName(original, -1));
    }
}
