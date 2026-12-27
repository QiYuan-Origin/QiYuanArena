package cn.qiyuan.arena;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityKnockbackEvent.Cause;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** Adjusts Paper's native melee impulses before the original velocity packet is sent. */
final class PvpKnockback implements Listener {
    private final ArenaPlugin plugin;
    private final Map<UUID, Swing> swings = new HashMap<>();
    private final Map<Pair, Hit> hits = new HashMap<>();
    private final Map<UUID, Motion> motion = new HashMap<>();

    PvpKnockback(ArenaPlugin plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void attack(PrePlayerAttackEntityEvent event) {
        Player attacker = event.getPlayer();
        UUID id = attacker.getUniqueId();
        swings.remove(id);
        hits.keySet().removeIf(pair -> pair.attacker().equals(id));
        Room room = plugin.pvp.active(attacker);
        if (!event.willAttack() || room == null || !LegacyKits.active(room) && room.pvp.kb().mode() == PvpRules.KbMode.VANILLA) return;
        var weapon = attacker.getInventory().getItemInMainHand();
        if (attacker.isRiptiding() || specialWeapon(weapon.getType(), attacker.getFallDistance(),
                weapon.getType().name().endsWith("_SPEAR") && weapon.getEnchantmentLevel(Enchantment.LUNGE) > 0)) return;
        swings.put(id, new Swing(room, room.generation, event.getAttacked().getUniqueId(),
                attacker.isSprinting() && (LegacyKits.active(room) || attacker.getAttackCooldown() > .9f)));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker) || !(event.getEntity() instanceof Player victim)) return;
        UUID a = attacker.getUniqueId(), v = victim.getUniqueId();
        Swing swing = swings.get(a);
        if (swing == null || a.equals(v) || !ordinaryDamage(event.getCause())
                || !DamageType.PLAYER_ATTACK.equals(event.getDamageSource().getDamageType())
                || event.getDamageSource().getDirectEntity() != attacker
                || event.getDamageSource().getCausingEntity() != attacker) return;
        Room room = plugin.pvp.active(victim);
        if (room == null || !sameRound(swing.room(), swing.generation(), room) || plugin.pvp.active(attacker) != room
                || !room.friendlyFire && Objects.equals(room.members.get(a), room.members.get(v))) return;
        boolean sweep = event.getCause() == DamageCause.ENTITY_SWEEP_ATTACK;
        if (!sweep && !v.equals(swing.target())) return;
        // One accepted damage record anchors the native basic and optional extra impulse.
        // A synthetic nested damage event must not restart an existing attack's impulse count.
        hits.putIfAbsent(new Pair(a, v), new Hit(swing, sweep, grounded(victim)));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void knockback(EntityKnockbackEvent event) {
        if (!(event instanceof EntityPushedByEntityAttackEvent pushed)
                || !(pushed.getPushedBy() instanceof Player attacker) || !(event.getEntity() instanceof Player victim)
                || !ordinaryImpulse(event.getCause())) return;
        Hit hit = hits.get(new Pair(attacker.getUniqueId(), victim.getUniqueId()));
        if (hit == null || hit.impulses >= 2 || hit.swing != swings.get(attacker.getUniqueId())) return;
        if (event.getCause() == EntityKnockbackEvent.Cause.SWEEP_ATTACK && !hit.sweep) return;
        Room room = plugin.pvp.active(victim);
        if (room == null || !sameRound(hit.swing.room(), hit.swing.generation(), room)
                || plugin.pvp.active(attacker) != room) return;
        boolean first = hit.impulses++ == 0;
        if (LegacyKits.active(room)) {
            // Paper normally halves velocity a second time for sprint knockback.
            // The legacy formula has already included that boost in the first impulse.
            if (!first || hit.sweep) { event.setCancelled(true); return; }
            Vector line = victim.getLocation().toVector().subtract(attacker.getLocation().toVector());
            int enchant = attacker.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.KNOCKBACK);
            event.setKnockback(room.pvp.legacy().kb().impulse(victim.getVelocity(),line,attacker.getYaw(),
                    hit.grounded,false,hit.swing.sprinting(),enchant));
            return;
        }
        PvpRules.Kb settings = room.pvp.kb();
        if (settings.mode() == PvpRules.KbMode.VANILLA) return;
        Vector impulse = event.getKnockback(), velocity = victim.getVelocity();
        if (!finite(impulse) || !finite(velocity) || impulse.lengthSquared() < 1e-12) return;

