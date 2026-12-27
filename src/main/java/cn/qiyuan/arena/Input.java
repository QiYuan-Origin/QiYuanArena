package cn.qiyuan.arena;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.potion.*;

final class Input {
    record Session(Location anchor,PotionEffect darkness,Consumer<String> callback,Runnable back) { }
    private final Map<UUID,Session> sessions=new ConcurrentHashMap<>();
    private final ArenaPlugin plugin;
    Input(ArenaPlugin plugin){this.plugin=plugin;}
    boolean active(Player p){return sessions.containsKey(p.getUniqueId());}
    Location anchor(Player p){Session s=sessions.get(p.getUniqueId());return s==null?null:s.anchor();}
    void ask(Player p,String label,Consumer<String> callback,Runnable back){
        cancel(p,false);p.closeInventory();
        Session s=new Session(p.getLocation(),p.getPotionEffect(PotionEffectType.DARKNESS),callback,back);sessions.put(p.getUniqueId(),s);
        int seconds=plugin.getConfig().getInt("input.timeout-seconds",60);
        p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS,seconds*20,0,false,false));
        plugin.text.send(p,"input",Map.of("value",label));
        p.showTitle(Title.title(plugin.text.parse(plugin.text.message("input-title")),plugin.text.render(plugin.text.message("input-subtitle"),Map.of("value",label))));
        Bukkit.getScheduler().runTaskLater(plugin,()->{if(sessions.get(p.getUniqueId())==s)cancel(p,true);},seconds*20L);
    }
    void accept(Player p,String value){
        if(value.equalsIgnoreCase("cancel")){cancel(p,true);return;}
        Session s=sessions.remove(p.getUniqueId());if(s==null)return;
        restore(p,s);
        try{s.callback().accept(value.trim());}catch(RuntimeException e){plugin.text.error(p,e.getMessage());s.back().run();}
    }
    void cancel(Player p,boolean back){Session s=sessions.remove(p.getUniqueId());if(s==null)return;restore(p,s);if(back){plugin.text.send(p,"input-cancel");s.back().run();}}
    private void restore(Player p,Session s){p.removePotionEffect(PotionEffectType.DARKNESS);if(s.darkness()!=null)p.addPotionEffect(s.darkness());p.clearTitle();}
}
