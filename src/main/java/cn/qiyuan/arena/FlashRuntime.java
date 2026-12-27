package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.Cancellable;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.block.BlockEvent;
import org.bukkit.event.entity.EntityEvent;
import org.bukkit.event.hanging.HangingEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.vehicle.VehicleEvent;
import org.bukkit.inventory.Recipe;

/** Arena lifecycle and event boundary for the GameFun Paper implementation. */
final class FlashRuntime {
    static final class Session {
        final Room room;
        final boolean suppliedEnderChest;

        Session(Room room, boolean suppliedEnderChest) {
            this.room = room;
            this.suppliedEnderChest = suppliedEnderChest;
        }
    }

    record CombatScope(Player actor, World world, Room room, int generation, Session session) {}

    private final ArenaPlugin plugin;
    private final Map<UUID,FlashRoom> worlds=new HashMap<>();
    private final Map<Room,FlashRoom> rounds=new IdentityHashMap<>();
    private final Map<UUID,Session> sessions=new HashMap<>();
    final FlashAdvancementManager advancements;
    final FlashModeManager engine;
    final GameFunFlashHooks hooks;
    FlashRuntime(ArenaPlugin plugin){
        this.plugin=plugin;
        advancements=new FlashAdvancementManager(plugin);
        engine=new FlashModeManager(plugin);
        hooks=new GameFunFlashHooks(plugin);
    }
    void enable(){
        engine.installBundledFlashNoteSongs();
        engine.registerRecipe();
        advancements.loadAdvancements();
        plugin.getServer().getPluginManager().registerEvents(hooks,plugin);
        plugin.getServer().getPluginManager().registerEvents(new FlashModeListener(plugin),plugin);
    }
    void begin(Room room){
        if(room.duel!=Room.Duel.FLASH)return;
        end(room);
        FlashRoom round=new FlashRoom(room);
        rounds.put(room,round);
        worlds.put(room.world.getUID(),round);
        engine.refreshFlashGlobalMobEquipment(round);
    }
    void equip(Player p, Room room){
        if(room.flashSupply!=null){
            plugin.states.captureEnderChest(p);
            room.flashSupply.equip(p);
        }
        // Main inventory and armor have already been replaced by Games.equip.
        // Give delayed Flash actions a unique token so they cannot return match items
        // after this round is cleaned up or the player has been restored.
        sessions.put(p.getUniqueId(),new Session(room,room.flashSupply!=null));
        ensurePlayerRecipesAvailable(p);
        // Presets already carry native Flash data before Studio applies owner overrides.
        // Refreshing the final inventory would replace names, lore and durability again.
        engine.normalizeHeldRedstoneStabilizers(p);
        engine.normalizeUnstableCoreShieldBlockingDelay(p);
        engine.prepareSpearKineticThreshold(p,getPlayerRoom(p.getUniqueId()));
    }
    void cleanup(Player p,Room room){
        if(p==null||room==null)return;
        UUID playerId=p.getUniqueId();
        Session session=sessions.get(playerId);
        if(session!=null&&session.room==room&&sessions.remove(playerId,session)){
            // Recovery records are written before a match kit is installed. If they
            // have already been retired, this callback belongs to a restored player
            // and must not clear that player's current inventory or lobby hotbar.
            boolean pendingRecovery=plugin.states.pending(playerId);
            boolean stillInRoundWorld=room.world!=null&&p.getWorld()==room.world;
            if(pendingRecovery&&stillInRoundWorld){
                // Closing first returns crafting-grid/cursor items synchronously. Clear
                // after the close so no temporary slot can refill the kit inventory.
                p.closeInventory();
                p.setItemOnCursor(null);
                p.getInventory().clear();
                if(session.suppliedEnderChest){
                    p.getEnderChest().clear();
                    p.setTotalExperience(0);p.setLevel(0);p.setExp(0);
                }
            }
        }
        clearPersonalFlash(p);
    }
    void openEnderChest(Player player){
        Room room=plugin.games.room(player);
        if(room==null||room.duel!=Room.Duel.FLASH||room.flashSupply==null||room.state!=Room.State.PLAYING
                ||room.world!=player.getWorld()||!room.alive.contains(player.getUniqueId())||player.isDead()
                ||!isCurrentSession(session(player.getUniqueId()),player))
            throw new IllegalArgumentException(plugin.text.message("ender-chest-unavailable"));
        player.openInventory(player.getEnderChest());
    }
    void clearPersonalFlash(Player p){
        if(p==null)return;
        hooks.cleanup(p);
        engine.cleanupFlashPlayerState(p);
        engine.restoreHappyGhastPassengerFlight(p);
        engine.stopFlashNoteMusic(p);
    }
    void end(Room room){
        FlashRoom round=rounds.remove(room);
        if(round==null)return;
        round.end();
        worlds.remove(round.getGameWorld().getUID(),round);
        engine.cleanupFlashRoomBackpacks(round);
        for(UUID id:room.members.keySet()){
            Player p=Bukkit.getPlayer(id);
            if(p!=null)cleanup(p,room);
        }
    }
    void close(){
        for(Room room:List.copyOf(rounds.keySet()))end(room);
        sessions.clear();
        hooks.clear();
        engine.clearFlashArrows();
        engine.shutdownRailguns();
        engine.stopAllFlashNoteMusic();
        engine.clearTurtleShellSpeedModifiers();
        engine.unregisterArenaRecipes();
        advancements.unloadAdvancements();
    }
    FlashRoom getPlayerRoom(UUID player){
        if(worlds.isEmpty()||player==null)return null;
        FlashRoom room=rounds.get(plugin.games.room(player));
        return room!=null&&room.isGameActuallyStarted()?room:null;
    }
    Session session(UUID playerId){return playerId==null?null:sessions.get(playerId);}
    boolean isPresentCombatActor(Player player){
        return player!=null&&!player.isDead()&&player.isValid()&&player.getGameMode()!=GameMode.SPECTATOR
                &&player.isOnline();
    }
    CombatScope captureCombatScope(Player actor){
        UUID id=actor.getUniqueId();
        Room room=plugin.games.room(id);
        return new CombatScope(actor,actor.getWorld(),room,room==null?0:room.generation,session(id));
    }
    boolean isCurrentCombatScope(CombatScope scope){
        Player actor=scope.actor();
        if(!isPresentCombatActor(actor)||actor.getWorld()!=scope.world())return false;
        UUID id=actor.getUniqueId();
        Room room=scope.room();
        if(plugin.games.room(id)!=room)return false;
        if(room!=null&&(room.generation!=scope.generation()||room.state!=Room.State.PLAYING||room.preparing()
                ||room.world!=scope.world()||!room.members.containsKey(id)||!room.alive.contains(id)
                ||room.spectators.contains(id)||room.exited.contains(id)))return false;
        return scope.session()==null||isCurrentSession(scope.session(),actor);
    }
    boolean isCurrentSession(Session session,Player player){
        if(session==null||player==null||!player.isOnline())return false;
        UUID playerId=player.getUniqueId();
        Room room=session.room;
        return sessions.get(playerId)==session&&plugin.states.pending(playerId)
                &&plugin.games.room(player)==room&&room.world!=null&&player.getWorld()==room.world
                &&room.alive.contains(playerId);
    }
    void refillAtPreparationReady(Room room,Player player){
        if(room==null||player==null||room.duel!=Room.Duel.FLASH)return;
        Session session=sessions.get(player.getUniqueId());
        if(session!=null&&session.room==room&&isCurrentSession(session,player))FlashRoundHealth.refill(player);
    }
    private FlashRoom active(World world){
        FlashRoom room=world==null?null:worlds.get(world.getUID());
        return room!=null&&room.isGameActuallyStarted()?room:null;
    }
    String getRoomIdByWorld(World world){
        FlashRoom room=active(world);
        return room==null?null:room.getRoomId();
    }
    FlashRoom getRoom(String id){
        for(FlashRoom r:rounds.values())if(r.getRoomId().equals(id)&&r.isGameActuallyStarted())return r;
        return null;
    }
    private boolean accepts(Player player){
        FlashRoom round=active(player.getWorld());
        return round!=null&&!round.isSpectator(player.getUniqueId())
                ||engine.isStandaloneFlashEnabled(player.getUniqueId())
                &&engine.isFlashCombatAvailable(player)&&personalFlashContext(player);
    }
    static boolean isolatedLoadout(Room room){
        return room!=null&&("rogue-draft".equals(room.matchKey)||"kakeng".equals(room.matchKey));
    }
    boolean canTogglePersonalFlash(Player player){
        if(player==null||!player.isOnline())return false;
        Room room=plugin.games.room(player);
        // A lobby toggle remains saved, but cannot unlock recipes or apply combat modifiers in these kits.
        if(isolatedLoadout(room))return false;
        if(room!=null)return (room.duel==Room.Duel.SWORD
                ||MatchFlow.isNonFlashDuel(room))&&room.members.containsKey(player.getUniqueId());
        return !plugin.maps.editors.containsKey(player.getUniqueId())
                &&player.getWorld()==plugin.games.lobbySpawn().getWorld();
    }
    boolean personalFlashContext(Player player){
        if(!canTogglePersonalFlash(player))return false;
        Room room=plugin.games.room(player);
        return room==null||room.state==Room.State.PLAYING&&room.world==player.getWorld()
                &&room.alive.contains(player.getUniqueId())&&!room.spectators.contains(player.getUniqueId());
    }
    static boolean personalFlashCanDamage(Room attackerRoom, UUID attacker, Room targetRoom, UUID target){
        if(attacker.equals(target)||attackerRoom!=targetRoom||isolatedLoadout(attackerRoom))return false;
        if(attackerRoom==null)return true;
        if(attackerRoom.state!=Room.State.PLAYING||attackerRoom.preparing()
                ||!attackerRoom.alive.contains(attacker)||!attackerRoom.alive.contains(target)
                ||attackerRoom.spectators.contains(attacker)||attackerRoom.spectators.contains(target)
                ||attackerRoom.exited.contains(attacker)||attackerRoom.exited.contains(target))return false;
        Integer attackerTeam=attackerRoom.members.get(attacker);
        Integer targetTeam=attackerRoom.members.get(target);
        return attackerTeam!=null&&targetTeam!=null
                &&(attackerRoom.friendlyFire||!attackerTeam.equals(targetTeam));
    }
    private boolean acceptsFlashPlayer(org.bukkit.entity.Entity entity){
        if(entity instanceof Player player)return accepts(player);
        if(entity instanceof org.bukkit.entity.Projectile projectile&&projectile.getShooter() instanceof Player player)
            return accepts(player);
        return false;
    }
    static boolean allowsMonsterScopedEvent(boolean currentMonsterScope, boolean playerEvent){
        return currentMonsterScope&&!playerEvent;
    }
    private boolean acceptsFlashMonsterEntity(Event event,org.bukkit.entity.Entity entity){
        boolean currentScope=entity instanceof org.bukkit.entity.Projectile projectile
                ?engine.markFlashMonsterWaveProjectile(projectile):engine.isFlashMonsterWaveEntity(entity);
        return allowsMonsterScopedEvent(currentScope,event instanceof PlayerEvent);
    }
    private boolean rejectStaleFlashMonsterEntity(Event event,org.bukkit.entity.Entity entity){
        if(entity==null||entity instanceof Player||!engine.hasFlashMonsterWaveScope(entity)
                ||engine.stillInMonsterWave(entity))return false;
        if(event instanceof Cancellable cancellable)cancellable.setCancelled(true);
        entity.remove();
        return true;
    }
    private boolean rejectStaleFlashMonsterProjectileSource(Event event,org.bukkit.entity.Entity entity){
        if(!(entity instanceof org.bukkit.entity.Projectile projectile)
                ||!(projectile.getShooter() instanceof org.bukkit.entity.Entity shooter)
                ||!rejectStaleFlashMonsterEntity(event,shooter))return false;
        projectile.remove();
        return true;
    }
    private boolean personalFlashPlayer(Player player){
        return player!=null&&engine.isStandaloneFlashEnabled(player.getUniqueId())&&personalFlashContext(player);
    }
    private boolean personalFlashEntity(org.bukkit.entity.Entity entity){
        if(entity instanceof Player player)return personalFlashPlayer(player);
        if(entity instanceof org.bukkit.entity.Projectile projectile&&projectile.getShooter() instanceof Player player)
            return personalFlashPlayer(player);
        return false;
    }
    private boolean isCancelledPersonalFlashEvent(Event event){
        if(!(event instanceof Cancellable cancellable)||!cancellable.isCancelled())return false;
        if(event instanceof InventoryEvent inventory)
            return inventory.getView().getPlayer() instanceof Player player&&personalFlashPlayer(player);
        if(event instanceof PlayerEvent playerEvent)return personalFlashPlayer(playerEvent.getPlayer());
        if(event instanceof EntityDamageByEntityEvent damage)
            return personalFlashEntity(damage.getDamager())||personalFlashEntity(damage.getEntity());
        if(event instanceof EntityEvent entityEvent)return personalFlashEntity(entityEvent.getEntity());
        return false;
    }
    boolean accepts(Event event){
        boolean cancelledPersonalEvent=isCancelledPersonalFlashEvent(event);
        if(event instanceof EntityDamageByEntityEvent e
                &&(rejectStaleFlashMonsterProjectileSource(event,e.getDamager())
                ||rejectStaleFlashMonsterEntity(event,e.getDamager())
                ||rejectStaleFlashMonsterEntity(event,e.getEntity())))return false;
        if(event instanceof EntityDamageEvent e&&e.getDamageSource()!=null
                &&(rejectStaleFlashMonsterEntity(event,e.getDamageSource().getCausingEntity())
                ||rejectStaleFlashMonsterEntity(event,e.getDamageSource().getDirectEntity())))return false;
        if(event instanceof EntityEvent e&&(rejectStaleFlashMonsterProjectileSource(event,e.getEntity())
                ||rejectStaleFlashMonsterEntity(event,e.getEntity())))return false;
        if(event instanceof InventoryEvent inv){
            if((inv instanceof PrepareItemCraftEvent||inv instanceof CraftItemEvent)
                    &&inv.getView().getPlayer() instanceof Player crafter){
                Room round=plugin.games.room(crafter);
                if(round!=null&&round.world==crafter.getWorld()&&!round.pvp.crafting())return false;
            }
            boolean ok=inv.getView().getPlayer() instanceof Player p&&accepts(p)
                    &&!(inv.getView().getTopInventory().getHolder() instanceof Menus.Page)
                    &&!cancelledPersonalEvent;
            if(!ok){
                if(inv instanceof PrepareItemCraftEvent craft&&owns(craft.getRecipe()))craft.getInventory().setResult(null);
                if(inv instanceof CraftItemEvent craft&&owns(craft.getRecipe()))craft.setCancelled(true);
                if(inv instanceof PrepareSmithingEvent smith&&owns(smith.getInventory().getRecipe()))smith.setResult(null);
            }
            return ok;
        }
        if(cancelledPersonalEvent)return false;
        if(event instanceof PlayerEvent e)return accepts(e.getPlayer());
        if(event instanceof EntityDamageByEntityEvent e
                &&(acceptsFlashPlayer(e.getDamager())||acceptsFlashPlayer(e.getEntity())
                ||acceptsFlashMonsterEntity(event,e.getDamager())||acceptsFlashMonsterEntity(event,e.getEntity())))return true;
        if(event instanceof EntityDamageEvent e&&e.getDamageSource()!=null
                &&(acceptsFlashMonsterEntity(event,e.getDamageSource().getCausingEntity())
                ||acceptsFlashMonsterEntity(event,e.getDamageSource().getDirectEntity())))return true;
        if(event instanceof EntityEvent e)return acceptsFlashPlayer(e.getEntity())
                ||acceptsFlashMonsterEntity(event,e.getEntity())||active(e.getEntity().getWorld())!=null;
        if(worlds.isEmpty())return false;
        if(event instanceof BlockEvent e)return active(e.getBlock().getWorld())!=null;
        if(event instanceof VehicleEvent e)return active(e.getVehicle().getWorld())!=null;
        if(event instanceof HangingEvent e)return active(e.getEntity().getWorld())!=null;
        return false;
    }
    private boolean owns(Recipe recipe){
        return recipe instanceof Keyed keyed&&engine.arenaRecipeKeys().contains(keyed.getKey());
    }
    void ensurePlayerRecipesAvailable(Player player){player.discoverRecipes(engine.arenaRecipeKeys());}
    String prefix(){return plugin.files.flash.getString("hunter_game_prefix","");}
    String getHunterGameMessageWithPrefix(String key){return getHunterGameMessageWithPrefix(key,Map.of());}
    String getHunterGameMessageWithPrefix(String key,Map<String,String> args){
        String msg=Objects.requireNonNull(plugin.files.flash.getString("messages."+key),key);
        for(var pair:args.entrySet())msg=msg.replace("{"+pair.getKey()+"}",pair.getValue());
        return prefix()+msg;
    }
}
