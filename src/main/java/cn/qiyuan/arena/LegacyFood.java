package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityExhaustionEvent.ExhaustionReason;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent.RegainReason;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** LegacyCombat checks the exact live fighter before forwarding an event here. */
final class LegacyFood {
    // FoodData still handles the 18-food threshold, 4 exhaustion rollover and starvation.
    // Both modern branches share its timer. Use the same interval for either saturation state.
    static final int REGEN_TICKS = 80;

    private LegacyFood() {}

    private static boolean active(Room room) {
        return LegacyKits.active(room) && PvpEngine.scope(room);
    }

    static void regain(Room room, EntityRegainHealthEvent event) {
        if (event.isCancelled() || event.getRegainReason() != RegainReason.SATIATED || !active(room)) return;
        if (Games.disableNaturalHealing(room)) event.setCancelled(true);
        else event.setAmount(1);
    }

    static void exhaust(Room room, EntityExhaustionEvent event) {
        if (event.isCancelled() || !active(room)) return;
        var reason = event.getExhaustionReason();
        if (reason == ExhaustionReason.REGEN && Games.disableNaturalHealing(room)) {
            // FoodData charges this separately, even when the corresponding heal was vetoed.
            event.setCancelled(true);
            return;
        }
        float original = event.getExhaustion();
        float cost = switch (reason) {
            case REGEN -> 3f;
            case ATTACK -> .3f;
            case DAMAGED -> original > 0 ? .3f : original; // Keep non-exhausting damage sources free.
            case JUMP -> .2f;
            case JUMP_SPRINT -> .8f;
            case BLOCK_MINED -> .025f;
            case HUNGER_EFFECT -> original * 5f; // .025 per level per tick in 1.8
            case WALK, CROUCH, WALK_ON_WATER, WALK_UNDERWATER, SWIM, SPRINT -> movement(event);
            default -> original;
        };
        if (cost != original) event.setExhaustion(cost);
    }

    private static float movement(EntityExhaustionEvent event) {
        // The default 1.21 walk/crouch multiplier is zero. Recover distance from the
        // accepted movement packet, set immediately before checkMovementStatistics.
        if (!(event.getEntity() instanceof CraftPlayer player)) return event.getExhaustion();
        var delta = player.getHandle().getKnownMovement();
        return movementCost(event.getExhaustionReason(), delta.horizontalDistanceSqr(), delta.y, event.getExhaustion());
    }

    static float movementCost(ExhaustionReason reason, double horizontalSquared, double dy, float original) {
        boolean submerged = reason == ExhaustionReason.SWIM || reason == ExhaustionReason.WALK_UNDERWATER;
        double distance = Math.sqrt(horizontalSquared + (submerged ? dy * dy : 0));
        int centimetres = Math.round((float) distance * 100);
        // Keep the original exhaustion if the event has no measurable movement.
        if (centimetres <= 0 || !Double.isFinite(distance)) return original;
        float perBlock = switch (reason) {
            case WALK, CROUCH -> .01f;
            case SWIM, WALK_UNDERWATER, WALK_ON_WATER -> .015f;
            case SPRINT -> .099999994f;
            default -> throw new IllegalArgumentException("Not a movement reason: " + reason);
        };
        return perBlock * centimetres * .01f;
    }

    static void consume(Room room, PlayerItemConsumeEvent event) {
        if (event.isCancelled() || !active(room)) return;
        var apple = event.getItem();
        // Normal golden apples already have the same nutrition, regeneration II and absorption I.
        // Respect custom consumables and let vanilla apply effects only after the event succeeds.
        if (apple.getType() != Material.ENCHANTED_GOLDEN_APPLE
                || apple.isDataOverridden(DataComponentTypes.CONSUMABLE)) return;
        var consumable = apple.getData(DataComponentTypes.CONSUMABLE);
        if (consumable == null) return;
        // Paper finishes a copy of the changed item. Keep the rest of the original stack
        // stackable with unmodified apples and avoid leaking this match's effects on a drop.
        if (apple.getAmount() > 1 && event.getReplacement() == null) {
            event.setReplacement(apple.asQuantity(apple.getAmount() - 1));
        }
        apple.setData(DataComponentTypes.CONSUMABLE, consumable.toBuilder().effects(List.of(
                ConsumeEffect.applyStatusEffects(List.of(
                        new PotionEffect(PotionEffectType.REGENERATION, 600, 4),
                        new PotionEffect(PotionEffectType.RESISTANCE, 6000, 0),
                        new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 6000, 0),
                        new PotionEffect(PotionEffectType.ABSORPTION, 2400, 0)), 1f))));
        event.setItem(apple);
    }
}
