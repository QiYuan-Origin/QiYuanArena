package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Match admission. Queue tickets can coexist with an open spectator session. */
final class MatchFlow {
    private static final int QUEUE=0, DUEL=1, TEAMS=2, MONSTERS=4;
    private static final String DRAFT=Loadouts.ROGUE;
    private final ArenaPlugin plugin;

    MatchFlow(ArenaPlugin plugin){this.plugin=plugin;}
    // Per-kit FIFO. Public matchmaking always uses its existing automatic map pool.
    private final Map<String,java.util.LinkedHashSet<UUID>> queues=new LinkedHashMap<>();
    private final Map<String,LinkedHashMap<UUID,DuoTicket>> duoQueues=new LinkedHashMap<>();
    private final Map<UUID,DuoTicket> duoTickets=new HashMap<>();
    private final Map<String,QueueFailure> queueFailures=new HashMap<>();
    // Remember the icon actually clicked, even after the player closes the menu or opens another page.
    private final Map<UUID,Map<String,Component>> ticketLabels=new HashMap<>();
    private Activity activity=new Activity(Map.of(),Map.of());

    private record DuoTicket(String kit,UUID leader,List<UUID> members){
        DuoTicket{members=List.copyOf(members);}
        String key(){return "duo:"+kit;}
    }

    private record QueueFailure(long retryAfter,Set<UUID> audience,String reason){}

    record Counts(int playing,int queued){
        Map<String,Integer> values(){return Map.of("playing",playing,"queued",queued);}
    }

    record Activity(Map<String,Set<UUID>> fighters,Map<String,Set<UUID>> tickets){
        Counts counts(List<String> kits){
            return new Counts(count(fighters,kits),count(tickets,kits));
        }

        private static int count(Map<String,Set<UUID>> players,List<String> kits){
            if(kits.size()==1)return players.getOrDefault(kits.getFirst(),Set.of()).size();
            var unique=new HashSet<UUID>();
            for(String kit:kits)unique.addAll(players.getOrDefault(kit,Set.of()));
            return unique.size();
        }
    }

    static Activity activity(Iterable<Room> rooms,Map<String,? extends Set<UUID>> queues,
                             Predicate<UUID> online){
        var fighters=new HashMap<String,Set<UUID>>();
        for(Room room:rooms){
            if(room.state!=Room.State.PLAYING||room.preparing()||room.matchMode==MONSTERS)continue;
            String kit=(room.duo?"duo:":"")+Games.layoutKey(room);
            if(!validQueueKit(kit)||room.members.values().stream().distinct().count()<2)continue;
            for(UUID id:room.alive){
                if(room.members.containsKey(id)&&!room.spectators.contains(id)&&online.test(id))
                    fighters.computeIfAbsent(kit,key->new HashSet<>()).add(id);
            }
        }
        var tickets=new HashMap<String,Set<UUID>>();
        queues.forEach((kit,players)->{
            if(validQueueKit(kit)&&!players.isEmpty())tickets.put(kit,Set.copyOf(players));
        });
        return new Activity(fighters,tickets);
    }

    private static boolean validQueueKit(String kit){
        return kit.startsWith("duo:")?supportsDuo(kit.substring(4)):Loadouts.registered(kit);
    }

    Counts counts(List<String> kits){return activity.counts(kits);}

    boolean queued(Player p,String kit){
        if(kit.startsWith("duo:"))return duoQueued(p,kit.substring(4));
        var q=queues.get(kit);
        return q!=null&&q.contains(p.getUniqueId())&&supports(QUEUE,kit);
    }
    boolean duoQueued(Player player,String kit){
        DuoTicket ticket=duoTickets.get(player.getUniqueId());
        return ticket!=null&&ticket.kit().equals(Loadouts.key(kit))&&supportsDuo(ticket.kit());
    }
    boolean clearDuo(Player player){
        DuoTicket ticket=duoTickets.get(player.getUniqueId());
        if(ticket==null)return false;
        removeDuoTicket(ticket);
        for(UUID id:ticket.members()){
            Player member=Bukkit.getPlayer(id);
            if(member!=null&&member.isOnline())status(member);
        }
        return true;
    }
    boolean clear(Player p){
        return clear(p,true);
    }
    private boolean clear(Player p,boolean updateStatus){
        UUID id=p.getUniqueId();
        DuoTicket duo=duoTickets.get(id);
        boolean removed=removeDuoTicket(id);
        ticketLabels.remove(id);
        if(duo!=null)for(UUID teammate:duo.members()){
            ticketLabels.remove(teammate);
            Player other=Bukkit.getPlayer(teammate);
            if(updateStatus&&other!=null&&other.isOnline()&&!teammate.equals(id))status(other);
        }
        for(var q:queues.values())removed|=q.remove(p.getUniqueId());
        if(removed&&updateStatus)p.sendActionBar(Component.empty());
        return removed;
    }

    private boolean removeDuoTicket(UUID member){
        DuoTicket ticket=duoTickets.get(member);
        if(ticket==null)return false;
        removeDuoTicket(ticket);
        return true;
    }

