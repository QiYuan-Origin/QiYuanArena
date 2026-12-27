package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

final class Parties {
    enum Role {
        LEADER, ADMIN, MEMBER;
        boolean canInvite(){return this!=MEMBER;}
        boolean canAssign(Role target){return this==LEADER&&(target==ADMIN||target==MEMBER);}
        boolean canKick(Role target){return canAssign(target)||this==ADMIN&&target==MEMBER;}
        String key(){return name().toLowerCase(Locale.ROOT);}
    }

    // Shared roster references preserve join order and keep the leader first for match setup.
    static final class Rosters {
        private final Map<UUID,LinkedHashMap<UUID,Role>> teams=new HashMap<>();

        boolean exists(UUID id){return teams.containsKey(id);}
        List<UUID> group(UUID id){return exists(id)?List.copyOf(teams.get(id).keySet()):List.of(id);}
        Role role(UUID id){return exists(id)?teams.get(id).get(id):null;}
        boolean together(UUID a,UUID b){return exists(a)&&teams.get(a)==teams.get(b);}

        void create(UUID id){
            var team=new LinkedHashMap<UUID,Role>();
            team.put(id,Role.LEADER);
            teams.putIfAbsent(id,team);
        }

        boolean join(UUID sender,UUID target){
            var role=role(sender);
            if(role==null||!role.canInvite()||sender.equals(target)||group(target).size()>1)return false;
            var team=teams.get(sender);
            team.put(target,Role.MEMBER);
            teams.put(target,team);
            return true;
        }

        boolean assign(UUID actor,UUID target,Role role){
            if(!together(actor,target)||!role(actor).canAssign(role(target))
                    ||role==Role.LEADER||role==null||role(target)==role)return false;
            teams.get(actor).put(target,role);
            return true;
        }

        List<UUID> remove(UUID id){
            if(!exists(id))return List.of();
            if(role(id)==Role.LEADER){
                List<UUID> members=group(id);
                members.forEach(teams::remove);
                return members;
            }
            teams.remove(id).remove(id);
            return List.of(id);
        }
    }

    private final Rosters rosters=new Rosters();
    private final ArenaPlugin plugin;
    Parties(ArenaPlugin plugin){this.plugin=plugin;}
    List<UUID> group(UUID id){return rosters.group(id);}
    boolean exists(UUID id){return rosters.exists(id);}
    Role role(UUID id){return rosters.role(id);}
    boolean leader(UUID id){return role(id)==Role.LEADER;}
    boolean canInvite(UUID id){return !exists(id)||role(id).canInvite();}
    boolean canAssign(UUID actor,UUID target){return rosters.together(actor,target)&&role(actor).canAssign(role(target));}
    boolean canKick(UUID actor,UUID target){return rosters.together(actor,target)&&role(actor).canKick(role(target));}
    boolean full(UUID id){return group(id).size()>=plugin.getConfig().getInt("limits.max-team-size",8);}
    String roleLabel(UUID id){
        Role role=role(id);
        return plugin.files.menus.getString("party-ui.roles."+(role==null?"none":role.key()),"");
    }

    void create(Player leader){
        UUID id=leader.getUniqueId();
        if(plugin.games.participating(leader)||exists(id))throw new IllegalArgumentException(plugin.text.message("party-create-unavailable"));
        plugin.flow.clear(leader);
        rosters.create(id);
        refresh(id);
    }

    private void refresh(UUID id){
        Player player=Bukkit.getPlayer(id);
        if(player!=null&&player.isOnline()&&plugin.hotbar!=null)plugin.hotbar.refresh(player);
    }

    void validateInvite(Player sender,Player target,boolean pair){
        UUID from=sender.getUniqueId(),to=target.getUniqueId();
        if(plugin.games.participating(sender)||plugin.games.participating(target))
            throw new IllegalArgumentException(plugin.text.message("party-room"));
        if(from.equals(to))throw new IllegalArgumentException(plugin.text.message("party-invite-self"));
        if(!exists(from))throw new IllegalArgumentException(plugin.text.message("party-not-joined"));
        if(!canInvite(from)||pair&&exists(from)&&!leader(from))
            throw new IllegalArgumentException(plugin.text.message(pair?"party-captain-only":"party-invite-permission"));
        if(group(to).size()>1)throw new IllegalArgumentException(plugin.text.message("party-target-grouped"));
        if(pair&&group(from).size()!=1)throw new IllegalArgumentException(plugin.text.message("party-pair-unavailable"));
        if(full(from))throw new IllegalArgumentException(plugin.text.message("party-full"));
    }

