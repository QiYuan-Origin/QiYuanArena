package cn.qiyuan.arena;

import ca.spottedleaf.moonrise.patches.entity_tracker.EntityTrackerEntity;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import io.papermc.paper.configuration.GlobalConfiguration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/** Match-scoped position corrections and bounded melee hit rewind. */
final class PvpPosition implements Listener {
    private static final String HANDLER_NAME = "arena-pvp-position-rewind";
    private static final double VANILLA_INTERACTION_LENIENCY = 3.0D;

    private final ArenaPlugin plugin;
    private final Map<UUID, PvpPositionHistory> history = new HashMap<>();
    final ArrowVisuals arrowVisuals = new ArrowVisuals();
    private final Map<UUID, ChannelHook> hooks = new HashMap<>();
    private volatile boolean closed;

    PvpPosition(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    /** Called by PvpEngine once per server tick. All Bukkit access remains on the server thread. */
    void tick() {
        long now = System.nanoTime();
        Set<UUID> activeWithHistory = new HashSet<>();
        Set<UUID> shouldHook = new HashSet<>();
        Set<UUID> shouldRewind = new HashSet<>();
        Set<UUID> legacyViewers = new HashSet<>();
        Set<UUID> muteModern = new HashSet<>();
        // Include spectators and fallen members, never viewers in another match or the lobby.
        for (Room room : plugin.games.rooms.values()) {
            if (!PvpEngine.scope(room)) continue;
            for (var group : List.of(room.members.keySet(), room.spectators)) for (UUID id : group) {
                Player viewer = Bukkit.getPlayer(id);
                if (viewer == null || viewer.getWorld() != room.world || room.exited.contains(id)) continue;
                shouldHook.add(id);
                if (!LegacyKits.active(room)) continue;
                legacyViewers.add(id);
                if (room.pvp.legacy().mute()) muteModern.add(id);
            }
        }
        boolean limiterOverride = hasPacketLimiterOverride();

        for (Player player : plugin.pvp.fighters()) {
            Room room = plugin.pvp.active(player);
            if (room == null) continue;

            UUID id = player.getUniqueId();
            int rewindMs = room.pvp.rewindMs();
            if (rewindMs > 0) {
                activeWithHistory.add(id);
                PvpPositionHistory buffer = history.computeIfAbsent(id, ignored -> new PvpPositionHistory());
                var handle = ((CraftPlayer) player).getHandle();
                AABB box = handle.getBoundingBox();
                buffer.add(new PvpPositionHistory.Frame(room, room.generation,
                        player.getWorld().getUID(), now,
                        box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ), now, rewindMs);
                if (PvpPositionHistory.rewindHookRequired(rewindMs, limiterOverride)) shouldRewind.add(id);
            }
        }

        shouldHook.addAll(shouldRewind);
        history.keySet().removeIf(id -> !activeWithHistory.contains(id));
        for (UUID id : Set.copyOf(hooks.keySet())) {
            if (!shouldHook.contains(id)) removeHook(id);
        }
        if (!closed) {
            for (UUID id : shouldHook) {
                Player player = Bukkit.getPlayer(id);
                if (player != null && player.isOnline()) installHook(player, shouldRewind.contains(id), legacyViewers.contains(id), muteModern.contains(id));
            }
        }
    }

    /** Synchronize only after Paper has advanced its own relative-position baseline. */
    @EventHandler
    public void synchronizePositions(ServerTickEndEvent event) {
        if (closed) return;
        for (Player subject : plugin.pvp.fighters()) {
            Room room = plugin.pvp.active(subject);
            if (room == null || !room.pvp.positions()) continue;

            ServerPlayer target = ((CraftPlayer) subject).getHandle();
            ChunkMap.TrackedEntity tracked = ((EntityTrackerEntity) target).moonrise$getTrackedEntity();
            if (tracked == null) continue;
            Vec3 current = target.trackingPosition();
            if (!current.equals(tracked.serverEntity.getPositionBase())) continue;

            ClientboundEntityPositionSyncPacket packet = ClientboundEntityPositionSyncPacket.of(target);
            tracked.sendToTrackingPlayersFiltered(packet, viewer -> {
                if (viewer == target || viewer.level() != target.level()) return false;
                Player bukkitViewer = viewer.getBukkitEntity();
                Room viewerRoom = plugin.pvp.active(bukkitViewer);
                return PvpShieldRules.sameMatch(room, room.generation, viewerRoom,
                        viewerRoom == null ? -1 : viewerRoom.generation)
                        && viewerRoom.pvp.positions() && bukkitViewer.canSee(subject);
            });
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        forget(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void death(PlayerDeathEvent event) {
        forget(event.getEntity().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) {
        if (event.getTo() == null || event.getFrom().getWorld() != event.getTo().getWorld()
                || event.getFrom().distanceSquared(event.getTo()) > 0.0001D) {
            forget(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void changedWorld(PlayerChangedWorldEvent event) {
        forget(event.getPlayer().getUniqueId());
    }

    void close() {
        closed = true;
        history.clear();
        for (UUID id : Set.copyOf(hooks.keySet())) removeHook(id);
    }

    private void forget(UUID id) {
        PvpPositionHistory frames = history.remove(id);
        if (frames != null) frames.clear();
        removeHook(id);
    }

    private void installHook(Player player, boolean rewind, boolean legacy, boolean mute) {
        UUID id = player.getUniqueId();
        Channel channel = ((CraftPlayer) player).getHandle().connection.connection.channel;
        if (channel == null || !channel.isActive()) return;
        ChannelHook hook = hooks.get(id);
        if (hook == null || hook.channel != channel) {
            if (hook != null) removeHook(id);
            hook = new ChannelHook(channel, player.getEntityId());
            hooks.put(id, hook);
        }
        hook.rewind = rewind;
        hook.legacy = legacy;
        hook.mute = mute;
        hook.enabled = true;
        scheduleInstall(hook);
    }

    private void removeHook(UUID id) {
        ChannelHook hook = hooks.remove(id);
        if (hook == null) return;
        hook.enabled = false;
        try {
            hook.channel.eventLoop().execute(() -> {
                if (hook.channel.pipeline().get(HANDLER_NAME) == hook.handler)
                    hook.channel.pipeline().remove(hook.handler);
            });
        } catch (RuntimeException ignored) {
            // An already-closed channel has no remaining packet path to clean up.
        }
    }

    private void scheduleInstall(ChannelHook hook) {
        if (hook.installed || hook.installScheduled) return;
        hook.installScheduled = true;
        try {
            hook.channel.eventLoop().execute(() -> {
                try {
                    if (closed || !hook.enabled || !hook.channel.isActive()) return;
                    ChannelPipeline pipeline = hook.channel.pipeline();
                    if (pipeline.get(HANDLER_NAME) == hook.handler) {
                        hook.installed = true;
                    } else if (pipeline.get(HANDLER_NAME) == null && pipeline.get("packet_handler") != null) {
                        pipeline.addBefore("packet_handler", HANDLER_NAME, hook.handler);
                        hook.installed = true;
                    }
                } finally {
                    hook.installScheduled = false;
                }
            });
        } catch (RuntimeException ignored) {
            hook.installScheduled = false;
        }
    }

    private boolean hasPacketLimiterOverride() {
        var limiter = GlobalConfiguration.get().packetLimiter;
        var override = limiter.overrides.get(ServerboundInteractPacket.class);
        return override != null && override.isEnabled();
    }

    private void handleAttack(ServerboundInteractPacket packet, ServerGamePacketListener listener, long receivedNanos) {
        ServerPlayer attacker = ((ServerGamePacketListenerImpl) listener).player;
        Player bukkitAttacker = attacker.getBukkitEntity();
        Room room = plugin.pvp.active(bukkitAttacker);
        if (closed || room == null || room.pvp.rewindMs() <= 0 || room.world != bukkitAttacker.getWorld()) {
            packet.handle(listener);
            return;
        }

        Entity found = attacker.level().getEntity(packet.getEntityId());
        if (!(found instanceof ServerPlayer target)) {
            packet.handle(listener);
            return;
        }
        Player bukkitTarget = target.getBukkitEntity();
        Room targetRoom = plugin.pvp.active(bukkitTarget);
        if (!PvpShieldRules.sameMatch(room, room.generation, targetRoom,
                targetRoom == null ? -1 : targetRoom.generation)
                || target.level() != attacker.level() || target == attacker || !bukkitAttacker.canSee(bukkitTarget)
                || (!room.friendlyFire && java.util.Objects.equals(room.members.get(attacker.getUUID()),
                room.members.get(target.getUUID())))) {
            packet.handle(listener);
            return;
        }

        if (attacker.getItemInHand(InteractionHand.MAIN_HAND).get(DataComponents.PIERCING_WEAPON) != null) {
            packet.handle(listener);
            return;
        }

        double leniency = GlobalConfiguration.get().misc.clientInteractionLeniencyDistance
                .or(VANILLA_INTERACTION_LENIENCY);
        if (packet.isWithinRange(attacker, target.getBoundingBox(), leniency)) {
            packet.handle(listener);
            return;
        }

        long now = System.nanoTime();
        int rewindMs = room.pvp.rewindMs();
        long desiredAge = PvpPositionHistory.requestedHistoryAgeNanos(rewindMs, bukkitAttacker.getPing());
        if (desiredAge <= 0) {
            packet.handle(listener);
            return;
        }
        PvpPositionHistory buffer = history.get(target.getUUID());
        PvpPositionHistory.Frame frame = buffer == null ? null : buffer.closest(room, room.generation,
                bukkitTarget.getWorld().getUID(), receivedNanos, desiredAge, now, rewindMs);
        AABB historical = frame == null ? null : new AABB(frame.minX(), frame.minY(), frame.minZ(),
                frame.maxX(), frame.maxY(), frame.maxZ());
        if (historical == null || !packet.isWithinRange(attacker, historical, 0.0D)
                || !visibleAt(attacker, historical) || !visibleAt(attacker, target.getBoundingBox())) {
            packet.handle(listener);
            return;
        }

        runWithHistoricalBox(target, historical, () -> packet.handle(listener));
    }

    private static boolean visibleAt(ServerPlayer attacker, AABB box) {
        Vec3 eye = attacker.getEyePosition();
        double x = clamp(eye.x, box.minX, box.maxX);
        double y = clamp(eye.y, box.minY, box.maxY);
        double z = clamp(eye.z, box.minZ, box.maxZ);
        Vec3 point = new Vec3(x, y, z);
        if (!attacker.level().hasChunkAt(net.minecraft.core.BlockPos.containing(point))) return false;
        return attacker.level().clip(new ClipContext(eye, point, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, attacker)).getType() == HitResult.Type.MISS;
    }

    private static void runWithHistoricalBox(Entity target, AABB historical, Runnable action) {
        AABB original = target.getBoundingBox();
        var level = target.level();
        double x = target.getX(), y = target.getY(), z = target.getZ();
        target.setBoundingBox(historical);
        AABB applied = target.getBoundingBox();
        try {
            action.run();
        } finally {
            if (target.getBoundingBox() == applied) {
                if (target.level() == level && target.getX() == x
                        && target.getY() == y && target.getZ() == z) {
                    target.setBoundingBox(original);
                } else {
                    target.setBoundingBox(target.getBoundingBoxAt(target.getX(), target.getY(), target.getZ()));
                }
            }
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class RewindPacket implements Packet<ServerGamePacketListener> {
        private final ServerboundInteractPacket delegate;
        private final PvpPosition owner;
        private final long receivedNanos;

        RewindPacket(ServerboundInteractPacket delegate, PvpPosition owner, long receivedNanos) {
            this.delegate = delegate;
            this.owner = owner;
            this.receivedNanos = receivedNanos;
        }

        @Override
        public PacketType<? extends Packet<ServerGamePacketListener>> type() {
            return delegate.type();
        }

        @Override
        public void handle(ServerGamePacketListener listener) {
            ServerGamePacketListenerImpl gameListener = (ServerGamePacketListenerImpl) listener;
            PacketUtils.ensureRunningOnSameThread(this, listener, gameListener.player.level());
            owner.handleAttack(delegate, listener, receivedNanos);
        }

        @Override
        public boolean isSkippable() {
            return delegate.isSkippable();
        }

        @Override
        public boolean isTerminal() {
            return delegate.isTerminal();
        }
    }

    private static boolean modernCombatSound(Object packet) {
        var sound = packet instanceof ClientboundSoundPacket positional ? positional.getSound()
                : packet instanceof ClientboundSoundEntityPacket attached ? attached.getSound() : null;
        if (sound == null) return false;
        var id = sound.value().location();
        return "minecraft".equals(id.getNamespace()) && LegacyCombat.mutedSound(id.getPath());
    }

    private final class ChannelHook {
        private final Channel channel;
        private final ChannelDuplexHandler handler;
        private volatile boolean enabled = true;
        private volatile boolean rewind, legacy, mute;
        private volatile boolean installScheduled;
        private volatile boolean installed;

        ChannelHook(Channel channel, int viewerId) {
            this.channel = channel;
            handler = new ChannelDuplexHandler() {
                private final ArrowVisuals.View view = arrowVisuals.new View(viewerId);

                @Override
                public void handlerRemoved(ChannelHandlerContext context) {
                    view.clear(context);
                }

                @Override
                public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
                    // The network thread reads only immutable packet data and main-thread flags.
                    if (enabled && legacy && (message instanceof ClientboundLevelParticlesPacket particles
                            && (particles.getParticle().getType() == ParticleTypes.SWEEP_ATTACK
                            || particles.getParticle().getType() == ParticleTypes.DAMAGE_INDICATOR)
                            || mute && modernCombatSound(message))) {
                        promise.trySuccess();
                        return;
                    }
                    if (enabled && view.write(context, message, promise)) return;
                    super.write(context, message, promise);
                }
                @Override
                public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
                    if (enabled && message instanceof net.minecraft.network.protocol.game.ServerboundClientTickEndPacket)
                        view.clientTick();
                    if (enabled && rewind && message instanceof ServerboundInteractPacket interact && interact.isAttack()) {
                        context.fireChannelRead(new RewindPacket(interact, PvpPosition.this, System.nanoTime()));
                        return;
                    }
                    super.channelRead(context, message);
                }
            };
        }
    }
}