    private void removeDuoTicket(DuoTicket ticket){
        var byCaptain=duoQueues.get(ticket.kit());
        if(byCaptain!=null){
            byCaptain.remove(ticket.leader(),ticket);
            if(byCaptain.isEmpty())duoQueues.remove(ticket.kit());
        }
        for(UUID id:ticket.members()){
            if(duoTickets.get(id)==ticket)duoTickets.remove(id);
            var labels=ticketLabels.get(id);
            if(labels!=null){labels.remove(ticket.key());if(labels.isEmpty())ticketLabels.remove(id);}
        }
    }
    void reset(){
        for(Player p:Bukkit.getOnlinePlayers())clear(p);
        queues.clear();
        duoQueues.clear();
        duoTickets.clear();
        queueFailures.clear();
        ticketLabels.clear();
    }
    private boolean available(Player p){
        return p!=null&&p.isOnline()&&!p.isDead()&&!plugin.games.participating(p)
                &&p.hasPermission("arena.use")&&p.hasPermission("arena.create")
                &&!plugin.maps.editors.containsKey(p.getUniqueId())&&plugin.parties.group(p.getUniqueId()).size()==1;
    }
    private boolean admissionPending(UUID id){
        Room room=plugin.games.room(id);
        return room!=null&&room.queueAdmissionPending&&room.members.containsKey(id);
    }
    private boolean coolingDown(String key){
        QueueFailure failure=queueFailures.get(key);
        return failure!=null&&failure.retryAfter()>System.nanoTime();
    }
    static Component queueLabel(Key model,Component name){
        return Component.object(QueueSprites.sprite(model)).color(NamedTextColor.WHITE)
                .append(Component.space()).append(name);
    }
    private Component queueLabel(Player player,String kit){
        boolean duo=kit.startsWith("duo:");
        String displayKit=duo?kit.substring(4):kit;
        String path=LegacyKits.path(displayKit);
        String fallback=plugin.files.menus.getString("arena."+path+".material","PAPER").toLowerCase(Locale.ROOT);
        Key model=Key.key(Key.parseable(fallback)?fallback:"paper");
        var emblem=plugin.files.kits.getItemStack("admin-icons."+displayKit);
        if(emblem!=null&&!emblem.isEmpty()){
            var sprite=emblem.getData(DataComponentTypes.ITEM_MODEL);
            if(sprite!=null&&QueueSprites.supported(sprite))model=sprite;
        }
        if(player.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page page
                &&page.owner.equals(player.getUniqueId())){
            for(var icon:page.queueIcons.values())if(icon.kits().contains(kit)){
                Key actual=icon.item().getData(DataComponentTypes.ITEM_MODEL);
                if(actual!=null&&QueueSprites.supported(actual))model=actual;
                break;
            }
        }
        Component name=plugin.text.parse(plugin.loadouts.name(displayKit));
        if(duo)name=Component.text("2v2 ",NamedTextColor.GOLD).append(name);
        return queueLabel(model,name);
    }
    static Component queueStatus(Component template,List<Component> labels){
        var content=Component.join(JoinConfiguration.separator(Component.text(" · ",NamedTextColor.DARK_GRAY)),labels);
        return template.replaceText(b->b.matchLiteral("{kits}").replacement(content));
    }
    private void status(Player p){
        var labels=ticketLabels.computeIfAbsent(p.getUniqueId(),id->new LinkedHashMap<>());
        labels.keySet().removeIf(kit->!queued(p,kit));
        for(String kit:queues.keySet())if(queued(p,kit))
            labels.computeIfAbsent(kit,key->queueLabel(p,key));
        DuoTicket duo=duoTickets.get(p.getUniqueId());
        if(duo!=null&&duoQueued(p,duo.kit()))labels.computeIfAbsent(duo.key(),kit->queueLabel(p,kit));
        if(labels.isEmpty())ticketLabels.remove(p.getUniqueId());
        var template=plugin.text.parse(plugin.text.message(labels.isEmpty()?"queue-empty":"queue-active"));
        p.sendActionBar(queueStatus(template,List.copyOf(labels.values())));
    }
    void tick(){
        var players=new HashSet<UUID>();
        var entries=queues.entrySet().iterator();
        while(entries.hasNext()){
            var entry=entries.next();
            var queue=entry.getValue();
            String requiredPermission=queuePermission(entry.getKey());
            var it=queue.iterator();
            while(it.hasNext()){
                UUID id=it.next();Player p=Bukkit.getPlayer(id);
                if(admissionPending(id))continue;
                if(p!=null)players.add(id);
                if(requiredPermission==null||!available(p)||!p.hasPermission(requiredPermission)){
                    it.remove();
                    if(p==null||plugin.games.participating(p))ticketLabels.remove(id);
                }
            }
            if(queue.isEmpty())entries.remove();
        }
        for(String kit:List.copyOf(queues.keySet()))matchSolo(kit);
        for(var entry:List.copyOf(duoQueues.entrySet())){
            for(DuoTicket ticket:List.copyOf(entry.getValue().values())){
                // An earlier pairing in this snapshot may already have consumed the ticket.
                if(duoTickets.get(ticket.leader())!=ticket)continue;
                if(ticket.members().stream().anyMatch(this::admissionPending))continue;
                if(!validDuoTicket(ticket)){
                    removeDuoTicket(ticket);
                    players.addAll(ticket.members());
                }else if(!matchDuo(ticket))players.addAll(ticket.members());
            }
        }
        for(UUID id:players){
            Player player=Bukkit.getPlayer(id);
            if(player!=null&&player.isOnline()&&!plugin.games.participating(player))status(player);
        }
        var allQueues=new LinkedHashMap<String,Set<UUID>>();
        queues.forEach((kit,ids)->allQueues.put(kit,ids.stream().filter(id->!admissionPending(id))
                .collect(java.util.stream.Collectors.toSet())));
        duoQueues.forEach((kit,tickets)->allQueues.put("duo:"+kit,tickets.values().stream()
                .flatMap(ticket->ticket.members().stream()).filter(id->!admissionPending(id))
                .collect(java.util.stream.Collectors.toSet())));
        var next=activity(plugin.games.rooms.values(),allQueues,id->{
            Player player=Bukkit.getPlayer(id);
            return player!=null&&player.isOnline();
        });
        if(next.equals(activity))return;
        activity=next;
        for(Player p:Bukkit.getOnlinePlayers())plugin.menus.refreshQueue(p);
    }
    static boolean queueView(Menus.Page page){
        return page.kind.startsWith("arena-")||page.flashQueue;
    }
    static boolean flashQueueOpen(Player p){
        return p.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page page&&page.flashQueue;
    }
    private void ticketChanged(Player p){
        status(p);
    }
    private void queue(Player p,String kit){
        UUID id=p.getUniqueId();
        var existing=queues.get(kit);
        if(existing!=null&&existing.remove(id)){
            ticketChanged(p);return;
        }
        if(plugin.lobby.invited(p))throw new IllegalArgumentException("请先处理当前的对战邀请。");
        clearDuo(p);
        queues.computeIfAbsent(kit,k->new java.util.LinkedHashSet<>()).add(id);
        matchSolo(kit);
        if(queued(p,kit)&&!plugin.games.participating(p))ticketChanged(p);
    }

    private void matchSolo(String kit){
        var q=queues.get(kit);
        if(q==null||q.size()<2||coolingDown(kit))return;
        String requiredPermission=permission(kit);
        var pair=q.stream().map(Bukkit::getPlayer)
                .filter(p->available(p)&&p.hasPermission(requiredPermission)&&!plugin.lobby.invited(p)
                        &&!plugin.lobby.inEditor(p))
                .limit(2).toList();
        if(pair.size()!=2)return;
        // Validate again during admission. The first successful lineup consumes the tickets.
        try{
            enter(pair.getFirst(),QUEUE,kit,"",pair.getLast(),false,true,null,null,0,null,null,
                    RogueCards.Pool.FULL,null);
        }catch(RuntimeException failure){
            pairingFailed(kit,Set.of(pair.getFirst().getUniqueId(),pair.getLast().getUniqueId()),
                    Objects.toString(failure.getMessage(),"暂时无法进入对局。"));
        }
    }

    void toggleDuo(Player captain,String kit){
        kit=key(kit);
        if(!supportsDuo(kit))throw new IllegalArgumentException("该套装不适用于当前对战方式。");
        DuoTicket current=duoTickets.get(captain.getUniqueId());
        if(current!=null&&current.kit().equals(kit)){clearDuo(captain);return;}
        if(!plugin.parties.exists(captain.getUniqueId())||!plugin.parties.leader(captain.getUniqueId()))
            throw new IllegalArgumentException("请先创建或加入两人小队，并由队长开始双人匹配。");
        List<Player> team=plugin.parties.online(captain);
        if(team.size()!=2)throw new IllegalArgumentException("双人匹配需要两人小队。");
        if(plugin.lobby.invited(captain))throw new IllegalArgumentException("请先处理当前的对战邀请。");
        if(queueMaps(kit,true).isEmpty())throw new IllegalArgumentException("此玩法暂时没有已发布的可用地图。");
        ItemStack[] source=plugin.loadouts.base(kit);
        if(source==null||source.length!=41)throw new IllegalArgumentException("装备预设不存在。");
        for(Player member:team){
            Menus.require(member,"arena.use");
            Menus.require(member,"arena.create");
            Menus.require(member,permission(kit));
            if(!duoAvailable(member)||plugin.lobby.invited(member))
                throw new IllegalArgumentException(Nicknames.name(member)+" 当前无法加入双人匹配。");
        }
        for(Player member:team)clear(member);
        var ticket=new DuoTicket(kit,captain.getUniqueId(),team.stream().map(Player::getUniqueId).toList());
        duoQueues.computeIfAbsent(kit,unused->new LinkedHashMap<>()).put(ticket.leader(),ticket);
        for(UUID id:ticket.members())duoTickets.put(id,ticket);
        if(!matchDuo(ticket))for(Player member:team)status(member);
    }

