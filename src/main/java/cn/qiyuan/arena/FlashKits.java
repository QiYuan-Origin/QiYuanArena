package cn.qiyuan.arena;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Original Bukkit ItemStack bytes from GameFun's Finale inventory snapshots. */
final class FlashKits {
    private FlashKits() {}

    record Supply(ItemStack[] enderChest, int experienceLevel) {
        Supply {
            if (enderChest.length != 27 || experienceLevel < 0)
                throw new IllegalArgumentException("闪光套装末影箱或经验配置错误。");
            enderChest = Games.cloneItems(enderChest);
        }
        @Override public ItemStack[] enderChest() { return Games.cloneItems(enderChest); }
        void equip(Player player) {
            player.getEnderChest().setContents(enderChest());
            player.setLevel(0);
            player.setExp(0);
            player.setTotalExperience(0);
            player.giveExpLevels(experienceLevel);
        }
    }

    static ItemStack[] inventory(ConfigurationSection kit) {
        ItemStack[] contents = new ItemStack[41];
        System.arraycopy(slots(kit, "storage", 36), 0, contents, 0, 36);
        System.arraycopy(slots(kit, "armor", 4), 0, contents, 36, 4);
        contents[40] = decode(Objects.requireNonNull(kit.getString("offhand"), "闪光装备缺少副手"));
        return contents;
    }

    static Supply supply(ConfigurationSection kit) {
        if (!kit.isInt("start-exp-level")) throw new IllegalArgumentException("闪光起始经验缺失。");
        return new Supply(slots(kit, "ender-chest", 27), kit.getInt("start-exp-level"));
    }

    private static ItemStack[] slots(ConfigurationSection kit, String path, int size) {
        List<?> encoded = kit.getList(path);
        if (encoded == null || encoded.size() != size)
            throw new IllegalArgumentException("闪光套装格数错误：" + kit.getName() + " / " + path);
        ItemStack[] result = new ItemStack[size];
        for (int i = 0; i < size; i++) {
            if (!(encoded.get(i) instanceof String value))
                throw new IllegalArgumentException("闪光物品格式错误：" + kit.getName() + " / " + path + " / " + i);
            result[i] = decode(value);
        }
        return result;
    }

    private static ItemStack decode(String value) {
        if (value.isEmpty()) return null;
        byte[] bytes = Base64.getDecoder().decode(value);
        try {
            CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.defaultQuota());
            migrate(root, RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(FlashModeKeys.SOURCE_UPGRADE) == null);
            ByteArrayOutputStream target = new ByteArrayOutputStream();
            NbtIo.writeCompressed(root, target);
            ItemStack item = ItemStack.deserializeBytes(target.toByteArray());
            if (item.isEmpty()) throw new IllegalArgumentException("闪光套装有无效物品。");
            return item;
        } catch (IOException error) {
            throw new IllegalArgumentException("无法读取闪光套装物品。", error);
        }
    }

    // Arena uses its plugin namespace for the same Flash engine keys. Copy source PDC data
    // without discarding it, and re-key Flash attributes so later mechanics can replace them.
    // Walk the native tree before deserialization: bundle/shulker contents keep their exact
    // original order and components, and all nested improved items receive the same mapping.
    private static void migrate(Tag value, boolean useArenaEnchantment) {
        if (value instanceof CompoundTag compound) {
            compound.getCompound("PublicBukkitValues").ifPresent(pdc -> {
                for (String key : List.copyOf(pdc.keySet())) {
                    if (!key.startsWith("gamefunxiao:flash_")) continue;
                    String target = "arena:" + key.substring("gamefunxiao:".length());
                    if (!pdc.contains(target)) pdc.put(target, Objects.requireNonNull(pdc.get(key)).copy());
                }
            });
            compound.getList("minecraft:attribute_modifiers").ifPresent(modifiers -> {
                for (Tag modifier : modifiers) if (modifier instanceof CompoundTag data) {
                    String id = data.getStringOr("id", "");
                    if (id.startsWith("gamefunxiao:flash_"))
                        data.putString("id", "arena:" + id.substring("gamefunxiao:".length()));
                }
            });
            if (useArenaEnchantment) {
                migrateUpgradeEnchantment(compound, "minecraft:enchantments");
                migrateUpgradeEnchantment(compound, "minecraft:stored_enchantments");
            }
            for (Tag child : compound.values()) migrate(child, useArenaEnchantment);
        } else if (value instanceof ListTag list) {
            for (Tag child : list) migrate(child, useArenaEnchantment);
        }
    }

    private static void migrateUpgradeEnchantment(CompoundTag components, String component) {
        components.getCompound(component).ifPresent(enchantments -> {
            // Legacy item data used a levels wrapper. Current data holds the levels directly.
            CompoundTag levels = enchantments.getCompound("levels").orElse(enchantments);
            Tag source = levels.remove(FlashModeKeys.SOURCE_UPGRADE.asString());
            if (source != null && !levels.contains(FlashModeKeys.arenaUpgradeKey().asString()))
                levels.put(FlashModeKeys.arenaUpgradeKey().asString(), source);
        });
    }

    static boolean containsMace(ItemStack item) {
        if (item == null || item.isEmpty()) return false;
        // A mace in a bundle or any accessible nested container also needs the larger arena.
        if (item.getType() == Material.MACE) return true;
        var bundle = item.getData(io.papermc.paper.datacomponent.DataComponentTypes.BUNDLE_CONTENTS);
        if (bundle != null && bundle.contents().stream().anyMatch(FlashKits::containsMace)) return true;
        var container = item.getData(io.papermc.paper.datacomponent.DataComponentTypes.CONTAINER);
        return container != null && container.contents().stream().anyMatch(FlashKits::containsMace);
    }
}
