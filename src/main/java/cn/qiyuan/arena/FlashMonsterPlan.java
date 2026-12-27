package cn.qiyuan.arena;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.EquipmentSlot;

/** Frozen two-team selection, independent from the captain's editable monster rosters. */
record FlashMonsterPlan(Side enemy, Side ally) {
    static final int MAX_TOTAL = 2048;

    private static final MonsterRoster ROSTER = loadRoster();
    private static final List<EntityType> TYPES = ROSTER.types();

    private static final Map<EquipmentKey, List<Material>> OPTIONS = loadOptions();

    FlashMonsterPlan(Map<EntityType, Integer> counts, int weight) {
        this(new Side(counts, weight, true), new Side(Map.of(), 0, true));
    }

    FlashMonsterPlan {
        Objects.requireNonNull(enemy, "enemy");
        Objects.requireNonNull(ally, "ally");
        if ((long) enemy.total() + ally.total() > MAX_TOTAL) {
            throw new IllegalArgumentException("本场双方怪物总数不能超过 " + MAX_TOTAL + "。");
        }
    }

    static List<EntityType> types() {
        return TYPES;
    }

    static String label(EntityType type) {
        String label = ROSTER.labels().get(type);
        if (label == null) {
            throw new IllegalArgumentException("无效的闪光怪物类型。");
        }
        return label;
    }

    /** Existing callers configure the enemy roster. */
    Map<EntityType, Integer> counts() {
        return enemy.counts();
    }

    /** Existing callers configure the enemy equipment quality. */
    int weight() {
        return enemy.weight();
    }

    Side side(boolean ally) {
        return ally ? this.ally : enemy;
    }

    int total() {
        return enemy.total() + ally.total();
    }

    /** Existing wave creation consumes the enemy roster in its stable interleaved order. */
    ArrayDeque<EntityType> order() {
        return enemy.order();
    }

    FlashMonsterPlan withSide(boolean ally, Side side) {
        Objects.requireNonNull(side, "side");
        return ally ? new FlashMonsterPlan(enemy, side) : new FlashMonsterPlan(side, this.ally);
    }

    /** Materials from the normal and Flash equipment pools for this monster and slot. */
    static List<Material> options(EntityType type, EquipmentSlot slot) {
        if (type == null || slot == null || !TYPES.contains(type)) {
            return List.of();
        }
        return OPTIONS.getOrDefault(new EquipmentKey(type, slot), List.of());
    }

    private static MonsterRoster loadRoster() {
        List<EntityType> types = new java.util.ArrayList<>();
        Map<EntityType, String> labels = new LinkedHashMap<>();
        try (InputStream stream = FlashMonsterPlan.class.getResourceAsStream("/monster-roster.properties")) {
            if (stream == null) {
                throw new IllegalStateException("缺少怪物阵容资源。");
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                int lineNumber = 0;
                while ((line = reader.readLine()) != null) {
                    lineNumber++;
                    String entry = line.trim();
                    if (entry.isEmpty() || entry.startsWith("#")) {
                        continue;
                    }
                    int separator = entry.indexOf('=');
                    if (separator <= 0 || separator == entry.length() - 1
                            || entry.indexOf('=', separator + 1) >= 0) {
                        throw new IllegalStateException("怪物阵容资源第 " + lineNumber + " 行格式无效。");
                    }
                    EntityType type;
                    try {
                        type = EntityType.valueOf(entry.substring(0, separator).trim());
                    } catch (IllegalArgumentException exception) {
                        throw new IllegalStateException("怪物阵容资源包含未知实体类型："
                                + entry.substring(0, separator).trim(), exception);
                    }
                    String label = entry.substring(separator + 1).trim();
                    if (label.isEmpty() || labels.putIfAbsent(type, label) != null) {
                        throw new IllegalStateException("怪物阵容资源存在空名称或重复实体：" + type);
                    }
                    types.add(type);
                }
            }
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
        if (types.isEmpty()) {
            throw new ExceptionInInitializerError("怪物阵容资源不能为空。");
        }
        return new MonsterRoster(List.copyOf(types), Map.copyOf(labels));
    }

    private record MonsterRoster(List<EntityType> types, Map<EntityType, String> labels) {
    }

    private static Map<EquipmentKey, List<Material>> loadOptions() {
        Properties source = new Properties();
        try (InputStream stream = FlashMonsterPlan.class.getResourceAsStream(
                "/flash-monster-equipment-pools.properties")) {
            if (stream == null) {
                throw new IllegalStateException("缺少闪光怪物装备候选池资源。");
            }
            source.load(stream);
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }

        Map<EquipmentKey, LinkedHashSet<Material>> collected = new java.util.HashMap<>();
        for (String key : source.stringPropertyNames().stream().sorted().toList()) {
            String[] parts = key.split("\\.", 2);
            if (parts.length != 2) {
                throw new ExceptionInInitializerError("无效的怪物装备候选池键：" + key);
            }
            EquipmentSlot slot = EquipmentSlot.valueOf(parts[1].toUpperCase(java.util.Locale.ROOT));
            List<EntityType> targets = parts[0].equals("*")
                    ? TYPES
                    : List.of(EntityType.valueOf(parts[0].toUpperCase(java.util.Locale.ROOT)));
            for (EntityType type : targets) {
                LinkedHashSet<Material> materials = collected.computeIfAbsent(
                        new EquipmentKey(type, slot), ignored -> new LinkedHashSet<>());
                for (String value : source.getProperty(key).split(",")) {
                    materials.add(Material.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT)));
                }
            }
        }

