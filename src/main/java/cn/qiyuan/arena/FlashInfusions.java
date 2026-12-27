package cn.qiyuan.arena;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** GameFunXiao Flash weapon recipes. Only real player equipment participates. */
final class FlashInfusions implements Listener {
    private final ArenaPlugin plugin;
    private final FlashCombat combat;
    private record AllyHit(UUID target, int tick, ItemStack sword) {}
    private final Map<Player, AllyHit> allySwings = new WeakHashMap<>();

    FlashInfusions(ArenaPlugin plugin, FlashCombat combat) {
        this.plugin = plugin;
        this.combat = combat;
    }

    private NamespacedKey key(String id) { return combat.key("flash_" + id); }
    private static boolean sword(Material m) { return m.name().endsWith("_SWORD"); }
    private static boolean axe(Material m) { return m.name().endsWith("_AXE"); }
    private static boolean weapon(Material m) {
        return sword(m) || axe(m) || m == Material.TRIDENT || m == Material.CROSSBOW || m == Material.BOW;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void upgrade(InventoryClickEvent event) {
        if (event.getClick() != ClickType.RIGHT || !(event.getWhoClicked() instanceof Player player)
                || event.getView().getType() != InventoryType.CRAFTING
                || !player.getInventory().equals(event.getClickedInventory())) return;
        Room room = combat.active(player);
        if (room == null) return;
        ItemStack current = event.getCurrentItem(), cursor = event.getCursor();
        if (current == null || current.isEmpty() || cursor.isEmpty()) return;
        boolean reversed = weapon(cursor.getType()) || cursor.getType() == Material.WIND_CHARGE;
        ItemStack original = reversed ? cursor : current, catalyst = reversed ? current : cursor;
        Material type = original.getType(), mat = catalyst.getType();
        boolean wind = type == Material.WIND_CHARGE && mat == Material.BREEZE_ROD;
        if (!wind && (!weapon(type) || original.getAmount() != 1)) return;
        ItemStack result = original.asQuantity(1);
        int cost;
        if (wind) {
            if (combat.tagged(original, "wind_stage")) result = combat.enhancedWind(1);
            else result.editMeta(meta -> {
                mark(meta, "wind_stage");
                meta.itemName(plugin.text.parse(plugin.files.flash.getString("weapon-upgrades.stage", "")));
                meta.setEnchantmentGlintOverride(true);
            });
            cost = 1;
        } else {
            ItemMeta meta = result.getItemMeta();
            cost = infuse(original, meta, catalyst);
            if (cost < 0) return;
            if (!result.setItemMeta(meta)) cost = 0;
        }
        event.setCancelled(true);
        ItemStack rest = catalyst.getAmount() > cost ? catalyst.asQuantity(catalyst.getAmount() - cost) : null;
        ItemStack extra = original.getAmount() > 1 ? original.asQuantity(original.getAmount() - 1)
                : mat == Material.DRAGON_BREATH ? new ItemStack(Material.GLASS_BOTTLE) : null;
        int spare = player.getInventory().firstEmpty();
        // Keep both stack remainders or reject the entire transaction before changing inventory.
        if (cost == 0 || cost > catalyst.getAmount() || (extra != null && rest != null && spare < 0)) {
            combat.sound(player, player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.62f, 0.86f);
            return;
        }
        combat.ensureSession(player, room);
        if (extra != null) {
            if (rest == null) rest = extra;
            else player.getInventory().setItem(spare, extra);
        }
        event.setCurrentItem(reversed ? rest : result);
        player.setItemOnCursor(reversed ? result : rest);
        Sound sound = mat == Material.DRAGON_BREATH ? Sound.ITEM_BOTTLE_FILL_DRAGONBREATH
                : mat == Material.BREEZE_ROD || combat.kind(catalyst).equals("enhanced_wind")
                ? Sound.ENTITY_BREEZE_WIND_BURST : Sound.BLOCK_SMITHING_TABLE_USE;
        combat.sound(player, player.getLocation(), sound, 0.8f, 1.2f);
        player.getWorld().spawnParticle(Particle.ENCHANT, player.getLocation().add(0, 1, 0), 24, .28, .22, .28, .03);
        combat.later(player, room, 1, player::updateInventory);
    }

    // Negative means unrelated. Zero means a known recipe that cannot be applied again.
    private int infuse(ItemStack weapon, ItemMeta meta, ItemStack catalyst) {
        Material type = weapon.getType(), mat = catalyst.getType();
        var data = meta.getPersistentDataContainer();
        String kind = combat.kind(weapon);
        if (sword(type) && combat.kind(catalyst).equals("enhanced_wind")) {
            if (kind.equals("storm_sword") || combat.tagged(weapon, "storm_sword_kinetic")) return 0;
            int level = data.getOrDefault(key("storm_sword_level"), PersistentDataType.INTEGER, 0);
            int cost = level == 0 ? 2 : 1;
            if (cost == 2) {
                level = stormLevel(ThreadLocalRandom.current().nextDouble());
                data.set(key("storm_sword_level"), PersistentDataType.INTEGER, level);
                lore(meta, "storm", Map.of("level", List.of("I", "II", "III").get(level - 1)));
            } else {
                mark(meta, "storm_sword_kinetic");
                lore(meta, "kinetic", Map.of());
            }
            meta.addEnchant(Enchantment.WIND_BURST, Math.clamp(level, 1, 3), true);
            return cost;
        }
        if (sword(type) && (mat == Material.POTION || mat == Material.SPLASH_POTION || mat == Material.LINGERING_POTION)) {
            var effects = ((PotionMeta) catalyst.getItemMeta()).getAllEffects();
            if (effects.isEmpty()) return -1;
            int slot = freeSlot(uses(meta, 1), uses(meta, 2));
            if (slot == 0) return 0;
            data.set(key("sword_potion_" + slot + "_data"), PersistentDataType.BYTE_ARRAY, catalyst.asQuantity(1).serializeAsBytes());
            updatePotion(meta, slot, 3, effects);
            return 1;
        }
        if (mat == Material.ENCHANTED_BOOK && catalyst.getItemMeta() instanceof EnchantmentStorageMeta book) {
            boolean applied = false;
            for (var entry : book.getStoredEnchants().entrySet()) {
                Enchantment enchant = entry.getKey();
                boolean allowed = sword(type) && (enchant == Enchantment.BLAST_PROTECTION || enchant == Enchantment.LOYALTY || enchant == Enchantment.PIERCING)
                        || type == Material.TRIDENT && (enchant == Enchantment.SHARPNESS || enchant == Enchantment.LOYALTY
                        || enchant == Enchantment.RIPTIDE && !combat.tagged(weapon, "prismarine_trident"))
                        || type == Material.CROSSBOW && (enchant == Enchantment.PIERCING || enchant == Enchantment.MULTISHOT);
                if (allowed && entry.getValue() > meta.getEnchantLevel(enchant))
                    applied |= meta.addEnchant(enchant, entry.getValue(), true);
            }
            return applied ? 1 : -1;
        }
        if (mat == Material.BREEZE_ROD && type == Material.TRIDENT) return tag(meta, "wind_rod_trident", "trident-rod");
        if (mat == Material.BREEZE_ROD && type == Material.CROSSBOW) return tag(meta, "wind_rod_crossbow", "crossbow-rod");
        if (mat == Material.PRISMARINE_SHARD && type == Material.TRIDENT)
            return meta.hasEnchant(Enchantment.RIPTIDE) ? 0 : tag(meta, "prismarine_trident", "prismarine");
        if (mat == Material.AMETHYST_CLUSTER && type == Material.CROSSBOW) return tag(meta, "amethyst_crossbow", "amethyst");
        if (mat == Material.DRAGON_BREATH && (type == Material.BOW || type == Material.CROSSBOW))
            return tag(meta, "dragon_breath_weapon", type == Material.BOW ? "dragon-bow" : "dragon-crossbow");
        if (!sword(type) && !axe(type)) return -1;
        if (kind.equals("stable_sword") || combat.tagged(weapon, "stable_sword")) return -1;
        if (mat == Material.REDSTONE) {
            if (tag(meta, "redstone_stabilizer", "redstone") == 0) return 0;
            // An explicit attributes component replaces vanilla defaults, including damage.
            for (var entry : type.getDefaultAttributeModifiers(EquipmentSlot.HAND).entries()) {
                var current = meta.getAttributeModifiers(entry.getKey());
                if (current == null || current.isEmpty()) meta.addAttributeModifier(entry.getKey(), entry.getValue());
            }
            meta.addAttributeModifier(Attribute.ATTACK_SPEED, new AttributeModifier(key("redstone_speed"), .10,
                    AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.MAINHAND));
            return 1;
        }
        Upgrade upgrade = material(type, mat);
        if (upgrade == null) return -1;
        String route = sword(type) ? "sword" : "axe";
        NamespacedKey bonus = key("material_" + route + "_bonus");
        if (kind.equals("storm_sword") || kind.equals("material_axe") || data.has(bonus)) return 0;
        data.set(bonus, PersistentDataType.DOUBLE, upgrade.bonus);
        // Remove defaults copied by a prior stabilizer, leaving unrelated custom modifiers intact.
        for (var entry : type.getDefaultAttributeModifiers(EquipmentSlot.HAND).entries())
            meta.removeAttributeModifier(entry.getKey(), entry.getValue());
        if (sword(type)) combat.applyMaterialSwordAttributeModifiers(meta, type, upgrade.bonus, upgrade.cost);
        else {
            data.set(key("kind"), PersistentDataType.STRING, "material_axe");
            data.set(key("material_axe_cooldown"), PersistentDataType.DOUBLE, upgrade.cost);
            combat.applyMaterialAxeAttackSpeedModifier(meta, type, upgrade.bonus, upgrade.cost);
        }
        lore(meta, route, Map.of("bonus", Math.round(upgrade.bonus * 100), "cost", Math.round(upgrade.cost * 100)));
        return 1;
    }

    private void mark(ItemMeta meta, String id) {
        meta.getPersistentDataContainer().set(key(id), PersistentDataType.BYTE, (byte) 1);
    }

    private int tag(ItemMeta meta, String id, String line) {
        if (meta.getPersistentDataContainer().has(key(id))) return 0;
        mark(meta, id);
        lore(meta, line, Map.of());
        return 1;
    }

    private void lore(ItemMeta meta, String id, Map<String, ?> values) {
        String template = plugin.files.flash.getString("weapon-upgrades." + id, "");
        if (!template.isBlank()) {
            var lines = new ArrayList<>(Objects.requireNonNullElse(meta.lore(), List.<Component>of()));
            lines.add(plugin.text.render(template, values));
            meta.lore(lines);
        }
    }

    static int stormLevel(double roll) { return roll < .06 ? 3 : roll < .30 ? 2 : 1; }
    static int freeSlot(int a, int b) { return a <= 0 ? 1 : b <= 0 ? 2 : 0; }
    record Upgrade(double bonus, double cost) {}
    static Upgrade material(Material weapon, Material catalyst) {
        if (!sword(weapon) && !axe(weapon)) return null;
        String wood = catalyst.name();
        boolean blade = sword(weapon);
        return switch (weapon.name().split("_", 2)[0]) {
            case "WOODEN" -> wood.endsWith("_LOG") || wood.endsWith("_WOOD") || wood.endsWith("_STEM")
                    || wood.endsWith("_HYPHAE") || wood.equals("BAMBOO_BLOCK") || wood.equals("STRIPPED_BAMBOO_BLOCK")
                    ? blade ? new Upgrade(.30, .10) : new Upgrade(.10, .30) : null;
            case "STONE" -> catalyst != Material.COBBLESTONE ? null : blade ? new Upgrade(.30, .15) : new Upgrade(.15, .30);
            case "COPPER" -> catalyst != Material.COPPER_BLOCK ? null : blade ? new Upgrade(.30, .10) : new Upgrade(.10, .30);
            case "IRON" -> catalyst != Material.IRON_BLOCK ? null : blade ? new Upgrade(.45, .20) : new Upgrade(.30, .80);
            case "GOLDEN" -> catalyst != Material.GOLD_BLOCK ? null : blade ? new Upgrade(.55, .25) : new Upgrade(.20, .40);
            case "DIAMOND" -> catalyst != Material.DIAMOND_BLOCK ? null : blade ? new Upgrade(.40, .25) : new Upgrade(.40, 1);
            case "NETHERITE" -> catalyst != Material.NETHERITE_INGOT ? null : blade ? new Upgrade(.35, .30) : new Upgrade(1, 2);
            default -> null;
        };
    }

    double axeMultiplier(ItemStack weapon, int pieces) {
        Double bonus = weapon.getPersistentDataContainer().get(key("material_axe_bonus"), PersistentDataType.DOUBLE);
        return bonus == null ? FlashRules.axeMultiplier(pieces) : multiplier(bonus, pieces);
    }
    static double multiplier(double bonus, int pieces) {
        return pieces <= 0 ? 1 + bonus : (1 + FlashRules.axeBonusRemaining(bonus, pieces)) / (1 + bonus);
    }
    long axeCooldown(ItemStack weapon, double ticks) {
        double cost = weapon.getPersistentDataContainer().getOrDefault(key("material_axe_cooldown"), PersistentDataType.DOUBLE, 1.0);
        return Math.max(1L, (long) (Math.max(250L, (long) (ticks * 50)) * cost));
    }

    private int uses(ItemMeta meta, int slot) {
        return meta.getPersistentDataContainer().getOrDefault(key("sword_potion_" + slot + "_uses"), PersistentDataType.INTEGER, 0);
    }

    private void updatePotion(ItemMeta meta, int slot, int uses, List<PotionEffect> effects) {
        var data = meta.getPersistentDataContainer();
        String prefix = "sword_potion_" + slot + "_";
        var lines = new ArrayList<>(Objects.requireNonNullElse(meta.lore(), List.<Component>of()));
        var plain = PlainTextComponentSerializer.plainText();
        String old = data.get(key(prefix + "line"), PersistentDataType.STRING);
        if (old != null) for (int i = lines.size() - 1; i >= 0; i--) {
            if (plain.serialize(lines.get(i)).equals(old)) { lines.remove(i); break; }
        }
        data.remove(key(prefix + "line"));
        if (uses <= 0) {
            data.remove(key(prefix + "data"));
            data.remove(key(prefix + "uses"));
        } else {
            data.set(key(prefix + "uses"), PersistentDataType.INTEGER, uses);
            String template = plugin.files.flash.getString("weapon-upgrades.potion", "");
            if (!template.isBlank()) {
                var details = Component.text();
                for (PotionEffect effect : effects) {
                    if (!details.children().isEmpty()) details.append(Component.text(" / "));
                    details.append(Component.translatable(effect.getType().translationKey()))
                            .append(Component.text(" " + (effect.getAmplifier() + 1)));
                }
                Component line = plugin.text.render(template, Map.of("slot", slot, "uses", uses))
                        .replaceText(b -> b.matchLiteral("{effects}").replacement(details.build()));
                lines.add(line);
                data.set(key(prefix + "line"), PersistentDataType.STRING, plain.serialize(line));
            }
        }
        meta.lore(lines.isEmpty() ? null : lines);
    }

    // Friendly fire is denied in Events at HIGHEST. Record a real direct swing so that
    // owner-attributed projectiles and sword waves cannot spend potions or heal allies.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void allySwing(PrePlayerAttackEntityEvent event) {
        Player player = event.getPlayer();
        allySwings.remove(player);
        if (!event.willAttack() || !(event.getAttacked() instanceof Player target)) return;
        Room room = combat.active(player);
        if (!ally(room, player, target)) return;
        ItemStack stack = player.getInventory().getItemInMainHand();
        if (!sword(stack.getType()) || !stack.hasItemMeta()) return;
        ItemMeta meta = stack.getItemMeta();
        if (uses(meta, 1) > 0 || uses(meta, 2) > 0)
            allySwings.put(player, new AllyHit(target.getUniqueId(), player.getTicksLived(), stack.clone()));
    }

