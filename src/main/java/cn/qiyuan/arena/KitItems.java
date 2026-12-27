package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.OminousBottleMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

/** Shipped items use readable material/slot entries. Editor saves keep their native metadata. */
final class KitItems {
    private KitItems() {}

    private static final Set<Material> DYEABLE_ARMOR = Set.of(Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE,
            Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS, Material.LEATHER_HORSE_ARMOR, Material.WOLF_ARMOR);

    static String leatherColor(Object value) {
        if (value instanceof String color && (color.isEmpty() || color.matches("#[a-fA-F0-9]{6}"))) return color;
        throw new IllegalArgumentException("皮革颜色需填写 #RRGGBB 或留空清除颜色。");
    }

    static void requireDyeableArmor(Material material) {
        if (material == null || !DYEABLE_ARMOR.contains(material))
            throw new IllegalArgumentException("皮革颜色仅适用于皮革护甲、皮革马铠和狼铠。");
    }

    static void applyLeatherColor(ItemStack item, String value) {
        if (value.isEmpty()) {
            item.resetData(DataComponentTypes.DYED_COLOR);
            return;
        }
        item.setData(DataComponentTypes.DYED_COLOR,
                DyedItemColor.dyedItemColor(Color.fromRGB(Integer.parseInt(value.substring(1), 16))));
    }

    static boolean hasFood(ItemStack[] issued,boolean canBuild) {
        var stacks=new ArrayList<>(java.util.Arrays.asList(issued));
        for(int i=0;i<stacks.size();i++){
            ItemStack stack=stacks.get(i);
            if(stack==null||stack.isEmpty())continue;
            var food=stack.getData(DataComponentTypes.FOOD);
            var use=stack.getData(DataComponentTypes.CONSUMABLE);
            if(restoresHunger(stack.getType(),canBuild,use!=null,food==null?0:food.nutrition()))return true;
            if(use!=null)for(var action:use.consumeEffects()){
                if(action instanceof ConsumeEffect.ApplyStatusEffects apply&&apply.probability()>0&&saturates(apply.effects()))return true;
            }
            if(use!=null||stack.getType()==Material.SPLASH_POTION||stack.getType()==Material.LINGERING_POTION){
                var potion=stack.getData(DataComponentTypes.POTION_CONTENTS);
                if(potion!=null&&saturates(potion.allEffects()))return true;
            }
            var container=stack.getData(DataComponentTypes.CONTAINER);
            if(container!=null)stacks.addAll(container.contents());
            var bundle=stack.getData(DataComponentTypes.BUNDLE_CONTENTS);
            if(bundle!=null)stacks.addAll(bundle.contents());
        }
        return false;
    }

    private static boolean saturates(List<PotionEffect> effects){
        return effects.stream().anyMatch(effect->effect.getType().equals(PotionEffectType.SATURATION));
    }

    static boolean restoresHunger(Material type,boolean canBuild,boolean consumable,int nutrition){
        // Cake needs placement. Ordinary items (including UHC golden heads) need both
        // the use action and positive nutrition. A consumable shield or heal potion alone does not feed.
        return consumable&&nutrition>0||canBuild&&type==Material.CAKE;
    }

    static ItemStack[] read(List<?> entries) { return read(entries,""); }

    static ItemStack[] read(List<?> entries,String preset) {
        ItemStack[] result = new ItemStack[41];
        for (int index = 0; index < entries.size(); index++) {
            Object value = entries.get(index);
            if (value == null) continue;
            if (value instanceof ItemStack saved) {
                put(result, index, saved.clone());
            } else if (value instanceof Map<?, ?> raw) {
                Spec spec = parse(raw, index);
                put(result, spec.slot(), spec.create(preset));
            } else {
                throw new IllegalArgumentException("装备条目格式无效：" + index);
            }
        }
        return result;
    }

    private static void put(ItemStack[] items, int slot, ItemStack item) {
        if (slot < 0 || slot >= items.length || items[slot] != null)
            throw new IllegalArgumentException("装备槽位重复或超出范围：" + slot);
        items[slot] = item;
    }

    static final Set<Material> POTION_FORMS = Set.of(Material.POTION, Material.SPLASH_POTION,
            Material.LINGERING_POTION, Material.TIPPED_ARROW);