    private boolean duoAvailable(Player player){
        return player!=null&&player.isOnline()&&!player.isDead()&&!plugin.games.participating(player)
                &&!plugin.maps.editors.containsKey(player.getUniqueId());
    }

    private boolean validDuoTicket(DuoTicket ticket){
        if(!supportsDuo(ticket.kit()))return false;
        String requiredPermission=permission(ticket.kit());
        Player captain=Bukkit.getPlayer(ticket.leader());
        if(captain==null||!captain.isOnline()||!plugin.parties.leader(ticket.leader()))return false;
        List<UUID> group=plugin.parties.group(ticket.leader());
        if(group.size()!=2||!group.equals(ticket.members()))return false;
        for(UUID id:group){
            Player player=Bukkit.getPlayer(id);
            if(!duoAvailable(player)||!player.hasPermission("arena.use")||!player.hasPermission("arena.create")
                    ||!player.hasPermission(requiredPermission))return false;
        }
        return true;
    }

    private boolean matchDuo(DuoTicket ticket){
        if(!validDuoTicket(ticket)||coolingDown(ticket.key()))return false;
        List<Player> first=players(ticket);
        if(first.stream().anyMatch(p->plugin.lobby.inEditor(p)||plugin.lobby.invited(p)))return false;
        var candidates=duoQueues.get(ticket.kit());
        if(candidates==null)return false;
        for(DuoTicket opponent:List.copyOf(candidates.values())){
            if(opponent==ticket||!validDuoTicket(opponent))continue;
            List<Player> second=players(opponent);
            if(second.stream().anyMatch(p->plugin.lobby.inEditor(p)||plugin.lobby.invited(p)))continue;
            try{
                startDuoMatch(ticket,opponent);
                return true;
            }catch(RuntimeException failure){
                var affected=new HashSet<>(ticket.members());
                affected.addAll(opponent.members());
                pairingFailed(ticket.key(),affected,Objects.toString(failure.getMessage(),"暂时无法进入对局。"));
                return false;
            }
        }
        return false;
    }

    private void pairingFailed(String key,Set<UUID> affected,String reason){
        // Keep original FIFO positions and avoid running a failing admission every tick.
        long retryAfter=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        QueueFailure previous=queueFailures.put(key,new QueueFailure(retryAfter,Set.copyOf(affected),reason));
        for(UUID id:affected){
            if(previous!=null&&previous.audience().contains(id)&&previous.reason().equals(reason))continue;
            Player player=Bukkit.getPlayer(id);
            if(player!=null&&player.isOnline())plugin.text.error(player,reason);
        }
    }

    void completeQueueAdmission(Room room){
        if(!room.queueAdmissionPending)return;
        room.queueAdmissionPending=false;
        clearRoomTickets(room,false);
        queueFailures.remove(queueKey(room));
    }

    void endQueueAdmission(Room room,String failure){
        if(!room.queueAdmissionPending)return;
        room.queueAdmissionPending=false;
        if(failure==null)clearRoomTickets(room,true);
        else pairingFailed(queueKey(room),room.members.keySet(),failure);
    }

    private static String queueKey(Room room){return (room.duo?"duo:":"")+room.matchKey;}

    private void clearRoomTickets(Room room,boolean updateStatus){
        for(UUID id:room.members.keySet()){
            Player fighter=Bukkit.getPlayer(id);
            if(fighter!=null)clear(fighter,updateStatus);
        }
    }

    private void startDuoMatch(DuoTicket first,DuoTicket second){
        List<Player> firstTeam=players(first),secondTeam=players(second);
        String kit=first.kit();
        List<String> pool=queueMaps(kit,true);
        if(pool.isEmpty())throw new IllegalArgumentException("此玩法暂时没有已发布的可用地图。");
        Room room=plugin.games.createRoom(firstTeam.getFirst(),false,QUEUE,kit);
        try{
            room.duo=true;
            room.individualFree=supportsFree(QUEUE,kit);
            room.pvp=PvpRules.match(plugin,QUEUE,kit,null);
            room.matchTitle=plugin.loadouts.name(kit);
            room.openingSplash=true;
            if(Loadouts.flash(kit)){
                room.flashLoadout=Loadouts.flashId(kit);
                room.flashLarge=plugin.flash.usesLargeMap(room.flashLoadout);
            }
            room.duel=kind(kit);
            room.kit=kit.equals("vanilla")?"crystal":kit;
            room.teams=2;
            room.teamSize=2;
            room.friendlyFire=false;
            room.mode=Room.Mode.ELIMINATION;
            room.anyMap=true;
            assignMatchMap(room,pool.get(ThreadLocalRandom.current().nextInt(pool.size())));
            room.healthDisplayEnabled=HealthRules.resolve(plugin,room.matchKey,null);
            room.allowSpectators=true;
            plugin.games.joinParty(secondTeam.getFirst(),room);
            if(room.members.size()!=room.capacity()||room.members.values().stream().distinct().count()!=2)
                throw new IllegalArgumentException("小队成员已变动，双人匹配已取消。");
            confirm(room);
        }catch(RuntimeException failure){plugin.games.cancelMatch(room);throw failure;}
    }

    private List<Player> players(DuoTicket ticket){
        if(!validDuoTicket(ticket))throw new IllegalArgumentException("小队成员已变动，双人匹配已取消。");
        return ticket.members().stream().map(Bukkit::getPlayer).toList();
    }

    // Public matchmaking includes duo tickets. Private matches do not affect lifetime K/D.
    static boolean countsCareerCombat(int mode){
        return mode==QUEUE||mode<0;
    }

    static String modeTitle(int mode){
        return switch(mode){
            case QUEUE -> "匹配对决";
            case DUEL -> "指定对决";
            case TEAMS -> "队伍 PvP";
            case MONSTERS -> "队伍 vs 怪物";
            default -> throw new IllegalArgumentException("请选择对战方式。");
        };
    }

    static String key(String kit){
        String key=canonicalKit(kit);
        if(Loadouts.retired(key)||!Loadouts.registered(key))throw new IllegalArgumentException("请选择有效的装备套装。");
        return key;
    }

    static String permission(String kit){
        String normalized=key(kit);
        if(!Loadouts.known(normalized))return "arena.duel.custom";
        if(Loadouts.flash(normalized))return "arena.duel.flash";
        if(LegacyKits.contains(normalized))return "arena.duel.legacy";
        return "arena.duel."+switch(normalized){
            case "vanilla" -> "crystal";
            default -> normalized;
        };
    }

    // An administrator can withdraw a custom Kit while its matchmaking tickets still exist.
    static String queuePermission(String kit){
        return supports(QUEUE,kit)?permission(kit):null;
    }

