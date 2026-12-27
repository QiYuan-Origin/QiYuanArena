package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** FlashModeManager's wearable upgrades, scoped to live rounds and real equipment. */
final class FlashArmor implements Listener {
    private final ArenaPlugin plugin;
    private final FlashCombat combat;
    private final NamespacedKey appleType, appleLevel, tntLayers, crawlBonus, crawlSpeed, sneakSpeed, kind;

    FlashArmor(ArenaPlugin plugin, FlashCombat combat) {
        this.plugin = plugin;
        this.combat = combat;
        appleType = key("golden_apple_armor_type");
        appleLevel = key("golden_apple_armor_level");
        tntLayers = key("tnt_armor_explosion_layers");
        crawlBonus = key("condensed_slime_boot_crawl_bonus");
        crawlSpeed = key("condensed_slime_crawl_speed");
        sneakSpeed = key("condensed_slime_sneak_speed");
        kind = key("kind");
    }

    private NamespacedKey key(String name) { return combat.key("flash_" + name); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void upgrade(InventoryClickEvent event) {
        if (event.getClick() != ClickType.RIGHT || !(event.getWhoClicked() instanceof Player player)
                || event.getView().getType() != InventoryType.CRAFTING
                || !player.getInventory().equals(event.getClickedInventory())) return;
        Room room = combat.active(player);
        if (room == null) return;
        ItemStack cursor = event.getCursor(), current = event.getCurrentItem();
        if (cursor == null || cursor.isEmpty() || current == null || current.isEmpty()) return;
        boolean onCursor = slot(cursor.getType()) != null;
        ItemStack armor = onCursor ? cursor : current;
        ItemStack material = onCursor ? current : cursor;
        if (armor.getAmount() != 1 || slot(armor.getType()) == null) return;
        // The apple recipe takes the apple on the cursor. Material infusions work both ways.
        String recipe = recipe(armor, material, onCursor);
        if (recipe == null) return;
        event.setCancelled(true);
        ItemStack result = armor.clone();
        if (infuse(result, recipe)) {
            combat.ensureSession(player, room);
            ItemStack rest = material.getAmount() == 1 ? null : material.asQuantity(material.getAmount() - 1);
            event.setCurrentItem(onCursor ? rest : result);
            player.setItemOnCursor(onCursor ? result : rest);
            feedback(player, recipe);
        } else {
            combat.sound(player, player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.62f, 0.86f);
        }
        combat.later(player, room, 1, player::updateInventory);
    }

    private String recipe(ItemStack armor, ItemStack material, boolean onCursor) {
        Material type = material.getType();
        if (type == Material.GOLDEN_APPLE) return onCursor ? null : "normal";
        if (type == Material.ENCHANTED_GOLDEN_APPLE) return onCursor ? null : "enchanted";
        if (type == Material.TOTEM_OF_UNDYING) return "totem";
        if (type == Material.TNT) return "tnt";
        if (type == Material.PAPER && combat.tagged(material, "condensed_ender_pearl")) return "pearl";
        if ("enhanced_wind".equals(material.getPersistentDataContainer().get(kind, PersistentDataType.STRING))) return "storm";
        if (type == matchingMaterial(armor.getType())) return "material";
        if (slot(armor.getType()) == EquipmentSlot.FEET) {
            if (type == Material.SLIME_BLOCK && combat.tagged(material, "condensed_slime_block")) return "slime";
            if (type == Material.FEATHER) return "feather";
            if (type.name().endsWith("_WOOL")) return "wool";
        }
        return null;
    }

    static Material matchingMaterial(Material armor) {
        if (armor == Material.ELYTRA) return Material.PHANTOM_MEMBRANE;
        if (armor == Material.TURTLE_HELMET) return Material.TURTLE_SCUTE;
        return switch (armor.name().split("_", 2)[0]) {
            case "LEATHER" -> Material.LEATHER;
            case "CHAINMAIL" -> Material.IRON_NUGGET;
            case "COPPER" -> Material.COPPER_BLOCK;
            case "IRON" -> Material.IRON_BLOCK;
            case "GOLDEN" -> Material.GOLD_BLOCK;
            case "DIAMOND" -> Material.DIAMOND_BLOCK;
            case "NETHERITE" -> Material.NETHERITE_INGOT;
            default -> null;
        };
    }

    static EquipmentSlot slot(Material armor) {
        String id = armor.name();
        if (id.endsWith("_BOOTS")) return EquipmentSlot.FEET;
        if (id.endsWith("_LEGGINGS")) return EquipmentSlot.LEGS;
        if (id.endsWith("_CHESTPLATE") || armor == Material.ELYTRA) return EquipmentSlot.CHEST;
        return id.endsWith("_HELMET") ? EquipmentSlot.HEAD : null;
    }

    private boolean infuse(ItemStack armor, String recipe) {
        ItemMeta meta = armor.getItemMeta();
        var data = meta.getPersistentDataContainer();
        switch (recipe) {
            case "normal", "enchanted" -> {
                int next = nextAppleLevel(data.get(appleType, PersistentDataType.STRING),
                        data.getOrDefault(appleLevel, PersistentDataType.INTEGER, 0), recipe);
                if (next == 0) return false;
                int health = bonus(recipe, next);
                data.set(appleType, PersistentDataType.STRING, recipe);
                data.set(appleLevel, PersistentDataType.INTEGER, next);
                addHealth(meta, armor.getType(), health);
                boolean full = next == maximum(recipe);
                lore(meta, "apple", Map.of("level", next, "health", health),
                        recipe, full ? recipe + "-max" : "", "same");
            }
            case "totem" -> {
                if (!mark(meta, "totem_armor")) return false;
                if (!meta.hasEnchant(Enchantment.UNBREAKING)) meta.addEnchant(Enchantment.UNBREAKING, 1, true);
                lore(meta, recipe, Map.of(), recipe, "rescue");
            }
            case "tnt" -> {
                int next = layers(armor) + 1;
                if (next > 40) return false;
                data.set(tntLayers, PersistentDataType.INTEGER, next);
                lore(meta, recipe, Map.of("level", next, "percent", next * 0.5), recipe);
            }
            case "storm" -> {
                if (!mark(meta, "storm_armor")) return false;
                lore(meta, recipe, Map.of(), recipe);
            }
            case "material" -> {
                if (data.has(kind, PersistentDataType.STRING)) return false;
                data.set(kind, PersistentDataType.STRING, "armor");
                lore(meta, recipe, Map.of(), recipe);
            }
            case "feather", "wool" -> {
                if (combat.tagged(armor, "silent") || !mark(meta, "boot_" + recipe + "_layer")) return false;
                boolean ready = data.has(key("boot_wool_layer"), PersistentDataType.BYTE)
                        && data.has(key("boot_feather_layer"), PersistentDataType.BYTE);
                if (ready) mark(meta, "silent");
                lore(meta, "silent", Map.of(), ready ? "silent" : recipe);
            }
            case "pearl" -> {
                if (!mark(meta, "condensed_ender_pearl_armor")) return false;
                lore(meta, recipe, Map.of(), recipe);
            }
            case "slime" -> {
                if (data.has(crawlBonus, PersistentDataType.DOUBLE)) return false;
                int percent = armor.getType() == Material.DIAMOND_BOOTS || armor.getType() == Material.NETHERITE_BOOTS ? 40 : 20;
                data.set(crawlBonus, PersistentDataType.DOUBLE, percent / 100.0);
                lore(meta, recipe, Map.of("percent", percent), recipe);
            }
            default -> { return false; }
        }
        return armor.setItemMeta(meta);
    }

    private boolean mark(ItemMeta meta, String id) {
        var data = meta.getPersistentDataContainer();
        NamespacedKey flag = key(id);
        if (data.has(flag, PersistentDataType.BYTE)) return false;
        data.set(flag, PersistentDataType.BYTE, (byte) 1);
        return true;
    }

    // Replace only the previous lines written by this upgrade, including after a language change.
    private void lore(ItemMeta meta, String group, Map<String, ?> values, String... ids) {
        var data = meta.getPersistentDataContainer();
        var plain = PlainTextComponentSerializer.plainText();
        var lines = new ArrayList<>(Objects.requireNonNullElse(meta.lore(), List.<Component>of()));
        NamespacedKey history = key("armor_lore_" + group);
        String previous = data.get(history, PersistentDataType.STRING);
        if (previous != null && !previous.isEmpty()) {
            for (String old : previous.split("\n")) {
                for (int i = lines.size() - 1; i >= 0; i--) {
                    if (plain.serialize(lines.get(i)).equals(old)) { lines.remove(i); break; }
                }
            }
        }
        List<String> updated = new ArrayList<>();
        for (String id : ids) {
            if (id.isEmpty()) continue;
            String line = plugin.files.flash.getString("armor-upgrades." + id, "");
            if (line.isBlank()) continue;
            Component text = plugin.text.render(line, values);
            lines.add(text);
            updated.add(plain.serialize(text));
        }
        if (updated.isEmpty()) data.remove(history);
        else data.set(history, PersistentDataType.STRING, String.join("\n", updated));
        meta.lore(lines);
    }

    private void addHealth(ItemMeta meta, Material type, int health) {
        EquipmentSlot equipment = slot(type);
        // Writing the first attribute component replaces all vanilla defaults on this stack.
        var defaults = type.getDefaultAttributeModifiers(equipment);
        for (var entry : defaults.asMap().entrySet()) {
            var current = meta.getAttributeModifiers(entry.getKey());
            if (current == null || current.isEmpty())
                for (var modifier : entry.getValue()) meta.addAttributeModifier(entry.getKey(), modifier);
        }
        var existing = meta.getAttributeModifiers(Attribute.MAX_HEALTH);
        NamespacedKey id = key("golden_apple_armor_health_" + equipment.name().toLowerCase(Locale.ROOT));
        if (existing != null) for (var modifier : List.copyOf(existing))
            if (modifier.getKey().equals(id)) meta.removeAttributeModifier(Attribute.MAX_HEALTH, modifier);
        meta.addAttributeModifier(Attribute.MAX_HEALTH, new AttributeModifier(id, health,
                AttributeModifier.Operation.ADD_NUMBER, equipment.getGroup()));
    }

    private void feedback(Player player, String recipe) {
        boolean apple = recipe.equals("normal") || recipe.equals("enchanted");
        boolean enchanted = recipe.equals("enchanted");
        var at = player.getLocation();
        if (apple) {
            player.swingHand(EquipmentSlot.HAND);
            combat.sound(player, at, enchanted ? Sound.BLOCK_ENCHANTMENT_TABLE_USE : Sound.ENTITY_PLAYER_LEVELUP,
                    0.72f, enchanted ? 1.44f : 1.72f);
            combat.sound(player, at, Sound.ITEM_ARMOR_EQUIP_GOLD, 0.55f, 1.38f);
        } else {
            combat.sound(player, at, Sound.BLOCK_SMITHING_TABLE_USE, 0.9f, 1.22f);
            combat.sound(player, at, recipe.equals("feather") || recipe.equals("wool")
                    ? Sound.BLOCK_WOOL_PLACE : Sound.BLOCK_AMETHYST_CLUSTER_HIT, 0.65f, 1.62f);
        }
        player.getWorld().spawnParticle(recipe.equals("normal") ? Particle.HAPPY_VILLAGER : Particle.ENCHANT,
                at.add(0, 1, 0), 24, 0.26, 0.32, 0.26, 0.04);
    }

    static int maximum(String type) { return "enchanted".equals(type) ? 2 : 3; }

    static int nextAppleLevel(String old, int level, String type) {
        if (old != null && !old.equals(type) || level < 0 || level >= maximum(type)) return 0;
        return level + 1;
    }

    static int bonus(String type, int level) {
        if (level <= 0) return 0;
        if ("enchanted".equals(type)) return level >= 2 ? 14 : 5;
        return level >= 3 ? 12 : level == 2 ? 8 : 3;
    }

    record Profile(boolean totem, int normal, int enchanted, boolean hasNormal, boolean hasEnchanted) {
        double multiplier(boolean ranged, double healthRatio, Profile target) {
            double melee = healthRatio < 0.20 ? 0.205 : healthRatio < 0.50 ? 0.105 : 0;
            double normalBonus = normal * (ranged ? 0.12 : melee) * (target.hasNormal ? 0.75 : 1);
            double enchantedBonus = ranged ? enchanted * 0.25 * (target.hasEnchanted ? 0.75 : 1) : 0;
            return (totem ? ranged ? 1.15 : 0.90 : 1) * (1 + normalBonus + enchantedBonus);
        }
    }

    private Profile profile(Player player) {
        boolean totem = false, hasNormal = false, hasEnchanted = false;
        int normal = 0, enchanted = 0;
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item == null || item.isEmpty()) continue;
            var data = item.getPersistentDataContainer();
            totem |= data.has(key("totem_armor"), PersistentDataType.BYTE);
            String type = data.get(appleType, PersistentDataType.STRING);
            if (type == null) continue;
            int level = data.getOrDefault(appleLevel, PersistentDataType.INTEGER, 0);
            // An unfinished layer weakens the opponent's bonus, but grants none of its own.
            if ("normal".equals(type)) { hasNormal = true; if (level >= 3) normal++; }
            if ("enchanted".equals(type)) { hasEnchanted = true; if (level >= 2) enchanted++; }
        }
        return new Profile(totem, normal, enchanted, hasNormal, hasEnchanted);
    }

    void outgoing(EntityDamageByEntityEvent event, Player owner, Player target) {
        if (event.isCancelled() || !combat.canDamage(combat.active(owner), owner, target)) return;
        Profile equipment = profile(owner);
        if (!equipment.totem && equipment.normal == 0 && equipment.enchanted == 0) return;
        var max = owner.getAttribute(Attribute.MAX_HEALTH);
        double healthRatio = owner.getHealth() / (max == null ? 20 : Math.max(1, max.getValue()));
        boolean ranged = event.getDamager() instanceof Projectile && !(event.getDamager() instanceof WindCharge);
        if (equipment.enchanted > 0 && healthRatio < 0.50)
            owner.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, 0, false, true, true));
        event.setDamage(event.getDamage() * equipment.multiplier(ranged, healthRatio, profile(target)));
    }

    private int layers(ItemStack item) {
        return item == null || item.isEmpty() ? 0
                : Math.clamp(item.getPersistentDataContainer().getOrDefault(tntLayers, PersistentDataType.INTEGER, 0), 0, 40);
    }

    static double resistance(int layers) { return Math.clamp(layers, 0, 160) * 0.005; }

    double reduceExplosion(Player player, double damage) {
        if (combat.active(player) == null) return damage;
        int total = 0;
        for (ItemStack item : player.getInventory().getArmorContents()) total += layers(item);
        if (total == 0) return damage;
        var at = player.getLocation().add(0, 1, 0);
        player.getWorld().spawnParticle(Particle.SMOKE, at, 10, 0.32, 0.28, 0.32, 0.018);
        player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 6, 0.24, 0.18, 0.24, 0.02);
        combat.sound(player, at, Sound.BLOCK_ANCIENT_DEBRIS_HIT, 0.42f, 0.78f);
        return damage * (1 - resistance(total));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void incoming(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || combat.active(player) == null) return;
        if (event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION) {
            double damage = reduceExplosion(player, event.getDamage());
            if (damage != event.getDamage()) event.setDamage(damage);
        }
        if (!(event instanceof EntityDamageByEntityEvent hit)) return;
        var source = hit.getDamager() instanceof Projectile shot && shot.getShooter() instanceof LivingEntity shooter
                ? shooter : hit.getDamager();
        boolean pet = source instanceof Tameable tamed && tamed.isTamed();
        if (!pet && !(source instanceof Enderman)) return;
        int pieces = 0;
        for (ItemStack item : player.getInventory().getArmorContents())
            if (combat.tagged(item, "condensed_ender_pearl_armor")) pieces++;
        if (pieces > 0) event.setDamage(event.getDamage() * (1 - pieces * (pet ? 0.15 : 0.125)));
    }

    static boolean canRescue(int damage, int maximum) { return maximum <= 0 || damage < maximum * 0.5; }

    private boolean breakTotemPiece(Player player) {
        var inventory = player.getInventory();
        ItemStack[] armor = inventory.getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            ItemStack item = armor[i];
            if (!combat.tagged(item, "totem_armor") || !(item.getItemMeta() instanceof Damageable meta)) continue;
            int maximum = meta.hasMaxDamage() ? meta.getMaxDamage() : item.getType().getMaxDurability();
            if (!canRescue(meta.getDamage(), maximum)) continue;
            armor[i] = null;
            inventory.setArmorContents(armor);
            var at = player.getLocation().add(0, 1, 0);
            player.getWorld().spawnParticle(Particle.ITEM, at, 18, 0.25, 0.30, 0.25, 0.06, item);
            combat.sound(player, at, Sound.ENTITY_ITEM_BREAK, 0.9f, 1.18f);
            player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, at, 80, 0.55, 0.75, 0.55, 0.18);
            combat.sound(player, at, Sound.ITEM_TOTEM_USE, 1f, 1f);
            return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void fatal(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || event.getFinalDamage() < player.getHealth()) return;
        Room room = combat.active(player);
        if (room == null || plugin.games.protectedNow(room, player.getUniqueId())) return;
        if (event.getDamageSource().getCausingEntity() instanceof Player attacker && attacker != player
                && !combat.canDamage(room, attacker, player)) return;
        if (!breakTotemPiece(player)) return;
        event.setCancelled(true);
        player.setHealth(1);
        player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1, false, true, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1, false, true, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0, false, true, true));
    }

    // Fallback for damage paths that reach vanilla's resurrection check without fatal().
    @EventHandler(priority = EventPriority.HIGHEST)
    public void resurrect(EntityResurrectEvent event) {
        if (event.getEntity() instanceof Player player && combat.active(player) != null
                && breakTotemPiece(player)) event.setCancelled(false);
    }

    void tick(Player player) {
        ItemStack boots = player.getInventory().getBoots();
        double value = boots == null || boots.isEmpty() ? 0
                : boots.getPersistentDataContainer().getOrDefault(crawlBonus, PersistentDataType.DOUBLE, 0.0);
        if (value <= 0 || !Double.isFinite(value) || combat.active(player) == null
                || !(player.isSwimming() || player.getPose() == Pose.SWIMMING || player.getHeight() <= 0.72)
                || player.isInWater() || player.getLocation().getBlock().getType() == Material.BUBBLE_COLUMN
                || player.isFlying() || player.isGliding() || player.isInsideVehicle()) {
            cleanup(player);
            return;
        }
        speed(player, Attribute.MOVEMENT_SPEED, crawlSpeed, value);
        speed(player, Attribute.SNEAKING_SPEED, sneakSpeed, value);
    }

    private void speed(Player player, Attribute attribute, NamespacedKey id, double value) {
        var instance = player.getAttribute(attribute);
        if (instance == null) return;
        var prior = instance.getModifier(id);
        if (prior != null && prior.getAmount() == value) return;
        if (prior != null) instance.removeModifier(id);
        if (value > 0) instance.addTransientModifier(new AttributeModifier(id, value, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    void cleanup(Player player) {
        speed(player, Attribute.MOVEMENT_SPEED, crawlSpeed, 0);
        speed(player, Attribute.SNEAKING_SPEED, sneakSpeed, 0);
    }
}
