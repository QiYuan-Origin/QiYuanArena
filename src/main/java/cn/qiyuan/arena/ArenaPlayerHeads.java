package cn.qiyuan.arena;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;

/** Main-thread cache shared by menu heads and nicknames. Only detached lookups run off-thread. */
final class ArenaPlayerHeads {
    private static final long CACHE_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final long STALE_NANOS = TimeUnit.MINUTES.toNanos(10);

    // Menu icons can use unsigned textures. They must not replace the last signed player skin.
    record CachedSkin(ProfileProperty menu, ProfileProperty signed, long retryAt, long keepUntil) {
        static CachedSkin merge(CachedSkin previous, ProfileProperty found, boolean usable, long now) {
            ProfileProperty last = previous != null && now < previous.keepUntil ? previous.signed : null;
            if (usable && found != null) return new CachedSkin(found, found, now + CACHE_NANOS, now + STALE_NANOS);
            return new CachedSkin(found != null ? found : last, last, now + RETRY_NANOS,
                    last == null ? now + RETRY_NANOS : previous.keepUntil);
        }
    }

    private final ArenaPlugin plugin;
    private final Map<String, CachedSkin> cachedSkins = new HashMap<>();
    private final Set<String> pending = new HashSet<>();
    private volatile boolean closing;

    ArenaPlayerHeads(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    ItemStack apply(Player player, ItemStack item) {
        return apply(player.getUniqueId(),player.getName(),player.getPlayerProfile(),item);
    }

    ItemStack apply(org.bukkit.OfflinePlayer owner, ItemStack item) {
        Player live = owner.getPlayer();
        if (live != null) return apply(live,item);
        UUID id = owner.getUniqueId();
        String name = owner.getName();
        if (name == null) return item;
        return apply(id,name,Bukkit.createProfile(id,name),item);
    }

    private ItemStack apply(UUID id, String name, PlayerProfile onlineProfile, ItemStack item) {
        PlayerProfile alias = Nicknames.aliasProfile(id);
        if (alias != null) {
            item.setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile(alias));
            return item;
        }
        var source = new PlayerSkin(id, name);
        CachedSkin cached = cachedSkins.get(source.key());
        ProfileProperty skin = cached != null && System.nanoTime() < cached.keepUntil() ? cached.menu() : null;
        PlayerProfile shownProfile = skin == null ? onlineProfile : profile(id, name, skin);
        item.setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile(shownProfile));
        requestSkin(source, hasTexture(onlineProfile), false);
        return item;
    }

    static boolean usable(ProfileProperty property) {
        return PlayerSkin.usable(property, packed -> net.minecraft.server.MinecraftServer.getServer()
                .services().sessionService().unpackTextures(packed));
    }

    PlayerSkin.Result signedSkin(UUID id, String name) {
        var source = new PlayerSkin(id, name);
        String key = source.key();
        long now = System.nanoTime();
        CachedSkin cached = cachedSkins.get(key);
        if (cached != null && cached.signed() != null && now < cached.retryAt() && now < cached.keepUntil())
            return new PlayerSkin.Result(cached.signed(), pending.contains(key));

        Player live = source.id() == null ? Bukkit.getPlayerExact(source.name()) : Bukkit.getPlayer(source.id());
        PlayerProfile profile = live == null ? Bukkit.createProfile(source.id(), source.name()) : live.getPlayerProfile();
        if (live == null) profile.completeFromCache();
        ProfileProperty local = verified(source, profile);
        ProfileProperty lastKnown = cached != null && now < cached.keepUntil() ? cached.signed() : null;
        requestSkin(source, local != null, local == null);
        // Keep the verified local texture while SkinsRestorer resolves the profile.
        if (local != null && (cached == null || cached.signed() == null || now >= cached.retryAt()))
            cachedSkins.put(key, CachedSkin.merge(cached, local, true, now));
        // Reusing an older signed property must not renew it or suppress a fresh lookup.
        return new PlayerSkin.Result(local != null ? local : lastKnown, pending.contains(key));
    }

    private static ProfileProperty verified(PlayerSkin source, PlayerProfile profile) {
        if (profile == null || !source.matches(profile.getId(), profile.getName())) return null;
        return profile.getProperties().stream().filter(ArenaPlayerHeads::usable).findFirst().orElse(null);
    }

    private void requestSkin(PlayerSkin source, boolean hasTexture, boolean resolveMissing) {
        String key = source.key();
        if (closing || pending.contains(key)) return;
        CachedSkin cached = cachedSkins.get(key);
        if (cached != null && cached.retryAt() > System.nanoTime()) return;

        Plugin skinsRestorer = Bukkit.getPluginManager().getPlugin("SkinsRestorer");
        if (source.id() == null || source.name() == null || skinsRestorer == null || !skinsRestorer.isEnabled()) {
            if (resolveMissing) {
                pending.add(key);
                requestProfile(source);
            }
            return;
        }
        pending.add(key);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            ProfileProperty found = lookupSkin(skinsRestorer, source.id(), source.name(), hasTexture);
            dispatch(() -> {
                if (resolveMissing && !usable(found)) requestProfile(source);
                else complete(source, found);
            });
        });
    }

    private void requestProfile(PlayerSkin source) {
        // Paper resolves uncached names/UUIDs on its I/O pool. Never complete a live
        // player's profile in place, and never assign a result to a different UUID.
        Bukkit.createProfile(source.id(), source.name()).update().orTimeout(15, TimeUnit.SECONDS)
                .whenComplete((profile, error) -> dispatch(() ->
                        complete(source, error == null ? verified(source, profile) : null)));
    }

    private void dispatch(Runnable action) {
        if (closing || !plugin.isEnabled()) return;
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!closing) action.run();
            });
        } catch (IllegalPluginAccessException ignored) {
            // The plugin was disabled while the optional lookup was in flight.
        }
    }

    private void complete(PlayerSkin source, ProfileProperty found) {
        String key = source.key();
        pending.remove(key);
        long now = System.nanoTime();
        cachedSkins.put(key, CachedSkin.merge(cachedSkins.get(key), found, usable(found), now));
        if (cachedSkins.size() > 512)
            cachedSkins.values().removeIf(entry -> now >= entry.keepUntil());
        if (found == null || plugin.menus == null || source.id() == null || source.name() == null) return;
        // A login-skin lookup may have started before a nickname was applied.
        if (plugin.nicks.alias(source.id()) == null)
            plugin.menus.refreshPlayerHeadSkin(source.id(), profile(source.id(), source.name(), found));
    }

    private static ProfileProperty lookupSkin(Plugin skinsRestorer, UUID id, String name, boolean onlineMode) {
        try {
            ClassLoader loader = skinsRestorer.getClass().getClassLoader();
            Class<?> providerType = Class.forName("net.skinsrestorer.api.SkinsRestorerProvider", true, loader);
            Object api = providerType.getMethod("get").invoke(null);
            Class<?> apiType = Class.forName("net.skinsrestorer.api.SkinsRestorer", true, loader);
            Object storage = apiType.getMethod("getPlayerStorage").invoke(api);
            Class<?> storageType = Class.forName("net.skinsrestorer.api.storage.PlayerStorage", true, loader);
            Method getSkin = storageType.getMethod("getSkinForPlayer", UUID.class, String.class, boolean.class);
            Object value = getSkin.invoke(storage, id, name, onlineMode);
            if (!(value instanceof Optional<?> optional) || optional.isEmpty()) return null;

            Class<?> propertyType = Class.forName("net.skinsrestorer.api.property.SkinProperty", true, loader);
            Object property = optional.get();
            String texture = (String) propertyType.getMethod("getValue").invoke(property);
            String signature = (String) propertyType.getMethod("getSignature").invoke(property);
            if (texture == null || texture.isBlank()) return null;
            return signature == null || signature.isBlank() ? new ProfileProperty("textures", texture)
                    : new ProfileProperty("textures", texture, signature);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static boolean hasTexture(PlayerProfile profile) {
        return profile.getProperties().stream().anyMatch(property -> "textures".equals(property.getName()));
    }

    private static PlayerProfile profile(UUID id, String name, ProfileProperty texture) {
        PlayerProfile profile = Bukkit.createProfile(id, name);
        profile.setProperty(texture);
        return profile;
    }

    void close() {
        closing = true;
        cachedSkins.clear();
        pending.clear();
    }
}
