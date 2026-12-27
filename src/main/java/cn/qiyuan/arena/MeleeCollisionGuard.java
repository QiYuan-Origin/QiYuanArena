package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Blocks direct melee through another active player, except native spear attacks. */
final class MeleeCollisionGuard implements Listener {
    private final ArenaPlugin plugin;

    MeleeCollisionGuard(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void blockOccludedMelee(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || !(event.getEntity() instanceof Player target)) return;

        Room room = plugin.games.room(attacker);
        if (room == null || room != plugin.games.room(target) || room.state != Room.State.PLAYING
                || !room.alive.contains(attacker.getUniqueId()) || !room.alive.contains(target.getUniqueId())) {
            return;
        }

        boolean legalPiercing = legalPiercingDamage(event, attacker);
        boolean clear = clearStrike(attacker, target,
                blocker -> blocker != attacker && blocker != target
                        && room.alive.contains(blocker.getUniqueId())
                        && room.members.containsKey(blocker.getUniqueId()));

        if (MeleeOcclusionGeometry.shouldCancel(true, legalPiercing, !clear)) {
            event.setCancelled(true);
        }
    }

    private static boolean legalPiercingDamage(EntityDamageByEntityEvent event, Player attacker) {
        NamespacedKey sourceKey = event.getDamageSource().getDamageType().getKey();
        if (!DamageType.SPEAR.getKey().equals(sourceKey)) {
            return false;
        }

        ItemStack held = CraftItemStack.asNMSCopy(attacker.getInventory().getItemInMainHand());
        return held.has(DataComponents.PIERCING_WEAPON);
    }

    private static boolean clearStrike(Player attacker, Player target, Predicate<Player> blocks) {
        if (attacker.getWorld() != target.getWorld()) {
            return true;
        }

        MeleeOcclusionGeometry.Box targetBox = bounds(target.getBoundingBox());
        MeleeOcclusionGeometry.Point origin = point(attacker.getEyeLocation());
        MeleeOcclusionGeometry.Point centerDirection = targetBox.center().subtract(origin);
        double targetDistance = Double.POSITIVE_INFINITY;

        Vector view = attacker.getEyeLocation().getDirection();
        MeleeOcclusionGeometry.Point direction = new MeleeOcclusionGeometry.Point(view.getX(), view.getY(), view.getZ());
        if (!Double.isFinite(MeleeOcclusionGeometry.hitDistance(origin, direction, targetDistance, targetBox))) {
            direction = centerDirection.normalize();
            targetDistance = origin.distance(targetBox.center()) + 0.75;
        }

        double targetEntry = MeleeOcclusionGeometry.hitDistance(origin, direction, targetDistance, targetBox);
        if (!Double.isFinite(targetEntry)) {
            return true;
        }

        MeleeOcclusionGeometry.Point end = origin.atDistance(direction, targetEntry);
        BoundingBox search = new BoundingBox(
                Math.min(origin.x(), end.x()), Math.min(origin.y(), end.y()), Math.min(origin.z(), end.z()),
                Math.max(origin.x(), end.x()), Math.max(origin.y(), end.y()), Math.max(origin.z(), end.z()))
                .expand(0.75);
        List<MeleeOcclusionGeometry.Box> blockers = new ArrayList<>();
        for (Entity entity : attacker.getWorld().getNearbyEntities(search)) {
            if (entity instanceof Player blocker && blocks.test(blocker)) {
                blockers.add(bounds(blocker.getBoundingBox()));
            }
        }

        return !MeleeOcclusionGeometry.isBlocked(origin, direction, targetEntry, targetBox, blockers);
    }

    private static MeleeOcclusionGeometry.Point point(Location location) {
        return new MeleeOcclusionGeometry.Point(location.getX(), location.getY(), location.getZ());
    }

    private static MeleeOcclusionGeometry.Box bounds(BoundingBox box) {
        return new MeleeOcclusionGeometry.Box(box.getMinX(), box.getMinY(), box.getMinZ(),
                box.getMaxX(), box.getMaxY(), box.getMaxZ());
    }
}
