package cn.qiyuan.arena;

import io.papermc.paper.event.entity.EntityAttemptSmashAttackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class GameFunFlashHooksTest {
    @Test void registersOnlyEventsThatAreNotAlreadyHandledByFlashModeListener() {
        Set<Class<?>> eventTypes = Arrays.stream(GameFunFlashHooks.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(EventHandler.class))
                .map(method -> method.getParameterTypes()[0])
                .collect(Collectors.toSet());

        assertEquals(Set.of(PrePlayerAttackEntityEvent.class, EntityAttemptSmashAttackEvent.class,
                PlayerVelocityEvent.class), eventTypes);
    }

    @Test void lungeVelocityUsesTheGameFunHorizontalAndTotalThresholds() {
        assertTrue(GameFunFlashHooks.isLungeVelocity(new Vector(0.43D, 0.0D, 0.0D)));
        assertTrue(GameFunFlashHooks.isLungeVelocity(new Vector(0.0D, 0.55D, 0.0D)));
        assertFalse(GameFunFlashHooks.isLungeVelocity(new Vector(0.4D, 0.0D, 0.0D)));
        assertFalse(GameFunFlashHooks.isLungeVelocity(null));
    }
}
