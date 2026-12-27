package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.object.ObjectContents;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Built on the main thread only, after the round's actual map and participants are known. */
final class RoundBriefing {
    private RoundBriefing() {}
    record Fighter(UUID id,int team,String name,Component portrait,boolean trackTotems,boolean trackTntMinecarts) {}
    record Stats(double health,int totems,int tntMinecarts) {}

    static boolean claim(Room room){
        if(room.state!=Room.State.PLAYING||room.round<=0||room.generation==room.announcedGeneration)return false;
        room.announcedGeneration=room.generation;
        return true;
    }

    static boolean claimEnd(Room room){
        if(room.state!=Room.State.PLAYING||room.roundFighters.isEmpty()||room.generation==room.reportedEndGeneration)return false;
        room.reportedEndGeneration=room.generation;
        return true;
    }

    static void begin(ArenaPlugin plugin,Room room){
        var fighters=new ArrayList<Fighter>();
        room.roundStats.clear();
        room.members.forEach((id,team)->{
            Player player=Bukkit.getPlayer(id);
            if(player==null||!room.alive.contains(id))return;
            String name=Nicknames.name(player);
            // A missing profile must not cancel a match.
            Component portrait;
            try{portrait=Component.object(ObjectContents.playerHead(Nicknames.profile(player)));}
            catch(RuntimeException error){
                plugin.getLogger().log(java.util.logging.Level.WARNING,"Cannot read round portrait for "+id,error);
                portrait=Component.object(ObjectContents.playerHead(id));
            }
            Stats initial=capture(player);
            fighters.add(new Fighter(id,team,name,portrait,initial.totems()>0,initial.tntMinecarts()>0));
        });
        fighters.sort(Comparator.comparingInt(Fighter::team));
        room.roundFighters=List.copyOf(fighters);
    }

    // The death feed, FFA winner and final report share this snapshot, including after a player leaves.
    static void rename(Room room,UUID id,String current,com.destroystokyo.paper.profile.PlayerProfile profile){
        var fighter=fighter(room,id);
        if(fighter==null)return;
        var portrait=profile==null?Component.object(ObjectContents.playerHead(id)):Component.object(ObjectContents.playerHead(profile));
        var updated=new ArrayList<>(room.roundFighters);
        updated.set(updated.indexOf(fighter),new Fighter(id,fighter.team(),current,portrait,
                fighter.trackTotems(),fighter.trackTntMinecarts()));
        room.roundFighters=List.copyOf(updated);
    }

    static void announce(ArenaPlugin plugin,Room room){
        if(!claim(room))return;
        var fighters=room.roundFighters.stream().filter(fighter->room.members.containsKey(fighter.id())).toList();
        for(Fighter fighter:fighters)
            plugin.text.chatTeam(fighter.id(),fighter.name(),fighter.team());
        send(plugin,room,compose(room,fighters,kitName(plugin,room),mapName(plugin,room),plugin.text,
                name->plugin.text.message("round-intro."+name)));
    }

    static void captureLeaving(Room room,Player player){
        if(room.state!=Room.State.PLAYING||player.getWorld()!=room.world||fighter(room,player.getUniqueId())==null)return;
        room.roundStats.putIfAbsent(player.getUniqueId(),capture(player));
    }

    private static Stats capture(Player player){
        return inventoryStats(player.getHealth(),player.getInventory().getContents());
    }

    static Stats captureDeath(Player player){
        return inventoryStats(0,player.getInventory().getContents());
    }

    static void recordDeath(Room room,UUID id,Stats stats){
        if(fighter(room,id)==null)return;
        if(stats==null){
            Player player=Bukkit.getPlayer(id);
            if(player!=null)stats=captureDeath(player);
        }
        if(stats!=null)room.roundStats.put(id,stats);
    }

