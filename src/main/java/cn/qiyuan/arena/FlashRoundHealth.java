package cn.qiyuan.arena;

import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;

/** Applies the equipped round armor's effective maximum health immediately. */
final class FlashRoundHealth {
    private FlashRoundHealth() {}

    static double target(double currentHealth, double effectiveMaximum) {
        return Double.isFinite(effectiveMaximum) && effectiveMaximum > 0.0D
                ? effectiveMaximum : currentHealth;
    }

    static void refill(Player player) {
        var maximum = player.getAttribute(Attribute.MAX_HEALTH);
        if (maximum == null) return;
        double current = player.getHealth();
        double target = target(current, maximum.getValue());
        if (Double.compare(current, target) != 0) player.setHealth(target);
    }
}
