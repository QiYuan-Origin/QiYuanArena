package cn.qiyuan.arena;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Corrects targeted client inventory predictions and compensates a verified short totem switch. */
final class PvpItems implements Listener {
    private static final int OFFHAND_SLOT = 40;

    private final ArenaPlugin plugin;
    private final Map<UUID, SlotCorrections> corrections = new HashMap<>();
    private final Map<UUID, List<BlockCorrection>> blockCorrections = new HashMap<>();
    private final Map<UUID, TotemCandidate> totemCandidates = new HashMap<>();
    private final Map<UUID, SwapMarker> swaps = new HashMap<>();
    private long tick;

    PvpItems(ArenaPlugin plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.MONITOR)
    public void inventorySlotChanged(PlayerInventorySlotChangeEvent event) {
        Player player = event.getPlayer();
        Room room = plugin.pvp.active(player);
        if (room == null || event.getRawSlot() < player.getOpenInventory().getTopInventory().getSize()) return;
        int slot = event.getSlot();
        if (slot < 0 || slot > OFFHAND_SLOT) return;
        if (syncEnabled(room)) queueSlot(player, slot);
        TotemCandidate candidate = totemCandidates.get(player.getUniqueId());
        if (candidate != null && candidate.selectedSlot() == slot) totemCandidates.remove(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void bucketFill(PlayerBucketFillEvent event) {
        bucket(event.getPlayer(), event.getHand(), event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void bucketEmpty(PlayerBucketEmptyEvent event) {
        bucket(event.getPlayer(), event.getHand(), event.getBlock());
    }

    private void bucket(Player player, EquipmentSlot hand, Block target) {
        if (!syncEnabled(plugin.pvp.active(player))) return;
        queueHand(player, hand);
        // Bucket events expose the actual liquid destination, including waterlogged blocks.
        // Resend after the native transaction, whether it succeeded or was cancelled.
        if (target != null) queueBlock(player, target);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void consume(PlayerItemConsumeEvent event) {
        if (syncEnabled(plugin.pvp.active(event.getPlayer()))) queueHand(event.getPlayer(), event.getHand());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void interact(PlayerInteractEvent event) {
        if (!relevantUse(event)) return;
        Player player = event.getPlayer();
        if (!syncEnabled(plugin.pvp.active(player))) return;
        queueHand(player, event.getHand());
        Block clicked = event.getClickedBlock();
        if (clicked != null && (event.useInteractedBlock() == Event.Result.DENY
                || event.useItemInHand() == Event.Result.DENY)) {
            queueBlock(player, clicked);
            if (liquidContainer(event.getItem()) && event.getMaterial() != Material.BUCKET) {
                queueBlock(player, clicked.getRelative(event.getBlockFace()));
            }
        }
    }

    private static boolean relevantUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return false;
        ItemStack item = event.getItem();
        if (item == null || item.getType().isAir()) return false;
        Material material = item.getType();
        return material == Material.WIND_CHARGE || material == Material.ENDER_PEARL || material == Material.SPLASH_POTION
                || material == Material.LINGERING_POTION || material == Material.EXPERIENCE_BOTTLE
                || material == Material.SNOWBALL || material == Material.EGG || material == Material.TRIDENT
                || material.isEdible() || liquidContainer(item);
    }

    private static boolean liquidContainer(ItemStack item) {
        if (item == null) return false;
        return switch (item.getType()) {
            case BUCKET, WATER_BUCKET, LAVA_BUCKET, POWDER_SNOW_BUCKET, COD_BUCKET, SALMON_BUCKET,
                    PUFFERFISH_BUCKET, TROPICAL_FISH_BUCKET, AXOLOTL_BUCKET, TADPOLE_BUCKET -> true;
            default -> false;
        };
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void held(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        Room room = plugin.pvp.active(player);
        if (room == null) return;
        int previous = event.getPreviousSlot();
        int next = event.getNewSlot();
        Inventory inventory = ((CraftPlayer) player).getHandle().getInventory();
        TotemCandidate prior = totemCandidates.get(player.getUniqueId());
        if (prior != null && (next == prior.selectedSlot()
                || inventory.getItem(prior.selectedSlot()) != prior.stack()
                || prior.stack().getCount() != prior.count())) {
            totemCandidates.remove(player.getUniqueId());
        }

        net.minecraft.world.item.ItemStack oldStack = inventory.getItem(previous);
        if (room.pvp.totemMs() > 0 && oldStack.getItem() == Items.TOTEM_OF_UNDYING
                && !inventory.getItem(next).is(Items.TOTEM_OF_UNDYING)) {
            var protection = oldStack.get(net.minecraft.core.component.DataComponents.DEATH_PROTECTION);
            if (protection != null && protection.equals(
                    net.minecraft.world.item.component.DeathProtection.TOTEM_OF_UNDYING)) {
                totemCandidates.put(player.getUniqueId(), new TotemCandidate(room, room.generation,
                        previous, oldStack, oldStack.getCount(),
                        System.nanoTime() + room.pvp.totemMs() * 1_000_000L));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void swapHands(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        Room room = plugin.pvp.active(player);
        if (room == null) return;
        totemCandidates.remove(player.getUniqueId());
        if (syncEnabled(room)) {
            queueSlot(player, player.getInventory().getHeldItemSlot());
            queueSlot(player, OFFHAND_SLOT);
        }
        swaps.put(player.getUniqueId(), new SwapMarker(room, room.generation, tick + 1));
    }

    /** True only while an accepted F swap remains inside its originating match generation. */
    boolean preserveSwapBlock(Player player) {
        SwapMarker marker = swaps.get(player.getUniqueId());
        Room room = plugin.pvp.active(player);
        return marker != null && PvpItemRules.swapMatches(marker.room(), marker.generation(), room, room == null ? -1 : room.generation,
                marker.readyAtTick(), tick) && plugin.games.currentRound(room, marker.generation());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void resurrect(EntityResurrectEvent event) {
        if (!(event.getEntity() instanceof Player player) || !event.isCancelled() || event.getHand() != null) return;
        TotemCandidate candidate = totemCandidates.remove(player.getUniqueId());
        if (candidate == null || candidate.room().pvp.totemMs() <= 0
                || !validTotemMatch(candidate, player) || System.nanoTime() - candidate.expiresAtNanos() >= 0
                || hasLaterResurrectionListener()) return;
        Inventory inventory = ((CraftPlayer) player).getHandle().getInventory();
        net.minecraft.world.item.ItemStack current = inventory.getItem(candidate.selectedSlot());
        if (inventory.getSelectedSlot() == candidate.selectedSlot() || current != candidate.stack()
                || current.getItem() != Items.TOTEM_OF_UNDYING || current.getCount() != candidate.count()
                || !vanillaTotem(current)
                || inventory.getSelectedItem().is(Items.TOTEM_OF_UNDYING)
                || inventory.getItem(OFFHAND_SLOT).is(Items.TOTEM_OF_UNDYING)) return;

        // NMS found no hand item, so vanilla cannot shrink this slot. Consume one from the
        // exact original stack and allow vanilla to apply its ordinary death-protection effects.
        current.shrink(1);
        inventory.setChanged();
        event.setCancelled(false);
        sendSlot(player, candidate.selectedSlot());
    }

    private static boolean vanillaTotem(net.minecraft.world.item.ItemStack stack) {
        var protection = stack.get(net.minecraft.core.component.DataComponents.DEATH_PROTECTION);
        return protection != null
                && protection.equals(net.minecraft.world.item.component.DeathProtection.TOTEM_OF_UNDYING);
    }

    private boolean validTotemMatch(TotemCandidate candidate, Player player) {
        Room room = candidate.room();
        UUID id = player.getUniqueId();
        return plugin.games.currentRound(room, candidate.generation()) && room.state == Room.State.PLAYING
                && room.world == player.getWorld() && room.members.containsKey(id) && room.alive.contains(id)
                && !room.spectators.contains(id) && !room.exited.contains(id);
    }

    private boolean hasLaterResurrectionListener() {
        var listeners = EntityResurrectEvent.getHandlerList().getRegisteredListeners();
        boolean ownListenerFound = false;
        for (var listener : listeners) {
            if (listener.getListener() == this) {
                ownListenerFound = true;
                continue;
            }
            // MONITOR observes the final outcome.
            // Only a later mutating handler can invalidate the consumption decision.
            if (ownListenerFound && PvpItemRules.mayChangeResurrection(listener.getPriority())) return true;
        }
        return !ownListenerFound;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void failedPlace(BlockPlaceEvent event) {
        if (!event.isCancelled() || !syncEnabled(plugin.pvp.active(event.getPlayer()))) return;
        if (event instanceof BlockMultiPlaceEvent multiple) {
            for (var state : multiple.getReplacedBlockStates()) queueBlock(event.getPlayer(), state.getBlock());
        } else {
            queueBlock(event.getPlayer(), event.getBlockPlaced());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void failedBreak(BlockBreakEvent event) {
        if (event.isCancelled() && syncEnabled(plugin.pvp.active(event.getPlayer())))
            queueBlock(event.getPlayer(), event.getBlock());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) { clear(event.getPlayer().getUniqueId()); }

    void tick() {
        tick++;
        totemCandidates.entrySet().removeIf(entry -> {
            Player player = Bukkit.getPlayer(entry.getKey());
            TotemCandidate candidate = entry.getValue();
            return player == null || !player.isOnline() || !validTotemMatch(candidate, player)
                    || System.nanoTime() - candidate.expiresAtNanos() >= 0;
        });
        processSlots();
        processBlocks();
        swaps.entrySet().removeIf(entry -> {
            Player player = Bukkit.getPlayer(entry.getKey());
            SwapMarker marker = entry.getValue();
            return player == null || !player.isOnline() || plugin.pvp.active(player) != marker.room()
                    || !plugin.games.currentRound(marker.room(), marker.generation()) || marker.readyAtTick() < tick;
        });
    }

    private void processSlots() {
        Iterator<Map.Entry<UUID, SlotCorrections>> players = corrections.entrySet().iterator();
        while (players.hasNext()) {
            var entry = players.next();
            SlotCorrections pending = entry.getValue();
            if (pending.readyAtTick() > tick) continue;
            Player player = Bukkit.getPlayer(entry.getKey());
            Room room = player == null ? null : plugin.pvp.active(player);
            if (player != null && syncEnabled(room) && room == pending.room()
                    && plugin.games.currentRound(room, pending.generation())) {
                pending.slots().stream().sorted().forEach(slot -> sendSlot(player, slot));
            }
            players.remove();
        }
    }

    private void processBlocks() {
        Iterator<Map.Entry<UUID, List<BlockCorrection>>> players = blockCorrections.entrySet().iterator();
        while (players.hasNext()) {
            var entry = players.next();
            List<BlockCorrection> queued = entry.getValue();
            Player player = Bukkit.getPlayer(entry.getKey());
            Room room = player == null ? null : plugin.pvp.active(player);
            if (player != null && syncEnabled(room)) {
                if (preserveSwapBlock(player)) {
                    queued.removeIf(correction -> correction.readyAtTick() <= tick);
                    if (queued.isEmpty()) players.remove();
                    continue;
                }
                for (BlockCorrection correction : queued) {
                    if (correction.readyAtTick() > tick) continue;
                    if (correction.room() != room || !plugin.games.currentRound(room, correction.generation())) continue;
                    Location location = correction.location();
                    if (location.getWorld() == player.getWorld() && location.isChunkLoaded()) {
                        Block block = location.getBlock();
                        player.sendBlockChange(location, block.getBlockData());
                    }
                }
            }
            queued.removeIf(correction -> correction.readyAtTick() <= tick);
            if (queued.isEmpty()) players.remove();
        }
    }

    private void queueHand(Player player, EquipmentSlot hand) {
        if (hand == null) return;
        queueSlot(player, hand == EquipmentSlot.OFF_HAND ? OFFHAND_SLOT : player.getInventory().getHeldItemSlot());
    }

    private void queueSlot(Player player, int slot) {
        if (slot >= 0 && slot <= OFFHAND_SLOT) queue(player).slots().add(slot);
    }

    private SlotCorrections queue(Player player) {
        Room room = plugin.pvp.active(player);
        return corrections.computeIfAbsent(player.getUniqueId(), ignored -> new SlotCorrections(room, room.generation, tick + 1));
    }

    private void queueBlock(Player player, Block block) {
        List<BlockCorrection> queued = blockCorrections.computeIfAbsent(player.getUniqueId(), ignored -> new ArrayList<>());
        Location location = block.getLocation();
        Room room = plugin.pvp.active(player);
        if (room != null && queued.stream().noneMatch(entry -> entry.location().equals(location)
                && entry.room() == room && entry.generation() == room.generation))
            queued.add(new BlockCorrection(room, room.generation, location, tick + 1));
    }

    private void sendSlot(Player player, int slot) {
        ItemStack item = slot == OFFHAND_SLOT ? player.getInventory().getItemInOffHand() : player.getInventory().getItem(slot);
        var handle = ((CraftPlayer) player).getHandle();
        handle.connection.send(new ClientboundSetPlayerInventoryPacket(slot, CraftItemStack.asNMSCopy(item)));
        handle.containerMenu.forceSlot(handle.getInventory(), slot);
    }

    private static boolean syncEnabled(Room room) { return room != null && room.pvp.items(); }

    private void clear(UUID player) {
        corrections.remove(player);
        blockCorrections.remove(player);
        totemCandidates.remove(player);
        swaps.remove(player);
    }

    void close() {
        corrections.clear();
        blockCorrections.clear();
        totemCandidates.clear();
        swaps.clear();
    }

    private static final class SlotCorrections {
        private final Room room;
        private final int generation;
        private final long readyAtTick;
        private final Set<Integer> slots = new HashSet<>();
        private SlotCorrections(Room room, int generation, long readyAtTick) {
            this.room = room;
            this.generation = generation;
            this.readyAtTick = readyAtTick;
        }
        Room room() { return room; }
        int generation() { return generation; }
        long readyAtTick() { return readyAtTick; }
        Set<Integer> slots() { return slots; }
    }

    private record BlockCorrection(Room room, int generation, Location location, long readyAtTick) { }
    private record TotemCandidate(Room room, int generation, int selectedSlot,
                                  net.minecraft.world.item.ItemStack stack, int count, long expiresAtNanos) { }
    private record SwapMarker(Room room, int generation, long readyAtTick) { }
}
