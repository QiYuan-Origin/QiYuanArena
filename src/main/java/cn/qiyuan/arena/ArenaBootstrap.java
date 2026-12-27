package cn.qiyuan.arena;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.data.EnchantmentRegistryEntry.EnchantmentCost;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.set.RegistrySet;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlotGroup;

public final class ArenaBootstrap implements PluginBootstrap {
    @Override
    public void bootstrap(BootstrapContext context) {
        context.getLifecycleManager().registerEventHandler(RegistryEvents.ENCHANTMENT.compose(), event -> {
            var swords = RegistrySet.keySetFromValues(RegistryKey.ITEM, List.of(
                    Material.WOODEN_SWORD.asItemType(), Material.STONE_SWORD.asItemType(),
                    Material.IRON_SWORD.asItemType(), Material.GOLDEN_SWORD.asItemType(),
                    Material.DIAMOND_SWORD.asItemType(), Material.NETHERITE_SWORD.asItemType()));
            event.registry().register(RegistryKey.ENCHANTMENT.typedKey(FlashModeKeys.arenaUpgradeKey()), builder -> {
                builder.description(Component.text("附魔改装"));
                builder.supportedItems(swords);
                builder.primaryItems(swords);
                builder.weight(1);
                builder.maxLevel(1);
                builder.minimumCost(EnchantmentCost.of(18, 0));
                builder.maximumCost(EnchantmentCost.of(32, 0));
                builder.anvilCost(6);
                builder.activeSlots(EquipmentSlotGroup.MAINHAND);
                builder.exclusiveWith(RegistrySet.keySet(RegistryKey.ENCHANTMENT, List.of()));
            });
        });
    }
}
