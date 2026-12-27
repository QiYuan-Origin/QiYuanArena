package cn.qiyuan.arena;

import java.util.Map;
import java.util.Objects;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Equipment and quality rules for the monsters selected by a Flash monster wave. */
final class FlashMonsterGear {
    private static final Map<String, String> NEXT_TIER = Map.of(
            "WOODEN", "STONE",
            "LEATHER", "CHAINMAIL",
            "CHAINMAIL", "IRON",
            "STONE", "COPPER",
            "COPPER", "IRON",
            "IRON", "DIAMOND",
            "GOLDEN", "DIAMOND",
            "DIAMOND", "NETHERITE");

    private FlashMonsterGear() {
    }

    static void equip(ArenaPlugin plugin, Room room, Mob mob, FlashMonsterPlan.Side side) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(room, "room");
        Objects.requireNonNull(mob, "mob");
        Objects.requireNonNull(side, "side");
        plugin.flashRuntime.engine.equipFlashMonster(room, mob, side);
        filterBanned(mob, side);
    }

    static void filterBanned(Mob mob, FlashMonsterPlan.Side side) {
        Objects.requireNonNull(mob, "mob");
        Objects.requireNonNull(side, "side");
        EntityEquipment equipment = mob.getEquipment();
        if (equipment == null) {
            return;
        }
        EntityType type = mob.getType();
        equipment.setItemInMainHand(filterBanned(side, type, EquipmentSlot.HAND,
                equipment.getItemInMainHand()), true);
        equipment.setItemInOffHand(filterBanned(side, type, EquipmentSlot.OFF_HAND,
                equipment.getItemInOffHand()), true);
        equipment.setHelmet(filterBanned(side, type, EquipmentSlot.HEAD, equipment.getHelmet()), true);
        equipment.setChestplate(filterBanned(side, type, EquipmentSlot.CHEST, equipment.getChestplate()), true);
        equipment.setLeggings(filterBanned(side, type, EquipmentSlot.LEGS, equipment.getLeggings()), true);
        equipment.setBoots(filterBanned(side, type, EquipmentSlot.FEET, equipment.getBoots()), true);
    }

    static ItemStack filterBanned(FlashMonsterPlan.Side side, EntityType type,
                                 EquipmentSlot slot, ItemStack item) {
        if (item == null || !side.banned(type, slot, item.getType())) {
            return item;
        }
        return null;
    }

    static boolean succeedsUpgradeRoll(int weight, int roll) {
        return weight >= 1 && weight <= 50 && roll >= 0 && roll < 100 && roll < weight;
    }

    static Material nextTier(Material material) {
        if (material == null) {
            return null;
        }
        String name = material.name();
        String suffix = equipmentSuffix(name);
        if (suffix == null) {
            return null;
        }
        int separator = name.indexOf('_');
        if (separator < 0) {
            return null;
        }
        String next = NEXT_TIER.get(name.substring(0, separator));
        return next == null ? null : Material.matchMaterial(next + suffix);
    }

    static ItemStack changeTier(ItemStack item, Material nextTier) {
        if (item == null || item.getType() == Material.AIR || item.getType() == Material.CAVE_AIR || item.getType() == Material.VOID_AIR || nextTier == null) {
            return item;
        }
        return item.withType(nextTier);
    }

    static int upgradedEnchantmentLevel(int level, int maximum) {
        return Math.min(maximum, Math.max(0, level) + 1);
    }

    static boolean isWeapon(Material material) {
        if (material == null) {
            return false;
        }
        String name = material.name();
        return name.endsWith("_SWORD") || name.endsWith("_AXE") || name.endsWith("_HOE")
                || name.endsWith("_SPEAR") || name.equals("MACE") || name.equals("BOW")
                || name.equals("CROSSBOW") || name.equals("TRIDENT") || name.equals("DISPENSER");
    }

    static boolean isArmor(Material material) {
        return material != null && equipmentSuffix(material.name()) != null
                && (material.name().endsWith("_HELMET") || material.name().endsWith("_CHESTPLATE")
                || material.name().endsWith("_LEGGINGS") || material.name().endsWith("_BOOTS"));
    }

    private static String equipmentSuffix(String name) {
        for (String suffix : new String[]{"_SWORD", "_AXE", "_HOE", "_SPEAR", "_HELMET",
                "_CHESTPLATE", "_LEGGINGS", "_BOOTS"}) {
            if (name.endsWith(suffix)) {
                return suffix;
            }
        }
        return null;
    }
}
