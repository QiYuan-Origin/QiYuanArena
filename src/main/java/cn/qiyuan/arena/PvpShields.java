package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.craftbukkit.CraftEquipmentSlot;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Re-sends authoritative shield-use metadata to players in the same active PvP match. */
final class PvpShields implements Listener {
    private final ArenaPlugin plugin;
    private final Map<UUID, Snapshot> snapshots = new HashMap<>();
    private final Map<UUID, DelayAdjustment> delayAdjustments = new HashMap<>();
    private final Map<SyncKey, PendingSync> pendingSyncs = new HashMap<>();

    PvpShields(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    void tick() {
        long now = System.nanoTime();
        Set<UUID> currentFighters = new HashSet<>();

        for (Player player : plugin.pvp.fighters()) {
            Room room = plugin.pvp.active(player);
            if (room == null) continue;

            UUID playerId = player.getUniqueId();
            currentFighters.add(playerId);
            if (LegacyKits.active(room) || !room.pvp.shields() || !hasShieldState(player, playerId)) {
                clearPlayer(playerId, player);
                continue;
            }

            Snapshot previous = snapshots.get(playerId);
            Snapshot current = snapshot(player, room, previous);
            updateShieldDelay(player, room, current);
            snapshots.put(playerId, current);

            if (!sameSnapshot(previous, current)) {
                synchronizeRoom(room, player);
                scheduleLatencyResync(room, player, current, now);
            }
            if (!current.usingShield && !isShield(current.mainItem) && !isShield(current.offItem)) {
                snapshots.remove(playerId);
                pendingSyncs.keySet().removeIf(key -> key.subjectId.equals(playerId));
            }
        }

        Set<UUID> trackedPlayers = new HashSet<>(snapshots.keySet());
        trackedPlayers.addAll(delayAdjustments.keySet());
        for (UUID playerId : trackedPlayers) {
            if (currentFighters.contains(playerId)) continue;

            Player player = Bukkit.getPlayer(playerId);
            clearPlayer(playerId, player);
        }

        for (Map.Entry<SyncKey, PendingSync> entry : Set.copyOf(pendingSyncs.entrySet())) {
            SyncKey key = entry.getKey();
            PendingSync pending = entry.getValue();
            if (!PvpShieldRules.deadlineReached(now, pending.deadlineNanos)) continue;

            pendingSyncs.remove(key);
            Snapshot current = snapshots.get(key.subjectId);
            Player subject = Bukkit.getPlayer(key.subjectId);
            Player viewer = Bukkit.getPlayer(key.viewerId);
            if (current == null || subject == null || viewer == null || !subject.isOnline()
                    || !viewer.isOnline() || !pending.snapshot.equals(current)
                    || plugin.games.rooms.get(current.room.id) != current.room
                    || plugin.games.room(viewer) != current.room
                    || viewer.getWorld() != subject.getWorld() || !viewer.canSee(subject)) continue;

            synchronizeViewer(subject, viewer);
        }
    }

    void close() {
        for (Map.Entry<UUID, DelayAdjustment> entry : Set.copyOf(delayAdjustments.entrySet())) {
            restoreDelay(Bukkit.getPlayer(entry.getKey()), entry.getValue());
        }
        delayAdjustments.clear();
        snapshots.clear();
        pendingSyncs.clear();
    }

    private void clearPlayer(UUID playerId, Player player) {
        DelayAdjustment adjustment = delayAdjustments.remove(playerId);
        Snapshot previous = snapshots.remove(playerId);
        if (adjustment == null && previous == null) return;
        if (adjustment != null) restoreDelay(player, adjustment);

        pendingSyncs.keySet().removeIf(key -> key.subjectId.equals(playerId));
        if (previous != null && player != null && player.isOnline()) {
            synchronizeRoom(previous.room, player);
        }
    }

    private boolean hasShieldState(Player player, UUID playerId) {
        if (snapshots.containsKey(playerId) || delayAdjustments.containsKey(playerId)) return true;
        if (isShield(player.getInventory().getItemInMainHand())
                || isShield(player.getInventory().getItemInOffHand())) return true;
        return player.hasActiveItem() && isShield(player.getActiveItem());
    }

    private Snapshot snapshot(Player player, Room room, Snapshot previous) {
        var handle = ((CraftPlayer) player).getHandle();
        boolean active = handle.isUsingItem();
        EquipmentSlot activeHand = active
                ? CraftEquipmentSlot.getHand(handle.getUsedItemHand()) : null;
        ItemStack activeItem = active ? player.getActiveItem() : null;
        Material activeMaterial = activeItem == null ? null : activeItem.getType();
        boolean activeHandStillHasShield = activeHand == EquipmentSlot.HAND
                ? isShield(player.getInventory().getItemInMainHand())
                : activeHand == EquipmentSlot.OFF_HAND
                        && isShield(player.getInventory().getItemInOffHand());
        boolean usingShield = PvpShieldRules.shouldSyncShieldUse(active, activeMaterial, activeHand,
                player.hasCooldown(Material.SHIELD), activeHandStillHasShield);

        return new Snapshot(room, room.generation, usingShield,
                activeHand,
                reuseOrCopy(player.getInventory().getItemInMainHand(),
                        previous == null ? null : previous.mainItem),
                reuseOrCopy(player.getInventory().getItemInOffHand(),
                        previous == null ? null : previous.offItem),
                usingShield ? reuseOrCopy(activeItem,
                        previous == null ? null : previous.activeShield) : null);
    }

    private void updateShieldDelay(Player player, Room room, Snapshot snapshot) {
        UUID playerId = player.getUniqueId();
        var handle = ((CraftPlayer) player).getHandle();
        DelayAdjustment existing = delayAdjustments.get(playerId);
        EquipmentSlot currentHand = handle.isUsingItem()
                ? CraftEquipmentSlot.getHand(handle.getUsedItemHand()) : null;
        boolean sameActiveUse = existing != null && existing.activeHand == currentHand;
        boolean sameItem = sameActiveUse && sameShieldItem(existing.itemFingerprint,
                handle.getItemInHand(handle.getUsedItemHand()));
        boolean sameSession = sameItem && PvpShieldRules.sameMatch(existing.room, existing.generation,
                room, room.generation);
        int usedTicks = handle.getTicksUsingItem();

        if (existing != null && (!sameSession || usedTicks < existing.lastUsedTicks)) {
            int remaining = player.getActiveItemRemainingTime();
            if (sameActiveUse && usedTicks >= existing.lastUsedTicks
                    && remaining <= existing.lastRemainingTicks) restoreDelay(player, existing);
            delayAdjustments.remove(playerId);
            existing = null;
        }

        if (existing != null) {
            if (!snapshot.usingShield) {
                restoreDelay(player, existing);
                delayAdjustments.remove(playerId);
            } else {
                existing.lastUsedTicks = usedTicks;
                existing.lastRemainingTicks = player.getActiveItemRemainingTime();
                if (usedTicks >= existing.originalDelayTicks) {
                    delayAdjustments.remove(playerId);
                }
            }
            return;
        }

        if (!snapshot.usingShield || !handle.isUsingItem()) return;
        net.minecraft.world.item.ItemStack activeItem = handle.getUseItem();
        net.minecraft.world.item.component.BlocksAttacks blocking = activeItem.get(
                net.minecraft.core.component.DataComponents.BLOCKS_ATTACKS);
        if (blocking == null) return;

        int compensation = PvpShieldRules.compensationTicks(player.getPing(), room.pvp.shieldMs(),
                blocking.blockDelayTicks(), usedTicks);
        if (compensation <= 0) return;

        int remainingTicks = player.getActiveItemRemainingTime();
        int itemDuration = activeItem.getUseDuration(handle);
        int appliedTicks = Math.min(compensation, Math.max(0, remainingTicks - 1));
        if (appliedTicks <= 0) return;

        int adjustedRemaining = remainingTicks - appliedTicks;
        player.setActiveItemRemainingTime(adjustedRemaining);
        delayAdjustments.put(playerId, new DelayAdjustment(room, room.generation,
                snapshot.activeHand, shieldFingerprint(activeItem), appliedTicks,
                usedTicks + appliedTicks,
                adjustedRemaining, itemDuration, blocking.blockDelayTicks()));
    }

    private static void restoreDelay(Player player, DelayAdjustment adjustment) {
        if (player == null || !player.isOnline()) return;
        var handle = ((CraftPlayer) player).getHandle();
        if (!handle.isUsingItem() || handle.getUsedItemHand() != CraftEquipmentSlot.getHand(adjustment.activeHand)
                || !sameShieldItem(adjustment.itemFingerprint,
                        handle.getItemInHand(handle.getUsedItemHand()))
                || handle.getTicksUsingItem() < adjustment.lastUsedTicks
                || player.getActiveItemRemainingTime() > adjustment.lastRemainingTicks) return;

        int currentRemaining = player.getActiveItemRemainingTime();
        int restoredRemaining = PvpShieldRules.restoreRemainingTime(currentRemaining,
                adjustment.appliedTicks, adjustment.itemDuration);
        player.setActiveItemRemainingTime(restoredRemaining);
    }

    private static net.minecraft.world.item.ItemStack shieldFingerprint(
            net.minecraft.world.item.ItemStack item) {
        net.minecraft.world.item.ItemStack copy = item.copy();
        copy.remove(net.minecraft.core.component.DataComponents.DAMAGE);
        return copy;
    }

    private static boolean sameShieldItem(net.minecraft.world.item.ItemStack fingerprint,
                                          net.minecraft.world.item.ItemStack current) {
        if (fingerprint == null || current == null) return false;
        return net.minecraft.world.item.ItemStack.isSameItemSameComponents(
                fingerprint, shieldFingerprint(current));
    }

    private static ItemStack reuseOrCopy(ItemStack current, ItemStack previous) {
        return previous != null && Objects.equals(current, previous) ? previous : safeCopy(current);
    }

    private void scheduleLatencyResync(Room room, Player shieldUser, Snapshot snapshot, long now) {
        UUID subjectId = shieldUser.getUniqueId();
        pendingSyncs.keySet().removeIf(key -> key.subjectId.equals(subjectId));
        if (!snapshot.usingShield) return;

        Set<UUID> viewerIds = new HashSet<>(room.members.keySet());
        viewerIds.addAll(room.spectators);
        for (UUID viewerId : viewerIds) {
            if (viewerId.equals(subjectId)) continue;
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer == null || !viewer.isOnline() || viewer.getWorld() != shieldUser.getWorld()
                    || plugin.games.room(viewer) != room || !viewer.canSee(shieldUser)) continue;

            int compensationMs = PvpShieldRules.compensationMillis(shieldUser.getPing(), room.pvp.shieldMs());
            if (compensationMs == 0) continue;
            SyncKey key = new SyncKey(subjectId, viewerId);
            pendingSyncs.put(key, new PendingSync(snapshot, now + compensationMs * 1_000_000L));
        }
    }

