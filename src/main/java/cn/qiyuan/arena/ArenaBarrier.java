package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.util.Vector;

/** A full-height wall in the current match instance. No template writes or chunk scans. */
final class ArenaBarrier implements Listener {
    private static final Particle.DustOptions ARC = new Particle.DustOptions(Color.fromRGB(0x92E9FF), .77f);
    private final ArenaPlugin plugin;
    private final Map<UUID, Flight> flights = new HashMap<>();
    private int frame;

    private ArenaBarrier(ArenaPlugin plugin) { this.plugin = plugin; }

    static void install(ArenaPlugin plugin) {
        var barrier = new ArenaBarrier(plugin);
        Bukkit.getPluginManager().registerEvents(barrier, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, barrier::tick, 1L, 1L);
    }

    private static final class Flight {
        final Room room;
        final int generation;
        final Player shooter;
        final EnderPearl pearl;
        Location previous;

        Flight(Room room, Player shooter, EnderPearl pearl, Location origin) {
            this.room = room;
            this.generation = room.generation;
            this.shooter = shooter;
            this.pearl = pearl;
            previous = origin;
        }

        boolean current() {
            return generation == room.generation && room.state == Room.State.PLAYING
                    && room.world == pearl.getWorld() && room.world == shooter.getWorld()
                    && shooter.isOnline() && room.alive.contains(shooter.getUniqueId())
                    && shooter.equals(pearl.getShooter());
        }

    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof EnderPearl pearl) || !(pearl.getShooter() instanceof Player owner)) return;
        Room room = plugin.games.room(owner);
        if (room == null || room.state != Room.State.PLAYING || room.world != pearl.getWorld()
                || room.world != owner.getWorld() || !room.alive.contains(owner.getUniqueId())) return;
        ArenaBounds area = plugin.duels.bounds(room);
        if (!area.bounded()) return;
        Location start = pearl.getLocation();
        // Flash can launch a pearl slightly in front of the eye, already beyond a close wall.
        if (!area.horizontal(start.getX(), start.getZ())) start = owner.getEyeLocation();
        flights.put(pearl.getUniqueId(), new Flight(room, owner, pearl, start));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void hit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof EnderPearl pearl)) return;
        Flight shot = flights.get(pearl.getUniqueId());
        if (shot == null) return;
        if (!shot.current()) {
            event.setCancelled(true);
            discard(shot);
            return;
        }
        Location end = pearl.getLocation();
        ArenaBounds area = plugin.duels.bounds(shot.room);
        var block = event.getHitBlock();
        if (block != null && !area.horizontal(block.getX() + .5, block.getZ() + .5)
                && event.getHitBlockFace() != null) {
            // Numerical hits on the inclusive face of a block are still inside by one ULP.
            end.subtract(event.getHitBlockFace().getDirection().multiply(.00001));
        }
        BarrierContact contact = BarrierContact.first(area, shot.previous, end);
        if (contact == null) return; // Normal block or entity hit within the arena.
        event.setCancelled(true);
        bounce(shot, area, contact, end, true);
    }

    private void tick() {
        // A replaced physical impact can synchronously register another projectile.
        if (!flights.isEmpty()) for (Flight shot : List.copyOf(flights.values())) {
            if (!shot.pearl.isValid() || shot.pearl.isDead()) {
                flights.remove(shot.pearl.getUniqueId());
                continue;
            }
            if (!shot.current()) {
                discard(shot);
                continue;
            }
            ArenaBounds area = plugin.duels.bounds(shot.room);
            Location end = shot.pearl.getLocation();
            BarrierContact contact = BarrierContact.first(area, shot.previous, end);
            if (contact != null) bounce(shot, area, contact, end, false);
            else if (!area.horizontal(end.getX(), end.getZ())) discard(shot);
            else shot.previous = end;
        }
        if (++frame % 6 != 0) return;
        for (Room room : plugin.games.rooms.values()) {
            if (room.state != Room.State.PLAYING || room.world == null || PitMap.active(room)) continue;
            ArenaBounds area = plugin.duels.bounds(room);
            if (!area.bounded()) continue;
            for (Player viewer : room.world.getPlayers()) {
                draw(viewer, area);
            }
        }
    }

    private void discard(Flight shot) {
        flights.remove(shot.pearl.getUniqueId());
        shot.pearl.remove();
    }

    private void bounce(Flight shot, ArenaBounds area, BarrierContact contact, Location end, boolean physical) {
        EnderPearl pearl = shot.pearl;
        Location point = contact.impact(shot.previous, end);
        shot.room.world.spawnParticle(Particle.ELECTRIC_SPARK, point, 10, .12, .25, .12, .06);
        if (!shot.room.pearlBounce) {
            discard(shot);
            return;
        }
        Location start = point.clone().subtract(contact.nx() * .04, 0, contact.nz() * .04);
        if (!area.horizontal(start.getX(), start.getZ())) start = shot.previous.clone();
        Vector velocity = contact.reflect(pearl.getVelocity());
        if (!physical) {
            // Keep the identity, gravity, item and owner of the original projectile.
            if (!pearl.teleport(start)) { discard(shot); return; }
            pearl.setVelocity(velocity);
            shot.previous = start;
            return;
        }
        // On Paper a cancelled block hit still runs ThrownEnderpearl.onHit. Discard
        // before the handler returns so vanilla cannot teleport or damage the shooter.
        var item = pearl.getItem().clone();
        boolean gravity = pearl.hasGravity(), left = pearl.hasLeftShooter();
        discard(shot);
        shot.room.world.spawn(start, EnderPearl.class, replacement -> {
            replacement.setShooter(shot.shooter);
            replacement.setItem(item);
            replacement.setGravity(gravity);
            replacement.setHasLeftShooter(left);
            replacement.setHasBeenShot(true);
            replacement.setVelocity(velocity);
        });
    }

    private void draw(Player viewer, ArenaBounds area) {
        Location here = viewer.getLocation();
        double dx = here.getX() - area.centerX(), dz = here.getZ() - area.centerZ();
        if (area.wallDistance(here.getX(), here.getZ()) > 9 || dx * dx + dz * dz < .0001
                || !area.horizontal(here.getX(), here.getZ())) return;
        // Render just the nearby window of the wall for each viewer. The collision
        // plane remains active at every altitude, even far beyond particle view range.
        double low = Math.max(area.minY(), here.getY() - 1.7);
        double high = Math.min(viewer.getWorld().getMaxHeight() - .01, here.getY() + 4.6);
        if (high <= low) return;
        // Anchor strands to the arena, not to the camera. Sample both sides of
        // corners against the same contour used for projectile impacts.
        double radius = area.radius() + 2;
        double spacing = 2.75 / radius;
        double angle = Math.rint(Math.atan2(dz, dx) / spacing) * spacing;
        Location centre = new Location(here.getWorld(), area.centerX(), here.getY(), area.centerZ());
        for (int k = -1; k <= 1; k++) {
            double a = angle + k * spacing;
            double ux = Math.cos(a), uz = Math.sin(a);
            double reach = area.square() ? Math.min((area.radiusX() + 2) / Math.abs(ux),
                    (area.radiusZ() + 2) / Math.abs(uz)) : radius;
            Location beyond = centre.clone().add(ux * reach, 0, uz * reach);
            BarrierContact hit = BarrierContact.first(area, centre, beyond);
            if (hit == null) continue;
            Location edge = hit.impact(centre, beyond);
            double phase = frame * .17 + a * 25;
            for (int i = 0; i <= 8; i++) {
                double offset = .23 * Math.sin(phase + i * 2.3) + .12 * Math.sin(phase * 2 - i * .87);
                double px = edge.getX() - hit.nz() * offset - .08 * hit.nx();
                double pz = edge.getZ() + hit.nx() * offset - .08 * hit.nz();
                double py = low + (high - low) * i / 8;
                viewer.spawnParticle(Particle.DUST, px, py, pz, 1, 0, 0, 0, 0, ARC);
                if (i == 2 || i == 6) viewer.spawnParticle(Particle.ELECTRIC_SPARK, px, py, pz, 2, .18, .22, .18, .02);
            }
        }
    }
}