    private static Room.Duel kind(String kit){
        if(Loadouts.flash(kit))return Room.Duel.FLASH;
        return switch(kit){
            case "sword" -> Room.Duel.SWORD;
            default -> Room.Duel.CUSTOM;
        };
    }
    static String mapGroup(String kit){
        if(PitMap.KEY.equals(kit))return PitMap.KEY;
        if(BedWars.kit(kit))return BedWars.KIT;
        return switch(kit){
            case "vanilla","cart" -> "vanilla";
            case "mace","spear","spearmace","flash" -> "mace";
            default -> "round";
        };
    }
    static Games.LargeMode large(String kit){
        return switch(mapGroup(kit)){
            case "vanilla" -> Games.LargeMode.CRYSTAL;
            case "mace" -> Games.LargeMode.MACE;
            default -> null;
        };
    }

    static boolean teamFight(int mode,boolean duo){
        return mode==TEAMS||mode==MONSTERS||mode==QUEUE&&duo;
    }
    // Team battles share the large square courts, without inheriting the Mace kit.
    // Keep the excavatable arena for Vanilla and Cart, including in FFA and duo queues.
    static Games.LargeMode poolFor(String kit,boolean teamFight,Boolean flashLarge){
        if(PitMap.KEY.equals(kit))return null;
        if(teamFight)return large(kit)==Games.LargeMode.CRYSTAL?Games.LargeMode.CRYSTAL:Games.LargeMode.MACE;
        if(DRAFT.equals(kit))return null;
        if(flashLarge!=null)return flashLarge?Games.LargeMode.MACE:null;
        return large(kit);
    }

    String group(String kit){
        return Loadouts.flash(kit)?(plugin.flash.usesLargeMap(Loadouts.flashId(kit))?"mace":"round"):mapGroup(kit);
    }

    List<String> maps(String kit){return maps(kit,false);}
    List<String> maps(String kit,boolean teamFight){
        String normalized=key(kit);
        return stockMaps(normalized,teamFight);
    }
    List<String> stockMaps(String kit,boolean duo){
        return poolMaps(kit,duo,AdminKitDraft.Pool.DEFAULT);
    }
    List<String> poolMaps(String kit,boolean duo,AdminKitDraft.Pool type){
        if(PitMap.KEY.equals(kit))return List.of(PitMap.KEY);
        if(DRAFT.equals(kit))type=AdminKitDraft.Pool.DEFAULT;
        if(BedWars.kit(kit))return duo?List.of():bedWarsMaps();
        if(type==AdminKitDraft.Pool.FLOOR)return OverworldMap.floorIds();
        Boolean flashLarge=Loadouts.flash(kit)?plugin.flash.usesLargeMap(Loadouts.flashId(kit)):null;
        return mapsForPool(kit,type.resolve(poolFor(kit,duo,flashLarge)),type==AdminKitDraft.Pool.DEFAULT);
    }
    private List<String> queueMaps(String kit,boolean duo){
        var type=AdminKitDraft.Pool.read(plugin.files.kits,kit,duo);
        return filterQueueMaps(plugin.files.kits,kit,poolMaps(kit,duo,type),duo);
    }
    static List<String> filterQueueMaps(ConfigurationSection kits,String kit,List<String> pool,boolean duo){
        var blocked=AdminKitDraft.blocked(kits,kit,duo);
        return blocked.isEmpty()?pool:pool.stream().filter(id->!blocked.contains(id)).toList();
    }
    private List<String> rotationMaps(Room room,Games.LargeMode pool){
        if(PitMap.KEY.equals(room.matchKey))return List.of(PitMap.KEY);
        boolean floor=room.matchMode==QUEUE&&room.queuePool==AdminKitDraft.Pool.FLOOR;
        var available=BedWars.kit(room.matchKey)?bedWarsMaps():floor?OverworldMap.floorIds():
                mapsForPool(room.matchKey,pool,room.queuePool==AdminKitDraft.Pool.DEFAULT);
        return room.matchMode==QUEUE?filterQueueMaps(plugin.files.kits,room.matchKey,available,room.duo):available;
    }
    private List<String> bedWarsMaps(){
        return bedWarsMaps(plugin.getConfig(),id->plugin.maps.valid(id,2));
    }
    static List<String> bedWarsMaps(ConfigurationSection config,Predicate<String> published){
        return config.getStringList("duels.bedwars-maps").stream().filter(BedWars::island)
                .distinct().filter(published).toList();
    }
    private List<String> mapsForPool(String kit,Games.LargeMode pool,boolean automatic){
        var available=pool==null?plugin.games.roundMaps():plugin.games.largeMaps(pool);
        // A fresh bundled-world installation has medium courts, but no legacy M/C worlds.
        // Keep explicit admin pools and any installed legacy courts authoritative, even when unpublished.
        if(available.isEmpty()&&automatic&&pool==Games.LargeMode.MACE
                &&pool.maps.stream().noneMatch(id->Maps.templateReady(plugin.maps.templates().resolve(id)))){
            available=mediumCourts(plugin.games.roundMaps(),plugin.getConfig());
        }
        if(LegacyKits.uhc(kit))return available.stream().filter(id->Duels.uhcGeometry(
                plugin.getConfig().getConfigurationSection("duels.boundaries."+id),pool==Games.LargeMode.MACE)).toList();
        if(kit.equals("team"))return available.stream().filter(plugin.games::teamMapAvailable).toList();
        return available;
    }
    static List<String> mediumCourts(List<String> published,ConfigurationSection config){
        return published.stream().filter(Games::newCourt).filter(id->{
            var bounds=config.getConfigurationSection("duels.boundaries."+id);
            return Duels.uhcGeometry(bounds,true);
        }).toList();
    }

    // Private matches may select a published arena outside the kit's automatic pool.
    // Custom published maps use their configured shape to determine their category.
    // Keep the public picker distinct from the two legacy combat-geometry groups.
    // RT, SQ and the sanctuaries are the 96-block courts, regardless of aspect ratio.
    static String mapCategory(String id,ConfigurationSection geometry){
        if(Games.newCourt(id))return "medium";
        return largeMap(id,geometry)?"large":"small";
    }

    List<String> selectableMaps(String kit,String category){
        return selectableMaps(kit,category,false);
    }
    List<String> selectableMaps(String kit,String category,boolean teamFight){
        String normalized=key(kit);
        if(PitMap.KEY.equals(normalized))return List.of();
        if(DRAFT.equals(normalized))return maps(normalized,teamFight).stream()
                .filter(id->mapCategory(id,geometry(id)).equals(category)).toList();
        if(BedWars.kit(normalized))return "large".equals(category)?bedWarsMaps():List.of();
        return plugin.maps.names().stream().filter(id->!BedWars.island(id))
                .filter(id->mapCategory(id,geometry(id)).equals(category))
                .filter(id->publishedChoice(normalized,id)).toList();
    }

    private ConfigurationSection geometry(String id){
        return plugin.getConfig().getConfigurationSection("duels.boundaries."+id);
    }

    static boolean largeMap(String id,ConfigurationSection geometry){
        var generated=OverworldMap.parse(id);
        return BedWars.island(id)||generated!=null&&generated.flat()||Games.LargeMode.fromMap(id)!=null
                ||geometry!=null&&"square".equalsIgnoreCase(geometry.getString("shape"));
    }

    private boolean publishedChoice(String kit,String id){
        if(PitMap.KEY.equals(kit)||PitMap.KEY.equals(id))return false;
        if(BedWars.kit(kit)!=BedWars.island(id))return false;
        if(BedWars.kit(kit)&&!plugin.getConfig().getStringList("duels.bedwars-maps").contains(id))return false;
        if(!plugin.maps.valid(id,2))return false;
        ConfigurationSection bounds=geometry(id);
        return !LegacyKits.uhc(kit)||Duels.uhcGeometry(bounds,largeMap(id,bounds));
    }