    private void synchronizeRoom(Room room, Player shieldUser) {
        if (plugin.games.rooms.get(room.id) != room || !shieldUser.isOnline()) return;

        var target = ((CraftPlayer) shieldUser).getHandle();
        ItemStack mainHand = safeCopy(shieldUser.getInventory().getItemInMainHand());
        ItemStack offHand = safeCopy(shieldUser.getInventory().getItemInOffHand());
        Set<UUID> viewerIds = new HashSet<>(room.members.keySet());
        viewerIds.addAll(room.spectators);

        for (UUID viewerId : viewerIds) {
            if (viewerId.equals(shieldUser.getUniqueId())) continue;
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer == null || !viewer.isOnline() || viewer.getWorld() != shieldUser.getWorld()
                    || plugin.games.room(viewer) != room || !viewer.canSee(shieldUser)) continue;

            synchronizeViewer(target, shieldUser, viewer, mainHand, offHand);
        }
    }

    private void synchronizeViewer(Player subject, Player viewer) {
        synchronizeViewer(((CraftPlayer) subject).getHandle(), subject, viewer,
                safeCopy(subject.getInventory().getItemInMainHand()),
                safeCopy(subject.getInventory().getItemInOffHand()));
    }

    private void synchronizeViewer(net.minecraft.server.level.ServerPlayer target, Player subject,
                                   Player viewer, ItemStack mainHand, ItemStack offHand) {
        viewer.sendEquipmentChange(subject, Map.of(
                EquipmentSlot.HAND, mainHand,
                EquipmentSlot.OFF_HAND, offHand));
        target.resyncUsingItem(((CraftPlayer) viewer).getHandle());
    }

    private static boolean sameSnapshot(Snapshot previous, Snapshot current) {
        return previous != null && PvpShieldRules.sameMatch(previous.room, previous.generation,
                current.room, current.generation)
                && previous.usingShield == current.usingShield
                && previous.activeHand == current.activeHand
                && Objects.equals(previous.mainItem, current.mainItem)
                && Objects.equals(previous.offItem, current.offItem)
                && Objects.equals(previous.activeShield, current.activeShield);
    }

    private static ItemStack safeCopy(ItemStack item) {
        return item == null ? new ItemStack(Material.AIR) : item.clone();
    }

    private static boolean isShield(ItemStack item) {
        return item != null && item.getType() == Material.SHIELD;
    }

    private record Snapshot(Room room, int generation, boolean usingShield,
                            EquipmentSlot activeHand, ItemStack mainItem,
                            ItemStack offItem, ItemStack activeShield) {}

    private record SyncKey(UUID subjectId, UUID viewerId) {}
    private record PendingSync(Snapshot snapshot, long deadlineNanos) {}

    private static final class DelayAdjustment {
        private final Room room;
        private final int generation;
        private final EquipmentSlot activeHand;
        private final net.minecraft.world.item.ItemStack itemFingerprint;
        private final int appliedTicks;
        private final int itemDuration;
        private final int originalDelayTicks;
        private int lastUsedTicks;
        private int lastRemainingTicks;

        private DelayAdjustment(Room room, int generation, EquipmentSlot activeHand,
                                net.minecraft.world.item.ItemStack itemFingerprint,
                                int appliedTicks, int lastUsedTicks, int lastRemainingTicks,
                                int itemDuration, int originalDelayTicks) {
            this.room = room;
            this.generation = generation;
            this.activeHand = activeHand;
            this.itemFingerprint = itemFingerprint;
            this.appliedTicks = appliedTicks;
            this.lastUsedTicks = lastUsedTicks;
            this.lastRemainingTicks = lastRemainingTicks;
            this.itemDuration = itemDuration;
            this.originalDelayTicks = originalDelayTicks;
        }
    }
}
