package cn.qiyuan.arena;

import cn.qiyuan.arena.RogueCards.Card;
import cn.qiyuan.arena.RogueCards.Growth;
import cn.qiyuan.arena.RogueCards.Pool;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.potion.PotionType;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RogueCardsTest {
    private static final RogueCards.Round DUEL = new RogueCards.Round(false, 1, false);
    private static final RogueCards.Round FIRE_DUEL = new RogueCards.Round(false, 1, true);
    private static final RogueCards.Round TEAMS = new RogueCards.Round(true, 2, true);
    private static final Set<String> ARMOUR = Set.of("helmet", "chestplate", "leggings", "boots");
    private static final Set<String> ABILITIES = Set.of("bloodlust", "combo", "parry", "last-stand", "toughness",
            "agility", "archer", "axe", "recovery", "barrier", "precision", "revenge");
    private static final Set<String> SUPPLIES = Set.of("apples", "healing", "arrows", "wind", "pearls",
            "swiftness", "fireproof", "regeneration", "totem", "poison", "slowness", "weakness");

    @Test void onlyWoodenAxeInitiallyAndPoolSelectionWraps() throws Exception {
        var cards = new RogueCards(ConfigTest.resource("rogue.yml"));
        assertEquals(15, cards.seconds());
        var result = cards.specs(new Growth());
        assertEquals(1, result.size());
        assertEquals(0, result.getFirst().slot());
        assertEquals(Material.WOODEN_AXE, result.getFirst().material());
        assertEquals(1, result.getFirst().amount());
        assertTrue(result.getFirst().enchantments().isEmpty());
        assertEquals(Pool.FULL, Pool.GEAR.step(true));
        assertEquals(Pool.GEAR, Pool.FULL.step(false));
        assertEquals(Pool.SUPPLIES, Pool.GEAR.step(false));
        assertEquals("装备补给", Pool.SUPPLIES.label());
    }

    @Test void onlyTheSelectedUpgradeIsGrantedEvenWithTheOldBonusFlag() throws Exception {
        var rules = ConfigTest.resource("rogue.yml");
        rules.set("bonus-gear", true);
        var cards = new RogueCards(rules);
        var routes = List.of("weapon-axe", "sword", "helmet", "chestplate", "leggings", "boots", "bow", "shield");
        for (var pool : Pool.values()) for (int seed = 0; seed < 24; seed++) {
            var g = new Growth();
            var rng = new Random(seed);
            var earned = new java.util.HashMap<String, Integer>();
            for (int round = 1; round <= 16; round++) {
                var hand = cards.draw(g, pool, seed % 2 == 0 ? TEAMS : DUEL, rng);
                assertSame(hand, cards.draw(g, pool, seed % 2 == 0 ? TEAMS : DUEL, rng));
                assertEquals(3, hand.size());
                assertTrue(hand.stream().anyMatch(c -> !c.armor().isEmpty()
                        || Set.of("weapon-axe", "sword").contains(c.id())));
                var pick = hand.get(rng.nextInt(3));
                assertTrue(pick.lore().stream().noneMatch(line -> line.contains("额外强化")));
                if (!pick.armor().isEmpty()) {
                    assertEquals(2, pick.armor().size());
                    assertTrue(ARMOUR.containsAll(pick.armor()));
                    assertTrue(pick.name().contains("＋"));
                    assertEquals(2, pick.lore().stream().filter(line -> line.contains("→")).count());
                }
                cards.apply(g, pick);
                cards.apply(g, pick);
                for (var other : hand) cards.apply(g, other);
                earned.merge(pick.id(), 1, Integer::sum);
                for (var piece : pick.armor()) earned.merge(piece, 1, Integer::sum);
                for (var id : routes) assertEquals(earned.getOrDefault(id, 0), g.level(id), id);
                earned.forEach((id, level) -> assertEquals(level.intValue(), g.level(id), id));
                assertEquals(round, earned.entrySet().stream().filter(e -> !ARMOUR.contains(e.getKey()))
                        .mapToInt(Map.Entry::getValue).sum());
            }
        }
    }

    @Test void migrateOnlyOldDefaultsAndPreserveCustomTiersAndLabels() throws Exception {
        var old = new org.bukkit.configuration.file.YamlConfiguration();
        old.set("config_version", 2);
        old.set("selection-seconds", 11);
        old.set("bonus-gear", true);
        old.set("cards.bonus-gear", "旧奖励");
        old.set("cards.bow-ammo", "&7每回合同时获得 &f{amount} &7支箭");
        old.set("cards.amount", "每回合 {item} × {amount}");
        old.set("cards.potion", "{item} {rank} 自定义");
        old.set("cards.supply-lore", List.of("&7当前补给　&f{current}", "&7升级补给　&a{next}"));
        old.set("gear.helmet.tiers", List.of("IRON_HELMET"));
        var stock = ConfigTest.resource("rogue.yml");
        FilesConfig.merge(old, stock);
        assertEquals(4, old.getInt("config_version"));
        assertFalse(old.contains("bonus-gear"));
        assertFalse(old.contains("cards.bonus-gear"));
        assertEquals(11, old.getInt("selection-seconds"));
        assertEquals(List.of("IRON_HELMET"), old.getStringList("gear.helmet.tiers"));
        assertEquals(stock.getString("cards.bow-ammo"), old.getString("cards.bow-ammo"));
        assertEquals(stock.getString("cards.amount"), old.getString("cards.amount"));
        assertEquals(stock.getStringList("cards.supply-lore"), old.getStringList("cards.supply-lore"));
        assertEquals("{item} {rank} 自定义", old.getString("cards.potion"));
        assertTrue(old.contains("supplies.totem"));
    }

    @Test void retiredCardsStayOutOfOldConfigurationsAllPoolsAndIssuedKits() throws Exception {
        var rules = ConfigTest.resource("rogue.yml");
        var retired = List.of("enchantments.unbreaking", "supplies.snowballs", "supplies.food",
                "gear.fishing-rod", "supplies.fishing_rod", "supplies.rod");
        for (String path : retired) {
            assertFalse(rules.contains(path));
            rules.set(path + ".name", "旧版");
        }
        rules.set("config_version", 3);
        rules.set("enchantments.unbreaking.max-level", 3);
        rules.set("enchantments.unbreaking.targets", List.of("helmet", "shield"));
        rules.set("supplies.snowballs.amounts", List.of(16));
        rules.set("supplies.food.amounts", List.of(8));
        rules.set("gear.fishing-rod.tiers", List.of("FISHING_ROD"));
        rules.set("gear.bow.tiers", List.of("FISHING_ROD"));
        rules.set("supplies.apples.amounts", List.of(2, 6));
        rules.set("supplies.apples.name", "自定义苹果");
        var cards = new RogueCards(rules);
        FilesConfig.merge(rules, ConfigTest.resource("rogue.yml"));
        FilesConfig.merge(rules, ConfigTest.resource("rogue.yml"));
        assertEquals(4, rules.getInt("config_version"));
        for (String path : retired) {
            assertFalse(rules.contains(path), path);
            assertFalse(cards.config().contains(path), path);
        }
        assertEquals(List.of(2, 6), rules.getIntegerList("supplies.apples.amounts"));
        assertEquals("自定义苹果", rules.getString("supplies.apples.name"));
        var blocked = Set.of(Material.FISHING_ROD, Material.COOKED_BEEF, Material.SNOWBALL);
        for (var pool : Pool.values()) {
            var g = new Growth();
            var random = new Random(123);
            for (int turn = 0; turn < 160; turn++) {
                var hand = cards.draw(g, pool, DUEL, random);
                if (hand.isEmpty()) break;
                for (var card : hand) {
                    assertFalse(blocked.contains(card.icon()), card.id());
                    assertFalse(card.id().startsWith("unbreaking-"));
                    assertFalse(Set.of("fireproof", "bloodlust", "revenge").contains(card.id()));
                }
                cards.apply(g, hand.getFirst());
            }
            assertTrue(cards.draw(g, pool, DUEL, random).isEmpty());
            for (var spec : cards.specs(g)) {
                assertFalse(blocked.contains(spec.material()));
                assertFalse(spec.enchantments().containsKey(NamespacedKey.minecraft("unbreaking")));
            }
        }
    }

    @Test void emptyQuiverBlocksBowUpgradesUntilAnArrowBatchIsActuallyChosen() throws Exception {
        var config = ConfigTest.resource("rogue.yml");
        config.set("supplies.arrows.amounts", List.of(1, 2));
        var cards = new RogueCards(config);
        var arrow = new RogueCards.Stock(Material.ARROW, null);
        for (var pool : List.of(Pool.SUPPLIES, Pool.FULL)) {
            var g = new Growth();
            var rng = new Random(816);
            for (int i = 0; i < 160; i++) {
                var hand = cards.draw(g, pool, DUEL, rng);
                assertFalse(hand.isEmpty());
                if (g.level("bow") == 0) {
                    var picked = hand.stream().filter(c -> c.id().equals("bow")).findFirst().orElse(hand.getFirst());
                    cards.apply(g, picked);
                    if (picked.id().equals("bow")) {
                        assertEquals(1, g.arrows());
                        cards.capture(g, Map.of());
                    }
                    continue;
                }
                assertEquals(0, g.arrows());
                assertTrue(hand.stream().noneMatch(c -> c.id().endsWith("-bow")
                        || c.id().equals("archer") || c.id().equals("precision")));
                var other = hand.stream().filter(c -> !c.id().equals("arrows")).findFirst();
                if (other.isPresent()) {
                    cards.apply(g, other.get());
                    continue;
                }
                assertEquals(1, hand.size());
                assertEquals("arrows", hand.getFirst().id());
                cards.apply(g, hand.getFirst());
                break;
            }
            assertEquals(2, g.arrows());
            cards.capture(g, Map.of(arrow, 1));
            assertTrue(g.canShoot());
            var seen = new HashSet<String>();
            // Capture also emptied the other supplies, so their final batches are eligible once more.
            for (int i = 0; i < 80; i++) {
                var hand = cards.draw(g, pool, DUEL, rng);
                if (hand.isEmpty()) break;
                if (g.level("archer") == 0) assertTrue(hand.stream().noneMatch(c -> c.id().equals("precision")));
                var chosen = hand.stream().filter(c -> !c.id().equals("archer")).findFirst().orElse(hand.getFirst());
                seen.add(chosen.id());
                cards.apply(g, chosen);
            }
            assertTrue(cards.draw(g, pool, DUEL, rng).isEmpty());
            assertTrue(seen.containsAll(Set.of("power-bow", "punch-bow", "flame-bow")), seen::toString);
            if (pool == Pool.FULL) assertTrue(seen.containsAll(Set.of("archer", "precision")));
            assertEquals(1, g.arrows());
        }
    }

    @Test void theSameHandSurvivesReopenAndOnlyOneOriginalCardCanBeApplied() {
        var cards = new RogueCards(null);
        var first = new Growth();
        var second = new Growth();
        var hand = cards.draw(first, Pool.GEAR, DUEL, new Random(42));
        assertSame(hand, cards.draw(first, Pool.GEAR, DUEL, new Random(19)));
        assertEquals(hand, cards.draw(second, Pool.GEAR, DUEL, new Random(42)));
        assertThrows(UnsupportedOperationException.class, hand::clear);
        var selected = hand.getFirst();
        cards.apply(second, selected);
        assertEquals(0, second.level(selected.id()));
        cards.apply(first, selected);
        cards.apply(first, selected);
        cards.apply(first, hand.getLast());
        assertEquals(1, first.level(selected.id()));
        assertEquals(0, first.level(hand.getLast().id()));
        var next = cards.draw(first, Pool.GEAR, DUEL, new Random(42));
        cards.apply(first, selected);
        assertSame(next, cards.draw(first, Pool.GEAR, DUEL, new Random(42)));
        assertEquals(1, first.level(selected.id()));
    }

    @Test void everyPoolCanProgressToItsActualCapsWithoutLockedCardsOrPlaceholderLeaks() {
        var cards = new RogueCards(null);
        for (Pool pool : Pool.values()) {
            var g = new Growth();
            var rng = new Random(476 + pool.ordinal());
            var seen = new HashSet<String>();
            int turns = 0;
            while (true) {
                var hand = cards.draw(g, pool, TEAMS, rng);
                if (hand.isEmpty()) break;
                assertTrue(++turns < 160, "Each upgrade must have a finite cap");
                if (turns <= 17) assertEquals(3, hand.size());
                assertEquals(hand.size(), hand.stream().map(Card::id).distinct().count());
                if (g.level("weapon-axe") < 4 || g.level("sword") < 5 || ARMOUR.stream().anyMatch(id -> g.level(id) < 5)) {
                    assertTrue(hand.stream().map(Card::id).anyMatch(id ->
                            id.startsWith("armor-") || id.equals("weapon-axe") || id.equals("sword")));
                }
                for (var card : hand) {
                    String id = card.id();
                    String visible = card.name() + String.join("", card.lore());
                    assertFalse(visible.contains("{") || visible.contains("}"), visible);
                    assertFalse(card.name().isBlank());
                    assertTrue(card.lore().getLast().contains("点击选择"));
                    if (pool == Pool.GEAR) {
                        assertFalse(SUPPLIES.contains(id) || id.endsWith("bow"));
                    }
                    if (pool != Pool.FULL) assertFalse(ABILITIES.contains(id));
                    if (g.level("bow") == 0) {
                        assertFalse(id.endsWith("-bow") || Set.of("precision", "archer", "arrows").contains(id));
                    }
                    if (g.level("shield") == 0) assertFalse(id.equals("parry") || id.endsWith("-shield"));
                    if (g.level("sword") == 0) assertFalse(id.endsWith("-sword"));
                    if (!id.startsWith("armor-"))
                        for (String armour : ARMOUR) if (g.level(armour) == 0) assertFalse(id.endsWith("-" + armour));
                    if (id.endsWith("-armor")) assertTrue(ARMOUR.stream().anyMatch(part -> g.level(part) > 0));
                    if (SUPPLIES.contains(id)) assertFalse(visible.contains("每回合"));
                    seen.add(id);
                }
                var pick = hand.getFirst();
                int before = g.level(pick.id());
                cards.apply(g, pick);
                assertEquals(before + 1, g.level(pick.id()));
            }
            assertEquals(4, g.level("weapon-axe"));
            assertEquals(5, g.level("sword"));
            assertEquals(5, g.level("sharpness-weapon-axe"));
            assertEquals(5, g.level("sharpness-sword"));
            assertEquals(2, g.level("fire_aspect-sword"));
            assertEquals(2, g.level("knockback-sword"));
            assertEquals(4, g.level("feather_falling-boots"));
            assertEquals(0, g.level("unbreaking-shield"));
            for (String id : ARMOUR) assertEquals(5, g.level(id));
            assertEquals(4, g.level("protection-armor"));
            assertEquals(0, g.level("unbreaking-armor"));
            if (pool != Pool.GEAR) {
                assertTrue(seen.containsAll(SUPPLIES));
                assertEquals(5, g.level("power-bow"));
                assertEquals(2, g.level("punch-bow"));
                assertEquals(1, g.level("flame-bow"));
            }
            if (pool == Pool.FULL) {
                assertTrue(seen.containsAll(ABILITIES));
                for (String id : ABILITIES) assertEquals(Set.of("toughness", "agility").contains(id) ? 3 : 1, g.level(id));
            }
        }
    }

    @Test void upgradesKeepEnchantsAndOnlyUnspentItemsSurviveTheRound() {
        var cards = new RogueCards(null);
        var g = new Growth();
        var rng = new Random(446);
        boolean axeUpgradedAfterEnchant = false;
        while (true) {
            var hand = cards.draw(g, Pool.SUPPLIES, FIRE_DUEL, rng);
            if (hand.isEmpty()) break;
            var pick = hand.stream().filter(card -> card.id().equals("sharpness-weapon-axe"))
                    .findFirst().orElseGet(() -> hand.stream().filter(c -> !c.id().equals("weapon-axe")).findFirst().orElse(hand.getFirst()));
            int previousSharpness = g.level("sharpness-weapon-axe");
            cards.apply(g, pick);
            if (pick.id().equals("weapon-axe") && previousSharpness > 0) {
                axeUpgradedAfterEnchant = true;
                assertEquals(previousSharpness, bySlot(cards, g).get(0).enchantments().get(NamespacedKey.minecraft("sharpness")));
            }
            if (pick.id().equals("bow")) assertEquals(8, g.arrows());
            if (pick.id().equals("arrows")) {
                int tier = g.level("arrows") + 1;
                assertEquals(tier * (tier + 1) * 4, g.arrows());
            }
        }
        assertTrue(axeUpgradedAfterEnchant);
        var kit = bySlot(cards, g);
        assertEquals(kit, bySlot(cards, g));
        assertEquals(Material.NETHERITE_AXE, kit.get(0).material());
        assertEquals(Material.NETHERITE_SWORD, kit.get(1).material());
        assertEquals(Material.BOW, kit.get(2).material());
        assertEquals(10, kit.get(3).amount());
        assertEquals(6, kit.values().stream().filter(s -> s.potion() == PotionType.STRONG_HEALING).count());
        assertEquals(3, kit.get(5).amount());
        assertEquals(12, kit.get(6).amount());
        assertEquals(PotionType.SWIFTNESS, kit.get(7).potion());
        assertTrue(kit.values().stream().anyMatch(s -> s.potion() == PotionType.STRONG_SWIFTNESS));
        assertEquals(PotionType.FIRE_RESISTANCE, kit.get(8).potion());
        assertFalse(kit.containsKey(9));
        assertEquals(80, kit.values().stream().filter(s -> s.material() == Material.ARROW).mapToInt(KitItems.Spec::amount).sum());
        assertEquals(64, kit.get(10).amount());
        assertEquals(PotionType.REGENERATION, kit.get(11).potion());
        assertEquals(PotionType.POISON, kit.get(12).potion());
        assertEquals(PotionType.WEAKNESS, kit.get(13).potion());
        assertEquals(PotionType.SLOWNESS, kit.get(14).potion());
        assertEquals(Material.TOTEM_OF_UNDYING, kit.get(15).material());
        assertFalse(kit.containsKey(16));
        var left = Map.of(new RogueCards.Stock(Material.GOLDEN_APPLE, null), 2,
                new RogueCards.Stock(Material.ARROW, null), 5,
                new RogueCards.Stock(Material.POTION, PotionType.STRONG_SWIFTNESS), 1,
                new RogueCards.Stock(Material.SPLASH_POTION, PotionType.STRONG_HEALING), 2,
                new RogueCards.Stock(Material.ENDER_PEARL, null), 50,
                new RogueCards.Stock(Material.GLASS_BOTTLE, null), 5);
        cards.capture(g, left);
        cards.capture(g, left);
        var after = bySlot(cards, g);
        assertEquals(2, after.get(3).amount());
        assertEquals(3, after.get(5).amount());
        assertEquals(5, g.arrows());
        assertEquals(PotionType.STRONG_SWIFTNESS, after.get(7).potion());
        assertEquals(2, after.values().stream().filter(s -> s.potion() == PotionType.STRONG_HEALING).count());
        assertFalse(after.containsKey(15));
        assertTrue(after.values().stream().noneMatch(s -> s.material() == Material.GLASS_BOTTLE));
        cards.capture(g, new org.bukkit.inventory.ItemStack[42]);
        assertEquals(Set.of(0, 1, 2, 36, 37, 38, 39, 40), bySlot(cards, g).keySet());
        assertEquals(0, g.arrows());
        var hand = cards.draw(g, Pool.SUPPLIES, FIRE_DUEL, rng);
        assertTrue(hand.stream().allMatch(c -> SUPPLIES.contains(c.id())));
        assertEquals(8, cards.specs(g).size());
        cards.apply(g, hand.getFirst());
        assertTrue(cards.specs(g).size() > 8);
        cards.capture(g, Map.of());
        assertEquals(8, cards.specs(g).size());
    }

    @Test void armorEnchantsAffectAllCompatiblePiecesIncludingLaterUnlocks() {
        var cards = new RogueCards(null);
        var g = new Growth();
        var rng = new Random(301);
        boolean inherited = false;
        for (int i = 0; i < 80; i++) {
            var hand = cards.draw(g, Pool.GEAR, DUEL, rng);
            if (hand.isEmpty()) break;
            var pick = hand.stream().filter(c -> c.id().equals("protection-armor")).findFirst()
                    .orElseGet(() -> hand.stream().filter(c -> c.armor().isEmpty() || g.level(c.id()) > 0)
                            .findFirst().orElse(hand.getFirst()));
            if (pick.id().equals("protection-armor")) assertTrue(pick.name().contains("全套护甲"));
            if (!pick.armor().isEmpty() && g.level(pick.id()) == 0 && g.level("protection-armor") > 0) inherited = true;
            cards.apply(g, pick);
            var kit = bySlot(cards, g);
            for (int slot = 36; slot <= 39; slot++) {
                var piece = kit.get(slot);
                if (piece == null) continue;
                assertEquals(g.level("protection-armor"),
                        piece.enchantments().getOrDefault(NamespacedKey.minecraft("protection"), 0));
                assertFalse(piece.enchantments().containsKey(NamespacedKey.minecraft("unbreaking")));
                assertEquals(slot == 36 ? g.level("feather_falling-boots") : 0,
                        piece.enchantments().getOrDefault(NamespacedKey.minecraft("feather_falling"), 0));
            }
        }
        assertTrue(inherited);
    }

    @Test void ruleSnapshotIsIndependentFromReloadAndCustomValuesAppearOnCards() throws Exception {
        var config = ConfigTest.resource("rogue.yml");
        var stock = new ArrayList<>(List.of(3, 7));
        config.set("selection-seconds", 22);
        config.set("gear.weapon-axe.tiers", List.of("IRON_AXE", "DIAMOND_AXE"));
        config.set("enchantments.sharpness.max-level", 2);
        config.set("supplies.apples.amounts", stock);
        config.set("abilities.agility.speed", 0.08);
        config.set("abilities.combo.enabled", false);
        var cards = new RogueCards(config);
        stock.set(1, 10);
        config.set("selection-seconds", 5);
        config.set("abilities.agility.speed", 0.11);
        assertEquals(22, cards.seconds());
        assertEquals(0.08, cards.config().getDouble("abilities.agility.speed"));
        assertEquals(5, new RogueCards(config).seconds());
        var g = new Growth();
        var rng = new Random(326);
        while (true) {
            var hand = cards.draw(g, Pool.FULL, DUEL, rng);
            if (hand.isEmpty()) break;
            for (var card : hand) {
                assertNotEquals("revenge", card.id());
                assertNotEquals("combo", card.id());
                if (card.id().equals("agility")) {
                    String lore = String.join("", card.lore());
                    assertTrue(lore.contains("8%"));
                    assertTrue(lore.contains(8 * (g.level("agility") + 1) + "%"));
                }
            }
            cards.apply(g, hand.getFirst());
        }
        assertEquals(2, g.level("weapon-axe"));
        assertEquals(2, g.level("sharpness-weapon-axe"));
        assertEquals(3, g.level("agility"));
        assertEquals(Material.DIAMOND_AXE, bySlot(cards, g).get(0).material());
        assertEquals(10, bySlot(cards, g).get(3).amount());
    }

    @Test void ownerEditsCannotOfferEmptyEffectsIncompatibleEnchantsOrInvalidStacks() throws Exception {
        var config = ConfigTest.resource("rogue.yml");
        config.set("abilities.bloodlust.heal", 0);
        config.set("abilities.parry.seconds", 0);
        config.set("abilities.revenge.uses", 0);
        config.set("abilities.axe.max-level", 10);
        config.set("gear.helmet.tiers", List.of("STONE", "DIAMOND_AXE"));
        config.set("enchantments.feather_falling.targets", List.of("helmet", "sword", "boots"));
        config.set("supplies.healing.amounts", List.of(0, 26, 26, 99));
        config.set("supplies.pearls.amounts", List.of(-1, 6, 32));
        var cards = new RogueCards(config);
        var g = new Growth();
        var rng = new Random(856);
        for (int turn = 0; turn < 160; turn++) {
            var hand = cards.draw(g, Pool.FULL, TEAMS, rng);
            if (hand.isEmpty()) break;
            for (Card card : hand) assertFalse(Set.of("bloodlust", "parry", "revenge", "feather_falling-helmet",
                    "feather_falling-sword").contains(card.id()));
            cards.apply(g, hand.getFirst());
        }
        assertTrue(cards.draw(g, Pool.FULL, TEAMS, rng).isEmpty());
        var kit = bySlot(cards, g);
        assertEquals(Material.NETHERITE_HELMET, kit.get(39).material());
        assertEquals(1, g.level("axe"));
        assertTrue(kit.size() <= 41);
        for (var spec : kit.values()) {
            if (spec.material() == Material.ENDER_PEARL) assertEquals(6, spec.amount());
            if (spec.material() == Material.SPLASH_POTION) assertEquals(1, spec.amount());
        }
        var crowded = new Growth();
        var offered = cards.draw(crowded, Pool.SUPPLIES, DUEL, new Random(41));
        for (int i = 0; i < 30 && offered.stream().noneMatch(c -> c.id().equals("healing")); i++) {
            crowded = new Growth();
            offered = cards.draw(crowded, Pool.SUPPLIES, DUEL, new Random(i));
        }
        cards.apply(crowded, offered.stream().filter(c -> c.id().equals("healing")).findFirst().orElseThrow());
        assertEquals(26, bySlot(cards, crowded).values().stream().filter(s -> s.potion() == PotionType.STRONG_HEALING).count());
    }

    private static Map<Integer, KitItems.Spec> bySlot(RogueCards cards, Growth growth) {
        var result = cards.specs(growth);
        assertTrue(result.stream().allMatch(s -> s.slot() >= 0 && s.slot() <= 40));
        return result.stream().collect(Collectors.toMap(KitItems.Spec::slot, spec -> spec));
    }
}
