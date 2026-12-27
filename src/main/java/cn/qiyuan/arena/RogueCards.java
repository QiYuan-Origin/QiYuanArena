package cn.qiyuan.arena;

import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

/** Rules belong to the match. Permanent levels, remaining supplies and the current hand belong to one player. */
final class RogueCards {
    enum Pool {
        GEAR("纯装备"), SUPPLIES("装备补给"), FULL("全内容");

        private final String label;
        Pool(String label) { this.label = label; }
        String label() { return label; }
        Pool step(boolean reverse) {
            Pool[] pools = values();
            return pools[Math.floorMod(ordinal() + (reverse ? -1 : 1), pools.length)];
        }
    }

    static final class Growth {
        final RogueLayout layout = new RogueLayout();
        private final Map<String, Integer> levels = new HashMap<>();
        private final Map<Stock, Integer> remaining = new LinkedHashMap<>();
        private List<Card> hand = List.of();

        int level(String id) { return levels.getOrDefault(id, 0); }
        int arrows() { return remaining.getOrDefault(new Stock(Material.ARROW, null), 0); }
        boolean canShoot() { return level("bow") > 0 && arrows() > 0; }
        boolean canIgnite() { return level("fire_aspect-sword") > 0 || canShoot() && level("flame-bow") > 0; }
    }

    /** The next round's active roster, before anyone makes a new choice. */
    record Round(boolean hasTeammate, int enemies, boolean fireThreat) {}

    record Card(String id, Material icon, String name, List<String> lore, List<String> armor) {
        Card { lore = List.copyOf(lore); armor = List.copyOf(armor); }
        Card(String id, Material icon, String name, List<String> lore) { this(id, icon, name, lore, List.of()); }
    }

    private record Gear(String id, int slot) {}
    private record Enchant(String key, List<String> targets, int limit) {
        String id() { return key + "-" + (targets.size() == 1 ? targets.getFirst() : "armor"); }
    }
    // The base potion is part of the identity. An unused speed I cannot become speed II on a later pick.
    record Stock(Material material, PotionType potion) {
        int stackSize() {
            return switch (material) {
                case ENDER_PEARL -> 16;
                case POTION, SPLASH_POTION, TOTEM_OF_UNDYING -> 1;
                default -> 64;
            };
        }
        int stacks(int count) { return Math.ceilDiv(count, stackSize()); }
    }
    private record Supply(String id, Material material, int slot, int limit) {
        int tier(Growth g) { return g.level(id) + (id.equals("arrows") ? g.level("bow") : 0); }
        int count(int amount) { return id.equals("swiftness") ? 1 : amount; }
        Stock stock(int amount) {
            return new Stock(material, switch (id) {
                case "healing" -> PotionType.STRONG_HEALING;
                case "swiftness" -> amount == 2 ? PotionType.STRONG_SWIFTNESS : PotionType.SWIFTNESS;
                case "fireproof" -> PotionType.FIRE_RESISTANCE;
                case "regeneration" -> PotionType.REGENERATION;
                case "poison" -> PotionType.POISON;
                case "weakness" -> PotionType.WEAKNESS;
                case "slowness" -> PotionType.SLOWNESS;
                default -> null;
            });
        }
    }

    private static final List<String> ARMOR = List.of("helmet", "chestplate", "leggings", "boots");
    private static final List<Gear> GEAR = List.of(
            new Gear("weapon-axe", 0), new Gear("sword", 1), new Gear("bow", 2),
            new Gear("helmet", 39), new Gear("chestplate", 38), new Gear("leggings", 37),
            new Gear("boots", 36), new Gear("shield", 40));
    private static final List<Supply> SUPPLIES = List.of(
            new Supply("apples", Material.GOLDEN_APPLE, 3, 64),
            new Supply("healing", Material.SPLASH_POTION, 4, 26),
            new Supply("pearls", Material.ENDER_PEARL, 5, 16),
            new Supply("wind", Material.WIND_CHARGE, 6, 64),
            new Supply("swiftness", Material.POTION, 7, 2),
            new Supply("fireproof", Material.POTION, 8, 1),
            new Supply("arrows", Material.ARROW, 10, 64),
            new Supply("regeneration", Material.POTION, 11, 1),
            new Supply("poison", Material.SPLASH_POTION, 12, 1),
            new Supply("weakness", Material.SPLASH_POTION, 13, 1),
            new Supply("slowness", Material.SPLASH_POTION, 14, 1),
            new Supply("totem", Material.TOTEM_OF_UNDYING, 15, 1));

