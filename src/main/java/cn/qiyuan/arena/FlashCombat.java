package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.KineticWeapon;
import io.papermc.paper.event.entity.EntityLoadCrossbowEvent;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.*;
import org.bukkit.scheduler.*;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Standalone Arena adaptation of GameFunXiao's actual Flash combat. Survival crafting,
 * hunter roles, advancements and world generation deliberately remain in GameFun.
 * All asynchronous-looking work below is synchronous Bukkit work scoped to one room
 * generation and one living participant; cleanup must run before inventory recovery.
 */
@SuppressWarnings("deprecation")
final class FlashCombat implements Listener, AutoCloseable {
    private final ArenaPlugin plugin;
    private final FlashArmor armorUpgrades;
    private final FlashInfusions infusions;
    private final Map<String, Boolean> largeMaps = new HashMap<>();
    private Object configuredKits;
    private final NamespacedKey kindKey, payloadTypeKey, payloadDataKey, upgradedItemKey;
    private final NamespacedKey materialSwordDamageModifierKey, materialSwordAttackSpeedModifierKey;
    private final NamespacedKey materialAxeDamageBonusKey, materialAxeAttackSpeedModifierKey;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private record WaveHit(UUID owner, UUID target) {}
    private WaveHit waveHit;
    private final Map<UUID, List<BukkitTask>> tasks = new HashMap<>();
    private final Map<UUID, Set<Entity>> entities = new HashMap<>();
    private final Map<UUID, Shot> shots = new HashMap<>();
    private final Map<UUID, UUID> recentAxeTarget = new HashMap<>();
    private final Map<UUID, Long> recentAxeTime = new HashMap<>();
    private final Map<UUID, PendingShieldBreak> pendingShieldBreaks = new HashMap<>();
    private final Set<UUID> blockImmune = new HashSet<>();
    private final Map<UUID, Long> blockImmuneUntil = new HashMap<>();
    private boolean closed;
    private long ticks;

    // Values and geometry match FlashModeManager: 11 independently blocked lanes.
    private static final double BOOMERANG_HALF_WIDTH = 2.5D;
    private static final double WAVE_MAX_VERTICAL = 0.10D;
    private static final int WAVE_PARTIAL_BLOCK_LANES = 11;
    private static final double WAVE_MAX_FORWARD = 1.45D;
    private static final double WAVE_PARTICLE_FRAME_SPACING = 2.65D;
    private static final double WAVE_PARTICLE_SAMPLE_STEP = 0.24D;
    private static final double SWORD_WAVE_DAMAGE_MULTIPLIER = 1.70D;
    private static final double SWORD_WAVE_INITIAL_DAMAGE_MIN = 0.75D;
    private static final double SWORD_WAVE_INITIAL_DAMAGE_MAX = 1.25D;
    private static final double SWORD_WAVE_DISTANCE_MIN_MULTIPLIER = 0.25D;
    private static final double SWORD_WAVE_EXPLOSION_DAMAGE_MULTIPLIER = 3.50D;
    private static final double EXPLOSIVE_SWORD_BLOCK_RADIUS_MULTIPLIER = 0.50D;
    private static final double CROSSBOW_SWORD_DAMAGE_MULTIPLIER = 1.20D;
    private static final double CROSSBOW_SWORD_EXPLOSION_DAMAGE_MULTIPLIER = 3.00D;
    private static final double FLYING_SWORD_WATER_SPEED_MULTIPLIER = 0.42D;
    private static final double FLASH_WIND_CHARGE_CROSSBOW_SPEED_MULTIPLIER = 5.00D;
    private static final double FLASH_WIND_CHARGE_MANUAL_SPEED_CAP = 4.60D;
    private static final int BOW_WIND_CHARGE_DURABILITY_COST = 2;
    private static final int BOW_ENHANCED_WIND_CHARGE_DURABILITY_COST = 3;

    FlashCombat(ArenaPlugin plugin) {
        this.plugin = plugin;
        armorUpgrades = new FlashArmor(plugin, this);
        infusions = new FlashInfusions(plugin, this);
        kindKey = key("flash_kind"); payloadTypeKey = key("flash_crossbow_payload_type");
        payloadDataKey = key("flash_crossbow_payload_data"); upgradedItemKey = key("flash_upgrade_applied");
        materialSwordDamageModifierKey = key("flash_material_sword_damage");
        materialSwordAttackSpeedModifierKey = key("flash_material_sword_speed");
        materialAxeDamageBonusKey = key("flash_material_axe_damage");
        materialAxeAttackSpeedModifierKey = key("flash_material_axe_speed");
    }
    NamespacedKey key(String name) { return new NamespacedKey(plugin, name); }
    List<String> loadouts() { return FlashRules.LOADOUTS; }
    String name(String id) { return plugin.files.flash.getString("loadouts." + validLoadout(id) + ".name", id); }
    private String validLoadout(String id) {
        if (!loadouts().contains(id)) throw new IllegalArgumentException("闪光装备方案不存在。");
        return id;
    }
    ItemStack[] kit() { return kit("standard"); }
    ItemStack[] kit(String loadout) {
        String preset = FlashRules.presetKey(validLoadout(loadout));
        ItemStack[] result = StudioKits.apply(plugin, plugin.files.studio, preset, rawKit(loadout));
        if ("standard".equals(loadout)) {
            for (ItemStack stack : result) {
                migrateLegacyPreset(stack);
                prepareSpear(stack);
            }
        }
        return result;
    }
    void invalidateKitCache(){largeMaps.clear();}
    boolean usesLargeMap(String loadout) {
        validLoadout(loadout);
        if (configuredKits != plugin.files.studio) {
            configuredKits = plugin.files.studio;
            largeMaps.clear();
        }
        return largeMaps.computeIfAbsent(loadout, id -> {
            if (Arrays.stream(kit(id)).anyMatch(FlashKits::containsMace)) return true;
            var supply = supply(id);
            return supply != null && Arrays.stream(supply.enderChest()).anyMatch(FlashKits::containsMace);
        });
    }
    ItemStack[] rawKit(String loadout) {
        validLoadout(loadout);
        if (!"standard".equals(loadout)) return FlashKits.inventory(imported(loadout));
        FlashModeManager engine = plugin.flashRuntime.engine;
        ItemStack[] kit = new ItemStack[41];
        for (int i = 36; i <= 39; i++) {
            Material type = switch (i) {
                case 36 -> Material.DIAMOND_BOOTS; case 37 -> Material.DIAMOND_LEGGINGS;
                case 38 -> Material.DIAMOND_CHESTPLATE; default -> Material.DIAMOND_HELMET;
            };
            kit[i] = engine.createFlashPresetArmor(type, i == 38 || i == 39, i == 36);
            kit[i].editMeta(meta -> {
                meta.itemName(plugin.text.parse(plugin.files.flash.getString("armor-names." + type.name(), type.name())));
                meta.setEnchantmentGlintOverride(true);
            });
            kit[i].addEnchantment(Enchantment.PROTECTION, 2);
        }
        kit[0] = stormSword(); kit[1] = materialAxe(); kit[2] = item(Material.SHIELD, "shield", 1);
        kit[3] = item(Material.WIND_CHARGE, "wind", 32); kit[4] = enhancedWind(8);
        kit[5] = throwingSword(); kit[6] = throwingSword(); kit[7] = new ItemStack(Material.GOLDEN_APPLE, 4);
        kit[8] = new ItemStack(Material.COOKED_BEEF, 16);
        for (int i = 9; i <= 14; i++) kit[i] = throwingSword();
        kit[40] = item(Material.WIND_CHARGE, "wind", 32);
        return kit;
    }
    private org.bukkit.configuration.ConfigurationSection imported(String id) {
        return Objects.requireNonNull(plugin.files.flash.getConfigurationSection("loadouts." + validLoadout(id)),
                "闪光装备配置不存在：" + id);
    }
    FlashKits.Supply supply(String id) {
        return "standard".equals(validLoadout(id)) ? null : FlashKits.supply(imported(id));
    }
    ItemStack[] enderChest(String id) {
        FlashKits.Supply supply = supply(id);
        return supply == null ? new ItemStack[27] : supply.enderChest();
    }
    int experienceLevel(String id) {
        FlashKits.Supply supply = supply(id);
        return supply == null ? 0 : supply.experienceLevel();
    }
    private ItemStack stormSword() {
        return presetItem(plugin.flashRuntime.engine.createFlashPresetStormSword(), "storm_sword");
    }
    private ItemStack materialAxe() {
        return presetItem(plugin.flashRuntime.engine.createFlashPresetMaterialAxe(), "material_axe");
    }
    private ItemStack throwingSword() {
        ItemStack sword = item(Material.IRON_SWORD, "throwing_sword", 1);
        sword.addUnsafeEnchantment(Enchantment.PIERCING, 1);
        sword.addUnsafeEnchantment(Enchantment.BLAST_PROTECTION, 1); return sword;
    }
    ItemStack enhancedWind(int amount) {
        ItemStack wind = plugin.flashRuntime.engine.createEnhancedWindCharge();
        wind.setAmount(amount);
        return presetItem(wind, "enhanced_wind");
    }
    private ItemStack presetItem(ItemStack item, String kind) {
        item.editMeta(meta -> {
            String name = plugin.files.flash.getString("items." + kind + ".name");
            if (name != null) meta.itemName(plugin.text.parse(name));
            meta.setEnchantmentGlintOverride(true);
        });
        return item;
    }
    private ItemStack item(Material material, String kind, int amount) {
        ItemStack item = new ItemStack(material, amount); ItemMeta meta = item.getItemMeta();
        meta.itemName(plugin.text.parse(plugin.files.flash.getString("items." + kind + ".name", material.name())));
        meta.lore(plugin.files.flash.getStringList("items." + kind + ".lore").stream().map(plugin.text::parse).toList());
        meta.getPersistentDataContainer().set(kindKey, PersistentDataType.STRING, kind);
        if ("throwing_sword".equals(kind)) meta.getPersistentDataContainer().set(upgradedItemKey, PersistentDataType.BYTE, (byte) 1);
        if (!kind.equals("wind")) meta.setEnchantmentGlintOverride(true);
        item.setItemMeta(meta); return item;
    }
    /** Upgrades a serialized copy of a previous Arena preset without resetting owner edits. */
    private void migrateLegacyPreset(ItemStack item) {
        if (!isUpgradeApplied(item)) return;
        String kind = kind(item);
        if (kind.isEmpty() || kind.equals("throwing_sword")) return;

        Material type = item.getType();
        FlashModeManager engine = plugin.flashRuntime.engine;
        ItemMeta meta = item.getItemMeta();
        ItemStack source = switch (kind) {
            case "armor" -> switch (type) {
                case DIAMOND_BOOTS, DIAMOND_LEGGINGS, DIAMOND_CHESTPLATE, DIAMOND_HELMET ->
                        engine.createFlashPresetArmor(type, tagged(item, "storm_armor"),
                                type == Material.DIAMOND_BOOTS && tagged(item, "silent"));
                default -> null;
            };
            case "storm_sword" -> type == Material.DIAMOND_SWORD ? engine.createFlashPresetStormSword() : null;
            case "material_axe" -> type == Material.DIAMOND_AXE ? engine.createFlashPresetMaterialAxe() : null;
            case "core_shield" -> type == Material.SHIELD ? engine.createUnstableCoreShield() : null;
            case "enhanced_wind" -> type == Material.PAPER ? engine.createEnhancedWindCharge() : null;
            case "mace" -> type == Material.MACE ? engine.createUnstableMace(meta.getPersistentDataContainer()
                    .getOrDefault(key("flash_mace_level"), PersistentDataType.INTEGER, 1)) : null;
            default -> null;
        };
        if (source != null) {
            ItemMeta nativeMeta = source.getItemMeta();
            nativeMeta.getPersistentDataContainer().copyTo(meta.getPersistentDataContainer(), false);
            if (type == Material.DIAMOND_SWORD || type == Material.DIAMOND_AXE) {
                replaceLegacyWeaponModifiers(meta, nativeMeta, type);
            }
        }
        // The old factory applied this generic flag to all items, including uninfused shields.
        // In the GameFun engine it activates enchantment infusions on top of targeted upgrades.
        meta.getPersistentDataContainer().remove(upgradedItemKey);
        item.setItemMeta(meta);
    }
    private void replaceLegacyWeaponModifiers(ItemMeta meta, ItemMeta nativeMeta, Material type) {
        boolean sword = type == Material.DIAMOND_SWORD;
        removeAttributeModifierByKey(meta, Attribute.ATTACK_DAMAGE,
                sword ? materialSwordDamageModifierKey : materialAxeDamageBonusKey);
        removeAttributeModifierByKey(meta, Attribute.ATTACK_SPEED,
                sword ? materialSwordAttackSpeedModifierKey : materialAxeAttackSpeedModifierKey);
        var modifiers = nativeMeta.getAttributeModifiers();
        if (modifiers != null) modifiers.forEach((attribute, modifier) -> {
            removeAttributeModifierByKey(meta, attribute, modifier.getKey());
            meta.addAttributeModifier(attribute, modifier);
        });
    }
    private void mark(ItemStack item, String name, byte value) {
        ItemMeta meta = item.getItemMeta(); meta.getPersistentDataContainer().set(key("flash_" + name), PersistentDataType.BYTE, value); item.setItemMeta(meta);
    }
    String kind(ItemStack item) {
        return item == null || !item.hasItemMeta() ? "" : item.getItemMeta().getPersistentDataContainer().getOrDefault(kindKey, PersistentDataType.STRING, "");
    }
    boolean tagged(ItemStack item, String name) {
        return item != null && item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(key("flash_" + name), PersistentDataType.BYTE);
    }
    private int armorPieces(Player player, String name) {
        return (int) Arrays.stream(player.getInventory().getArmorContents()).filter(item -> name.equals("armor") ? kind(item).equals("armor") : tagged(item, name)).count();
    }
    private boolean soundEnabled() {
        return plugin.getConfig().getBoolean("sounds.enabled", true) && plugin.files.flash.getBoolean("sounds.enabled", true);
    }
    private float soundVolume(float volume) {
        double configured = plugin.files.flash.getDouble("sounds.volume", 1.0);
        return (float) (volume * (Double.isFinite(configured) ? Math.clamp(configured, 0, 1) : 1.0));
    }
    void sound(Player player, Location location, Sound event, float volume, float pitch) {
        if (soundEnabled() && player.isOnline()) player.playSound(location, event, soundVolume(volume), pitch);
    }
    void sound(World world, Location location, Sound event, float volume, float pitch) {
        if (soundEnabled()) world.playSound(location, event, soundVolume(volume), pitch);
    }
    Room active(Player player) {
        if (closed || player == null || !player.isOnline() || player.isDead()) return null;
        Room room = plugin.games.room(player);
        return room != null && room.duel == Room.Duel.FLASH && room.state == Room.State.PLAYING
                && room.world == player.getWorld() && room.alive.contains(player.getUniqueId()) ? room : null;
    }
    void ensureSession(Player player, Room room) { session(player, room); }
    private Session session(Player player, Room room) {
        Session old = sessions.get(player.getUniqueId());
        if (old != null && old.room == room && old.generation == room.generation) return old;
        cleanup(player); Session created = new Session(room); sessions.put(player.getUniqueId(), created); return created;
    }
    boolean canDamage(Room room, Player attacker, Player target) {
        return room != null && attacker != target && active(attacker) == room && active(target) == room
                && !plugin.games.protectedNow(room, target.getUniqueId())
                && (room.friendlyFire || !Objects.equals(room.members.get(attacker.getUniqueId()), room.members.get(target.getUniqueId())));
    }
    private boolean eligibleTarget(Room room, Player owner, LivingEntity target) {
        return target instanceof Player player && canDamage(room, owner, player);
    }
    private boolean isFlashEffectStillActive(Player owner, Room room) { return active(owner) == room; }
    private boolean canWaveDamagePlayer(Room room, Player owner, Player target) { return canDamage(room, owner, target); }
    private boolean canFlashExplosionBreakBlocks(Player owner, Room room) { return active(owner) == room && room.build; }
    private boolean isUpgradeApplied(ItemStack item) { return item != null && item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(upgradedItemKey, PersistentDataType.BYTE); }
    private boolean isWaveHit(Player actor, Entity target) {
        return waveHit != null && waveHit.owner().equals(actor.getUniqueId()) && waveHit.target().equals(target.getUniqueId());
    }

