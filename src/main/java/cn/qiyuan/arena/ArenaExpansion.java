package cn.qiyuan.arena;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

final class ArenaExpansion extends PlaceholderExpansion {
    private final ArenaPlugin plugin;
    ArenaExpansion(ArenaPlugin plugin){this.plugin=plugin;}
    @Override public String getIdentifier(){return "arena";}
    @Override public String getAuthor(){return "QiYuan";}
    @Override public String getVersion(){return "1.0.0";}
    @Override public boolean persist(){return true;}
    @Override public String onRequest(OfflinePlayer player,String params){
        if(params.equals("rooms"))return Integer.toString(plugin.games.rooms.size());
        if(params.equals("name")||params.equals("nick"))
            return player==null?"":java.util.Objects.toString(Nicknames.name(player),"");
        Room r=player==null?null:plugin.games.room(player.getUniqueId());if(r==null)return "";
        return switch(params){case "room"->r.id;case "mode"->r.modeName();case "state"->r.stateName();case "players"->Integer.toString(r.members.size());case "round"->Integer.toString(r.round);case "time"->Integer.toString(r.time);case "team"->r.members.containsKey(player.getUniqueId())?FreeForAll.winner(r,r.members.get(player.getUniqueId())):"观战";default->null;};
    }
}