    static void report(ArenaPlugin plugin,Room room){
        if(!claimEnd(room))return;
        for(Fighter fighter:room.roundFighters){
            if(!room.alive.contains(fighter.id()))continue;
            Player player=Bukkit.getPlayer(fighter.id());
            if(player!=null&&player.getWorld()==room.world)room.roundStats.put(fighter.id(),capture(player));
        }
        send(plugin,room,composeReport(room,room.roundFighters,room.roundStats,kitName(plugin,room),
                mapName(plugin,room),plugin.text,name->plugin.text.message("round-intro."+name),
                name->plugin.text.message("round-report."+name)));
    }

    static void announceDeath(ArenaPlugin plugin,Room room,UUID victim,UUID killer){
        Fighter victimFighter=fighter(room,victim);
        if(victimFighter==null)return;
        Fighter killerFighter=killer==null||killer.equals(victim)?null:fighter(room,killer);
        String key=killerFighter==null?"death":"kill";
        send(plugin,room,deathLine(plugin.text,plugin.getConfig().getString("prefix",""),
                plugin.text.message("death-feed."+key),killerFighter,victimFighter));
    }

    private static void send(ArenaPlugin plugin,Room room,Component message){
        for(UUID id:plugin.games.participants(room)){
            Player player=Bukkit.getPlayer(id);
            if(player!=null)player.sendMessage(message);
        }
    }

    private static String mapName(ArenaPlugin plugin,Room room){
        if(PitMap.active(room)&&room.pit!=null)
            return plugin.files.menus.getString("arena.pit-map-name","卡坑")+" · "+room.pit.label();
        return plugin.menus.display("maps",room.map);
    }
    private static String kitName(ArenaPlugin plugin,Room room){
        String key=Games.layoutKey(room);
        String kit=room.customKit!=null?plugin.text.message("round-intro.custom"):
                !room.matchTitle.isBlank()?room.matchTitle:
                !key.isEmpty()&&Loadouts.known(key)?plugin.loadouts.name(key):plugin.menus.display("kits",room.kit);
        if(Loadouts.ROGUE.equals(room.matchKey))return kit+" · "+room.draftPool.label();
        return room.individualFree?plugin.text.fill(plugin.text.message("round-intro.individual"),Map.of("kit",kit)):kit;
    }

    static Component compose(Room room,List<Fighter> fighters,String kit,String map,Text text,Function<String,String> template){
        return Component.join(JoinConfiguration.newlines(),composeLines(room,fighters,
                kit,map,text,template,template.apply("header")));
    }

    static Component composeReport(Room room,List<Fighter> fighters,Map<UUID,Stats> stats,String kit,String map,Text text,
                                   Function<String,String> intro,Function<String,String> report){
        var lines=composeLines(room,fighters,kit,map,text,intro,report.apply("header"));
        for(Fighter fighter:fighters){
            Stats values=stats.get(fighter.id());
            if(values!=null)lines.add(statsLine(fighter,values,text,report));
        }
        return Component.join(JoinConfiguration.newlines(),lines);
    }