    private void damageFromWave(LivingEntity target, double damage, Player owner) {
        Room room = active(owner); if (!eligibleTarget(room, owner, target) || damage <= 0 || !Double.isFinite(damage)) return;
        WaveHit previous = waveHit;
        waveHit = new WaveHit(owner.getUniqueId(), target.getUniqueId());
        try { target.damage(damage, owner); } finally { waveHit = previous; }
    }
    private void removeAttributeModifierByKey(ItemMeta meta, Attribute attribute, NamespacedKey key) {
        var modifiers = meta.getAttributeModifiers(attribute);
        if (modifiers != null) for (AttributeModifier modifier : new ArrayList<>(modifiers)) if (modifier.getKey().equals(key)) meta.removeAttributeModifier(attribute, modifier);
    }
    private void breakFlashBlock(Block block) { block.setType(Material.AIR, false); }
    private BukkitTask track(Player owner, BukkitTask task) { tasks.computeIfAbsent(owner.getUniqueId(), ignored -> new ArrayList<>()).add(task); return task; }
    private <T extends Entity> T track(Player owner, T entity) { entities.computeIfAbsent(owner.getUniqueId(), ignored -> new HashSet<>()).add(entity); return entity; }
    void later(Player owner, Room room, long delay, Runnable action) {
        int generation = room.generation;
        track(owner, Bukkit.getScheduler().runTaskLater(plugin, () -> { if (active(owner) == room && room.generation == generation) action.run(); }, delay));
    }
    void cleanup(Player player) { cleanup(player.getUniqueId()); }
    private void cleanup(UUID id) {
        clearArchery(id);
        Session removed = sessions.remove(id);
        if (removed != null) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                if (removed.previousShieldDelay >= 0 && player.getShieldBlockingDelay() == 5)
                    player.setShieldBlockingDelay(removed.previousShieldDelay);
                armorUpgrades.cleanup(player);
                for (Material material : removed.cooldowns) player.setCooldown(material, 0);
                if (removed.locked) player.removePotionEffect(PotionEffectType.SLOWNESS);
            }
        }
        List<BukkitTask> running = tasks.remove(id); if (running != null) running.forEach(BukkitTask::cancel);
        Set<Entity> spawned = entities.remove(id); if (spawned != null) spawned.forEach(entity -> { shots.remove(entity.getUniqueId()); if (entity.isValid()) entity.remove(); });
        blockImmune.remove(id); blockImmuneUntil.remove(id); recentAxeTarget.remove(id); recentAxeTime.remove(id); pendingShieldBreaks.remove(id);
    }
    void cleanup(Room room) {
        Set<UUID> ids = new HashSet<>(room.members.keySet()); ids.addAll(room.spectators);
        sessions.forEach((id, session) -> { if (session.room == room) ids.add(id); }); ids.forEach(this::cleanup);
    }
    void tick() {
        ticks++;
        for (UUID id : new HashSet<>(sessions.keySet())) {
            Player player = Bukkit.getPlayer(id); Session session = sessions.get(id);
            if (player == null || active(player) != session.room || session.generation != session.room.generation) { cleanup(id); continue; }
            armorUpgrades.tick(player);
            Archery ranged = archery.get(id);
            if (ranged != null && ranged.temporaryArrow && ticks % 20 == 0
                    && (!player.hasActiveItem() || player.getActiveItem().getType() != Material.BOW))
                removeVirtualArrow(player, ranged);
            if (player.getShieldBlockingDelay() != 5) {
                if (session.previousShieldDelay < 0) session.previousShieldDelay = player.getShieldBlockingDelay();
                player.setShieldBlockingDelay(5);
            }
            if (grounded(player) || player.isInWater() || player.isSwimming()) session.bounces = 0;
            if (session.lockUntil <= System.currentTimeMillis()) session.locked = false;
            if (!player.isBlocking() && blockImmuneUntil.getOrDefault(id, 0L) <= System.currentTimeMillis()) blockImmune.remove(id);
        }
        if (ticks % 20 == 0) {
            tasks.values().forEach(list -> list.removeIf(task -> task.isCancelled() || !Bukkit.getScheduler().isQueued(task.getTaskId()) && !Bukkit.getScheduler().isCurrentlyRunning(task.getTaskId())));
            entities.values().forEach(list -> list.removeIf(entity -> !entity.isValid()));
            shots.entrySet().removeIf(entry -> entry.getValue().entity == null || !entry.getValue().entity.isValid());
        }
    }
    @Override public void close() {
        closed = true; Set<UUID> ids = new HashSet<>(sessions.keySet()); ids.addAll(tasks.keySet()); ids.addAll(entities.keySet()); ids.forEach(this::cleanup); shots.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drop(PlayerDropItemEvent event) {
        Player player = event.getPlayer(); Room room = active(player); ItemStack sword = event.getItemDrop().getItemStack();
        if (room == null || !isSword(sword) || tagged(sword, "stable_sword")) return;
        session(player, room); event.getItemDrop().remove();
        player.swingMainHand();
        player.getWorld().spawnParticle(Particle.ITEM, player.getLocation().add(0, 1, 0), 24, 0.25, 0.15, 0.25, sword);
        sound(player, player.getLocation(), Sound.ITEM_TRIDENT_THROW, 0.9f, 1.2f);
        sound(player, player.getLocation(), Sound.ENTITY_BREEZE_SHOOT, 0.8f, 1.35f);
        sound(player, player.getLocation(), Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.55f, 1.7f);
        player.getWorld().spawnParticle(Particle.ENCHANT, player.getEyeLocation(), 16, 0.18, 0.12, 0.18, 0.02);
        launchSwordWave(player, room, sword.clone());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void interact(PlayerInteractEvent event) {
        Player player = event.getPlayer(); Room room = active(player);
        if (room == null || !event.getAction().isRightClick()) return;
        session(player, room);
        // A right-click-air is initially marked cancelled by Bukkit even when usable.
        // Explicit DENY (menus/protection) is respected except for our owned equipment.
        if (event.useItemInHand() == Event.Result.DENY && !isUpgradeApplied(event.getItem())) return;
        ItemStack main = player.getInventory().getItemInMainHand(), off = player.getInventory().getItemInOffHand();
        if (main.getType() == Material.SHIELD && usableWind(off)) {
            deny(event); shieldDash(player, room, main, off); return;
        }
        if (archeryInteract(event, player, room, main, off)) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (kind(main).equals("enhanced_wind")) {
            Session state = session(player, room);
            if (ticks == state.lastEnhancedTick) { deny(event); return; }
            deny(event); state.lastEnhancedTick = ticks;
            ItemStack snapshot = main.clone(); consume(player, EquipmentSlot.HAND, 1);
            player.swingMainHand(); spawnWindCharges(player, snapshot, false, 1.0f, true);
        }
    }
    private void deny(PlayerInteractEvent event) {
        event.setCancelled(true); event.setUseItemInHand(Event.Result.DENY); event.setUseInteractedBlock(Event.Result.DENY);
    }
    private boolean usableWind(ItemStack item) { return item.getType() == Material.WIND_CHARGE || isEnhancedWindCharge(item); }
    private boolean isEnhancedWindCharge(ItemStack item) { return kind(item).equals("enhanced_wind"); }
    private void consume(Player player, EquipmentSlot hand, int amount) {
        ItemStack item = player.getInventory().getItem(hand);
        if (item == null || item.getAmount() < amount) throw new IllegalStateException("物品数量不足。");
        if (item.getAmount() == amount) player.getInventory().setItem(hand, null); else { item.setAmount(item.getAmount() - amount); player.getInventory().setItem(hand, item); }
    }
    private EquipmentSlot resolveHeldEquipmentSlot(Player player, ItemStack item) {
        return player.getInventory().getItemInOffHand() == item || player.getInventory().getItemInOffHand().equals(item) ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND;
    }
    private void damageDurableItem(Player player, ItemStack item, int cost, EquipmentSlot hand) {
        if (!(item.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable damage) || damage.isUnbreakable()) return;
        int applied = 0, unbreaking = item.getEnchantmentLevel(Enchantment.UNBREAKING);
        for (int i = 0; i < cost; i++) if (ThreadLocalRandom.current().nextInt(unbreaking + 1) == 0) applied++;
        int max = item.getDataOrDefault(DataComponentTypes.MAX_DAMAGE, (int) item.getType().getMaxDurability());
        if (max <= 0) return;
        if (damage.getDamage() + applied >= max) {
            player.getInventory().setItem(hand, null); sound(player, player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.9f, 1.0f);
        } else { damage.setDamage(damage.getDamage() + applied); item.setItemMeta(damage); player.getInventory().setItem(hand, item); }
    }
    private boolean grounded(Player player) {
        if (player.isOnGround()) return true;
        BoundingBox box = player.getBoundingBox();
        BoundingBox feet = new BoundingBox(box.getMinX() + 0.045, box.getMinY() - 0.12, box.getMinZ() + 0.045,
                box.getMaxX() - 0.045, box.getMinY() + 0.025, box.getMaxZ() - 0.045);
        for (int x = (int) Math.floor(feet.getMinX()); x <= Math.floor(feet.getMaxX()); x++)
            for (int y = (int) Math.floor(feet.getMinY()); y <= Math.floor(feet.getMaxY()); y++)
                for (int z = (int) Math.floor(feet.getMinZ()); z <= Math.floor(feet.getMaxZ()); z++) {
                    if (y < player.getWorld().getMinHeight() || y >= player.getWorld().getMaxHeight()) continue;
                    Block block = player.getWorld().getBlockAt(x, y, z);
                    for (BoundingBox shape : block.getCollisionShape().getBoundingBoxes())
                        if (shape.clone().shift(x, y, z).overlaps(feet)) return true;
                }
        return false;
    }
    private void shieldDash(Player player, Room room, ItemStack shield, ItemStack wind) {
        Session state = session(player, room);
        long now = System.currentTimeMillis();
        boolean core = kind(shield).equals("core_shield"), enhanced = isEnhancedWindCharge(wind);
        if (player.getVehicle() instanceof HappyGhast ghast) {
            mountedShieldDash(player, room, state, ghast, shield, enhanced, now);
            return;
        }
        if (core && (state.coreCooldown > now || player.hasCooldown(Material.SHIELD))) {
            player.swingHand(EquipmentSlot.OFF_HAND);
            sound(player, player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.45f, 0.72f);
            return;
        }
        // Both right-click hands can arrive for one use. Charge or consume only once.
        if (now - state.lastDash < 180) return;
        state.lastDash = now;
        if (core) {
            consume(player, EquipmentSlot.OFF_HAND, 1);
            damageDurableItem(player, shield, enhanced ? 3 : 2, EquipmentSlot.HAND);
            if (state.maxCharges == 0) {
                state.maxCharges = ThreadLocalRandom.current().nextBoolean() ? 5 : 3;
                sound(player, player.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.42f, state.maxCharges == 5 ? 1.58f : 1.28f);
            }
            state.charges = Math.min(state.maxCharges, state.charges + (enhanced ? 3 : 1));
            int revision = ++state.chargeRevision;
            Location effect = player.getLocation().add(0, 0.82, 0);
            player.getWorld().spawnParticle(Particle.GUST, effect, 12 + state.charges * 5, 0.30, 0.18, 0.30, 0.035);
            player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, effect, 8 + state.charges * 4, 0.24, 0.16, 0.24, 0.04);
            sound(player, player.getLocation(), Sound.ENTITY_BREEZE_CHARGE, 0.58f, 0.88f + state.charges * 0.12f);
            if (enhanced) sound(player, player.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.45f, 1.55f);
            player.swingHand(EquipmentSlot.OFF_HAND);
            if (state.charges >= state.maxCharges) releaseCore(player, state, true);
            else later(player, room, 60, () -> {
                // A charge belongs to this round, not the selected hotbar slot.
                if (state.chargeRevision == revision && state.charges > 0) releaseCore(player, state, false);
            });
            return;
        }

        boolean ground = grounded(player);
        if (ground) state.bounces = 0;
        else if (ThreadLocalRandom.current().nextDouble() >= FlashRules.airBounceChance(state.bounces)) {
            player.getWorld().spawnParticle(Particle.SMALL_GUST, player.getLocation().add(0, 0.72, 0), 18, 0.28, 0.16, 0.28, 0.028);
            sound(player, player.getLocation(), Sound.ENTITY_BREEZE_CHARGE, 0.48f, 0.72f);
            sound(player, player.getLocation(), Sound.BLOCK_AMETHYST_CLUSTER_HIT, 0.34f, 1.82f);
            player.swingHand(EquipmentSlot.OFF_HAND);
            return;
        } else state.bounces = Math.min(12, state.bounces + 1);

        consume(player, EquipmentSlot.OFF_HAND, 1);
        damageDurableItem(player, shield, enhanced ? 3 : 2, EquipmentSlot.HAND);
        dash(player, ground, 0);
        state.safeFallUntil = now + 6500;
        Location effect = player.getLocation().add(0, 0.75, 0);
        player.getWorld().spawnParticle(Particle.GUST, effect, 28, 0.42, 0.22, 0.42, 0.08);
        player.getWorld().spawnParticle(Particle.SMALL_GUST, effect, 34, 0.38, 0.20, 0.38, 0.06);
        if (enhanced) player.getWorld().spawnParticle(Particle.GUST, effect, 16, 0.36, 0.18, 0.36, 0.06);
        sound(player, player.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.95f, 1.0f);
        sound(player, player.getLocation(), Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.95f, 1.0f);
    }

    private void releaseCore(Player player, Session state, boolean full) {
        int charges = Math.clamp(state.charges, 1, 5);
        state.charges = 0;
        state.maxCharges = 0;
        state.chargeRevision++;
        long now = System.currentTimeMillis();
        state.coreCooldown = now + 10_000;
        state.cooldowns.add(Material.SHIELD);
        player.setCooldown(Material.SHIELD, 200);
        boolean ground = grounded(player);
        if (ground) state.bounces = 0;
        dash(player, ground, charges);
        state.safeFallUntil = now + 6500 + charges * 850L;
        Location effect = player.getLocation().add(0, 0.86, 0);
        player.getWorld().spawnParticle(Particle.GUST, effect, 30 + charges * 18, 0.46, 0.26, 0.46, 0.09);
        player.getWorld().spawnParticle(Particle.SMALL_GUST, effect, 36 + charges * 16, 0.42, 0.24, 0.42, 0.07);
        player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, effect, 18 + charges * 8, 0.34, 0.20, 0.34, 0.06);
        sound(player, player.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.82f, 0.74f);
        sound(player, player.getLocation(), Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.96f, full ? 0.88f : 1.08f);
        sound(player, player.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.34f, 1.52f);
    }

    private void dash(Player player, boolean ground, int coreCharges) {
        Vector direction = player.getEyeLocation().getDirection();
        if (direction.lengthSquared() < 0.0001) direction = player.getLocation().getDirection();
        if (direction.lengthSquared() < 0.0001) direction = new Vector(0, 0.25, 1);
        Vector velocity = direction.normalize().multiply(FlashRules.shieldDashStrength(ground, coreCharges));
        if (ground) velocity.setY(Math.max(velocity.getY(), 0.16 + coreCharges * 0.035));
        double cap = 1.14 * 1.65 * (coreCharges == 0 ? 1.0 : 0.65 * coreCharges);
        if (velocity.length() > cap) velocity.normalize().multiply(cap);
        player.clearActiveItem();
        player.setVelocity(player.isGliding() ? player.getVelocity().add(velocity) : velocity);
        player.setFallDistance(0);
    }

    private void mountedShieldDash(Player player, Room room, Session state, HappyGhast ghast, ItemStack shield, boolean enhanced, long now) {
        if (ghast.getPassengers().stream().filter(Player.class::isInstance).findFirst().orElse(null) != player) {
            player.swingHand(EquipmentSlot.OFF_HAND);
            sound(player, player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.42f, 0.76f);
            return;
        }
        if (now - state.lastDash < 420) return;
        state.lastDash = now;
        Vector direction = player.getEyeLocation().getDirection();
        if (direction.lengthSquared() < 0.0001) direction = ghast.getLocation().getDirection();
        if (direction.lengthSquared() < 0.0001) direction = new Vector(0, 0.15, 1);
        double cap = enhanced ? 2.35 : 1.92;
        Vector desired = ghast.getVelocity().multiply(0.58).add(direction.normalize().multiply(enhanced ? 1.72 : 1.34));
        if (desired.length() > cap) desired.normalize().multiply(cap);
        desired.setY(Math.clamp(desired.getY(), -0.92, 1.18));
        consume(player, EquipmentSlot.OFF_HAND, 1);
        damageDurableItem(player, shield, enhanced ? 4 : 3, EquipmentSlot.HAND);
        double maxDelta = enhanced ? 0.42 : 0.34;
        track(player, new BukkitRunnable() {
            int remaining = enhanced ? 7 : 6;
            @Override public void run() {
                if (active(player) != room || room.generation != state.generation || !ghast.isValid()
                        || player.getVehicle() != ghast || state.lastDash != now) {
                    cancel();
                    return;
                }
                Vector current = ghast.getVelocity();
                Vector delta = desired.clone().subtract(current);
                if (delta.length() > maxDelta) delta.normalize().multiply(maxDelta);
                ghast.setVelocity(current.add(delta));
                if (--remaining <= 0) cancel();
            }
        }.runTaskTimer(plugin, 0, 1));
        player.clearActiveItem();
        player.swingHand(EquipmentSlot.OFF_HAND);
        Location effect = ghast.getLocation().add(0, Math.min(1.4, ghast.getHeight() * 0.42), 0);
        World world = ghast.getWorld();
        world.spawnParticle(Particle.GUST, effect, enhanced ? 48 : 34, 0.82, 0.38, 0.82, enhanced ? 0.11 : 0.08);
        world.spawnParticle(Particle.SMALL_GUST, effect, enhanced ? 62 : 46, 0.92, 0.42, 0.92, enhanced ? 0.09 : 0.06);
        if (enhanced) world.spawnParticle(Particle.ELECTRIC_SPARK, effect, 22, 0.62, 0.26, 0.62, 0.05);
        sound(world, effect, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1.18f, enhanced ? 1.28f : 1.06f);
        sound(world, effect, Sound.ENTITY_BREEZE_JUMP, 0.62f, enhanced ? 1.42f : 1.18f);
        sound(world, effect, Sound.ITEM_SHIELD_BLOCK, 0.62f, 1.58f);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void fall(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || active(player) == null || event.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        Session state = sessions.get(player.getUniqueId());
        if (state != null && state.safeFallUntil >= System.currentTimeMillis()) {
            event.setCancelled(true);
            state.safeFallUntil = 0;
            player.setFallDistance(0);
            player.getWorld().spawnParticle(Particle.SMALL_GUST, player.getLocation().add(0, 0.18, 0), 22, 0.36, 0.05, 0.36, 0.02);
            sound(player, player.getLocation(), Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.38f, 1.0f);
        } else if (tagged(player.getInventory().getBoots(), "silent")) {
            event.setDamage(event.getDamage() * 0.60);
            player.getWorld().spawnParticle(Particle.WHITE_ASH, player.getLocation().add(0, 0.15, 0), 18, 0.34, 0.05, 0.34, 0.01);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void silentStep(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!event.hasChangedBlock() || event.getFrom().getWorld() != event.getTo().getWorld() || !player.isOnGround() || active(player) == null || !tagged(player.getInventory().getBoots(), "silent")) return;
        Location feet = event.getTo();
        Sound step = feet.clone().subtract(0, 0.12, 0).getBlock().getBlockSoundGroup().getStepSound();
        for (Player viewer : player.getWorld().getPlayers()) {
            if (viewer.getLocation().distanceSquared(feet) <= 576) {
                viewer.stopSound(step, SoundCategory.BLOCKS);
                viewer.stopSound(step, SoundCategory.PLAYERS);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void silentSculk(org.bukkit.event.block.BlockReceiveGameEvent event) {
        if (event.getEvent() == GameEvent.STEP && event.getEntity() instanceof Player player
                && (event.getBlock().getType().name().startsWith("SCULK_") || event.getBlock().getType() == Material.CALIBRATED_SCULK_SENSOR)
                && active(player) != null
                && tagged(player.getInventory().getBoots(), "silent")) event.setCancelled(true);
    }
    // The damage threshold is changed once. The stock contact, knockback and
    // dismount profiles must survive a Studio edit and repeated round starts.
    private void prepareSpear(ItemStack item) {
        if (item == null || !item.getType().name().endsWith("_SPEAR") || tagged(item, "spear_kinetic_boosted")) return;
        KineticWeapon kinetic = item.getData(DataComponentTypes.KINETIC_WEAPON);
        if (kinetic == null) return;
        KineticWeapon.Condition dmg = kinetic.damageConditions();
        item.setData(DataComponentTypes.KINETIC_WEAPON, KineticWeapon.kineticWeapon()
                .contactCooldownTicks(kinetic.contactCooldownTicks()).delayTicks(kinetic.delayTicks())
                .dismountConditions(kinetic.dismountConditions()).knockbackConditions(kinetic.knockbackConditions())
                .damageConditions(KineticWeapon.condition(dmg.maxDurationTicks(), dmg.minSpeed() * 1.30f, dmg.minRelativeSpeed() * 1.30f))
                .forwardMovement(kinetic.forwardMovement()).damageMultiplier(kinetic.damageMultiplier())
                .sound(kinetic.sound()).hitSound(kinetic.hitSound()));
        mark(item, "spear_kinetic_boosted", (byte) 1);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void attackWeapon(PrePlayerAttackEntityEvent event) {
        Player player = event.getPlayer();
        Room room = active(player);
        if (room == null || !event.willAttack() || !(event.getAttacked() instanceof Player)) return;
        Session state = session(player, room);
        ItemStack weapon = player.getInventory().getItemInMainHand();
        prepareSpear(weapon);
        prepareSpear(player.getInventory().getItemInOffHand());
        state.attackWeapon = weapon.clone();
        state.attackTime = System.currentTimeMillis();
    }
    private boolean correctedSwap(Session state, Player attacker, ItemStack weapon, EntityDamageByEntityEvent event) {
        if (state.attackWeapon == null || System.currentTimeMillis() - state.attackTime > 900
                || weapon.isSimilar(state.attackWeapon)) return false;
        ItemStack initial = state.attackWeapon;
        PotionEffect strength = attacker.getPotionEffect(PotionEffectType.STRENGTH);
        PotionEffect weakness = attacker.getPotionEffect(PotionEffectType.WEAKNESS);
        boolean critical = attacker.getFallDistance() > 0 && !attacker.isOnGround() && !attacker.isInsideVehicle()
                && !attacker.isSprinting() && !attacker.isSwimming() && !attacker.isClimbing();
        double limit = FlashRules.quickSwapLimit(estimateMainHandAttackDamage(initial),
                initial.getEnchantmentLevel(Enchantment.SHARPNESS),
                strength == null ? 0 : 1 + strength.getAmplifier(), weakness == null ? 0 : 1 + weakness.getAmplifier(), critical);
        if (event.getDamage() > limit) {
            event.setDamage(limit);
            attacker.getWorld().spawnParticle(Particle.SMOKE, attacker.getLocation().add(0, 0.9, 0), 6, 0.18, 0.16, 0.18, 0.012);
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void melee(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker) || !(event.getEntity() instanceof Player target)) return;
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && event.getCause() != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return;
        Room room = active(attacker);
        if (!canDamage(room, attacker, target) || isWaveHit(attacker, target)) return;
        Session state = session(attacker, room);
        session(target, room);
        ItemStack weapon = attacker.getInventory().getItemInMainHand();
        if (correctedSwap(state, attacker, weapon, event)) return;
        if (weapon.getType() == Material.MACE && attacker.getFallDistance() >= 1.5f) mace(event, attacker, target, room, weapon);
        long now = System.currentTimeMillis();
        boolean recorded = state.attackWeapon != null && now - state.attackTime <= 900;
        if (recorded) infusions.applySwordPotionHit(event, attacker, target, weapon);
        if (recorded && kind(weapon).equals("material_axe") && attacker.getCooledAttackStrength(0f) >= 0.99f && now >= state.axeReady) {
            int pieces = armorPieces(target, "armor");
            event.setDamage(event.getDamage() * infusions.axeMultiplier(weapon, pieces));
            state.axeReady = now + infusions.axeCooldown(weapon, attacker.getCooldownPeriod());
            if (pieces > 0) {
                target.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, target.getLocation().add(0, 1, 0), 10, 0.22, 0.2, 0.22, 0.03);
                sound(target, target.getLocation(), Sound.ITEM_ARMOR_EQUIP_DIAMOND, 0.55f, 1.45f);
            } else {
                attacker.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 18, 0.18, 0.18, 0.18, 0.05);
                sound(attacker, attacker.getLocation(), Sound.ITEM_AXE_SCRAPE, 0.75f, 1.35f);
            }
        }
        if ((kind(weapon).equals("storm_sword") || tagged(weapon, "storm_sword_kinetic")) && attacker.getFireTicks() <= 0) {
            StormSpearDamageProfile profile = getStormSpearDamageProfile(weapon);
            double speed = calculateStormSwordSpearRelativeSpeed(attacker, target);
            int pieces = armorPieces(target, "storm_armor");
            double bonus = FlashRules.kineticBonus(profile.baseDamage(), profile.damageMultiplier(), profile.minRelativeSpeed(), speed, pieces);
            if (bonus > 0.05) {
                event.setDamage(event.getDamage() + bonus);
                Location hit = target.getLocation().add(0, 1, 0);
                if (pieces > 0) target.getWorld().spawnParticle(Particle.GUST, hit, 6 + pieces * 3, 0.25, 0.16, 0.25, 0.035);
                target.getWorld().spawnParticle(Particle.SWEEP_ATTACK, hit, 1);
                target.getWorld().spawnParticle(Particle.GUST, hit, 14, 0.22, 0.16, 0.22, 0.04);
                sound(attacker, attacker.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.38f, 1.42f);
            }
        }
        if (recorded && weapon.getType().name().endsWith("_AXE") && facingShield(target, attacker)) shieldBreak(event, attacker, target, room);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void armor(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player target) || active(target) == null) return;
        Player owner = event.getDamager() instanceof Player p ? p : event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player p ? p : null;
        if (owner == null || !canDamage(active(target), owner, target)) return;
        armorUpgrades.outgoing(event, owner, target);
        int pieces = armorPieces(target, "armor");
        if (pieces > 0) event.setDamage(event.getDamage() * (1 - FlashRules.armorReduction(pieces)));
    }
    private boolean facingShield(Player target, Player attacker) {
        if (!target.isBlocking() || target.getWorld() != attacker.getWorld()) return false;
        ItemStack shield = heldShield(target);
        if (shield == null || (target.hasCooldown(Material.SHIELD) && !kind(shield).equals("core_shield"))) return false;
        Location origin = target.getLocation();
        double yaw = Math.toRadians(origin.getYaw());
        Vector facing = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        Vector toward = attacker.getLocation().toVector().subtract(origin.toVector()).setY(0);
        return toward.lengthSquared() < 0.0001 || facing.dot(toward.normalize()) > 0.35;
    }

    private ItemStack heldShield(Player player) {
        if (player.hasActiveItem() && player.getActiveItem().getType() == Material.SHIELD) return player.getActiveItem();
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand.getType() == Material.SHIELD) return offhand;
        ItemStack main = player.getInventory().getItemInMainHand();
        return main.getType() == Material.SHIELD ? main : null;
    }

    private void shieldBreak(EntityDamageByEntityEvent event, Player attacker, Player target, Room room) {
        ItemStack shield = heldShield(target);
        if (shield == null) return;
        if (kind(shield).equals("core_shield")) {
            coreShieldBreak(event, attacker, target, room, shield);
            return;
        }
        stopBlocking(target);
        target.setCooldown(Material.SHIELD, 100);
        session(target, room).cooldowns.add(Material.SHIELD);
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 80, 1));
        later(target, room, 1, () -> {
            stopBlocking(target);
            target.updateInventory();
        });
        World world = target.getWorld();
        Location effect = target.getLocation().add(0, 1, 0);
        world.spawnParticle(Particle.ITEM, effect, 18, 0.25, 0.25, 0.25, 0.08, new ItemStack(Material.SHIELD));
        world.spawnParticle(Particle.CRIT, effect, 12, 0.22, 0.20, 0.22, 0.05);
        sound(world, target.getLocation(), Sound.ITEM_SHIELD_BREAK, 0.95f, 0.82f);
        recentAxeTarget.put(attacker.getUniqueId(), target.getUniqueId());
        recentAxeTime.put(attacker.getUniqueId(), System.currentTimeMillis());

        // On the ground the attacker recoils, not the defending player.
        boolean falling = attacker.getFallDistance() > 0.2f || !attacker.isOnGround();
        if (!falling) {
            Vector recoil = shieldRecoil(attacker, target, 0.64);
            float yaw = target.getYaw();
            later(attacker, room, 1, () -> {
                attacker.setVelocity(recoil.setY(Math.max(attacker.getVelocity().getY(), 0.22)));
                attacker.playHurtAnimation(yaw);
            });
        }
        double self = Math.min(attacker.getHealth() - 1, attacker.getHealth() * (falling ? 0.08 : 0.40));
        if (self > 0) {
            attacker.setNoDamageTicks(0);
            attacker.setHealth(Math.max(1.0, attacker.getHealth() - self));
            attacker.playHurtAnimation(target.getYaw());
            world.spawnParticle(Particle.DAMAGE_INDICATOR, attacker.getLocation().add(0, 1, 0), falling ? 7 : 18, 0.22, 0.22, 0.22, 0.04);
            sound(attacker, attacker.getLocation(), Sound.ENTITY_PLAYER_HURT, falling ? 0.38f : 0.62f, falling ? 1.18f : 0.92f);
        }
        int thorns = isUpgradeApplied(shield) ? shield.getEnchantmentLevel(Enchantment.THORNS) : 0;
        if (thorns > 0) {
            double damage = Math.min(attacker.getHealth() - 1, Math.max(0.5, event.getDamage() * (0.10 + thorns * 0.05)));
            if (damage > 0) {
                damageFromWave(attacker, damage, target);
                world.spawnParticle(Particle.ENCHANTED_HIT, attacker.getLocation().add(0, 1, 0), 12, 0.18, 0.18, 0.18, 0.02);
                sound(attacker, attacker.getLocation(), Sound.ENCHANT_THORNS_HIT, 0.85f, 1.2f);
            }
        }
    }

    private Vector shieldRecoil(Player player, Player opponent, double strength) {
        Vector away = player.getLocation().toVector().subtract(opponent.getLocation().toVector()).setY(0);
        if (away.lengthSquared() < 0.0001) away = player.getLocation().getDirection().multiply(-1).setY(0);
        if (away.lengthSquared() < 0.0001) away = new Vector(0, 0, 1);
        return away.normalize().multiply(strength);
    }

    private void stopBlocking(Player target) {
        if (target.hasActiveItem() && target.getActiveItem().getType() == Material.SHIELD) target.clearActiveItem();
    }

    private void coreShieldBreak(EntityDamageByEntityEvent event, Player attacker, Player target, Room room, ItemStack shield) {
        UUID id = target.getUniqueId();
        long now = System.currentTimeMillis();
        World world = target.getWorld();
        Location effect = target.getLocation().add(0, 1, 0);
        boolean first = blockImmune.add(id);
        if (first || blockImmuneUntil.getOrDefault(id, 0L) > now) {
            blockImmuneUntil.put(id, now + 350);
            event.setDamage(0);
            event.setCancelled(true);
            target.setCooldown(Material.SHIELD, 0);
            if (first) {
                world.spawnParticle(Particle.ELECTRIC_SPARK, effect, 24, 0.30, 0.24, 0.30, 0.07);
                world.spawnParticle(Particle.GUST, effect, 16, 0.26, 0.18, 0.26, 0.04);
                sound(world, target.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.92f, 0.62f);
                sound(world, target.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.44f, 1.34f);
                sound(attacker, attacker.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.34f, 1.78f);
            }
            keepCoreShieldRaised(target, room, shield);
            return;
        }

        // Keep the first-break marker until Paper completes the corresponding disable event.
        blockImmuneUntil.remove(id);
        stopBlocking(target);
        target.setCooldown(Material.SHIELD, 400);
        session(target, room).cooldowns.add(Material.SHIELD);
        attacker.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 2));
        target.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 100, 0));
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 0));
        Vector away = shieldRecoil(target, attacker, 0.58);
        later(target, room, 1, () -> {
            blockImmune.remove(id);
            blockImmuneUntil.remove(id);
            stopBlocking(target);
            target.setCooldown(Material.SHIELD, 400);
            target.setVelocity(away.setY(Math.min(target.getVelocity().getY(), -0.18)));
            target.updateInventory();
        });
        world.spawnParticle(Particle.ELECTRIC_SPARK, effect, 42, 0.34, 0.30, 0.34, 0.11);
        world.spawnParticle(Particle.GUST, effect, 28, 0.38, 0.24, 0.38, 0.07);
        world.spawnParticle(Particle.CRIT, effect, 10, 0.18, 0.16, 0.18, 0.035);
        sound(world, target.getLocation(), Sound.ITEM_SHIELD_BREAK, 0.82f, 0.58f);
        sound(world, target.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.52f, 0.66f);
        sound(world, target.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.38f, 1.18f);
    }

    private void keepCoreShieldRaised(Player target, Room room, ItemStack shield) {
        EquipmentSlot hand = resolveHeldEquipmentSlot(target, shield);
        later(target, room, 1, () -> {
            if (!blockImmuneUntil.containsKey(target.getUniqueId()) || !kind(target.getInventory().getItem(hand)).equals("core_shield")) return;
            target.setCooldown(Material.SHIELD, 0);
            if (!target.hasActiveItem() || target.getActiveItem().getType() != Material.SHIELD) target.startUsingItem(hand);
            target.updateInventory();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void disableShield(PlayerShieldDisableEvent event) {
        Player target = event.getPlayer();
        Room room = active(target);
        if (room == null) return;
        ItemStack shield = heldShield(target);
        if (!kind(shield).equals("core_shield")) return;
        session(target, room);
        UUID id = target.getUniqueId();
        long now = System.currentTimeMillis();
        // Paper may deliver vanilla disable before or after the matching damage callback.
        if (blockImmune.contains(id) && blockImmuneUntil.getOrDefault(id, 0L) <= now) return;
        event.setCooldown(0);
        event.setCancelled(true);
        blockImmuneUntil.put(id, now + 350);
        keepCoreShieldRaised(target, room, shield);
    }
    private Vector horizontalAway(LivingEntity target, LivingEntity origin) {
        Vector vector = target.getLocation().toVector().subtract(origin.getLocation().toVector()).setY(0);
        if (vector.lengthSquared() < 0.001) vector = new Vector(0, 0, 1); return vector.normalize();
    }

    private void mace(EntityDamageByEntityEvent event, Player attacker, Player target, Room room, ItemStack weapon) {
        Session state = session(attacker, room); float fall = attacker.getFallDistance();
        int level = weapon.getItemMeta().getPersistentDataContainer().getOrDefault(key("flash_mace_level"), PersistentDataType.INTEGER, 0);
        if (facingShield(target, attacker)) {
            PendingShieldBreak pending = new PendingShieldBreak(attacker, room, room.generation,
                    event.getDamage() * 1.25 * 1.25, System.currentTimeMillis() + 300);
            pendingShieldBreaks.put(target.getUniqueId(), pending);
            later(target, room, 3, () -> pendingShieldBreaks.remove(target.getUniqueId(), pending));
            return;
        }
        double original = event.getDamage(); event.setDamage(original * 1.25);
        if (state.attackWeapon != null && System.currentTimeMillis() - state.attackTime <= 900
                && Objects.equals(recentAxeTarget.get(attacker.getUniqueId()), target.getUniqueId()) && System.currentTimeMillis() - recentAxeTime.getOrDefault(attacker.getUniqueId(), 0L) <= 3200) {
            recentAxeTarget.remove(attacker.getUniqueId()); recentAxeTime.remove(attacker.getUniqueId());
            event.setDamage(FlashRules.cappedComboDamage(event.getDamage(), target.getHealth()));
            target.getWorld().strikeLightningEffect(target.getLocation());
            target.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, target.getLocation().add(0, 1, 0), 28, 0.35, 0.45, 0.35, 0.08);
            sound(target.getWorld(), target.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 1f, 1f);
            sound(target.getWorld(), target.getLocation(), Sound.ITEM_SHIELD_BREAK, 0.9f, 0.82f);
        }
        Location hit = target.getLocation().add(0, Math.min(1.15, target.getHeight() * 0.55), 0);
        World world = target.getWorld();
        world.spawnParticle(Particle.END_ROD, hit, 34, 0.32, 0.28, 0.32, 0.85);
        world.spawnParticle(Particle.GUST, hit, 6, 0.22, 0.18, 0.22, 0.04);
        sound(world, hit, Sound.ITEM_MACE_SMASH_GROUND, 0.95f, 1f);
        sound(world, hit, Sound.ENTITY_BREEZE_WIND_BURST, 0.55f, 1f);
        if (level <= 0) return;
        boolean ambush = state.ambush != null && state.ambush.target.equals(target.getUniqueId()) && state.ambush.expires >= System.currentTimeMillis();
        if (ambush) {
            int trigger = state.ambush.level;
            state.ambush = null;
            world.spawnParticle(Particle.REVERSE_PORTAL, hit, 62, 0.38, 0.38, 0.38, 0.18);
            world.spawnParticle(Particle.SONIC_BOOM, hit, 1, 0, 0, 0, 0);
            sound(world, hit, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.82f, 1.46f);
            sound(world, hit, Sound.ITEM_MACE_SMASH_AIR, 0.9f, 0.78f);
            if (trigger >= 8) {
                world.spawnParticle(Particle.REVERSE_PORTAL, hit, 72, 0.75, 0.45, 0.75, 0.22);
                sound(world, hit, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.72f, 0.58f);
                radialMotion(attacker, room, target, hit, 4, 2.1, true, 0.36, 0.10);
            }
            if (trigger >= 10) {
                Location center = target.getLocation().add(0, 0.75, 0);
                world.spawnParticle(Particle.DRAGON_BREATH, center, 86, 0.85, 0.46, 0.85, 0.08, 1f);
                world.spawnParticle(Particle.ELECTRIC_SPARK, center, 48, 0.68, 0.36, 0.68, 0.12);
                sound(world, center, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.62f, 1.78f);
                sound(world, center, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 0.92f, 0.82f);
                radialMotion(attacker, room, target, center, 4.8, 2.3, false, 0.30, 0.16);
                state.smashes = 0;
            }
        }
        if (level >= 3 && target.isBlocking()) {
            stopBlocking(target);
            target.setCooldown(Material.SHIELD, ambush ? 105 : 55 + Math.min(60, level * 6));
            session(target, room).cooldowns.add(Material.SHIELD);
            sound(target, target.getLocation(), Sound.ITEM_SHIELD_BREAK, 0.95f, ambush ? 0.72f : 0.92f);
            sound(attacker, attacker.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_BREAK, 0.42f, 1.34f);
            world.spawnParticle(Particle.ELECTRIC_SPARK, hit, 24, 0.34, 0.36, 0.34, 0.12);
        }
        if (level >= 6) {
            Session victim = session(target, room); victim.locked = true; victim.lockUntil = Math.max(victim.lockUntil, System.currentTimeMillis() + 560 + Math.min(240, Math.max(0, level - 6) * 45L));
            world.spawnParticle(Particle.SCULK_SOUL, hit, 14, 0.24, 0.28, 0.24, 0.03);
            world.spawnParticle(Particle.ELECTRIC_SPARK, hit, 12, 0.22, 0.24, 0.22, 0.06);
            sound(target, target.getLocation(), Sound.BLOCK_SCULK_SENSOR_CLICKING, 0.48f, 1.35f);
            sound(attacker, attacker.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.38f, 1.82f);
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 16, 1, false, true, true));
        }
        if (level >= 9 && ThreadLocalRandom.current().nextDouble() < 0.08 + Math.min(0.06, (level - 9) * 0.04)) {
            attacker.damage(Math.min(4.0, 1.3 + level * 0.18)); attacker.setNoDamageTicks(Math.min(attacker.getNoDamageTicks(), 2));
            target.getWorld().spawnParticle(Particle.SONIC_BOOM, target.getLocation().add(0, 1, 0), 1, 0, 0, 0, 0);
        }
        Location origin = target.getLocation();
        if (level >= 2) later(attacker, room, 7, () -> {
            if (!canDamage(room, attacker, target)) return;
            if (target.getLocation().distanceSquared(origin) > 9.0) {
                world.spawnParticle(Particle.SMOKE, origin.add(0, 0.85, 0), 12, 0.20, 0.16, 0.20, 0.02);
                sound(attacker, attacker.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.28f, 0.72f);
                return;
            }
            world.spawnParticle(Particle.ELECTRIC_SPARK, target.getLocation().add(0, 1, 0), 14, 0.18, 0.18, 0.18, 0.04);
            target.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 22, 0.24, 0.22, 0.24, 0.06);
            sound(target.getWorld(), target.getLocation(), Sound.ITEM_MACE_SMASH_AIR, 0.58f, 1.62f);
        });
        if (level >= 4) later(attacker, room, 5, () -> {
            if (!canDamage(room, attacker, target)) return;
            for (int i = 0; i < 3; ++i) {
                double angle = Math.toRadians(target.getTicksLived() * 18.0 + i * 120.0);
                Location shadow = target.getLocation().add(Math.cos(angle) * 0.72, 1, Math.sin(angle) * 0.72);
                world.spawnParticle(Particle.REVERSE_PORTAL, shadow, 18, 0.10, 0.18, 0.10, 0.04);
                world.spawnParticle(Particle.ELECTRIC_SPARK, shadow, 8, 0.08, 0.12, 0.08, 0.03);
            }
            sound(world, target.getLocation(), Sound.ITEM_MACE_SMASH_AIR, 0.48f, 1.48f);
            sound(target.getWorld(), target.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.42f, 1.82f);
        });
        if (level >= 5) {
            int layers = Math.clamp((int) Math.floor((fall - 1.5) / 2), 0, 3);
            if (layers > 0) {
                Location center = target.getLocation().add(0, 0.35, 0);
                double radius = 2.2 + layers * 0.45;
                world.spawnParticle(Particle.EXPLOSION, center, layers, radius * 0.16, 0.10, radius * 0.16, 0.01);
                world.spawnParticle(Particle.END_ROD, center, 16 + layers * 8, radius * 0.20, 0.18, radius * 0.20, 0.08);
                sound(world, center, Sound.BLOCK_TRIAL_SPAWNER_SPAWN_MOB, 0.46f, 0.82f + layers * 0.1f);
                radialMotion(attacker, room, target, center, radius, 1.65, false, 0.24 + layers * 0.06, 0.18 + layers * 0.035);
            }
        }
        world.spawnParticle(Particle.ELECTRIC_SPARK, hit, 12 + level * 3, 0.32, 0.32, 0.32, 0.08);
        if (++state.smashes % 3 != 0) return;
        double chance = level < 7 ? 0.25 : state.reboundChance;
        if (ThreadLocalRandom.current().nextDouble() >= chance) { if (level >= 7) state.reboundChance = 0.35; return; }
        if (level >= 7) state.reboundChance = 0.125;
        long now = System.currentTimeMillis(); state.window = new PearlWindow(target.getUniqueId(), now + 100, now + 550, level);
        Vector rebound = horizontalAway(attacker, target).multiply(1.18 + Math.min(0.32, level * 0.035)).setY(0.82 + Math.min(0.22, level * 0.018));
        later(attacker, room, 1, () -> {
            attacker.setVelocity(rebound);
            attacker.setFallDistance(0);
            world.spawnParticle(Particle.GUST, attacker.getLocation().add(0, 0.75, 0), 28, 0.34, 0.22, 0.34, 0.05);
            sound(attacker, attacker.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.82f, 0.88f);
            sound(attacker, attacker.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, 0.38f, 1.72f);
        });
        later(attacker, room, 2, () -> {
            if (state.window != null && state.window.target.equals(target.getUniqueId()))
                sound(attacker, attacker.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.62f, 1.88f);
        });
    }
    private void radialMotion(Player attacker, Room room, Player target, Location center, double radius,
                              double height, boolean pull, double strength, double upward) {
        for (Player other : target.getWorld().getNearbyPlayers(center, radius, height, radius)) {
            if (other == target || !canDamage(room, attacker, other)) continue;
            Vector motion = other.getLocation().toVector().subtract(center.toVector());
            if (pull) motion.multiply(-1);
            if (motion.lengthSquared() < 0.001) continue;
            motion.normalize().multiply(strength);
            motion.setY(pull ? Math.max(0.08, motion.getY() + upward) : upward);
            other.setVelocity(other.getVelocity().add(motion));
        }
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        Session state = sessions.get(event.getPlayer().getUniqueId());
        if (state == null || active(event.getPlayer()) != state.room || !state.locked || state.lockUntil < System.currentTimeMillis()) return;
        if (event.getTo().getWorld() != event.getFrom().getWorld()) return;
        Vector velocity = event.getPlayer().getVelocity();
        if (Math.abs(velocity.getX()) > 0.01 || Math.abs(velocity.getZ()) > 0.01)
            event.getPlayer().setVelocity(velocity.setX(velocity.getX() * 0.2).setZ(velocity.getZ() * 0.2));
        if (event.hasChangedPosition()) { Location to = event.getTo().clone(); to.setX(event.getFrom().getX()); to.setZ(event.getFrom().getZ()); event.setTo(to); }
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void shieldBroken(PlayerItemBreakEvent event) {
        if (event.getBrokenItem().getType() != Material.SHIELD) return;
        PendingShieldBreak pending = pendingShieldBreaks.remove(event.getPlayer().getUniqueId());
        if (pending == null || pending.expires < System.currentTimeMillis()) return;
        Player target = event.getPlayer();
        later(pending.owner, pending.room, 1, () -> {
            if (pending.room.generation != pending.generation || !canDamage(pending.room, pending.owner, target)) return;
            stopBlocking(target);
            target.setNoDamageTicks(0);
            damageFromWave(target, pending.damage, pending.owner);
            Location hit = target.getLocation().add(0, 1, 0);
            target.getWorld().spawnParticle(Particle.ITEM, hit, 24, 0.32, 0.3, 0.32, 0.1, new ItemStack(Material.SHIELD));
            target.getWorld().spawnParticle(Particle.FLAME, hit, 30, 0.42, 0.34, 0.42, 0.08);
            target.getWorld().spawnParticle(Particle.GUST, hit, 7, 0.24, 0.20, 0.24, 0.04);
            sound(target.getWorld(), hit, Sound.ITEM_SHIELD_BREAK, 1f, 1f);
            sound(target.getWorld(), hit, Sound.ITEM_FIRECHARGE_USE, 0.82f, 1f);
            sound(target.getWorld(), target.getLocation(), Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.0f, 1.0f);
        });
    }

    private enum Payload {
        WIND_CHARGE(Sound.ENTITY_BREEZE_CHARGE, 1.35f),
        ENHANCED_WIND_CHARGE(Sound.ENTITY_BREEZE_CHARGE, 1.72f),
        TNT(Sound.ENTITY_TNT_PRIMED, 1.32f),
        FOOD(Sound.ENTITY_GENERIC_EAT, 1.18f),
        SWORD(Sound.ITEM_TRIDENT_THROW, 1.25f),
        ENDER_PEARL(Sound.ENTITY_ENDER_PEARL_THROW, 1.12f),
        TRIDENT(Sound.ITEM_TRIDENT_THROW, 1.2f);

        final Sound loadSound;
        final float loadPitch;
        Payload(Sound loadSound, float loadPitch) { this.loadSound = loadSound; this.loadPitch = loadPitch; }
    }

    private static final class Archery {
        long offhandUntil, shotUntil, readyTick;
        int arrowRevision, loadRevision;
        boolean temporaryArrow, launchingTrident;
        ItemStack readyArrow, reservedWind;
        int readyCount, reservedSlot = -1;
    }
    private final Map<UUID, Archery> archery = new HashMap<>();
    private Archery archery(Player player, Room room) {
        session(player, room);
        return archery.computeIfAbsent(player.getUniqueId(), ignored -> new Archery());
    }
    private void clearArchery(UUID id) {
        Archery state = archery.remove(id);
        if (state != null && state.temporaryArrow) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) removeVirtualArrow(player, state);
        }
    }
    private boolean virtualArrow(ItemStack item) {
        return item != null && item.getType() == Material.ARROW && tagged(item, "virtual_bow_arrow");
    }
    private void removeVirtualArrow(Player player, Archery state) {
        if (!state.temporaryArrow) return;
        state.temporaryArrow = false;
        state.arrowRevision++;
        PlayerInventory inventory = player.getInventory();
        ItemStack wind = state.reservedWind;
        int slot = state.reservedSlot;
        state.reservedWind = null;
        state.reservedSlot = -1;
        for (int i = 0; i < inventory.getSize(); ++i) {
            if (!virtualArrow(inventory.getItem(i))) continue;
            inventory.setItem(i, i == slot ? wind : null);
            if (i == slot) wind = null;
        }
        if (virtualArrow(player.getItemOnCursor())) player.setItemOnCursor(null);
        // A single arrow can already have been split by the server before shoot().
        // Never add round items to a restored lobby inventory during cleanup.
        if (wind != null && active(player) != null) {
            ItemStack current = inventory.getItem(slot);
            if (current == null || current.isEmpty()) inventory.setItem(slot, wind);
            else if (!wind.equals(current)) give(player, wind);
        }
        player.updateInventory();
    }
    // Vanilla checks for ammunition before it even starts drawing the bow.
    // Only issue this tagged arrow when the player owns no usable ammunition.
    private void ensureVirtualArrow(Player player, Room room, Archery state) {
        PlayerInventory inventory = player.getInventory();
        for (ItemStack item : inventory.getStorageContents()) {
            if (item == null || virtualArrow(item)) continue;
            Material type = item.getType();
            if (type == Material.ARROW || type == Material.SPECTRAL_ARROW || type == Material.TIPPED_ARROW) {
                removeVirtualArrow(player, state);
                return;
            }
        }
        removeVirtualArrow(player, state);
        int slot = FlashRules.virtualBowSlot(inventory.firstEmpty(), i -> {
            ItemStack spare = inventory.getItem(i);
            return spare != null && spare.getType() == Material.WIND_CHARGE;
        });
        if (slot < 0) return;
        ItemStack temporary = new ItemStack(Material.ARROW);
        ItemStack spare = inventory.getItem(slot);
        // Studio's standard layout fills all 41 slots. Borrow only a reserve wind
        // stack in the backpack, preserving the original stack and its components.
        if (spare != null && !spare.isEmpty()) {
            state.reservedSlot = slot;
            state.reservedWind = spare.clone();
            temporary.setAmount(spare.getAmount());
            temporary.setData(DataComponentTypes.ITEM_MODEL, NamespacedKey.minecraft("wind_charge"));
        }
        mark(temporary, "virtual_bow_arrow", (byte) 1);
        inventory.setItem(slot, temporary);
        state.temporaryArrow = true;
        int revision = ++state.arrowRevision;
        // A container may have handled the right click without starting a draw.
        later(player, room, 1, () -> {
            if (revision == state.arrowRevision && (!player.hasActiveItem()
                    || player.getActiveItem().getType() != Material.BOW)) removeVirtualArrow(player, state);
        });
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void rememberAmmo(com.destroystokyo.paper.event.player.PlayerReadyArrowEvent event) {
        Player player = event.getPlayer();
        Archery state = archery.get(player.getUniqueId());
        if (state == null || event.getBow().getType() != Material.BOW || active(player) == null
                || !usableWind(player.getInventory().getItemInOffHand()) || virtualArrow(event.getArrow())) return;
        state.readyArrow = event.getArrow().clone();
        state.readyArrow.setAmount(1);
        state.readyTick = ticks;
        state.readyCount = countAmmunition(player, state.readyArrow);
    }
    private int countAmmunition(Player player, ItemStack sample) {
        int count = 0;
        for (ItemStack item : player.getInventory().getStorageContents())
            if (item != null && sample.isSimilar(item)) count += item.getAmount();
        return count;
    }
    // Paper 1.21.11 can split the ammo stack before EntityShootBowEvent. Restore
    // exactly one real arrow only when the current draw demonstrably consumed it.
    private void restoreConsumedArrow(Player player, Archery state, ItemStack consumed) {
        ItemStack ready = state.readyArrow;
        state.readyArrow = null;
        if (ready != null && state.readyTick == ticks && ready.isSimilar(consumed)
                && countAmmunition(player, ready) == state.readyCount - 1) give(player, ready);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectVirtualArrow(org.bukkit.event.inventory.InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Archery state = archery.get(player.getUniqueId());
        if (state == null || !state.temporaryArrow) return;
        int hotbar = event.getHotbarButton();
        if (virtualArrow(event.getCurrentItem()) || virtualArrow(event.getCursor())
                || hotbar >= 0 && virtualArrow(player.getInventory().getItem(hotbar))) event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void preventVirtualDrop(PlayerDropItemEvent event) {
        if (virtualArrow(event.getItemDrop().getItemStack())) event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void removeBowAmmoOnSwitch(PlayerItemHeldEvent event) {
        Archery state = archery.get(event.getPlayer().getUniqueId());
        if (state != null) removeVirtualArrow(event.getPlayer(), state);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void removeBowAmmoOnSwap(PlayerSwapHandItemsEvent event) {
        Archery state = archery.get(event.getPlayer().getUniqueId());
        if (state != null) removeVirtualArrow(event.getPlayer(), state);
    }
    @EventHandler
    public void removeBowAmmoOnStop(io.papermc.paper.event.player.PlayerStopUsingItemEvent event) {
        Player player = event.getPlayer();
        Archery state = archery.get(player.getUniqueId());
        if (state == null || !state.temporaryArrow || event.getItem().getType() != Material.BOW) return;
        Room room = active(player);
        if (room == null) { removeVirtualArrow(player, state); return; }
        // Paper may deliver stop-use before the shoot event. Keep the arrow for that transaction.
        int revision = state.arrowRevision;
        later(player, room, 1, () -> {
            if (revision == state.arrowRevision) removeVirtualArrow(player, state);
        });
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventVirtualArrowDrop(PlayerDeathEvent event) {
        event.getDrops().removeIf(this::virtualArrow);
    }
    private Payload payload(ItemStack item) {
        if (item == null || item.getType().isAir() || tagged(item, "tmt_item")) return null;
        if (isEnhancedWindCharge(item)) return Payload.ENHANCED_WIND_CHARGE;
        return switch (item.getType()) {
            case WIND_CHARGE -> Payload.WIND_CHARGE; case TNT -> Payload.TNT;
            case ENDER_PEARL -> Payload.ENDER_PEARL; case TRIDENT -> Payload.TRIDENT;
            default -> isSword(item) ? Payload.SWORD : item.getType().isEdible() ? Payload.FOOD : null;
        };
    }
    private boolean archeryInteract(PlayerInteractEvent event, Player player, Room room, ItemStack main, ItemStack off) {
        Archery pending = archery.get(player.getUniqueId());
        if (event.getHand() == EquipmentSlot.OFF_HAND && pending != null && pending.offhandUntil > System.currentTimeMillis()) {
            deny(event); return true;
        }
        if (main.getType() == Material.BOW && usableWind(off)) {
            if (event.getHand() == EquipmentSlot.OFF_HAND) { deny(event); return true; }
            if (event.getHand() == EquipmentSlot.HAND) ensureVirtualArrow(player, room, archery(player, room));
            return false;
        }
        if (pending != null) removeVirtualArrow(player, pending);
        if (main.getType() != Material.CROSSBOW || !(main.getItemMeta() instanceof CrossbowMeta meta)) return false;
        if (meta.hasChargedProjectiles() || payload(off) == null) return false;
        Archery state = archery(player, room);
        deny(event);
        if (state.shotUntil > System.currentTimeMillis()) return true;
        state.offhandUntil = System.currentTimeMillis() + 350;
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            retryLoad(player, room, main, off);
        } else loadCrossbow(player, room, main, off);
        return true;
    }
    private void retryLoad(Player player, Room room, ItemStack main, ItemStack off) {
        int slot = player.getInventory().getHeldItemSlot();
        ItemStack before = main.clone(), ammunition = off.clone();
        later(player, room, 1, () -> {
            PlayerInventory inventory = player.getInventory();
            ItemStack current = inventory.getItemInMainHand(), secondary = inventory.getItemInOffHand();
            if (inventory.getHeldItemSlot() == slot && current.isSimilar(before) && secondary.isSimilar(ammunition))
                loadCrossbow(player, room, current, secondary);
        });
    }
    private void loadCrossbow(Player player, Room room, ItemStack crossbow, ItemStack offhand) {
        Session state = session(player, room);
        Archery ranged = archery(player, room);
        long now = System.currentTimeMillis();
        if (state.lastLoadTick == ticks || state.lastShotTick == ticks || ranged.shotUntil > now) return;
        Payload payload = payload(offhand);
        if (payload == null || !(crossbow.getItemMeta() instanceof CrossbowMeta meta) || meta.hasChargedProjectiles()) return;
        boolean riptide = payload == Payload.TRIDENT && offhand.getEnchantmentLevel(Enchantment.RIPTIDE) > 0;
        if (riptide && state.riptideUntil > now) return;
        state.lastLoadTick = ticks;
        ItemStack stored = offhand.clone();
        stored.setAmount(1);
        if (!riptide) consume(player, EquipmentSlot.OFF_HAND, 1);
        if (payload == Payload.ENDER_PEARL && state.window != null && state.window.opens <= now && state.window.expires >= now) {
            state.loadedWindow = new PearlWindow(state.window.target, now, now + 3500, state.window.level); state.window = null;
        }
        meta.setChargedProjectiles(List.of(new ItemStack(Material.ARROW)));
        meta.getPersistentDataContainer().set(payloadTypeKey, PersistentDataType.STRING, payload.name());
        meta.getPersistentDataContainer().set(payloadDataKey, PersistentDataType.BYTE_ARRAY, stored.serializeAsBytes());
        if (payload == Payload.WIND_CHARGE || payload == Payload.ENHANCED_WIND_CHARGE)
            meta.getPersistentDataContainer().set(key("flash_wind_charged_crossbow"), PersistentDataType.BYTE, (byte) 1);
        else meta.getPersistentDataContainer().remove(key("flash_wind_charged_crossbow"));
        crossbow.setItemMeta(meta);
        player.getInventory().setItemInMainHand(crossbow);
        clearCrossbowCooldown(player, room);
        // Never copy a loaded snapshot into another bow after a hotbar switch, drop or shot.
        // Correct only the native charge component of the very same tagged payload.
        int revision = ++ranged.loadRevision;
        int slot = player.getInventory().getHeldItemSlot();
        for (int delay : new int[]{1, 2, 5}) later(player, room, delay, () -> {
            if (revision != ranged.loadRevision || slot != player.getInventory().getHeldItemSlot()) return;
            ItemStack held = player.getInventory().getItemInMainHand();
            if (!(held.getItemMeta() instanceof CrossbowMeta check) || check.hasChargedProjectiles()
                    || !Arrays.equals(check.getPersistentDataContainer().get(payloadDataKey, PersistentDataType.BYTE_ARRAY),
                        meta.getPersistentDataContainer().get(payloadDataKey, PersistentDataType.BYTE_ARRAY))) return;
            check.setChargedProjectiles(List.of(new ItemStack(Material.ARROW)));
            held.setItemMeta(check);
            player.getInventory().setItemInMainHand(held);
            player.updateInventory();
        });
        sound(player, player.getLocation(), payload.loadSound, 0.85f, payload.loadPitch);
        sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_LOADING_START, 0.55f, 1.45f);
        later(player, room, 3, () -> {
            if (revision == ranged.loadRevision) {
                sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 0.75f, 1.25f);
                player.updateInventory();
            }
        });
    }
    private void clearCrossbowCooldown(Player player, Room room) {
        player.setCooldown(Material.CROSSBOW, 0);
        player.updateInventory();
        later(player, room, 1, () -> { player.setCooldown(Material.CROSSBOW, 0); player.updateInventory(); });
        later(player, room, 2, () -> player.setCooldown(Material.CROSSBOW, 0));
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void crossbowLoad(EntityLoadCrossbowEvent event) {
        if (!(event.getEntity() instanceof Player player) || event.getHand() != EquipmentSlot.HAND) return;
        Room room = active(player);
        if (room == null) return;
        PlayerInventory inventory = player.getInventory();
        ItemStack main = inventory.getItemInMainHand(), off = inventory.getItemInOffHand();
        if (main.getType() != Material.CROSSBOW || payload(off) == null || !(main.getItemMeta() instanceof CrossbowMeta meta) || meta.hasChargedProjectiles()) return;
        event.setCancelled(true);
        event.setConsumeItem(false);
        archery(player, room).offhandUntil = System.currentTimeMillis() + 350;
        retryLoad(player, room, main, off);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void shoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Room room = active(player);
        ItemStack bow = event.getBow();
        if (room == null || bow == null || bow.getType() != Material.BOW && bow.getType() != Material.CROSSBOW) return;
        EquipmentSlot hand = event.getHand();
        Archery ranged = archery(player, room);
        if (bow.getType() == Material.BOW) {
            ItemStack off = player.getInventory().getItemInOffHand();
            if (hand == EquipmentSlot.HAND && usableWind(off)) {
                boolean enhanced = isEnhancedWindCharge(off);
                boolean downward = !enhanced && !grounded(player) && player.getPitch() >= 70 && off.getAmount() >= 2;
                consume(player, EquipmentSlot.OFF_HAND, downward ? 2 : 1);
                cancelShot(event);
                restoreConsumedArrow(player, ranged, event.getConsumable());
                removeVirtualArrow(player, ranged);
                if (downward) {
                    Vector velocity = player.getVelocity().clone();
                    velocity.setY(Math.max(velocity.getY(), 0.86 * 1.65 * 0.40 * 4));
                    player.setVelocity(velocity);
                    Session state = session(player, room);
                    state.safeFallUntil = System.currentTimeMillis() + 6500;
                    state.bounces = 1;
                    player.setFallDistance(0);
                    Location effect = player.getLocation().add(0, 0.76, 0);
                    player.getWorld().spawnParticle(Particle.GUST, effect, 24, 0.34, 0.18, 0.34, 0.055);
                    player.getWorld().spawnParticle(Particle.SMALL_GUST, effect, 36, 0.38, 0.22, 0.38, 0.048);
                    sound(player, player.getLocation(), Sound.ENTITY_WIND_CHARGE_THROW, 0.82f, 0.92f);
                    sound(player, player.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.58f, 1.34f);
                    damageDurableItem(player, bow, BOW_WIND_CHARGE_DURABILITY_COST, hand);
                } else spawnWindCharges(player, bow, false, event.getForce(), enhanced);
            } else if (virtualArrow(event.getConsumable())) {
                cancelShot(event);
                removeVirtualArrow(player, ranged);
            } else applyArrowUpgrades(player, room, bow, event.getProjectile());
            return;
        }
        if (ranged.shotUntil > System.currentTimeMillis()) {
            cancelShot(event);
            clearCrossbowCooldown(player, room);
            return;
        }
        // Paper may have cleared the vanilla charged-projectiles component by the time
        // this event fires. Read the stored payload from the firing hand, never a second bow.
        ItemStack held = player.getInventory().getItem(hand);
        if (held != null && held.getType() == Material.CROSSBOW && held.hasItemMeta()
                && held.getItemMeta().getPersistentDataContainer().has(payloadTypeKey, PersistentDataType.STRING)) bow = held;
        ItemMeta meta = bow.getItemMeta();
        String raw = meta == null ? null : meta.getPersistentDataContainer().get(payloadTypeKey, PersistentDataType.STRING);
        if (raw == null) {
            if (!swapFireworkTnt(player, room, bow, hand, event.getProjectile(), event.getConsumable(), event.getForce()))
                applyArrowUpgrades(player, room, bow, event.getProjectile());
            else cancelShot(event);
            return;
        }
        cancelShot(event);
        byte[] data = meta.getPersistentDataContainer().get(payloadDataKey, PersistentDataType.BYTE_ARRAY);
        Payload type;
        ItemStack item;
        try {
            type = Payload.valueOf(raw);
            item = data == null || data.length == 0 ? null : ItemStack.deserializeBytes(data);
        } catch (RuntimeException malformed) {
            type = null;
            item = null;
        }
        boolean valid = item != null && type != null && type == payload(item);
        int cost = !valid ? 0 : (type == Payload.WIND_CHARGE || type == Payload.ENHANCED_WIND_CHARGE)
                && bow.getEnchantmentLevel(Enchantment.MULTISHOT) > 0 ? 3 : 1;
        double multiplier = getCrossbowProjectileMultiplier(player, bow);
        finishShot(player, room, bow, hand, cost);
        if (!valid) return;
        switch (type) {
            case WIND_CHARGE, ENHANCED_WIND_CHARGE -> spawnWindCharges(player, bow, true, event.getForce(), type == Payload.ENHANCED_WIND_CHARGE);
            case TNT -> launchTnt(player, room, event.getForce(), multiplier);
            case FOOD -> applyFoodPayload(player, item);
            case SWORD -> launchCrossbowSwordPayload(player, room, item);
            case ENDER_PEARL -> launchPearl(player, room, event.getForce(), multiplier);
            case TRIDENT -> {
                ranged.launchingTrident = true;
                try { launchTridentPayload(player, room, item, multiplier); }
                finally { ranged.launchingTrident = false; }
            }
        }
    }
    private void cancelShot(EntityShootBowEvent event) {
        event.setCancelled(true); event.setConsumeArrow(false); event.setConsumeItem(false);
        if (event.getProjectile() != null) event.getProjectile().remove();
    }
    private void finishShot(Player player, Room room, ItemStack bow, EquipmentSlot hand, int cost) {
        Archery state = archery(player, room);
        state.loadRevision++;
        state.shotUntil = System.currentTimeMillis() + 180;
        session(player, room).lastShotTick = ticks;
        if (bow.getItemMeta() instanceof CrossbowMeta meta) {
            meta.setChargedProjectiles(List.of());
            meta.getPersistentDataContainer().remove(payloadTypeKey);
            meta.getPersistentDataContainer().remove(payloadDataKey);
            meta.getPersistentDataContainer().remove(key("flash_wind_charged_crossbow"));
            bow.setItemMeta(meta);
            player.getInventory().setItem(hand, bow);
            if (cost > 0) damageDurableItem(player, bow, cost, hand);
        }
        clearCrossbowCooldown(player, room);
    }
    private void applyArrowUpgrades(Player player, Room room, ItemStack weapon, Entity projectile) {
        if (!(projectile instanceof AbstractArrow arrow) || projectile instanceof Trident) return;
        boolean dragon = tagged(weapon, "dragon_breath_weapon");
        boolean crossbow = weapon.getType() == Material.CROSSBOW;
        double special = crossbow ? getCrossbowProjectileMultiplier(player, weapon) : 1.0;
        if (!dragon && special == 1.0) return;
        double multiplier = (dragon ? crossbow ? 0.65 : 1.25 : 1.0) * special;
        arrow.setVelocity(arrow.getVelocity().multiply(multiplier));
        if (!dragon) {
            sound(player, player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.38f, 1.7f);
            return;
        }
        arrow.setDamage(arrow.getDamage() * 1.25);
        if (crossbow) arrow.setGravity(false);
        Location start = arrow.getLocation();
        FlashRules.ArrowStall stall = new FlashRules.ArrowStall(start.getX(), start.getY(), start.getZ());
        int generation = room.generation;
        track(player, new BukkitRunnable() {
            @Override public void run() {
                if (active(player) != room || room.generation != generation || !arrow.isValid() || arrow.isOnGround() || arrow.isInBlock()
                        || !arrow.getWorld().equals(start.getWorld())) { cancel(); return; }
                Location current = arrow.getLocation();
                if (stall.stalled(current.getX(), current.getY(), current.getZ())) {
                    arrow.remove();
                    cancel();
                    return;
                }
                boolean expired = crossbow && current.distanceSquared(start) > 450.0 * 450.0;
                arrow.getWorld().spawnParticle(Particle.DRAGON_BREATH, current, expired ? 18 : 3, 0.045, 0.045, 0.045, 0.01, 1.0f);
                if (expired) { arrow.remove(); cancel(); }
                else if (arrow.getTicksLived() % 5 == 0) arrow.getWorld().spawnParticle(Particle.WITCH, current, 1, 0.025, 0.025, 0.025, 0.0);
            }
        }.runTaskTimer(plugin, 1, 1));
        sound(player, player.getLocation(), Sound.ENTITY_ENDER_DRAGON_SHOOT, 0.38f, crossbow ? 1.55f : 1.35f);
    }
    private boolean swapFireworkTnt(Player player, Room room, ItemStack bow, EquipmentSlot hand, Entity projectile, ItemStack consumable, float force) {
        EquipmentSlot payloadHand = hand == EquipmentSlot.HAND ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND;
        ItemStack explosive = player.getInventory().getItem(payloadHand);
        if (explosive == null || explosive.getType() != Material.TNT || tagged(explosive, "tmt_item")) return false;
        boolean rocket = projectile instanceof Firework || consumable != null && consumable.getType() == Material.FIREWORK_ROCKET;
        if (!rocket && bow.getItemMeta() instanceof CrossbowMeta meta)
            rocket = meta.getChargedProjectiles().stream().anyMatch(item -> item.getType() == Material.FIREWORK_ROCKET);
        if (!rocket) return false;
        int fuse = 0;
        if (projectile instanceof Firework firework) {
            fuse = firework.getTicksToDetonate() - firework.getTicksFlown();
        }
        if (fuse <= 0) {
            int power = consumable != null && consumable.getItemMeta() instanceof FireworkMeta fireworks && fireworks.hasPower() ? fireworks.getPower() : 1;
            fuse = 10 * (Math.max(0, power) + 1) + 8;
        }
        Vector velocity = projectile.getVelocity();
        Vector direction = player.getEyeLocation().getDirection().normalize();
        if (velocity.lengthSquared() <= 0.05) velocity = direction.clone().multiply(Math.max(1.6, 2.2 + force * 1.4));
        velocity.multiply(1.70 * getCrossbowProjectileMultiplier(player, bow));
        boolean multishot = bow.getEnchantmentLevel(Enchantment.MULTISHOT) > 0;
        if (multishot) velocity = direction.clone().multiply(Math.max(1.8, velocity.length()));
        consume(player, payloadHand, 1);
        finishShot(player, room, bow, hand, 1);
        Location start = player.getEyeLocation().add(direction.multiply(1.35));
        for (int i = multishot ? -1 : 0; i <= (multishot ? 1 : 0); ++i) {
            spawnRocketTnt(player, room, start, velocity.clone().rotateAroundY(Math.toRadians(10 * i)), Math.clamp(fuse, 1, 200));
        }
        player.getWorld().spawnParticle(Particle.FIREWORK, start, 18, 0.18, 0.12, 0.18, 0.02);
        player.getWorld().spawnParticle(Particle.SMOKE, start, 12, 0.12, 0.08, 0.12, 0.01);
        sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_SHOOT, 0.95f, 0.92f);
        sound(player, player.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.55f, 1.25f);
        sound(player, player.getLocation(), Sound.ENTITY_TNT_PRIMED, 0.7f, 1.45f);
        return true;
    }
    private void spawnRocketTnt(Player player, Room room, Location start, Vector velocity, int fuse) {
        int generation = room.generation;
        TNTPrimed tnt = track(player, room.world.spawn(start, TNTPrimed.class, entity -> {
            entity.setSource(player);
            entity.setFuseTicks(fuse + 4);
            entity.setGravity(false);
            entity.setVelocity(velocity);
            entity.setYield(0);
            entity.setIsIncendiary(false);
        }));
        track(player, new BukkitRunnable() {
            int age;
            Location last = start.clone();
            @Override public void run() {
                if (!tnt.isValid() || tnt.isDead()) { cancel(); return; }
                if (active(player) != room || room.generation != generation || tnt.getWorld() != room.world) {
                    tnt.remove(); cancel(); return;
                }
                Location current = tnt.getLocation(), predicted = current.clone().add(tnt.getVelocity());
                Location impact = findBlockCollisionBetween(last, current);
                if (impact == null) impact = findBlockCollisionBetween(current, predicted);
                if (impact == null) impact = findLivingEntityCollisionBetween(player, tnt, last, current, 0.42, room);
                if (impact == null) impact = findLivingEntityCollisionBetween(player, tnt, current, predicted, 0.42, room);
                if (impact != null || ++age > fuse) {
                    tnt.remove(); cancel();
                    detonateFlashTnt(player, room, impact == null ? current : impact);
                    return;
                }
                last = current;
            }
        }.runTaskTimer(plugin, 1, 1));
    }
    private void launchTnt(Player player, Room room, float force, double speedMultiplier) {
        Vector direction = player.getEyeLocation().getDirection().normalize();
        TNTPrimed tnt = track(player, player.getWorld().spawn(player.getEyeLocation().add(direction.clone().multiply(1.35)), TNTPrimed.class, entity -> {
            entity.setSource(player); entity.setFuseTicks(48); entity.setVelocity(direction.multiply(Math.max(1, 1.3 + force * 1.4) * speedMultiplier)); entity.setYield(0); entity.setIsIncendiary(false);
        }));
        shots.put(tnt.getUniqueId(), new Shot(player, room, room.generation, tnt));
        later(player, room, 47, () -> {
            if (!tnt.isValid()) return; Location location = tnt.getLocation(); tnt.remove(); shots.remove(tnt.getUniqueId());
            detonateFlashTnt(player, room, location);
        });
        sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_SHOOT, 0.9f, 0.78f);
    }
    private void detonateFlashTnt(Player player, Room room, Location location) {
        // Native explosions without an owner would bypass room/team checks. Use
        // the same vanilla 3.0-radius damage law, routed through the real owner.
        player.getWorld().spawnParticle(Particle.EXPLOSION, location, 6, 0.18, 0.12, 0.18, 0.02);
        sound(player.getWorld(), location, Sound.ENTITY_GENERIC_EXPLODE, 0.95f, 1.0f);
        for (Player target : room.world.getPlayers()) {
            if (!canDamage(room, player, target)) continue;
            double distance = target.getLocation().distance(location) / 6; if (distance > 1) continue;
            // Ray tracing prevents damage through the arena wall.
            Vector to = target.getEyeLocation().toVector().subtract(location.toVector());
            if (to.lengthSquared() > 0.001 && room.world.rayTraceBlocks(location, to.clone().normalize(), to.length(), FluidCollisionMode.NEVER, true) != null) continue;
            double impact = 1 - distance; damageFromWave(target, armorUpgrades.reduceExplosion(target, (impact * impact + impact) * 21 + 1), player);
            target.setVelocity(target.getVelocity().add(to.normalize().multiply(impact)));
        }
    }
    private void launchPearl(Player player, Room room, float force, double speedMultiplier) {
        Vector direction = player.getEyeLocation().getDirection().normalize();
        EnderPearl pearl = track(player, player.getWorld().spawn(player.getEyeLocation().add(direction.clone().multiply(0.82)), EnderPearl.class, entity -> {
            entity.setShooter(player); entity.setVelocity(direction.multiply(Math.max(2.25, 2.55 + force * 1.15) * speedMultiplier)); entity.setGravity(true);
        }));
        shots.put(pearl.getUniqueId(), new Shot(player, room, room.generation, pearl));
        player.getWorld().spawnParticle(Particle.PORTAL, pearl.getLocation(), 36, 0.22, 0.16, 0.22, 0.35);
        player.getWorld().spawnParticle(Particle.REVERSE_PORTAL, pearl.getLocation(), 16, 0.18, 0.12, 0.18, 0.08);
        sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_SHOOT, 0.8f, 1.38f);
        triggerUnstableMacePearlTeleport(player, pearl);
        sound(player, player.getLocation(), Sound.ENTITY_ENDER_PEARL_THROW, 0.9f, 1.12f);
    }
    private void triggerUnstableMacePearlTeleport(Player player, EnderPearl pearl) {
        Room room = active(player); if (room == null) return; Session state = session(player, room); PearlWindow window = state.loadedWindow;
        state.loadedWindow = null; if (window == null || window.expires < System.currentTimeMillis()) return;
        later(player, room, 3, () -> {
            shots.remove(pearl.getUniqueId());
            // A barrier reflection replaces the projectile. Never teleport a second time
            // from the discarded original or from a pearl that already landed.
            if (!pearl.isValid() || pearl.isDead() || pearl.getWorld() != room.world) return;
            pearl.remove();
            Player target = Bukkit.getPlayer(window.target);
            if (target == null || !canDamage(room, player, target)) return;
            boolean behind = ThreadLocalRandom.current().nextDouble() < 0.25; Vector toward = target.getLocation().getDirection().setY(0);
            if (toward.lengthSquared() < 0.001) toward = new Vector(0, 0, 1); toward.normalize().multiply(behind ? -1.18 : 1.18);
            Location destination = target.getLocation().add(toward).add(0, 2.65, 0);
            if (findBlockCollisionBetween(target.getEyeLocation(), destination) != null || !destination.getBlock().isPassable() || !destination.clone().add(0, 1, 0).getBlock().isPassable()) { sound(player, player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.52f, 0.72f); return; }
            destination.setDirection(target.getLocation().add(0, Math.min(1.2, target.getHeight() * 0.62), 0).toVector().subtract(destination.toVector()));
            if (!player.teleport(destination, PlayerTeleportEvent.TeleportCause.PLUGIN)) return;
            player.setFallDistance(0); Vector down = target.getLocation().toVector().subtract(player.getLocation().toVector());
            if (down.lengthSquared() > 0.001) { down.normalize().multiply(0.18).setY(Math.min(-0.08, down.getY())); player.setVelocity(down); }
            state.ambush = new PearlWindow(target.getUniqueId(), System.currentTimeMillis(), System.currentTimeMillis() + 4200, window.level);
            player.getWorld().spawnParticle(Particle.REVERSE_PORTAL, player.getLocation().add(0, 0.85, 0), 54, 0.36, 0.42, 0.36, 0.16);
            sound(player, player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.92f, behind ? 1.36f : 0.92f);
            player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, player.getLocation().add(0, 0.85, 0), 26, 0.28, 0.28, 0.28, 0.08);
            sound(player, player.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.48f, 1.66f);
        });
    }
    private double getCrossbowProjectileMultiplier(Player player, ItemStack bow) {
        return (tagged(bow, "amethyst_crossbow") ? 1.125D : 1.0D)
                * (tagged(bow, "wind_rod_crossbow") ? 1.20D : 1.0D);
    }
    private double getTridentProjectileMultiplier(ItemStack trident) {
        return (tagged(trident, "prismarine_trident") ? 1.25D : 1.0D)
                * (tagged(trident, "wind_rod_trident") ? 1.50D : 1.0D);
    }
    private void startRiptideTridentCooldown(Player player) {
        Room room = active(player); if (room == null) return; Session state = session(player, room); state.riptideUntil = System.currentTimeMillis() + 1850;
        state.cooldowns.add(Material.TRIDENT); player.setCooldown(Material.TRIDENT, 37);
    }
    private void schedulePayloadTridentReturn(Player player, Trident trident, ItemStack item) {
        Room room = active(player); if (room == null) { trident.remove(); return; }
        int generation = room.generation;
        track(player, new BukkitRunnable() {
            int age;
            @Override public void run() {
                if (!trident.isValid() || trident.isDead()) { cancel(); return; }
                if (active(player) != room || room.generation != generation || trident.getWorld() != room.world) {
                    trident.remove();
                    cancel();
                    return;
                }
                if (++age < 20 && !trident.hasDealtDamage()) return;
                Vector back = player.getEyeLocation().toVector().subtract(trident.getLocation().toVector());
                if (back.lengthSquared() < 1.2) {
                    trident.remove();
                    give(player, item);
                    sound(player, player.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.8f, 1.1f);
                    cancel();
                    return;
                }
                trident.setVelocity(back.normalize().multiply(0.95 + item.getEnchantmentLevel(Enchantment.LOYALTY) * 0.18));
            }
        }.runTaskTimer(plugin, 10, 1));
    }
    private void give(Player player, ItemStack item) {
        for (ItemStack left : player.getInventory().addItem(item.clone()).values()) track(player, player.getWorld().dropItem(player.getLocation(), left));
    }
    private void dropFlyingSwordForPickup(Player player, ItemStack sword, Location location, Vector direction) {
        Room room = active(player); if (room == null) return;
        ItemStack copy = sword.clone(); copy.setAmount(1);
        Item dropped = track(player, location.getWorld().dropItem(location.clone().add(0, 0.15, 0), copy, item -> {
            item.setPickupDelay(10); item.setCanMobPickup(false); item.setThrower(player.getUniqueId()); item.setWillAge(false); item.setVelocity(direction.clone().normalize().multiply(0.16).setY(0.12));
        }));
        int loyalty = Math.clamp(sword.getEnchantmentLevel(Enchantment.LOYALTY), 0, 3);
        later(player, room, FlashRules.swordReturnDelay(loyalty) + 19L, () -> {
            if (!dropped.isValid()) return;
            Location start = dropped.getLocation();
            dropped.remove();
            if (loyalty > 0) {
                returnFlyingSword(player, room, copy, start, loyalty);
                return;
            }
            room.world.spawnParticle(Particle.ITEM, start, 22, 0.22, 0.16, 0.22, 0.04, copy);
            room.world.spawnParticle(Particle.CRIT, start, 14, 0.20, 0.14, 0.20, 0.03);
            sound(room.world, start, Sound.ENTITY_ITEM_BREAK, 0.95f, 0.86f);
            sound(room.world, start, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 0.45f, 1.65f);
        });
    }
    private void returnFlyingSword(Player player, Room room, ItemStack sword, Location start, int loyalty) {
        int generation = room.generation;
        ItemDisplay display = track(player, room.world.spawn(start, ItemDisplay.class, entity -> {
            entity.setItemStack(sword.clone());
            entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.THIRDPERSON_RIGHTHAND);
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setGravity(false);
            entity.setInvulnerable(true);
            entity.setGlowing(true);
            entity.setTeleportDuration(1);
            entity.setInterpolationDuration(1);
            entity.setViewRange(96f);
        }));
        sound(room.world, start, Sound.ITEM_TRIDENT_RETURN, 0.75f, 1.18f);
        track(player, new BukkitRunnable() {
            int age;
            @Override public void run() {
                if (!display.isValid() || active(player) != room || room.generation != generation || display.getWorld() != room.world) {
                    display.remove();
                    cancel();
                    return;
                }
                Vector back = player.getEyeLocation().add(0, -0.28, 0).toVector().subtract(display.getLocation().toVector());
                if (back.lengthSquared() < 0.85 || age++ > 120) {
                    display.remove();
                    give(player, sword);
                    sound(player, player.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.82f, 1.05f);
                    cancel();
                    return;
                }
                Vector velocity = back.normalize().multiply(0.78 + loyalty * 0.16);
                Location next = display.getLocation().add(velocity).setDirection(velocity);
                display.teleport(next, PlayerTeleportEvent.TeleportCause.PLUGIN);
                room.world.spawnParticle(Particle.ENCHANT, next, 3, 0.04, 0.04, 0.04, 0);
            }
        }.runTaskTimer(plugin, 1, 1));
    }
    // GameFunXiao lingering potions expand by half a block each second. The
    // caster, not the world alone, determines the room and the effect lifetime.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void lingeringCloud(EntitySpawnEvent event) {
        if (!(event.getEntity() instanceof AreaEffectCloud cloud)
                || !(cloud.getSource() instanceof Player owner)
                || cloud.getParticle() == Particle.DRAGON_BREATH) return;
        Room room = active(owner);
        if (room == null || room.world != cloud.getWorld()) return;
        PotionType base = cloud.getBasePotionType();
        if (base == null && cloud.getCustomEffects().isEmpty()) return;
        boolean wind = cloud.hasCustomEffect(PotionEffectType.WIND_CHARGED)
                || base != null && base.getPotionEffects().stream().anyMatch(effect -> effect.getType() == PotionEffectType.WIND_CHARGED);
        float max = FlashRules.cloudMaxRadius(cloud.getRadius(), cloud.getDuration());
        int generation = room.generation;
        session(owner, room);
        track(owner, cloud);
        cloud.setRadiusPerTick(0);
        track(owner, new BukkitRunnable() {
            @Override public void run() {
                if (!cloud.isValid() || cloud.isDead() || cloud.getDuration() <= 0 || room.generation != generation
                        || active(owner) != room || cloud.getWorld() != room.world) {
                    cancel();
                    return;
                }
                cloud.setRadius(Math.min(max, cloud.getRadius() + 0.5f));
                if (wind && ThreadLocalRandom.current().nextDouble() < 0.25) cloudBurst(owner, room, cloud);
            }
        }.runTaskTimer(plugin, 20, 20));
    }

    private void cloudBurst(Player owner, Room room, AreaEffectCloud cloud) {
        var random = ThreadLocalRandom.current();
        double radius = Math.sqrt(random.nextDouble()) * Math.max(0.35, cloud.getRadius());
        double angle = random.nextDouble(Math.PI * 2);
        Location at = cloud.getLocation().add(Math.cos(angle) * radius, 0.16 + random.nextDouble(0.24), Math.sin(angle) * radius);
        World world = cloud.getWorld();
        world.spawnParticle(Particle.GUST_EMITTER_SMALL, at, 1);
        world.spawnParticle(Particle.GUST, at, 10, 0.28, 0.18, 0.28, 0.02);
        world.spawnParticle(Particle.SMALL_GUST, at, 18, 0.46, 0.24, 0.46, 0.035);
        world.spawnParticle(Particle.SMALL_GUST, at, 26, 0.55, 0.28, 0.55, 0.045);
        sound(world, at, Sound.ENTITY_WIND_CHARGE_THROW, 0.48f, 1.18f);
        sound(world, at, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.92f, 1f);
        for (Player player : world.getNearbyPlayers(at, 3.25, 3.25, 3.25)) {
            if (owner != player && !canDamage(room, owner, player)) continue;
            Vector impulse = player.getLocation().toVector().subtract(at.toVector());
            if (impulse.lengthSquared() < 0.05) {
                double direction = random.nextDouble(Math.PI * 2);
                impulse = new Vector(Math.cos(direction), 0, Math.sin(direction));
            }
            player.setVelocity(player.getVelocity().add(impulse.normalize().multiply(0.65).setY(0.35)));
            player.setFallDistance(0);
        }
    }

    private boolean isSword(ItemStack item) { return item != null && item.getType().name().endsWith("_SWORD"); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void projectile(ProjectileHitEvent event) {
        Shot shot = shots.get(event.getEntity().getUniqueId()); if (shot == null) return;
        if (active(shot.owner) != shot.room || shot.generation != shot.room.generation) { event.setCancelled(true); event.getEntity().remove(); shots.remove(event.getEntity().getUniqueId()); return; }
        if (event.getHitEntity() instanceof Player target && target != shot.owner && !canDamage(shot.room, shot.owner, target)) { event.setCancelled(true); return; }
        if (event.getEntity() instanceof WindCharge wind) {
            event.setCancelled(true); detonateFlashWindCharge(shot.owner, shot.room, wind, wind.getLocation(), wind.getVelocity(), shot.crossbow); shots.remove(wind.getUniqueId());
        }
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void launched(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (!(projectile.getShooter() instanceof Player player)) return;
        Room room = active(player);
        if (room == null) return;
        Archery ranged = archery(player, room);
        if (projectile instanceof Trident trident) {
            if (!ranged.launchingTrident) {
                double multiplier = getTridentProjectileMultiplier(trident.getItemStack());
                if (multiplier > 1) {
                    trident.setVelocity(trident.getVelocity().multiply(multiplier));
                    room.world.spawnParticle(tagged(trident.getItemStack(), "wind_rod_trident") ? Particle.GUST : Particle.SPLASH,
                            trident.getLocation(), 10, 0.12, 0.08, 0.12, 0.02);
                }
            }
        } else if (projectile instanceof AbstractArrow || projectile instanceof Firework) {
            boolean replace = ranged.shotUntil > System.currentTimeMillis();
            if (!replace && projectile instanceof Firework rocket) {
                for (EquipmentSlot hand : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
                    ItemStack bow = player.getInventory().getItem(hand);
                    if (bow != null && bow.getType() == Material.CROSSBOW
                            && swapFireworkTnt(player, room, bow, hand, rocket, rocket.getItem(), 1.0f)) {
                        replace = true;
                        break;
                    }
                }
            }
            if (replace) {
                event.setCancelled(true);
                projectile.remove();
                return;
            }
        }
        track(player, projectile);
        shots.put(projectile.getUniqueId(), new Shot(player, room, room.generation, projectile));
    }

    private static final class Session {
        final Room room; final int generation; final Set<Material> cooldowns = EnumSet.noneOf(Material.class);
        int bounces, charges, maxCharges, chargeRevision, smashes, previousShieldDelay = -1;
        long lastEnhancedTick = -1, lastLoadTick = -1, lastShotTick = -1;
        long lastDash, safeFallUntil, coreCooldown, lockUntil, riptideUntil;
        double reboundChance = 0.25; boolean locked;
        ItemStack attackWeapon;
        long attackTime, axeReady;
        PearlWindow window, loadedWindow, ambush;
        Session(Room room) { this.room = room; generation = room.generation; }
    }
    private record PearlWindow(UUID target, long opens, long expires, int level) {}
    private record Shot(Player owner, Room room, int generation, Entity entity, boolean crossbow) {
        Shot(Player owner, Room room, int generation, Entity entity) { this(owner, room, generation, entity, false); }
    }
    private record PendingShieldBreak(Player owner, Room room, int generation, double damage, long expires) {}
    private record WaveFrame(Vector right, Vector up, Vector forward) {}
    private record WaveSample(Location location, int lane) {}
    private record WaveMotion(double stepDistance, int stepsPerTick, double maxDistance) {}
    private record StormSpearDamageProfile(double baseDamage, double damageMultiplier, double minRelativeSpeed) {}

    // Ported from GameFunXiao FlashModeManager: applyFlashWindChargeKnockback
    private void applyFlashWindChargeKnockback(Player shooter, Room room, Location hit, Vector velocity, boolean launchedByCrossbow) {
        World world = hit.getWorld();
        if (world == null) {
            return;
        }
        Vector fallback = velocity == null || velocity.lengthSquared() < 0.0001D ? new Vector(0.0D, 0.0D, 1.0D) : velocity.clone().normalize();
        for (Entity entity : world.getNearbyEntities(hit, 3.15D, 2.35D, 3.15D)) {
            if (!(entity instanceof Player living)) {
                continue;
            }
            if (launchedByCrossbow && shooter != null && entity.getUniqueId().equals(shooter.getUniqueId())) {
                continue;
            }
            if (living instanceof Player target && shooter != null && !target.getUniqueId().equals(shooter.getUniqueId()) && !canDamage(room, shooter, target)) {
                continue;
            }
            Vector away = living.getLocation().toVector().subtract(hit.toVector());
            if (away.lengthSquared() < 0.0001D) {
                away = fallback.clone();
            }
            double distance = Math.max(0.45D, living.getLocation().distance(hit));
            double strength = Math.max(0.55D, 2.35D - distance * 0.38D);
            Vector knock = away.normalize().multiply(strength);
            knock.setY(Math.max(0.42D, 0.92D - distance * 0.08D));
            living.setVelocity(living.getVelocity().add(knock));
            living.getWorld().spawnParticle(Particle.GUST, living.getLocation().add(0.0D, 0.8D, 0.0D), 8, 0.18D, 0.14D, 0.18D, 0.03D);
        }
    }

    // Ported from GameFunXiao FlashModeManager: applyFoodPayload
    private void applyFoodPayload(Player player, ItemStack food) {
        int nutrition = switch (food.getType()) {
            case APPLE, CHORUS_FRUIT -> 4;
            case BREAD, COOKED_COD, COOKED_SALMON -> 5;
            case COOKED_BEEF, COOKED_PORKCHOP -> 8;
            case GOLDEN_APPLE, ENCHANTED_GOLDEN_APPLE -> 4;
            case GOLDEN_CARROT -> 6;
            default -> food.getType().isEdible() ? 3 : 0;
        };
        float saturation = switch (food.getType()) {
            case GOLDEN_CARROT -> 7.2f;
            case COOKED_BEEF, COOKED_PORKCHOP -> 12.8f;
            case GOLDEN_APPLE, ENCHANTED_GOLDEN_APPLE -> 9.6f;
            default -> Math.max(1.2f, nutrition * 0.6f);
        };
        int currentFoodLevel = player.getFoodLevel();
        int restoredFood = Math.max(0, Math.min(nutrition, 20 - currentFoodLevel));
        if (restoredFood > 0) {
            int updatedFoodLevel = currentFoodLevel + restoredFood;
            float restoredSaturation = nutrition <= 0 ? 0.0F : saturation * restoredFood / nutrition;
            player.setFoodLevel(updatedFoodLevel);
            player.setSaturation(Math.min((float) updatedFoodLevel, player.getSaturation() + restoredSaturation));
        }
        if (restoredFood > 0
                && (food.getType() == Material.GOLDEN_APPLE || food.getType() == Material.ENCHANTED_GOLDEN_APPLE)) {
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.REGENERATION, food.getType() == Material.ENCHANTED_GOLDEN_APPLE ? 600 : 100, 1, false, true, true));
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.ABSORPTION, 2400, food.getType() == Material.ENCHANTED_GOLDEN_APPLE ? 3 : 0, false, true, true));
        }
        player.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, player.getLocation().add(0, 1.0, 0), 18, 0.25, 0.25, 0.25, 0.03);
        sound(player, player.getLocation(), Sound.ENTITY_GENERIC_EAT, 0.9f, 1.18f);
        sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_SHOOT, 0.55f, 1.55f);
    }

    // Ported from GameFunXiao FlashModeManager: applyMaterialAxeAttackSpeedModifier
    void applyMaterialAxeAttackSpeedModifier(ItemMeta meta, Material axeType, double damageBonus, double cooldownIncrease) {
        removeAttributeModifierByKey(meta, Attribute.ATTACK_DAMAGE, materialAxeDamageBonusKey);
        removeAttributeModifierByKey(meta, Attribute.ATTACK_SPEED, materialAxeAttackSpeedModifierKey);
        double baseAttackDamage = getDefaultMainHandAttributeAmount(axeType, Attribute.ATTACK_DAMAGE, 1.0D);
        double targetAttackDamage = baseAttackDamage * (1.0D + Math.max(0.0D, damageBonus));
        meta.addAttributeModifier(Attribute.ATTACK_DAMAGE, new AttributeModifier(
                materialAxeDamageBonusKey,
                Math.max(0.0D, targetAttackDamage - 1.0D),
                AttributeModifier.Operation.ADD_NUMBER,
                EquipmentSlotGroup.MAINHAND
        ));
        double baseAttackSpeed = getDefaultMainHandAttributeAmount(axeType, Attribute.ATTACK_SPEED, getFallbackMainHandAttackSpeed(axeType));
        double targetAttackSpeed = baseAttackSpeed / (1.0D + Math.max(0.0D, cooldownIncrease));
        double modifierAmount = targetAttackSpeed - 4.0D;
        meta.addAttributeModifier(Attribute.ATTACK_SPEED, new AttributeModifier(
                materialAxeAttackSpeedModifierKey,
                modifierAmount,
                AttributeModifier.Operation.ADD_NUMBER,
                EquipmentSlotGroup.MAINHAND
        ));
    }

    // Ported from GameFunXiao FlashModeManager: applyMaterialSwordAttributeModifiers
    void applyMaterialSwordAttributeModifiers(ItemMeta meta, Material swordType, double speedBonus, double damagePenalty) {
        removeAttributeModifierByKey(meta, Attribute.ATTACK_DAMAGE, materialSwordDamageModifierKey);
        removeAttributeModifierByKey(meta, Attribute.ATTACK_SPEED, materialSwordAttackSpeedModifierKey);
        double baseAttackDamage = getDefaultMainHandAttributeAmount(swordType, Attribute.ATTACK_DAMAGE, 1.0D);
        double targetAttackDamage = Math.max(1.0D, baseAttackDamage * (1.0D - Math.max(0.0D, Math.min(0.85D, damagePenalty))));
        meta.addAttributeModifier(Attribute.ATTACK_DAMAGE, new AttributeModifier(
                materialSwordDamageModifierKey,
                Math.max(0.0D, targetAttackDamage - 1.0D),
                AttributeModifier.Operation.ADD_NUMBER,
                EquipmentSlotGroup.MAINHAND
        ));
        double baseAttackSpeed = getDefaultMainHandAttributeAmount(swordType, Attribute.ATTACK_SPEED, 1.6D);
        double targetAttackSpeed = Math.max(0.1D, baseAttackSpeed * (1.0D + Math.max(0.0D, speedBonus)));
        meta.addAttributeModifier(Attribute.ATTACK_SPEED, new AttributeModifier(
                materialSwordAttackSpeedModifierKey,
                targetAttackSpeed - 4.0D,
                AttributeModifier.Operation.ADD_NUMBER,
                EquipmentSlotGroup.MAINHAND
        ));
    }

    // Ported from GameFunXiao FlashModeManager: applySwordWaveTravelDamage
    private double applySwordWaveTravelDamage(double baseDamage, double initialMultiplier, double travelledBlocks, double maxDistance) {
        return baseDamage * getSwordWaveTravelDamageMultiplier(initialMultiplier, travelledBlocks, maxDistance);
    }

    // Ported from GameFunXiao FlashModeManager: areAllWaveLanesBlocked
    private boolean areAllWaveLanesBlocked(boolean[] blockedLanes) {
        if (blockedLanes == null || blockedLanes.length == 0) {
            return false;
        }
        for (boolean blocked : blockedLanes) {
            if (!blocked) {
                return false;
            }
        }
        return true;
    }

    // Ported from GameFunXiao FlashModeManager: buildBoomerangSamples
    private List<WaveSample> buildBoomerangSamples(Location current, WaveFrame frame, double travelled) {
        List<WaveSample> points = new ArrayList<>();
        for (double lateral = -BOOMERANG_HALF_WIDTH; lateral <= BOOMERANG_HALF_WIDTH + 0.01D; lateral += WAVE_PARTICLE_SAMPLE_STEP) {
            double normalized = Math.abs(lateral) / BOOMERANG_HALF_WIDTH;
            double backCurve = -1.18D * normalized * normalized;
            double frontCurve = 0.28D * (1.0D - normalized);
            int lane = getWaveLaneIndex(lateral);
            Location point = current.clone()
                    .add(frame.right().clone().multiply(lateral))
                    .add(frame.forward().clone().multiply(backCurve + frontCurve));
            points.add(new WaveSample(point, lane));
            if (normalized > 0.72D) {
                points.add(new WaveSample(point.clone().add(frame.forward().clone().multiply(-0.46D)), lane));
            }
        }
        int centerLane = getWaveLaneIndex(0.0D);
        points.add(new WaveSample(current.clone().add(frame.forward().clone().multiply(0.36D)), centerLane));
        points.add(new WaveSample(current.clone().add(frame.forward().clone().multiply(-0.88D)), centerLane));
        return points;
    }

    // Ported from GameFunXiao FlashModeManager: calculateStormSwordSpearRelativeSpeed
    private double calculateStormSwordSpearRelativeSpeed(LivingEntity attacker, LivingEntity victim) {
        if (attacker == null) {
            return 0.0D;
        }
        Vector look = attacker.getLocation().getDirection();
        if (look.lengthSquared() < 0.0001D) {
            return 0.0D;
        }
        look.normalize();
        double attackerForwardSpeed = look.dot(attacker.getVelocity().clone().multiply(20.0D));
        double victimForwardSpeed = victim == null ? 0.0D : look.dot(victim.getVelocity().clone().multiply(20.0D));
        return Math.max(0.0D, attackerForwardSpeed - victimForwardSpeed);
    }

    // Ported from GameFunXiao FlashModeManager: computeAttributeValue
    private double computeAttributeValue(double base, Collection<AttributeModifier> modifiers) {
        double value = base;
        double addScalar = 0.0D;
        double multiplyScalar = 1.0D;
        for (AttributeModifier modifier : modifiers) {
            if (modifier == null) {
                continue;
            }
            if (modifier.getOperation() == AttributeModifier.Operation.ADD_NUMBER) {
                value += modifier.getAmount();
            } else if (modifier.getOperation() == AttributeModifier.Operation.ADD_SCALAR) {
                addScalar += modifier.getAmount();
            } else if (modifier.getOperation() == AttributeModifier.Operation.MULTIPLY_SCALAR_1) {
                multiplyScalar *= 1.0D + modifier.getAmount();
            }
        }
        if (addScalar != 0.0D) {
            value += value * addScalar;
        }
        value *= multiplyScalar;
        return Math.max(0.1D, value);
    }

    // Ported from GameFunXiao FlashModeManager: createCollisionForward
    private Vector createCollisionForward(Vector direction) {
        Vector forward = new Vector(direction.getX(), 0.0D, direction.getZ());
        if (forward.lengthSquared() < 0.0001D) {
            forward = new Vector(0.0D, 0.0D, 1.0D);
        }
        return forward.normalize();
    }

    // Ported from GameFunXiao FlashModeManager: createVisualFrame
    private WaveFrame createVisualFrame(Vector direction) {
        Vector forward = direction.clone().normalize();
        Vector right = forward.clone().crossProduct(new Vector(0.0D, 1.0D, 0.0D));
        if (right.lengthSquared() < 0.0001D) {
            right = new Vector(1.0D, 0.0D, 0.0D);
        }
        right.normalize();
        Vector viewUp = right.clone().crossProduct(forward).normalize();
        return new WaveFrame(right, viewUp, forward);
    }

    // Ported from GameFunXiao FlashModeManager: createWaveFrame
    private WaveFrame createWaveFrame(Vector visualForward, double travelled) {
        Vector forward = new Vector(visualForward.getX(), 0.0D, visualForward.getZ());
        if (forward.lengthSquared() < 0.0001D) {
            forward = new Vector(0.0D, 0.0D, 1.0D);
        } else {
            forward.normalize();
        }
        Vector right = new Vector(-forward.getZ(), 0.0D, forward.getX());
        if (right.lengthSquared() < 0.0001D) {
            right = new Vector(1.0D, 0.0D, 0.0D);
        } else {
            right.normalize();
        }
        return new WaveFrame(right, new Vector(0.0D, 1.0D, 0.0D), forward);
    }

    // Ported from GameFunXiao FlashModeManager: createWaveMotion
    private WaveMotion createWaveMotion(ItemStack sword) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return switch (sword.getType().name()) {
            case "WOODEN_SWORD" -> new WaveMotion(0.78D, 4, random.nextDouble(30.0D, 45.0D));
            case "STONE_SWORD" -> new WaveMotion(0.72D, 2, random.nextDouble(10.0D, 25.0D));
            case "COPPER_SWORD" -> new WaveMotion(0.72D, 2, random.nextDouble(20.0D, 35.0D));
            case "IRON_SWORD" -> new WaveMotion(0.78D, 4, random.nextDouble(30.0D, 35.0D));
            case "GOLDEN_SWORD" -> new WaveMotion(0.82D, 5, random.nextDouble(40.0D, 90.0D));
            case "DIAMOND_SWORD" -> new WaveMotion(0.74D, 3, random.nextDouble(25.0D, 40.0D));
            case "NETHERITE_SWORD" -> new WaveMotion(0.62D, 2, random.nextDouble(15.0D, 25.0D));
            default -> new WaveMotion(0.72D, 2, random.nextDouble(18.0D, 28.0D));
        };
    }

    // Ported from GameFunXiao FlashModeManager: destroyBlocksAround
    private void destroyBlocksAround(Location center, int blastLevel, double radius) {
        World world = center.getWorld();
        if (world == null || blastLevel <= 0) {
            return;
        }
        float hardnessCap = 1.15F + blastLevel * 0.95F;
        float resistanceCap = 10.0F + blastLevel * 8.0F;
        int cubeRadius = (int) Math.ceil(radius);
        for (int x = -cubeRadius; x <= cubeRadius; x++) {
            for (int y = -cubeRadius; y <= cubeRadius; y++) {
                for (int z = -cubeRadius; z <= cubeRadius; z++) {
                    Block block = center.clone().add(x, y, z).getBlock();
                    Location blockCenter = block.getLocation().add(0.5, 0.5, 0.5);
                    if (center.distanceSquared(blockCenter) > radius * radius) {
                        continue;
                    }
                    if (!shouldBreakBlock(block, hardnessCap, resistanceCap)) {
                        continue;
                    }
                    breakFlashBlock(block);
                }
            }
        }
    }

    // Ported from GameFunXiao FlashModeManager: detonateFlashWindCharge
    private void detonateFlashWindCharge(Player shooter, Room room, WindCharge charge, Location hit, Vector velocity, boolean launchedByCrossbow) {
        if (charge == null || !charge.isValid() || charge.isDead() || hit == null || hit.getWorld() == null) {
            return;
        }
        charge.teleport(hit, PlayerTeleportEvent.TeleportCause.PLUGIN);
        hit.getWorld().spawnParticle(Particle.GUST, hit, 24, 0.34D, 0.22D, 0.34D, 0.06D);
        hit.getWorld().spawnParticle(Particle.SMALL_GUST, hit, 32, 0.42D, 0.24D, 0.42D, 0.08D);
        sound(hit.getWorld(), hit, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.95f, 1.15f);
        applyFlashWindChargeKnockback(shooter, room, hit, velocity, launchedByCrossbow);
        charge.remove();
    }

    // Ported from GameFunXiao FlashModeManager: estimateMainHandAttackDamage
    private double estimateMainHandAttackDamage(ItemStack weapon) {
        if (weapon == null || weapon.getType() == Material.AIR) {
            return 1.0D;
        }
        ItemMeta meta = weapon.getItemMeta();
        if (meta != null) {
            Collection<AttributeModifier> modifiers = meta.getAttributeModifiers(Attribute.ATTACK_DAMAGE);
            if (modifiers != null && !modifiers.isEmpty()) {
                return computeAttributeValue(1.0D, modifiers);
            }
        }
        return getDefaultMainHandAttributeAmount(weapon.getType(), Attribute.ATTACK_DAMAGE, 1.0D);
    }

    // Ported from GameFunXiao FlashModeManager: findBlockCollisionBetween
    private Location findBlockCollisionBetween(Location from, Location to) {
        World world = to.getWorld();
        if (world == null || from.getWorld() == null || !from.getWorld().equals(world)) {
            return null;
        }
        Vector delta = to.toVector().subtract(from.toVector());
        double distance = delta.length();
        int samples = Math.max(1, (int) Math.ceil(distance / 0.18D));
        Vector step = samples == 0 ? new Vector() : delta.multiply(1.0D / samples);
        Location probe = from.clone();
        for (int i = 0; i <= samples; i++) {
            if (!probe.getBlock().isPassable()) {
                return probe.clone();
            }
            probe.add(step);
        }
        return null;
    }

    // Ported from GameFunXiao FlashModeManager: findFlyingSwordTargets
    private List<LivingEntity> findFlyingSwordTargets(World world, Location current, Player owner, Room room, UUID displayId, Set<UUID> hitEntities) {
        List<LivingEntity> targets = new ArrayList<>();
        BoundingBox bladeBox = BoundingBox.of(current, 0.48D, 0.18D, 0.48D);
        for (Entity entity : world.getNearbyEntities(current, 0.9D, 0.55D, 0.9D)) {
            if (!(entity instanceof LivingEntity living)
                    || entity.getUniqueId().equals(displayId)
                    || (owner != null && entity.getUniqueId().equals(owner.getUniqueId()))
                    || hitEntities.contains(entity.getUniqueId())) {
                continue;
            }
            if (!(living instanceof Player targetPlayer) || !canWaveDamagePlayer(room, owner, targetPlayer)) {
                continue;
            }
            if (bladeBox.overlaps(living.getBoundingBox().expand(0.08D, 0.04D, 0.08D))) {
                targets.add(living);
            }
        }
        return targets;
    }

    // Ported from GameFunXiao FlashModeManager: findLivingEntityCollisionBetween
    private Location findLivingEntityCollisionBetween(Player shooter, Entity projectile, Location from, Location to, double radius, Room room) {
        World world = to.getWorld();
        if (world == null || from.getWorld() == null || !from.getWorld().equals(world)) {
            return null;
        }
        Vector delta = to.toVector().subtract(from.toVector());
        double distance = delta.length();
        int samples = Math.max(1, (int) Math.ceil(distance / 0.20D));
        Vector step = samples == 0 ? new Vector() : delta.multiply(1.0D / samples);
        Location probe = from.clone();
        for (int i = 0; i <= samples; i++) {
            BoundingBox projectileBox = BoundingBox.of(probe, radius, radius, radius);
            for (Entity entity : world.getNearbyEntities(probe, 1.20D, 1.20D, 1.20D)) {
                if (!(entity instanceof LivingEntity living) || entity.getUniqueId().equals(projectile.getUniqueId())) {
                    continue;
                }
                if (shooter != null && entity.getUniqueId().equals(shooter.getUniqueId()) && projectile.getTicksLived() < 4) {
                    continue;
                }
                if (living instanceof Player targetPlayer && shooter != null && !canDamage(room, shooter, targetPlayer)) {
                    continue;
                }
                if (projectileBox.overlaps(living.getBoundingBox().expand(0.08D, 0.08D, 0.08D))) {
                    return probe.clone();
                }
            }
            probe.add(step);
        }
        return null;
    }

    // Ported from GameFunXiao FlashModeManager: findWaveTargets
    private List<LivingEntity> findWaveTargets(World world, Location current, Vector visualForward, double travelled, Player owner, Room room, Set<UUID> hitEntities, boolean[] blockedLanes) {
        List<LivingEntity> targets = new ArrayList<>();
        WaveFrame frame = createWaveFrame(visualForward, travelled);
        for (Entity entity : world.getNearbyEntities(current, BOOMERANG_HALF_WIDTH + 0.8D, WAVE_MAX_VERTICAL + 0.25D, BOOMERANG_HALF_WIDTH + 0.8D)) {
            if (!(entity instanceof LivingEntity living) || (owner != null && living.getUniqueId().equals(owner.getUniqueId())) || hitEntities.contains(living.getUniqueId())) {
                continue;
            }
            if (!(living instanceof Player targetPlayer) || !canWaveDamagePlayer(room, owner, targetPlayer)) {
                continue;
            }
            double minY = living.getBoundingBox().getMinY();
            double maxY = living.getBoundingBox().getMaxY();
            double verticalGap = current.getY() < minY ? minY - current.getY() : Math.max(0.0D, current.getY() - maxY);
            if (verticalGap > WAVE_MAX_VERTICAL) {
                continue;
            }
            Vector relative = living.getBoundingBox().getCenter().setY(current.getY()).subtract(current.toVector());
            double signedLateral = relative.dot(frame.right());
            double lateral = Math.abs(signedLateral);
            double forwardOffset = Math.abs(relative.dot(frame.forward()));
            double lateralLimit = BOOMERANG_HALF_WIDTH - Math.max(0.0D, verticalGap * 0.35D);
            if (lateral <= lateralLimit && forwardOffset <= WAVE_MAX_FORWARD
                    && !isWaveLaneBlocked(blockedLanes, getWaveLaneIndex(signedLateral))) {
                targets.add(living);
            }
        }
        return targets;
    }

    // Ported from GameFunXiao FlashModeManager: finishFlyingSword
    private void finishFlyingSword(Player owner, ItemStack sword, Location location, Vector direction, boolean stoppedByPierce) {
        dropFlyingSwordForPickup(owner, sword, location, direction);
        if (stoppedByPierce && location.getWorld() != null) {
            sound(location.getWorld(), location, Sound.ITEM_TRIDENT_HIT_GROUND, 0.65f, 1.15f);
        }
    }

    // Ported from GameFunXiao FlashModeManager: getDefaultMainHandAttributeAmount
    private double getDefaultMainHandAttributeAmount(Material material, Attribute attribute, double fallback) {
        var modifiers = material.getDefaultAttributeModifiers(EquipmentSlot.HAND).get(attribute);
        if (modifiers == null || modifiers.isEmpty()) {
            return fallback;
        }
        double value = attribute == Attribute.ATTACK_DAMAGE ? 1.0D : attribute == Attribute.ATTACK_SPEED ? 4.0D : fallback;
        double addScalar = 0.0D;
        double multiplyScalar = 1.0D;
        for (AttributeModifier modifier : modifiers) {
            if (modifier.getOperation() == AttributeModifier.Operation.ADD_NUMBER) {
                value += modifier.getAmount();
            } else if (modifier.getOperation() == AttributeModifier.Operation.ADD_SCALAR) {
                addScalar += modifier.getAmount();
            } else if (modifier.getOperation() == AttributeModifier.Operation.MULTIPLY_SCALAR_1) {
                multiplyScalar *= 1.0D + modifier.getAmount();
            }
        }
        if (addScalar != 0.0D) {
            value += value * addScalar;
        }
        value *= multiplyScalar;
        return Math.max(0.1D, value);
    }

    // Ported from GameFunXiao FlashModeManager: getEquivalentSpearMaterial
    private Material getEquivalentSpearMaterial(Material swordType) {
        if (swordType == null || !swordType.name().endsWith("_SWORD")) {
            return null;
        }
        return Material.matchMaterial(swordType.name().replace("_SWORD", "_SPEAR"));
    }

    // Ported from GameFunXiao FlashModeManager: getFallbackMainHandAttackSpeed
    private double getFallbackMainHandAttackSpeed(Material material) {
        if (material == null) {
            return 1.6D;
        }
        String name = material.name();
        if (name.endsWith("_SWORD")) {
            return 1.6D;
        }
        return switch (material) {
            case WOODEN_AXE, STONE_AXE -> 0.8D;
            case IRON_AXE, COPPER_AXE -> 0.9D;
            case GOLDEN_AXE, DIAMOND_AXE, NETHERITE_AXE -> 1.0D;
            default -> 1.6D;
        };
    }

    // Ported from GameFunXiao FlashModeManager: getFlyingSwordEnvironmentSpeedMultiplier
    private double getFlyingSwordEnvironmentSpeedMultiplier(Location location) {
        if (location == null || location.getWorld() == null) {
            return 1.0D;
        }
        Block feet = location.getBlock();
        Block body = location.clone().add(0.0D, 0.35D, 0.0D).getBlock();
        return isFlyingSwordWaterBlock(feet) || isFlyingSwordWaterBlock(body)
                ? FLYING_SWORD_WATER_SPEED_MULTIPLIER : 1.0D;
    }

    // Ported from GameFunXiao FlashModeManager: getStormSpearDamageProfile
    private StormSpearDamageProfile getStormSpearDamageProfile(ItemStack sword) {
        Material spearMaterial = getEquivalentSpearMaterial(sword == null ? null : sword.getType());
        // 修正：风暴矛势的伤害应该是 "矛的基础伤害 + 矛的动能伤害"，然后乘以40%加到剑上
        // 先获取对应矛的基础伤害
        double spearBaseDamage;
        if (spearMaterial != null) {
            // 使用矛的基础伤害
            ItemStack spear = new ItemStack(spearMaterial);
            spearBaseDamage = estimateMainHandAttackDamage(spear);
        } else {
            // 如果没有对应的矛，使用剑的伤害作为fallback
            spearBaseDamage = estimateMainHandAttackDamage(sword);
        }
        KineticWeapon kineticWeapon = spearMaterial == null ? null : new ItemStack(spearMaterial).getData(DataComponentTypes.KINETIC_WEAPON);
        if (kineticWeapon == null || kineticWeapon.damageConditions() == null) {
            return new StormSpearDamageProfile(spearBaseDamage, 0.95D, 4.6D);
        }
        KineticWeapon.Condition damageCondition = kineticWeapon.damageConditions();
        return new StormSpearDamageProfile(spearBaseDamage, kineticWeapon.damageMultiplier(), damageCondition.minRelativeSpeed());
    }

    // Ported from GameFunXiao FlashModeManager: getSwordWaveTravelDamageMultiplier
    private double getSwordWaveTravelDamageMultiplier(double initialMultiplier, double travelledBlocks, double maxDistance) {
        return FlashRules.waveFalloff(initialMultiplier, travelledBlocks, maxDistance);
    }

    // Ported from GameFunXiao FlashModeManager: getWaveCoreParticle
    private Particle getWaveCoreParticle(ItemStack sword) {
        return switch (sword.getType().name()) {
            case "WOODEN_SWORD" -> Particle.CRIT;
            case "STONE_SWORD" -> Particle.SMOKE;
            case "COPPER_SWORD", "IRON_SWORD", "DIAMOND_SWORD" -> Particle.ELECTRIC_SPARK;
            case "NETHERITE_SWORD" -> Particle.SOUL_FIRE_FLAME;
            case "GOLDEN_SWORD" -> Particle.WITCH;
            default -> Particle.SWEEP_ATTACK;
        };
    }

    // Ported from GameFunXiao FlashModeManager: getWaveDamage
    private double getWaveDamage(ItemStack sword) {
        double base = switch (sword.getType().name()) {
            case "WOODEN_SWORD", "GOLDEN_SWORD" -> 4.5D;
            case "STONE_SWORD" -> 5.5D;
            case "COPPER_SWORD" -> 6.0D;
            case "IRON_SWORD" -> 6.5D;
            case "DIAMOND_SWORD" -> 7.5D;
            case "NETHERITE_SWORD" -> 8.5D;
            default -> 5.0D;
        };
        int sharpnessLevel = Math.max(0, sword.getEnchantmentLevel(Enchantment.SHARPNESS));
        if (sharpnessLevel > 0) {
            // 剑气伤害跟随剑本体的锋利等级增长，弩装剑和发射器/投掷器剑气也共用这里。
            base += 0.80D + sharpnessLevel * 1.05D;
        }
        base += sword.getEnchantmentLevel(Enchantment.SMITE) * 0.45D;
        base += sword.getEnchantmentLevel(Enchantment.BANE_OF_ARTHROPODS) * 0.45D;
        return base;
    }

    // Ported from GameFunXiao FlashModeManager: getWaveLaneIndex
    private int getWaveLaneIndex(double lateral) {
        double clamped = Math.max(-BOOMERANG_HALF_WIDTH, Math.min(BOOMERANG_HALF_WIDTH, lateral));
        double normalized = (clamped + BOOMERANG_HALF_WIDTH) / (BOOMERANG_HALF_WIDTH * 2.0D);
        return Math.max(0, Math.min(WAVE_PARTIAL_BLOCK_LANES - 1,
                (int) Math.round(normalized * (WAVE_PARTIAL_BLOCK_LANES - 1))));
    }

    // Ported from GameFunXiao FlashModeManager: getWavePrimaryColor
    private Color getWavePrimaryColor(ItemStack sword) {
        return switch (sword.getType().name()) {
            case "WOODEN_SWORD" -> Color.fromRGB(195, 135, 85);
            case "STONE_SWORD" -> Color.fromRGB(150, 156, 170);
            case "COPPER_SWORD" -> Color.fromRGB(232, 132, 78);
            case "IRON_SWORD" -> Color.fromRGB(224, 230, 244);
            case "DIAMOND_SWORD" -> Color.fromRGB(80, 255, 230);
            case "NETHERITE_SWORD" -> Color.fromRGB(120, 90, 150);
            case "GOLDEN_SWORD" -> Color.fromRGB(255, 224, 94);
            default -> Color.fromRGB(220, 220, 220);
        };
    }

    // Ported from GameFunXiao FlashModeManager: getWaveSecondaryColor
    private Color getWaveSecondaryColor(ItemStack sword) {
        return switch (sword.getType().name()) {
            case "WOODEN_SWORD" -> Color.fromRGB(255, 214, 170);
            case "STONE_SWORD" -> Color.fromRGB(214, 224, 235);
            case "COPPER_SWORD" -> Color.fromRGB(255, 188, 124);
            case "IRON_SWORD" -> Color.fromRGB(170, 215, 255);
            case "DIAMOND_SWORD" -> Color.fromRGB(170, 255, 248);
            case "NETHERITE_SWORD" -> Color.fromRGB(222, 160, 255);
            case "GOLDEN_SWORD" -> Color.fromRGB(255, 244, 170);
            default -> Color.fromRGB(255, 255, 255);
        };
    }

    // Ported from GameFunXiao FlashModeManager: isEmpty
    private boolean isEmpty(ItemStack item) {
        return item == null || item.getType() == Material.AIR || item.getAmount() <= 0;
    }

    // Ported from GameFunXiao FlashModeManager: isFlyingSwordWaterBlock
    private boolean isFlyingSwordWaterBlock(Block block) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        return type == Material.WATER || type == Material.BUBBLE_COLUMN || block.isLiquid();
    }

    // Ported from GameFunXiao FlashModeManager: isWaveLaneBlocked
    private boolean isWaveLaneBlocked(boolean[] blockedLanes, int lane) {
        return blockedLanes != null && lane >= 0 && lane < blockedLanes.length && blockedLanes[lane];
    }

    // Ported from GameFunXiao FlashModeManager: launchCrossbowSwordPayload
    private void launchCrossbowSwordPayload(Player player, Room room, ItemStack sword) {
        Location start = player.getEyeLocation().clone().add(player.getEyeLocation().getDirection().normalize().multiply(0.9D));
        Vector direction = player.getEyeLocation().getDirection().normalize();
        player.getWorld().spawnParticle(Particle.ITEM, start, 18, 0.16, 0.12, 0.16, 0.02, sword);
        player.getWorld().spawnParticle(Particle.ENCHANT, start, 16, 0.18, 0.12, 0.18, 0.02);
        sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_SHOOT, 0.86f, 1.25f);
        sound(player, player.getLocation(), Sound.ITEM_TRIDENT_THROW, 0.7f, 1.38f);
        launchFlyingSwordDisplay(player, room, sword, start, direction, true);
    }

    // Ported from GameFunXiao FlashModeManager: launchFlyingSwordDisplay
    private void launchFlyingSwordDisplay(Player owner, Room room, ItemStack sword, Location start, Vector direction,
                                          boolean crossbowSwordPayload) {
        launchFlyingSwordDisplay(owner, room, sword, start, direction, crossbowSwordPayload, 1.0D);
    }

    // Ported from GameFunXiao FlashModeManager: launchFlyingSwordDisplay
    private void launchFlyingSwordDisplay(Player owner, Room room, ItemStack sword, Location start, Vector direction,
                                          boolean crossbowSwordPayload, double externalDamageMultiplier) {
        World world = start.getWorld();
        if (world == null || sword == null || sword.getType() == Material.AIR) {
            return;
        }
        ItemStack flyingSword = sword.clone();
        flyingSword.setAmount(1);
        Vector forward = direction.clone();
        if (forward.lengthSquared() < 0.0001D) {
            forward = owner != null ? owner.getEyeLocation().getDirection() : new Vector(0.0D, 0.0D, 1.0D);
        }
        forward.normalize();
        final Vector flightForward = forward.clone();
        WaveMotion motion = createWaveMotion(flyingSword);
        double stableDamageMultiplier = 1.0D;
        double stableCrossbowSpeedMultiplier = crossbowSwordPayload
                ? 1.0D : 1.0D;
        double stableCrossbowDistanceMultiplier = crossbowSwordPayload
                ? 1.0D : 1.0D;
        double speedPerTick = Math.max(0.62D, motion.stepDistance() * motion.stepsPerTick() * 1.08D)
                * 1.0D
                * stableCrossbowSpeedMultiplier;
        double maxDistance = motion.maxDistance() * stableCrossbowDistanceMultiplier;
        double safeExternalDamageMultiplier = Math.max(0.0D, externalDamageMultiplier);
        double sourceDamageMultiplier = (crossbowSwordPayload ? CROSSBOW_SWORD_DAMAGE_MULTIPLIER : 1.0D)
                * stableDamageMultiplier * safeExternalDamageMultiplier;
        double sourceExplosionMultiplier = (crossbowSwordPayload ? CROSSBOW_SWORD_EXPLOSION_DAMAGE_MULTIPLIER : 1.0D)
                * stableDamageMultiplier * safeExternalDamageMultiplier;
        double damage = getWaveDamage(flyingSword)
                * SWORD_WAVE_DAMAGE_MULTIPLIER
                * sourceDamageMultiplier
                * 1.0D;
        double launchDamageMultiplier = randomSwordWaveInitialDamageMultiplier();
        int maxPierceHits = Math.max(1, 1 + flyingSword.getEnchantmentLevel(Enchantment.PIERCING));
        int blastLevel = flyingSword.getEnchantmentLevel(Enchantment.BLAST_PROTECTION);
        boolean explosive = isUpgradeApplied(flyingSword) && blastLevel > 0;
        Location displayLocation = start.clone();
        displayLocation.setDirection(flightForward);
        ItemDisplay display = track(owner, world.spawn(displayLocation, ItemDisplay.class, entity -> {
            entity.setItemStack(flyingSword.clone());
            entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.THIRDPERSON_RIGHTHAND);
            entity.setBillboard(org.bukkit.entity.Display.Billboard.FIXED);
            entity.setGravity(false);
            entity.setInvulnerable(true);
            entity.setGlowing(flyingSword.hasItemMeta() && flyingSword.getItemMeta().hasEnchants());
            entity.setTeleportDuration(1);
            entity.setInterpolationDuration(1);
            entity.setViewRange(96.0F);
        }));
        final int effectGeneration = room.generation;
        track(owner, new BukkitRunnable() {
            private final Location current = start.clone();
            private final Set<UUID> hitEntities = new HashSet<>();
            private double travelled;
            private int hitsLeft = maxPierceHits;
            private int age;
            @Override
            public void run() {
                if (!display.isValid() || display.isDead() || room.generation != effectGeneration || !isFlashEffectStillActive(owner, room)) {
                    if (display.isValid()) {
                        display.remove();
                    }
                    cancel();
                    return;
                }
                double environmentSpeed = getFlyingSwordEnvironmentSpeedMultiplier(current);
                double actualSpeedPerTick = Math.max(0.05D, speedPerTick * environmentSpeed);
                int samples = Math.max(1, (int) Math.ceil(actualSpeedPerTick / 0.24D));
                Vector step = flightForward.clone().multiply(actualSpeedPerTick / samples);
                for (int i = 0; i < samples; i++) {
                    Location previous = current.clone();
                    current.add(step);
                    travelled += step.length();
                    Location blockHit = findBlockCollisionBetween(previous, current);
                    if (blockHit != null) {
                        display.remove();
                        if (explosive) {
                            triggerExplosionBurst(owner, room, blockHit.clone().add(0.0D, 0.18D, 0.0D), blastLevel,
                                    (2.4D + blastLevel * 1.8D) * sourceExplosionMultiplier
                                            * getSwordWaveTravelDamageMultiplier(launchDamageMultiplier, travelled, maxDistance),
                                    null, flightForward);
                        }
                        dropFlyingSwordForPickup(owner, flyingSword, blockHit, flightForward);
                        cancel();
                        return;
                    }
                    for (LivingEntity target : findFlyingSwordTargets(world, current, owner, room, display.getUniqueId(), hitEntities)) {
                        hitEntities.add(target.getUniqueId());
                        double hitDamage = applySwordWaveTravelDamage(damage, launchDamageMultiplier, travelled, maxDistance);
                        damageFromWave(target, hitDamage, owner);
                        Location hit = target.getLocation().add(0.0D, Math.min(1.0D, target.getHeight() * 0.55D), 0.0D);
                        world.spawnParticle(Particle.CRIT, hit, 16, 0.18D, 0.18D, 0.18D, 0.05D);
                        world.spawnParticle(Particle.ENCHANTED_HIT, hit, 10, 0.16D, 0.16D, 0.16D, 0.02D);
                        sound(world, hit, Sound.ITEM_TRIDENT_HIT, 0.74f, 1.25f);
                        if (explosive) {
                            triggerExplosionBurst(owner, room, hit, blastLevel,
                                    (1.9D + blastLevel * 1.45D) * sourceExplosionMultiplier
                                            * getSwordWaveTravelDamageMultiplier(launchDamageMultiplier, travelled, maxDistance),
                                    target, flightForward);
                        }
                        hitsLeft--;
                        if (hitsLeft < 0) {
                            finishFlyingSword(owner, flyingSword, current, flightForward, true);
                            display.remove();
                            cancel();
                            return;
                        }
                    }
                    if (travelled >= maxDistance) {
                        finishFlyingSword(owner, flyingSword, current, flightForward, false);
                        display.remove();
                        cancel();
                        return;
                    }
                }
                Location nextDisplay = current.clone();
                nextDisplay.setDirection(flightForward);
                display.teleport(nextDisplay, PlayerTeleportEvent.TeleportCause.PLUGIN);
                if (++age % 2 == 0) {
                    world.spawnParticle(Particle.ENCHANT, current, 2, 0.035D, 0.035D, 0.035D, 0.0D);
                }
                if (age % 4 == 0) {
                    world.spawnParticle(Particle.CRIT, current, 1, 0.025D, 0.025D, 0.025D, 0.0D);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L));
    }

    // Ported from GameFunXiao FlashModeManager: launchSwordWave
    private void launchSwordWave(Player owner, Room room, ItemStack sword) {
        Vector direction = owner.getEyeLocation().getDirection().normalize();
        Location start = owner.getEyeLocation().clone().add(direction.clone().multiply(0.85D));
        launchSwordWave(owner, room, sword, start, direction);
    }

    // Ported from GameFunXiao FlashModeManager: launchSwordWave
    private void launchSwordWave(Player owner, Room room, ItemStack sword, Location start, Vector direction) {
        World world = start.getWorld();
        if (world == null) {
            return;
        }
        Vector waveDirection = direction.clone().normalize();
        Vector collisionForward = createCollisionForward(waveDirection);
        WaveFrame visualFrame = createVisualFrame(waveDirection);
        WaveMotion motion = createWaveMotion(sword);
        double maxDistance = motion.maxDistance();
        double stepDistance = motion.stepDistance() * 1.0D;
        double damage = getWaveDamage(sword)
                * SWORD_WAVE_DAMAGE_MULTIPLIER
                * 1.0D;
        double launchDamageMultiplier = randomSwordWaveInitialDamageMultiplier();
        int basePierce = 1 + Math.max(0, sword.getEnchantmentLevel(Enchantment.PIERCING));
        boolean explosive = isUpgradeApplied(sword) && sword.getEnchantmentLevel(Enchantment.BLAST_PROTECTION) > 0;
        int blastLevel = sword.getEnchantmentLevel(Enchantment.BLAST_PROTECTION);
        Set<UUID> hitEntities = new HashSet<>();
        final int effectGeneration = room.generation;
        track(owner, new BukkitRunnable() {
            double travelled = 0.0D;
            int remainingPierce = basePierce;
            final Location current = start.clone();
            final boolean[] blockedLanes = new boolean[WAVE_PARTIAL_BLOCK_LANES];
            @Override
            public void run() {
                if (room.generation != effectGeneration || !isFlashEffectStillActive(owner, room)) {
                    cancel();
                    return;
                }
                for (int i = 0; i < motion.stepsPerTick(); i++) {
                    if (travelled >= maxDistance || areAllWaveLanesBlocked(blockedLanes)) {
                        cancel();
                        return;
                    }
                    current.add(waveDirection.clone().multiply(stepDistance));
                    travelled += stepDistance;
                    List<Location> newBlockCollisions = markWaveBlockedLanes(current, collisionForward, travelled, blockedLanes);
                    if (!newBlockCollisions.isEmpty()) {
                        Location blockCollision = newBlockCollisions.get(0);
                        spawnPartialWaveBlockParticles(world, blockCollision, sword);
                        if (explosive) {
                            triggerExplosionBurst(owner, room, blockCollision.clone().add(0, 0.2, 0), blastLevel,
                                    (2.4D + blastLevel * 1.8D) * SWORD_WAVE_EXPLOSION_DAMAGE_MULTIPLIER
                                            * getSwordWaveTravelDamageMultiplier(launchDamageMultiplier, travelled, maxDistance),
                                    null, collisionForward);
                        }
                    }
                    if (areAllWaveLanesBlocked(blockedLanes)) {
                        cancel();
                        return;
                    }
                    if (shouldRenderWaveParticleFrame(travelled)) {
                        spawnWaveParticle(world, current, visualFrame, sword, travelled, blockedLanes);
                    }
                    List<LivingEntity> targets = findWaveTargets(world, current, collisionForward, travelled, owner, room, hitEntities, blockedLanes);
                    if (targets.isEmpty()) {
                        continue;
                    }
                    for (LivingEntity living : targets) {
                        hitEntities.add(living.getUniqueId());
                        double hitDamage = applySwordWaveTravelDamage(damage, launchDamageMultiplier, travelled, maxDistance);
                        damageFromWave(living, hitDamage, owner);
                        if (explosive) {
                            triggerExplosionBurst(owner, room, living.getLocation().clone().add(0, 0.55, 0), blastLevel,
                                    (1.9D + blastLevel * 1.5D) * SWORD_WAVE_EXPLOSION_DAMAGE_MULTIPLIER
                                            * getSwordWaveTravelDamageMultiplier(launchDamageMultiplier, travelled, maxDistance),
                                    living, collisionForward);
                        }
                        if (remainingPierce <= 0) {
                            cancel();
                            return;
                        }
                        remainingPierce--;
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 1L));
    }

    // Ported from GameFunXiao FlashModeManager: launchTridentPayload
    private void launchTridentPayload(Player player, Room room, ItemStack tridentItem, double speedMultiplier) {
        Location start = player.getEyeLocation().clone().add(player.getEyeLocation().getDirection().normalize().multiply(0.9D));
        Vector direction = player.getEyeLocation().getDirection().normalize();
        double tridentMultiplier = getTridentProjectileMultiplier(tridentItem);
        if (tridentItem.getEnchantmentLevel(Enchantment.RIPTIDE) > 0) {
            player.setVelocity(direction.clone().multiply(1.55D + tridentItem.getEnchantmentLevel(Enchantment.RIPTIDE) * 0.28D));
            player.getWorld().spawnParticle(Particle.GUST, player.getLocation().add(0, 0.9, 0), 32, 0.35, 0.28, 0.35, 0.08);
            sound(player, player.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, 0.9f, 1.12f);
            sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_SHOOT, 0.65f, 1.25f);
            startRiptideTridentCooldown(player);
            return;
        }
        Trident trident = track(player, player.getWorld().spawn(start, Trident.class, entity -> {
            entity.setShooter(player);
            entity.setVelocity(direction.clone().multiply(2.35D * speedMultiplier * tridentMultiplier));
            entity.setItemStack(tridentItem.clone());
            entity.setWeapon(tridentItem.clone());
            entity.setDamage(8.0D + tridentItem.getEnchantmentLevel(Enchantment.SHARPNESS) * 0.5D);
            entity.setGlint(tridentItem.hasItemMeta() && tridentItem.getItemMeta().hasEnchants());
            entity.setLoyaltyLevel(Math.max(0, tridentItem.getEnchantmentLevel(Enchantment.LOYALTY)));
        }));
        sound(player, player.getLocation(), Sound.ITEM_TRIDENT_THROW, 0.9f, 1.2f);
        if (tridentItem.getEnchantmentLevel(Enchantment.LOYALTY) > 0) {
            schedulePayloadTridentReturn(player, trident, tridentItem);
        }
        sound(player, player.getLocation(), Sound.ITEM_CROSSBOW_SHOOT, 0.65f, 1.25f);
    }

    // Ported from GameFunXiao FlashModeManager: markWaveBlockedLanes
    private List<Location> markWaveBlockedLanes(Location current, Vector visualForward, double travelled, boolean[] blockedLanes) {
        List<Location> newCollisions = new ArrayList<>();
        if (blockedLanes == null || areAllWaveLanesBlocked(blockedLanes)) {
            return newCollisions;
        }
        for (WaveSample sample : buildBoomerangSamples(current, createWaveFrame(visualForward, travelled), travelled)) {
            int lane = sample.lane();
            if (isWaveLaneBlocked(blockedLanes, lane)) {
                continue;
            }
            Block block = sample.location().getBlock();
            if (!block.isPassable()) {
                blockedLanes[lane] = true;
                newCollisions.add(sample.location());
            }
        }
        return newCollisions;
    }

    // Ported from GameFunXiao FlashModeManager: monitorFlashWindCharge
    private void monitorFlashWindCharge(Player player, Room room, WindCharge charge, Vector initialVelocity, boolean simulatedGravity, double maxDistance, boolean launchedByCrossbow) {
        Vector velocity = initialVelocity.clone();
        if (velocity.lengthSquared() < 0.01D) {
            velocity = player.getEyeLocation().getDirection().normalize().multiply(simulatedGravity ? 2.4D : 3.8D);
        }
        Vector startVelocity = velocity.clone();
        final int effectGeneration = room.generation;
        track(player, new BukkitRunnable() {
            private Location last = charge.getLocation().clone();
            private Vector currentVelocity = startVelocity.clone();
            private double travelled;
            private int ticks;
            @Override
            public void run() {
                if (charge == null || !charge.isValid() || charge.isDead()) {
                    cancel();
                    return;
                }
                if (room.generation != effectGeneration || !isFlashEffectStillActive(player, room)) {
                    charge.remove();
                    cancel();
                    return;
                }
                if (simulatedGravity) {
                    currentVelocity.add(new Vector(0.0D, -0.055D, 0.0D));
                }
                Location from = last.clone();
                Location to = charge.getLocation().clone().add(currentVelocity);
                Location blockHit = findBlockCollisionBetween(from, to);
                Location entityHit = findLivingEntityCollisionBetween(player, charge, from, to, 0.46D, room);
                if (blockHit != null || entityHit != null) {
                    Location hit = blockHit != null ? blockHit : entityHit;
                    detonateFlashWindCharge(player, room, charge, hit, currentVelocity, launchedByCrossbow);
                    cancel();
                    return;
                }
                to.setDirection(currentVelocity.clone().normalize());
                charge.teleport(to, PlayerTeleportEvent.TeleportCause.PLUGIN);
                charge.setVelocity(currentVelocity);
                charge.setDirection(currentVelocity.clone().normalize());
                charge.setAcceleration(currentVelocity.clone().normalize().multiply(simulatedGravity ? 0.35D : 0.95D));
                charge.setPower(currentVelocity.clone().normalize().multiply(simulatedGravity ? 0.35D : 0.95D));
                charge.getWorld().spawnParticle(Particle.GUST, to, 2, 0.08D, 0.05D, 0.08D, 0.0D);
                if (ticks % 2 == 0) {
                    charge.getWorld().spawnParticle(Particle.SMALL_GUST, to, 4, 0.12D, 0.07D, 0.12D, 0.01D);
                }
                travelled += from.distance(to);
                last = to.clone();
                if (++ticks > 80 || travelled >= maxDistance) {
                    charge.getWorld().spawnParticle(Particle.GUST, charge.getLocation(), 10, 0.18D, 0.12D, 0.18D, 0.02D);
                    charge.remove();
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L));
    }

    // Ported from GameFunXiao FlashModeManager: randomSwordWaveInitialDamageMultiplier
    private double randomSwordWaveInitialDamageMultiplier() {
        return ThreadLocalRandom.current().nextDouble(
                SWORD_WAVE_INITIAL_DAMAGE_MIN,
                SWORD_WAVE_INITIAL_DAMAGE_MAX + 0.000001D
        );
    }

    // Ported from GameFunXiao FlashModeManager: shouldBreakBlock
    private boolean shouldBreakBlock(Block block, float hardnessCap, float resistanceCap) {
        Material type = block.getType();
        if (block.isEmpty() || block.isLiquid() || block.isPassable()) {
            return false;
        }
        if (type.getHardness() < 0.0F || type.getHardness() > hardnessCap || type.getBlastResistance() > resistanceCap) {
            return false;
        }
        return switch (type) {
            case BEDROCK,
                 BARRIER,
                 COMMAND_BLOCK,
                 CHAIN_COMMAND_BLOCK,
                 REPEATING_COMMAND_BLOCK,
                 STRUCTURE_BLOCK,
                 JIGSAW,
                 END_PORTAL,
                 END_PORTAL_FRAME,
                 END_GATEWAY,
                 NETHER_PORTAL,
                 RESPAWN_ANCHOR,
                 REINFORCED_DEEPSLATE,
                 LIGHT,
                 SPAWNER -> false;
            default -> true;
        };
    }

    // Ported from GameFunXiao FlashModeManager: shouldRenderWaveParticleFrame
    private boolean shouldRenderWaveParticleFrame(double travelled) {
        int frame = (int) Math.floor(travelled / WAVE_PARTICLE_FRAME_SPACING);
        int previousFrame = (int) Math.floor(Math.max(0.0D, travelled - 0.92D) / WAVE_PARTICLE_FRAME_SPACING);
        return frame != previousFrame || travelled <= 0.9D;
    }

    // Ported from GameFunXiao FlashModeManager: spawnPartialWaveBlockParticles
    private void spawnPartialWaveBlockParticles(World world, Location location, ItemStack sword) {
        if (world == null || location == null) {
            return;
        }
        world.spawnParticle(Particle.BLOCK, location, 8, 0.08D, 0.08D, 0.08D, 0.02D, location.getBlock().getBlockData());
        world.spawnParticle(getWaveCoreParticle(sword), location, 4, 0.10D, 0.08D, 0.10D, 0.01D);
        sound(world, location, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.28F, 1.72F);
    }

    // Ported from GameFunXiao FlashModeManager: spawnRoundExplosionParticles
    private void spawnRoundExplosionParticles(World world, Location center, double radius) {
        Particle.DustTransition color = new Particle.DustTransition(Color.fromRGB(255, 232, 128), Color.fromRGB(126, 180, 255), 1.45F);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        world.spawnParticle(Particle.EXPLOSION, center, 4, radius * 0.22D, radius * 0.12D, radius * 0.22D, 0.015D);
        world.spawnParticle(Particle.LARGE_SMOKE, center, 18, radius * 0.46D, radius * 0.24D, radius * 0.46D, 0.032D);
        int shardCount = Math.max(28, (int) Math.ceil(radius * 13.0D));
        for (int i = 0; i < shardCount; i++) {
            double power = random.nextDouble(0.18D, 1.0D);
            double x = (random.nextDouble() - random.nextDouble()) * radius * 1.45D * power;
            double y = (random.nextDouble() - random.nextDouble()) * radius * 0.52D * power + random.nextDouble(-0.08D, 0.26D);
            double z = (random.nextDouble() - random.nextDouble()) * radius * 1.45D * power;
            Location point = center.clone().add(x, y, z);
            if (i % 5 == 0) {
                world.spawnParticle(Particle.EXPLOSION, point, 1, 0.04D, 0.04D, 0.04D, 0.0D);
            }
            world.spawnParticle(Particle.ELECTRIC_SPARK, point, 1, 0.24D, 0.10D, 0.24D, 0.075D);
            world.spawnParticle(Particle.DUST_COLOR_TRANSITION, point, 1, 0.10D, 0.08D, 0.10D, 0.0D, color);
            if (i % 3 == 0) {
                world.spawnParticle(Particle.ENCHANTED_HIT, point, 1, 0.12D, 0.08D, 0.12D, 0.025D);
            }
        }
        int streakCount = Math.max(9, (int) Math.ceil(radius * 3.2D));
        for (int i = 0; i < streakCount; i++) {
            Vector direction = new Vector(
                    random.nextDouble(-1.0D, 1.0D),
                    random.nextDouble(-0.28D, 0.46D),
                    random.nextDouble(-1.0D, 1.0D)
            );
            if (direction.lengthSquared() < 0.0001D) {
                direction = new Vector(1.0D, 0.0D, 0.0D);
            }
            direction.normalize();
            double length = random.nextDouble(radius * 0.34D, radius * 1.55D);
            int samples = random.nextInt(2, 5);
            for (int sample = 1; sample <= samples; sample++) {
                double distance = length * sample / samples;
                Location point = center.clone().add(direction.clone().multiply(distance));
                point.add(random.nextDouble(-0.18D, 0.18D), random.nextDouble(-0.10D, 0.10D), random.nextDouble(-0.18D, 0.18D));
                world.spawnParticle(Particle.ELECTRIC_SPARK, point, 1, 0.08D, 0.05D, 0.08D, 0.045D);
                world.spawnParticle(Particle.DUST_COLOR_TRANSITION, point, 1, 0.05D, 0.04D, 0.05D, 0.0D, color);
            }
        }
        world.spawnParticle(Particle.SMOKE, center, 22, radius * 0.62D, radius * 0.30D, radius * 0.62D, 0.035D);
        world.spawnParticle(Particle.ENCHANTED_HIT, center, 14, radius * 0.52D, radius * 0.24D, radius * 0.52D, 0.03D);
    }

    // Ported from GameFunXiao FlashModeManager: spawnWaveParticle
    private void spawnWaveParticle(World world, Location current, WaveFrame frame, ItemStack sword, double travelled, boolean[] blockedLanes) {
        Particle coreParticle = getWaveCoreParticle(sword);
        Color primaryColor = getWavePrimaryColor(sword);
        Color secondaryColor = getWaveSecondaryColor(sword);
        Particle.DustTransition trailColor = new Particle.DustTransition(primaryColor, secondaryColor, 1.22F);
        boolean centerLaneActive = !isWaveLaneBlocked(blockedLanes, getWaveLaneIndex(0.0D));
        for (WaveSample sample : buildBoomerangSamples(current, frame, travelled)) {
            if (isWaveLaneBlocked(blockedLanes, sample.lane())) {
                continue;
            }
            Location location = sample.location();
            world.spawnParticle(Particle.DUST_COLOR_TRANSITION, location, 1, 0.0, 0.0, 0.0, 0.0, trailColor);
            world.spawnParticle(coreParticle, location, 1, 0.01, 0.01, 0.01, 0.0);
        }
        int particleFrame = (int) Math.floor(travelled / WAVE_PARTICLE_FRAME_SPACING);
        if (centerLaneActive && particleFrame % 4 == 0) {
            world.spawnParticle(Particle.SWEEP_ATTACK, current, 1, 0.0, 0.0, 0.0, 0.0);
        }
        if (centerLaneActive && particleFrame % 3 == 0) {
            world.spawnParticle(Particle.ENCHANTED_HIT, current, 1, 0.04, 0.04, 0.04, 0.0);
        }
        if (sword.getEnchantmentLevel(Enchantment.FIRE_ASPECT) > 0) {
            for (double wing = -BOOMERANG_HALF_WIDTH; wing <= BOOMERANG_HALF_WIDTH; wing += 1.25D) {
                if (isWaveLaneBlocked(blockedLanes, getWaveLaneIndex(wing))) {
                    continue;
                }
                Location flame = current.clone().add(frame.right().clone().multiply(wing * 0.6D)).add(frame.forward().clone().multiply(-0.25D));
                world.spawnParticle(Particle.FLAME, flame, 1, 0.02, 0.02, 0.02, 0.0);
            }
        }
        if (centerLaneActive && sword.getEnchantmentLevel(Enchantment.KNOCKBACK) > 0) {
            world.spawnParticle(Particle.GUST, current, 1, 0.09, 0.06, 0.09, 0.0);
        }
        if (centerLaneActive && sword.getEnchantmentLevel(Enchantment.SHARPNESS) > 0) {
            world.spawnParticle(Particle.ELECTRIC_SPARK, current, 1, 0.12, 0.06, 0.12, 0.01);
            world.spawnParticle(Particle.CRIT, current, 1, 0.10, 0.06, 0.10, 0.01);
        }
    }

    // Ported from GameFunXiao FlashModeManager: spawnWindCharges
    private void spawnWindCharges(Player player, ItemStack bow, boolean crossbow, float force) {
        spawnWindCharges(player, bow, crossbow, force, false);
    }

    // Ported from GameFunXiao FlashModeManager: spawnWindCharges
    private void spawnWindCharges(Player player, ItemStack bow, boolean crossbow, float force, boolean enhanced) {
        int count = enhanced ? 3 : crossbow && bow.getEnchantmentLevel(Enchantment.MULTISHOT) > 0 ? 3 : 1;
        Room room = active(player);
        if (room == null) return;
        double speed = crossbow
                ? Math.min(FLASH_WIND_CHARGE_MANUAL_SPEED_CAP, 0.92D * FLASH_WIND_CHARGE_CROSSBOW_SPEED_MULTIPLIER * getCrossbowProjectileMultiplier(player, bow))
                : Math.max(2.40D, 1.90D + force * 2.70D);
        if (enhanced) {
            speed *= crossbow ? 1.08D : 1.12D;
        }
        double spread = Math.toRadians(10.5D);
        Location base = player.getEyeLocation().clone().add(player.getEyeLocation().getDirection().normalize().multiply(0.72D));
        for (int i = 0; i < count; i++) {
            int offsetIndex = count == 1 ? 0 : i - 1;
            Vector direction = player.getEyeLocation().getDirection().normalize();
            if (offsetIndex != 0) {
                direction.rotateAroundY(spread * offsetIndex).normalize();
            }
            Vector velocity = direction.clone().multiply(speed);
            Vector acceleration = direction.clone().multiply(crossbow ? 1.08D : 0.42D);
            WindCharge charge = track(player, player.getWorld().spawn(base, WindCharge.class, entity -> {
                entity.setShooter(player);
                entity.setGravity(false);
                entity.setNoPhysics(true);
                entity.setVelocity(velocity);
                entity.setDirection(direction);
                entity.setAcceleration(acceleration);
                entity.setPower(acceleration);
                entity.setYield(enhanced ? 1.15F : 1.0F);
                entity.setIsIncendiary(false);
            }));
            Room roomForShot = active(player);
            if (roomForShot != null) shots.put(charge.getUniqueId(), new Shot(player, roomForShot, roomForShot.generation, charge, crossbow));
            monitorFlashWindCharge(player, room, charge, velocity, !crossbow, crossbow ? 110.0D : 78.0D, crossbow);
        }
        player.getWorld().spawnParticle(Particle.GUST, base, 18, 0.22, 0.16, 0.22, 0.02);
        player.getWorld().spawnParticle(Particle.SMALL_GUST, base, 28, 0.28, 0.18, 0.28, 0.03);
        if (enhanced) {
            player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, base, 18, 0.24D, 0.16D, 0.24D, 0.04D);
        }
        sound(player, player.getLocation(), crossbow ? Sound.ITEM_CROSSBOW_SHOOT : Sound.ENTITY_WIND_CHARGE_THROW, 0.95f, crossbow ? 1.55f : 1.05f);
        sound(player, player.getLocation(), Sound.ENTITY_BREEZE_SHOOT, 0.65f, 1.48f);
        if (enhanced) {
            sound(player, player.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.62f, 1.36f);
        }
        if (!crossbow) {
            damageDurableItem(player, bow,
                    enhanced ? BOW_ENHANCED_WIND_CHARGE_DURABILITY_COST : BOW_WIND_CHARGE_DURABILITY_COST,
                    resolveHeldEquipmentSlot(player, bow));
        }
    }

    // Ported from GameFunXiao FlashModeManager: triggerExplosionBurst
    private void triggerExplosionBurst(Player owner, Room room, Location center, int blastLevel, double rawDamage, LivingEntity directTarget, Vector forward) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        double radius = 2.35D + blastLevel * 0.68D;
        spawnRoundExplosionParticles(world, center, radius);
        sound(world, center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.0f, 1.0f);
        sound(world, center, Sound.ENTITY_GENERIC_EXPLODE, 1.05f, 0.92f);
        if (canFlashExplosionBreakBlocks(owner, room)) {
            destroyBlocksAround(center, blastLevel, radius * EXPLOSIVE_SWORD_BLOCK_RADIUS_MULTIPLIER);
        }
        for (Entity nearby : world.getNearbyEntities(center, radius + 0.6D, radius + 0.6D, radius + 0.6D)) {
            if (!(nearby instanceof LivingEntity living) || (owner != null && living.getUniqueId().equals(owner.getUniqueId()))) {
                continue;
            }
            if (!(nearby instanceof Player targetPlayer) || !canWaveDamagePlayer(room, owner, targetPlayer)) {
                continue;
            }
            Location hit = nearby.getLocation().clone().add(0, Math.min(1.0D, living.getHeight() * 0.5D), 0);
            double distance = center.distance(hit);
            if (distance > radius + 0.45D) {
                continue;
            }
            double falloff = Math.max(0.32D, 1.0D - distance / Math.max(0.01D, radius + 0.45D));
            double appliedDamage = directTarget != null && directTarget.getUniqueId().equals(living.getUniqueId())
                    ? rawDamage
                    : rawDamage * 0.72D * falloff;
            damageFromWave(living, armorUpgrades.reduceExplosion(targetPlayer, appliedDamage), owner);
        }
    }
}
