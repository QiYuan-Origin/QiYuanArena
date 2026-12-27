package cn.qiyuan.arena;

import java.util.*;
import com.destroystokyo.paper.event.player.PlayerSetSpawnEvent;
import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.event.player.PlayerSwapWithEquipmentSlotEvent;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;

final class Events implements Listener {
    private final ArenaPlugin plugin;
    private final Commands commands;
    private final NamespacedKey draftShooter;
    private final Map<UUID,Location> lastPitPosition=new HashMap<>();
    Events(ArenaPlugin plugin,Commands commands){
        this.plugin=plugin;this.commands=commands;
        draftShooter=new NamespacedKey(plugin,"rogue-arrow-shooter");
    }
    private boolean standalone(){return plugin.getConfig().getBoolean("lobby.standalone",false);}
    private boolean lobbyWorld(World world){return standalone()&&world==plugin.games.lobbySpawn().getWorld();}
    private boolean guarded(Player p){
        return lobbyWorld(p.getWorld())&&!(p.getGameMode()==GameMode.CREATIVE&&p.hasPermission("arena.admin"));
    }
    private boolean inSettlement(Player p){
        Room r=plugin.games.room(p);
        return r!=null&&r.state==Room.State.RESETTING&&r.world==p.getWorld();
    }
    static boolean draft(Room room){
        return room!=null&&Loadouts.ROGUE.equals(room.matchKey);
    }
    static boolean choosing(Room room,UUID player){
        // Eliminated members are still entitled to a card. External spectators never are.
        return draft(room)&&room.state==Room.State.RESETTING&&room.rogue!=null&&room.rogue.choosing()
                &&room.members.containsKey(player)&&!room.spectators.contains(player)&&!room.exited.contains(player);
    }
    static boolean dropAction(InventoryAction action){
        return switch(action){
            case DROP_ALL_CURSOR,DROP_ONE_CURSOR,DROP_ALL_SLOT,DROP_ONE_SLOT -> true;
            default -> false;
        };
    }
    static boolean drawClick(ClickType click){
        return click==ClickType.LEFT||click==ClickType.RIGHT;
    }
    private static boolean blockedInventory(Room room,UUID id,org.bukkit.inventory.Inventory top){
        if(room==null)return false;
        if(PitMap.active(room)&&top.getType()==InventoryType.ENDER_CHEST)return true;
        if(!draft(room))return false;
        if(top.getHolder() instanceof Menus.Page page){
            if("rogue-draw".equals(page.kind))return !choosing(room,id)||!page.owner.equals(id);
            return choosing(room,id)||page.adminKit!=null||"layout-edit".equals(page.kind);
        }
        // Vanilla player inventory is a CRAFTING view. Block shared storage and workstations
        // even if a plugin opens them without a preceding block interaction.
        return room.state!=Room.State.PLAYING||top.getType()!=InventoryType.CRAFTING;
    }
    void feedLobby(Player p){
        if(!p.isDead()&&plugin.states.inArenaLobby(p))PlayerStates.replenish(p);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void food(FoodLevelChangeEvent e){
        if(!(e.getEntity() instanceof Player p))return;
        if(inSettlement(p))e.setCancelled(true);
        else if(plugin.states.inArenaLobby(p)){e.setCancelled(true);feedLobby(p);}
        else if(!e.isCancelled()&&e.getFoodLevel()<p.getFoodLevel()){
            int current=p.getFoodLevel();
            int debit=Games.removableFood(current,current-e.getFoodLevel(),plugin.games.minimumFood(p));
            if(debit==0)e.setCancelled(true);
            else e.setFoodLevel(current-debit);
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void exhaustion(EntityExhaustionEvent e){
        if(e.getEntity() instanceof Player p && (plugin.states.inArenaLobby(p)||inSettlement(p)))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void regain(EntityRegainHealthEvent e){
        if(e.getEntity() instanceof Player p&&inSettlement(p))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void consume(PlayerItemConsumeEvent e){
        if(inSettlement(e.getPlayer()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void changeEquipment(PlayerSwapWithEquipmentSlotEvent e){
        if(plugin.hotbar.owns(e.getItemToSwap())||plugin.hotbar.owns(e.getItemInHand())
                ||choosing(plugin.games.room(e.getPlayer()),e.getPlayer().getUniqueId()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void wearEquipment(PlayerItemDamageEvent e){
        if(plugin.hotbar.owns(e.getItem()))e.setCancelled(true);
    }
    @EventHandler public void worldChange(PlayerChangedWorldEvent e){
        lastPitPosition.remove(e.getPlayer().getUniqueId());
        Player p=e.getPlayer();plugin.menus.cancelEnchantmentEdit(p);plugin.input.cancel(p,false);plugin.settings.applySky(p);feedLobby(p);
    }
    private void arrive(Player p){
        if(!standalone()||p.isDead()||plugin.games.room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId()))return;
        plugin.games.lobby(p);
        feedLobby(p);
        if(guarded(p))p.setGameMode(GameMode.ADVENTURE);
        p.setFallDistance(0);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void guardOpen(InventoryOpenEvent e){
        if(e.getPlayer() instanceof Player p&&blockedInventory(plugin.games.room(p),p.getUniqueId(),e.getInventory()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void open(InventoryOpenEvent e){
        if(e.getPlayer() instanceof Player p)plugin.menus.cancelEnchantmentEdit(p);
    }
    @EventHandler public void close(InventoryCloseEvent e){
        if(e.getPlayer() instanceof Player p&&e.getInventory().getType()==InventoryType.CRAFTING)
            plugin.positions.observe(p);
        if(e.getPlayer() instanceof Player p&&e.getInventory().getHolder() instanceof Menus.Page page&&page.adminKit!=null){
            plugin.menus.clearAdminCursor(p);
            page.adminKit.settle();
        }
        if(e.getPlayer() instanceof Player p&&plugin.hotbar.locked(p))plugin.hotbar.finishMove(p);
        if(e.getReason()==InventoryCloseEvent.Reason.PLAYER&&e.getInventory().getHolder() instanceof Menus.Page&&e.getPlayer() instanceof Player p)
            plugin.audio.play(p,"close");
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e){
        if(!(e.getWhoClicked() instanceof Player p))return;
        Room r=plugin.games.room(p);
        if(blockedInventory(r,p.getUniqueId(),e.getView().getTopInventory())||draft(r)&&dropAction(e.getAction())){
            e.setCancelled(true);return;
        }
        if(e.getView().getTopInventory().getHolder() instanceof Menus.Page edit && edit.kind.equals("layout-edit")
                && e.getClickedInventory()!=edit.inventory){
            e.setCancelled(true);
            return;
        }
        if(e.getView().getTopInventory().getHolder() instanceof Menus.Page page){
            // Cancel BEFORE dispatch: a page transition must never expose a movable decoration.
            e.setCancelled(true);
            if(!page.owner.equals(p.getUniqueId()))return;
            if("rogue-draw".equals(page.kind)&&(!choosing(r,p.getUniqueId())||!drawClick(e.getClick())))return;
            if(page.adminKit!=null&&plugin.menus.adminKitClick(p,page,e))return;
            if(e.getClickedInventory()!=page.inventory)return;
            if(!e.isLeftClick()&&!e.isRightClick())return;
            if(page.pending)return;
            var action=page.actions.get(e.getRawSlot());
            if(action==null){
                if(e.getCurrentItem()==null||e.getCurrentItem().isEmpty())return;
                String sound=page.sounds.getOrDefault(e.getRawSlot(),"click");
                if(!sound.equals("silent"))plugin.audio.play(p,sound);
                return;
            }
            page.pending=true;
            Bukkit.getScheduler().runTask(plugin,()->{
                page.pending=false;
                if(!p.isOnline()||p.getOpenInventory().getTopInventory().getHolder()!=page)return;
                try{int raw=e.getRawSlot();
                    if(!page.kind.equals("arena-sound"))plugin.audio.play(p,Studio.cue(page,raw));
                    String sound=page.sounds.get(raw);
                    action.accept(e);
                    if(sound!=null)plugin.audio.override(p,sound);}catch(IllegalArgumentException|IllegalStateException ex){plugin.text.error(p,ex.getMessage()==null?"操作未成功。":ex.getMessage());}
            });
            return;
        }
        if(plugin.maps.tools.containsKey(p.getUniqueId()))e.setCancelled(true);
        if(plugin.hotbar.locked(p)){
            if(plugin.hotbar.move(p,e))return;
            if(plugin.hotbar.owns(e.getCurrentItem())||plugin.hotbar.owns(e.getCursor())
                    ||e.getClick()==ClickType.NUMBER_KEY||e.isShiftClick()||e.getClick()==ClickType.SWAP_OFFHAND
                    ||e.getClickedInventory()==p.getInventory()&&plugin.hotbar.reserved(p,e.getSlot()))e.setCancelled(true);
        }
        if(r!=null&&r.state!=Room.State.PLAYING)e.setCancelled(true);
    }
    private Room activePvpRoom(Player player){
        Room room=plugin.games.room(player);
        return room!=null&&room.matchMode>=0&&room.state==Room.State.PLAYING&&room.world==player.getWorld()?room:null;
    }
    static boolean craftingBlocked(Room room){
        return room!=null&&room.state==Room.State.PLAYING&&(BedWars.active(room)||draft(room)||!room.pvp.crafting());
    }
    static boolean placingBlocked(Room room){
        return room!=null&&room.matchMode>=0&&room.state==Room.State.PLAYING&&!PitMap.active(room)&&(draft(room)||!room.pvp.placing());
    }
    static boolean miningBlocked(Room room){
        return room!=null&&room.matchMode>=0&&room.state==Room.State.PLAYING&&!PitMap.active(room)&&(draft(room)||!room.pvp.mining());
    }
    private boolean craftingBlocked(Player player){return craftingBlocked(activePvpRoom(player));}
    private boolean placingBlocked(Player player){return placingBlocked(activePvpRoom(player));}
    private boolean miningBlocked(Player player){return miningBlocked(activePvpRoom(player));}
    @EventHandler(priority=EventPriority.HIGHEST) public void prepareCraft(PrepareItemCraftEvent event){
        if(event.getViewers().stream().filter(Player.class::isInstance).map(Player.class::cast)
                .anyMatch(this::craftingBlocked))event.getInventory().setResult(null);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void craft(CraftItemEvent event){
        if(event.getWhoClicked() instanceof Player player&&craftingBlocked(player))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent e){
        if(e.getWhoClicked() instanceof Player p&&blockedInventory(plugin.games.room(p),p.getUniqueId(),e.getView().getTopInventory())){
            e.setCancelled(true);return;
        }
        if(e.getView().getTopInventory().getHolder() instanceof Menus.Page page){
            e.setCancelled(true);
            if(page.adminKit!=null&&e.getWhoClicked() instanceof Player p&&page.owner.equals(p.getUniqueId()))
                plugin.menus.adminKitDrag(p,page,e);
            if(page.kind.equals("layout-edit")&&e.getWhoClicked() instanceof Player p&&page.owner.equals(p.getUniqueId()))
                plugin.loadouts.drag(p,page,e.getRawSlots());
            return;
        }
        if(e.getWhoClicked() instanceof Player player&&plugin.hotbar.locked(player)&&plugin.hotbar.canDrag(player,e))return;
        if(plugin.maps.tools.containsKey(e.getWhoClicked().getUniqueId())||e.getWhoClicked() instanceof Player p&&plugin.hotbar.locked(p)&&(plugin.hotbar.owns(e.getOldCursor())||e.getRawSlots().stream().anyMatch(raw->e.getView().getInventory(raw)==p.getInventory()&&(plugin.hotbar.owns(p.getInventory().getItem(e.getView().convertSlot(raw)))||plugin.hotbar.reserved(p,e.getView().convertSlot(raw))))))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void remember(InventoryClickEvent e){
        if(e.getWhoClicked() instanceof Player p&&!(e.getView().getTopInventory().getHolder() instanceof Menus.Page)){
            if(plugin.hotbar.locked(p))plugin.hotbar.observe(p);
            else if(e.getClickedInventory() instanceof org.bukkit.inventory.PlayerInventory)plugin.positions.observe(p);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void rememberDrag(InventoryDragEvent e){
        if(e.getWhoClicked() instanceof Player p){
            if(plugin.hotbar.locked(p))plugin.hotbar.observe(p);else plugin.positions.observe(p);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void rememberSwap(PlayerSwapHandItemsEvent e){
        plugin.positions.observe(e.getPlayer());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void chat(AsyncChatEvent e){
        Player p=e.getPlayer();
        if(!plugin.input.active(p)){
            if(plugin.partyChat.intercept(e))return;
            var renderer=plugin.text.chat(p.getUniqueId(),Nicknames.name(p));
            if(renderer!=null)e.renderer(renderer);
            else {
                String shown=plugin.nicks.alias(p.getUniqueId());
                if(shown!=null){
                    var existing=e.renderer();
                    var alias=net.kyori.adventure.text.Component.text(shown);
                    e.renderer((source,display,message,viewer)->existing.render(source,alias,message,viewer));
                }
            }
            return;
        }
        e.setCancelled(true);
        String value=PlainTextComponentSerializer.plainText().serialize(e.message());Bukkit.getScheduler().runTask(plugin,()->plugin.input.accept(p,value));
    }
    @EventHandler public void sneak(PlayerToggleSneakEvent e){if(e.isSneaking()&&plugin.input.active(e.getPlayer()))plugin.input.cancel(e.getPlayer(),true);}
    @EventHandler(ignoreCancelled=true) public void move(PlayerMoveEvent e){
        Location anchor=plugin.input.anchor(e.getPlayer());Room r=plugin.games.room(e.getPlayer());
        if(pitMoveBlocked(r,e.getPlayer(),e.getTo())||e.hasChangedPosition()&&choosing(r,e.getPlayer().getUniqueId())){
            e.setCancelled(true);return;
        }
        if(e.getTo().getY()<e.getFrom().getWorld().getMinHeight()+4&&lobbyWorld(e.getTo().getWorld())){
            e.getPlayer().setFallDistance(0);e.setTo(plugin.games.lobbySpawn());return;
        }
        if(anchor==null&&r!=null&&r.state==Room.State.COPYING)anchor=e.getFrom();
        if(anchor!=null&&e.hasChangedPosition()){Location target=anchor.clone();target.setYaw(e.getTo().getYaw());target.setPitch(e.getTo().getPitch());e.setTo(target);}
    }
    private ArenaAdvancements progress;
    private boolean unlockVanillaAdvancements(){
        return standalone()&&plugin.getConfig().getBoolean("lobby.unlock-advancements",true);
    }
    private void unlock(Player player){
        boolean vanilla=unlockVanillaAdvancements();
        try{
            if(progress==null)progress=new ArenaAdvancements();
            progress.unlock(player,key->plugin.flashRuntime.advancements.owns(key)
                    ||vanilla&&key.getNamespace().equals(NamespacedKey.MINECRAFT));
        }catch(ReflectiveOperationException|RuntimeException failure){
            plugin.getLogger().log(java.util.logging.Level.SEVERE,"无法静默解锁进度",failure);
        }
    }
    @EventHandler public void advancementDataReloaded(ServerResourcesReloadedEvent e){
        plugin.flashRuntime.advancements.loadAdvancements();
        Bukkit.getOnlinePlayers().forEach(this::unlock);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void advancement(PlayerAdvancementDoneEvent e){
        NamespacedKey key=e.getAdvancement().getKey();
        if(plugin.flashRuntime.advancements.owns(key)
                ||unlockVanillaAdvancements()&&key.getNamespace().equals(NamespacedKey.MINECRAFT))e.message(null);
    }
    @EventHandler(priority=EventPriority.LOWEST) public void join(PlayerJoinEvent e){
        unlock(e.getPlayer());
        if(standalone())e.joinMessage(plugin.text.render(plugin.text.message("player-join"),Map.of("player",Nicknames.name(e.getPlayer()))));
        Player p=e.getPlayer();Bukkit.getScheduler().runTask(plugin,()->{
            if(!p.isOnline())return;
            try{plugin.hotbar.release(p);if(plugin.states.pending(p.getUniqueId()))plugin.states.restore(p);arrive(p);plugin.settings.joined(p);plugin.hotbar.refresh(p);plugin.hud.refresh(p);plugin.hud.request(p);plugin.audio.join(p);}catch(RuntimeException ex){plugin.getLogger().severe(ex.toString());p.kick(plugin.text.parse(plugin.text.localize("竞技场状态恢复失败，请联系管理员。原状态文件已保留。")));}
        });
    }
    @EventHandler public void quit(PlayerQuitEvent e){
        lastPitPosition.remove(e.getPlayer().getUniqueId());
        if(standalone())e.quitMessage(plugin.text.render(plugin.text.message("player-quit"),Map.of("player",Nicknames.name(e.getPlayer()))));
        Player p=e.getPlayer();plugin.menus.cancelEnchantmentEdit(p);plugin.loadouts.clearCursor(p);plugin.input.cancel(p,false);
        if(plugin.games.room(p)!=null)try{plugin.games.leave(p,true);}
        catch(RuntimeException error){
            plugin.getLogger().log(java.util.logging.Level.SEVERE,"Arena disconnect recovery: "+p.getUniqueId(),error);
        }
        if(plugin.maps.editors.containsKey(p.getUniqueId()))plugin.maps.exit(p);
        plugin.hotbar.release(p);
        plugin.positions.stop(p);plugin.settings.clear(p);plugin.lobby.quit(p);plugin.parties.disconnect(p);plugin.hud.remove(p);plugin.hud.loaded.remove(p.getUniqueId());plugin.audio.quit(p);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void damage(EntityDamageEvent e){
        if(e.getEntity() instanceof EnderCrystal crystal){
            Room room=world(crystal.getWorld());
            if(room!=null){
                Entity source=e.getDamageSource().getCausingEntity();
                if(!editable(room,crystal.getLocation().getBlock())||source instanceof Player p&&!fighter(room,p))e.setCancelled(true);
            }
            return;
        }
        if(!(e.getEntity() instanceof Player victim))return;
        if(lobbyWorld(victim.getWorld())){
            e.setCancelled(true);
            if(e.getCause()==EntityDamageEvent.DamageCause.VOID)plugin.games.lobby(victim);
            return;
        }
        if(plugin.hotbar.locked(victim)&&plugin.games.room(victim)==null){e.setCancelled(true);return;}
        if(plugin.maps.editors.containsKey(victim.getUniqueId())){e.setCancelled(true);return;}
        Room r=plugin.games.room(victim);
        Entity source=e.getDamageSource().getCausingEntity();
        UUID attacker=source instanceof Player?source.getUniqueId():null;
        Room attackRoom=attacker==null?null:plugin.games.room(attacker);
        if(r==null){if(attackRoom!=null)e.setCancelled(true);return;}
        if(r.state!=Room.State.PLAYING||r.monsterWave!=null&&r.settling||!r.alive.contains(victim.getUniqueId())){e.setCancelled(true);return;}
        if(BedWars.active(r)&&(!fighter(r,victim)||r.preparing()||r.settling
                ||source instanceof Player player&&!fighter(r,player))){e.setCancelled(true);return;}
        if(attacker!=null){
            if(attackRoom!=r||!r.alive.contains(attacker)){e.setCancelled(true);return;}
            if(!BedWars.active(r))r.protection.remove(attacker);
            boolean sameTeam=Objects.equals(r.members.get(victim.getUniqueId()),r.members.get(attacker))&&!attacker.equals(victim.getUniqueId());
            if(!r.friendlyFire&&sameTeam){
                if(r.duel==Room.Duel.FLASH)e.setDamage(0.0D);
                else{e.setCancelled(true);return;}
            }
        }
        if(plugin.games.protectedNow(r,victim.getUniqueId())
                &&!(BedWars.active(r)&&e.getCause()==EntityDamageEvent.DamageCause.VOID))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void death(PlayerDeathEvent e){
        if(plugin.profiles.protectTrainingDeath(e))return;
        Player p=e.getEntity();plugin.menus.cancelEnchantmentEdit(p);plugin.input.cancel(p,false);Room r=plugin.games.room(p);if(r==null)return;
        RoundBriefing.Stats snapshot=r.state==Room.State.PLAYING&&r.alive.contains(p.getUniqueId())?RoundBriefing.captureDeath(p):null;
        var carried=r.rogue==null?null:SlotMemory.snapshot(p);
        boolean bedRespawn=Games.bedRespawn(r,p.getUniqueId())&&BedWarsEvents.bedPresent(r,r.members.get(p.getUniqueId()));
        var selectedDrops=!BedWars.active(r)&&!draft(r)&&r.state==Room.State.PLAYING&&r.alive.contains(p.getUniqueId())
                ?PvpDrops.select(new ArrayList<>(e.getDrops()),r.pvp.playerDropChance()):List.<org.bukkit.inventory.ItemStack>of();
        var scatter=PvpDrops.scatter(p,r.pvp);
        e.getDrops().clear();e.setDroppedExp(0);e.setKeepInventory(false);e.setKeepLevel(true);e.deathMessage(null);
        Player killer=e.getDamageSource().getCausingEntity() instanceof Player attacker?attacker:p.getKiller();
        UUID killerId=killer==null?null:killer.getUniqueId();
        if(killerId==null&&p.getLastDamageCause()!=null
                &&p.getLastDamageCause().getDamageSource().getCausingEntity() instanceof Player lastAttacker)
            killerId=lastAttacker.getUniqueId();
        UUID victimId=p.getUniqueId(),credited=killerId;int generation=r.generation;
        // Drops must be cleared synchronously before CraftEventFactory spawns them. A later
        // listener may still cancel death, so commit Arena scoring only after dispatch finishes.
        Bukkit.getScheduler().runTask(plugin,()->{
            if(e.isCancelled()||plugin.games.room(victimId)!=r||r.generation!=generation
                ||r.state!=Room.State.PLAYING||!r.alive.contains(victimId))return;
            if(scatter.origin().getWorld()==r.world&&!r.preparing())scatter.spawn(selectedDrops);
            if(carried!=null)plugin.positions.captureRogue(r,victimId,carried);
            plugin.games.death(r,victimId,credited,snapshot,bedRespawn);
        });
    }
    @EventHandler public void respawn(PlayerRespawnEvent e){
        Player p=e.getPlayer();Room r=plugin.games.room(p);
        int generation=r==null?-1:r.generation;
        if(r!=null&&r.world!=null)e.setRespawnLocation(plugin.maps.location(r,-1));
        else if(standalone())e.setRespawnLocation(plugin.games.lobbySpawn());
        Bukkit.getScheduler().runTask(plugin,()->{
            Room current=plugin.games.room(p);
            plugin.settings.applySky(p);
            // A delayed respawn callback must not turn an already re-equipped fighter into a spectator.
            if(current!=null&&(current!=r||current.generation!=generation
                    ||skipRespawnSpectator(current,p.getUniqueId())))return;
            if(current!=null){p.setGameMode(GameMode.SPECTATOR);plugin.settings.visibility(p);if(current.world==null)plugin.games.lobby(p);}
            else if(plugin.states.pending(p.getUniqueId()))plugin.states.restore(p);
            else if(standalone()&&p.isOnline()){arrive(p);plugin.hotbar.refresh(p);}
        });
    }
    static boolean skipRespawnSpectator(Room room,UUID id){
        if(BedWars.active(room)&&room.alive.contains(id))return true;
        if(!draft(room)&&!PitMap.active(room))return false;
        // An eliminated player's next-tick respawn must not undo the draft host's mode
        // change, or close a newly opened page. During a live round only actual survivors stay put.
        return choosing(room,id)||room.state==Room.State.COPYING
                ||room.state==Room.State.PLAYING&&room.alive.contains(id);
    }
    static boolean fighter(Room r,Player p){
        return r.state==Room.State.PLAYING&&r.world==p.getWorld()&&r.alive.contains(p.getUniqueId())
                &&r.members.containsKey(p.getUniqueId())&&!r.spectators.contains(p.getUniqueId())
                &&!p.isDead()&&p.getGameMode()!=GameMode.SPECTATOR;
    }
    private boolean editable(Room r,Block target){
        // BedWars allows only the explicit wool / bed / defence paths below. Environmental
        // changes, buckets, pistons, crystals and item frames must not inherit PvP terrain access.
        return !BedWars.active(r)&&!draft(r)&&r.world==target.getWorld()&&r.state==Room.State.PLAYING&&r.editable(plugin.duels.bounds(r),target);
    }
    private boolean canModify(Player p,Block target){
        if(lobbyWorld(target.getWorld()))return p.getGameMode()==GameMode.CREATIVE&&p.hasPermission("arena.admin");
        Room r=plugin.games.room(p);
        return r==null?world(target.getWorld())==null:fighter(r,p)&&(!PitMap.active(r)||!r.preparing())&&editable(r,target);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void place(BlockPlaceEvent e){
        Room r=plugin.games.room(e.getPlayer());
        if(BedWars.active(r)){
            if(!BedWarsEvents.canPlace(r,e))e.setCancelled(true);
            return;
        }
        if(StudioKits.goldenHead(e.getItemInHand())||placingBlocked(e.getPlayer())||!canModify(e.getPlayer(),e.getBlockPlaced())||e instanceof BlockMultiPlaceEvent multi
                &&multi.getReplacedBlockStates().stream().anyMatch(state->!canModify(e.getPlayer(),state.getBlock())))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void breakBlock(BlockBreakEvent e){
        Room r=plugin.games.room(e.getPlayer());
        if(BedWars.active(r)){
            if(!BedWarsEvents.canMine(r,e.getPlayer(),e.getBlock()))e.setCancelled(true);
            else{e.setDropItems(false);e.setExpToDrop(0);}
            return;
        }
        if(miningBlocked(e.getPlayer())||!canModify(e.getPlayer(),e.getBlock()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void bucketFill(PlayerBucketFillEvent e){if(!canModify(e.getPlayer(),e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void bucketEmpty(PlayerBucketEmptyEvent e){if(placingBlocked(e.getPlayer())||!canModify(e.getPlayer(),e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void bedSpawn(PlayerSetSpawnEvent e){
        if(e.getCause()==PlayerSetSpawnEvent.Cause.BED&&PitMap.active(plugin.games.room(e.getPlayer())))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void bedSleep(PlayerBedEnterEvent e){
        if(PitMap.active(plugin.games.room(e.getPlayer())))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void entityPlace(EntityPlaceEvent e){
        if(lobbyWorld(e.getEntity().getWorld())&&(e.getPlayer()==null||guarded(e.getPlayer()))){e.setCancelled(true);return;}
        Room r=world(e.getEntity().getWorld());
        if(r==null)return;
        // getBlock() is the support. A crystal on the protected Y=-11 floor occupies Y=-10.
        Player player=e.getPlayer();
        if(player==null||placingBlocked(r)||!fighter(r,player)||!editable(r,e.getEntity().getLocation().getBlock())
                ||PitMap.active(r)&&(r.preparing()||!pitContains(r.pit.bounds(),e.getEntity().getBoundingBox())))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void hangingPlace(HangingPlaceEvent e){
        if(lobbyWorld(e.getEntity().getWorld())&&(e.getPlayer()==null||guarded(e.getPlayer()))){e.setCancelled(true);return;}
        Room r=world(e.getEntity().getWorld());
        if(r==null)return;
        Player player=e.getPlayer();
        if(player==null||placingBlocked(r)||!fighter(r,player)||!editable(r,e.getEntity().getLocation().getBlock()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void interact(PlayerInteractEvent e){
        Player p=e.getPlayer();
        if(plugin.profiles.borrowing(p)){
            // Let the native offhand use own the launch, movement inheritance, cooldown and consumption.
            if(e.getHand()==EquipmentSlot.OFF_HAND&&e.getAction().isRightClick()&&plugin.profiles.validWind(p,e.getItem())){
                e.setUseInteractedBlock(Event.Result.DENY);
                e.setUseItemInHand(Event.Result.ALLOW);
            }else e.setCancelled(true);
            return;
        }
        if(e.getHand()==EquipmentSlot.HAND&&(e.getAction().isRightClick()||e.getAction().isLeftClick())&&e.hasItem()&&plugin.hotbar.owns(e.getItem())){
            e.setCancelled(true);try{plugin.hotbar.use(p,e.getItem(),e.getAction().isRightClick());}catch(IllegalArgumentException|IllegalStateException ex){plugin.text.error(p,ex.getMessage());}return;
        }
        if(e.getHand()==EquipmentSlot.HAND&&e.getAction().isRightClick()&&e.hasItem()){
            var meta=Objects.requireNonNull(e.getItem()).getItemMeta();String action=meta.getPersistentDataContainer().get(plugin.menus.toolKey,PersistentDataType.STRING);
            if(action!=null){e.setCancelled(true);try{plugin.maps.useTool(p,action);}catch(RuntimeException ex){plugin.text.error(p,ex.getMessage());}return;}
        }
        if(guarded(p)){e.setCancelled(true);return;}
        Room r=plugin.games.room(p);if(r==null){if(world(p.getWorld())!=null)e.setCancelled(true);return;}
        if(!fighter(r,p)){e.setCancelled(true);return;}
        if(BedWars.active(r)){BedWarsEvents.interact(r,e);return;}
        if(placingBlocked(r)&&e.getAction().isRightClick()&&e.hasItem()
                &&e.getItem().getType().name().endsWith("_SPAWN_EGG")){e.setCancelled(true);return;}
        if(e.getAction()==Action.RIGHT_CLICK_BLOCK && e.getHand()!=null && StudioKits.goldenHead(e.getItem())){
            // Native head placement takes precedence over eating when targeting terrain.
            if(e.useItemInHand()!=Event.Result.DENY && !p.hasActiveItem())p.startUsingItem(e.getHand());
            e.setCancelled(true);
            return;
        }
        Block clicked=e.getClickedBlock();if(clicked==null)return;
        if(draft(r)&&e.getAction()==Action.RIGHT_CLICK_BLOCK){
            // Direct deposits into pots or shelves have no InventoryOpenEvent.
            if(clicked.getState(false) instanceof org.bukkit.inventory.InventoryHolder
                    ||clicked.getType()==Material.ENDER_CHEST)e.setUseInteractedBlock(Event.Result.DENY);
            return;
        }
        if(PitMap.active(r)){
            if(r.preparing()){e.setCancelled(true);return;}
            // Allow clicking a bedrock face as a support. The place/bucket
            // handlers check the actual destination, including both halves of a door or bed.
            if(e.getAction()==Action.PHYSICAL&&!editable(r,clicked))e.setCancelled(true);
            return;
        }
        if(e.getAction()==Action.RIGHT_CLICK_BLOCK&&e.getMaterial()==Material.END_CRYSTAL
                &&(clicked.getType()==Material.OBSIDIAN||clicked.getType()==Material.BEDROCK)){
            if(!editable(r,clicked.getRelative(BlockFace.UP)))e.setCancelled(true);
            return;
        }
        if(!editable(r,clicked)){
            if(e.getAction()==Action.PHYSICAL||clicked.getState() instanceof org.bukkit.block.Container)e.setCancelled(true);
            else if(e.getAction()==Action.RIGHT_CLICK_BLOCK&&plugin.duels.bounds(r).square()){
                var data=clicked.getBlockData();
                String item=e.getMaterial().name();
                if(data instanceof org.bukkit.block.data.Openable||data instanceof org.bukkit.block.data.Powerable
                        ||data instanceof org.bukkit.block.data.type.Bed||clicked.getType()==Material.RESPAWN_ANCHOR
                        ||item.endsWith("_SHOVEL")||item.endsWith("_HOE")||item.endsWith("_AXE"))e.setCancelled(true);
            }
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void entityInteract(PlayerInteractEntityEvent e){
        Player p=e.getPlayer();
        if(draft(plugin.games.room(p))){e.setCancelled(true);return;}
        if(e.getHand()==EquipmentSlot.HAND&&p.isSneaking()&&e.getRightClicked() instanceof Player viewed
                &&plugin.profiles.inspect(p,viewed)){e.setCancelled(true);return;}
        if(e.getHand()==EquipmentSlot.HAND&&lobbyWorld(p.getWorld())&&e.getRightClicked() instanceof Player target
                &&plugin.games.room(p)==null&&plugin.hotbar.isChallenge(p)){
            e.setCancelled(true);
            try{plugin.hotbar.challenge(p,target);}
            catch(IllegalArgumentException|IllegalStateException ex){plugin.text.error(p,ex.getMessage());}
            return;
        }
        if(placingBlocked(p)&&p.getInventory().getItem(e.getHand()).getType().name().endsWith("_SPAWN_EGG")){e.setCancelled(true);return;}
        if(plugin.hotbar.owns(p.getInventory().getItem(e.getHand()))){e.setCancelled(true);return;}
        Room r=plugin.games.room(e.getPlayer());if(r!=null&&(!canModify(e.getPlayer(),e.getRightClicked().getLocation().getBlock())||e.getRightClicked() instanceof AbstractVillager))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void preciseEntityInteract(PlayerInteractAtEntityEvent e){entityInteract(e);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void armorStand(PlayerArmorStandManipulateEvent e){
        Room r=plugin.games.room(e.getPlayer());
        if(draft(r)||PitMap.active(r)&&!canModify(e.getPlayer(),e.getRightClicked().getLocation().getBlock()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void drop(PlayerDropItemEvent e){
        Room r=plugin.games.room(e.getPlayer());
        if(plugin.hotbar.owns(e.getItemDrop().getItemStack())||plugin.maps.editors.containsKey(e.getPlayer().getUniqueId())
                ||r!=null&&(r.state!=Room.State.PLAYING||!r.alive.contains(e.getPlayer().getUniqueId())||BedWars.active(r)||draft(r)))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void pickup(EntityPickupItemEvent e){
        if(e.getEntity() instanceof Player p){
            Room r=plugin.games.room(p);
            if(plugin.hotbar.locked(p)||plugin.maps.editors.containsKey(p.getUniqueId())
                    ||r!=null&&(r.state!=Room.State.PLAYING||!r.alive.contains(p.getUniqueId())||BedWars.active(r)||draft(r)))e.setCancelled(true);
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void looseDraftItems(ItemSpawnEvent e){
        // Includes cursor/crafting leftovers emitted by a native close with a full inventory.
        if(draft(world(e.getEntity().getWorld())))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void draftArrow(PlayerPickupArrowEvent e){
        Player p=e.getPlayer();
        Room r=plugin.games.room(p);
        // Deflections can change the current owner. Only the player who spent the arrow may recover it.
        if(draft(r)&&(!fighter(r,p)||r.preparing()||!p.getUniqueId().toString().equals(
                e.getArrow().getPersistentDataContainer().get(draftShooter,PersistentDataType.STRING))))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void draftProjectile(ProjectileLaunchEvent e){
        if(!(e.getEntity().getShooter() instanceof Player p))return;
        Room r=plugin.games.room(p);
        if(!draft(r))return;
        if(!fighter(r,p)||r.preparing())e.setCancelled(true);
        else if(e.getEntity() instanceof AbstractArrow arrow)
            arrow.getPersistentDataContainer().set(draftShooter,PersistentDataType.STRING,p.getUniqueId().toString());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void draftImpact(ProjectileHitEvent e){
        if(!(e.getEntity().getShooter() instanceof Player p))return;
        Room r=plugin.games.room(p);
        if(draft(r)&&r.world==e.getEntity().getWorld()&&r.state==Room.State.RESETTING){
            e.setCancelled(true);
            e.getEntity().remove();
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void swap(PlayerSwapHandItemsEvent e){Player p=e.getPlayer();Room r=plugin.games.room(p);if(plugin.hotbar.reserved(p,p.getInventory().getHeldItemSlot())||plugin.hotbar.owns(e.getMainHandItem())||plugin.hotbar.owns(e.getOffHandItem())||plugin.maps.editors.containsKey(e.getPlayer().getUniqueId())||r!=null&&r.state!=Room.State.PLAYING)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterChild(com.destroystokyo.paper.event.entity.EntityAddToWorldEvent event){
        Entity child=event.getEntity();
        if(!(child instanceof Vex||child instanceof EvokerFangs||child instanceof AreaEffectCloud
                ||child instanceof Projectile||child instanceof TNTPrimed))return;
        Room r=world(child.getWorld());
        if(r!=null&&r.monsterWave!=null)r.monsterWave.inherit(child);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterSplash(PotionSplashEvent event){
        Room r=world(event.getEntity().getWorld());
        if(draft(r)&&r.state!=Room.State.PLAYING){event.setCancelled(true);return;}
        if(r==null||r.monsterWave==null||event.getEntity().getShooter() instanceof Player)return;
        var wave=r.monsterWave;
        int team=wave.sideOf(event.getEntity());
        if(team<0)return;
        for(LivingEntity target:event.getAffectedEntities())
            if(team==wave.sideOf(target))event.setIntensity(target,0);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterCloud(AreaEffectCloudApplyEvent event){
        Room r=world(event.getEntity().getWorld());
        if(r==null||r.monsterWave==null||event.getEntity().getSource() instanceof Player)return;
        var wave=r.monsterWave;
        int team=wave.sideOf(event.getEntity());
        if(team>=0)event.getAffectedEntities().removeIf(target->team==wave.sideOf(target));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterProjectile(ProjectileHitEvent event){
        if(event.getHitEntity()==null||event.getEntity().getShooter() instanceof Player)return;
        Room r=world(event.getEntity().getWorld());
        if(r==null||r.monsterWave==null)return;
        var wave=r.monsterWave;
        int team=wave.sideOf(event.getEntity());
        if(team>=0&&team==wave.sideOf(event.getHitEntity()))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterTarget(EntityTargetLivingEntityEvent event){
        Room r=world(event.getEntity().getWorld());
        if(r==null||r.monsterWave==null||event.getTarget()==null)return;
        var wave=r.monsterWave;
        if(event.getEntity() instanceof Vex vex&&!wave.owns(vex))wave.inherit(vex);
        if((wave.owns(event.getEntity())||event.getEntity() instanceof Vex)
                &&!wave.validTarget(event.getEntity(),event.getTarget()))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterFriendlyFire(EntityDamageByEntityEvent event){
        Entity victim=event.getEntity();
        if(!(victim instanceof Mob)&&!(victim instanceof Player))return;
        Room r=world(victim.getWorld());
        if(r==null||r.monsterWave==null)return;
        var wave=r.monsterWave;
        Entity source=event.getDamageSource().getCausingEntity();
        int attacker=wave.sideOf(event.getDamager());
        if(attacker<0)attacker=wave.sideOf(source);
        // Owner may not yet be available on the first tick of a summon. Never
        // permit an unassigned summon to hit someone while its side is unknown.
        if(attacker<0&&(event.getDamager() instanceof Vex||event.getDamager() instanceof EvokerFangs
                ||source instanceof Vex)){event.setCancelled(true);return;}
        if(!wave.owns(victim)&&!(victim instanceof Player&&attacker>=0&&!(source instanceof Player)))return;
        if(r.state!=Room.State.PLAYING||r.preparing()||r.settling
                ||source instanceof Player&&!wave.validTarget(source)
                ||attacker>=0&&!FlashMonsterWave.enemies(attacker,wave.sideOf(victim)))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterIgnition(EntityCombustByEntityEvent event){
        Room r=world(event.getEntity().getWorld());
        if(r==null||r.monsterWave==null||event.getCombuster() instanceof Player)return;
        var wave=r.monsterWave;
        int team=wave.sideOf(event.getCombuster());
        if(team>=0&&team==wave.sideOf(event.getEntity()))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterTransform(EntityTransformEvent event){
        Room r=world(event.getEntity().getWorld());
        if(r!=null&&r.monsterWave!=null&&r.monsterWave.owns(event.getEntity()))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterSplit(SlimeSplitEvent event){
        Room r=world(event.getEntity().getWorld());
        if(r!=null&&r.monsterWave!=null&&r.monsterWave.sideOf(event.getEntity())>=0)event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void monsterDeath(EntityDeathEvent event){
        if(!(event.getEntity() instanceof org.bukkit.entity.Mob mob))return;
        Room r=world(mob.getWorld());
        if(r==null||r.monsterWave==null||!r.monsterWave.owns(mob))return;
        event.getDrops().clear();event.setDroppedExp(0);
        r.monsterWave.death(mob);
    }
    Room world(World w){
        if(w!=null)for(Room room:plugin.games.rooms.values())if(room.world==w)return room;
        return null;
    }
    private void blast(World source,List<Block> blocks){
        if(lobbyWorld(source)){blocks.clear();return;}
        Room r=world(source);if(r==null)return;
        if(r.state!=Room.State.PLAYING||BedWars.active(r)||draft(r)){blocks.clear();return;}
        var bounds=plugin.duels.bounds(r);
        if(r.matchMode>=0){
            if(!r.miningAllowed()&&!PitMap.active(r))blocks.clear();
            else blocks.removeIf(block->!bounds.pvpEditable(block));
        }else bounds.filterExplosion(blocks,r.build);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void explode(EntityExplodeEvent e){blast(e.getLocation().getWorld(),e.blockList());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void blockExplode(BlockExplodeEvent e){blast(e.getBlock().getWorld(),e.blockList());}
    private boolean protectedBlock(Block block){
        if(lobbyWorld(block.getWorld()))return true;
        Room r=world(block.getWorld());return r!=null&&(!r.miningAllowed()&&!PitMap.active(r)||!editable(r,block));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void burn(BlockBurnEvent e){if(protectedBlock(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void ignite(BlockIgniteEvent e){if(protectedBlock(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void changeBlock(EntityChangeBlockEvent e){if(protectedBlock(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void form(BlockFormEvent e){if(protectedBlock(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void fluidLevel(FluidLevelChangeEvent e){if(protectedBlock(e.getBlock()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void flow(BlockFromToEvent e){
        Room r=world(e.getBlock().getWorld());
        if(r!=null&&(!editable(r,e.getBlock())||!editable(r,e.getToBlock())))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void spread(BlockSpreadEvent e){
        Room r=world(e.getBlock().getWorld());
        if(r!=null&&(!editable(r,e.getSource())||!editable(r,e.getBlock())))e.setCancelled(true);
    }
    private void piston(BlockPistonEvent e,List<Block> moved){
        Block base=e.getBlock();Room r=world(base.getWorld());if(r==null)return;
        if(!editable(r,base)||base.getBlockData() instanceof Directional piston&&!editable(r,base.getRelative(piston.getFacing()))
                ||moved.stream().anyMatch(block->!editable(r,block)||!editable(r,block.getRelative(e.getDirection()))))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void extend(BlockPistonExtendEvent e){piston(e,e.getBlocks());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void retract(BlockPistonRetractEvent e){piston(e,e.getBlocks());}
    static boolean pitContains(ArenaBounds area,BoundingBox box){
        // The top stone block's upper face is buildMaxY + 1. Use the actual pose
        // instead of a standing height so swimming and crawling remain possible.
        final double epsilon=1.0e-6;
        return box.getMinX()>=area.centerX()-area.radiusX()-epsilon
                &&box.getMaxX()<=area.centerX()+area.radiusX()+epsilon
                &&box.getMinY()>=area.buildMinY()-epsilon&&box.getMaxY()<=area.buildMaxY()+1D+epsilon
                &&box.getMinZ()>=area.centerZ()-area.radiusZ()-epsilon
                &&box.getMaxZ()<=area.centerZ()+area.radiusZ()+epsilon;
    }
    private boolean pitMoveBlocked(Room room,Player player,Location to){
        if(!PitMap.active(room)||room.pit==null||room.world==null
                ||room.state!=Room.State.PLAYING&&room.state!=Room.State.RESETTING)return false;
        if(to.getWorld()!=room.world)return true;
        Location feet=player.getLocation();
        return !pitContains(plugin.duels.bounds(room),player.getBoundingBox()
                .shift(to.getX()-feet.getX(),to.getY()-feet.getY(),to.getZ()-feet.getZ()));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void mount(EntityMountEvent e){
        if(!(e.getEntity() instanceof Player p))return;
        Room room=plugin.games.room(p);
        if(choosing(room,p.getUniqueId())||PitMap.active(room)&&(room.world!=e.getMount().getWorld()
                ||!fighter(room,p)||room.preparing()||!pitContains(plugin.duels.bounds(room),e.getMount().getBoundingBox())))
            e.setCancelled(true);
    }
    @EventHandler public void pitPositions(ServerTickEndEvent event){
        // Riding, piston pushes and sub-threshold moves need not raise PlayerMoveEvent.
        // Keep a position in the actual drilled tunnel, not a surface-searched spawn.
        for(Room room:plugin.games.rooms.values()){
            if(!PitMap.active(room)||room.pit==null||room.world==null
                    ||room.state!=Room.State.PLAYING&&room.state!=Room.State.RESETTING)continue;
            var bounds=plugin.duels.bounds(room);
            for(Player player:room.world.getPlayers()){
                UUID id=player.getUniqueId();
                if(player.isDead()||!room.members.containsKey(id)&&!room.spectators.contains(id))continue;
                if(pitContains(bounds,player.getBoundingBox())){
                    lastPitPosition.put(id,player.getLocation());continue;
                }
                if(player.isInsideVehicle())player.leaveVehicle();
                if(player.getGameMode()==GameMode.SPECTATOR&&player.getSpectatorTarget()!=null)player.setSpectatorTarget(null);
                Location safe=lastPitPosition.get(id);
                if(safe==null||safe.getWorld()!=room.world||pitMoveBlocked(room,player,safe))
                    safe=room.pit.spawn(room,room.members.containsKey(id)?id:null);
                player.setVelocity(new org.bukkit.util.Vector());
                player.teleport(safe);
            }
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void spectate(PlayerStartSpectatingEntityEvent e){
        Room r=plugin.games.room(e.getPlayer());Entity target=e.getNewSpectatorTarget();
        if(r==null){if(world(target.getWorld())!=null)e.setCancelled(true);return;}
        if(target instanceof Player other&&plugin.games.room(other)!=r){e.setCancelled(true);return;}
        if(r.state!=Room.State.PLAYING||r.world!=target.getWorld()){e.setCancelled(true);return;}
        if(plugin.duels.bounds(r).square()&&(!(target instanceof Player player)||!fighter(r,player)||!plugin.duels.inside(r,target.getLocation())))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void portal(PlayerPortalEvent e){if(plugin.games.room(e.getPlayer())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void teleport(PlayerTeleportEvent e){
        Room r=plugin.games.room(e.getPlayer());Room target=world(e.getTo().getWorld());
        if(target!=null&&r!=target){e.setCancelled(true);return;}
        if(r==null)return;
        if(choosing(r,e.getPlayer().getUniqueId())||pitMoveBlocked(r,e.getPlayer(),e.getTo())){e.setCancelled(true);return;}
        if(e.getCause()!=PlayerTeleportEvent.TeleportCause.PLUGIN&&r.world!=null&&e.getTo().getWorld()!=r.world)e.setCancelled(true);
        if(r.world!=null&&e.getCause()==PlayerTeleportEvent.TeleportCause.SPECTATE&&e.getTo().getWorld()!=r.world)e.setCancelled(true);
    }
    @EventHandler public void worldChanged(PlayerChangedWorldEvent e){
        Player p=e.getPlayer();Room r=plugin.games.room(p);
        if(r!=null&&r.state==Room.State.PLAYING&&r.world!=null&&p.getWorld()!=r.world)plugin.games.leave(p,true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void command(PlayerCommandPreprocessEvent e){
        Player player=e.getPlayer();
        if(standalone()&&player.hasPermission("arena.use")&&e.getMessage().strip().equalsIgnoreCase("/help")){
            var commandMap=plugin.getServer().getCommandMap();
            var help=commandMap.getCommand("help");
            // Leave command aliases and third-party help registrations in charge of their own label.
            if(help==null||help==commandMap.getCommand("bukkit:help")||help==commandMap.getCommand("minecraft:help")){
                e.setCancelled(true);
                commands.playerHelp(player);
                return;
            }
        }
        if(plugin.games.room(player)==null&&!plugin.maps.editors.containsKey(player.getUniqueId()))return;
        String cmd=e.getMessage().substring(1).split(" ",2)[0].toLowerCase(Locale.ROOT);
        var registered=Bukkit.getCommandMap().getCommand(cmd);
        if(!(registered instanceof org.bukkit.command.PluginIdentifiableCommand owned&&owned.getPlugin()==plugin)
                &&!e.getPlayer().hasPermission("arena.admin")){
            e.setCancelled(true);plugin.text.error(e.getPlayer(),plugin.text.message("command-in-game"));
        }
    }
    @EventHandler public void pack(PlayerResourcePackStatusEvent e){plugin.hud.status(e);}
}