        // LivingEntity.knockback supplies a delta, including native drag and the original strength.
        // Paper applies this delta once, including knockback-enchantment and sprint stages.
        boolean landing = first && !hit.sweep && !hit.grounded && settings.sync()
                && Math.abs(impulse.getY()) < 1e-7 && predictsLanding(victim, hit.swing, velocity);
        // Paper does not guarantee ordering between handlers at the same priority.
        // Adjust the sprint portion of the extra impulse before applying the general scale.
        Vector nativeDelta = impulse;
        if (!first && !hit.sweep && hit.swing.sprinting() && settings.sprint() != 100
                && event.getCause() == Cause.ENTITY_ATTACK) {
            var resistance = victim.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            Location facing = attacker.getLocation();
            facing.setPitch(0);
            Vector direction = facing.getDirection();
            nativeDelta = adjustedSprintImpulse(impulse, direction, resistance == null ? 0 : resistance.getValue(),
                    settings.sprint());
        }
        Vector adjusted = adjustedImpulse(nativeDelta, velocity, settings, hit.grounded, landing);
        if (!adjusted.equals(impulse)) event.setKnockback(adjusted);
    }

    private boolean predictsLanding(Player victim, Swing swing, Vector current) {
        Motion sample = motion.get(victim.getUniqueId());
        if (sample == null || sample.observed() == null || !sameRound(sample.room(), sample.generation(), swing.room())
                || victim.isFlying() || victim.isGliding() || victim.isRiptiding() || victim.isSwimming()
                || victim.isInWater() || victim.isInLava() || victim.isClimbing() || victim.isInsideVehicle()
                || !victim.hasGravity() || victim.hasPotionEffect(PotionEffectType.LEVITATION)
                || victim.hasPotionEffect(PotionEffectType.SLOW_FALLING) || current.getY() > .05) return false;
        Vector projected = landingDisplacement(sample.observed(), victim.getPing());
        if (projected == null) return false;
        Location start = victim.getLocation().add(0, .03, 0);
        Location end = start.clone().add(projected);
        var world = start.getWorld();
        if (world == null) return false;
        // Collision probing stays in already loaded chunks near the victim's feet.
        for (int x = Math.min(start.getBlockX(), end.getBlockX()) >> 4;
                x <= (Math.max(start.getBlockX(), end.getBlockX()) >> 4); x++) {
            for (int z = Math.min(start.getBlockZ(), end.getBlockZ()) >> 4;
                    z <= (Math.max(start.getBlockZ(), end.getBlockZ()) >> 4); z++) {
                if (!world.isChunkLoaded(x, z)) return false;
            }
        }
        var collision = world.rayTraceBlocks(start, projected.clone().normalize(), projected.length(),
                FluidCollisionMode.NEVER, true);
        return collision != null && collision.getHitBlockFace() == BlockFace.UP;
    }

    void tick() {
        swings.clear();
        hits.clear();
        var next = new HashMap<UUID, Motion>();
        for (Player player : plugin.pvp.fighters()) {
            Room room = plugin.pvp.active(player);
            if (room == null || LegacyKits.active(room) || !room.pvp.kb().sync()) continue;
            UUID id = player.getUniqueId();
            Location location = player.getLocation();
            Motion previous = motion.get(id);
            Vector observed = previous != null && sameRound(previous.room(), previous.generation(), room)
                    && location.getWorld() == previous.location().getWorld()
                    ? location.toVector().subtract(previous.location().toVector()) : null;
            next.put(id, new Motion(room, room.generation, location, observed));
        }
        motion.clear();
        motion.putAll(next);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) { clear(event.getPlayer().getUniqueId()); }

    @EventHandler
    public void quit(PlayerQuitEvent event) { clear(event.getPlayer().getUniqueId()); }

    private void clear(UUID id) {
        motion.remove(id);
        swings.remove(id);
        hits.keySet().removeIf(pair -> pair.attacker().equals(id) || pair.victim().equals(id));
    }

    void close() { motion.clear(); swings.clear(); hits.clear(); }

    static boolean ordinaryDamage(DamageCause cause) {
        return cause == DamageCause.ENTITY_ATTACK || cause == DamageCause.ENTITY_SWEEP_ATTACK;
    }

    static boolean ordinaryImpulse(EntityKnockbackEvent.Cause cause) {
        return cause == EntityKnockbackEvent.Cause.ENTITY_ATTACK || cause == EntityKnockbackEvent.Cause.SWEEP_ATTACK;
    }

    static boolean specialWeapon(Material weapon, float fallDistance, boolean lunge) {
        return weapon == Material.MACE && fallDistance > 1.5f || weapon.name().endsWith("_SPEAR") && lunge;
    }

    @SuppressWarnings("deprecation") // Paper's server-side movement flag is needed for its own grounded KB formula.
    private static boolean grounded(Player player) { return player.isOnGround(); }

    static boolean sameRound(Room room, int generation, Room current) {
        return current != null && room == current && generation == current.generation;
    }

    static Vector adjustedImpulse(Vector impulse, Vector velocity, PvpRules.Kb settings,
                                  boolean grounded, boolean landing) {
        if (settings.mode() == PvpRules.KbMode.VANILLA) return impulse.clone();
        double air = grounded || landing ? 1 : settings.air() / 100.0;
        double horizontal = settings.horizontal() / 100.0 * air;
        double vertical = settings.vertical() / 100.0 * air;
        double y = impulse.getY();
        // Native airborne hits keep the victim's existing Y velocity. When the victim is
        // about to land, reproduce the grounded rise using this impact's actual resistance.
        if (landing && settings.sync() && Math.abs(y) < 1e-7 && vertical > 0) {
            double strength = Math.hypot(impulse.getX() + velocity.getX() * .5,
                    impulse.getZ() + velocity.getZ() * .5);
            if (strength > 1e-6) {
                double rise = Math.min(.4, strength) * vertical;
                double correction = Math.min(.6, Math.max(0, rise - velocity.getY()));
                return new Vector(impulse.getX() * horizontal, correction, impulse.getZ() * horizontal);
            }
        }
        return new Vector(impulse.getX() * horizontal, y * vertical, impulse.getZ() * horizontal);
    }

    static Vector adjustedSprintImpulse(Vector impulse, Vector impulseDirection,
                                        double knockbackResistance, int sprintPercent) {
        if (!finite(impulse) || !finite(impulseDirection) || !Double.isFinite(knockbackResistance)) return impulse.clone();
        Vector horizontalDirection = impulseDirection.clone().setY(0);
        if (horizontalDirection.lengthSquared() < 1e-12) return impulse.clone();
        horizontalDirection.normalize();
        double resistance = Math.clamp(knockbackResistance, 0, 1);
        double sprintContribution = .5 * (1 - resistance);
        double multiplier = Math.clamp(sprintPercent, 0, 200) / 100.0;
        return impulse.clone().add(horizontalDirection.multiply(sprintContribution * (multiplier - 1)));
    }

    static double predictionTicks(int ping) { return Math.clamp(ping, 0, 150) / 50.0; }

    static Vector landingDisplacement(Vector observed, int ping) {
        if (!finite(observed) || observed.getY() >= -.04 || observed.getY() < -.6
                || Math.hypot(observed.getX(), observed.getZ()) > .45) return null;
        double ticks = predictionTicks(ping);
        if (ticks < .5) return null;
        // Very small horizon. Normal gravity advances the falling trajectory before the
        // ordinary knockback packet can arrive and the next client movement can be reported.
        double down = Math.min(.85, -(observed.getY() * ticks - .04 * ticks * (ticks + 1)));
        Vector horizontal = observed.clone().setY(0).multiply(ticks);
        if (horizontal.lengthSquared() > .65 * .65) horizontal.normalize().multiply(.65);
        return horizontal.setY(-down - .03);
    }

    private static boolean finite(Vector vector) {
        return Double.isFinite(vector.getX()) && Double.isFinite(vector.getY()) && Double.isFinite(vector.getZ());
    }

    private record Swing(Room room, int generation, UUID target, boolean sprinting) {}
    private record Pair(UUID attacker, UUID victim) {}
    private record Motion(Room room, int generation, Location location, Vector observed) {}

    private static final class Hit {
        final Swing swing;
        final boolean sweep, grounded;
        int impulses;
        Hit(Swing swing, boolean sweep, boolean grounded) {
            this.swing = swing; this.sweep = sweep; this.grounded = grounded;
        }
    }
}