    private boolean ally(Room room, Player player, Player target) {
        return room != null && !room.friendlyFire && player != target && combat.active(target) == room
                && room.members.get(player.getUniqueId()) != null
                && Objects.equals(room.members.get(player.getUniqueId()), room.members.get(target.getUniqueId()))
                && !plugin.games.protectedNow(room, target.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void allyHit(EntityDamageByEntityEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || !(event.getDamager() instanceof Player player) || !(event.getEntity() instanceof Player target)) return;
        AllyHit hit = allySwings.remove(player);
        if (hit == null || !hit.target.equals(target.getUniqueId()) || hit.tick != player.getTicksLived()
                || !ally(combat.active(player), player, target)) return;
        ItemStack weapon = player.getInventory().getItemInMainHand();
        if (weapon.isSimilar(hit.sword)) applyPotion(event, player, target, weapon, true);
    }

    // FlashCombat has already excluded indirect hits, swapped weapons and protected players.
    void applySwordPotionHit(EntityDamageByEntityEvent event, Player attacker, Player target, ItemStack weapon) {
        applyPotion(event, attacker, target, weapon, false);
    }

    private void applyPotion(EntityDamageByEntityEvent event, Player attacker, Player target, ItemStack weapon, boolean ally) {
        if (!sword(weapon.getType()) || !weapon.hasItemMeta()) return;
        ItemMeta meta = weapon.getItemMeta();
        boolean changed = false;
        for (int slot = 1; slot <= 2; slot++) {
            int left = uses(meta, slot);
            if (left <= 0) continue;
            byte[] raw = meta.getPersistentDataContainer().get(key("sword_potion_" + slot + "_data"), PersistentDataType.BYTE_ARRAY);
            if (raw == null) continue;
            ItemStack potion;
            try { potion = ItemStack.deserializeBytes(raw); } catch (RuntimeException invalid) { continue; }
            if (!(potion.getItemMeta() instanceof PotionMeta effects)) continue;
            boolean applied = false;
            for (PotionEffect effect : effects.getAllEffects()) {
                if (effect.getType() == PotionEffectType.INSTANT_HEALTH) {
                    if (!ally) continue;
                    var max = target.getAttribute(Attribute.MAX_HEALTH);
                    if (max == null) continue;
                    target.setHealth(Math.min(max.getValue(), target.getHealth() + 4.0));
                } else if (effect.getType() == PotionEffectType.INSTANT_DAMAGE) {
                    if (ally) continue;
                    event.setDamage(event.getDamage() + Math.max(1.0, 3.0 * (effect.getAmplifier() + 1)));
                } else {
                    if (ally && effect.getType().getEffectCategory() != PotionEffectType.Category.BENEFICIAL) continue;
                    target.addPotionEffect(effect);
                }
                applied = true;
            }
            if (applied) {
                updatePotion(meta, slot, left - 1, effects.getAllEffects());
                changed = true;
            }
        }
        if (!changed) return;
        weapon.setItemMeta(meta);
        attacker.getInventory().setItemInMainHand(weapon);
        target.getWorld().spawnParticle(Particle.WITCH, target.getLocation().add(0, 1.15, 0), 18, .22, .22, .22, .04);
        combat.sound(attacker, attacker.getLocation(), Sound.ENTITY_WITCH_DRINK, .55f, 1.28f);
    }
}