    record ExtraEffect(NamespacedKey type, int level, int seconds) {
        PotionEffect create() {
            var effect = RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT).get(type);
            if (effect == null) throw new IllegalArgumentException("未知药水效果：" + type);
            return new PotionEffect(effect, effect.isInstant() ? 1 : seconds * 20, level - 1);
        }
    }

    // Config stores remaining uses. The game stores accumulated damage.
    record Durability(int max, int current) {
        Durability {
            if (max <= 0 || current < 0 || current > max) throw new IllegalArgumentException("当前耐久必须在 0 和最大耐久之间。");
        }
        int damage() { return max - current; }
        static Durability read(ItemStack item) {
            Integer max = item.getData(DataComponentTypes.MAX_DAMAGE);
            if (max == null || max < 1) return null;
            return new Durability(max, Math.max(0, max - item.getDataOrDefault(DataComponentTypes.DAMAGE, 0)));
        }
        static Durability parse(Map<?, ?> entry) {
            if (!entry.containsKey("max-durability") && !entry.containsKey("durability")) return null;
            int max = number(entry.get("max-durability"), 1, Integer.MAX_VALUE, "最大耐久");
            return new Durability(max, entry.containsKey("durability") ? number(entry.get("durability"), 0, max, "当前耐久") : max);
        }
        void apply(ItemStack item) {
            if (read(item) == null || item.getMaxStackSize() != 1) throw new IllegalArgumentException("此物品没有耐久度。");
            item.setData(DataComponentTypes.MAX_DAMAGE, max);
            item.setData(DataComponentTypes.DAMAGE, damage());
        }
    }

    record Spec(int slot, Material material, int amount, Map<NamespacedKey, Integer> enchantments, int flight,
                PotionType potion, int potionStack, List<ExtraEffect> effects, Integer color, int omenLevel,
                Durability durability, String leatherColor) {
        ItemStack create() { return create(""); }

        ItemStack create(String preset) {
            if (!material.isItem() || material.isAir() || amount > (potionStack > 0 ? potionStack : material.getMaxStackSize()))
                throw new IllegalArgumentException("装备物品或数量无效：" + material);
            ItemStack item = new ItemStack(material);
            if (potion != null) {
                if (!(item.getItemMeta() instanceof PotionMeta meta))
                    throw new IllegalArgumentException("只有药水物品可以配置药水效果。");
                meta.setBasePotionType(potion);
                if(color!=null)meta.setColor(org.bukkit.Color.fromRGB(color));
                for (ExtraEffect extra : effects) meta.addCustomEffect(extra.create(), true);
                if (potionStack > 0) meta.setMaxStackSize(potionStack);
                item.setItemMeta(meta);
            }
            if (omenLevel > 0) item.editMeta(OminousBottleMeta.class, meta -> meta.setAmplifier(omenLevel - 1));
            item.setAmount(amount);
            if (flight > 0) {
                if (!(item.getItemMeta() instanceof FireworkMeta meta))
                    throw new IllegalArgumentException("烟花飞行时长只能用于烟花火箭。");
                meta.setPower(flight);
                item.setItemMeta(meta);
            }
            for (var entry : enchantments.entrySet()) {
                var enchant = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(entry.getKey());
                // Only the explicitly requested Cart preset has these three atypical pairs.
                boolean special = preset.equals("cart") && (material == Material.CHORUS_FRUIT
                        && Set.of("minecraft:mending","minecraft:unbreaking").contains(entry.getKey().toString())
                        || material == Material.NETHERITE_HELMET && entry.getKey().toString().equals("minecraft:feather_falling"));
                boolean maceV = preset.equals("spearmace") && material==Material.MACE && entry.getValue()==5
                        && entry.getKey().equals(NamespacedKey.minecraft("unbreaking"));
                if (enchant == null || !maceV && entry.getValue() > enchant.getMaxLevel() || !special && !enchant.canEnchantItem(item)
                        || item.getEnchantments().keySet().stream().anyMatch(enchant::conflictsWith))
                    throw new IllegalArgumentException("装备附魔与物品或等级不匹配：" + material + " / " + entry.getKey());
                if(special||maceV)item.addUnsafeEnchantment(enchant, entry.getValue());
                else item.addEnchantment(enchant, entry.getValue());
            }
            if (durability != null) durability.apply(item);
            if (leatherColor != null) applyLeatherColor(item, leatherColor);
            return item;
        }
    }

    static Spec parse(Map<?, ?> entry, int index) {
        int slot = number(entry.containsKey("slot") ? entry.get("slot") : index, 0, 40, "槽位");
        Material material = Material.matchMaterial(String.valueOf(entry.get("material")));
        if (material == null || material == Material.AIR || material == Material.CAVE_AIR || material == Material.VOID_AIR)
            throw new IllegalArgumentException("装备物品无效，槽位：" + slot);
        int amount = number(entry.containsKey("amount") ? entry.get("amount") : 1, 1, 99, "数量");
        int flight = entry.containsKey("flight") ? number(entry.get("flight"), 1, 3, "烟花飞行时长") : 0;
        if (flight > 0 && material != Material.FIREWORK_ROCKET)
            throw new IllegalArgumentException("仅烟花火箭支持飞行时长。");
        Map<NamespacedKey, Integer> enchants = new LinkedHashMap<>();
        if (entry.containsKey("enchantments")) {
            if (!(entry.get("enchantments") instanceof Map<?, ?> source))
                throw new IllegalArgumentException("装备附魔格式无效，槽位：" + slot);
            for (var enchant : source.entrySet()) {
                if (!(enchant.getKey() instanceof String name)) throw new IllegalArgumentException("装备附魔名称无效。");
                var key = NamespacedKey.fromString(name.toLowerCase(Locale.ROOT));
                if (key == null || enchants.containsKey(key))
                    throw new IllegalArgumentException("装备附魔名称重复或无效：" + enchant.getKey());
                enchants.put(key, number(enchant.getValue(), 1, 255, "附魔等级"));
            }
        }
        Integer color = null;
        if(entry.containsKey("potion-color")){
            if(!(entry.get("potion-color") instanceof String rgb)||!rgb.matches("#[a-fA-F0-9]{6}")||!entry.containsKey("potion"))
                throw new IllegalArgumentException("药水颜色需填写 #RRGGBB 并选择配方。");
            color=Integer.parseInt(rgb.substring(1),16);
        }
        String leatherColor = null;
        if (entry.containsKey("leather-color")) {
            requireDyeableArmor(material);
            leatherColor = leatherColor(entry.get("leather-color"));
        }
        PotionType potion = null;
        int potionStack = 0;
        int omenLevel = entry.containsKey("omen-level") ? number(entry.get("omen-level"), 1, 5, "不祥等级") : 0;
        if (omenLevel > 0 && material != Material.OMINOUS_BOTTLE) throw new IllegalArgumentException("不祥等级仅用于不祥之瓶。");
        var effects = new ArrayList<ExtraEffect>();
        if (entry.containsKey("potion") || entry.containsKey("potion-stack") || entry.containsKey("effects")) {
            if (!POTION_FORMS.contains(material)) throw new IllegalArgumentException("只有药水和药箭支持药水效果。");
            if (material == Material.TIPPED_ARROW && entry.containsKey("potion-stack"))
                throw new IllegalArgumentException("药箭使用原版堆叠上限。");
            if (entry.containsKey("effects")) {
                var seen = new HashSet<NamespacedKey>();
                if (!(entry.get("effects") instanceof List<?> rows) || rows.size() > 40)
                    throw new IllegalArgumentException("药水效果列表无效。");
                for (var value : rows) {
                    if (!(value instanceof Map<?, ?> effect) || !effect.keySet().equals(Set.of("type", "level", "seconds"))
                            || !(effect.get("type") instanceof String name) || !name.matches("[a-z_]+")
                            || !seen.add(NamespacedKey.minecraft(name))) throw new IllegalArgumentException("药水效果无效或重复。");
                    effects.add(new ExtraEffect(NamespacedKey.minecraft(name), number(effect.get("level"), 1, 256, "效果等级"),
                            number(effect.get("seconds"), 1, 107374182, "效果时间")));
                }
            }
            try {
                potion = PotionType.valueOf(String.valueOf(entry.get("potion")).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("装备药水种类无效，槽位：" + slot, ex);
            }
            if (entry.containsKey("potion-stack"))
                potionStack = number(entry.get("potion-stack"), 1, 99, "药水堆叠上限");
        }
        return new Spec(slot, material, amount, Map.copyOf(enchants), flight, potion, potionStack,
                List.copyOf(effects), color, omenLevel, Durability.parse(entry), leatherColor);
    }

    private static int number(Object value, int min, int max, String field) {
        if (value instanceof Number n && n.doubleValue() == n.intValue() && n.intValue() >= min && n.intValue() <= max)
            return n.intValue();
        throw new IllegalArgumentException("装备" + field + "必须为 " + min + "～" + max + " 的整数。");
    }
}