    private static final Text TEXT = new Text(null);
    private static final Properties NAMES = new Properties();
    private static final YamlConfiguration STOCK;
    static {
        try (var rules = resource("rogue.yml"); var labels = resource("item-names.properties")) {
            STOCK = YamlConfiguration.loadConfiguration(rules);
            NAMES.load(labels);
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static InputStreamReader resource(String file) {
        return new InputStreamReader(Objects.requireNonNull(RogueCards.class.getResourceAsStream("/" + file), file),
                StandardCharsets.UTF_8);
    }

    private final YamlConfiguration rules = new YamlConfiguration();
    private final Map<String, List<Material>> tiers = new LinkedHashMap<>();
    private final Map<String, List<Integer>> amounts = new HashMap<>();
    private final List<Enchant> enchantments = new ArrayList<>();
    private final Map<String, ConfigurationSection> abilities = new LinkedHashMap<>();

    /** Retire obsolete cards and shipped wording without resetting the other routes or labels. */
    static void migrate(ConfigurationSection config) {
        for (String path : List.of("bonus-gear", "cards.bonus-gear", "enchantments.unbreaking",
                "supplies.food", "supplies.snowballs", "supplies.snowball", "supplies.rod",
                "supplies.fishing-rod", "supplies.fishing_rod", "gear.rod", "gear.fishing-rod", "gear.fishing_rod"))
            config.set(path, null);
        Map.of("cards.bow-ammo", "&7每回合同时获得 &f{amount} &7支箭",
                "cards.amount", "每回合 {item} × {amount}",
                "cards.potion", "每回合 {item} {rank} × 1",
                "cards.supply-name", "&6{route} &8· &f{item}",
                "supplies.arrows.name", "箭袋扩容").forEach((key, previous) -> {
                    if (previous.equals(config.getString(key))) config.set(key, STOCK.getString(key));
                });
        if (config.getStringList("cards.supply-lore").equals(List.of("&7当前补给　&f{current}", "&7升级补给　&a{next}")))
            config.set("cards.supply-lore", STOCK.getStringList("cards.supply-lore"));
    }

    RogueCards(ConfigurationSection config) {
        // Copy leaves only: setting a source ConfigurationSection would retain a live reference on reload.
        copy(STOCK);
        if (config != null) copy(config);
        migrate(rules);
        for (var gear : GEAR) {
            String path = "gear." + gear.id + ".tiers";
            List<String> stock = STOCK.getStringList(path);
            List<String> selected = rules.getStringList(path);
            // Keep the route within this slot's compatible materials and always in increasing order.
            var route = stock.stream().filter(selected::contains).toList();
            tiers.put(gear.id, (route.isEmpty() ? stock : route).stream().map(Material::valueOf).toList());
        }
        for (var supply : SUPPLIES) {
            String path = "supplies." + supply.id + ".amounts";
            var values = rules.getIntegerList(path).stream().filter(v -> v > 0 && v <= supply.limit)
                    .distinct().sorted().toList();
            amounts.put(supply.id, values.isEmpty() ? STOCK.getIntegerList(path) : values);
        }
        for (String key : Objects.requireNonNull(STOCK.getConfigurationSection("enchantments")).getKeys(false)) {
            String base = "enchantments." + key + ".";
            int limit = Math.min(STOCK.getInt(base + "max-level"), rules.getInt(base + "max-level"));
            var selected = rules.getStringList(base + "targets");
            var armor = new ArrayList<String>();
            for (String target : STOCK.getStringList(base + "targets")) {
                if (!selected.contains(target) || limit <= 0) continue;
                if (ARMOR.contains(target)) armor.add(target);
                else enchantments.add(new Enchant(key, List.of(target), limit));
            }
            if (!armor.isEmpty()) enchantments.add(new Enchant(key, List.copyOf(armor), limit));
        }
        for (String id : Objects.requireNonNull(STOCK.getConfigurationSection("abilities")).getKeys(false)) {
            var ability = rules.getConfigurationSection("abilities." + id);
            if (ability != null && ability.getBoolean("enabled", true) && usable(id, ability)) abilities.put(id, ability);
        }
    }

    // Zero-value effects are not upgrades. Keep the displayed parameters in sync with Life's ranges.
    private static boolean usable(String id, ConfigurationSection ability) {
        var defaults = Objects.requireNonNull(STOCK.getConfigurationSection("abilities." + id));
        for (String key : defaults.getKeys(false)) {
            if (!(defaults.get(key) instanceof Number)) continue;
            double value = ability.getDouble(key, defaults.getDouble(key));
            if (!Double.isFinite(value) || value < 0) return false;
            switch (key) {
                case "amplifier" -> value = Math.min(255, (int) value);
                case "cooldown", "delay", "seconds", "interval" ->
                        value = Math.round(20 * Math.min(Room.MAX_SECONDS, value)) / 20.0;
                case "hits", "uses", "max-level" -> value = Math.min(1024, (int) value);
                case "arrows" -> value = Math.min(64, (int) value);
                case "threshold" -> { if (id.equals("last-stand")) value = Math.min(1, value); }
                default -> { }
            }
            if (value == 0 && !key.equals("amplifier") && !key.equals("cooldown") && !key.equals("delay")) return false;
            ability.set(key, value);
        }
        return true;
    }

    private void copy(ConfigurationSection source) {
        source.getValues(true).forEach((key, value) -> {
            if (!(value instanceof ConfigurationSection)) rules.set(key, value instanceof List<?> list ? List.copyOf(list) : value);
        });
    }

    ConfigurationSection config() { return rules; }
    int seconds() { return Math.clamp(rules.getInt("selection-seconds", 15), 1, 3600); }

    private Material equipped(Growth growth, String id) {
        int level = growth.level(id);
        if (level > 0) return tiers.get(id).get(level - 1);
        return id.equals("weapon-axe") ? Material.WOODEN_AXE : null;
    }

    private int amount(String id, int level) {
        return level == 0 ? 0 : amounts.get(id).get(level - 1);
    }

    private int bundle(Supply supply, Growth g) {
        return amount(supply.id, Math.min(supply.tier(g) + 1, amounts.get(supply.id).size()));
    }

    // Reserve slots 0..2 for permanent weapons, even before all of them are unlocked.
    private static boolean fits(Growth g, Stock stock, int count) {
        int used = stock.stacks(g.remaining.getOrDefault(stock, 0) + count);
        for (var entry : g.remaining.entrySet())
            if (!entry.getKey().equals(stock)) used += entry.getKey().stacks(entry.getValue());
        return used <= 33;
    }

    /** One guaranteed weapon/armour offer, then sample the rest without replacement. */
    List<Card> draw(Growth growth, Pool pool, Round round, RandomGenerator rng) {
        if (!growth.hand.isEmpty()) return growth.hand;
        // Only render the three selected cards, even when an entire team draws on the same tick.
        var candidates = new ArrayList<Supplier<Card>>();
        var priority = new ArrayList<Supplier<Card>>();
        var armor = new ArrayList<String>();
        for (var gear : GEAR) {
            if (gear.id.equals("bow") && (pool == Pool.GEAR
                    || !fits(growth, new Stock(Material.ARROW, null), amount("arrows", 1)))) continue;
            int level = growth.level(gear.id);
            if (level >= tiers.get(gear.id).size()) continue;
            if (ARMOR.contains(gear.id)) {
                armor.add(gear.id);
                continue;
            }
            Supplier<Card> card = () -> gearCard(gear.id, equipped(growth, gear.id), tiers.get(gear.id).get(level));
            candidates.add(card);
            if (!gear.id.equals("shield") && !gear.id.equals("bow")) priority.add(card);
        }
        // Pair the remaining routes, not the chosen route plus an invisible reward. Only a shortened
        // owner-defined route can leave one piece on its own. Never offer it alone while a pair exists.
        for (int i = 0; i + 1 < armor.size() || i == 0 && armor.size() == 1; i += 2) {
            var pair = List.copyOf(armor.subList(i, Math.min(i + 2, armor.size())));
            Supplier<Card> card = () -> armorCard(growth, pair);
            candidates.add(card);
            priority.add(card);
        }
        for (var enchant : enchantments) {
            int level = growth.level(enchant.id());
            if (level >= enchant.limit || enchant.targets.contains("bow") && (pool == Pool.GEAR || !growth.canShoot())
                    || enchant.targets.stream().noneMatch(id -> equipped(growth, id) != null)) continue;
            candidates.add(() -> enchantCard(enchant, growth, level));
        }
        if (pool != Pool.GEAR) for (var supply : SUPPLIES) {
            int tier = supply.tier(growth);
            if (supply.id.equals("arrows") && growth.level("bow") == 0) continue;
            if (supply.id.equals("fireproof") && !round.fireThreat()) continue;
            int amount = bundle(supply, growth);
            var stock = supply.stock(amount);
            int remaining = growth.remaining.getOrDefault(stock, 0);
            // When the last batch has been used it may be drawn again. It still costs a selection.
            if (tier >= amounts.get(supply.id).size() && remaining > 0 || !fits(growth, stock, supply.count(amount)))
                continue;
            candidates.add(() -> supplyCard(supply, amount, remaining));
        }
        if (pool == Pool.FULL) abilities.forEach((id, ability) -> {
            int level = growth.level(id);
            boolean stacking = id.equals("toughness") || id.equals("agility");
            if (level >= (stacking ? ability.getInt("max-level", 3) : 1)) return;
            boolean unlocked = switch (id) {
                case "parry" -> growth.level("shield") > 0;
                case "archer" -> growth.canShoot();
                // An existing archer can replenish a single arrow with a hit. The new card cannot
                // assume that a player will also receive an arrow supply in this hand.
                case "precision" -> growth.canShoot() && (growth.level("archer") > 0
                        || growth.arrows() >= ability.getInt("hits", 2));
                case "revenge" -> round.hasTeammate();
                case "bloodlust" -> round.enemies() > 1;
                default -> true;
            };
            if (unlocked) candidates.add(() -> abilityCard(id, ability, level + 1));
        });

        var hand = new ArrayList<Card>(3);
        if (!priority.isEmpty()) {
            var guaranteed = priority.get(rng.nextInt(priority.size()));
            candidates.remove(guaranteed);
            hand.add(guaranteed.get());
        }
        while (hand.size() < 3 && !candidates.isEmpty()) hand.add(candidates.remove(rng.nextInt(candidates.size())).get());
        hand.replaceAll(card -> {
            var lore = new ArrayList<>(card.lore());
            lore.add("");
            lore.add(rules.getString("cards.select", ""));
            return new Card(card.id(), card.icon(), card.name(), lore, card.armor());
        });
        Collections.shuffle(hand, rng);
        growth.hand = List.copyOf(hand);
        return growth.hand;
    }

    void apply(Growth growth, Card card) {
        // Identity matters: an earlier round, a different player or a double click cannot grant another upgrade.
        if (growth.hand.stream().noneMatch(offered -> offered == card)) return;
        growth.hand = List.of();
        for (var supply : SUPPLIES) {
            if (!supply.id.equals(card.id) && !(card.id.equals("bow") && supply.id.equals("arrows"))) continue;
            int amount = bundle(supply, growth);
            growth.remaining.merge(supply.stock(amount), supply.count(amount), Integer::sum);
            break;
        }
        growth.levels.merge(card.id, 1, Integer::sum);
        for (String target : card.armor) growth.levels.merge(target, 1, Integer::sum);
    }

    /** Read the entire combat inventory before it is cleared, regardless of rearrangement or offhand use. */
    void capture(Growth growth, ItemStack[] contents) {
        var actual = new HashMap<Stock, Integer>();
        for (var item : contents) {
            if (item == null || item.isEmpty()) continue;
            Material type = item.getType();
            PotionType potion = (type == Material.POTION || type == Material.SPLASH_POTION)
                    && item.getItemMeta() instanceof PotionMeta meta ? meta.getBasePotionType() : null;
            actual.merge(new Stock(type, potion), item.getAmount(), Integer::sum);
        }
        capture(growth, actual);
    }

    void capture(Growth growth, Map<Stock, Integer> actual) {
        // Never import lobby items, empty bottles or a different player's rewards. Archery is the
        // only ability that can legitimately give its owner more supplies during combat.
        growth.remaining.replaceAll((stock, issued) -> Math.clamp(actual.getOrDefault(stock, 0), 0, issued));
        growth.remaining.values().removeIf(count -> count == 0);
        if (growth.level("archer") > 0) {
            var arrows = new Stock(Material.ARROW, null);
            int count = Math.min(33 * 64, actual.getOrDefault(arrows, 0));
            while (count > growth.arrows() && !fits(growth, arrows, count - growth.arrows())) count -= 64;
            if (count > growth.arrows()) growth.remaining.put(arrows, count);
        }
    }

    /** Rebuild equipment from levels, but consumables only from actual unspent stock. */
    List<KitItems.Spec> specs(Growth growth) {
        var items = new ArrayList<KitItems.Spec>();
        for (var gear : GEAR) {
            var material = equipped(growth, gear.id);
            if (material == null) continue;
            var enchants = new LinkedHashMap<String, Integer>();
            for (var enchant : enchantments) {
                if (!enchant.targets.contains(gear.id)) continue;
                int level = growth.level(enchant.id());
                if (level > 0) enchants.put(enchant.key, level);
            }
            items.add(KitItems.parse(Map.of("material", material.name(), "enchantments", enchants), gear.slot));
        }
        // Place each first stack at its preferred slot, then fit spare bottles/stacks into empty slots.
        boolean[] used = new boolean[36];
        var extras = new LinkedHashMap<Stock, Integer>();
        for (var supply : SUPPLIES) {
            for (int amount : amounts.get(supply.id)) {
                Stock stock = supply.stock(amount);
                int count = growth.remaining.getOrDefault(stock, 0);
                if (count == 0) continue;
                if (!used[supply.slot]) {
                    items.add(stack(stock, count, supply.slot));
                    used[supply.slot] = true;
                    count -= stock.stackSize();
                }
                if (count > 0) extras.put(stock, count);
                if (!supply.id.equals("swiftness")) break;
            }
        }
        int slot = 35;
        for (var entry : extras.entrySet()) {
            var stock = entry.getKey();
            for (int count = entry.getValue(); count > 0; count -= stock.stackSize()) {
                while (used[slot]) slot--;
                items.add(stack(stock, count, slot--));
            }
        }
        return List.copyOf(items);
    }

    private static KitItems.Spec stack(Stock stock, int count, int slot) {
        var item = new HashMap<String, Object>();
        item.put("material", stock.material.name());
        item.put("amount", Math.min(count, stock.stackSize()));
        if (stock.potion != null) item.put("potion", stock.potion.name());
        return KitItems.parse(item, slot);
    }

    ItemStack[] equipment(Growth growth) {
        var items = new ItemStack[41];
        for (var spec : specs(growth)) items[spec.slot()] = spec.create();
        return items;
    }

    private Card gearCard(String id, Material current, Material next) {
        var values = Map.of("route", rules.getString("gear." + id + ".name", ""),
                "current", current == null ? empty() : itemName(current), "next", itemName(next),
                "amount", Integer.toString(amount("arrows", 1)));
        var lore = new ArrayList<>(rules.getStringList("cards.gear-lore"));
        if (current != null) lore.add(rules.getString("cards.keep-enchants", ""));
        if (id.equals("bow")) lore.add(rules.getString("cards.bow-ammo", ""));
        return card(id, next, "gear", lore, values);
    }

    private Card armorCard(Growth growth, List<String> pair) {
        String first = pair.getFirst();
        Material next = tiers.get(first).get(growth.level(first));
        if (pair.size() == 1) return gearCard(first, equipped(growth, first), next);
        var upgrades = new ArrayList<String>();
        var lore = new ArrayList<String>();
        for (String id : pair) {
            Material current = equipped(growth, id);
            String upgrade = itemName(tiers.get(id).get(growth.level(id)));
            upgrades.add(upgrade);
            lore.add(TEXT.fill(rules.getString("cards.armor-step", ""), Map.of(
                    "current", current == null ? empty() : itemName(current), "next", upgrade)));
        }
        lore.add(rules.getString("cards.keep-enchants", ""));
        String name = TEXT.fill(rules.getString("cards.armor-name", ""),
                Map.of("first", upgrades.getFirst(), "second", upgrades.getLast()));
        return new Card("armor-" + String.join("-", pair), next, name, lore, pair);
    }

    private Card enchantCard(Enchant enchant, Growth growth, int level) {
        String name = rules.getString("enchantments." + enchant.key + ".name", "");
        String item = enchant.targets.size() == 1 ? itemName(equipped(growth, enchant.targets.getFirst()))
                : enchant.targets.size() == ARMOR.size() ? rules.getString("cards.all-armor", "")
                : String.join("、", enchant.targets.stream().map(id -> rules.getString("gear." + id + ".name", "")).toList());
        return card(enchant.id(), Material.ENCHANTED_BOOK, "enchant", rules.getStringList("cards.enchant-lore"),
                Map.of("item", item, "enchant", name, "rank", rank(level + 1),
                        "current", level == 0 ? empty() : name + " " + rank(level),
                        "next", name + " " + rank(level + 1)));
    }

    private Card supplyCard(Supply supply, int amount, int remaining) {
        String path = "supplies." + supply.id + ".";
        String name = rules.getString(path + "item", itemName(supply.material));
        String template = supply.id.equals("swiftness") ? "cards.potion" : "cards.amount";
        String batch = TEXT.fill(rules.getString(template, ""), Map.of("item", name, "amount", amount, "rank", rank(amount)));
        return card(supply.id, supply.material, "supply", rules.getStringList("cards.supply-lore"),
                Map.of("route", rules.getString(path + "name", ""), "item", name, "current", remaining, "next", batch,
                        "amount", supply.count(amount), "total", remaining + supply.count(amount)));
    }

    private Card abilityCard(String id, ConfigurationSection ability, int level) {
        var values = new HashMap<String, Object>();
        ability.getValues(false).forEach((key, value) -> {
            if (value instanceof Number number) values.put(key, decimal(number.doubleValue(), 1));
        });
        values.put("name", ability.getString("name", ""));
        values.put("level", level);
        values.put("effect-level", rank(ability.getInt("amplifier") + 1));
        values.put("threshold-percent", decimal(ability.getDouble("threshold"), 100));
        values.put("speed-percent", decimal(ability.getDouble("speed"), 100));
        values.put("total-speed", decimal(ability.getDouble("speed"), 100L * level));
        values.put("total-health", decimal(ability.getDouble("health"), level));
        Material icon;
        try {
            icon = Material.valueOf(ability.getString("icon", "ENCHANTED_BOOK"));
        } catch (IllegalArgumentException invalid) {
            icon = Material.ENCHANTED_BOOK;
        }
        return card(id, icon, "ability", ability.getStringList("lore"), values);
    }

    private Card card(String id, Material icon, String kind, List<String> lines, Map<String, ?> values) {
        String name = TEXT.fill(rules.getString("cards." + kind + "-name", ""), values);
        var lore = new ArrayList<String>();
        for (String line : lines) lore.add(TEXT.fill(line, values));
        return new Card(id, icon, name, lore);
    }

    private String empty() { return rules.getString("cards.empty", "无"); }
    private static String itemName(Material material) { return NAMES.getProperty(material.name(), material.name()); }
    private static String decimal(double number, long factor) {
        return BigDecimal.valueOf(number).multiply(BigDecimal.valueOf(factor)).stripTrailingZeros().toPlainString();
    }
    private static String rank(int value) {
        return switch (value) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> Integer.toString(value);
        };
    }
}
