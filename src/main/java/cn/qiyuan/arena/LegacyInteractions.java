package cn.qiyuan.arena;

import io.papermc.paper.event.player.PlayerSwapWithEquipmentSlotEvent;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityToggleSwimEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.inventory.EquipmentSlot;

/** Only the live, in-world fighters admitted by LegacyCombat use the old interaction rules. */
final class LegacyInteractions implements Listener {
    private final LegacyCombat legacy;

    LegacyInteractions(LegacyCombat legacy) {
        this.legacy = legacy;
    }

    // A repaired or newly crafted sword must behave like a starting sword.
    // Operate on the result copy, never a globally registered recipe or template.
    @EventHandler(priority = EventPriority.HIGH)
    public void prepare(PrepareItemCraftEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) return;
        var result = event.getInventory().getResult();
        if (result == null || result.isEmpty() || !combatItem(result.getType())) return;
        Room room = legacy.active(player);
        if (room == null) return;
        if (result.getType() == Material.SHIELD) {
            event.getInventory().setResult(null);
            return;
        }
        var adapted = result.clone();
        LegacyCombat.prepareItem(room, adapted);
        event.getInventory().setResult(adapted);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void craft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player && event.getCurrentItem() != null
                && event.getCurrentItem().getType() == Material.SHIELD && legacy.active(player) != null)
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        var stack = event.getItem().getItemStack();
        if (!combatItem(stack.getType())) return;
        Room room = legacy.active(player);
        if (room == null) return;
        var copy = stack.clone();
        LegacyCombat.prepareItem(room, copy);
        if (!copy.equals(stack)) event.getItem().setItemStack(copy);
    }

    static boolean combatItem(Material type) {
        return type == Material.SHIELD || LegacyCombat.baseDamage(type) > 1 || type.name().endsWith("_HOE");
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void tool(PlayerInteractEvent event) {
        if (event.getAction().isRightClick() && event.getMaterial() == Material.SHIELD
                && legacy.active(event.getPlayer()) != null) {
            event.setUseItemInHand(Event.Result.DENY);
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.useItemInHand() == Event.Result.DENY
                || !event.hasItem() || event.getClickedBlock() == null) return;
        if (!toolAction(event.getMaterial(), event.getClickedBlock().getType(), event.getBlockFace())
                || legacy.active(event.getPlayer()) == null) return;
        // Keep useInteractedBlock unchanged, including opening a copper chest with an axe.
        event.setUseItemInHand(Event.Result.DENY);
    }

    static boolean toolAction(Material item, Material block, BlockFace face) {
        String tool = item.name();
        if (tool.endsWith("_AXE")) {
            String target = block.name();
            if (target.startsWith("STRIPPED_")) return false;
            if (target.endsWith("_LOG") || target.endsWith("_WOOD") || block == Material.BAMBOO_BLOCK
                    || block == Material.CRIMSON_STEM || block == Material.WARPED_STEM
                    || block == Material.CRIMSON_HYPHAE || block == Material.WARPED_HYPHAE) return true;
            return target.contains("COPPER") && (target.startsWith("WAXED_") || target.startsWith("EXPOSED_")
                    || target.startsWith("WEATHERED_") || target.startsWith("OXIDIZED_"));
        }
        if (!tool.endsWith("_SHOVEL") || face == BlockFace.DOWN) return false;
        return switch (block) {
            case GRASS_BLOCK, DIRT, PODZOL, COARSE_DIRT, MYCELIUM, ROOTED_DIRT, CAMPFIRE, SOUL_CAMPFIRE -> true;
            default -> false;
        };
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void equipment(PlayerSwapWithEquipmentSlotEvent event) {
        if (replacesArmor(event.getSlot(), event.getItemToSwap().isEmpty()) && legacy.active(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    static boolean replacesArmor(EquipmentSlot slot, boolean empty) {
        return !empty && switch (slot) {
            case HEAD, CHEST, LEGS, FEET -> true;
            default -> false;
        };
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    @SuppressWarnings("deprecation") // Paper's documented workaround requires also clearing the sprint flag.
    public void swim(EntityToggleSwimEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !sprintDive(event.isSwimming(), player.isSprinting(), player.isUnderWater())
                || legacy.active(player) == null) return;
        event.setCancelled(true);
        player.setSprinting(false);
    }

    static boolean sprintDive(boolean entering, boolean sprinting, boolean underwater) {
        return entering && sprinting && underwater;
    }
}
