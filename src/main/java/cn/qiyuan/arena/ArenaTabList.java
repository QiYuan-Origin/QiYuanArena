package cn.qiyuan.arena;

import io.papermc.paper.adventure.PaperAdventure;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.world.scores.PlayerTeam;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.scoreboard.CraftScoreboard;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerShowEntityEvent;

/** Keeps each player’s Tab list limited to the match scope they joined. */
final class ArenaTabList implements Listener {
    private static final int PING_REFRESH_TICKS = 20;
    private final ArenaPlugin plugin;
    private final Map<UUID, Set<UUID>> unlistedByArena = new HashMap<>();
    private final Map<UUID, Set<UUID>> namedByArena = new HashMap<>();
    private int tick;
    private boolean closed;

    ArenaTabList(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    void tick() {
        if (closed) return;
        boolean refresh = ++tick % PING_REFRESH_TICKS == 0;

        List<Player> online = List.copyOf(Bukkit.getOnlinePlayers());
        Map<UUID, Player> playersById = new HashMap<>();
        for (Player player : online) playersById.put(player.getUniqueId(), player);
        Map<UUID, Room> scopes = ArenaTabRules.matchScopes(plugin.games.rooms);
        Map<UUID, Integer> pingByPlayer = new HashMap<>();
        for (Player viewer : online) {
            UUID viewerId = viewer.getUniqueId();
            Room room = scopes.get(viewerId);
            for (Player target : online) {
                UUID targetId = target.getUniqueId();
                if (ArenaTabRules.shouldUnlist(viewerId, targetId, scopes)) {
                    unlist(viewer, target, targetId);
                } else {
                    relistIfOwned(viewer, target, targetId);
                }
            }
            // Leave external spectators' native Tab names alone. Ping and team
            // colours only apply to competitors in the live match world.
            Room liveRoom = room != null && room.world == viewer.getWorld() ? room : null;
            updateNames(viewer, liveRoom, playersById, scopes, pingByPlayer, refresh);
        }
    }

    private void updateNames(Player viewer, Room room, Map<UUID, Player> online,
                             Map<UUID, Room> scopes, Map<UUID, Integer> pingByPlayer, boolean refresh) {
        var connection = ((CraftPlayer) viewer).getHandle().connection;
        if (connection == null) return;
        UUID viewerId = viewer.getUniqueId();
        Set<UUID> current = namedByArena.get(viewerId);
        List<ClientboundPlayerInfoUpdatePacket.Entry> changes = new ArrayList<>();
        if (current != null) current.removeIf(id -> {
            Player target = online.get(id);
            if (target == null || !viewer.canSee(target)) return true;
            if (ArenaTabRules.showPing(room, id) && scopes.get(id) == room
                    && target.getWorld() == room.world && viewer.isListed(target)) return false;
            changes.add(nativeName(target));
            return true;
        });

        if (room != null && room.state == Room.State.PLAYING) {
            if (current == null) current = namedByArena.computeIfAbsent(viewerId, unused -> new HashSet<>());
            boolean teamColors = PlateRules.teamView(room, viewerId);
            for (UUID id : room.members.keySet()) {
                if (!refresh && current.contains(id)) continue;
                if (!ArenaTabRules.showPing(room, id) || scopes.get(id) != room) continue;
                Player target = online.get(id);
                if (target == null || target.getWorld() != room.world || !viewer.canSee(target) || !viewer.isListed(target)) continue;
                var handle = ((CraftPlayer) target).getHandle();
                if (handle.connection == null) continue;
                int side = teamColors ? PlateRules.visibleSide(room, id) : -1;
                int ping = pingByPlayer.computeIfAbsent(id, ignored -> target.getPing());
                Component name = ArenaTabRules.pingName(baseName(viewer, target, side), ping);
                changes.add(displayName(target, PaperAdventure.asVanilla(name)));
                current.add(id);
            }
        }
        if (current != null && current.isEmpty()) namedByArena.remove(viewerId);
        if (!changes.isEmpty()) connection.send(new ClientboundPlayerInfoUpdatePacket(
                EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME), changes));
    }

