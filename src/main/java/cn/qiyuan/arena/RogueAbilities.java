package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.ToIntFunction;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpectralArrow;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Per-life effects of the cards owned by a fighter. No damage is replayed or modified here. */
final class RogueAbilities implements Listener {
    private final ArenaPlugin plugin;
    private final NamespacedKey healthKey, speedKey, absorptionKey;
    private final Map<UUID, Life> lives = new HashMap<>();
    private long tick;

    RogueAbilities(ArenaPlugin plugin) {
        this.plugin = plugin;
        healthKey = new NamespacedKey(plugin, "rogue_toughness");
        speedKey = new NamespacedKey(plugin, "rogue_agility");
        absorptionKey = new NamespacedKey(plugin, "rogue_barrier");
        Bukkit.getScheduler().runTaskTimer(plugin, this::pulse, 1L, 1L);
    }

    /** A new instance starts every round, including draws. Only acquired cards survive. */
    static final class Life {
        final Room room;
        final int generation;
        private final ConfigurationSection config;
        private final ToIntFunction<String> levels;
        private final Map<String, Long> ready = new HashMap<>();
        private final Map<PotionEffectType, PotionEffect> effects = new HashMap<>();
        private final LinkedHashMap<UUID, Long> shots = new LinkedHashMap<>();
        private UUID comboTarget;
        private int comboHits, arrowHits, revengeUses;
        private long shotNumber, previousHit, nextHeal = Long.MAX_VALUE;
        private boolean resisted, shielded;

        Life(Room room, ConfigurationSection config, ToIntFunction<String> levels) {
            this.room = room;
            generation = room.generation;
            this.config = config;
            this.levels = levels;
        }

        boolean has(String id) {
            return levels.applyAsInt(id) > 0;
        }

        double value(String path, double fallback) {
            double value = config.getDouble("abilities." + path, fallback);
            return Double.isFinite(value) && value >= 0 ? value : fallback;
        }

        int ticks(String path, int seconds) {
            return (int) Math.round(20 * Math.min(Room.MAX_SECONDS, value(path, seconds)));
        }

        private int count(String path, int fallback) {
            return Math.clamp((long) value(path, fallback), 1, 1024);
        }

        double bonus(String id, String key, double fallback) {
            return Math.min(count(id + ".max-level", 3), Math.max(0, levels.applyAsInt(id)))
                    * value(id + "." + key, fallback);
        }

        boolean proc(String id, long now, int cooldown) {
            if (!has(id) || now < ready.getOrDefault(id, 0L)) return false;
            ready.put(id, now + ticks(id + ".cooldown", cooldown));
            return true;
        }

        boolean combo(UUID target, long now) {
            if (!has("combo") || now < ready.getOrDefault("combo", 0L)) return false;
            if (!target.equals(comboTarget)) {
                comboTarget = target;
                comboHits = 0;
            }
            if (++comboHits < count("combo.hits", 3)) return false;
            comboHits = 0;
            return proc("combo", now, 8);
        }

        void shoot(UUID arrow) {
            // An intervening missed or blocked shot leaves a gap in the sequence.
            if (shots.size() >= 128) shots.pollFirstEntry();
            shots.put(arrow, ++shotNumber);
        }

        Long takeShot(UUID arrow) {
            return shots.remove(arrow);
        }

        boolean precision(long shot, long now) {
            if (!has("precision") || shot <= previousHit || now < ready.getOrDefault("precision", 0L)) return false;
            arrowHits = shot == previousHit + 1 ? arrowHits + 1 : 1;
            previousHit = shot;
            if (arrowHits < count("precision.hits", 2)) return false;
            arrowHits = 0;
            return proc("precision", now, 6);
        }

        void contact(long now) {
            if (has("recovery")) nextHeal = now + ticks("recovery.delay", 8);
        }

        double recovery(long now) {
            if (now < nextHeal) return 0;
            nextHeal = now + Math.max(1, ticks("recovery.interval", 3));
            return value("recovery.heal", 1);
        }

        boolean lastStand(double health, double maxHealth) {
            if (resisted || !has("last-stand") || !(health > 0
                    && health < maxHealth * Math.min(1, value("last-stand.threshold", 0.3)))) return false;
            resisted = true;
            return true;
        }

        double barrier(double health) {
            if (shielded || !has("barrier") || !(health > 0 && health < value("barrier.threshold", 4))) return 0;
            shielded = true;
            return value("barrier.absorption", 4);
        }

        double revenge() {
            if (!has("revenge") || revengeUses >= count("revenge.uses", 2)) return 0;
            revengeUses++;
            return value("revenge.heal", 3);
        }

