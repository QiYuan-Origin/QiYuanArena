package cn.qiyuan.arena;

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.util.Vector;
import org.bukkit.craftbukkit.entity.CraftEnderPearl;
import org.bukkit.craftbukkit.entity.CraftWindCharge;

/** Match-scoped pearl/wind-charge collision assistance and Spear-Mace wind reset. */
final class PvpWind implements Listener {
    private static final double NEAR_GROUND = 2.5;

    private final ArenaPlugin plugin;
    final PvpWindWall wall;
    private final Map<UUID, Flight<EnderPearl>> pearls = new HashMap<>();
    private final Map<UUID, Flight<WindCharge>> winds = new HashMap<>();
    private final Map<UUID, LaunchIntent> launchIntents = new HashMap<>();
    private final Map<UUID, ResetShot> resetShots = new HashMap<>();
    private final Map<UUID, Integer> hitTicks = new HashMap<>();

    PvpWind(ArenaPlugin plugin) {
        this.plugin = plugin;
        this.wall = new PvpWindWall(plugin);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void playerLaunch(PlayerLaunchProjectileEvent event) {
        if (!(event.getProjectile() instanceof WindCharge wind)) return;
        Player player = event.getPlayer();
        Room room = plugin.pvp.active(player);
        Object loan = null;
        if (room == null) {
            if (!plugin.profiles.validWind(player, event.getItemStack())) return;
            loan = plugin.profiles.activeToken(player);
            if (loan == null) return;
        } else if (!isMomentumMatch(room) || !room.pvp.momentum()) return;
        double fallSpeed = motion(player, loan).getY();
        float pitch = player.getEyeLocation().getPitch();
        if (!PvpWindMath.momentumResetEligible(fallSpeed, pitch, Double.POSITIVE_INFINITY)) return;
        launchIntents.put(wind.getUniqueId(), new LaunchIntent(player, room, room == null ? 0 : room.generation, loan,
                Bukkit.getCurrentTick(), fallSpeed, pitch));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (!(projectile.getShooter() instanceof Player shooter)) return;
        Room room = plugin.pvp.active(shooter);
        if (room != null && projectile.getWorld() != room.world) return;
        if (room != null && projectile instanceof EnderPearl pearl)
            pearls.put(pearl.getUniqueId(), new Flight<>(pearl, shooter, room));
        if (!(projectile instanceof WindCharge wind)) return;
        if (room != null) winds.put(wind.getUniqueId(), new Flight<>(wind, shooter, room));

        LaunchIntent intent = launchIntents.remove(wind.getUniqueId());
        if (intent == null || intent.player != shooter || intent.room != room) return;
        if (room == null) {
            if (intent.loan == null || plugin.profiles.activeToken(shooter) != intent.loan) return;
        } else if (intent.generation != room.generation || !isMomentumMatch(room) || !room.pvp.momentum()) return;
        resetShots.put(wind.getUniqueId(), new ResetShot(wind, shooter, room, intent.generation, intent.loan,
                intent.tick, intent.verticalVelocity, intent.pitch));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void hit(ProjectileHitEvent event) {
        UUID id = event.getEntity().getUniqueId();
        if (pearls.containsKey(id) || winds.containsKey(id) || resetShots.containsKey(id)) hitTicks.put(id, Bukkit.getCurrentTick());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void tickEnd(ServerTickEndEvent event) {
        // Use the same clock as launch and hit. Paper also maintains an instance tickCount.
        int tick = Bukkit.getCurrentTick();
        wall.tickEnd(tick);
        applyMomentumResets(tick);
        assistExpandedCollisions(tick);
        cleanup(tick);
    }

    /** Called by the shared per-tick engine for prompt cleanup between tick-end events. */
    void tick() {
        pearls.values().removeIf(flight -> !current(flight));
        winds.values().removeIf(flight -> !current(flight));
        resetShots.values().removeIf(shot -> !current(shot));
        int tick = Bukkit.getCurrentTick();
        launchIntents.values().removeIf(intent -> tick - intent.tick > 2);
        hitTicks.values().removeIf(hitTick -> tick - hitTick > 2);
    }

    void close() {
        wall.close();
        pearls.clear();
        winds.clear();
        launchIntents.clear();
        resetShots.clear();
        hitTicks.clear();
    }

    private void applyMomentumResets(int tick) {
        if (resetShots.isEmpty()) return;
        for (ResetShot shot : List.copyOf(resetShots.values())) {
            if (tick == shot.launchTick) continue;
            if (tick - shot.launchTick != 1 || !current(shot)) {
                resetShots.remove(shot.wind.getUniqueId());
                continue;
            }
            if (hitTicks.containsKey(shot.wind.getUniqueId()) || motion(shot.player, shot.loan).getY() >= 0) {
                resetShots.remove(shot.wind.getUniqueId());
                continue;
            }
            double groundDistance = groundDistance(shot.player);
            if (!PvpWindMath.momentumResetEligible(shot.verticalVelocity, shot.pitch, groundDistance)) {
                resetShots.remove(shot.wind.getUniqueId());
                continue;
            }

            Vector velocity = motion(shot.player, shot.loan).setY(0);
            shot.player.setVelocity(velocity);
            shot.player.setFallDistance(0);
            // Vanilla owns the original inventory consumption. Discard only the successful
            // projectile after applying the reset so its later burst cannot be double-applied.
            // Removing the uncollided projectile also suppresses its vanilla impact sound.
            // Use the charge's last position and play just the sound, with no second impulse.
            Location impact = shot.wind.getLocation();
            shot.wind.remove();
            resetShots.remove(shot.wind.getUniqueId());
            winds.remove(shot.wind.getUniqueId());
            ThreadLocalRandom random = ThreadLocalRandom.current();
            float pitch = PvpWindMath.vanillaWindBurstPitch(random.nextFloat(), random.nextFloat());
            impact.getWorld().playSound(impact, Sound.ENTITY_WIND_CHARGE_WIND_BURST, SoundCategory.BLOCKS, 1f, pitch);
        }
    }

    private void assistExpandedCollisions(int tick) {
        if (pearls.isEmpty() || winds.isEmpty()) return;
        List<Flight<WindCharge>> activeWinds = new ArrayList<>(winds.values());
        for (Flight<EnderPearl> pearlFlight : List.copyOf(pearls.values())) {
            if (!current(pearlFlight) || hitTicks.getOrDefault(pearlFlight.projectile.getUniqueId(), Integer.MIN_VALUE) == tick)
                continue;
            Room room = pearlFlight.room;
            double extra = room.pvp.pearlRadius() + room.pvp.windRadius();
            if (extra <= 0) continue;

            CraftEnderPearl craftPearl = (CraftEnderPearl) pearlFlight.projectile;
            var pearlHandle = craftPearl.getHandle();
            Vec3 pearlTo = pearlHandle.position();
            Vec3 pearlFrom = pearlHandle.oldPosition();
            if (!finite(pearlFrom) || !finite(pearlTo) || pearlFrom.distanceToSqr(pearlTo) > 64) continue;
            double blockFraction = firstBlockFraction(pearlHandle, pearlFrom, pearlTo);
            ArenaBounds bounds = plugin.duels.bounds(room);
            BarrierContact barrier = bounds.bounded() ? BarrierContact.first(bounds,
                    new Location(room.world, pearlFrom.x, pearlFrom.y, pearlFrom.z),
                    new Location(room.world, pearlTo.x, pearlTo.y, pearlTo.z)) : null;

            Flight<WindCharge> firstFlight = null;
            double firstFraction = Double.POSITIVE_INFINITY;
            for (Flight<WindCharge> windFlight : activeWinds) {
                WindCharge wind = windFlight.projectile;
                if (windFlight.room != room || windFlight.generation != pearlFlight.generation
                        || !current(windFlight) || hitTicks.getOrDefault(wind.getUniqueId(), Integer.MIN_VALUE) == tick
                        || !pearlFlight.projectile.canHitEntity(wind)) continue;

                CraftWindCharge craftWind = (CraftWindCharge) wind;
                var windHandle = craftWind.getHandle();
                Vec3 windTo = windHandle.position();
                Vec3 windFrom = windHandle.oldPosition();
                if (!finite(windFrom) || !finite(windTo) || windFrom.distanceToSqr(windTo) > 64) continue;
                AABB box = windHandle.getBoundingBox();
                double margin = ProjectileUtil.computeMargin(pearlHandle) + extra;
                double fraction = PvpWindMath.firstIntersection(point(pearlFrom), point(pearlTo), point(windFrom), point(windTo),
                        box.minX - windTo.x, box.minY - windTo.y, box.minZ - windTo.z,
                        box.maxX - windTo.x, box.maxY - windTo.y, box.maxZ - windTo.z, margin);
                if (!Double.isFinite(fraction) || fraction >= firstFraction) continue;
                if (Double.isFinite(blockFraction) && blockFraction <= fraction + 1.0E-7) continue;
                if (barrier != null && barrier.fraction() <= fraction + 1.0E-7) continue;
                firstFraction = fraction;
                firstFlight = windFlight;
            }
            if (firstFlight == null || !current(firstFlight)) continue;

            Vec3 impact = pearlFrom.add(pearlTo.subtract(pearlFrom).scale(firstFraction));
            pearlHandle.setOldPosAndRot(pearlFrom, pearlHandle.getYRot(), pearlHandle.getXRot());
            pearlFlight.projectile.hitEntity(firstFlight.projectile, new Vector(impact.x, impact.y, impact.z));
        }
    }

    private double firstBlockFraction(net.minecraft.world.entity.projectile.Projectile pearl, Vec3 from, Vec3 to) {
        BlockHitResult block = pearl.level().clipIncludingBorder(new ClipContext(from, to,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pearl));
        if (block.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return Double.NaN;
        double full = from.distanceTo(to);
        return full < 1.0E-9 ? Double.NaN : from.distanceTo(block.getLocation()) / full;
    }

    private void cleanup(int tick) {
        pearls.values().removeIf(flight -> !current(flight));
        winds.values().removeIf(flight -> !current(flight));
        resetShots.values().removeIf(shot -> !current(shot) || tick - shot.launchTick > 3);
        launchIntents.values().removeIf(intent -> tick - intent.tick > 2);
        hitTicks.values().removeIf(hitTick -> tick - hitTick > 2);
    }

    private boolean current(Flight<?> flight) {
        return flight.projectile.isValid() && !flight.projectile.isDead()
                && flight.generation == flight.room.generation && flight.room.world == flight.projectile.getWorld()
                && flight.room.world == flight.shooter.getWorld()
                && flight.shooter.equals(flight.projectile.getShooter())
                && plugin.pvp.active(flight.shooter) == flight.room;
    }

    private static Vector motion(Player player, Object loan) {
        if (loan == null) return player.getVelocity();
        // For a real client the last received displacement tracks free fall and strafing.
        var v = ((org.bukkit.craftbukkit.entity.CraftPlayer)player).getHandle().getKnownMovement();
        return new Vector(v.x, v.y, v.z);
    }

    private boolean current(ResetShot shot) {
        if (shot.room == null) {
            return shot.loan != null && shot.player.isOnline() && shot.wind.isValid() && !shot.wind.isDead()
                    && shot.wind.getWorld() == shot.player.getWorld() && shot.player.equals(shot.wind.getShooter())
                    && plugin.profiles.activeToken(shot.player) == shot.loan;
        }
        return shot.wind.isValid() && !shot.wind.isDead() && shot.generation == shot.room.generation
                && shot.room.world == shot.wind.getWorld() && shot.room.world == shot.player.getWorld()
                && shot.player.isOnline() && shot.player.equals(shot.wind.getShooter())
                && plugin.pvp.active(shot.player) == shot.room && isMomentumMatch(shot.room) && shot.room.pvp.momentum();
    }

    private static boolean isMomentumMatch(Room room) {
        return room != null && "spearmace".equals(room.matchKey);
    }

    private static double groundDistance(Player player) {
        Location start = player.getLocation();
        var hit = player.getWorld().rayTraceBlocks(start, new Vector(0, -1, 0), NEAR_GROUND,
                org.bukkit.FluidCollisionMode.NEVER, true);
        return hit == null ? Double.POSITIVE_INFINITY : start.toVector().distance(hit.getHitPosition());
    }

    private static PvpWindMath.Point point(Vec3 vector) {
        return new PvpWindMath.Point(vector.x, vector.y, vector.z);
    }

    private static boolean finite(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    private record Flight<T extends Projectile>(T projectile, Player shooter, Room room, int generation) {
        Flight(T projectile, Player shooter, Room room) {
            this(projectile, shooter, room, room.generation);
        }
    }

    private record LaunchIntent(Player player, Room room, int generation, Object loan, int tick,
                                double verticalVelocity, float pitch) { }

    private record ResetShot(WindCharge wind, Player player, Room room, int generation, Object loan, int launchTick,
                             double verticalVelocity, float pitch) { }
}
