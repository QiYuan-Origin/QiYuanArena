package cn.qiyuan.arena;

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.AbstractProjectile;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Egg;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.SplashPotion;
import org.bukkit.entity.ThrownExpBottle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.potion.PotionType;
import org.bukkit.util.Vector;

/** Rebuild the original 1.8 launch before the tracker, arrow sweep and barrier see the projectile. */
final class LegacyProjectiles implements Listener {
    private final LegacyCombat combat;

    LegacyProjectiles(LegacyCombat combat) {
        this.combat = combat;
    }

    enum Shot {
        BOW(3, 0, 0), HOOK(1.5, 0, 0), THROW(1.5, 0, .03), SPLASH(.5, -20, .05), EXPERIENCE(.7, -20, .07);
        private final double speed, pitchOffset, gravity;
        Shot(double speed, double pitchOffset, double gravity) {
            this.speed = speed;
            this.pitchOffset = pitchOffset;
            this.gravity = gravity;
        }

        // EntityProjectile / EntityArrow / EntityFishingHook in 1.8 R3 all normalize
        // first and add independent Gaussian error before scaling. No rider velocity.
        Vector velocity(float yaw, float pitch, float draw, DoubleSupplier gaussian) {
            double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
            double horizontal = Math.cos(p);
            Vector direction = new Vector(-Math.sin(y) * horizontal,
                    -Math.sin(Math.toRadians(pitch + pitchOffset)), Math.cos(y) * horizontal).normalize();
            direction.add(new Vector(gaussian.getAsDouble(), gaussian.getAsDouble(), gaussian.getAsDouble()).multiply(.0075));
            return direction.multiply(speed * (this == BOW ? draw : 1));
        }

        // ThrowableProjectile in 1.21.11 applies gravity and drag before the
        // first move. In 1.8 the first move used the full launch vector.
        Vector beforeFirstTick(Vector movement, boolean water) {
            if (gravity == 0) return movement;
            var initial = movement.clone().multiply(1d / (water ? .8f : .99f));
            return initial.setY(initial.getY() + gravity);
        }
    }

