package cn.qiyuan.arena;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;

/** Complete selected advancements without triggering rewards or notifications. */
final class ArenaAdvancements {
    private final Method playerHandle,advancements,holder,lookup,grant,unregister,visibility,flush;
    private final Field changed;

    ArenaAdvancements() throws ReflectiveOperationException {
        Class<?> owners=Class.forName("net.minecraft.server.PlayerAdvancements");
        Class<?> advancement=Class.forName("net.minecraft.advancements.AdvancementHolder");
        Class<?> player=Class.forName("net.minecraft.server.level.ServerPlayer");
        playerHandle=Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle");
        advancements=player.getMethod("getAdvancements");
        holder=Class.forName("org.bukkit.craftbukkit.advancement.CraftAdvancement").getMethod("getHandle");
        lookup=owners.getMethod("getOrStartProgress",advancement);
        grant=lookup.getReturnType().getMethod("grantProgress",String.class);
        unregister=owners.getDeclaredMethod("unregisterListeners",advancement);
        visibility=owners.getDeclaredMethod("markForVisibilityUpdate",advancement);
        changed=owners.getDeclaredField("progressChanged");
        flush=owners.getMethod("flushDirty",player,boolean.class);
        unregister.setAccessible(true);visibility.setAccessible(true);changed.setAccessible(true);
    }

    @SuppressWarnings("unchecked")
    void unlock(Player player, Predicate<NamespacedKey> selected) throws ReflectiveOperationException {
        Object handle=playerHandle.invoke(player), tracker=advancements.invoke(handle);
        Set<Object> dirty=(Set<Object>)changed.get(tracker);
        var iterator=Bukkit.advancementIterator();
        while(iterator.hasNext()){
            var entry=iterator.next();
            if(!selected.test(entry.getKey()))continue;
            var remaining=player.getAdvancementProgress(entry).getRemainingCriteria();
            if(remaining.isEmpty())continue;
            var key=holder.invoke(entry);
            var progress=lookup.invoke(tracker,key);
            for(String name:remaining)grant.invoke(progress,name);
            unregister.invoke(tracker,key);
            visibility.invoke(tracker,key);
            dirty.add(key);
        }
        // Send real progress and visibility, with client toasts disabled.
        flush.invoke(tracker,handle,false);
    }
}
