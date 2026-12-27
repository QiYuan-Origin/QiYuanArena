package cn.qiyuan.arena;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntUnaryOperator;
import net.minecraft.tags.DamageTypeTags;
import org.bukkit.attribute.Attribute;
import org.bukkit.craftbukkit.damage.CraftDamageSource;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;

/** One pass over the live damage event after legacy weapon damage has been determined. */
@SuppressWarnings("deprecation")
final class LegacyDefense {
    private LegacyDefense() {}

    enum Protection {
        GENERAL(.75f, 1), FIRE(1.25f, 2), FALL(2.5f, 3), BLAST(1.5f, 2), PROJECTILE(1.5f, 2);
        private final float weight;
        private final int modern;

        Protection(float weight, int modern) {
            this.weight = weight;
            this.modern = modern;
        }

        // 1.8 EnchantmentProtection floors each enchantment on each piece separately.
        int points(int level) {
            if (level <= 0) return 0;
            return (int) ((6 + (float) level * level) / 3 * weight);
        }
    }

    static final class ProtectionTotal {
        private int legacy;
        private int modern;

        void add(Protection type, int level) {
            if (level <= 0) return;
            legacy = Math.min(25, legacy + type.points(level));
            modern = Math.min(20, modern + type.modern * level);
        }

        // The roll is made once for all armor. Cap at 25 before rolling, then at 20.
        int roll(IntUnaryOperator nextInt) {
            if (legacy == 0) return 0;
            return Math.min(20, (legacy + 1) / 2 + nextInt.applyAsInt(legacy / 2 + 1));
        }

        double reduction(double current, IntUnaryOperator nextInt) {
            if (legacy == 0) return current;
            // Replace the vanilla protection contribution only. Preserve additional
            // damage protection from custom kit enchantments up to the normal cap.
            double other = Math.max(0, current - modern * .04);
            return Math.min(.8, other + roll(nextInt) * .04);
        }
    }

    static void apply(EntityDamageEvent event, Player victim, boolean blocking) {
        if (event.isCancelled() || event.getDamage() <= 0 || !event.isApplicable(DamageModifier.ARMOR)
                || !(event.getDamageSource() instanceof CraftDamageSource craft)) return;
        // Use the actual damage tags, including data pack changes. For example, fall
        // damage bypasses armor but still allows Protection and Feather Falling.
        var source = craft.getHandle();
        var armor = victim.getAttribute(Attribute.ARMOR);
        double points = armor == null ? 0 : armor.getValue();
        var protection = new ProtectionTotal();
        if (event.isApplicable(DamageModifier.MAGIC) && !source.is(DamageTypeTags.BYPASSES_EFFECTS)
                && !source.is(DamageTypeTags.BYPASSES_ENCHANTMENTS) && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            boolean fire = source.is(DamageTypeTags.IS_FIRE);
            boolean fall = source.is(DamageTypeTags.IS_FALL);
            boolean blast = source.is(DamageTypeTags.IS_EXPLOSION);
            boolean projectile = source.is(DamageTypeTags.IS_PROJECTILE);
            for (var piece : victim.getInventory().getArmorContents()) {
                if (piece == null || piece.isEmpty()) continue;
                protection.add(Protection.GENERAL, piece.getEnchantmentLevel(Enchantment.PROTECTION));
                if (fire) protection.add(Protection.FIRE, piece.getEnchantmentLevel(Enchantment.FIRE_PROTECTION));
                if (fall) protection.add(Protection.FALL, piece.getEnchantmentLevel(Enchantment.FEATHER_FALLING));
                if (blast) protection.add(Protection.BLAST, piece.getEnchantmentLevel(Enchantment.BLAST_PROTECTION));
                if (projectile) protection.add(Protection.PROJECTILE, piece.getEnchantmentLevel(Enchantment.PROJECTILE_PROTECTION));
            }
        }
        reduce(event, points, blocking, source.is(DamageTypeTags.BYPASSES_ARMOR), protection,
                victim.getAbsorptionAmount(), ThreadLocalRandom.current()::nextInt);
    }

    static void reduce(EntityDamageEvent event, double points, boolean blocking, boolean bypassArmor,
                       ProtectionTotal protection, double absorption, IntUnaryOperator nextInt) {
        // Paper can drop its negative modifier when setDamage lowers a modern hit
        // below lastHurt. It would otherwise deal full damage inside the hurt window.
        double prior = -event.getOriginalDamage(DamageModifier.INVULNERABILITY_REDUCTION);
        if (prior > 0 && event.getDamage() <= prior) {
            event.setCancelled(true);
            return;
        }
        double incoming = event.getDamage() + event.getDamage(DamageModifier.INVULNERABILITY_REDUCTION)
                + event.getDamage(DamageModifier.FREEZING) + event.getDamage(DamageModifier.HARD_HAT)
                + event.getDamage(DamageModifier.BLOCKING);
        double nativeAfterArmor = incoming + event.getDamage(DamageModifier.ARMOR);
        if (incoming <= 0 || nativeAfterArmor <= 0) return;

        // 1.8 used the same isUnblockable flag for sword blocking and armor. Apply
        // the guard to the accepted delta, before armor. Paper stores BASE + BLOCKING
        // + FREEZING + HARD_HAT as lastHurt, so keep the sword reduction in ARMOR:
        // it must neither lower the next hurt threshold nor trigger shield knockback.
        double remaining = incoming;
        if (!bypassArmor) {
            if (blocking && event.getDamage(DamageModifier.BLOCKING) == 0) remaining = LegacyCombat.blockDamage(remaining);
            remaining -= remaining * LegacyCombat.armorFraction(points);
        }
        event.setDamage(DamageModifier.ARMOR, remaining - incoming);
        double resistance = event.getDamage(DamageModifier.RESISTANCE);
        if (event.isApplicable(DamageModifier.RESISTANCE)) {
            double adjusted = Math.max(-remaining, resistance / nativeAfterArmor * remaining);
            event.setDamage(DamageModifier.RESISTANCE, adjusted);
            remaining += adjusted;
        }
        if (event.isApplicable(DamageModifier.MAGIC)) {
            double nativeAfterResistance = nativeAfterArmor + resistance;
            double current = nativeAfterResistance > 0 ? -event.getDamage(DamageModifier.MAGIC) / nativeAfterResistance : 0;
            double reduction = remaining > 0 ? remaining * protection.reduction(current, nextInt) : 0;
            event.setDamage(DamageModifier.MAGIC, -reduction);
            remaining -= reduction;
        }
        if (event.isApplicable(DamageModifier.ABSORPTION)) {
            event.setDamage(DamageModifier.ABSORPTION, -Math.min(Math.max(0, remaining), absorption));
        }
    }
}
