package cn.qiyuan.arena;

import io.papermc.paper.event.entity.EntityAttemptSmashAttackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** Bridges GameFun player events whose stateful behavior is not owned by the Flash manager. */
final class GameFunFlashHooks implements Listener {
    private static final long QUICK_SWAP_WINDOW_MILLIS = 900L;

    private final ArenaPlugin plugin;
    private final Map<UUID, QuickSwapAttackSnapshot> quickSwapAttackSnapshots = new HashMap<>();
    private final Map<UUID, PendingQuickSwapRestore> pendingQuickSwapRestoreSlots = new HashMap<>();

    GameFunFlashHooks(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPrePlayerAttack(PrePlayerAttackEntityEvent event) {
        Player player = event.getPlayer();
        FlashRuntime.CombatScope scope = activeCombatScope(player);
        if (scope == null) {
            return;
        }
        FlashRoom room = plugin.flashRuntime.getPlayerRoom(player.getUniqueId());
        if (plugin.flashRuntime.engine.isFlashPreGameInteractionLocked(player, room)) {
            event.setCancelled(true);
            return;
        }

        rememberQuickSwapAttack(scope, player.getInventory().getHeldItemSlot(),
                player.getInventory().getItemInMainHand());
        plugin.flashRuntime.engine.prepareSpearKineticThreshold(player, room);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityAttemptSmashAttack(EntityAttemptSmashAttackEvent event) {
        if (!(event.getEntity() instanceof Player player) || !isSpear(event.getWeapon())) {
            return;
        }
        FlashRuntime.CombatScope scope = activeCombatScope(player);
        if (scope == null) {
            return;
        }
        int slot = findHotbarSlot(player, event.getWeapon());
        rememberQuickSwapAttack(scope,
                slot >= 0 ? slot : player.getInventory().getHeldItemSlot(), event.getWeapon());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerVelocity(PlayerVelocityEvent event) {
        Player player = event.getPlayer();
        ItemStack weapon = player.getInventory().getItemInMainHand();
        if (isSpear(weapon) && isLungeVelocity(event.getVelocity())) {
            FlashRuntime.CombatScope scope = activeCombatScope(player);
            if (scope != null) {
                rememberQuickSwapAttack(scope, player.getInventory().getHeldItemSlot(), weapon);
            }
        }
    }

    void onPlayerItemHeld(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        if (event.isCancelled()) {
            return;
        }
        FlashRuntime.CombatScope scope = activeCombatScope(player);
        if (scope == null) {
            return;
        }

        ItemStack previous = player.getInventory().getItem(event.getPreviousSlot());
        if (isSpear(previous) && isLungeVelocity(player.getVelocity())) {
            rememberQuickSwapAttack(scope, event.getPreviousSlot(), previous);
        }

        int nextSlot = event.getNewSlot();
        ItemStack next = player.getInventory().getItem(nextSlot);
        if (isSpear(next)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (isCurrentFlashScope(scope) && player.getInventory().getHeldItemSlot() == nextSlot
                        && isSpear(player.getInventory().getItemInMainHand())) {
                    plugin.flashRuntime.engine.prepareSpearKineticThreshold(player,
                            plugin.flashRuntime.getPlayerRoom(player.getUniqueId()));
                }
            });
        }
    }

    boolean handlePlayerInteract(PlayerInteractEvent event, Player player, FlashRoom room) {
        return plugin.flashRuntime.engine.handleFlashCompassBackpackInteract(
                event, player, room, event.getItem());
    }

    void onPlayerDropItem(PlayerDropItemEvent event) {
        ItemStack item = event.getItemDrop().getItemStack();
        if (item.getType() == Material.COMPASS) {
            plugin.flashRuntime.engine.suppressFlashCompassBackpackOpen(event.getPlayer(), 650L);
        }
    }

    boolean handleEntityDamage(EntityDamageByEntityEvent event, Player attacker, LivingEntity victim,
                               FlashRoom attackerRoom) {
        if (attacker != null) {
            restoreQuickSwapAttackWeapon(attacker);
        }
        if (attacker == null || !(victim instanceof Player target) || attackerRoom == null
                || attackerRoom != plugin.flashRuntime.getPlayerRoom(target.getUniqueId())) {
            return false;
        }

        boolean sameHunterSide = attackerRoom.isHunter(attacker.getUniqueId())
                && attackerRoom.isHunter(target.getUniqueId());
        boolean samePreySide = attackerRoom.isPrey(attacker.getUniqueId())
                && attackerRoom.isPrey(target.getUniqueId());
        if (!sameHunterSide && !samePreySide) {
            return false;
        }
        if (sameHunterSide && attackerRoom.friendlyFire()) {
            return false;
        }

        plugin.flashRuntime.engine.applySwordPotionOnly(event, attacker, target, attackerRoom);
        event.setDamage(0.0D);
        return true;
    }

    void cleanup(Player player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        quickSwapAttackSnapshots.remove(playerId);
        pendingQuickSwapRestoreSlots.remove(playerId);
    }

    void clear() {
        quickSwapAttackSnapshots.clear();
        pendingQuickSwapRestoreSlots.clear();
    }

    static boolean isLungeVelocity(Vector velocity) {
        if (velocity == null) {
            return false;
        }
        Vector horizontal = velocity.clone();
        horizontal.setY(0.0D);
        return horizontal.lengthSquared() >= 0.18D || velocity.lengthSquared() >= 0.30D;
    }

    private FlashRuntime.CombatScope activeCombatScope(Player player) {
        if (!plugin.flashRuntime.isPresentCombatActor(player)) {
            return null;
        }
        FlashRuntime.CombatScope scope = plugin.flashRuntime.captureCombatScope(player);
        return isCurrentFlashScope(scope) ? scope : null;
    }

    private boolean isCurrentFlashScope(FlashRuntime.CombatScope scope) {
        return scope.room() != null && plugin.flashRuntime.isCurrentCombatScope(scope)
                && plugin.flashRuntime.engine.isFlashCombatAvailable(scope.actor());
    }

    private void rememberQuickSwapAttack(FlashRuntime.CombatScope scope, int slot, ItemStack weapon) {
        if (slot < 0 || slot > 8 || weapon == null || weapon.getType() == Material.AIR) {
            return;
        }
        ItemStack copy = weapon.clone();
        copy.setAmount(1);
        quickSwapAttackSnapshots.put(scope.actor().getUniqueId(),
                new QuickSwapAttackSnapshot(slot, copy, System.currentTimeMillis(), scope));
    }

    private void restoreQuickSwapAttackWeapon(Player player) {
        UUID playerId = player.getUniqueId();
        QuickSwapAttackSnapshot snapshot = quickSwapAttackSnapshots.get(playerId);
        if (snapshot == null) {
            return;
        }
        if (System.currentTimeMillis() - snapshot.timeMillis() > QUICK_SWAP_WINDOW_MILLIS
                || snapshot.scope().actor() != player || !isCurrentFlashScope(snapshot.scope())) {
            quickSwapAttackSnapshots.remove(playerId, snapshot);
            return;
        }
        if (snapshot.slot() < 0 || snapshot.slot() > 8) {
            return;
        }

        ItemStack slotItem = player.getInventory().getItem(snapshot.slot());
        if (!isSameQuickSwapItem(slotItem, snapshot.weapon())) {
            return;
        }
        int currentSlot = player.getInventory().getHeldItemSlot();
        ItemStack current = player.getInventory().getItemInMainHand();
        if (currentSlot == snapshot.slot() && isSameQuickSwapItem(current, snapshot.weapon())) {
            return;
        }

        plugin.flashRuntime.engine.markQuickSwapAttributeCorrection(player, snapshot.weapon());
        player.getInventory().setHeldItemSlot(snapshot.slot());
        quickSwapAttackSnapshots.remove(playerId, snapshot);
        scheduleQuickSwapHeldSlotRestore(snapshot.scope(), snapshot.slot(), currentSlot);
    }

    private void scheduleQuickSwapHeldSlotRestore(FlashRuntime.CombatScope scope, int temporarySlot, int desiredSlot) {
        Player player = scope.actor();
        UUID playerId = player.getUniqueId();
        PendingQuickSwapRestore pending = new PendingQuickSwapRestore(temporarySlot, desiredSlot);
        pendingQuickSwapRestoreSlots.put(playerId, pending);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (pendingQuickSwapRestoreSlots.get(playerId) != pending) {
                return;
            }
            pendingQuickSwapRestoreSlots.remove(playerId);
            if (plugin.flashRuntime.isCurrentCombatScope(scope)
                    && player.getInventory().getHeldItemSlot() == pending.temporarySlot()) {
                player.getInventory().setHeldItemSlot(pending.desiredSlot());
            }
        });
    }

    private int findHotbarSlot(Player player, ItemStack weapon) {
        if (player == null || weapon == null || weapon.getType() == Material.AIR) {
            return -1;
        }
        for (int slot = 0; slot < 9; slot++) {
            if (isSameQuickSwapItem(player.getInventory().getItem(slot), weapon)) {
                return slot;
            }
        }
        return -1;
    }

    private boolean isSameQuickSwapItem(ItemStack current, ItemStack snapshot) {
        if (current == null || snapshot == null || current.getType() == Material.AIR
                || snapshot.getType() == Material.AIR) {
            return false;
        }
        ItemStack currentCopy = current.clone();
        currentCopy.setAmount(1);
        ItemStack snapshotCopy = snapshot.clone();
        snapshotCopy.setAmount(1);
        return currentCopy.isSimilar(snapshotCopy);
    }

    private boolean isSpear(ItemStack item) {
        return item != null && item.getType() != Material.AIR && item.getType().name().endsWith("_SPEAR");
    }

    private record QuickSwapAttackSnapshot(int slot, ItemStack weapon, long timeMillis, FlashRuntime.CombatScope scope) {
    }

    private record PendingQuickSwapRestore(int temporarySlot, int desiredSlot) {
    }
}
