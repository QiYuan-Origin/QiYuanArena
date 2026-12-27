package cn.qiyuan.arena;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.projectile.ProjectileDeflection;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.craftbukkit.entity.CraftAbstractArrow;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpectralArrow;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataHolder;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Adds a moving-player intersection only when the completed native arrow step had no hit. */
final class PvpArrows implements Listener {
    private static final double MAX_PLAYER_STEP_SQUARED = 16.0;
    private static final double MIN_STEP_SQUARED = 1.0E-10;
    private final ArenaPlugin plugin;
    private final String namespace;
    private final Map<UUID, Flight> flights = new HashMap<>();
    private Map<UUID, Fighter> priorFighters = Map.of();
    private final Set<UUID> teleports = new HashSet<>();

    private record Fighter(Player player, Room room, int generation, BoundingBox box) { }
    private record Step(Vec3 position, Vec3 velocity, int age, boolean water) {
        static Step read(AbstractArrow arrow) {
            return new Step(arrow.position(), arrow.getDeltaMovement(), arrow.tickCount, arrow.isInWater());
        }
    }
    private record Candidate(Player player, double time) { }
    private static final class Flight {
        final CraftAbstractArrow entity;
        final Player shooter;
        final Room room;
        final int generation;
        final boolean crossbow;
        final boolean sweep;
        final Set<UUID> compensated = new HashSet<>();
        Map<UUID, Fighter> launchFighters;
        Step previous;
        boolean nativeHit;
        UUID contact;
        Vector incoming;
        final Set<UUID> blocked = new HashSet<>();

        Flight(CraftAbstractArrow entity, Player shooter, Room room, boolean crossbow) {
            this.crossbow = crossbow;
            this.sweep = room.pvp.arrows() || room.pvp.arrowRules().margin(1,crossbow)>0
                    || room.pvp.arrowRules().mode()==ArrowRules.Mode.CUSTOM;
            this.entity = entity;
            this.shooter = shooter;
            this.room = room;
            this.generation = room.generation;
        }
    }

    private final ArrowVisuals visuals;

