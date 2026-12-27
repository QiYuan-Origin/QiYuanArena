package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import io.papermc.paper.event.player.PlayerSwapWithEquipmentSlotEvent;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseArmorEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;

/** 1.8 has one usable hand. Never change the owner's template, lobby inventory or client preferences. */
final class LegacyHands implements Listener {
    private static final int OFF = 40;
    private final ArenaPlugin plugin;

    LegacyHands(ArenaPlugin plugin) { this.plugin = plugin; }

    static boolean locked(String kit, int slot) {
        return slot == OFF && LegacyKits.contains(kit);
    }

    private static boolean empty(ItemStack item) { return item == null || item.isEmpty(); }

    private static int armorSlot(ItemStack item) {
        if (empty(item) || item.getAmount() != 1) return -1;
        var equip = item.getData(DataComponentTypes.EQUIPPABLE);
        if (equip == null) return -1;
        return switch (equip.slot()) {
            case FEET -> 36;
            case LEGS -> 37;
            case CHEST -> 38;
            case HEAD -> 39;
            default -> -1;
        };
    }

    // Layouts are destination -> original index. Preserve that permutation for SlotMemory,
    // including the index of the empty stack, even for old shared Bed Wars layouts.
    static int[] order(String kit, ItemStack[] source, int[] slots) {
        if (!LegacyKits.contains(kit)) return slots;
        return singleHand(slots, i -> empty(source[i]), i -> armorSlot(source[i]));
    }

    static int[] singleHand(int[] slots, IntPredicate empty, IntUnaryOperator armorSlot) {
        if (empty.test(slots[OFF])) return slots;
        int[] result = slots.clone();
        // Keep an old hand swap in its original position if its original slot is free.
        int original = slots[OFF];
        if (original < 36 && empty.test(slots[original])) return exchange(result, original, OFF);
        // Prefer ordinary storage over displacing the next hotbar selection.
        for (int i = 0; i < 36; i++) {
            int dest = (i + 9) % 36;
            if (empty.test(slots[dest])) return exchange(result, dest, OFF);
        }
        // A packed layout can still contain an unequipped piece of armor.
        for (int i = 36; i >= 0; i--) {
            int from = i == 36 ? OFF : i;
            int dest = armorSlot.applyAsInt(slots[from]);
            if (dest >= 36 && dest < OFF && empty.test(slots[dest])) {
                exchange(result, from, dest);
                return from == OFF ? result : exchange(result, from, OFF);
            }
        }
        throw new IllegalArgumentException(Bukkit.getServer() == null ? "Legacy loadout has no free slot"
                : JavaPlugin.getPlugin(ArenaPlugin.class).text.message("kit-legacy-no-space"));
    }

    private static int[] exchange(int[] slots, int a, int b) {
        int tmp = slots[a];
        slots[a] = slots[b];
        slots[b] = tmp;
        return slots;
    }

    static void validate(String kit, ItemStack[] items) {
        if (LegacyKits.contains(kit) && items.length > OFF && !empty(items[OFF])) {
            order(kit, items, Loadouts.identity());
        }
    }

    // Called only for the issued legacy copy. The Pot source can be the same as modern Pot.
    static void prepare(ItemStack[] items) {
        if (items.length > OFF && !empty(items[OFF])) {
            ItemStack[] source = items.clone();
            int[] slots = order(LegacyKits.CLASSIC, source, Loadouts.identity());
            for (int i = 0; i <= OFF; i++) items[i] = source[slots[i]];
        }
        for (ItemStack item : items) {
            if (empty(item)) continue;
            var equip = item.getData(DataComponentTypes.EQUIPPABLE);
            if (equip != null && equip.slot() == EquipmentSlot.OFF_HAND) {
                item.unsetData(DataComponentTypes.EQUIPPABLE);
            }
        }
    }

    private static boolean restricted(ArenaPlugin plugin, Player player) {
        Room room = plugin.games.room(player);
        // Include the preparation countdown, which PvpEngine.active deliberately excludes.
        return LegacyCombat.loadoutMember(room, player.getUniqueId())
                && room.world == player.getWorld() && player.getGameMode() != GameMode.SPECTATOR;
    }

    private boolean denied(Player player, EquipmentSlot hand) {
        return hand == EquipmentSlot.OFF_HAND && restricted(plugin, player);
    }

    static boolean targetsOffHand(ClickType click, boolean playerInventory, int slot) {
        return click == ClickType.SWAP_OFFHAND || playerInventory && slot == OFF;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void swap(PlayerSwapHandItemsEvent event) {
        if (restricted(plugin, event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void equip(PlayerSwapWithEquipmentSlotEvent event) {
        if (denied(event.getPlayer(), event.getSlot())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void dispense(BlockDispenseArmorEvent event) {
        if (!(event.getTargetEntity() instanceof Player player)) return;
        var equip = event.getItem().getData(DataComponentTypes.EQUIPPABLE);
        if (equip != null && denied(player, equip.slot())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        boolean own = event.getClickedInventory() instanceof PlayerInventory;
        if (targetsOffHand(event.getClick(), own, event.getSlot())) {
            if (restricted(plugin, player)) event.setCancelled(true);
            return;
        }
        // Shift-click in the personal crafting screen can auto-equip an offhand
        // component even when the stack was picked up rather than issued.
        if (own && event.isShiftClick() && event.getView().getType() == InventoryType.CRAFTING
                && !empty(event.getCurrentItem()) && restricted(plugin, player)) {
            var equip = event.getCurrentItem().getData(DataComponentTypes.EQUIPPABLE);
            if (equip != null && equip.slot() == EquipmentSlot.OFF_HAND) event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void drag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        var view = event.getView();
        for (int raw : event.getRawSlots()) {
            if (view.getInventory(raw) instanceof PlayerInventory && view.convertSlot(raw) == OFF) {
                if (restricted(plugin, player)) event.setCancelled(true);
                return;
            }
        }
    }

    // Native right-click-air may already deny the block action. Explicitly deny the
    // item too, before the Bed Wars fireball / TNT listener inspects it at HIGH.
    @EventHandler(priority = EventPriority.LOWEST)
    public void use(PlayerInteractEvent event) {
        if (!denied(event.getPlayer(), event.getHand())) return;
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void interact(PlayerInteractEntityEvent event) {
        if (denied(event.getPlayer(), event.getHand())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void precise(PlayerInteractAtEntityEvent event) { interact(event); }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void swing(PlayerArmSwingEvent event) {
        if (denied(event.getPlayer(), event.getHand())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        if (denied(event.getPlayer(), event.getHand())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void emptyBucket(PlayerBucketEmptyEvent event) {
        if (denied(event.getPlayer(), event.getHand())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void fillBucket(PlayerBucketFillEvent event) {
        if (denied(event.getPlayer(), event.getHand())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void fish(PlayerFishEvent event) {
        if (denied(event.getPlayer(), event.getHand())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void consume(PlayerItemConsumeEvent event) {
        if (denied(event.getPlayer(), event.getHand())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void bow(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player player && denied(player, event.getHand())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void totem(EntityResurrectEvent event) {
        if (event.getEntity() instanceof Player player && denied(player, event.getHand())) event.setCancelled(true);
    }
}
