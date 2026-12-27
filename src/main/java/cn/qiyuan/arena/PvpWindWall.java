package cn.qiyuan.arena;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.craftbukkit.entity.CraftWindCharge;
import org.bukkit.entity.Player;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.util.Vector;

/** A wind charge can strike a virtual arena side even when there is no block there. */
public final class PvpWindWall implements Listener {
    private static final double RIM = 2.0;
    private static final int LIFT_TICKS = 32;
    private final ArenaPlugin plugin;
    private final Map<UUID, Shot> shots = new HashMap<>();
    private final Map<UUID, Shot> primed = new HashMap<>();
    private final Map<UUID, Lift> lifts = new HashMap<>();

    PvpWindWall(ArenaPlugin plugin) { this.plugin = plugin; }

    private record Lift(Room room, int generation, int tick) {
        boolean current(Room match, int now) {
            return room == match && generation == room.generation && now - tick <= LIFT_TICKS
                    && room.state == Room.State.PLAYING && !room.preparing();
        }
    }

    private static final class Shot {
        final Room room;
        final int generation;
        final Player owner;
        final WindCharge charge;
        Location previous;
        boolean bursting;

        Shot(Room room, Player owner, WindCharge charge, Location previous) {
            this.room = room;
            this.generation = room.generation;
            this.owner = owner;
            this.charge = charge;
            this.previous = previous;
        }

        boolean current() {
            return generation == room.generation && room.state == Room.State.PLAYING && !room.preparing()
                    && owner.getWorld() == room.world && charge.getWorld() == room.world
                    && room.alive.contains(owner.getUniqueId()) && owner.equals(charge.getShooter());
        }
    }

