package cn.qiyuan.arena;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockReceiveGameEvent;
import org.bukkit.event.block.MoistureChangeEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.PiglinBarterEvent;
import org.bukkit.event.entity.TrialSpawnerSpawnEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerAttemptPickupItemEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleUpdateEvent;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;

import io.papermc.paper.event.entity.EntityLoadCrossbowEvent;
import io.papermc.paper.event.player.PlayerStopUsingItemEvent;
import io.papermc.paper.event.player.PlayerShieldDisableEvent;

@SuppressWarnings("deprecation")
public class FlashModeListener implements Listener {

    private final ArenaPlugin plugin;

    public FlashModeListener(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean isFlashPreGameInteractionLocked(Player player) {
        return player != null && plugin.flashRuntime.engine.isFlashPreGameInteractionLocked(player,
                plugin.flashRuntime.getPlayerRoom(player.getUniqueId()));
    }

    private boolean isEndFlashStartupPhase(Player player) {
        return player != null && plugin.flashRuntime.engine.isEndFlashStartupPhase(player,
                plugin.flashRuntime.getPlayerRoom(player.getUniqueId()));
    }

    private void scheduleCrossbowAdvancementCheck(Player player) {
        if (player == null) {
            return;
        }
        org.bukkit.Bukkit.getScheduler().runTask(plugin,
                () -> plugin.flashRuntime.engine.checkFlashCrossbowAdvancement(player));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.prepareAnvilResult(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPrepareSmithing(PrepareSmithingEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.prepareStableSwordSmithingResult(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPrepareItemCraft(PrepareItemCraftEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashCraftPrepare(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onCraftItem(CraftItemEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashCraftTake(event);
        if (event.getWhoClicked() instanceof Player player) {
            scheduleCrossbowAdvancementCheck(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (event.getWhoClicked() instanceof Player player) {
            if (isFlashPreGameInteractionLocked(player)) {
                return;
            }
            scheduleCrossbowAdvancementCheck(player);
            org.bukkit.Bukkit.getScheduler().runTask(plugin,
                    () -> plugin.flashRuntime.engine.normalizeUnstableCoreShieldBlockingDelay(player));
            var room = plugin.flashRuntime.getPlayerRoom(player.getUniqueId());
            if (plugin.flashRuntime.engine.handleStableSwordSmithingTake(event, player, room)) {
                return;
            }
            if (plugin.flashRuntime.engine.handleFlashRoomGuideBookClick(event, player, room)) {
                return;
            }
            if (plugin.flashRuntime.engine.handleFlashBackpackInventoryClick(event, player, room)) {
                return;
            }
            if (plugin.flashRuntime.engine.handleUnstableMaceParticleToggle(event, player, room)) {
                return;
            }
            if (plugin.flashRuntime.engine.handleDragonBreathWeaponInfusion(event, player, room)) {
                return;
            }
            if (plugin.flashRuntime.engine.handleRailgunInfusion(event, player, room)) {
                return;
            }
            if (plugin.flashRuntime.engine.handleMaterialUpgradeInfusion(event, player, room)) {
                return;
            }
        }
        if (plugin.flashRuntime.engine.handleFlashInventoryArmorUpgrade(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashBundleClick(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleInvisibleItemFrameInfusion(event)) {
            return;
        }
        plugin.flashRuntime.engine.handleFlashAnvilTakeResult(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (event.getWhoClicked() instanceof Player player) {
            if (isFlashPreGameInteractionLocked(player)) {
                return;
            }
            scheduleCrossbowAdvancementCheck(player);
            var room = plugin.flashRuntime.getPlayerRoom(player.getUniqueId());
            if (plugin.flashRuntime.engine.handleFlashRoomGuideBookDrag(event, player, room)) {
                return;
            }
            plugin.flashRuntime.engine.handleFlashBackpackInventoryDrag(event, player, room);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (event.getPlayer() != null && isFlashPreGameInteractionLocked(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleInvisibleItemFramePlace(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerSwapHandItems(PlayerSwapHandItemsEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        Player player = event.getPlayer();
        if (isFlashPreGameInteractionLocked(player)) {
            event.setCancelled(true);
            plugin.flashRuntime.engine.cancelDispenserLauncherCharge(player, false);
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashRoomGuideBookSwap(player,
                plugin.flashRuntime.getPlayerRoom(player.getUniqueId()))) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.cancelDispenserLauncherCharge(event.getPlayer(), false);
        org.bukkit.Bukkit.getScheduler().runTask(plugin,
                () -> plugin.flashRuntime.engine.normalizeUnstableCoreShieldBlockingDelay(event.getPlayer()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onPlayerItemHeld(PlayerItemHeldEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.hooks.onPlayerItemHeld(event);
        plugin.flashRuntime.engine.cancelDispenserLauncherCharge(event.getPlayer(), false);
        org.bukkit.Bukkit.getScheduler().runTask(plugin,
                () -> plugin.flashRuntime.engine.normalizeUnstableCoreShieldBlockingDelay(event.getPlayer()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerItemBreak(PlayerItemBreakEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleMaceShieldItemBreak(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerStopUsingItem(PlayerStopUsingItemEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleDispenserLauncherStopUsing(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onPlayerQuit(PlayerQuitEvent event) {
        boolean accepted=plugin.flashRuntime.accepts(event);
        boolean personal=plugin.flashRuntime.engine.isStandaloneFlashEnabled(event.getPlayer().getUniqueId());
        if(personal){
            plugin.flashRuntime.engine.cancelDispenserLauncherCharge(event.getPlayer(),false);
            plugin.flashRuntime.engine.restoreHappyGhastPassengerFlight(event.getPlayer());
            plugin.flashRuntime.clearPersonalFlash(event.getPlayer());
        }
        if(!accepted)return;
        if(personal)return;
        plugin.flashRuntime.engine.cancelDispenserLauncherCharge(event.getPlayer(), false);
        plugin.flashRuntime.engine.restoreHappyGhastPassengerFlight(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.cancelDispenserLauncherCharge(event.getEntity(), false);
        plugin.flashRuntime.engine.restoreHappyGhastPassengerFlight(event.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onEntityDismount(EntityDismountEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (event.getEntity() instanceof Player player) {
            org.bukkit.Bukkit.getScheduler().runTask(plugin,
                    () -> plugin.flashRuntime.engine.restoreHappyGhastPassengerFlight(player));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        Player player = event.getPlayer();
        boolean endFlashStartupPearl = isEndFlashStartupPhase(player)
                && event.getItem() != null
                && event.getItem().getType() == org.bukkit.Material.ENDER_PEARL;
        if (isFlashPreGameInteractionLocked(player) && !endFlashStartupPearl) {
            FlashRoom room = plugin.flashRuntime.getPlayerRoom(player.getUniqueId());
            // PlayerListener handles Flash start-choice controls first. Do not let
            // this later listener cancel the already handled right-click.

            event.setCancelled(true);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            plugin.flashRuntime.engine.cancelDispenserLauncherCharge(player, false);
            return;
        }
        if (endFlashStartupPearl && event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            event.setUseItemInHand(org.bukkit.event.Event.Result.ALLOW);
        }
        if (plugin.flashRuntime.engine.handleFlashRoomGuideBookUse(event, player,
                plugin.flashRuntime.getPlayerRoom(player.getUniqueId()))) {
            return;
        }
        if (plugin.flashRuntime.hooks.handlePlayerInteract(event, player,
                plugin.flashRuntime.getPlayerRoom(player.getUniqueId()))) {
            return;
        }
        plugin.flashRuntime.engine.normalizeHeldRedstoneStabilizers(event.getPlayer());
        plugin.flashRuntime.engine.normalizeUnstableCoreShieldBlockingDelay(event.getPlayer());
        if (plugin.flashRuntime.engine.handleRailgunUse(event)) {
            return;
        }
        plugin.flashRuntime.engine.ensureFlashBowVirtualArrow(event);
        if (event.getHand() == org.bukkit.inventory.EquipmentSlot.OFF_HAND
                && plugin.flashRuntime.engine.shouldBlockRecentCrossbowLoadOffhandUse(event.getPlayer())) {
            event.setCancelled(true);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            return;
        }
        if (plugin.flashRuntime.engine.handleShieldWindChargeDash(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleEnhancedWindChargeUse(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleCondensedEnderPearlTeleport(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handlePseudoPoisonPotatoInteract(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashCoarseDirtInteract(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleDispenserLauncherCharge(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashCrossbowLoad(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashTamedEntityUseConflict(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleDriedGhastSnowBoost(event)) {
            return;
        }
        plugin.flashRuntime.engine.handleFlashNoteBlockInteract(event);
        if (plugin.flashRuntime.engine.handleMagicBrushDraw(event)) {
            return;
        }
        plugin.flashRuntime.engine.handleJukeboxAuraInteract(event);
        plugin.flashRuntime.engine.handleSpyglassFocus(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onTrialSpawnerSpawn(TrialSpawnerSpawnEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleHeroTrialSpawnerSpawn(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockReceiveGameEvent(BlockReceiveGameEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleSilentBootSculk(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onMoistureChange(MoistureChangeEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashWetFarmlandMoistureChange(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockFade(BlockFadeEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashWetFarmlandFade(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (isFlashPreGameInteractionLocked(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleFlashTamedEntityInteract(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerItemConsume(PlayerItemConsumeEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (isFlashPreGameInteractionLocked(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleFlashFoodConsume(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerAttemptPickupItem(PlayerAttemptPickupItemEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashCrossbowObtain(event.getPlayer(), event.getItem().getItemStack());
        scheduleCrossbowAdvancementCheck(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerInput(PlayerInputEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleHappyGhastMountedSpeed(event.getPlayer(), event.getInput());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        Player player = event.getPlayer();
        if (isFlashPreGameInteractionLocked(player)) {
            var room = plugin.flashRuntime.getPlayerRoom(player.getUniqueId());
            event.setCancelled(true);
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashRoomGuideBookDrop(event, player,
                plugin.flashRuntime.getPlayerRoom(player.getUniqueId()))) {
            return;
        }
        plugin.flashRuntime.hooks.onPlayerDropItem(event);
        plugin.flashRuntime.engine.handleSwordWaveDrop(event, player, plugin.flashRuntime.getPlayerRoom(player.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onPlayerMove(PlayerMoveEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        Player player = event.getPlayer();
        var room = plugin.flashRuntime.getPlayerRoom(player.getUniqueId());
        if (!plugin.flashRuntime.engine.isFlashCombatAvailable(player)) {
            return;
        }
        plugin.flashRuntime.engine.handleHappyGhastMountedSpeed(player);
        plugin.flashRuntime.engine.handleFlashTamedMountControl(event, player, room);
        plugin.flashRuntime.engine.handleUnstableMaceDisplacementLock(event, player, room);
        plugin.flashRuntime.engine.handleFlashHoeTrapMove(event, player, room);
        plugin.flashRuntime.engine.handleFlashFishingWaterTrapMove(event, player, room);
        plugin.flashRuntime.engine.handleSilentBootStep(event, player, room);
        plugin.flashRuntime.engine.handleShieldWindChargeAirBounceLanding(player, room);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityShootBow(EntityShootBowEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (event.getEntity() instanceof Player player && isFlashPreGameInteractionLocked(player)) {
            event.setCancelled(true);
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashGlobalMobBowShoot(event)) {
            return;
        }
        plugin.flashRuntime.engine.handleFlashBowShoot(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityLoadCrossbow(EntityLoadCrossbowEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (event.getEntity() instanceof Player player && isFlashPreGameInteractionLocked(player)) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleFlashCrossbowLoad(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerShieldDisable(PlayerShieldDisableEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleUnstableCoreShieldDisable(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.markFlashMonsterWaveProjectile(event.getEntity());
        if (event.getEntity().getShooter() instanceof Player player
                && isFlashPreGameInteractionLocked(player)
                && !(event.getEntity() instanceof EnderPearl && isEndFlashStartupPhase(player))) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleProjectileLaunch(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleDispenserLauncherFireballHit(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onCondensedSlimeBlockBreak(BlockBreakEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (isFlashPreGameInteractionLocked(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleCondensedSlimeBlockBreak(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onTmtBlockBreak(BlockBreakEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        Player player = event.getPlayer();
        if (isFlashPreGameInteractionLocked(player)) {
            event.setCancelled(true);
            return;
        }
        var room = plugin.flashRuntime.getPlayerRoom(player.getUniqueId());
        if (plugin.flashRuntime.engine.handleTmtBlockBreak(event, player, room)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleCoalPickaxeFireTrapBreak(event, player, room)) {
            return;
        }
        plugin.flashRuntime.engine.handlePseudoPoisonPotatoCropBreak(event, player, room);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onCoalPickaxeBlockBreak(BlockBreakEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (isFlashPreGameInteractionLocked(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleCoalPickaxeBreak(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockDamage(BlockDamageEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (isFlashPreGameInteractionLocked(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleFlashCustomBlockDamage(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashSoilBlockBreak(event);
        plugin.flashRuntime.engine.handleFlashPickaxeAreaBreak(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        Player player = event.getPlayer();
        if (isFlashPreGameInteractionLocked(player)) {
            event.setCancelled(true);
            return;
        }
        var room = plugin.flashRuntime.getPlayerRoom(player.getUniqueId());
        if (plugin.flashRuntime.engine.handleTmtBlockPlace(event, player, room)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashCoarseDirtPlace(event, player, room)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleFlashWetFarmlandCropPlace(event, player, room)) {
            return;
        }
        plugin.flashRuntime.engine.handleCondensedSlimeBlockPlace(event);
        plugin.flashRuntime.engine.handleJukeboxAuraPlace(event);
        plugin.flashRuntime.engine.handleFlashPlayerBlockPlace(event, player, room);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityTarget(EntityTargetEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashMonsterTarget(event);
        plugin.flashRuntime.engine.handleFlashTamedTarget(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        Player preGameAttacker = resolveAttackingPlayer(event.getDamager());
        if (isFlashPreGameInteractionLocked(preGameAttacker)
                || (event.getEntity() instanceof Player player && isFlashPreGameInteractionLocked(player))) {
            event.setCancelled(true);
            return;
        }
        if (plugin.flashRuntime.engine.cancelFlashMonsterWaveDamage(event)) {
            return;
        }
        Player attacker = resolveAttackingPlayer(event.getDamager());
        if (attacker != null && event.getEntity() instanceof LivingEntity victim
                && plugin.flashRuntime.hooks.handleEntityDamage(event, attacker, victim,
                plugin.flashRuntime.getPlayerRoom(attacker.getUniqueId()))) {
            return;
        }
        if (plugin.flashRuntime.engine.handleDispenserFireballExplosionDamage(event)) {
            return;
        }
        if (plugin.flashRuntime.engine.handleDispenserLauncherFireballDamage(event)) {
            return;
        }
        plugin.flashRuntime.engine.handleFlashGlobalSkeletonPayloadDamage(event);
        if (plugin.flashRuntime.engine.handleTntMinecartHoeHit(event)) {
            return;
        }
        plugin.flashRuntime.engine.handleFlashTamedDamage(event);
        plugin.flashRuntime.engine.handleCondensedEnderPearlEndermanDamage(event);
        plugin.flashRuntime.engine.handleFlashMobHeldWeaponDamage(event);

        if (attacker != null && event.getEntity() instanceof LivingEntity victim
                && plugin.flashRuntime.engine.isFlashCombatAvailable(attacker)) {
            var room = plugin.flashRuntime.getPlayerRoom(attacker.getUniqueId());
            plugin.flashRuntime.engine.prepareSpearKineticThreshold(attacker, room);
            plugin.flashRuntime.engine.applyMeleeUpgradeBonus(event, attacker, victim, room);
            plugin.flashRuntime.engine.rememberOwnerCombatTarget(attacker, victim);
            if (!event.isCancelled() && event.getDamage() > 0.0D && victim instanceof Player victimPlayer) {
                plugin.flashRuntime.engine.rememberOwnerCombatTarget(victimPlayer, attacker);
            }
        }
    }

    private Player resolveAttackingPlayer(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player player) {
            return player;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (event.getEntity() instanceof Player player && isFlashPreGameInteractionLocked(player)) {
            event.setCancelled(true);
            player.setFallDistance(0.0F);
            return;
        }
        plugin.flashRuntime.engine.handleDispenserFireballExplosionDamage(event);
        plugin.flashRuntime.engine.handleFlashGlobalSkeletonTntExplosionDamage(event);
        if (plugin.flashRuntime.engine.handleEndDragonRespawnCrystalDamage(event)) {
            return;
        }
        plugin.flashRuntime.engine.handleFlashEnderDragonDamage(event);
        plugin.flashRuntime.engine.handleHappyGhastChestplateDamage(event);
        plugin.flashRuntime.engine.handleTntArmorExplosionDamage(event);
        if (plugin.flashRuntime.engine.handleCondensedSlimeBlockFallDamage(event)) {
            return;
        }
        if (event.getEntity() instanceof Player player) {
            plugin.flashRuntime.engine.handleSilentBootFallDamage(event, player, plugin.flashRuntime.getPlayerRoom(player.getUniqueId()));
        }
        if (plugin.flashRuntime.engine.handleTotemArmorFatalDamage(event)) {
            return;
        }
        plugin.flashRuntime.engine.handleFlashTamedFallDamage(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleTmtPrimedSpawn(event);
        plugin.flashRuntime.engine.handleFlashLingeringCloudSpawn(event);
        plugin.flashRuntime.engine.handleFlashEnderDragonSpawn(event);
        plugin.flashRuntime.engine.handleFlashGlobalMobSpawn(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPiglinBarter(PiglinBarterEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashGlobalPiglinBarter(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleFlashGlobalMobDeath(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onExplosionPrime(ExplosionPrimeEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleTmtExplosionPrime(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleTmtEntityExplode(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleTmtBlockExplode(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityResurrect(EntityResurrectEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleTotemArmorResurrect(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleOwnerCrossDimensionTeleport(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockDispense(BlockDispenseEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleDispenserSwordWave(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPlayerFish(PlayerFishEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        if (isFlashPreGameInteractionLocked(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        plugin.flashRuntime.engine.handleFishingRodLength(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleBucketSwordChance(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerBucketFill(PlayerBucketFillEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleEnchantedBucketFill(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleUpdate(VehicleUpdateEvent event) {
        if (!plugin.flashRuntime.accepts(event)) return;
        plugin.flashRuntime.engine.handleHappyGhastHarnessSpeed(event);
    }
}
