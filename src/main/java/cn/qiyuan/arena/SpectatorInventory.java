package cn.qiyuan.arena;

import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import java.util.*;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;

/** Detached, read-only copies. A viewer never receives the fighter's inventory object. */
final class SpectatorInventory implements Listener {
    private final ArenaPlugin plugin;
    private record Open(Room room,int generation,UUID fighter,Menus.Page page,boolean camera){}
    private final Map<UUID,Open> active=new HashMap<>();
    private final Map<UUID,SpectatorMirror> cameras=new HashMap<>();
    SpectatorInventory(ArenaPlugin plugin){this.plugin=plugin;}
    static int displaySlot(int index){
        if(index<0||index>40)throw new IllegalArgumentException("inventory slot");
        if(index<9)return 36+index;
        if(index<36)return index;
        return index==40?4:39-index;
    }
    // Container 0 reserves 0..4 for crafting, followed by armor, storage, hotbar and offhand.
    static int nativeSlot(int index){
        if(index<0||index>40)throw new IllegalArgumentException("inventory slot");
        if(index<9)return 36+index;
        if(index<36)return index;
        return index==40?45:44-index;
    }
    static boolean allowed(Room r,UUID viewer,UUID fighter){
        return r!=null&&r.state==Room.State.PLAYING&&r.spectators.contains(viewer)
                &&!r.members.containsKey(viewer)&&!r.exited.contains(viewer)&&!viewer.equals(fighter)
                &&r.members.containsKey(fighter)&&r.alive.contains(fighter)
                &&!r.exited.contains(fighter)&&!r.spectators.contains(fighter);
    }
    private boolean watching(Player viewer,Room room){
        return viewer.isOnline()&&viewer.getGameMode()==GameMode.SPECTATOR&&viewer.hasPermission("arena.spectate")
                &&room!=null&&room.spectators.contains(viewer.getUniqueId())
                &&room.world==viewer.getWorld()&&plugin.settings.watchable(room);
    }
    private boolean valid(Player viewer,Player fighter,Room r){
        return watching(viewer,r)&&allowed(r,viewer.getUniqueId(),fighter.getUniqueId())
                &&fighter.isValid()&&!fighter.isDead()&&fighter.getWorld()==r.world&&viewer.canSee(fighter)
                &&fighter.getGameMode()!=GameMode.SPECTATOR;
    }
    List<Player> targets(Player viewer){
        Room r=plugin.games.room(viewer);
        if(!watching(viewer,r))return List.of();
        return r.members.keySet().stream().map(Bukkit::getPlayer).filter(Objects::nonNull)
                .filter(target->valid(viewer,target,r)).toList();
    }
    void open(Player viewer,String name){
        var candidates=targets(viewer);
        if(name!=null){
            for(var target:candidates)if(Nicknames.name(target).equalsIgnoreCase(name)){show(viewer,target,false);return;}
        }else{
            var camera=viewer.getSpectatorTarget();
            for(var target:candidates)if(target.equals(camera)){show(viewer,target,true);return;}
            if(candidates.size()==1){show(viewer,candidates.getFirst(),false);return;}
            if(!candidates.isEmpty()){
                var page=plugin.menus.page(viewer,54,"arena-spectator-select",Map.of());
                int slot=0;
                for(var target:candidates){
                    var icon=plugin.menus.item(org.bukkit.Material.PLAYER_HEAD,"&b{player}",List.of(),Map.of("player",Nicknames.name(target)));
                    plugin.menus.putPlayerHead(page,slot++,target,icon,e->show(viewer,target,false));
                }
                plugin.menus.show(viewer,page);
                return;
            }
        }
        throw new IllegalArgumentException(plugin.text.message("spec-inventory-unavailable"));
    }
    private void show(Player viewer,Player fighter,boolean camera){
        Room r=plugin.games.room(viewer);
        if(!valid(viewer,fighter,r))throw new IllegalArgumentException(plugin.text.message("spec-inventory-unavailable"));
        var page=plugin.menus.page(viewer,45,"arena-spectator-equipment",Map.of("player",Nicknames.name(fighter)));
        // Actual stack components and counts belong in this mirror, not the Studio button renderer.
        update(fighter,page.inventory);
        viewer.openInventory(page.inventory);
        if(viewer.getOpenInventory().getTopInventory().getHolder()==page)
            active.put(viewer.getUniqueId(),new Open(r,r.generation,fighter.getUniqueId(),page,camera));
    }
    private static void update(Player fighter,Inventory mirror){
        var inventory=fighter.getInventory();
        for(int index=0;index<=40;index++){
            int slot=displaySlot(index);
            ItemStack item=inventory.getItem(index);
            if(!Objects.equals(item,mirror.getItem(slot)))mirror.setItem(slot,item==null?null:item.clone());
        }
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void rightClick(PlayerInteractEntityEvent event){
        if(event.getHand()!=EquipmentSlot.HAND||!(event.getRightClicked() instanceof Player target))return;
        var viewer=event.getPlayer();
        if(viewer.getGameMode()!=GameMode.SPECTATOR||!valid(viewer,target,plugin.games.room(viewer)))return;
        event.setCancelled(true);show(viewer,target,false);
    }
    private void stopCamera(UUID id){
        var mirror=cameras.remove(id);
        if(mirror!=null)mirror.close();
    }
    private void syncCameras(){
        // Pressing E opens the local inventory screen without an open-container request.
        // Scan just the actual audience; the same privacy checks apply as for /spec inv.
        Set<UUID> stale=new HashSet<>(cameras.keySet());
        for(Room room:plugin.games.rooms.values()){
            if(room.state!=Room.State.PLAYING||room.spectators.isEmpty())continue;
            for(UUID id:room.spectators){
                Player viewer=Bukkit.getPlayer(id);
                if(viewer==null||viewer.isDead()||viewer.getGameMode()!=GameMode.SPECTATOR
                        ||!(viewer.getSpectatorTarget() instanceof Player target)||!valid(viewer,target,room))continue;
                var player=((CraftPlayer)viewer).getHandle();
                if(player.containerMenu!=player.inventoryMenu||!player.inventoryMenu.getCarried().isEmpty())continue;
                var mirror=cameras.get(id);
                if(mirror!=null&&!mirror.current(player,room)){
                    stopCamera(id);
                    mirror=null;
                }
                if(mirror==null){
                    mirror=SpectatorMirror.attach(player,room);
                    if(mirror==null)continue;
                    cameras.put(id,mirror);
                }
                stale.remove(id);
                mirror.update(((CraftPlayer)target).getHandle());
            }
        }
        stale.forEach(this::stopCamera);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void detached(PlayerStopSpectatingEntityEvent e){stopCamera(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void mode(PlayerGameModeChangeEvent e){stopCamera(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void respawn(PlayerRespawnEvent e){stopCamera(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void world(PlayerChangedWorldEvent e){stopCamera(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void opening(InventoryOpenEvent e){stopCamera(e.getPlayer().getUniqueId());}
    private void guard(InventoryInteractEvent event){
        var mirror=cameras.get(event.getWhoClicked().getUniqueId());
        if(mirror!=null&&event.getView().getType()==InventoryType.CRAFTING){
            event.setCancelled(true);
            mirror.refresh();
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent e){guard(e);}
    @EventHandler(priority=EventPriority.HIGHEST)
    public void drag(InventoryDragEvent e){guard(e);}
    void tick(){
        syncCameras();
        for(var id:List.copyOf(active.keySet())){
            var current=active.get(id);
            if(current==null)continue;
            var viewer=Bukkit.getPlayer(id);
            if(viewer==null||viewer.getOpenInventory().getTopInventory().getHolder()!=current.page){active.remove(id);continue;}
            Player target=Bukkit.getPlayer(current.fighter);
            if(current.generation!=current.room.generation||target==null
                    ||!valid(viewer,target,current.room)||current.camera&&!target.equals(viewer.getSpectatorTarget())){
                active.remove(id);viewer.closeInventory();continue;
            }
            update(target,current.page.inventory);
        }
    }
    @EventHandler public void closed(InventoryCloseEvent e){
        var id=e.getPlayer().getUniqueId();var current=active.get(id);
        if(current!=null&&current.page==e.getInventory().getHolder())active.remove(id);
    }
    @EventHandler public void quit(PlayerQuitEvent event){
        var id=event.getPlayer().getUniqueId();
        active.remove(id);stopCamera(id);
        for(var entry:List.copyOf(cameras.entrySet()))
            if(entry.getValue().follows(id))stopCamera(entry.getKey());
    }
    void close(){
        List.copyOf(cameras.keySet()).forEach(this::stopCamera);
        for(var id:List.copyOf(active.keySet())){
            var player=Bukkit.getPlayer(id);
            if(player!=null&&active.get(id)!=null&&player.getOpenInventory().getTopInventory().getHolder()==active.get(id).page)
                player.closeInventory();
        }
        active.clear();
    }
}