    static boolean nearRim(ArenaBounds area, double x, double z) {
        if (!area.bounded() || !area.horizontal(x, z)) return false;
        double distance = area.wallDistance(x, z);
        if (area.square() || !area.blockEdge()) return distance <= RIM;
        // Distance to a playable column's exposed face, including the stair-step corners.
        if (distance > RIM + 1) return false;
        int bx = Location.locToBlock(x), bz = Location.locToBlock(z);
        for (int ix = bx - 3; ix <= bx + 3; ix++) for (int iz = bz - 3; iz <= bz + 3; iz++) {
            double sx = Math.max(0, Math.abs(x - (ix + .5)) - .5);
            double sz = Math.max(0, Math.abs(z - (iz + .5)) - .5);
            if (sx * sx + sz * sz <= RIM * RIM && !area.horizontal(ix + .5, iz + .5)) return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof WindCharge charge) || !(charge.getShooter() instanceof Player owner)) return;
        Room room = plugin.games.room(owner);
        if (room == null || room.state != Room.State.PLAYING || room.preparing() || room.world != charge.getWorld()
                || room.world != owner.getWorld() || !room.alive.contains(owner.getUniqueId())) return;
        ArenaBounds area = plugin.duels.bounds(room);
        if (!area.bounded()) return;
        Location origin = charge.getLocation();
        if (!area.horizontal(origin.getX(), origin.getZ())) origin = owner.getEyeLocation();
        shots.put(charge.getUniqueId(), new Shot(room, owner, charge, origin));
    }

    // Paper may identify the shooter as the source of an explosion impulse. Track
    // only a successfully primed wind charge, until its synchronous burst returns
    // or the projectile is removed. Never infer the source from the launch tick.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void primed(ExplosionPrimeEvent event) {
        if (!(event.getEntity() instanceof WindCharge charge)) return;
        Shot shot = shots.get(charge.getUniqueId());
        if (shot != null && shot.current()) primed.put(shot.owner.getUniqueId(), shot);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void removed(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof WindCharge charge)) return;
        Shot shot = shots.remove(charge.getUniqueId());
        if (shot != null) primed.remove(shot.owner.getUniqueId(), shot);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void knockback(EntityKnockbackEvent event) {
        if (event.getCause() != EntityKnockbackEvent.Cause.EXPLOSION
                || !(event instanceof EntityPushedByEntityAttackEvent pushed)
                || !(event.getEntity() instanceof Player player)) return;
        Shot shot = primed.get(player.getUniqueId());
        if (shot == null || !shot.current() || !shot.charge.isValid()
                || !(pushed.getPushedBy().equals(shot.charge) || pushed.getPushedBy().equals(shot.owner))) return;
        primed.remove(player.getUniqueId(), shot);
        ArenaBounds area = plugin.duels.bounds(shot.room);
        Location at = player.getLocation();
        if (!nearRim(area, at.getX(), at.getZ())) return;
        Vector impulse = event.getKnockback();
        if (impulse.getY() <= 0) return;
        if (shot.room.pvp.windWallEnabled()) {
            lifts.put(player.getUniqueId(), new Lift(shot.room, shot.generation, Bukkit.getCurrentTick()));
        } else {
            // Remove only the positive contribution of the owner's charge. Never erase
            // existing jump velocity, side knockback or an enemy's explosion.
            event.setKnockback(impulse.setY(0));
        }
    }

    static Location burst(BarrierContact hit, Location from, Location to) {
        return hit.impact(from, to).subtract(.25 * hit.nx(), 0, .25 * hit.nz());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void outsideEntity(ProjectileHitEvent event) {
        if (event.getHitEntity() == null || !(event.getEntity() instanceof WindCharge charge)) return;
        Shot shot = shots.get(charge.getUniqueId());
        if (shot == null || !shot.current() || shot.bursting) return;
        ArenaBounds area = plugin.duels.bounds(shot.room);
        Location end = charge.getLocation();
        BarrierContact hit = BarrierContact.first(area, shot.previous, end);
        if (hit == null) return;
        event.setCancelled(true);
        collide(shot, hit, end);
    }

    // A block outside can be hit during the same vanilla step that crosses the wall.
    // Cancelling a block ProjectileHitEvent alone still lets vanilla call explode().
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void prime(ExplosionPrimeEvent event) {
        if (!(event.getEntity() instanceof WindCharge charge)) return;
        Shot shot = shots.get(charge.getUniqueId());
        if (shot == null || !shot.current() || shot.bursting) return;
        ArenaBounds area = plugin.duels.bounds(shot.room);
        Location end = charge.getLocation();
        BarrierContact hit = BarrierContact.first(area, shot.previous, end);
        if (hit == null) return;
        event.setCancelled(true);
        collide(shot, hit, end);
    }

    private void collide(Shot shot, BarrierContact hit, Location to) {
        WindCharge charge = shot.charge;
        shot.bursting = true;
        try {
            if (shot.room.pvp.windWallEnabled()) {
                Location at = burst(hit, shot.previous, to);
                // Native occlusion, particles, landing protection and exactly one impulse.
                ((CraftWindCharge) charge).getHandle().explode(new Vec3(at.getX(), at.getY(), at.getZ()));
            }
        } finally {
            primed.remove(shot.owner.getUniqueId(), shot);
            shots.remove(charge.getUniqueId());
            if (charge.isValid()) charge.remove();
        }
    }

    void tickEnd(int tick) {
        lifts.entrySet().removeIf(entry -> {
            Lift lift = entry.getValue();
            return !lift.current(lift.room, tick) || !lift.room.alive.contains(entry.getKey());
        });
        primed.clear();
        if (shots.isEmpty()) return;
        for (Shot shot : List.copyOf(shots.values())) {
            WindCharge charge = shot.charge;
            if (!charge.isValid() || charge.isDead() || !shot.current()) {
                shots.remove(charge.getUniqueId());
                continue;
            }
            ArenaBounds area = plugin.duels.bounds(shot.room);
            Location to = charge.getLocation();
            BarrierContact hit = BarrierContact.first(area, shot.previous, to);
            if (hit == null) {
                shot.previous = to;
                continue;
            }
            collide(shot, hit, to);
        }
    }

    static Location slide(ArenaBounds area, Location from, Location to, int ceiling) {
        if (!area.allowsMovement(from, ceiling) || from.toVector().distanceSquared(to.toVector()) > 16) return null;
        BarrierContact hit = BarrierContact.first(area, from, to);
        if (hit == null) return null;
        Location dest = hit.impact(from, to);
        dest.setY(to.getY());
        dest.subtract(hit.nx() * .0001, 0, hit.nz() * .0001);
        if (!area.allowsMovement(dest, ceiling)) return null;
        double tx = to.getX() - dest.getX(), tz = to.getZ() - dest.getZ();
        double outward = tx * hit.nx() + tz * hit.nz();
        if (hit.nx() * hit.nx() + hit.nz() * hit.nz() > 1.5) return dest;
        Location tangent = dest.clone().add(tx - outward * hit.nx(), 0, tz - outward * hit.nz());
        return area.allowsMovement(tangent, ceiling) && BarrierContact.first(area, dest, tangent) == null ? tangent : dest;
    }

    Location slide(Player player, Room room, ArenaBounds area, Location from, Location to) {
        Lift lift = lifts.get(player.getUniqueId());
        if (lift == null || !lift.current(room, Bukkit.getCurrentTick()) || to.getY() <= from.getY()) return null;
        Location dest = slide(area, from, to, room.world.getMaxHeight());
        if (dest == null) return null;
        Vector delta = dest.toVector().subtract(from.toVector());
        if (player.wouldCollideUsing(player.getBoundingBox().shift(delta))) return null;
        return dest;
    }

    void close() {
        shots.clear();
        primed.clear();
        lifts.clear();
    }
}