    PvpArrows(ArenaPlugin plugin, ArrowVisuals visuals) {
        this.visuals = visuals;
        this.plugin = plugin;
        namespace = new NamespacedKey(plugin, "pvp_arrows").getNamespace();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void shot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !(event.getProjectile() instanceof CraftAbstractArrow arrow)
                || !(arrow instanceof Arrow || arrow instanceof SpectralArrow)) return;
        ItemStack bow = event.getBow();
        if (bow == null || bow.getType() != Material.BOW && bow.getType() != Material.CROSSBOW) return;
        Room room = plugin.pvp.active(player);
        if (room == null || special(bow) || special(event.getConsumable()) || special(arrow)) return;
        // Visibility is independent of the optional moving-target collision correction.
        var rules=room.pvp.arrowRules();
        boolean crossbow=bow.getType()==Material.CROSSBOW;
        if (rules.visuals()) visuals.launch(arrow, predictedFlight(player, room, arrow));
        Flight flight = new Flight(arrow, player, room, crossbow);
        if (!flight.sweep && !rules.shield() && !rules.knockback() && !rules.visuals()) return;
        flight.previous = Step.read(arrow.getHandle());
        flight.launchFighters = flight.sweep ? snapshot(room) : Map.of();
        flights.put(arrow.getUniqueId(), flight);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent event) {
        Flight flight = flights.get(event.getEntity().getUniqueId());
        if (flight == null || special(flight.entity)) return;
        if (flight.previous == null) {
            flight.previous = Step.read(flight.entity.getHandle());
            flight.launchFighters = snapshot(flight.room);
        }
    }

    // Estimate only the opening two ticks of a direct shot. Never change the actual projectile.
    private double predictedFlight(Player shooter, Room room, CraftAbstractArrow arrow) {
        if (arrow.getPierceLevel() != 0) return 0;
        var handle = arrow.getHandle();
        Vec3 start = handle.position(), velocity = handle.getDeltaMovement();
        double speed = velocity.length();
        if (speed < 0.5 || handle.isInWater()) return 0;
        Vec3 end = start.add(velocity.scale(2.15));
        double first = Double.POSITIVE_INFINITY;
        boolean shield=false;
        for (UUID id : room.alive) {
            if (id.equals(shooter.getUniqueId()) || !(Bukkit.getPlayer(id) instanceof CraftPlayer target)
                    || target.getWorld() != shooter.getWorld()) continue;
            var hit = target.getHandle().getBoundingBox().inflate(0.1).clip(start, end);
            if (hit.isPresent() && hit.get().distanceTo(start)<first) {
                first=hit.get().distanceTo(start);
                shield=target.isBlocking();
            }
        }
        if (!Double.isFinite(first)) return 0;
        var block = handle.level().clipIncludingBorder(new ClipContext(start,
                start.add(velocity.scale(first / speed)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, handle));
        // Keep the true launch origin for a possible rebound (negative = no camera offset).
        return block.getType() == HitResult.Type.MISS ? (shield?-first:first) / speed : 0;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void visualContact(ProjectileHitEvent event) {
        if (event.getHitEntity() != null && event.getEntity() instanceof CraftAbstractArrow arrow
                && arrow.getPierceLevel() == 0 && !special(arrow)) {
            visuals.contact(arrow.getUniqueId(), arrow.getHandle().position());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void nativeHit(ProjectileHitEvent event) {
        Flight flight = flights.get(event.getEntity().getUniqueId());
        if (flight == null || flight.entity != event.getEntity()) return;
        flight.nativeHit = true;
        if (event.isCancelled() || !(event.getHitEntity() instanceof Player target)
                || !live(flight, flight.entity.getHandle()) || plugin.pvp.active(target) != flight.room || special(flight.entity)) return;
        var arrow = flight.entity.getHandle();
        UUID id = target.getUniqueId();
        if (flight.room.pvp.arrowRules().shield() && flight.blocked.contains(id)) {
            // Paper can report a second collision while a deflected arrow is still inside
            // the expanded player box. Let the rebound travel out, without another hit.
            event.setCancelled(true);
            Vec3 start = arrow.position(), end = start.add(arrow.getDeltaMovement());
            var clip = arrow.level().clipIncludingBorder(new ClipContext(start,end,
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,arrow));
            if (clip.getType() == HitResult.Type.MISS) arrow.setPos(end);
            arrow.needsSync = true;
            return;
        }
        flight.contact = id;
        flight.incoming = flight.entity.getVelocity().clone();
        if (target == flight.shooter || !flight.room.friendlyFire
                && Objects.equals(flight.room.members.get(id),flight.room.members.get(flight.shooter.getUniqueId()))) return;
        double yaw = ((CraftPlayer) target).getHandle().getYHeadRot();
        if (flight.room.pvp.arrowRules().shield() && !LegacyKits.active(flight.room) && PvpArrowsGeometry.frontShield(target.isBlocking(),arrow.getPierceLevel(),yaw,flight.incoming)) {
            Vector at = vector(arrow.position());
            Vector corrected = PvpArrowsGeometry.shieldContact(at,target.getLocation().toVector(),flight.incoming,yaw);
            if (corrected != at) {
                arrow.setPos(corrected.getX(),corrected.getY(),corrected.getZ());
                arrow.needsSync = true;
            }
        }
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void blocked(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof CraftAbstractArrow arrow) || !(event.getEntity() instanceof Player target)
                || arrow.getPierceLevel() > 0) return;
        Flight flight = flights.get(arrow.getUniqueId());
        if (flight == null || flight.entity != arrow || !target.getUniqueId().equals(flight.contact)
                || plugin.pvp.active(target) != flight.room || !live(flight,arrow.getHandle()) || special(arrow)) return;
        var block = EntityDamageEvent.DamageModifier.BLOCKING;
        if (event.isApplicable(block) && event.getDamage(block) < 0 && flight.blocked.add(target.getUniqueId())
                && flight.room.pvp.arrowRules().visuals()) {
            visuals.blocked(arrow);
        }
    }

    // Native hits and compensated contacts both enter LivingEntity.knockback here.
    // Punch uses a separate PUSH event after this one and must not be applied twice.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void arrowKnockback(EntityKnockbackEvent event) {
        if (event.getCause() != EntityKnockbackEvent.Cause.ENTITY_ATTACK
                || !(event instanceof EntityPushedByEntityAttackEvent pushed)
                || !(pushed.getPushedBy() instanceof CraftAbstractArrow arrow)
                || !(event.getEntity() instanceof Player target)) return;
        Flight flight = flights.get(arrow.getUniqueId());
        if (flight == null || flight.entity != arrow || flight.shooter == target || special(arrow)
                || !live(flight, arrow.getHandle()) || plugin.pvp.active(target) != flight.room
                || !flight.room.friendlyFire && Objects.equals(flight.room.members.get(target.getUniqueId()),
                        flight.room.members.get(flight.shooter.getUniqueId()))) return;
        if (flight.room.pvp.arrowRules().shield() && flight.blocked.contains(target.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (!flight.room.pvp.arrowRules().knockback() || !target.getUniqueId().equals(flight.contact) || flight.incoming == null) return;
        Vector delta = event.getKnockback();
        Vector corrected = PvpArrowsGeometry.forwardImpact(flight.incoming, target.getVelocity(), delta);
        if (corrected != delta) event.setKnockback(corrected);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) {
        if (plugin.pvp.active(event.getPlayer()) != null) teleports.add(event.getPlayer().getUniqueId());
    }

    private boolean special(ItemStack item) {
        return item != null && hasAbilityData(item.getItemMeta());
    }

    private boolean special(CraftAbstractArrow arrow) {
        return hasAbilityData(arrow);
    }

    private boolean hasAbilityData(PersistentDataHolder holder) {
        if (holder == null) return false;
        for (NamespacedKey key : holder.getPersistentDataContainer().getKeys()) {
            if (key.getNamespace().equals(namespace)
                    && key.getKey().startsWith("flash_")) return true;
        }
        return false;
    }

    private static Fighter fighter(Player player, Room room) {
        return new Fighter(player, room, room.generation, player.getBoundingBox());
    }

    private Map<UUID, Fighter> snapshot(Room room) {
        Map<UUID, Fighter> result = new HashMap<>();
        snapshot(room, result);
        return result;
    }

    private void snapshot(Room room, Map<UUID,Fighter> result) {
        for (UUID id : room.alive) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && plugin.pvp.active(player) == room)
                result.put(id, fighter(player, room));
        }
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void endTick(com.destroystokyo.paper.event.server.ServerTickEndEvent event) {
        visuals.finishTick();
    }

    void tick() {
        visuals.expire();
        if (flights.isEmpty()) {
            priorFighters = Map.of();
            teleports.clear();
            return;
        }
        Map<UUID, Fighter> current = new HashMap<>();
        Set<Room> seen = new HashSet<>();
        for (Flight flight : flights.values()) {
            if (flight.sweep && flight.blocked.isEmpty() && seen.add(flight.room)) snapshot(flight.room, current);
        }

        // Damage and hit callbacks can launch or remove another arrow synchronously.
        // Iterate a snapshot so those callbacks can leave tracks for the following tick.
        for (Flight flight : List.copyOf(flights.values())) {
            AbstractArrow arrow = flight.entity.getHandle();
            UUID id = flight.entity.getUniqueId();
            if (!live(flight, arrow)) {
                flights.remove(id, flight);
                continue;
            }
            Step now = Step.read(arrow);
            Step previous = flight.previous;
            boolean nativeHit = flight.nativeHit;
            flight.nativeHit = false;
            Map<UUID, Fighter> before = flight.launchFighters != null ? flight.launchFighters : priorFighters;
            // A just-launched arrow might still be awaiting its first entity tick.
            if (previous != null && now.age() == previous.age() && !nativeHit
                    && now.position().equals(previous.position()) && now.velocity().equals(previous.velocity())) continue;
            flight.launchFighters = null;
            if (flight.sweep && previous != null && !nativeHit && flight.blocked.isEmpty() && ordinary(arrow, previous, now)) {
                compensate(flight, arrow, previous, now, before, current);
            }
            flight.nativeHit = false;
            if (live(flight, arrow)) flight.previous = Step.read(arrow);
            else flights.remove(id, flight);
        }
        priorFighters = current;
        teleports.clear();
    }

    private boolean live(Flight flight, AbstractArrow arrow) {
        return !arrow.isRemoved() && !arrow.isInGround() && !arrow.isNoPhysics()
                && flight.entity.isValid() && flight.entity.getWorld() == flight.room.world
                && flight.entity.getShooter() instanceof Player shooter
                && shooter.getUniqueId().equals(flight.shooter.getUniqueId())
                && flight.room.generation == flight.generation
                && plugin.pvp.active(flight.shooter) == flight.room;
    }

    private static boolean ordinary(AbstractArrow arrow, Step previous, Step now) {
        if (previous.water() || now.water() || now.age() != previous.age() + 1
                || previous.velocity().lengthSqr() <= MIN_STEP_SQUARED) return false;
        Vec3 expected = previous.velocity().scale(0.99F).add(0.0, -arrow.getGravity(), 0.0);
        return PvpArrowsGeometry.ordinaryStep(vector(now.position().subtract(previous.position())), vector(previous.velocity()))
                && PvpArrowsGeometry.ordinaryStep(vector(now.velocity()), vector(expected));
    }

    private void compensate(Flight flight, AbstractArrow arrow, Step previous, Step now,
                            Map<UUID, Fighter> before, Map<UUID, Fighter> current) {
        Vector start = vector(previous.position());
        Vector end = vector(now.position());
        List<Candidate> candidates = new ArrayList<>();
        for (Map.Entry<UUID, Fighter> entry : current.entrySet()) {
            UUID id = entry.getKey();
            Fighter target = entry.getValue();
            Fighter old = before.get(id);
            if (target.player() == flight.shooter || target.room() != flight.room || target.generation() != flight.generation
                    || old == null || old.room() != flight.room || old.generation() != flight.generation
                    || old.player() != target.player() || teleports.contains(id) || flight.compensated.contains(id)
                    || !flight.room.friendlyFire && Objects.equals(flight.room.members.get(id),
                            flight.room.members.get(flight.shooter.getUniqueId()))
                    || !arrow.canHitEntityPublic(((CraftPlayer) target.player()).getHandle())) continue;
            double movement = old.box().getCenter().distanceSquared(target.box().getCenter());
            if (movement > MAX_PLAYER_STEP_SQUARED) continue;
            double margin=flight.room.pvp.arrowRules().margin(now.age(),flight.crossbow);
            boolean moving=flight.room.pvp.arrows() && movement>MIN_STEP_SQUARED;
            if (!moving && margin <= ProjectileUtil.computeMargin(arrow)+1e-7) continue;
            double time = PvpArrowsGeometry.sweep(start,end,old.box(),target.box(),moving,margin);
            if (Double.isFinite(time)) candidates.add(new Candidate(target.player(), time));
        }
        if (candidates.isEmpty()) return;
        candidates.sort(Comparator.comparingDouble(Candidate::time).thenComparing(c -> c.player().getUniqueId()));

        HitResult block = arrow.level().clipIncludingBorder(new ClipContext(previous.position(), now.position(),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, arrow));
        double obstruction = fraction(block, previous.position(), previous.velocity().lengthSqr());
        // Vanilla already got first refusal during the actual step. Recheck current
        // colliders too, because entities or blocks may have moved after that step.
        Set<UUID> crossing = new HashSet<>();
        for (Candidate candidate : candidates) crossing.add(candidate.player().getUniqueId());
        var nativeEntities = ProjectileUtil.getManyEntityHitResult(arrow.level(), arrow, previous.position(),
                now.position(), new AABB(previous.position(), now.position()).inflate(1.25),
                entity -> !crossing.contains(entity.getUUID()) && arrow.canHitEntityPublic(entity), false);
        for (EntityHitResult hit : nativeEntities) {
            obstruction = Math.min(obstruction, fraction(hit, previous.position(), previous.velocity().lengthSqr()));
        }

        for (Candidate candidate : candidates) {
            if (!PvpArrowsGeometry.before(candidate.time(), obstruction)) break;
            Player target = candidate.player();
            if (!live(flight, arrow) || plugin.pvp.active(target) != flight.room || teleports.contains(target.getUniqueId())) continue;
            var targetHandle = ((CraftPlayer) target).getHandle();
            if (!arrow.canHitEntityPublic(targetHandle)) continue;
            Vec3 impact = previous.position().lerp(now.position(), candidate.time());
            flight.compensated.add(target.getUniqueId());
            arrow.setPos(impact);
            arrow.setDeltaMovement(previous.velocity());
            ProjectileDeflection deflection = arrow.preHitTargetOrDeflectSelf(new EntityHitResult(targetHandle, impact));
            arrow.needsSync = true;
            if (!live(flight, arrow) || !arrow.position().equals(impact)) break;
            Vec3 outgoing = arrow.getDeltaMovement();
            if (deflection != ProjectileDeflection.NONE || !outgoing.equals(previous.velocity())) {
                // A shield or another native effect turned the arrow around at impact.
                // Leave it there and apply the tail of the same native air tick.
                arrow.setDeltaMovement(outgoing.scale(0.99F).add(0.0, -arrow.getGravity(), 0.0));
                break;
            }
            if (arrow.getPierceLevel() <= 0) {
                // A canceled native hit leaves a non-piercing arrow at the contact
                // point, while the regular tick still applies air drag and gravity.
                arrow.setDeltaMovement(outgoing.scale(0.99F).add(0.0, -arrow.getGravity(), 0.0));
                break;
            }
            // Canceled hits and un-deflected piercing arrows continue along the
            // already completed native line, with any piercing logic owned by NMS.
            arrow.setPos(now.position());
            arrow.setDeltaMovement(now.velocity());
        }
    }

    private static double fraction(HitResult hit, Vec3 start, double lengthSquared) {
        return hit.getType() == HitResult.Type.MISS ? Double.POSITIVE_INFINITY
                : Math.sqrt(hit.getLocation().distanceToSqr(start) / lengthSquared);
    }

    private static Vector vector(Vec3 vector) {
        return new Vector(vector.x(), vector.y(), vector.z());
    }

    void close() {
        visuals.clear();
        flights.clear();
        priorFighters = Map.of();
        teleports.clear();
    }
}
