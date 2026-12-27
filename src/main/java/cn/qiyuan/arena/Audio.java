package cn.qiyuan.arena;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/** Vanilla events only: no extra audio download and no arbitrary pitch changes. */
final class Audio {
    private final ArenaPlugin plugin;
    private final java.util.Map<java.util.UUID,org.bukkit.scheduler.BukkitTask> joining=new java.util.HashMap<>();
    private final java.util.Set<java.util.UUID> loadingPack=new java.util.HashSet<>();
    private final java.util.Map<java.util.UUID,Pending> pending=new java.util.HashMap<>();
    private final java.util.Set<String> warned=new java.util.HashSet<>();
    record Feedback(String event,Sound sound,Room room,int generation) {
        Feedback(String event,Sound sound){this(event,sound,null,0);}
    }
    private static final class Pending {
        Feedback feedback;
        Pending(Feedback first){feedback=first;}
    }
    Audio(ArenaPlugin plugin){this.plugin=plugin;}
    void join(Player player){
        var id=player.getUniqueId();var old=joining.remove(id);if(old!=null)old.cancel();
        // A pack timeout must never leave the one-shot join cue blocked forever.
        joining.put(id,org.bukkit.Bukkit.getScheduler().runTaskLater(plugin,()->joined(player),200L));
        if(!loadingPack.contains(id))scheduleJoined(player,20L,true);
    }
    void packRequested(Player player){loadingPack.add(player.getUniqueId());}
    void packFinished(Player player){
        loadingPack.remove(player.getUniqueId());
        scheduleJoined(player,20L,false);
    }
    private void scheduleJoined(Player player,long delay,boolean waitForPack){
        var id=player.getUniqueId();var expected=joining.get(id);if(expected==null)return;
        org.bukkit.Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(joining.get(id)==expected&&(!waitForPack||!loadingPack.contains(id)))joined(player);
        },delay);
    }
    void joined(Player player){var task=joining.remove(player.getUniqueId());if(task!=null){task.cancel();if(player.isOnline())play(player,"join");}}
    void quit(Player player){var task=joining.remove(player.getUniqueId());if(task!=null)task.cancel();loadingPack.remove(player.getUniqueId());pending.remove(player.getUniqueId());}
    private final org.bukkit.NamespacedKey volumeKey() {return new org.bukkit.NamespacedKey(plugin,"lobby-volume");}
    int volume(Player p){return Math.clamp(p.getPersistentDataContainer().getOrDefault(volumeKey(),org.bukkit.persistence.PersistentDataType.INTEGER,100),0,100);}
    void volume(Player p,int value){p.getPersistentDataContainer().set(volumeKey(),org.bukkit.persistence.PersistentDataType.INTEGER,Math.clamp(value,0,100));}
    void toggle(Player p){
        var key=new org.bukkit.NamespacedKey(plugin,"previous-volume");
        var type=org.bukkit.persistence.PersistentDataType.INTEGER;
        int v=volume(p);
        if(v>0)p.getPersistentDataContainer().set(key,type,v);
        volume(p,v==0?p.getPersistentDataContainer().getOrDefault(key,type,100):0);
    }
    private Sound sound(String event){
        try{return configured(plugin.getConfig(),event);}catch(IllegalArgumentException ex){
            if(warned.add(event))plugin.getLogger().warning("Invalid sound configuration sounds."+event+": "+ex.getMessage());
            return null;
        }
    }
    void play(Player player,String event){play(player,event,null);}
    private void play(Player player,String event,Room room){
        Sound sound=sound(event);
        if(sound==null||!player.isOnline())return;
        var id=player.getUniqueId();
        Feedback next=new Feedback(event,sound,room,room==null?0:room.generation);
        Pending queued=pending.get(id);
        if(queued!=null){
            queued.feedback=valid(queued.feedback,player)?prefer(queued.feedback,next):next;
            return;
        }
        Pending batch=new Pending(next);
        pending.put(id,batch);
        // A menu transition can invoke hotbar, click and show together. Emit one cue,
        // preferring the actual error/result instead of stacking several clicks.
        org.bukkit.Bukkit.getScheduler().runTask(plugin,()->{
            // A stale task after quit must not consume the next login's feedback.
            if(!pending.remove(id,batch)||!player.isOnline()||!valid(batch.feedback,player))return;
            int master=volume(player);
            if(master==0)return;
            Sound cue=batch.feedback.sound();
            player.playSound(Sound.sound(cue.name(),cue.source(),cue.volume()*master/100.0f,cue.pitch()));
        });
    }
    private boolean valid(Feedback feedback,Player player){
        var room=feedback.room();
        return room==null||plugin.games.currentRound(room,feedback.generation())
                &&player.getWorld()==room.world&&bedListener(room,player.getUniqueId(),feedback.generation());
    }
    static boolean bedListener(Room room,java.util.UUID id,int generation){
        return BedWars.active(room)&&room.generation==generation&&!room.exited.contains(id)
                &&(room.state==Room.State.PLAYING||room.state==Room.State.RESETTING)
                &&(room.members.containsKey(id)||room.spectators.contains(id));
    }
    static String bedDeathCue(Room room,java.util.UUID victim,boolean killer){
        if(!BedWars.active(room)||!room.members.containsKey(victim)||room.alive.contains(victim))return null;
        boolean pending=room.respawns.containsKey(victim);
        return killer?(pending?"kill":"final-kill"):(pending?"down":"eliminated");
    }
    void bed(Room room,Player player,String event){
        if(player!=null&&event!=null&&bedListener(room,player.getUniqueId(),room.generation)&&player.getWorld()==room.world)
            play(player,"bedwars."+event,room);
    }
    static String bedBreakCue(Room room,java.util.UUID id,int team){
        if(!BedWars.active(room)||!room.brokenBeds.contains(team)||!bedListener(room,id,room.generation))return null;
        Integer side=room.members.get(id);
        return side==null?"observed":side==team?"lost":"broken";
    }
    void broken(Room room,int team){
        for(var id:plugin.games.participants(room)){
            String cue=bedBreakCue(room,id,team);
            if(cue!=null)bed(room,org.bukkit.Bukkit.getPlayer(id),cue);
        }
    }
    // Positional effects must still come from the projectile, even when a UI cue
    // fires on the same tick. Play once for each listener in this instance only.
    void bedAt(Room room,org.bukkit.Location origin,String event){
        if(!BedWars.items(room)||room.world!=origin.getWorld()||room.state!=Room.State.PLAYING)return;
        Sound cue=sound("bedwars."+event);
        if(cue==null)return;
        for(var id:plugin.games.participants(room)){
            Player p=org.bukkit.Bukkit.getPlayer(id);
            if(p==null||!p.isOnline()||p.getWorld()!=room.world||!bedListener(room,id,room.generation))continue;
            int master=volume(p);
            if(master>0)p.playSound(Sound.sound(cue.name(),cue.source(),cue.volume()*master/100.0f,cue.pitch()),
                    origin.getX(),origin.getY(),origin.getZ());
        }
    }
    static String bedResultCue(Room room,java.util.UUID id,java.util.OptionalInt winner){
        if(!BedWars.active(room)||!bedListener(room,id,room.generation))return null;
        Integer side=room.members.get(id);
        return side==null||winner.isEmpty()?"result":winner.getAsInt()==side?"win":"loss";
    }
    void result(Room room,java.util.OptionalInt winner,boolean match){
        if(!BedWars.active(room)){room(room,match?"match-end":"round-end");return;}
        int generation=room.generation;
        var audience=plugin.games.participants(room);
        // Leave the final hit audible before the round or match result. A room
        // change, forfeit or a new round invalidates the delayed feedback.
        org.bukkit.Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(!plugin.games.currentRound(room,generation)||room.state!=Room.State.RESETTING)return;
            for(var id:audience){
                String cue=bedResultCue(room,id,winner);
                if(cue!=null)bed(room,org.bukkit.Bukkit.getPlayer(id),cue);
            }
        },12L);
    }
    void override(Player player,String event){
        var id=player.getUniqueId();
        Pending prior=pending.get(id);
        if(prior!=null&&priority(prior.feedback.event())>=6)return;
        if(event.equals("silent")){pending.remove(id);return;}
        Sound sound=configured(plugin.getConfig(),event);
        if(sound==null)return;
        if(prior==null)play(player,event);
        else prior.feedback=new Feedback(event,sound);
    }
    static Feedback prefer(Feedback first,Feedback next){return priority(next.event())>priority(first.event())?next:first;}
    static int priority(String event){
        return switch(event){
            case "click" -> 0;
            case "close" -> 1;
            case "open" -> 2;
            case "tab", "join" -> 3;
            case "back", "move", "undo", "map", "kit" -> 4;
            case "invite", "queue", "save", "ready" -> 5;
            case "countdown", "kill", "eliminated" -> 6;
            case "start", "round-end", "match-end" -> 7;
            case "bedwars.tick" -> 5;
            case "bedwars.down","bedwars.kill","bedwars.respawn","bedwars.eliminated" -> 6;
            case "bedwars.final-kill","bedwars.win","bedwars.loss","bedwars.result" -> 7;
            case "bedwars.broken","bedwars.lost","bedwars.observed" -> 9;
            case "error" -> 8;
            default -> 3;
        };
    }
    // Called by FilesConfig.merge before the usual missing-key pass. The shipped
    // button preset had no back cue. The first chest migration kept its 0.45 gain.
    static void migrateDefaults(ConfigurationSection target,ConfigurationSection defaults){
        String revision="sounds.menu-revision";
        if(defaults.getInt(revision)<2||target.getInt(revision)>=2)return;
        if(!target.contains("sounds.back.event")){
            migratePreset(target,defaults,"open","minecraft:ui.button.click",0.45);
        }
        migratePreset(target,defaults,"open","minecraft:block.chest.open",0.55,0.45);
        migratePreset(target,defaults,"back","minecraft:block.chest.close",0.36);
        target.set(revision,2);
    }
    private static void migratePreset(ConfigurationSection target,ConfigurationSection defaults,
                                      String key,String oldEvent,double... oldVolumes){
        String prefix="sounds."+key+".";
        String event=prefix+"event",volume=prefix+"volume";
        if(!oldEvent.equals(target.getString(event))||!target.isString(event)
                ||!defaults.isString(event)||!defaults.contains(volume))return;
        // A custom event or level, including zero volume, belongs to the owner.
        if(target.contains(volume)){
            double level=target.getDouble(volume,Double.NaN);
            if(java.util.Arrays.stream(oldVolumes).noneMatch(v->v==level))return;
        }
        target.set(event,defaults.getString(event));
        target.set(volume,defaults.getDouble(volume));
    }
    static Sound configured(ConfigurationSection config,String event){
        if(event.startsWith("bedwars.")&&!config.getBoolean("sounds.bedwars.enabled",true))return null;
        String path="sounds."+event;
        if(!config.getBoolean("sounds.enabled",true)||!config.getBoolean(path+".enabled",true))return null;
        String name=config.getString(path+".event","").trim();if(name.isBlank())return null;
        double configuredVolume=config.getDouble(path+".volume",0.5);
        if(!Double.isFinite(configuredVolume))throw new IllegalArgumentException("volume must be finite");
        float volume=(float)Math.clamp(configuredVolume,0,1);if(volume==0)return null;
        try{return Sound.sound(Key.key(name),Sound.Source.MASTER,volume,1.0f);}
        catch(net.kyori.adventure.key.InvalidKeyException ex){throw new IllegalArgumentException("invalid event name: "+name,ex);}
    }
    void room(Room room,String event){for(var id:plugin.games.participants(room)){Player p=org.bukkit.Bukkit.getPlayer(id);if(p!=null)play(p,event);}}
}
