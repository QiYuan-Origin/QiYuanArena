package cn.qiyuan.arena;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.google.common.collect.ArrayListMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Entry;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket.Action;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;

/** Viewer-only player identities. All server lookups, tracking and signed chat keep their original UUID. */
final class NickPackets {
    private static final String HANDLER = "arena_nick";
    private final ArenaPlugin plugin;
    private final Map<UUID, View> views = new HashMap<>();

    NickPackets(ArenaPlugin plugin) { this.plugin = plugin; }

    void install(Player viewer) {
        var player = ((CraftPlayer) viewer).getHandle();
        if (player.connection == null) return;
        Channel channel = player.connection.connection.channel;
        if (channel == null || !channel.isActive()) return;
        var pipeline = channel.pipeline();
        View previous = views.get(viewer.getUniqueId());
        if (previous != null && previous.channel == channel && pipeline.get(HANDLER) == previous) return;
        if (previous != null) previous.detach();
        if (pipeline.get("packet_handler") == null || pipeline.get(HANDLER) != null) return;
        var view = new View(channel);
        // Leaves sends the original scoreboard BEFORE PlayerJoinEvent, but PlayerInfo afterwards.
        for (var team : viewer.getScoreboard().getTeams())
            for (String entry : team.getEntries()) view.teams.join(team.getName(), entry, entry);
        pipeline.addBefore("packet_handler", HANDLER, view);
        views.put(viewer.getUniqueId(), view);
        view.sync(null);
        for (var other : views.values()) if (other != view) other.sync(viewer.getName());
        if (player.sentListPacket) { // Enable while players are already online.
            for (Player target : Bukkit.getOnlinePlayers())
                if (plugin.nicks.alias(target.getUniqueId()) != null) resend(viewer, target);
        }
    }