        double deathHeal(UUID fighter, UUID victim, UUID killer) {
            if (fighter.equals(victim) || !PvpEngine.enrolled(room, fighter)
                    || !PvpEngine.enrolled(room, victim)) return 0;
            if (Objects.equals(room.members.get(fighter), room.members.get(victim))) return revenge();
            return fighter.equals(killer) && has("bloodlust") ? value("bloodlust.heal", 4) : 0;
        }
    }

    void startLife(Room room, Player player) {
        clear(player);
        UUID id = player.getUniqueId();
        if (room.rogue == null || !room.members.containsKey(id) || room.spectators.contains(id)
                || room.exited.contains(id) || player.getWorld() != room.world) return;
        var growth = room.rogue.growth(id);
        Life life = new Life(room, room.rogue.cards.config(), growth::level);
        lives.put(id, life);
        modify(player, Attribute.MAX_HEALTH, healthKey, life.bonus("toughness", "health", 2),
                AttributeModifier.Operation.ADD_NUMBER);
        modify(player, Attribute.MOVEMENT_SPEED, speedKey, life.bonus("agility", "speed", 0.05),
                AttributeModifier.Operation.MULTIPLY_SCALAR_1);
        if (life.has("toughness")) player.setHealth(maximum(player));
    }

    private Life active(Player player) {
        UUID id = player.getUniqueId();
        Life life = lives.get(id);
        if (life == null || life.room.rogue == null || life.generation != life.room.generation) return null;
        if (plugin.pvp.active(player) != life.room) return null;
        return life;
    }

    private Player fighter(UUID id) {
        return Bukkit.getPlayer(id);
    }

    static boolean enemies(Room room, UUID attacker, UUID victim) {
        return PvpEngine.enrolled(room, attacker) && PvpEngine.enrolled(room, victim)
                && !Objects.equals(room.members.get(attacker), room.members.get(victim));
    }

    record Impact(boolean parry, boolean hit) {
        static Impact read(boolean usingShield, double blocked, double absorbed, double finalDamage) {
            return new Impact(usingShield && Double.isFinite(blocked) && blocked < 0,
                    Double.isFinite(finalDamage) && finalDamage > 0 || Double.isFinite(absorbed) && absorbed < 0);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void shoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !(event.getProjectile() instanceof Arrow || event.getProjectile() instanceof SpectralArrow)) return;
        Life life = active(player);
        if (life != null) life.shoot(event.getProjectile().getUniqueId());
    }

