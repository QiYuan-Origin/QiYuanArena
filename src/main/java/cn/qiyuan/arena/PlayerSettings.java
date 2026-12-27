package cn.qiyuan.arena;

import java.util.*;
import java.util.function.Consumer;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.persistence.PersistentDataType;

/** Personal HUD, privacy and visual time/weather. World clocks and other plugins' HUDs are never edited. */
final class PlayerSettings {
    private final ArenaPlugin plugin;
    private final Map<UUID,Set<UUID>> hidden = new HashMap<>();
    private final Set<UUID> fixed = new HashSet<>();
    private final Map<UUID,WeatherType> personalWeather = new HashMap<>();
    static final String PROFILE_VIEW = "arena-profile-settings";
    private static final List<String> PREFERENCES = List.of("sidebar","boss","time","watch","duel","shadow","health-shadow","weather");
    static final List<Integer> TIMES = List.of(-1,1000,6000,12000,18000);
    private record Options(List<String> labels,int selected,int count){}
    PlayerSettings(ArenaPlugin plugin){this.plugin=plugin;}
    private NamespacedKey key(String name){return new NamespacedKey(plugin,"settings."+name);}
    static int parseTick(String value){
        if(!value.matches("[0-9]{1,5}"))return -1;
        int n=Integer.parseInt(value);
        return n<24000?n:-1;
    }
    static boolean visible(int mode,boolean playing){return mode==0||mode==1&&!playing;}
    static int optionCount(String name){
        return switch(name){
            case "time" -> TIMES.size();
            case "sidebar","boss","weather" -> 3;
            default -> 2;
        };
    }
    static int defaultValue(String name){
        return switch(name){
            case "sidebar","shadow","health-shadow" -> 1;
            case "time" -> -1;
            default -> 0;
        };
    }
    int value(Player p,String name){
        int fallback=defaultValue(name);
        int v=p.getPersistentDataContainer().getOrDefault(key(name),PersistentDataType.INTEGER,fallback);
        return name.equals("time")?(v>=-1&&v<24000?v:-1):v>=0&&v<optionCount(name)?v:fallback;
    }
    boolean sidebar(Player p,boolean playing){return visible(value(p,"sidebar"),playing);}
    boolean boss(Player p){return visible(value(p,"boss"),true);}
    boolean accepts(Player p){return value(p,"duel")==0;}
    boolean nameShadow(Player viewer){return value(viewer,"shadow")==1;}
    boolean healthShadow(Player viewer){return value(viewer,"health-shadow")==1;}
    boolean publicMatch(Room r){
        if(!r.allowSpectators)return false;
        for(UUID id:r.members.keySet()){
            Player member=Bukkit.getPlayer(id);
            if(member==null||value(member,"watch")!=0)return false;
        }
        return true;
    }
    boolean activeMatch(Room r){
        return r!=null&&r.state==Room.State.PLAYING&&r.world!=null&&plugin.games.rooms.get(r.id)==r;
    }
    boolean watchable(Room r){return activeMatch(r)&&publicMatch(r);}
    // A spectator sees the same match world. Waiting in the lobby and copying a map do not count.
    static WeatherType weatherFor(int weather,int scope,boolean inMatch){
        if(scope==0&&!inMatch)return null;
        return switch(weather){
            case 1 -> WeatherType.CLEAR;
            case 2 -> WeatherType.DOWNFALL;
            default -> null;
        };
    }
    private void releaseWeather(Player p){
        WeatherType applied=personalWeather.remove(p.getUniqueId());
        if(applied==null||p.getPlayerWeather()!=applied)return;
        p.resetPlayerWeather();
        if(p.isOnline())WeatherPackets.syncWeather(p,null);
    }
    // Paper 1.21.11 can send the opposite rain event on reset and omit a stable world's
    // rain level. Restore both values for this connection without touching the world.
    private static final class WeatherPackets {
        private static void syncWeather(Player p,WeatherType override){
            var player=((CraftPlayer)p).getHandle();
            var world=player.level();
            boolean rain=override==null?p.getWorld().hasStorm():override==WeatherType.DOWNFALL;
            player.connection.send(new ClientboundGameEventPacket(rain?ClientboundGameEventPacket.START_RAINING
                    :ClientboundGameEventPacket.STOP_RAINING,0F));
            if(override==null){
                player.updateWeather(-1F,world.getRainLevel(1F),-1F,world.getThunderLevel(1F));
            }else if(!rain){
                player.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE,0F));
                player.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE,0F));
            }
        }
    }
    void applyWeather(Player p){
        if(!p.isOnline())return;
        Room room=plugin.games.room(p);
        boolean inMatch=room!=null&&room.world==p.getWorld()&&(room.state==Room.State.PLAYING||room.state==Room.State.RESETTING);
        WeatherType weather=weatherFor(value(p,"weather"),value(p,"weather-scope"),inMatch);
        if(weather==null){releaseWeather(p);return;}
        // Resends are intentional on world changes and respawns, when the client resets its sky.
        p.setPlayerWeather(weather);
        WeatherPackets.syncWeather(p,weather);
        personalWeather.put(p.getUniqueId(),weather);
    }
    void applySky(Player p){
        applyTime(p);
        applyWeather(p);
    }
    private void applyTime(Player p){
        Room room=plugin.games.room(p);
        int tick=room!=null&&room.monsters!=null&&room.world==p.getWorld()?18000:value(p,"time");
        if(tick>=0){p.setPlayerTime(tick,false);fixed.add(p.getUniqueId());}
        else if(fixed.remove(p.getUniqueId()))p.resetPlayerTime();
    }
    void show(Player p,boolean back){
        boolean external=!back&&plugin.getConfig().getBoolean("menu.root-return.enabled");
        show(p,p,back||external?"return":"close",()->{
            if(back&&plugin.games.room(p)==null)plugin.lobby.home(p);
            else{p.closeInventory();if(external)p.performCommand(plugin.getConfig().getString("menu.root-return.command","menu").replaceFirst("^/",""));}
        });
    }
    void showProfile(Player viewer,Player owner,Runnable back){
        show(viewer,owner,"return",back);
    }
    Map<String,Object> summary(Player owner){
        var values=new HashMap<String,Object>();
        for(String id:PREFERENCES){
            Options options=options(owner,id);
            values.put(id,options.labels().get(options.selected()));
        }
        return values;
    }
    private Options options(Player owner,String id){
        var cfg=plugin.files.menus;
        var labels=new ArrayList<>(cfg.getStringList("preferences."+id+".options"));
        int current=value(owner,id);
        boolean clock=id.equals("time");
        int count=optionCount(id);
        if(labels.size()>count)labels.subList(count,labels.size()).clear();
        while(labels.size()<count)labels.add(cfg.getString("preferences.unnamed-option","未命名选项"));
        int selected=clock?TIMES.indexOf(current):current;
        if(selected<0){
            selected=labels.size();
            labels.add(cfg.getString("preferences.custom","自定义")+" · "+current);
        }
        return new Options(labels,selected,count);
    }
    private void show(Player viewer,Player owner,String exit,Runnable leave){
        boolean editable=viewer.getUniqueId().equals(owner.getUniqueId());
        if(editable)Menus.require(viewer,"arena.settings");
        var ui=plugin.menus;
        var cfg=plugin.files.menus;
        var values=Map.of("player",Nicknames.name(owner));
        var page=ui.page(viewer,27,editable?"arena-preferences":PROFILE_VIEW,values);
        if(!editable){
            page.studioId="arena-preferences";
            page.profileValues=Map.of("player",Nicknames.name(owner));
        }
        Runnable reopen=()->show(viewer,owner,exit,leave);
        page.reopen=reopen;
        for(String id:PREFERENCES){
            String path="preferences."+id+".";
            boolean clock=id.equals("time");
            var options=options(owner,id);
            int selected=options.selected();
            Options scope=id.equals("weather")?options(owner,"weather-scope"):null;
            List<String> lore=new ArrayList<>();
            if(editable){
                lore.addAll(cfg.getStringList(path+"lore"));
                lore.add("");
                for(int i=0;i<options.labels().size();i++)lore.add((i==selected?"&a● ":"&7○ ")+options.labels().get(i));
                if(scope!=null){
                    lore.add("");
                    var range=new StringJoiner("  ",cfg.getString("preferences.weather-scope.label","&7范围  "),"");
                    for(int i=0;i<scope.count();i++)range.add((i==scope.selected()?"&a● ":"&7○ ")+scope.labels().get(i));
                    lore.add(range.toString());
                }
                lore.add("");lore.add(cfg.getString("preferences.cycle",""));
                if(scope!=null)lore.add(cfg.getString("preferences.weather-scope.hint","&eShift + 点击 &7切换范围"));
                if(clock)lore.add(cfg.getString("preferences.enter",""));
            }else{
                lore.add(cfg.getString("preferences.current","&7当前设置  &f{value}")
                        .replace("{value}",options.labels().get(selected)+(scope==null?"":" · "+scope.labels().get(scope.selected()))));
            }
            Consumer<InventoryClickEvent> click=editable?e->{
                Menus.require(viewer,"arena.settings");
                if(scope!=null&&e.isShiftClick()){
                    change(viewer,"weather-scope",1-scope.selected(),reopen);
                    return;
                }
                if(clock&&e.isShiftClick()&&e.isRightClick()){
                    plugin.input.ask(viewer,plugin.text.message("time-prompt"),input->{
                        int tick=parseTick(input);
                        if(tick<0)throw new IllegalArgumentException(plugin.text.message("time-invalid"));
                        change(viewer,id,tick,reopen);
                    },reopen);
                    return;
                }
                int count=options.count();
                int next=selected==count?(e.isRightClick()?count-1:0):Math.floorMod(selected+(e.isRightClick()?-1:1),count);
                change(viewer,id,clock?TIMES.get(next):next,reopen);
            }:null;
            ui.put(page,cfg.getInt(path+"slot"),ui.item(Material.valueOf(cfg.getString(path+"material","PAPER")),
                    cfg.getString(path+"name",id),lore,values),click);
        }
        ui.control(page,cfg.getInt("preferences.exit",22),exit,Map.of(),e->leave.run());
        ui.show(viewer,page);
    }
    private void change(Player p,String name,int v,Runnable reopen){
        Menus.require(p,"arena.settings");
        p.getPersistentDataContainer().set(key(name),PersistentDataType.INTEGER,v);
        Room r=plugin.games.room(p);
        switch(name){
            case "time"->applyTime(p);
            case "weather","weather-scope"->applyWeather(p);
            case "shadow","health-shadow"->plugin.nameplates.refresh(p);
            case "duel"->{if(v!=0)plugin.lobby.rejectIncoming(p);}
            case "watch"->{
                if(v!=0&&r!=null&&r.members.containsKey(p.getUniqueId()))
                    for(UUID id:List.copyOf(r.spectators)){
                        Player viewer=Bukkit.getPlayer(id);
                        if(viewer!=null){plugin.games.leave(viewer,true);plugin.text.send(viewer,"spectate-private");}
                    }
            }
            default->{if(r==null)plugin.hud.refresh(p);else plugin.hud.update(r);}
        }
        reopen.run();
    }
    // Only revoke our own hidePlayer calls. Other plugins can independently hide a player.
    void visibility(Player viewer){
        UUID uid=viewer.getUniqueId();
        Room r=plugin.games.room(viewer);
        boolean spectating=r!=null&&r.world==viewer.getWorld()
                &&(r.spectators.contains(uid)||viewer.getGameMode()==GameMode.SPECTATOR);
        if(!spectating&&!hidden.containsKey(uid))return;
        Set<UUID> mask=hidden.computeIfAbsent(uid,k->new HashSet<>());
        for(Player target:Bukkit.getOnlinePlayers()){
            UUID id=target.getUniqueId();
            if(id.equals(uid))continue;
            if(spectating&&target.getWorld()==r.world&&!r.members.containsKey(id)&&!r.spectators.contains(id)){
                if(mask.add(id))viewer.hidePlayer(plugin,target);
            }else if(mask.remove(id))viewer.showPlayer(plugin,target);
        }
        if(mask.isEmpty())hidden.remove(uid);
    }
    void joined(Player player){
        applySky(player);
        for(Player online:Bukkit.getOnlinePlayers())if(online.getGameMode()==GameMode.SPECTATOR)visibility(online);
    }
    void clear(Player p){
        releaseWeather(p);
        plugin.nameplates.depart(p);
        var mask=hidden.remove(p.getUniqueId());
        if(mask!=null)for(UUID id:mask){var other=Bukkit.getPlayer(id);if(other!=null)p.showPlayer(plugin,other);}
        for(var others:hidden.values())others.remove(p.getUniqueId());
        if(fixed.remove(p.getUniqueId()))p.resetPlayerTime();
    }
}