    void refresh(Player changed) {
        if (!changed.isOnline()) return;
        // Removing/re-pairing a remote entity detaches its client-only TextDisplay passengers.
        // Forget those plates too, so ArenaNameplates reattaches them on its next tick.
        if (plugin.nameplates != null) plugin.nameplates.depart(changed);
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            View view = views.get(viewer.getUniqueId());
            if (view == null) continue;
            view.sync(changed.getName());
            resend(viewer, changed);
        }
    }

    private static void resend(Player viewer, Player target) {
        var observer = ((CraftPlayer) viewer).getHandle();
        var player = ((CraftPlayer) target).getHandle();
        if (observer.connection == null || player.connection == null || !observer.sentListPacket
                || !player.sentListPacket || !viewer.canSee(target)) return;
        boolean listed = viewer.isListed(target);
        var tracker = player.moonrise$getTrackedEntity();
        boolean tracked = observer != player && tracker != null && !player.isRemoved() && !target.isDead()
                && viewer.getWorld() == target.getWorld() && tracker.seenBy.contains(observer.connection);
        // Profiles remain cached while unlisted or out of range. Retain UPDATE_LISTED=false,
        // otherwise a later list/track without ADD_PLAYER can bring back the old appearance.
        var packets = new ArrayList<Packet<? super ClientGamePacketListener>>();
        if (tracked) packets.add(new ClientboundRemoveEntitiesPacket(player.getId()));
        packets.add(new ClientboundPlayerInfoRemovePacket(List.of(player.getUUID())));
        packets.add(ClientboundPlayerInfoUpdatePacket.createSinglePlayerInitializing(player, listed));
        if (tracked) {
            tracker.serverEntity.sendPairingData(observer, packets::add);
            if (observer.getCamera() == player) packets.add(new ClientboundSetCameraPacket(player));
        }
        observer.connection.send(new ClientboundBundlePacket(packets));
    }

    void remove(Player viewer) {
        View view = views.get(viewer.getUniqueId());
        if (view == null) return;
        var player = ((CraftPlayer) viewer).getHandle();
        if (player.connection != null && player.connection.connection.channel != view.channel) return;
        views.remove(viewer.getUniqueId());
        view.detach();
    }

    void close() {
        views.values().forEach(View::detach);
        views.clear();
    }

    static final class Appearance {
        private Appearance() {}
        static GameProfile copy(GameProfile source, String alias, ProfileProperty skin) {
            if (alias == null) return source;
            PropertyMap properties = source.properties();
            if (skin != null && "textures".equals(skin.getName()) && skin.isSigned()
                    && !skin.getSignature().isBlank() && !skin.getValue().isBlank()) {
                var values = ArrayListMultimap.create(properties);
                values.removeAll("textures");
                values.put("textures", new Property("textures", skin.getValue(), skin.getSignature()));
                properties = new PropertyMap(values);
            }
            return new GameProfile(source.id(), alias, properties);
        }
    }

    /** Per-channel membership. A private Arena plate can temporarily supersede the Bukkit team. */
    static final class Teams {
        record Member(String team, String shown) {}
        private final Map<String, Member> members = new HashMap<>();
        String join(String team, String real, String alias) {
            Member prior = members.get(real);
            // Keep the last name on the wire until sync sends REMOVE + ADD in order.
            String shown = prior == null ? alias : prior.shown();
            members.put(real, new Member(team, shown));
            return shown;
        }
        String leave(String team, String real, String fallback) {
            Member prior = members.get(real);
            if (prior == null || !prior.team().equals(team)) return fallback;
            members.remove(real);
            return prior.shown();
        }
        void remove(String team) {
            members.values().removeIf(m -> m.team().equals(team));
        }
        Member rename(String real, String alias) {
            Member prior = members.get(real);
            if (prior == null || prior.shown().equals(alias)) return null;
            members.put(real, new Member(prior.team(), alias));
            return prior;
        }
    }

    /** Only the channel event loop reads or updates teams after the handler is attached. */
    private final class View extends ChannelOutboundHandlerAdapter {
        private final Channel channel;
        private final Teams teams = new Teams();

        View(Channel channel) { this.channel = channel; }

        void detach() {
            execute(() -> {
                if (channel.pipeline().get(HANDLER) == this) channel.pipeline().remove(this);
            });
        }

        private void execute(Runnable task) {
            try {
                channel.eventLoop().execute(task);
            } catch (RejectedExecutionException closed) {
                // Channel teardown already owns the remaining handlers.
            }
        }

        void sync(String changed) {
            execute(() -> {
                var ctx = channel.pipeline().context(this);
                if (ctx == null || !channel.isActive()) return;
                boolean dirty = false;
                for (String entry : changed == null ? teams.members.keySet() : List.of(changed)) {
                    String alias = plugin.nicks.replaceEntry(entry);
                    var prior = teams.rename(entry, alias);
                    if (prior == null) continue;
                    var team = new PlayerTeam(new Scoreboard(), prior.team());
                    // These two names are already in wire space. Start after this handler.
                    ctx.write(ClientboundSetPlayerTeamPacket.createPlayerPacket(team, prior.shown(), Action.REMOVE));
                    ctx.write(ClientboundSetPlayerTeamPacket.createPlayerPacket(team, alias, Action.ADD));
                    dirty = true;
                }
                if (dirty) ctx.flush();
            });
        }

        @Override public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) {
            if (message instanceof ClientboundPlayerInfoUpdatePacket info) message = profiles(info);
            else if (message instanceof ClientboundSetPlayerTeamPacket team) message = members(team);
            else if (message instanceof ClientboundBundlePacket bundle) {
                ArrayList<Packet<? super ClientGamePacketListener>> changed = null;
                int index = 0;
                for (var packet : bundle.subPackets()) {
                    Packet<? super ClientGamePacketListener> result = packet;
                    if (packet instanceof ClientboundPlayerInfoUpdatePacket info) result = profiles(info);
                    else if (packet instanceof ClientboundSetPlayerTeamPacket team) result = members(team);
                    if (result != packet && changed == null) {
                        changed = new ArrayList<>();
                        int before = 0;
                        for (var original : bundle.subPackets()) {
                            if (before++ == index) break;
                            changed.add(original);
                        }
                    }
                    if (changed != null) changed.add(result);
                    index++;
                }
                if (changed != null) message = new ClientboundBundlePacket(changed);
            }
            ctx.write(message, promise);
        }

        private ClientboundPlayerInfoUpdatePacket profiles(ClientboundPlayerInfoUpdatePacket packet) {
            if (!packet.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) return packet;
            List<Entry> copies = null;
            for (int i = 0; i < packet.entries().size(); i++) {
                Entry e = packet.entries().get(i);
                String alias = plugin.nicks.alias(e.profileId());
                if (alias == null || e.profile() == null) continue;
                var profile = Appearance.copy(e.profile(), alias, plugin.nicks.texture(e.profileId()));
                if (copies == null) copies = new ArrayList<>(packet.entries());
                copies.set(i, new Entry(e.profileId(), profile, e.listed(), e.latency(), e.gameMode(),
                        e.displayName(), e.showHat(), e.listOrder(), e.chatSession()));
            }
            return copies == null ? packet : new ClientboundPlayerInfoUpdatePacket(packet.actions(), copies);
        }

        private ClientboundSetPlayerTeamPacket members(ClientboundSetPlayerTeamPacket packet) {
            String name = packet.getName();
            if (packet.getTeamAction() == Action.REMOVE) teams.remove(name);
            Action action = packet.getPlayerAction();
            if (action == null || packet.getPlayers().isEmpty()) return packet;
            var entries = new ArrayList<String>(packet.getPlayers().size());
            boolean changed = false;
            for (String entry : packet.getPlayers()) {
                String alias = plugin.nicks.replaceEntry(entry);
                String shown = action == Action.ADD ? teams.join(name, entry, alias) : teams.leave(name, entry, alias);
                entries.add(shown);
                changed |= !entry.equals(shown);
            }
            if (!changed) return packet;
            var copy = new PlayerTeam(new Scoreboard(), name);
            if (packet.getTeamAction() != Action.ADD)
                return ClientboundSetPlayerTeamPacket.createMultiplePlayerPacket(copy, entries, action);
            var p = packet.getParameters().orElseThrow();
            copy.setDisplayName(p.getDisplayName());
            copy.setPlayerPrefix(p.getPlayerPrefix());
            copy.setPlayerSuffix(p.getPlayerSuffix());
            copy.setNameTagVisibility(p.getNametagVisibility());
            copy.setCollisionRule(p.getCollisionRule());
            copy.setColor(p.getColor());
            copy.unpackOptions(p.getOptions());
            copy.getPlayers().addAll(entries);
            return ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(copy, true);
        }
    }
}