    // Paper exposes how much was actually blocked/absorbed as separate damage modifiers.
    // Using isBlocking() alone would also award a parry for a hit from behind.
    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim) || lives.isEmpty()) return;
        Life defense = active(victim);
        if (defense == null || !(event.getDamageSource().getCausingEntity() instanceof Player attacker)) return;
        Life offense = active(attacker);
        if (offense == null || offense.room != defense.room
                || !enemies(offense.room, attacker.getUniqueId(), victim.getUniqueId())) return;
        var damager = event.getDamager();
        boolean arrow = damager instanceof Arrow || damager instanceof SpectralArrow;
        if (!arrow && (damager != attacker || event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK)) return;
        Long shot = arrow ? offense.takeShot(damager.getUniqueId()) : null;
        if (arrow && shot == null) return; // A second contact or a projectile from another life.
        var block = EntityDamageEvent.DamageModifier.BLOCKING;
        var absorption = EntityDamageEvent.DamageModifier.ABSORPTION;
        var impact = Impact.read(victim.getActiveItem().getType() == Material.SHIELD,
                event.isApplicable(block) ? event.getDamage(block) : 0,
                event.isApplicable(absorption) ? event.getDamage(absorption) : 0, event.getFinalDamage());
        if (!impact.parry() && !impact.hit()) return;
        offense.contact(tick);
        defense.contact(tick);
        if (impact.parry() && defense.proc("parry", tick, 8)) effect(victim, defense, "parry", PotionEffectType.SPEED, 2, 1);
        if (!impact.hit()) {
            offense.comboHits = 0;
            return;
        }
        if (offense.combo(victim.getUniqueId(), tick)) effect(attacker, offense, "combo", PotionEffectType.SPEED, 3, 0);
        if (arrow) {
            if (offense.proc("archer", tick, 3)) {
                int arrows = Math.min(64, offense.count("archer.arrows", 1));
                attacker.getInventory().addItem(new ItemStack(Material.ARROW, arrows));
            }
            if (offense.precision(shot, tick)) effect(attacker, offense, "precision", PotionEffectType.SPEED, 3, 0);
        } else if (attacker.getInventory().getItemInMainHand().getType().name().endsWith("_AXE")
                && offense.proc("axe", tick, 6)) effect(attacker, offense, "axe", PotionEffectType.SPEED, 2, 0);
    }

    // Called by Games once a non-cancelled death is committed, before removing the victim from alive.
    void death(Room room, UUID victim, UUID killer) {
        Life lost = lives.get(victim);
        if (lost == null || lost.room != room || lost.generation != room.generation
                || !PvpEngine.enrolled(room, victim)) return;
        discard(victim, lost);
        for (UUID id : List.copyOf(room.alive)) {
            if (id.equals(victim)) continue;
            Player fighter = fighter(id);
            Life life = fighter == null ? null : active(fighter);
            if (life == null || life.room != room) continue;
            heal(fighter, life.deathHeal(id, victim, killer));
        }
    }

    private void pulse() {
        tick++;
        if (lives.isEmpty()) return;
        for (UUID id : List.copyOf(lives.keySet())) {
            Life life = lives.get(id);
            if (life == null) continue;
            if (!plugin.games.currentRound(life.room, life.generation)) {
                discard(id, life);
                continue;
            }
            if ((life.resisted || !life.has("last-stand")) && (life.shielded || !life.has("barrier"))
                    && tick < life.nextHeal) continue;
            Player player = fighter(id);
            if (player == null || active(player) != life) continue;
            // Check after native damage/absorption/totem resolution. Never change the triggering hit.
            double health = player.getHealth();
            if (life.has("last-stand") && life.lastStand(health, maximum(player)))
                effect(player, life, "last-stand", PotionEffectType.RESISTANCE, 4, 0);
            double shield = life.barrier(health);
            if (shield > 0) {
                modify(player, Attribute.MAX_ABSORPTION, absorptionKey, shield, AttributeModifier.Operation.ADD_NUMBER);
                var maximum = player.getAttribute(Attribute.MAX_ABSORPTION);
                if (maximum != null) player.setAbsorptionAmount(Math.min(maximum.getValue(), player.getAbsorptionAmount() + shield));
            }
            heal(player, life.recovery(tick));
        }
    }

    private static void effect(Player player, Life life, String id, PotionEffectType type, int seconds, int amplifier) {
        int duration = life.ticks(id + ".seconds", seconds);
        if (duration <= 0) return;
        int strength = (int) Math.min(255, life.value(id + ".amplifier", amplifier));
        PotionEffect effect = new PotionEffect(type, duration, strength, false, false, true);
        if (player.addPotionEffect(effect)) life.effects.put(type, effect);
    }

    private static void modify(Player player, Attribute attribute, NamespacedKey key,
                               double amount, AttributeModifier.Operation operation) {
        var instance = player.getAttribute(attribute);
        if (instance == null) return;
        instance.removeModifier(key);
        if (amount > 0 && Double.isFinite(amount))
            instance.addTransientModifier(new AttributeModifier(key, amount, operation));
    }

    private static double maximum(Player player) {
        return Objects.requireNonNull(player.getAttribute(Attribute.MAX_HEALTH)).getValue();
    }

    private static void heal(Player player, double amount) {
        if (amount <= 0 || player.isDead() || player.getHealth() <= 0) return;
        double health = player.getHealth(), maximum = maximum(player);
        if (health < maximum) player.setHealth(Math.min(maximum, health + amount));
    }

    void clear(Player player) {
        Life life = lives.remove(player.getUniqueId());
        if (life != null) removeEffects(player, life);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        clear(event.getPlayer());
    }

    private void discard(UUID id, Life life) {
        if (!lives.remove(id, life)) return;
        Player player = fighter(id);
        if (player != null) removeEffects(player, life);
    }

    private void removeEffects(Player player, Life life) {
        modify(player, Attribute.MAX_HEALTH, healthKey, 0, AttributeModifier.Operation.ADD_NUMBER);
        modify(player, Attribute.MOVEMENT_SPEED, speedKey, 0, AttributeModifier.Operation.MULTIPLY_SCALAR_1);
        modify(player, Attribute.MAX_ABSORPTION, absorptionKey, 0, AttributeModifier.Operation.ADD_NUMBER);
        if (player.isDead()) return;
        if (player.getHealth() > maximum(player)) player.setHealth(maximum(player));
        var maximum = player.getAttribute(Attribute.MAX_ABSORPTION);
        if (life.shielded && maximum != null && player.getAbsorptionAmount() > maximum.getValue())
            player.setAbsorptionAmount(maximum.getValue());
        life.effects.forEach((type, granted) -> {
            PotionEffect current = player.getPotionEffect(type);
            if (current != null && !current.hasParticles() && !current.isAmbient() && current.hasIcon()
                    && current.getAmplifier() == granted.getAmplifier() && current.getDuration() <= granted.getDuration())
                player.removePotionEffect(type);
        });
    }

    void endRound(Room room) {
        if (lives.isEmpty()) return;
        for (var entry : List.copyOf(lives.entrySet())) {
            if (entry.getValue().room == room) discard(entry.getKey(), entry.getValue());
        }
    }
}