    private static Component baseName(Player viewer, Player target, int side) {
        var source = ((CraftPlayer) target).getHandle().getTabListDisplayName();
        if (source != null) {
            Component original = PaperAdventure.asAdventure(source);
            return side >= 0 ? PlateRules.tabName(original, Nicknames.name(target), side) : original;
        }
        var scoreboard = ((CraftScoreboard) viewer.getScoreboard()).getHandle();
        var team = scoreboard.getPlayersTeam(target.getName());
        if (side < 0) return PaperAdventure.asAdventure(PlayerTeam.formatNameForTeam(team,
                net.minecraft.network.chat.Component.literal(Nicknames.name(target))));
        Component name = PlateRules.tabName(null, Nicknames.name(target), side);
        return team == null ? name : Component.empty().append(PaperAdventure.asAdventure(team.getPlayerPrefix()))
                .append(name).append(PaperAdventure.asAdventure(team.getPlayerSuffix()));
    }

    private static ClientboundPlayerInfoUpdatePacket.Entry nativeName(Player target) {
        return displayName(target, ((CraftPlayer) target).getHandle().getTabListDisplayName());
    }

    private static ClientboundPlayerInfoUpdatePacket.Entry displayName(Player target,
            net.minecraft.network.chat.Component name) {
        // This action transmits only the supplied display name and profile UUID.
        return new ClientboundPlayerInfoUpdatePacket.Entry(target.getUniqueId(), null, false, 0,
                null, name, false, 0, null);
    }

    private void unlist(Player viewer, Player target, UUID targetId) {
        if (!viewer.canSee(target) || !viewer.isListed(target)) return;
        if (viewer.unlistPlayer(target)) {
            unlistedByArena.computeIfAbsent(viewer.getUniqueId(), unused -> new HashSet<>()).add(targetId);
        }
    }

    private void relistIfOwned(Player viewer, Player target, UUID targetId) {
        Set<UUID> unlisted = unlistedByArena.get(viewer.getUniqueId());
        if (unlisted == null || !unlisted.contains(targetId) || !viewer.canSee(target)) return;

        if (!viewer.isListed(target) && !viewer.listPlayer(target)) return;
        unlisted.remove(targetId);
        if (unlisted.isEmpty()) unlistedByArena.remove(viewer.getUniqueId());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        Player target = event.getPlayer();
        UUID departed = target.getUniqueId();
        unlistedByArena.remove(departed);
        if (unlistedByArena.values().stream().anyMatch(ids -> ids.contains(departed))) {
            // Paper retains the unlisted UUID. Release it after the server's remove packet,
            // or retain ownership until a reconnect if another plugin still hides the player.
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (closed || Bukkit.getPlayer(departed) != null) return;
                for (UUID viewerId : Set.copyOf(unlistedByArena.keySet())) {
                    Player viewer = Bukkit.getPlayer(viewerId);
                    if (viewer != null) relistIfOwned(viewer, target, departed);
                }
            });
        }
        namedByArena.remove(departed);
        namedByArena.values().forEach(names -> names.remove(departed));
        namedByArena.values().removeIf(Set::isEmpty);
    }

    @EventHandler
    public void show(PlayerShowEntityEvent event) {
        var names = namedByArena.get(event.getPlayer().getUniqueId());
        if (names != null) names.remove(event.getEntity().getUniqueId());
    }

    void invalidate(UUID target) {
        namedByArena.values().forEach(names -> names.remove(target));
    }

    void close() {
        if (closed) return;
        closed = true;
        namedByArena.forEach((viewerId, names) -> {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer == null || !viewer.isOnline()) return;
            var connection = ((CraftPlayer) viewer).getHandle().connection;
            if (connection == null) return;
            var entries = new ArrayList<ClientboundPlayerInfoUpdatePacket.Entry>();
            for (UUID id : names) {
                Player target = Bukkit.getPlayer(id);
                if (target != null && viewer.canSee(target)) entries.add(nativeName(target));
            }
            if (!entries.isEmpty()) connection.send(new ClientboundPlayerInfoUpdatePacket(
                    EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME), entries));
        });
        namedByArena.clear();
        unlistedByArena.forEach((viewerId, targetIds) -> {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer == null || !viewer.isOnline()) return;
            for (UUID targetId : targetIds) {
                Player target = Bukkit.getPlayer(targetId);
                if (target == null || !target.isOnline() || !viewer.canSee(target)) continue;
                viewer.listPlayer(target);
            }
        });
        unlistedByArena.clear();
    }
}