    // The active request is consumed by ArenaLobby. Its inviter must still have the original roster.
    void join(Player sender,Player target,boolean pair){
        validateInvite(sender,target,pair);
        UUID from=sender.getUniqueId(),to=target.getUniqueId();
        boolean replacedSolo=exists(to);
        if(!rosters.join(from,to))throw new IllegalArgumentException(plugin.text.message("request-team-changed"));
        if(replacedSolo)plugin.partyChat.leave(to);
        var members=group(from);
        refreshChanged(members,Set.of(to),null,pair?from:null);
    }

    void assign(Player actor,Player target,boolean promote){
        UUID from=actor.getUniqueId(),to=target.getUniqueId();
        if(!canAssign(from,to))throw new IllegalArgumentException(plugin.text.message("party-assign-permission"));
        Role role=promote?Role.ADMIN:Role.MEMBER;
        if(!rosters.assign(from,to,role))throw new IllegalArgumentException(plugin.text.message(promote?"party-already-admin":"party-already-member"));
        if(!promote)plugin.lobby.withdrawPartyInvites(to);
        plugin.lobby.refreshPartyViews(group(from),null,false,null);
        String key=promote?"party-promoted":"party-demoted";
        for(UUID id:group(from)){
            Player member=Bukkit.getPlayer(id);
            if(member!=null)plugin.text.send(member,key,Map.of("player",Nicknames.name(target)));
        }
    }

    void kick(Player actor,Player target){
        UUID from=actor.getUniqueId(),to=target.getUniqueId();
        if(!canKick(from,to))throw new IllegalArgumentException(plugin.text.message("party-kick-permission"));
        remove(to,Nicknames.name(target),null,true);
    }

    void leave(Player player){
        UUID id=player.getUniqueId();
        if(!exists(id))throw new IllegalArgumentException(plugin.text.message("party-not-joined"));
        remove(id,Nicknames.name(player),null,false);
    }

    void disconnect(Player player){
        UUID id=player.getUniqueId();
        if(exists(id))remove(id,Nicknames.name(player),id,false);
    }

    private void remove(UUID id,String name,UUID disconnecting,boolean kicked){
        List<UUID> before=group(id);
        boolean disband=leader(id);
        Set<UUID> removed=Set.copyOf(rosters.remove(id));
        removed.forEach(plugin.partyChat::leave);
        refreshChanged(before,removed,disconnecting,null);
        for(UUID memberId:before){
            if(memberId.equals(disconnecting))continue;
            Player member=Bukkit.getPlayer(memberId);
            if(member==null)continue;
            String key;
            if(disband)key="party-disbanded";
            else if(memberId.equals(id))key=kicked?"party-kicked-self":"party-left-self";
            else key=kicked?"party-kicked":"party-left";
            plugin.text.send(member,key,Map.of("player",name));
        }
    }

    private void refreshChanged(List<UUID> affected,Set<UUID> changedTeam,UUID disconnecting,UUID keepSetup){
        plugin.lobby.partyChanged(affected,changedTeam);
        for(UUID id:affected){
            if(id.equals(disconnecting))continue;
            Player player=Bukkit.getPlayer(id);
            if(player!=null&&player.isOnline())plugin.flow.clear(player);
            refresh(id);
        }
        plugin.lobby.refreshPartyViews(affected,disconnecting,true,keepSetup);
    }

    List<Player> online(Player leader){
        UUID id=leader.getUniqueId();
        if(exists(id)&&!leader(id))throw new IllegalArgumentException(plugin.text.message("party-captain-only"));
        List<Player> players=new ArrayList<>();
        for(UUID member:group(id)){
            Player p=Bukkit.getPlayer(member);
            if(p==null||!p.isOnline())throw new IllegalArgumentException("小队成员尚未在线。");
            players.add(p);
        }
        return players;
    }
}
