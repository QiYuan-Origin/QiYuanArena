package cn.qiyuan.arena;

import java.io.File;
import java.io.IOException;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/** Write the original state durably before modifying a player. Never replace it mid-match. */
final class PlayerStates {
    private final ArenaPlugin plugin;
    // Null (no explicit color) is distinct from every RGB value, including black.
    private final Map<UUID,Integer> originalMarkers=new HashMap<>();
    PlayerStates(ArenaPlugin plugin) { this.plugin = plugin; }
    File file(UUID id) { return new File(plugin.getDataFolder(), "recovery/" + id + ".yml"); }
    boolean pending(UUID id) { return file(id).isFile(); }
    boolean inArenaLobby(Player p) {
        return plugin.getConfig().getBoolean("lobby.standalone",false)
                && !plugin.maps.editors.containsKey(p.getUniqueId()) && p.getWorld()==plugin.games.lobbySpawn().getWorld();
    }
    static void replenish(Player p) {
        double maximum=Objects.requireNonNull(p.getAttribute(Attribute.MAX_HEALTH)).getValue();
        if (p.getHealth()!=maximum) p.setHealth(maximum);
        if (p.getFoodLevel()!=20) p.setFoodLevel(20);
        if (p.getSaturation()!=20) p.setSaturation(20);
        if (p.getExhaustion()!=0) p.setExhaustion(0);
    }
    void capture(Player p) {
        if(p.isDead())throw new IllegalArgumentException("请等待复活后再进入竞技场或地图编辑。");
        if (pending(p.getUniqueId())) restore(p);
        p.closeInventory();
        plugin.hotbar.release(p);
        var y = new YamlConfiguration();
        y.set("location", p.getLocation()); y.set("inventory", Arrays.asList(p.getInventory().getContents()));
        y.set("gamemode", p.getGameMode().name()); y.set("held", p.getInventory().getHeldItemSlot());
        y.set("health", p.getHealth()); y.set("food", p.getFoodLevel()); y.set("saturation", p.getSaturation()); y.set("exhaustion", p.getExhaustion());
        y.set("level", p.getLevel()); y.set("exp", p.getExp()); y.set("totalExp", p.getTotalExperience());
        y.set("flight", p.getAllowFlight()); y.set("flying", p.isFlying()); y.set("invulnerable", p.isInvulnerable());
        y.set("gliding",p.isGliding());y.set("velocity",p.getVelocity());
        y.set("fire", p.getFireTicks()); y.set("freeze", p.getFreezeTicks()); y.set("air", p.getRemainingAir()); y.set("fall", p.getFallDistance());
        y.set("walk", p.getWalkSpeed()); y.set("fly", p.getFlySpeed()); y.set("absorption", p.getAbsorptionAmount());
        y.set("effects", new ArrayList<>(p.getActivePotionEffects()));
        // Arena weapons can change health/scale/movement. Persist originals before any weapon equips,
        // so a crash recovers the same attributes as a normal leave, including owner-added modifiers.
        List<Map<String,Object>> attributes=new ArrayList<>();
        for(Attribute attribute:io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.ATTRIBUTE)){
            var instance=p.getAttribute(attribute);if(instance==null)continue;
            NamespacedKey key=io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.ATTRIBUTE).getKey(attribute);
            attributes.add(Map.of("key",Objects.requireNonNull(key).asString(),"base",instance.getBaseValue(),"modifiers",new ArrayList<>(instance.getModifiers())));
        }
        y.set("attributes",attributes);
        Color marker=p.getWaypointColor();
        int rgb=marker==null?-1:marker.asRGB();
        y.set("waypoint-color",rgb);
        FilesConfig.atomic(file(p.getUniqueId()), y);
        originalMarkers.put(p.getUniqueId(),rgb);
    }
    void captureEnderChest(Player player) {
        File journal = file(player.getUniqueId());
        if (!journal.isFile()) throw new IllegalStateException("缺少玩家恢复记录，无法发放闪光末影箱。");
        var state = YamlConfiguration.loadConfiguration(journal);
        if (state.isList("ender-chest")) return;
        state.set("ender-chest", Arrays.asList(player.getEnderChest().getContents()));
        FilesConfig.atomic(journal, state);
    }
    static Color originalMarker(int rgb){return rgb<0?null:Color.fromRGB(rgb);}
    void lobbyMarker(Player p){
        Integer rgb=originalMarkers.get(p.getUniqueId());
        if(rgb!=null)p.setWaypointColor(originalMarker(rgb));
    }
    void restore(Player p) {
        plugin.positions.stop(p);
        plugin.hotbar.release(p);
        File f = file(p.getUniqueId());
        if (!f.isFile() || p.isDead()) return;
        var y = YamlConfiguration.loadConfiguration(f);
        Location target = y.getLocation("location");
        if (target == null || target.getWorld() == null) throw new IllegalStateException("原位置所在世界尚未加载，状态文件已保留。");
        // Journals from builds predating the locator feature never changed the marker.
        if(y.isInt("waypoint-color"))p.setWaypointColor(originalMarker(y.getInt("waypoint-color")));
        if (!p.teleport(target)) throw new IllegalStateException("无法返回原位置，状态文件已保留。");
        p.closeInventory(); clear(p);
        for(Map<?,?> row:y.getMapList("attributes")){
            NamespacedKey key=NamespacedKey.fromString(String.valueOf(row.get("key")));if(key==null)continue;
            Attribute attribute=io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.ATTRIBUTE).get(key);
            var instance=attribute==null?null:p.getAttribute(attribute);if(instance==null)continue;
            for(var modifier:new ArrayList<>(instance.getModifiers()))if(modifier.getKey().getNamespace().equals(plugin.getName().toLowerCase(Locale.ROOT)))instance.removeModifier(modifier);
            if(row.get("base") instanceof Number base)instance.setBaseValue(base.doubleValue());
            if(row.get("modifiers") instanceof List<?> modifiers)for(Object saved:modifiers)if(saved instanceof org.bukkit.attribute.AttributeModifier modifier&&instance.getModifier(modifier.getKey())==null)instance.addModifier(modifier);
        }
        List<?> items = y.getList("inventory", List.of());
        var contents = new ItemStack[p.getInventory().getContents().length];
        for (int i = 0; i < Math.min(items.size(), contents.length); i++) if (items.get(i) instanceof ItemStack item) contents[i] = item.clone();
        p.getInventory().setContents(contents); p.getInventory().setHeldItemSlot(y.getInt("held"));
        // Journals written before Finale kits never replaced the original ender chest.
        if (y.isList("ender-chest")) {
            List<?> saved = y.getList("ender-chest", List.of());
            var chest = new ItemStack[p.getEnderChest().getSize()];
            for (int i = 0; i < Math.min(saved.size(), chest.length); i++)
                if (saved.get(i) instanceof ItemStack item) chest[i] = item.clone();
            p.getEnderChest().setContents(chest);
        }
        p.setGameMode(GameMode.valueOf(y.getString("gamemode", "SURVIVAL")));
        p.setAllowFlight(y.getBoolean("flight")); p.setFlying(y.getBoolean("flight") && y.getBoolean("flying"));
        p.setInvulnerable(y.getBoolean("invulnerable"));
        for (Object effect : y.getList("effects", List.of())) if (effect instanceof PotionEffect pe) p.addPotionEffect(pe);
        // The world-change event precedes inventory, attributes and effects restoration.
        // Refill here too, without replacing saved vitals outside a standalone lobby.
        if (inArenaLobby(p)) replenish(p);
        else {
            p.setHealth(Math.min(y.getDouble("health",20), Objects.requireNonNull(p.getAttribute(Attribute.MAX_HEALTH)).getValue()));
            p.setFoodLevel(y.getInt("food",20)); p.setSaturation((float)y.getDouble("saturation")); p.setExhaustion((float)y.getDouble("exhaustion"));
        }
        p.setTotalExperience(y.getInt("totalExp")); p.setLevel(y.getInt("level")); p.setExp((float)y.getDouble("exp"));
        p.setFireTicks(y.getInt("fire")); p.setFreezeTicks(y.getInt("freeze")); p.setRemainingAir(y.getInt("air",300)); p.setFallDistance((float)y.getDouble("fall"));
        p.setWalkSpeed((float)y.getDouble("walk",.2)); p.setFlySpeed((float)y.getDouble("fly",.1)); p.setAbsorptionAmount(y.getDouble("absorption"));
        p.setGliding(y.getBoolean("gliding"));
        if(y.getVector("velocity")!=null)p.setVelocity(Objects.requireNonNull(y.getVector("velocity")));
        // Persist replacement player data before retiring the recovery journal, for idempotent restart recovery.
        p.saveData();
        originalMarkers.remove(p.getUniqueId());
        try { java.nio.file.Files.delete(f.toPath()); } catch (IOException e) { throw new IllegalStateException("恢复记录无法归档", e); }
    }
    static void clear(Player p) {
        p.getInventory().clear(); p.setItemOnCursor(null);
        for (PotionEffect effect : p.getActivePotionEffects()) p.removePotionEffect(effect.getType());
        p.setFireTicks(0); p.setFreezeTicks(0); p.setFallDistance(0); p.setAbsorptionAmount(0);
        replenish(p);
    }
}