    boolean mapAvailable(Player owner,String kit,String map){
        String normalized=key(kit);
        if(PitMap.KEY.equals(normalized)||PitMap.KEY.equals(map))return PitMap.KEY.equals(normalized)&&PitMap.KEY.equals(map);
        var generated=OverworldMap.parse(map);
        if(DRAFT.equals(normalized))return generated==null&&!BedWars.island(map)
                &&(maps(normalized,false).contains(map)||maps(normalized,true).contains(map));
        return generated!=null?!BedWars.kit(normalized)&&generated.allowed(owner):publishedChoice(normalized,map);
    }

    void validateMapChoice(Player owner,String kit,String map,boolean teamFight){
        kit=key(kit);
        if(BedWars.kit(kit)&&teamFight)throw new IllegalArgumentException("该套装不适用于当前对战方式。");
        if(map==null||map.isBlank()){
            if(maps(kit,teamFight).isEmpty())throw new IllegalArgumentException("此玩法暂时没有已发布的可用地图。");
        }else if(DRAFT.equals(kit)){
            if(!maps(kit,teamFight).contains(map))throw new IllegalArgumentException("这张地图已下架或不适用于当前玩法。");
        }else if(OverworldMap.parse(map)!=null&&!OverworldMap.allowed(map,owner)){
            throw new IllegalArgumentException("此尺寸仅向管理员开放。");
        }else if(!mapAvailable(owner,kit,map)){
            throw new IllegalArgumentException("这张地图已下架或不适用于当前玩法。");
        }
    }

