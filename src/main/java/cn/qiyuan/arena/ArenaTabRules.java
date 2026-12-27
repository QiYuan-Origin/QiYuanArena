package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;

final class ArenaTabRules {
    private ArenaTabRules() {}

    /** A round keeps its roster through settlement. Copying has already returned players to the lobby. */
    static Map<UUID, Room> matchScopes(Map<String, Room> registered) {
        Map<UUID, Room> scopes = new HashMap<>();
        for (Room room : registered.values()) {
            if (room.state == Room.State.COPYING || room.waiting()) continue;
            for (UUID id : room.members.keySet()) {
                if (!room.exited.contains(id)) scopes.put(id, room);
            }
            // A forfeiting player may come back to watch without rejoining the fight.
            for (UUID id : room.spectators) scopes.put(id, room);
        }
        return scopes;
    }

    static boolean shouldUnlist(UUID viewer, UUID target, Map<UUID, Room> scopes) {
        // Lobby players share a null scope. Identity also distinguishes reused room IDs.
        return !viewer.equals(target) && scopes.get(viewer) != scopes.get(target);
    }

    static boolean showPing(Room room, UUID target) {
        return room != null && room.state == Room.State.PLAYING
                && room.members.containsKey(target) && !room.exited.contains(target);
    }

    static Component pingName(Component name, int ping) {
        if (ping < 0) return name;
        // Use a sibling so the nickname's decoration, font and events do not leak into the number.
        return Component.empty().append(name).append(Component.text(" " + ping + " ms",
                Style.style(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
    }
}
