package cn.qiyuan.arena;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

final class FlashDispatchOrderTest {
    @Test void meleeBonusAlwaysRunsBeforeArmorEvenWhenListenerRegistrationIsReversed() throws Exception {
        Method melee = FlashCombat.class.getDeclaredMethod("melee", EntityDamageByEntityEvent.class);
        Method armor = FlashCombat.class.getDeclaredMethod("armor", EntityDamageByEntityEvent.class);
        Plugin plugin = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> {
                    throw new AssertionError("Dispatch must not need a running server: " + method.getName());
                });
        Listener listener = new Listener() {};
        for (List<Method> registration : List.of(List.of(melee, armor), List.of(armor, melee))) {
            HandlerList handlers = new HandlerList();
            List<String> called = new ArrayList<>();
            Event event = new Event() {
                @Override public HandlerList getHandlers() { return handlers; }
            };
            try {
                for (Method method : registration) {
                    EventHandler annotation = method.getAnnotation(EventHandler.class);
                    assertNotNull(annotation);
                    handlers.register(new RegisteredListener(listener,
                            (registered, dispatched) -> called.add(method.getName()),
                            annotation.priority(), plugin, annotation.ignoreCancelled()));
                }
                for (RegisteredListener registered : handlers.getRegisteredListeners()) registered.callEvent(event);
                assertEquals(List.of("melee", "armor"), called,
                        "All weapon bonuses must be included before the generic armor layer reduces damage");
            } finally {
                handlers.unregister(listener);
            }
        }
    }
}