    private String chooseMap(Player owner,String kit,String request,boolean teamFight,boolean matching){
        if(!request.isEmpty()){
            validateMapChoice(owner,kit,request,teamFight);
            return request;
        }
        List<String> pool=matching?queueMaps(kit,teamFight):maps(kit,teamFight);
        if(pool.isEmpty())throw new IllegalArgumentException("此玩法暂时没有已发布的可用地图。");
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    static String requestedMap(int mode,String map){
        if(mode!=DUEL&&mode!=TEAMS&&mode!=MONSTERS)return "";
        String id=map==null?"":map.strip().toLowerCase(Locale.ROOT);
        return Set.of("auto","random","*").contains(id)?"":id;
    }

    static boolean accepts(Room r,int mode,String kit){
        return mode==QUEUE&&r.matchMode==mode&&r.matchKey.equals(kit)
                &&(!BedWars.kit(kit)||!r.duo&&r.teamSize==1&&r.teams==2)
                &&!r.privateRoom&&r.state==Room.State.WAITING&&r.members.size()==r.teamSize;
    }

    static boolean isNonFlashDuel(Room room){
        return room!=null&&room.matchMode==DUEL&&!Loadouts.flash(room.matchKey)&&!Loadouts.fixedMatch(room.matchKey);
    }

    static boolean supports(int mode,String kit){
        if(!Loadouts.playableKey(kit))return false;
        // Each island has exactly one spawn and one bed.
        if(BedWars.kit(kit))return mode==QUEUE||mode==DUEL;
        return switch(mode){
            case QUEUE,DUEL,TEAMS -> true;
            case MONSTERS -> !LegacyKits.contains(kit)&&!Loadouts.fixedMatch(kit);
            default -> false;
        };
    }
    static boolean supportsDuo(String kit){
        return !BedWars.kit(kit)&&supports(QUEUE,kit);
    }

    // Public admission validates the host alone before joinParty seats the second fighter.
    static boolean bedWarsLineup(Room r,Predicate<UUID> soloHuman){
        if(!supports(r.matchMode,r.matchKey)||r.duo||r.partySplit!=null||r.teams!=2||r.teamSize!=1
                ||r.monsters!=null||r.queuePool!=AdminKitDraft.Pool.DEFAULT||!BedWars.island(r.map))return false;
        boolean joining=r.matchMode==QUEUE&&r.state==Room.State.WAITING&&r.members.size()==1;
        return (joining||r.members.size()==2&&r.members.containsValue(1))&&r.members.containsValue(0)
                &&r.members.keySet().stream().allMatch(soloHuman);
    }

    static boolean supportsFree(int mode,String kit){
        return "vanilla".equals(kit)&&(mode==QUEUE||mode==DUEL||mode==TEAMS||mode==MONSTERS);
    }

    void teamBattle(Player captain,String kit,PartySplit split,PvpRules rules){
        teamBattle(captain,kit,split,rules,null);
    }
    void teamBattle(Player captain,String kit,PartySplit split,PvpRules rules,Boolean healthDisplayOverride){
        teamBattle(captain,kit,split,rules,healthDisplayOverride,"");
    }
    void teamBattle(Player captain,String kit,PartySplit split,PvpRules rules,Boolean healthDisplayOverride,String map){
        teamBattle(captain,kit,split,rules,healthDisplayOverride,map,0);
    }
    void teamBattle(Player captain,String kit,PartySplit split,PvpRules rules,Boolean healthDisplayOverride,String map,int wins){
        teamBattle(captain,kit,split,rules,healthDisplayOverride,map,wins,RogueCards.Pool.FULL,null);
    }
    void teamBattle(Player captain,String kit,PartySplit split,PvpRules rules,Boolean healthDisplayOverride,String map,
                    int wins,RogueCards.Pool pool,PitMap pit){
        enter(captain,TEAMS,key(kit),map,null,false,true,null,Objects.requireNonNull(split),wins,rules,
                healthDisplayOverride,pool,pit);
    }

    void monsters(Player captain,String kit,FlashMonsterPlan plan,PvpRules rules,Boolean healthDisplayOverride,
                  boolean free,String map,int wins){
        kit=key(kit);
        if(!supports(MONSTERS,kit))throw new IllegalArgumentException("该套装不适用于当前对战方式。");
        if(free&&!supportsFree(MONSTERS,kit))throw new IllegalArgumentException("自由配装仅用于原版对决。");
        if(plan==null||plan.side(false).total()<1)throw new IllegalArgumentException("敌方至少需要一只怪物。");
        if(!plugin.parties.exists(captain.getUniqueId()))throw new IllegalArgumentException(plugin.text.message("party-not-joined"));
        Menus.require(captain,"arena.create");
        List<Player> players=party(captain,MONSTERS,kit,null);
        validateMonsterTeamSize(players.size());
        ItemStack[] source=plugin.loadouts.base(kit);
        if(source==null||source.length!=41)throw new IllegalArgumentException("装备预设不存在。");
        String request=requestedMap(MONSTERS,map);
        String selectedMap=chooseMap(captain,kit,request,true,false);
        Room room=plugin.games.createRoom(captain,true,MONSTERS,kit);
        try{
            room.monsters=plan;
            room.teamSize=players.size();
            room.members.replaceAll((id,team)->0);
            room.pvp=PvpRules.match(plugin,MONSTERS,kit,rules);
            room.healthDisplayOverride=healthDisplayOverride;
            room.matchTitle=plugin.loadouts.name(kit)+" · 怪物队伍对决";
            room.duel=kind(kit);room.kit=kit.equals("vanilla")?"crystal":kit;room.teams=2;room.friendlyFire=false;
            if(Loadouts.flash(kit)){
                room.flashLoadout=Loadouts.flashId(kit);
                room.flashLarge=plugin.flash.usesLargeMap(room.flashLoadout);
            }
            room.individualFree=free;
            room.mode=Room.Mode.ELIMINATION;room.anyMap=request.isEmpty();
            room.allowSpectators=true;
            assignMatchMap(room,selectedMap);
            applyWinTarget(room,wins);
            room.healthDisplayEnabled=HealthRules.resolve(plugin,room.matchKey,healthDisplayOverride);
            confirm(room);
        }catch(RuntimeException failure){plugin.games.cancelMatch(room);throw failure;}
    }

    private void validateMonsterTeamSize(int players){
        if(players<1||players>plugin.getConfig().getInt("limits.max-team-size",8))
            throw new IllegalArgumentException("队伍人数必须在 1 至服务器上限之间。");
    }

    private List<Player> party(Player leader,int mode,String kit,PartySplit split){
        if(mode==TEAMS){
            if(split==null)throw new IllegalArgumentException("请先由队长分配红蓝两队。");
            split.validate(leader.getUniqueId(),plugin.parties.group(leader.getUniqueId()),plugin.getConfig().getInt("limits.max-team-size",8));
        }
        List<Player> people=plugin.parties.online(leader);
        if(!teamFight(mode,false)&&people.size()!=1)throw new IllegalArgumentException("一对一决斗请先离开小队。");
        for(Player member:people){
            Menus.require(member,"arena.use");
            Menus.require(member,permission(kit));
            if(teamFight(mode,false)&&plugin.lobby.inEditor(member))
                throw new IllegalArgumentException(Nicknames.name(member)+" 正在编辑，请结束编辑后再开始。");
            if(!member.isOnline()||member.isDead()||plugin.games.participating(member)||plugin.maps.editors.containsKey(member.getUniqueId())
                    ||mode==MONSTERS&&plugin.lobby.invited(member))
                throw new IllegalArgumentException("参赛玩家需要在线，且不能在房间、地图编辑或复活中。");
        }
        return people;
    }

    void start(Player p,int mode,String kit,String map,Player target,boolean free){
        start(p,mode,kit,map,target,free,null,null);
    }
    void start(Player p,int mode,String kit,String map,Player target,boolean free,PvpRules rules,Boolean healthDisplayOverride){
        kit=key(kit);
        if(mode==DUEL)duel(p,target,kit,map,free,true,null,kitWins(plugin.getConfig(),plugin.files.kits,kit),rules,healthDisplayOverride);
        else if(mode==QUEUE)enter(p,mode,kit,map,null,free,true,null,null,0,rules,healthDisplayOverride,
                RogueCards.Pool.FULL,null);
        else throw new IllegalArgumentException("请选择对战方式。");
    }

    // Invitations describe the rules only. Each player supplies their own inventory.
    void duel(Player p,Player target,String kit,String map,boolean free,boolean splash,Boolean bounce){
        duel(p,target,kit,map,free,splash,bounce,kitWins(plugin.getConfig(),plugin.files.kits,kit));
    }
    void duel(Player p,Player target,String kit,String map,boolean free,boolean splash,Boolean bounce,int wins){
        duel(p,target,kit,map,free,splash,bounce,wins,PvpRules.forKit(plugin,kit));
    }
    void duel(Player p,Player target,String kit,String map,boolean free,boolean splash,Boolean bounce,int wins,PvpRules rules){
        duel(p,target,kit,map,free,splash,bounce,wins,rules,null);
    }
    void duel(Player p,Player target,String kit,String map,boolean free,boolean splash,Boolean bounce,int wins,
              PvpRules rules,Boolean healthDisplayOverride){
        duel(p,target,kit,map,free,splash,bounce,wins,rules,healthDisplayOverride,RogueCards.Pool.FULL,null);
    }
    void duel(Player p,Player target,String kit,String map,boolean free,boolean splash,Boolean bounce,int wins,
              PvpRules rules,Boolean healthDisplayOverride,RogueCards.Pool pool,PitMap pit){
        kit=key(kit);
        if(Loadouts.fixedMatch(kit))wins=fixedWins(kit);
        if(wins<1||wins>99)throw new IllegalArgumentException(plugin.text.message("duel-rounds-invalid"));
        if(target==null||!target.isOnline()||target.getUniqueId().equals(p.getUniqueId()))
            throw new IllegalArgumentException("请选择一名在线的对手。");
        if(!plugin.settings.accepts(target))throw new IllegalArgumentException(plugin.text.message("duel-private"));
        if(free&&!kit.equals("vanilla"))throw new IllegalArgumentException("自由配装仅用于原版指定对决。");
        enter(p,DUEL,kit,map,target,free,splash,bounce,null,wins,rules,healthDisplayOverride,pool,pit);
    }
    static void applyWinTarget(Room room,int wins){
        int fixed=fixedWins(room.matchKey);
        if(fixed>0){room.roundsToWin=fixed;return;}
        // Zero retains the resolved Kit/preset default, including single-round monster matches.
        if(wins<0||wins>99)throw new IllegalArgumentException("先赢局数超出范围。");
        if(wins>0&&(room.matchMode==DUEL||room.matchMode==TEAMS||room.matchMode==MONSTERS))room.roundsToWin=wins;
    }
    private void enter(Player p,int mode,String kit,String map,Player target,boolean free,boolean splash,
                       Boolean bounce,PartySplit split,int wins,PvpRules rules,Boolean healthDisplayOverride,
                       RogueCards.Pool pool,PitMap pit){
        if(mode==MONSTERS||!supports(mode,kit))throw new IllegalArgumentException("该套装不适用于当前对战方式。");
        if(PitMap.KEY.equals(kit)&&split!=null&&split.ffa())
            throw new IllegalArgumentException("卡坑仅支持红蓝两队对战。");
        if(free&&!supportsFree(mode,kit))throw new IllegalArgumentException("自由配装仅用于原版对决。");
        Menus.require(p,"arena.create");
        if(plugin.getConfig().getInt("limits.max-team-size",8)<1)throw new IllegalArgumentException("当前队伍人数超出服务器限制。");
        party(p,mode,kit,split);
        if(target!=null)party(target,mode,kit,null);
        String request=requestedMap(mode,map);
        String selectedMap=chooseMap(p,kit,request,teamFight(mode,false),mode==QUEUE);
        // Resolve the server's standard kit before moving players or opening a queue.
        ItemStack[] source=plugin.loadouts.base(kit);
        if(source==null||source.length!=41)throw new IllegalArgumentException("装备预设不存在。");
        if(mode==QUEUE&&target==null){queue(p,kit);return;}
        Room r=plugin.games.createRoom(p,mode==DUEL||mode==TEAMS,mode,kit);
        try{
            r.pvp=PvpRules.match(plugin,mode,kit,rules);
            r.healthDisplayOverride=healthDisplayOverride;
            r.matchTitle=plugin.loadouts.name(kit);
            r.openingSplash=splash;
            if(bounce!=null)r.pearlBounce=bounce;
            if(Loadouts.flash(kit)){
                r.flashLoadout=Loadouts.flashId(kit);
                r.flashLarge=plugin.flash.usesLargeMap(r.flashLoadout);
            }
            r.duel=kind(kit);r.kit=kit.equals("vanilla")?"crystal":kit;
            r.teams=split!=null&&split.ffa()?split.teams():2;
            r.teamSize=split==null||split.ffa()?1:split.largest();
            r.friendlyFire=false;r.mode=Room.Mode.ELIMINATION;
            if(split!=null){
                r.partySplit=split;
                r.members.replaceAll((id,side)->split.side(id));
                if(!split.matches(r.members))throw new IllegalArgumentException("队伍成员已变动，请重新分队。");
            }
            r.anyMap=request.isEmpty();
            if(mode==DUEL||mode==TEAMS){
                if(DRAFT.equals(kit))r.draftPool=Objects.requireNonNullElse(pool,RogueCards.Pool.FULL);
                if(PitMap.KEY.equals(kit)&&pit!=null)r.pit=PitMap.read(plugin.getConfig(),pit.x(),pit.y(),pit.z());
            }
            assignMatchMap(r,selectedMap);
            r.healthDisplayEnabled=HealthRules.resolve(plugin,r.matchKey,healthDisplayOverride);
            applyWinTarget(r,wins);
            r.individualFree=supportsFree(mode,kit);
            r.allowSpectators=true;
            if(target!=null){
                r.invited.add(target.getUniqueId());
                plugin.games.joinParty(target,r);
            }
            confirm(r);
        }catch(RuntimeException failure){plugin.games.cancelMatch(r);throw failure;}
    }

    void nextRound(Room r){
        if(!r.anyMap)return;
        // Keep Flash's pool tied to the equipment frozen at match start, even after a reload.
        rotateRound(r,r.matchMode<0?plugin.games.roundMaps():rotationMaps(r,Games.largeMode(r)));
    }

    static void rotateRound(Room r,List<String> pool){
        if(!r.anyMap)return;
        var available=new ArrayList<>(pool);
        java.util.Collections.shuffle(available);
        String next=Games.rotate(available,r.map);
        if(r.matchMode>=0)bindMap(r,next);else r.map=next;
    }

    private static void bindMap(Room r,String id){
        // During rotation, keep the room's existing automatic pool restrictions.
        // Fixed maps use the selected template, regardless of the original kit pool.
        if(PitMap.KEY.equals(r.matchKey)||PitMap.KEY.equals(id)){
            if(!PitMap.KEY.equals(r.matchKey)||!PitMap.KEY.equals(id)||r.ffa()||r.teams!=2||!supports(r.matchMode,r.matchKey))
                throw new IllegalArgumentException("卡坑仅支持专属地图和红蓝两队对战。");
            r.map=PitMap.KEY;
            r.build=true;
            r.preset="";
            return;
        }
        if(DRAFT.equals(r.matchKey)){
            // A private saved choice must meet the same dimensions as an automatic draw.
            var shape=Games.LargeMode.fromMap(id);
            boolean compatible=r.teamFight()?shape==Games.LargeMode.MACE||Games.newCourt(id):shape==null;
            if(!supports(r.matchMode,r.matchKey)||!compatible||OverworldMap.parse(id)!=null)
                throw new IllegalArgumentException("这张地图不适用于当前匹配。");
        }
        if(BedWars.kit(r.matchKey)!=BedWars.island(id)
                ||BedWars.kit(r.matchKey)&&(!supports(r.matchMode,r.matchKey)||r.duo||r.partySplit!=null))
            throw new IllegalArgumentException("这张地图不适用于当前匹配。");
        var pool=Games.largeMode(r);
        boolean floorQueue=r.matchMode==QUEUE&&r.queuePool==AdminKitDraft.Pool.FLOOR;
        boolean medium=pool==Games.LargeMode.MACE&&r.queuePool==AdminKitDraft.Pool.DEFAULT&&Games.newCourt(id);
        if(r.anyMap&&(floorQueue?!OverworldMap.floorIds().contains(id):r.teamFight()&&!medium&&(pool==null||!pool.maps.contains(id))))
            throw new IllegalArgumentException("这张地图不适用于当前匹配。");
        r.map=id;
        pool=Games.largeMode(r);
        r.build=!DRAFT.equals(r.matchKey)&&(BedWars.kit(r.matchKey)||LegacyKits.uhc(r.matchKey)||OverworldMap.parse(id)!=null||pool!=null&&pool.build);
        r.preset=pool!=null&&pool.maps.contains(id)?pool.preset(id):r.matchKey.equals("team")?"team_"+id:"";
    }

    // A new custom Kit can be edited before registration. Keep the same aliases as key().
    private static String canonicalKit(String kit){
        String id=kit==null?"":LegacyKits.normalize(kit.toLowerCase(Locale.ROOT));
        return switch(id){case "crystal" -> "vanilla";default -> id;};
    }

    static int fixedWins(String kit){
        if(PitMap.KEY.equalsIgnoreCase(kit))return 1;
        return DRAFT.equalsIgnoreCase(kit)?9:0;
    }

    static int defaultWins(ConfigurationSection config,String kit){
        int fixed=fixedWins(kit);
        if(fixed>0)return fixed;
        String id=FilesConfig.id(canonicalKit(kit));
        return Math.clamp(config.getInt("duels.kit-rounds-to-win."+id,config.getInt("duels.rounds-to-win",3)),1,99);
    }

    static int kitWins(ConfigurationSection config,ConfigurationSection kits,String kit){
        int fixed=fixedWins(kit);
        if(fixed>0)return fixed;
        return Math.clamp(kits.getInt("admin-rounds-to-win."+FilesConfig.id(canonicalKit(kit)),defaultWins(config,kit)),1,99);
    }

    private void assignMatchMap(Room r,String id){
        assignMatchMap(r,id,plugin.getConfig(),plugin.files.presets,plugin.files.kits);
    }

    static void assignMatchMap(Room r,String id,ConfigurationSection config,ConfigurationSection presets,ConfigurationSection kits){
        if(r.matchMode==QUEUE)r.queuePool=BedWars.kit(r.matchKey)?AdminKitDraft.Pool.DEFAULT:AdminKitDraft.Pool.read(kits,r.matchKey,r.duo);
        assignMap(r,id,config,presets);
        if(r.matchMode!=MONSTERS&&kits.isInt("admin-rounds-to-win."+r.matchKey))
            r.roundsToWin=kitWins(config,kits,r.matchKey);
    }

    static void assignMap(Room r,String id,ConfigurationSection config,ConfigurationSection presets){
        bindMap(r,id);
        r.build=buildPolicy(r,config);
        // Public tickets carry no private options. Freeze these only once, never on round rotation.
        if(PitMap.KEY.equals(r.matchKey)&&(r.matchMode==QUEUE||r.pit==null))r.pit=PitMap.defaults(config);
        if(DRAFT.equals(r.matchKey)&&r.matchMode==QUEUE)r.draftPool=RogueCards.Pool.FULL;
        // Protect the objective from stale Kit overrides and invitation snapshots.
        // Death reissues equipment, so dropping the old inventory would duplicate supplies.
        if(BedWars.kit(r.matchKey))r.pvp=BedWars.rules(r.pvp);
        r.pvp=PvpRules.forMode(r.matchKey,r.pvp);
        int rounds=config.getInt("duels.rounds-to-win",3);
        int seconds=config.getInt("duels.round-seconds",Room.MAX_SECONDS);
        if(!r.preset.isEmpty()){
            String path="presets."+r.preset+".";
            rounds=presets.getInt(path+"rounds",rounds);
            seconds=presets.getInt(path+"round-seconds",seconds);
        }
        // Cart and Vanilla can share a map without sharing a win target.
        int fixed=fixedWins(r.matchKey);
        r.roundsToWin=fixed>0?fixed:r.matchMode==MONSTERS?1:config.contains("duels.kit-rounds-to-win."+r.matchKey)
                ?defaultWins(config,r.matchKey):Math.clamp(rounds,1,99);
        r.roundSeconds=Room.limit(seconds);
    }

    private static boolean buildPolicy(Room room,ConfigurationSection config){
        if(PitMap.KEY.equals(room.matchKey))return true;
        if(DRAFT.equals(room.matchKey))return false;
        var pool=Games.largeMode(room);
        return BedWars.kit(room.matchKey)||LegacyKits.uhc(room.matchKey)||OverworldMap.parse(room.map)!=null||pool!=null&&pool.build
                ||!room.anyMap&&config.getBoolean("duels.boundaries."+room.map+".build-enabled",false);
    }

    private void confirm(Room r){
        if(BedWars.kit(r.matchKey)&&r.members.size()!=2)
            throw new IllegalArgumentException("房间规则已更改，请确认后重新选择。");
        r.ready.addAll(r.members.keySet());
        if(r.members.size()==r.capacity()){
            r.state=Room.State.COUNTDOWN;
            r.countdown=1; // Admission only. The visible countdown starts after spawning.
        }
        plugin.games.validate(r);
        if(r.matchMode!=QUEUE)clearRoomTickets(r,true);
        plugin.lobby.withdrawMatchInvitations(r.members.keySet());
        if(r.state!=Room.State.COUNTDOWN){
            var generated=OverworldMap.parse(r.map);
            String map=r.anyMap?"随机地图":generated==null?r.map.toUpperCase(Locale.ROOT):generated.title();
            plugin.games.broadcast(r,"flow-queued",Map.of("kit",r.matchTitle,"map",map));
        }
        for(UUID id:r.members.keySet()){
            Player player=Bukkit.getPlayer(id);
            if(player==null)continue;
            plugin.input.cancel(player,false);
            plugin.hud.remove(player);
            if(r.matchMode==DUEL||r.matchMode==TEAMS||r.matchMode==MONSTERS){
                if(player.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page)player.closeInventory();
            }else if(r.matchMode==QUEUE){
                player.closeInventory();
                player.sendActionBar(plugin.text.render(plugin.text.message("queue-found"),Map.of("kit",r.matchTitle)));
            }else player.closeInventory();
        }
        r.queueAdmissionPending=r.matchMode==QUEUE;
    }

    void validate(Room r){
        if(LegacyKits.active(r)){
            if(r.matchKit!=null)LegacyHands.validate(r.matchKey,r.matchKit);
            for(var items:r.playerKits.values())LegacyHands.validate(r.matchKey,items);
        }
        var pool=Games.largeMode(r);
        if(Loadouts.fixedMatch(r.matchKey)){
            if(r.roundsToWin!=fixedWins(r.matchKey)||r.queuePool!=AdminKitDraft.Pool.DEFAULT
                    ||r.flashLarge!=null||r.customKit!=null||r.monsters!=null
                    ||!r.pvp.equals(PvpRules.forMode(r.matchKey,r.pvp)))
                throw new IllegalArgumentException("房间规则已更改，请确认后重新选择。");
            if(PitMap.KEY.equals(r.matchKey)){
                if(!PitMap.KEY.equals(r.map)||r.pit==null||r.ffa()||r.teams!=2)
                    throw new IllegalArgumentException("卡坑仅支持专属地图和红蓝两队对战。");
                // joinParty validates a public room before adding its second side.
                if(r.members.size()==r.capacity())r.pit.validateTeams(r);
            }else if(r.draftPool==null||r.matchMode==QUEUE&&r.draftPool!=RogueCards.Pool.FULL)
                throw new IllegalArgumentException("抽卡规则已更改，请重新选择。");
        }
        if(BedWars.kit(r.matchKey)&&!bedWarsLineup(r,id->plugin.parties.group(id).size()==1))
            throw new IllegalArgumentException("该套装不适用于当前对战方式。");
        if(r.matchMode==TEAMS){
            var split=r.partySplit;
            if(split==null||!split.matches(r.members)||r.ffa()&&(r.teams!=split.teams()||r.teamSize!=1)
                    ||!r.ffa()&&(r.teams!=2||r.teamSize!=split.largest()))
                throw new IllegalArgumentException("队伍分配已变动，请重新分队。");
            split.validate(r.host,plugin.parties.group(r.host),plugin.getConfig().getInt("limits.max-team-size",8));
            Player captain=Bukkit.getPlayer(r.host);
            if(captain==null||!captain.hasPermission("arena.create"))throw new IllegalArgumentException("请由队长开始队伍对战。");
        }
        if(r.matchMode==MONSTERS){
            if(r.monsters==null||r.monsters.side(false).total()<1)
                throw new IllegalArgumentException("敌方至少需要一只怪物。");
            if(!plugin.parties.leader(r.host)||!List.copyOf(r.members.keySet()).equals(plugin.parties.group(r.host))
                    ||r.teamSize!=r.members.size()||r.members.values().stream().anyMatch(team->team!=0))
                throw new IllegalArgumentException(plugin.text.message("request-team-changed"));
            Player captain=Bukkit.getPlayer(r.host);
            if(captain==null||!captain.hasPermission("arena.create"))throw new IllegalArgumentException("请由队长开始队伍对战。");
            validateMonsterTeamSize(r.teamSize);
        }
        boolean validDuo=r.duo&&r.matchMode==QUEUE&&r.teamSize==2&&supportsDuo(r.matchKey);
        if(r.roundsToWin<1||r.roundsToWin>99||!supports(r.matchMode,r.matchKey)
                ||r.teams!=(r.ffa()?r.partySplit.teams():2)||r.ffa()&&r.matchMode!=TEAMS
                ||r.duo&&!validDuo
                ||!r.teamFight()&&r.teamSize!=1
                ||r.matchMode!=MONSTERS&&r.monsters!=null||r.matchMode!=TEAMS&&r.partySplit!=null
                ||r.duel!=kind(r.matchKey)
                ||r.build!=buildPolicy(r,plugin.getConfig())||r.friendlyFire||r.mode!=Room.Mode.ELIMINATION
                ||r.privateRoom!=(r.matchMode==DUEL||r.matchMode==TEAMS||r.matchMode==MONSTERS)
                ||r.individualFree&&!supportsFree(r.matchMode,r.matchKey)
                ||r.state==Room.State.COUNTDOWN&&(r.members.size()!=r.capacity()||!r.ready.containsAll(r.members.keySet())))
            throw new IllegalArgumentException("房间规则已更改，请确认后重新选择。");
        if(Loadouts.flash(r.matchKey)&&(!Loadouts.flashId(r.matchKey).equals(r.flashLoadout)
                ||!Objects.equals(r.flashLarge,plugin.flash.usesLargeMap(r.flashLoadout))))
            throw new IllegalArgumentException("闪光装备已更改，请重新选择。");
        if(r.anyMap&&!rotationMaps(r,pool).contains(r.map)||!r.anyMap&&r.matchMode==QUEUE)
            throw new IllegalArgumentException("这张地图已下架或不适用于当前玩法。");
        if(!r.anyMap)validateMapChoice(Bukkit.getPlayer(r.host),r.matchKey,r.map,r.needsLargeArena());
    }
}