        Map<EquipmentKey, List<Material>> result = new java.util.HashMap<>();
        collected.forEach((key, materials) -> result.put(key, List.copyOf(materials)));
        return Map.copyOf(result);
    }

    private record EquipmentKey(EntityType type, EquipmentSlot slot) {
    }

    private static void validateCounts(Map<EntityType, Integer> counts) {
        Objects.requireNonNull(counts, "counts");
        long total = 0;
        for (var entry : counts.entrySet()) {
            if (entry.getKey() == null || !TYPES.contains(entry.getKey())
                    || entry.getValue() == null || entry.getValue() < 0) {
                throw new IllegalArgumentException("无效的闪光怪物阵容。");
            }
            total += entry.getValue();
        }
        if (total > MAX_TOTAL) {
            throw new IllegalArgumentException("单方怪物总数不能超过 " + MAX_TOTAL + "。");
        }
    }

    private record GearBan(EntityType type, EquipmentSlot slot, Material material) {
    }

    static final class Side {
        private final Map<EntityType, Integer> counts;
        private final int weight;
        private final boolean flash;
        private final Set<GearBan> bans;

        Side(Map<EntityType, Integer> counts, int weight, boolean flash) {
            this(counts, weight, flash, Set.of());
        }

        private Side(Map<EntityType, Integer> counts, int weight, boolean flash, Set<GearBan> bans) {
            validateCounts(counts);
            if (weight < 0 || weight > 50) {
                throw new IllegalArgumentException("装备品质权重需在 0 至 50 之间。");
            }
            this.counts = Map.copyOf(counts);
            this.weight = weight;
            this.flash = flash;
            this.bans = Set.copyOf(bans);
        }

        Map<EntityType, Integer> counts() {
            return counts;
        }

        int weight() {
            return weight;
        }

        boolean flash() {
            return flash;
        }

        int total() {
            return counts.values().stream().mapToInt(Integer::intValue).sum();
        }

        ArrayDeque<EntityType> order() {
            ArrayDeque<EntityType> result = new ArrayDeque<>();
            int total = total();
            for (int round = 0; result.size() < total; round++) {
                for (EntityType type : TYPES) {
                    if (counts.getOrDefault(type, 0) > round) {
                        result.add(type);
                    }
                }
            }
            return result;
        }

        boolean banned(EntityType type, EquipmentSlot slot, Material material) {
            return type != null && slot != null && material != null
                    && bans.contains(new GearBan(type, slot, material));
        }

        Side withCount(EntityType type, int count) {
            if (type == null || !TYPES.contains(type) || count < 0) {
                throw new IllegalArgumentException("无效的闪光怪物阵容。");
            }
            Map<EntityType, Integer> updated = new java.util.HashMap<>(counts);
            if (count == 0) {
                updated.remove(type);
            } else {
                updated.put(type, count);
            }
            return new Side(updated, weight, flash, bans);
        }

        Side withWeight(int weight) {
            return new Side(counts, weight, flash, bans);
        }

        Side withFlash(boolean flash) {
            return new Side(counts, weight, flash, bans);
        }

        Side toggle(EntityType type, EquipmentSlot slot, Material material) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(slot, "slot");
            Objects.requireNonNull(material, "material");
            if (!options(type, slot).contains(material)) {
                throw new IllegalArgumentException("该怪物不会在此装备槽生成此物品。");
            }
            GearBan selected = new GearBan(type, slot, material);
            Set<GearBan> updated = new HashSet<>(bans);
            if (!updated.add(selected)) {
                updated.remove(selected);
            }
            return new Side(counts, weight, flash, updated);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Side side)) {
                return false;
            }
            return weight == side.weight && flash == side.flash
                    && counts.equals(side.counts) && bans.equals(side.bans);
        }

        @Override
        public int hashCode() {
            return Objects.hash(counts, weight, flash, bans);
        }
    }
}