    private static List<Component> composeLines(Room room,List<Fighter> fighters,String kit,String map,Text text,
                                                Function<String,String> template,String header){
        var teams=new TreeMap<Integer,List<Component>>();
        for(var fighter:fighters)teams.computeIfAbsent(fighter.team,k->new ArrayList<>()).add(
                Component.empty().append(fighter.portrait).append(Component.space()).append(Text.teamName(fighter.name,fighter.team)));
        if(room.monsters!=null)for(int team=0;team<=1;team++){
            var side=room.monsters.side(team==0);
            if(side.total()>0)teams.computeIfAbsent(team,k->new ArrayList<>()).add(
                    Text.teamName((side.flash()?"闪光怪物":"普通怪物")+" × "+side.total(),team));
        }
        var vs=text.parse(template.apply("versus"));
        var memberSeparator=text.parse(template.apply("member-separator"));
        var lines=new ArrayList<Component>();
        lines.add(text.parse(header.replace("{round}",Integer.toString(room.round))));
        if(room.ffa()){
            for(int i=0;i<fighters.size();i+=4){
                var names=fighters.subList(i,Math.min(i+4,fighters.size())).stream()
                        .map(f->teams.get(f.team()).getFirst()).toList();
                lines.add(Component.join(JoinConfiguration.separator(memberSeparator),names));
            }
        }else if(teams.size()==2&&teams.values().stream().allMatch(group->group.size()==1)){
            lines.add(Component.join(JoinConfiguration.separator(vs),teams.values().stream().map(List::getFirst).toList()));
        }else{
            teams.forEach((team,members)->lines.add(Text.teamName(Room.teamName(team),team).append(Component.space())
                    .append(Component.join(JoinConfiguration.separator(memberSeparator),members))));
        }
        var scores=room.mode==Room.Mode.SCORE?room.points:room.wins;
        var score=Component.join(JoinConfiguration.separator(text.parse(template.apply("score-separator"))),
                teams.keySet().stream()
                        .map(team->Text.teamName(Integer.toString(scores.getOrDefault(team,0)),team)).toList());
        Component scoreLine=text.parse(template.apply("score")).replaceText(b->b.matchLiteral("{scores}").replacement(score));
        if(room.matchMode>=0&&room.mode==Room.Mode.ELIMINATION)
            scoreLine=scoreLine.append(text.parse(" &8· ")).append(text.render(template.apply("wins"),Map.of("wins",room.roundsToWin)));
        lines.add(scoreLine);
        lines.add(text.parse(template.apply("kit").replace("{kit}",room.ffa()?"FFA · "+kit:kit)));
        lines.add(text.parse(template.apply("map").replace("{map}",map)));
        return lines;
    }

    private static Component statsLine(Fighter fighter,Stats stats,Text text,Function<String,String> template){
        String items="";
        if(fighter.trackTotems()||stats.totems()>0)items+=template.apply("totems").replace("{count}",Integer.toString(stats.totems()));
        if(fighter.trackTntMinecarts()||stats.tntMinecarts()>0)
            items+=template.apply("tnt-minecarts").replace("{count}",Integer.toString(stats.tntMinecarts()));
        double hearts=Math.max(0,stats.health())/2.0;
        String health=String.format(Locale.ROOT,"%.1f",hearts>0?Math.max(0.1,hearts):0);
        Component line=text.parse(template.apply("player").replace("{health}",health).replace("{items}",items));
        return line.replaceText(b->b.matchLiteral("{player}").replacement(Text.teamName(fighter.name(),fighter.team())));
    }

    static Component deathLine(Text text,String prefix,String template,Fighter killer,Fighter victim){
        Component line=text.parse(prefix+template);
        if(killer!=null)line=line.replaceText(b->b.matchLiteral("{killer}")
                .replacement(Text.teamName(killer.name(),killer.team())));
        return line.replaceText(b->b.matchLiteral("{victim}")
                .replacement(Text.teamName(victim.name(),victim.team())));
    }

    private static Fighter fighter(Room room,UUID id){
        return room.roundFighters.stream().filter(value->value.id().equals(id)).findFirst().orElse(null);
    }

    static Stats inventoryStats(double health,ItemStack[] items){
        int totems=0,tntMinecarts=0;
        for(ItemStack item:items){
            if(item==null)continue;
            Material material=item.getType();
            if(material==Material.TOTEM_OF_UNDYING)totems+=item.getAmount();
            else if(material==Material.TNT_MINECART)tntMinecarts+=item.getAmount();
            else if(StudioKits.isBox(material)){
                var container=item.getData(DataComponentTypes.CONTAINER);
                if(container==null)continue;
                for(ItemStack contents:container.contents()){
                    if(contents.getType()==Material.TOTEM_OF_UNDYING)totems+=contents.getAmount()*item.getAmount();
                    else if(contents.getType()==Material.TNT_MINECART)tntMinecarts+=contents.getAmount()*item.getAmount();
                }
            }
        }
        return new Stats(health,totems,tntMinecarts);
    }
}
