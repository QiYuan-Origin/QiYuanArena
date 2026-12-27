package cn.qiyuan.arena;

import java.time.Duration;
import java.util.*;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;

/** Created after the last fighter is equipped and discarded on every round transition. */
final class RoundReady {
    static final double RADIUS=.8;
    private static final Title.Times TIMES=Title.Times.times(Duration.ZERO,Duration.ofMillis(1100),Duration.ZERO);
    private final Map<UUID,Location> origins=new HashMap<>();
    private final Set<UUID> agreed=new HashSet<>();
    private int ticks=100;
    void add(UUID id,Location spawn){
        origins.put(id,spawn.clone());
    }
    int seconds(){return (ticks+19)/20;}
    int readyCount(){return agreed.size();}
    int humanCount(){return origins.size();}
    boolean vote(UUID id){return origins.containsKey(id)&&agreed.add(id);}
    boolean advance(Set<UUID> alive){
        origins.keySet().retainAll(alive);
        agreed.retainAll(origins.keySet());
        return --ticks<=0 || !origins.isEmpty()&&agreed.size()==origins.size();
    }
    Location limit(UUID id,Location to){
        Location from=origins.get(id);
        if(from==null||to==null||from.getWorld()!=to.getWorld())return to;
        double dx=to.getX()-from.getX(), dz=to.getZ()-from.getZ();
        double length=Math.hypot(dx,dz);
        // Projecting onto a circle may add a few ULPs. Avoid re-teleporting a stationary player.
        if(length<=RADIUS+1.0e-9)return to;
        Location result=to.clone();
        result.setX(from.getX()+dx*RADIUS/length);
        result.setZ(from.getZ()+dz*RADIUS/length);
        return result;
    }
    // Tiny moves can be accepted between PlayerMoveEvents. Recheck the server
    // position while the countdown is still active.
    private UUID correcting;
    private Location correction;
    void constrain(Set<UUID> alive){
        for(UUID id:origins.keySet()){
            if(!alive.contains(id))continue;
            Player player=Bukkit.getPlayer(id);
            if(player==null)continue;
            Location actual=player.getLocation();
            Location target=limit(id,actual);
            if(target==actual)continue;
            correcting=id;
            correction=target.clone();
            try{player.teleport(target,PlayerTeleportEvent.TeleportCause.PLUGIN);}
            finally{correcting=null;correction=null;}
        }
    }
    private boolean allowCorrection(PlayerTeleportEvent event){
        if(event.getCause()!=PlayerTeleportEvent.TeleportCause.PLUGIN
                ||!event.getPlayer().getUniqueId().equals(correcting)||!correction.equals(event.getTo()))return false;
        correcting=null;
        return true;
    }
    void display(ArenaPlugin plugin,Room room){
        plugin.audio.room(room,"countdown");
        show(plugin,room);
    }
    void show(ArenaPlugin plugin,Room room){
        var values=Map.of("seconds",seconds(),"ready",agreed.size(),"total",origins.size());
        var title=plugin.text.render(plugin.text.message("round-ready.title"),values);
        for(UUID id:plugin.games.participants(room)){
            Player player=Bukkit.getPlayer(id);
            if(player==null||player.getWorld()!=room.world)continue;
            String key=!origins.containsKey(id)?"spectator":agreed.contains(id)?"agreed":"waiting";
            player.showTitle(Title.title(title,plugin.text.render(plugin.text.message("round-ready."+key),values),TIMES));
        }
    }
    static final class Guard implements Listener {
        private final ArenaPlugin plugin;
        Guard(ArenaPlugin plugin){this.plugin=plugin;}
        private Room pending(Player p){
            Room room=plugin.games.room(p);
            return room!=null&&room.preparing()&&room.world==p.getWorld()&&room.alive.contains(p.getUniqueId())?room:null;
        }
        @EventHandler(priority=EventPriority.LOWEST)
        public void wave(PlayerAnimationEvent e){
            Room r=pending(e.getPlayer());
            if(r!=null&&r.preparation.vote(e.getPlayer().getUniqueId()))r.preparation.show(plugin,r);
        }
        @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
        public void move(PlayerMoveEvent e){
            if(e instanceof PlayerTeleportEvent||!e.hasChangedPosition())return;
            Room r=pending(e.getPlayer());
            if(r!=null){
                Location target=r.preparation.limit(e.getPlayer().getUniqueId(),e.getTo());
                // Cancel the illegal step. Paper resynchronizes the client to the last
                // valid position without routing the correction through teleport().
                if(target!=e.getTo())e.setCancelled(true);
            }
        }
        @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
        public void teleport(PlayerTeleportEvent e){
            var room=pending(e.getPlayer());
            if(room!=null&&!room.preparation.allowCorrection(e))e.setCancelled(true);
        }
        @EventHandler(priority=EventPriority.LOWEST)
        public void damage(EntityDamageEvent e){
            if(e.getEntity() instanceof Player p&&pending(p)!=null)e.setCancelled(true);
            if(e instanceof EntityDamageByEntityEvent hit){
                var source=hit.getDamager();
                if(source instanceof Player p&&pending(p)!=null)e.setCancelled(true);
                if(source instanceof Projectile arrow&&arrow.getShooter() instanceof Player p&&pending(p)!=null)e.setCancelled(true);
            }
        }
        @EventHandler(priority=EventPriority.LOWEST)
        public void use(PlayerInteractEvent e){if(pending(e.getPlayer())!=null)e.setCancelled(true);}
        @EventHandler(priority=EventPriority.LOWEST)
        public void entity(PlayerInteractEntityEvent e){if(pending(e.getPlayer())!=null)e.setCancelled(true);}
        @EventHandler(priority=EventPriority.LOWEST)
        public void entityAt(PlayerInteractAtEntityEvent e){if(pending(e.getPlayer())!=null)e.setCancelled(true);}
        @EventHandler(priority=EventPriority.LOWEST)
        public void launch(ProjectileLaunchEvent e){if(e.getEntity().getShooter() instanceof Player p&&pending(p)!=null)e.setCancelled(true);}
        @EventHandler(priority=EventPriority.LOWEST)
        public void block(BlockBreakEvent e){if(pending(e.getPlayer())!=null)e.setCancelled(true);}
        @EventHandler(priority=EventPriority.LOWEST)
        public void place(BlockPlaceEvent e){if(pending(e.getPlayer())!=null)e.setCancelled(true);}
        @EventHandler(priority=EventPriority.LOWEST)
        public void drop(PlayerDropItemEvent e){if(pending(e.getPlayer())!=null)e.setCancelled(true);}
        @EventHandler(priority=EventPriority.LOWEST)
        public void consume(PlayerItemConsumeEvent e){if(pending(e.getPlayer())!=null)e.setCancelled(true);}
        @EventHandler(priority=EventPriority.LOWEST)
        public void hunger(FoodLevelChangeEvent e){if(e.getEntity() instanceof Player p&&pending(p)!=null)e.setCancelled(true);}
    }
}
