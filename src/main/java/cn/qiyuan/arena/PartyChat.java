package cn.qiyuan.arena;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Capture channel intent asynchronously, but resolve the live roster on the server thread. */
final class PartyChat {
    private final ArenaPlugin plugin;
    private final Map<UUID,Object> channels=new ConcurrentHashMap<>();
    PartyChat(ArenaPlugin plugin){this.plugin=plugin;}
    void leave(UUID id){channels.remove(id);}

    void command(Player player,String[] args){
        UUID id=player.getUniqueId();
        if(!plugin.parties.exists(id)){
            leave(id);
            plugin.text.send(player,"party-chat-missing");
            return;
        }
        String message=String.join(" ",args).strip();
        if(message.isEmpty()){
            boolean enabled=channels.remove(id)==null;
            if(enabled)channels.put(id,new Object());
            plugin.text.send(player,enabled?"party-chat-on":"party-chat-off");
        }else send(player,Component.text(message));
    }

    boolean intercept(AsyncChatEvent event){
        Player player=event.getPlayer();
        UUID id=player.getUniqueId();
        Object session=channels.get(id);
        if(session==null)return false;
        event.setCancelled(true);
        Component message=event.message();
        Bukkit.getScheduler().runTask(plugin,()->{
            // Never relay a delayed message to a new party or to global chat.
            if(player.isOnline()&&channels.get(id)==session&&plugin.parties.exists(id))
                send(player,message);
        });
        return true;
    }

    private void send(Player player,Component message){
        Component line=Text.chat(plugin.text.parse(plugin.text.message("party-chat-format")),
                Component.text(Nicknames.name(player)),message);
        for(UUID id:plugin.parties.group(player.getUniqueId())){
            Player recipient=Bukkit.getPlayer(id);
            if(recipient!=null&&recipient.isOnline())recipient.sendMessage(line);
        }
    }
}
