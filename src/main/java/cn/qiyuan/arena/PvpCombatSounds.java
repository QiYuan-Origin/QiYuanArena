package cn.qiyuan.arena;

import io.papermc.paper.configuration.GlobalConfiguration;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.component.BlocksAttacks;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.World;

/** Restores the native block sound Paper skips with its shield damage-tick option. */
final class PvpCombatSounds implements Listener {
    private final ArenaPlugin plugin;
    private final Map<PendingKey, Pending> pending = new HashMap<>();
    private final Map<UUID, Pending> latestByBlocker = new HashMap<>();

    PvpCombatSounds(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void blocked(EntityDamageByEntityEvent event) {
        if (!GlobalConfiguration.get().unsupportedSettings.skipVanillaDamageTickWhenShieldBlocked
                || !(event.getEntity() instanceof Player blocker)) return;

        Player attacker = playerAttacker(event.getDamager());
        if (attacker == null) return;
        Room room = enrolledRoom(blocker);
        if (room == null || enrolledRoom(attacker) != room) return;

        final double blockingDamage;
        try {
            blockingDamage = event.getDamage(DamageModifier.BLOCKING);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        if (!PvpCombatSoundRules.needsShieldBlockSound(true, blockingDamage, event.getFinalDamage())) return;

        var handle = ((CraftPlayer) blocker).getHandle();
        if (!handle.isUsingItem()) return;
        net.minecraft.world.item.ItemStack activeItem = handle.getUseItem();
        BlocksAttacks blocksAttacks = activeItem.get(DataComponents.BLOCKS_ATTACKS);
        if (blocksAttacks == null) return;
        Holder<SoundEvent> blockSound = blocksAttacks.blockSound().orElse(null);
        if (blockSound == null) return;

        UUID blockerId = blocker.getUniqueId();
        UUID attackerId = attacker.getUniqueId();
        int tick = Bukkit.getCurrentTick();
        PendingKey key = new PendingKey(blockerId, attackerId, tick);
        Pending item = new Pending(room, room.generation, blocker.getWorld(), blocker.getLocation(),
                blockSound.value().location().toString(), blocksAttacks.disableSound().isPresent(), attackerId, tick);
        Pending existing = pending.putIfAbsent(key, item);
        if (existing != null) return;
        latestByBlocker.put(blockerId, item);

        BukkitTask task = Bukkit.getScheduler().runTask(plugin, () -> playIfStillNeeded(key, item));
        item.task = task;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void shieldDisabled(PlayerShieldDisableEvent event) {
        UUID blockerId = event.getPlayer().getUniqueId();
        Pending item = latestByBlocker.get(blockerId);
        if (item == null || item.tick != Bukkit.getCurrentTick()) return;
        Entity damager = event.getDamager();
        if (damager != null && !damager.getUniqueId().equals(item.attackerId)) return;
        item.nativeDisableSoundWillPlay = PvpCombatSoundRules.nativeDisableSoundWillPlay(
                event.isCancelled(), item.hasDisableSound);
    }

    void close() {
        for (Pending item : pending.values()) {
            if (item.task != null) item.task.cancel();
        }
        pending.clear();
        latestByBlocker.clear();
    }

    private void playIfStillNeeded(PendingKey key, Pending item) {
        if (!pending.remove(key, item)) return;
        latestByBlocker.remove(key.blockerId(), item);
        Room current = plugin.games.rooms.get(item.room.id);
        if (item.nativeDisableSoundWillPlay || current != item.room
                || current.generation != item.generation || item.world != current.world) return;
        float pitch = 0.8f + ThreadLocalRandom.current().nextFloat() * 0.4f;
        item.world.playSound(item.location, item.blockSound, SoundCategory.PLAYERS, 1f, pitch);
    }

    private Room enrolledRoom(Player player) {
        Room room = plugin.games.room(player);
        return PvpEngine.enrolled(room, player.getUniqueId()) && room.world == player.getWorld()
                && plugin.games.rooms.get(room.id) == room ? room : null;
    }

    private static Player playerAttacker(Entity damager) {
        if (damager instanceof Player player) return player;
        if (!(damager instanceof Projectile projectile)) return null;
        ProjectileSource shooter = projectile.getShooter();
        return shooter instanceof Player player ? player : null;
    }

    private record PendingKey(UUID blockerId, UUID attackerId, int tick) {}

    private static final class Pending {
        private final Room room;
        private final int generation;
        private final World world;
        private final Location location;
        private final String blockSound;
        private final boolean hasDisableSound;
        private final UUID attackerId;
        private final int tick;
        private boolean nativeDisableSoundWillPlay;
        private BukkitTask task;

        private Pending(Room room, int generation, World world, Location location,
                        String blockSound, boolean hasDisableSound, UUID attackerId, int tick) {
            this.room = room;
            this.generation = generation;
            this.world = world;
            this.location = location.clone();
            this.blockSound = blockSound;
            this.hasDisableSound = hasDisableSound;
            this.attackerId = attackerId;
            this.tick = tick;
        }
    }
}