    // Paper fires each of these before adding the entity. Avoid a second pass at
    // ProjectileLaunchEvent, which also receives synthetic/context-free launches.
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void bow(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player) || !(event.getProjectile() instanceof Arrow arrow)
                || event.getBow() == null || event.getBow().getType() != Material.BOW
                || event.getConsumable() != null && event.getConsumable().getType() != Material.ARROW
                || !(event.getForce() > 0 && event.getForce() <= 1)) return;
        launch(player, arrow, Shot.BOW, event.getForce());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void cast(PlayerFishEvent event) {
        if (event.getState() == PlayerFishEvent.State.FISHING)
            launch(event.getPlayer(), event.getHook(), Shot.HOOK, 1);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void thrown(PlayerLaunchProjectileEvent event) {
        Projectile projectile = event.getProjectile();
        Shot kind = switch (projectile) {
            case Snowball ignored -> Shot.THROW;
            case Egg ignored -> Shot.THROW;
            case EnderPearl ignored -> Shot.THROW;
            case ThrownExpBottle ignored -> Shot.EXPERIENCE;
            case SplashPotion ignored -> Shot.SPLASH;
            default -> null;
        };
        if (kind != null && launch(event.getPlayer(), projectile, kind, 1)
                && projectile instanceof SplashPotion potion) restoreDuration(potion);
    }

    static Vector origin(Vector eye, float yaw, Predicate<Vector> blocked) {
        double angle = Math.toRadians(yaw);
        var center = eye.clone().subtract(new Vector(0, .1, 0));
        var hand = center.clone().subtract(new Vector(.16 * Math.cos(angle), 0, .16 * Math.sin(angle)));
        if (!blocked.test(hand)) return hand;
        if (!blocked.test(center)) return center;
        // A full-height arrow can just touch a two-block ceiling. Keep this
        // fallback close to eye level, including when the shooter is crouching.
        var lower = center.clone().subtract(new Vector(0, .0625, 0));
        return blocked.test(lower) ? center : lower;
    }

    private boolean launch(Player owner, Projectile projectile, Shot kind, float draw) {
        Room room = combat.active(owner);
        if (room == null || room.settling || projectile.getWorld() != room.world
                || projectile.getShooter() != owner || !(projectile instanceof AbstractProjectile craft)) return false;
        var eye = owner.getEyeLocation();
        Vector velocity = kind.velocity(eye.getYaw(), eye.getPitch(), draw, ThreadLocalRandom.current()::nextGaussian);
        NativeShot.apply(craft, eye.toVector(), eye.getYaw(), kind.beforeFirstTick(velocity, projectile.isInWater()));
        return true;
    }

    private static final class NativeShot {
        static void apply(AbstractProjectile craft, Vector eye, float yaw, Vector velocity) {
            var entity = craft.getHandle();
            // Check only block shapes. A hand launch normally overlaps its owner.
            Vector start = origin(eye, yaw, position -> {
                var bounds = entity.getBoundingBox().move(position.getX() - entity.getX(),
                        position.getY() - entity.getY(), position.getZ() - entity.getZ());
                return entity.level().getBlockCollisions(entity, bounds).iterator().hasNext();
            });
            double horizontal = Math.hypot(velocity.getX(), velocity.getZ());
            entity.snapTo(start.getX(), start.getY(), start.getZ(),
                    (float) Math.toDegrees(Math.atan2(velocity.getX(), velocity.getZ())),
                    (float) Math.toDegrees(Math.atan2(velocity.getY(), horizontal)));
            entity.setDeltaMovement(velocity.getX(), velocity.getY(), velocity.getZ());
        }
    }

    // 1.8 PotionBrewer shortened the brewed duration before distance falloff.
    // Keep instant healing/harming, custom payloads and post-1.8 potions intact.
    static int splashTicks(PotionType type) {
        int ticks = switch (type) {
            case FIRE_RESISTANCE, INVISIBILITY, LEAPING, NIGHT_VISION, STRENGTH, SWIFTNESS, WATER_BREATHING -> 3600;
            case LONG_FIRE_RESISTANCE, LONG_INVISIBILITY, LONG_LEAPING, LONG_NIGHT_VISION,
                    LONG_STRENGTH, LONG_SWIFTNESS, LONG_WATER_BREATHING -> 9600;
            case STRONG_LEAPING, STRONG_STRENGTH, STRONG_SWIFTNESS, SLOWNESS, WEAKNESS -> 1800;
            case LONG_SLOWNESS, LONG_WEAKNESS -> 4800;
            case POISON, REGENERATION -> 900;
            case LONG_POISON, LONG_REGENERATION -> 2400;
            case STRONG_POISON, STRONG_REGENERATION -> 450;
            case null, default -> 0;
        };
        return ticks == 0 ? 0 : (int) Math.round(ticks * .75 + .5);
    }

    private static void restoreDuration(SplashPotion potion) {
        var meta = potion.getPotionMeta();
        PotionType type = meta.getBasePotionType();
        int ticks = splashTicks(type);
        if (ticks == 0 || type == null || meta.hasCustomEffects()) return;
        var effects = type.getPotionEffects();
        if (effects.size() != 1 || effects.getFirst().getDuration() <= 0) return;
        var item = potion.getItem();
        Float scale = item.getData(DataComponentTypes.POTION_DURATION_SCALE);
        if (scale != null && scale != 1f) return;
        item.setData(DataComponentTypes.POTION_DURATION_SCALE, (float) ticks / effects.getFirst().getDuration());
        potion.setItem(item);
    }

    // Paper drops a player hit for zero base damage after dispatching the damage
    // event and before knockback. Use only the accepted zero-damage path. A positive
    // custom hit keeps its own native knockback, and the egg still hatches normally.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void utility(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player target) || !(event.getDamager() instanceof Projectile projectile)
                || !(projectile instanceof Egg || projectile instanceof Snowball)
                || !(projectile.getShooter() instanceof Player shooter) || event.getDamage() != 0
                || event.getFinalDamage() != 0 || event.getDamageSource().getDirectEntity() != projectile
                || event.getDamageSource().getCausingEntity() != shooter) return;
        Room room = combat.active(shooter);
        if (room != null && !room.settling) combat.utilityImpact(room, target, shooter, projectile);
    }
}
