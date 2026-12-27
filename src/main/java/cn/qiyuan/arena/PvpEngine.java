package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;

/** Shared, main-thread scope. No global entity attributes or persistent player switches. */
final class PvpEngine {
    private final ArenaPlugin plugin;
    private final PvpCrystals crystals;
    private final PvpKnockback knockback;
    private final PvpPosition position;
    private final PvpArrows arrows;
    private final PvpShields shields;
    private final PvpItems items;
    private final PvpWind wind;
    private final PvpCombatSounds combatSounds;
    final LegacyCombat legacy;
    private final Map<UUID,Room> index=new HashMap<>();
    private List<Player> players=List.of();
    private BukkitTask timer;
    private final List<Runnable> ticks;
    private final Map<Integer,Long> nextReport=new HashMap<>();

    PvpEngine(ArenaPlugin plugin){
        this.plugin=plugin;
        crystals=new PvpCrystals(plugin);
        knockback=new PvpKnockback(plugin);
        position=new PvpPosition(plugin);
        arrows=new PvpArrows(plugin,position.arrowVisuals);
        shields=new PvpShields(plugin);
        items=new PvpItems(plugin);
        wind=new PvpWind(plugin);
        combatSounds=new PvpCombatSounds(plugin);
        legacy=new LegacyCombat(plugin);
        ticks=List.of(legacy::tick,position::tick,knockback::tick,shields::tick,crystals::tick,items::tick,arrows::tick,wind::tick);
    }
    void enable(){
        for(Listener listener:List.<Listener>of(crystals,knockback,position,arrows,shields,items,wind,wind.wall,combatSounds,legacy,
                new LegacyHands(plugin),new LegacyProjectiles(legacy),new LegacyInteractions(legacy)))
            plugin.getServer().getPluginManager().registerEvents(listener,plugin);
        timer=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1L,1L);
    }
    static boolean scope(Room r){
        return r!=null&&(r.matchMode>=0&&r.matchMode<=2||r.matchMode==4)&&r.state==Room.State.PLAYING&&!r.preparing();
    }
    static boolean enrolled(Room r,UUID id){
        return scope(r)&&r.alive.contains(id)&&r.members.containsKey(id)&&!r.spectators.contains(id)&&!r.exited.contains(id);
    }
    private boolean valid(Room r,Player p){
        return enrolled(r,p.getUniqueId())&&plugin.games.rooms.get(r.id)==r&&p.getWorld()==r.world
                &&p.isOnline()&&!p.isDead()&&p.getGameMode()!=GameMode.SPECTATOR;
    }
    Room active(Player p){
        if(p==null)return null;
        Room r=index.get(p.getUniqueId());
        if(r==null||plugin.games.rooms.get(r.id)!=r||!r.members.containsKey(p.getUniqueId()))
            r=plugin.games.room(p);
        return valid(r,p)?r:null;
    }
    List<Player> fighters(){return players;}
    PvpWindWall windWall(){return wind.wall;}
    boolean preserveSwapBlock(Player p){return items.preserveSwapBlock(p);}
    private void tick(){
        index.clear();
        var current=new ArrayList<Player>();
        for(Room r:plugin.games.rooms.values()){
            if(!scope(r))continue;
            for(UUID id:r.alive){
                Player p=Bukkit.getPlayer(id);
                if(p!=null&&valid(r,p)){
                    index.put(id,r);
                    current.add(p);
                }
            }
        }
        players=List.copyOf(current);
        // Also run cleanup on empty ticks: a last fighter may have just left the world.
        for(int i=0;i<ticks.size();i++){
            try{ticks.get(i).run();}
            catch(RuntimeException | LinkageError error){
                long now=System.currentTimeMillis();
                if(now>=nextReport.getOrDefault(i,0L)){
                    nextReport.put(i,now+30_000);
                    plugin.getLogger().log(java.util.logging.Level.SEVERE,"PvP 同步处理失败，其他模块将继续运行",error);
                }
            }
        }
    }
    void close(){
        if(timer!=null)timer.cancel();
        for(Runnable stop:List.<Runnable>of(legacy::close,combatSounds::close,wind::close,arrows::close,crystals::close,items::close,
                shields::close,knockback::close,position::close)){
            try{stop.run();}catch(RuntimeException ex){
                plugin.getLogger().log(java.util.logging.Level.SEVERE,"清理 PvP 对局状态失败",ex);
            }
        }
        index.clear();
        players=List.of();
    }
}
