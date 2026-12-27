package cn.qiyuan.arena;

import java.util.*;
import java.util.function.Predicate;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

final class Games {
    enum LargeMode {
        MACE("mace","重锤决斗",false,List.of("m01","m02","m03","m04")),
        CRYSTAL("crystal","水晶坑战",true,List.of("c01","c02","c03","c04"));
        final String kit,title;
        final boolean build;
        final List<String> maps;
        LargeMode(String kit,String title,boolean build,List<String> maps){
            this.kit=kit;this.title=title;this.build=build;this.maps=maps;
        }
        String permission(){return "arena.duel."+kit;}
        String preset(String map){return kit+"_"+map;}
        static LargeMode fromKit(String kit){
            for(LargeMode mode:values())if(mode.kit.equals(kit))return mode;
            return null;
        }
        static LargeMode fromMap(String map){
            for(LargeMode mode:values())if(mode.maps.contains(map))return mode;
            return null;
        }
        boolean compatible(ConfigurationSection preset,String map){
            return preset!=null&&maps.contains(map)&&map.equals(preset.getString("map"))
                    &&kit.equals(preset.getString("kit"))&&"CUSTOM".equals(preset.getString("duel","CUSTOM"))
                    &&"ELIMINATION".equals(preset.getString("mode","ELIMINATION"))
                    &&preset.getInt("teams",2)==2&&preset.getInt("team-size",1)==1&&preset.getBoolean("build")==build;
        }
    }
    private final Map<String,String> lastMaps=new HashMap<>();
    final LinkedHashMap<String,Room> rooms=new LinkedHashMap<>();
    private final ArenaPlugin plugin;
    Games(ArenaPlugin plugin){this.plugin=plugin;}
    static int minimumFood(double bars){
        return (int)Math.round(Math.max(0,Math.min(10,bars))*2);
    }
    int minimumFood(Player p){
        Room r=room(p);
        if(r==null||r.world!=p.getWorld())return 0;
        return minimumFood(r,p.getUniqueId(),plugin.getConfig().getDouble("defaults.minimum-food-bars",4));
    }
    static int minimumFood(Room r,UUID id,double bars){
        return r.state==Room.State.PLAYING&&r.alive.contains(id)&&r.foodless.contains(id)?minimumFood(bars):0;
    }
    static int removableFood(int current,int requested,int minimum){
        return Math.max(0,Math.min(requested,current-minimum));
    }
    Room room(Player p){return room(p.getUniqueId());}
    Room room(UUID id){return rooms.values().stream().filter(r->r.members.containsKey(id)||r.spectators.contains(id)).findFirst().orElse(null);}
    static boolean onlyWatching(Room room,UUID id){
        return room!=null&&room.spectators.contains(id)&&!room.members.containsKey(id);
    }
    boolean watching(Player p){return onlyWatching(room(p),p.getUniqueId());}
    boolean participating(Player p){
        Room current=room(p);
        return current!=null&&!onlyWatching(current,p.getUniqueId());
    }
    Room get(String id){Room r=rooms.get(id);if(r==null)throw new IllegalArgumentException("房间不存在。");return r;}
    static LargeMode largeMode(Room r){
        if(r.matchMode>=0){
            if(!r.anyMap&&!r.map.isEmpty())return LargeMode.fromMap(r.map);
            var stock=MatchFlow.poolFor(r.matchKey,r.needsLargeArena(),r.flashLarge);
            return r.matchMode==0?r.queuePool.resolve(stock):stock;
        }
        if(r.flashLarge!=null&&r.duel==Room.Duel.FLASH)return r.flashLarge?LargeMode.MACE:null;
        return r.duel==Room.Duel.CUSTOM?LargeMode.fromKit(r.kit):null;
    }
    static String permission(Room r){
        if(r.matchMode>=0)return MatchFlow.permission(r.matchKey);
        if(r.duel!=Room.Duel.CUSTOM)return "arena.duel."+r.duel.name().toLowerCase(Locale.ROOT);
        // Existing classic team rooms historically require arena.use. The new team
        // queue has its own permission and must not change that older admission rule.
        if(r.customKit==null&&Set.of("axe","uhc","pot","neth","smp","spear","spearmace","cart").contains(r.kit))return MatchFlow.permission(r.kit);
        LargeMode mode=largeMode(r);
        return mode==null?"arena.use":mode.permission();
    }
    static String rotate(List<String> maps,String last){
        return rotate(maps,last,id->true);
    }
    static String rotate(List<String> maps,String last,Predicate<String> available){
        int start=maps.indexOf(last)+1;
        for(int offset=0;offset<maps.size();offset++){
            String candidate=maps.get((start+offset)%maps.size());
            if(available.test(candidate))return candidate;
        }
        throw new IllegalArgumentException("此玩法暂时没有已发布的可用地图。");
    }
    private String next(String pool,List<String> maps){
        String map=rotate(maps,lastMaps.getOrDefault(pool,""));
        lastMaps.put(pool,map);return map;
    }
    static boolean newCourt(String id){return id!=null&&id.matches("(?:rt|sq|sc)[0-9]{2}");}
    static List<String> roundPool(List<String> configured,String preferred,Set<String> registered){
        // Retain legacy installations with their own maps, but never use an M/C arena as a fallback.
        var candidates=new LinkedHashSet<String>();
        if(!configured.isEmpty())candidates.addAll(configured);
        else{
            if(!preferred.isBlank())candidates.add(preferred);
            candidates.addAll(registered);
        }
        return candidates.stream().filter(registered::contains).filter(id->!BedWars.island(id)&&LargeMode.fromMap(id)==null).toList();
    }
    private List<String> duelCandidates(){
        var config=plugin.getConfig();
        // Legacy servers without a pool use their registered arenas. Never bypass an explicit pool.
        return roundPool(config.getStringList("duels.map-pool"),config.getString("duels.default-map",""),plugin.maps.names());
    }
    private boolean validRoundMap(String id){
        return !BedWars.island(id)&&(newCourt(id)||!"square".equalsIgnoreCase(plugin.getConfig().getString("duels.boundaries."+id+".shape")))&&plugin.maps.valid(id,2);
    }
    boolean duelMapAvailable(String map){return duelCandidates().contains(map)&&validRoundMap(map);}
    List<String> roundMaps(){return duelCandidates().stream().filter(this::validRoundMap).toList();}
    String nextDuelMap(){
        // Checking an arena includes a template directory read. Stop at the first usable one.
        String map=rotate(duelCandidates(),lastMaps.getOrDefault("round",""),this::validRoundMap);
        lastMaps.put("round",map);return map;
    }
    List<String> largeMaps(LargeMode mode){
        if(!plugin.files.kits.isList("kits."+mode.kit+".items"))return List.of();
        return mode.maps.stream().filter(id->mode.compatible(plugin.files.presets.getConfigurationSection("presets."+mode.preset(id)),id))
                .filter(id->plugin.maps.valid(id,2)).toList();
    }
    void playLarge(Player p,LargeMode mode){
        Menus.require(p,"arena.use");Menus.require(p,"arena.create");Menus.require(p,mode.permission());
        if(participating(p))throw new IllegalArgumentException("请先离开当前房间。");
        if(plugin.parties.group(p.getUniqueId()).size()!=1)throw new IllegalArgumentException("一对一决斗请先离开小队。");
        List<String> maps=largeMaps(mode);
        for(Room r:rooms.values()){
            if(r.matchMode>=0||r.privateRoom||!r.waiting()||r.members.size()!=1||largeMode(r)!=mode||!maps.contains(r.map)
                    ||!mode.preset(r.map).equals(r.preset)||!matchesPreset(r))continue;
            join(p,r);plugin.menus.room(p,r);return;
        }
        String map=next(mode.kit,maps);
        Room r=createRoom(p,false);
        try{applyPreset(r,mode.preset(map));plugin.menus.room(p,r);}
        catch(RuntimeException ex){leave(p,true);throw ex;}
    }
    static boolean publicTeam(Room r){
        return r.matchMode<0&&!r.privateRoom&&r.duel==Room.Duel.CUSTOM&&largeMode(r)==null
                &&(r.preset.isEmpty()||r.preset.equals("team_"+r.map));
    }
    static boolean teamPreset(ConfigurationSection preset,String map){
        return preset!=null&&map.equals(preset.getString("map"))&&LargeMode.fromMap(map)==null
                &&"CUSTOM".equals(preset.getString("duel","CUSTOM"))&&"team".equals(preset.getString("kit"))
                &&preset.getInt("teams",2)==2&&preset.getInt("team-size",1)==2;
    }
    boolean teamMapAvailable(String map){
        return teamPreset(plugin.files.presets.getConfigurationSection("presets.team_"+map),map)
                &&plugin.files.kits.isList("kits.team.items")&&validRoundMap(map);
    }
    List<String> selectableMaps(Room r){
        if(r.duel!=Room.Duel.CUSTOM)return duelCandidates().stream().filter(this::validRoundMap).toList();
        LargeMode mode=largeMode(r);
        if(mode!=null)return largeMaps(mode);
        if(publicTeam(r))return plugin.maps.names().stream().filter(this::teamMapAvailable).toList();
        return plugin.maps.names().stream().filter(id->!BedWars.island(id)&&LargeMode.fromMap(id)==null&&plugin.maps.valid(id,r.teams)).toList();
    }
    void selectMap(Player p,Room r,String map){
        host(p,r);Menus.require(p,permission(r));
        if(publicTeam(r)){
            if(!teamMapAvailable(map))throw new IllegalArgumentException("这张地图已下架或不适用于当前玩法。");
            applyPreset(r,"team_"+map);return;
        }
        LargeMode mode=largeMode(r);
        boolean available=r.duel!=Room.Duel.CUSTOM?duelMapAvailable(map):mode!=null?largeMaps(mode).contains(map)
                :!BedWars.island(map)&&LargeMode.fromMap(map)==null&&plugin.maps.valid(map,r.teams);
        if(!available)throw new IllegalArgumentException("这张地图已下架或不适用于当前玩法。");
        if(mode!=null&&!r.privateRoom){applyPreset(r,mode.preset(map));return;}
        editable(p,r);r.map=map;r.anyMap=false;
        if(mode!=null)r.preset=mode.preset(map);
        else if(r.privateRoom&&!map.equals(plugin.files.presets.getString("presets."+r.preset+".map")))r.preset="";
        changed(r);
    }
    void selectKit(Player p,Room r,String id){
        editable(p,r);
        if(Loadouts.retired(id)||Loadouts.fixedMatch(id)||!plugin.files.kits.isList("kits."+id+".items"))throw new IllegalArgumentException("装备预设不存在。");
        LargeMode mode=LargeMode.fromKit(id);
        if(mode!=null){
            Menus.require(p,mode.permission());
            List<String> maps=largeMaps(mode);
            String map=maps.contains(r.map)?r.map:rotate(maps,"");
            applyPreset(r,mode.preset(map));return;
        }
        if(largeMode(r)!=null){r.map="";r.build=false;r.preset="";}
        r.kit=id;r.customKit=null;changed(r);
    }
    void create(Player p,boolean privateRoom){
        plugin.menus.room(p,createRoom(p,privateRoom));
    }
    Room createRoom(Player p,boolean privateRoom){return createRoom(p,privateRoom,-1,"");}
    Room createRoom(Player p,boolean privateRoom,int mode,String kit){
        Menus.require(p,"arena.use");Menus.require(p,"arena.create");
        if(participating(p))throw new IllegalArgumentException("请先离开当前房间。");
        if(rooms.size()>=plugin.getConfig().getInt("limits.max-rooms",32))throw new IllegalArgumentException("房间数量已达上限。");
        Room r=new Room(UUID.randomUUID().toString().substring(0,8),p.getUniqueId(),privateRoom,plugin);
        r.teamSize=Math.max(r.teamSize,plugin.parties.group(p.getUniqueId()).size());
        rooms.put(r.id,r);
        r.matchMode=mode;r.matchKey=kit;
        try{joinParty(p,r);}catch(RuntimeException e){rooms.remove(r.id);throw e;}
        return r;
    }
    void quick(Player p){
        Menus.require(p,"arena.use");
        List<Player> party=plugin.parties.online(p);
        for(Room r:rooms.values()){
            if(r.matchMode>=0||r.privateRoom||!r.waiting()||largeMode(r)!=null||LargeMode.fromMap(r.map)!=null
                    ||Rules.availableTeam(r.teams,r.teamSize,r.members.values(),party.size())<0
                    ||party.stream().anyMatch(member->!member.hasPermission(permission(r))||r.exited.contains(member.getUniqueId())))continue;
            try{validate(r);}catch(IllegalArgumentException ignored){continue;}
            join(p,r);plugin.menus.room(p,r);return;
        }
        throw new IllegalArgumentException("目前没有适合的小队空位，可创建房间或稍后再试。");
    }
    void join(Player leader,Room r){
        if(r.matchMode>=0)throw new IllegalArgumentException("请通过对战菜单加入匹配。");
        joinParty(leader,r);
    }
    void joinParty(Player leader,Room r){
        if(rooms.get(r.id)!=r)throw new IllegalArgumentException("房间已解散，请重新选择。");
        if(!r.waiting())throw new IllegalArgumentException("比赛已开始。");
        boolean creating=r.members.isEmpty();
        if(!creating&&!r.privateRoom)validate(r);
        List<Player> party=plugin.parties.online(leader);
        int team=Rules.availableTeam(r.teams,r.teamSize,r.members.values(),party.size());
        if(team<0)throw new IllegalArgumentException("没有能容纳整个小队的队伍空位。");
        for(Player p:party){
            if(!p.hasPermission("arena.use")||!p.hasPermission(permission(r)))throw new IllegalArgumentException("你没有使用此决斗模式的权限。");
            if(!p.isOnline()||participating(p)||plugin.maps.editors.containsKey(p.getUniqueId())||p.isDead())throw new IllegalArgumentException("小队成员正在房间、编辑地图或等待复活。");
            if(plugin.lobby.inEditor(p))throw new IllegalArgumentException(Nicknames.name(p)+" 正在编辑，请结束编辑后再开始。");
            if(r.privateRoom&&!r.host.equals(leader.getUniqueId())&&!r.invited.contains(p.getUniqueId()))throw new IllegalArgumentException("私人房间需要邀请所有小队成员。");
            if(r.exited.contains(p.getUniqueId()))throw new IllegalArgumentException("本场退出后不能重新参战。");
        }
        // A spectator already has a durable return snapshot. Carry it into the new room unchanged.
        List<Player> captured=new ArrayList<>();
        var watching=new LinkedHashMap<Player,Room>();
        var detached=new LinkedHashMap<Player,Room>();
        try{
            for(Player p:party){
                Room current=room(p);
                if(onlyWatching(current,p.getUniqueId())){
                    if(!plugin.states.pending(p.getUniqueId()))throw new IllegalStateException("缺少旁观恢复记录，无法进入新对局。");
                    watching.put(p,current);
                }else{
                    plugin.states.capture(p);
                    captured.add(p);
                }
            }
            for(Player p:party){
                UUID id=p.getUniqueId();
                Room previous=watching.get(p);
                if(previous!=null){
                    if(room(id)!=previous||!previous.spectators.remove(id))throw new IllegalStateException("旁观状态已变更，请重新加入。");
                    captured.add(p);
                    detached.put(p,previous);
                    closeSpectator(p);
                }
                p.setGameMode(GameMode.ADVENTURE);
                if(previous!=null||r.matchMode<0)lobby(p);
                else plugin.states.lobbyMarker(p);
                if(!p.isOnline()||p.isDead()||p.getGameMode()!=GameMode.ADVENTURE||room(id)!=null||rooms.get(r.id)!=r||!r.waiting())
                    throw new IllegalStateException("小队成员状态已变更，无法加入对局。");
                r.members.put(id,team);
                PlayerStates.clear(p);p.setInvulnerable(false);
            }
        }catch(RuntimeException ex){
            for(Player p:captured){
                r.members.remove(p.getUniqueId());
                if(!p.isOnline()||room(p)!=null)continue;
                try{plugin.states.restore(p);}catch(RuntimeException recovery){ex.addSuppressed(recovery);}
                finally{plugin.settings.visibility(p);}
            }
            throw ex;
        }finally{
            detached.forEach((p,previous)->notifySpectatorsChanged(previous,p,"spectate-departure"));
        }
        for(Player p:party){
            plugin.settings.visibility(p);
            r.invited.remove(p.getUniqueId());
            if(r.matchMode<0){plugin.flow.clear(p);plugin.text.send(p,"joined",Map.of("room",r.id));}
        }
        if(!creating&&r.matchMode<0)changed(r);
    }
    Location lobbySpawn(){
        Location loc=plugin.getConfig().getLocation("lobby.location");
        if(loc==null){
            var spawn=plugin.getConfig().getConfigurationSection("lobby.spawn");
            if(spawn!=null){
                World world=Bukkit.getWorld(spawn.getString("world","lobby"));
                if(world!=null)loc=new Location(world,spawn.getDouble("x",0.5),spawn.getDouble("y",64),spawn.getDouble("z",12.5),
                        (float)spawn.getDouble("yaw",180),(float)spawn.getDouble("pitch",0));
            }
        }
        if(loc==null||loc.getWorld()==null)loc=Bukkit.getWorlds().stream().filter(w->!w.getName().startsWith("arena_")).findFirst().orElseThrow(()->new IllegalStateException("请先设置竞技场大厅。")).getSpawnLocation();
        return loc;
    }
    void lobby(Player p){
        plugin.states.lobbyMarker(p);
        Location target=lobbySpawn();
        if(!p.teleport(target)||!p.isOnline()||p.getWorld()!=target.getWorld())throw new IllegalStateException("无法传送到大厅。");
    }
    void leave(Player p,boolean quiet){
        leave(p,quiet,true);
    }
    static Map<UUID,String> leaveNotices(Room room,UUID leaving,boolean announce){
        if(!announce||room.state!=Room.State.PLAYING)return Map.of();
        Integer leavingTeam=room.members.get(leaving);
        if(leavingTeam==null)return Map.of();
        Map<UUID,String> notices=new LinkedHashMap<>();
        for(var member:room.members.entrySet()){
            UUID id=member.getKey();
            if(id.equals(leaving))continue;
            String key=member.getValue().equals(leavingTeam)?"match-teammate-left":"match-opponent-left";
            notices.put(id,key);
        }
        return Map.copyOf(notices);
    }
    private void sendLeaveNotices(Room room,Map<UUID,String> notices,String playerName){
        for(var notice:notices.entrySet()){
            if(!room.members.containsKey(notice.getKey()))continue;
            Player recipient=Bukkit.getPlayer(notice.getKey());
            if(recipient!=null&&recipient.isOnline())plugin.text.send(recipient,notice.getValue(),Map.of("player",playerName));
        }
    }
    private void leave(Player p,boolean quiet,boolean announceSpectator){
        Room r=room(p);
        if(onlyWatching(r,p.getUniqueId())){
            r.spectators.remove(p.getUniqueId());
            try{closeSpectator(p);}finally{
                try{plugin.states.restore(p);}finally{plugin.settings.visibility(p);}
            }
            if(announceSpectator)notifySpectatorsChanged(r,p,"spectate-departure");
            if(!quiet)plugin.text.send(p,"spectate-left");
            return;
        }
        if(plugin.flow.clear(p)&&!quiet)p.sendActionBar(plugin.text.parse(plugin.text.message("queue-empty")));
        if(r==null){if(plugin.states.pending(p.getUniqueId()))plugin.states.restore(p);return;}
        if(r.matchMode>=0&&r.members.containsKey(p.getUniqueId())&&(r.waiting()||r.state==Room.State.COPYING||r.queueAdmissionPending)){
            cancelMatch(r);
            return;
        }
        RoundBriefing.captureLeaving(r,p);
        Map<UUID,String> leaveNotices=leaveNotices(r,p.getUniqueId(),!quiet);
        if(r.rogue!=null){
            r.rogue.depart(p.getUniqueId());
            plugin.rogueAbilities.clear(p);
        }
        plugin.duels.cleanup(p,r);
        boolean member=r.members.remove(p.getUniqueId())!=null;
        plugin.text.clearChatTeam(p.getUniqueId());
        if(member)sendLeaveNotices(r,leaveNotices,Nicknames.name(p));
        if(member&&r.pendingResults.remove(p.getUniqueId())!=null)plugin.hud.recordResult(p,"losses");
        r.ready.remove(p.getUniqueId());r.removeLife(p.getUniqueId());
        r.spectators.remove(p.getUniqueId());
        if(member&&!r.waiting())r.exited.add(p.getUniqueId());
        // A disconnect forfeits even a pending Bed Wars life. Recovery may fail or be
        // deferred until login, but it must never leave the opponent waiting for a ghost.
        if(member&&r.state==Room.State.PLAYING&&BedWars.active(r))scheduleSettle(r);
        plugin.hud.remove(p);plugin.input.cancel(p,false);p.closeInventory();
        plugin.states.restore(p);
        plugin.settings.visibility(p);
        if(!member){
            if(!quiet)plugin.text.send(p,"left");
            return;
        }
        if(r.members.isEmpty()){
            RoundBriefing.report(plugin,r);
            for(UUID id:new HashSet<>(r.spectators)){Player spectator=Bukkit.getPlayer(id);if(spectator!=null)leave(spectator,true,false);}
            r.generation++;plugin.duels.cleanup(r);rooms.remove(r.id);plugin.maps.dispose(r.world);
        }else{
            if(r.host.equals(p.getUniqueId()))r.host=r.members.keySet().iterator().next();
            if(r.waiting())changed(r);else scheduleSettle(r);
        }
        if(!quiet)plugin.text.send(p,"left");
    }
    void spectate(Player p,Room r){
        if(rooms.get(r.id)!=r)throw new IllegalArgumentException("房间已解散，请重新选择。");
        Menus.require(p,"arena.spectate");
        if(!plugin.settings.watchable(r))throw new IllegalArgumentException(plugin.text.message("spectate-private"));
        if(room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId()))throw new IllegalArgumentException("请先退出当前房间或编辑。");
        plugin.states.capture(p);r.spectators.add(p.getUniqueId());
        try{
            p.setGameMode(GameMode.SPECTATOR);
            if(p.getGameMode()!=GameMode.SPECTATOR)throw new IllegalStateException("无法切换到旁观模式。");
            PlayerStates.clear(p);arrive(p,r,-1);
            plugin.settings.visibility(p);plugin.hud.update(r);
            plugin.text.send(p,"spectate-joined");
        }catch(RuntimeException failure){
            if(r.spectators.remove(p.getUniqueId())){
                plugin.hud.remove(p);
                try{plugin.states.restore(p);}finally{plugin.settings.visibility(p);}
            }
            throw new IllegalStateException("无法进入观战位置。",failure);
        }
        notifySpectatorsChanged(r,p,"spectate-arrival");
    }
    private void closeSpectator(Player p){
        if(p.getGameMode()==GameMode.SPECTATOR&&p.getSpectatorTarget()!=null)p.setSpectatorTarget(null);
        p.clearTitle();
        plugin.hud.remove(p);
        plugin.input.cancel(p,false);
        p.closeInventory();
    }
    private void notifySpectatorsChanged(Room r,Player p,String key){
        var notice=Map.of("player",Nicknames.name(p),"count",r.spectators.size());
        for(UUID id:r.members.keySet()){
            Player participant=Bukkit.getPlayer(id);
            if(participant!=null&&participant.isOnline())plugin.text.send(participant,key,notice);
        }
    }
    void changed(Room r){
        // Matched rooms keep their automatic admission and ready state.
        if(r.matchMode<0){
            r.ready.clear();
            r.state=Room.State.WAITING;r.countdown=0;broadcast(r,"changed",Map.of());
        }
        plugin.menus.refreshRoom(r);
    }
    void ready(Player p){
        Room r=room(p);if(r==null||!r.members.containsKey(p.getUniqueId())||!r.waiting())throw new IllegalArgumentException("当前无法准备。");
        if(r.matchMode>=0)throw new IllegalArgumentException("匹配成功后将自动开始，无需重复准备。");
        validate(r);
        if(!r.ready.add(p.getUniqueId()))r.ready.remove(p.getUniqueId());
        plugin.text.send(p,"ready");
        if(r.members.size()==r.capacity()&&r.ready.size()==r.members.size()){
            r.state=Room.State.COUNTDOWN;r.countdown=1;
        }else r.state=Room.State.WAITING;
        plugin.menus.refreshRoom(r);
        if(!(p.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page current&&current.kind.equals("room")))plugin.menus.room(p,r);
    }
    void validate(Room r){
        if(!plugin.maps.valid(r.map,r.ffa()?2:r.teams))throw new IllegalArgumentException("请选择已发布且具备所有队伍出生点、观战点的地图。");
        if(!OverworldMap.allowed(r.map,Bukkit.getPlayer(r.host)))throw new IllegalArgumentException("此尺寸仅向管理员开放。");
        if(r.matchMode<0)checkMap(r.duel,r.kit,r.map,r.build);
        for(UUID id:r.members.keySet()){
            Player member=Bukkit.getPlayer(id);
            if(member==null||!member.hasPermission("arena.use")||!member.hasPermission(permission(r)))throw new IllegalArgumentException("你没有使用此决斗模式的权限。");
        }
        if(r.matchMode>=0)plugin.flow.validate(r);
        else{
            if(r.duel==Room.Duel.CUSTOM&&r.customKit==null&&!plugin.files.kits.isList("kits."+r.kit+".items"))throw new IllegalArgumentException("请选择服主制作的装备预设。");
            if(r.duel==Room.Duel.CUSTOM&&!r.privateRoom&&r.preset.isEmpty())throw new IllegalArgumentException("公共房间需要选择服主发布的规则预设。");
            if(!r.privateRoom&&r.duel==Room.Duel.CUSTOM&&!matchesPreset(r))throw new IllegalArgumentException("公共规则预设已变更，请房主重新选择地图。");
            if(r.duel!=Room.Duel.CUSTOM&&(r.teams!=2||r.teamSize!=1))throw new IllegalArgumentException("决斗需要两队，每队一人。");
        }
        if(r.duel==Room.Duel.FLASH&&!plugin.flash.loadouts().contains(r.flashLoadout))throw new IllegalArgumentException("请选择有效的闪光装备。");
    }
    void host(Player p,Room r){Menus.require(p,"arena.use");if(r.matchMode>=0)throw new IllegalArgumentException("已确认的对战规则不能修改。");if(room(p)!=r||!r.host.equals(p.getUniqueId()))throw new IllegalArgumentException("只有房主可以修改。");if(!r.waiting())throw new IllegalArgumentException("比赛期间无法修改。");}
    void editable(Player p,Room r){host(p,r);if(r.duel==Room.Duel.CUSTOM&&!r.privateRoom&&(largeMode(r)!=null||!p.hasPermission("arena.admin")))throw new IllegalArgumentException("公共房间请使用服主预设。");}
    boolean matchesPreset(Room r){
        return matchesPreset(r,plugin.files.presets.getConfigurationSection("presets."+r.preset));
    }
    static boolean matchesPreset(Room r,ConfigurationSection c){
        if(c==null||!r.duel.name().equals(c.getString("duel","CUSTOM"))||!r.map.equals(c.getString("map",""))
                ||!r.kit.equals(c.getString("kit",""))||r.customKit!=null)return false;
        var mode=largeMode(r);
        return (mode==null||mode.compatible(c,r.map))&&r.teams==c.getInt("teams",2)&&r.teamSize==c.getInt("team-size",1)
                &&r.mode.name().equals(c.getString("mode","ELIMINATION"))&&r.build==c.getBoolean("build")
                &&r.friendlyFire==c.getBoolean("friendly-fire")&&r.roundsToWin==Math.max(1,c.getInt("rounds",3))
                &&r.roundSeconds==Room.limit(c.getInt("round-seconds",Room.MAX_SECONDS))&&r.goal==Math.max(1,c.getInt("goal",20))
                &&r.scoreSeconds==Room.limit(c.getInt("score-seconds",Room.MAX_SECONDS));
    }
    static boolean compatibleMap(Room.Duel duel,String kit,String map,boolean build){
        LargeMode mode=duel==Room.Duel.CUSTOM?LargeMode.fromKit(kit):null;
        return !Loadouts.fixedMatch(kit)&&!PitMap.KEY.equals(map)&&!BedWars.island(map)&&mode==LargeMode.fromMap(map)&&(mode==null||mode.build==build);
    }
    private void checkMap(Room.Duel duel,String kit,String map,boolean build){
        if(!compatibleMap(duel,kit,map,build)||duel!=Room.Duel.CUSTOM&&!duelMapAvailable(map))
            throw new IllegalArgumentException("这张地图已下架或不适用于当前玩法。");
    }
    void applyPreset(Room r,String id){
        if(r.matchMode>=0)throw new IllegalArgumentException("已确认的对战规则不能修改。");
        var c=plugin.files.presets.getConfigurationSection("presets."+id);if(c==null)throw new IllegalArgumentException("预设不存在。");
        int teams=c.getInt("teams",2),size=c.getInt("team-size",1);
        if(teams<2||teams>plugin.getConfig().getInt("limits.max-teams",8)||size<1||size>plugin.getConfig().getInt("limits.max-team-size",8))throw new IllegalArgumentException("预设队伍设置不合法。");
        for(int assigned:r.members.values())if(assigned>=teams||Collections.frequency(new ArrayList<>(r.members.values()),assigned)>size)throw new IllegalArgumentException("现有成员无法适配该预设，请先调整房间人数。");
        Room.Mode nextMode=Room.Mode.valueOf(c.getString("mode","ELIMINATION"));
        if(Loadouts.retired(c.getString("kit",""))||Loadouts.retired(c.getString("duel","")))
            throw new IllegalArgumentException("装备预设不存在。");
        Room.Duel nextDuel=Room.Duel.valueOf(c.getString("duel","CUSTOM"));
        String map=c.getString("map",""),kit=c.getString("kit","");
        checkMap(nextDuel,kit,map,c.getBoolean("build"));
        if(!plugin.maps.valid(map,teams))throw new IllegalArgumentException("这张地图已下架或不适用于当前玩法。");
        if(nextDuel==Room.Duel.CUSTOM&&!plugin.files.kits.isList("kits."+kit+".items"))throw new IllegalArgumentException("请选择服主制作的装备预设。");
        LargeMode large=nextDuel==Room.Duel.CUSTOM?LargeMode.fromKit(kit):null;
        if(!r.privateRoom&&large!=null&&!large.compatible(c,map))throw new IllegalArgumentException("公共房间请使用服主预设。");
        if(!r.privateRoom&&r.members.size()>1&&largeMode(r)!=large)throw new IllegalArgumentException("已有其他玩家加入，不能切换对战类型。");
        String node=nextDuel==Room.Duel.CUSTOM?(large==null?"arena.use":large.permission()):"arena.duel."+nextDuel.name().toLowerCase(Locale.ROOT);
        for(UUID member:r.members.keySet()){
            Player player=Bukkit.getPlayer(member);
            if(player==null||!player.hasPermission("arena.use")||!player.hasPermission(node))throw new IllegalArgumentException("你没有使用此决斗模式的权限。");
        }
        if(nextDuel!=Room.Duel.CUSTOM&&(teams!=2||size!=1))throw new IllegalArgumentException("决斗预设需要两队，每队一人。");
        r.teams=teams;r.teamSize=size;r.mode=nextMode;
        r.duel=nextDuel;r.flashLoadout=nextDuel==Room.Duel.FLASH?c.getString("flash-loadout","standard"):"standard";
        r.map=map;r.anyMap=false;r.kit=kit;r.customKit=null;
        r.roundsToWin=Math.max(1,c.getInt("rounds",3));r.roundSeconds=Room.limit(c.getInt("round-seconds",Room.MAX_SECONDS));r.goal=Math.max(1,c.getInt("goal",20));r.scoreSeconds=Room.limit(c.getInt("score-seconds",Room.MAX_SECONDS));
        r.build=c.getBoolean("build");r.friendlyFire=c.getBoolean("friendly-fire");r.preset=id;changed(r);
    }
    void savePreset(Room r,String id){
        validateForPreset(r);String path="presets."+FilesConfig.id(id)+".";
        var c=plugin.files.presets;c.set(path+"teams",r.teams);c.set(path+"team-size",r.teamSize);c.set(path+"mode",r.mode.name());
        c.set(path+"map",r.map);c.set(path+"kit",r.kit);c.set(path+"rounds",r.roundsToWin);c.set(path+"round-seconds",r.roundSeconds);c.set(path+"goal",r.goal);c.set(path+"score-seconds",r.scoreSeconds);c.set(path+"build",r.build);c.set(path+"friendly-fire",r.friendlyFire);
        c.set(path+"duel",r.duel.name());c.set(path+"flash-loadout",r.flashLoadout);
        plugin.files.save("presets.yml",c);
    }
    void validateForPreset(Room r){
        if(r.matchMode>=0)throw new IllegalArgumentException("匹配对局不能保存为自定义房间预设。");
        checkMap(r.duel,r.kit,r.map,r.build);
        if(!plugin.maps.valid(r.map,r.teams)||r.duel==Room.Duel.CUSTOM&&(r.customKit!=null||!plugin.files.kits.isList("kits."+r.kit+".items")))throw new IllegalArgumentException("请先选择已发布地图和服主装备预设。");
    }
    void tick(){
        plugin.flow.tick();
        for(Room r:new ArrayList<>(rooms.values())){
            if(r.state==Room.State.COUNTDOWN&&--r.countdown<=0){
                try{
                    validate(r);r.round=0;r.points.clear();r.wins.clear();r.kills.clear();r.exited.clear();
                    freezeKits(r);
                    beginRound(r);
                }
                catch(RuntimeException e){
                    if(r.queueAdmissionPending){abortRound(r,r.generation,e);continue;}
                    broadcast(r,"error",Map.of("reason",Objects.toString(e.getMessage(),"对战配置不可用。")));
                    if(r.matchMode>=0){cancelMatch(r);continue;}
                    changed(r);
                }
            }else if(r.state==Room.State.PLAYING){
                if(r.preparing()){plugin.hud.update(r);continue;}
                if(r.updateClock(System.nanoTime())){
                    plugin.hud.update(r);
                    if(r.rogue!=null||PitMap.active(r))endRound(r,OptionalInt.empty());
                    else{
                        broadcast(r,"timeout-draw",Map.of("time",r.elapsed()));
                        finish(r,OptionalInt.empty());
                    }
                    continue;
                }
                for(UUID id:new HashSet<>(r.respawns.keySet())){
                    int left=r.respawns.merge(id,-1,Integer::sum);
                    if(BedWars.active(r)&&left>0&&left<=3)plugin.audio.bed(r,Bukkit.getPlayer(id),"tick");
                    if(left<=0){
                        Player p=Bukkit.getPlayer(id);
                        if(p==null||!p.isOnline()||!r.members.containsKey(id))continue;
                        try{
                            // The world requests immediate respawn. A client that never sends
                            // its respawn packet must not be able to stall the opposing team.
                            if(p.isDead()&&BedWars.active(r))p.spigot().respawn();
                            if(!p.isDead()&&r.state==Room.State.PLAYING&&r.respawns.containsKey(id)){
                                equip(p,r);
                                if(BedWars.active(r)&&r.alive.contains(id))plugin.audio.bed(r,p,"respawn");
                            }
                        }catch(RuntimeException error){abortRound(r,r.generation,error);break;}
                    }
                }
            }
            if(rooms.get(r.id)!=r)continue;
            if(r.state==Room.State.COUNTDOWN&&r.countdown>0){
                plugin.audio.room(r,"countdown");
                if(r.matchMode>=0)plugin.menus.refreshRoom(r);
            }
            plugin.hud.update(r);
        }
    }
    private void freezeKits(Room r){
        r.playerKits.clear();
        if(r.matchMode>=0&&"rogue-draft".equals(r.matchKey)){
            r.rogue=new RogueDraft(plugin.files.rogueCards,r.draftPool);
            r.individualFree=false;
            r.matchKit=r.rogue.cards.equipment(new RogueCards.Growth());
            r.flashSupply=null;
            return;
        }
        if(r.matchMode>=0)r.matchKit=plugin.loadouts.base(r.matchKey);
        else r.matchKit=r.duel==Room.Duel.CUSTOM?(r.customKit!=null?cloneItems(r.customKit):kit(r.kit)):plugin.duels.kit(r);
        r.flashSupply=r.duel==Room.Duel.FLASH?plugin.flash.supply(r.flashLoadout):null;
        String key=layoutKey(r);
        if(key.isEmpty())return;
        for(UUID id:r.members.keySet()){
            Player player=Bukkit.getPlayer(id);
            if(player!=null&&r.individualFree)r.playerKits.put(id,plugin.freeKit.saved(player));
        }
    }
    static String layoutKey(Room r){
        if(r.customKit!=null)return "";
        if(r.matchMode>=0)return r.matchKey;
        return switch(r.duel){
            case SWORD -> "sword";
            case FLASH -> FlashRules.LOADOUTS.contains(r.flashLoadout)?Loadouts.flashKey(r.flashLoadout):"";
            case CUSTOM -> switch(r.kit){
                case "crystal" -> "vanilla";
                case "mace","team","axe","uhc","pot","neth","smp","spear","spearmace","cart" -> r.kit;
                default -> "";
            };
        };
    }
    static String issuedLayoutKey(Room r){return r.individualFree?"vanilla-free":layoutKey(r);}
    void beginRound(Room r){
        int generation=++r.generation;
        try{prepareRound(r,generation);}catch(RuntimeException error){abortRound(r,generation,error);}
    }
    private void prepareRound(Room r,int generation){
        plugin.duels.cleanup(r);
        if(r.round>0)plugin.flow.nextRound(r);
        if(!plugin.maps.valid(r.map,r.ffa()?2:r.teams))throw new IllegalArgumentException("当前地图已下架或出生点不完整。");
        r.matchSpawns.clear();
        r.overworldSpawns.clear();
        if(PitMap.active(r)){
            r.pit.validateTeams(r);
        }else if(OverworldMap.parse(r.map)==null){
            int publishedTeams=r.ffa()?2:r.teams;
            for(int team=-1;team<publishedTeams;team++)r.matchSpawns.put(team,List.copyOf(plugin.files.maps.getDoubleList(
                    plugin.maps.key(r.map)+"."+(team<0?"published-spectator":"published-spawns."+team))));
            if(r.ffa())FreeForAll.expand(r.matchSpawns,r.teams);
        }else if(r.round==0)r.overworldSeed=java.util.concurrent.ThreadLocalRandom.current().nextLong();
        r.state=Room.State.COPYING;r.time=0;r.round++;r.resetRoundLives();
        World old=r.world;
        for(UUID id:participants(r)){
            Player p=Bukkit.getPlayer(id);
            if(p==null)continue;
            plugin.hotbar.release(p);p.closeInventory();
            // A final-death client may still be on its death screen after a tie.
            // Respawn before evacuating the old world, even when no bed respawn was queued.
            if(old!=null&&p.getWorld()==old&&(BedWars.active(r)||r.rogue!=null||PitMap.active(r))&&p.isOnline()&&p.isDead())p.spigot().respawn();
            if(p.getWorld()==old)lobby(p);
            p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS,20*120,0,false,false));
        }
        r.world=null;plugin.maps.dispose(old);
        plugin.maps.cloneFor(r,w->{
            if(!currentRound(r,generation)||r.state!=Room.State.COPYING){plugin.maps.dispose(w);return;}
            w.setDifficulty(Difficulty.valueOf(plugin.getConfig().getString("defaults.difficulty","HARD").strip().toUpperCase(Locale.ROOT)));
            r.world=w;
            if(BedWars.active(r))BedWars.init(r);
            // Only change the disposable round world. The lobby and map templates keep their rules.
            boolean locator=!PitMap.active(r);
            if(!Objects.equals(locator,w.getGameRuleValue(GameRules.LOCATOR_BAR))&&!w.setGameRule(GameRules.LOCATOR_BAR,locator))
                throw new IllegalStateException("无法设置对局定位条。");
            if(disableNaturalHealing(r)&&!w.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION,false))
                throw new IllegalStateException("对局自然回血规则无法应用。");
            if(needsDraft(r)){
                // Arrive first. The choice guard blocks subsequent teleports and inventory
                // changes until the whole room has locked in, including last round's dead.
                for(UUID id:List.copyOf(r.members.keySet())){
                    if(r.exited.contains(id)||r.spectators.contains(id))continue;
                    Player p=Bukkit.getPlayer(id);
                    if(p==null||!p.isOnline())continue;
                    if(p.isDead())p.spigot().respawn();
                    if(p.getGameMode()==GameMode.SPECTATOR&&p.getSpectatorTarget()!=null)p.setSpectatorTarget(null);
                    p.setGameMode(GameMode.ADVENTURE);
                    p.setInvulnerable(true);
                    PlayerStates.clear(p);
                    arrive(p,r,r.members.get(id));
                    if(!currentRound(r,generation))return;
                    plugin.settings.visibility(p);
                }
                arriveSpectators(r);
                r.state=Room.State.RESETTING;
                r.rogue.begin(r);
                plugin.hud.update(r);
                return;
            }
            startLineup(r,generation,false);
        },err->abortRound(r,generation,err));
    }
    static boolean disableNaturalHealing(Room r){
        return Loadouts.ROGUE.equals(r.matchKey)||LegacyKits.uhc(r.matchKey)||LegacyKits.uhc(layoutKey(r));
    }
    static boolean needsDraft(Room r){return r.rogue!=null&&r.round>1;}
    private void startLineup(Room r,int generation,boolean drafted){
        if(!currentRound(r,generation)||r.world==null)return;
        r.state=Room.State.PLAYING;
        if(r.monsters!=null)r.monsterWave=new FlashMonsterWave(plugin,r);
        plugin.duels.beginRound(r);
        r.preparation=new RoundReady();
        if(r.ffa()&&OverworldMap.parse(r.map)==null)FreeForAll.validate(r,plugin.duels);
        for(UUID id:List.copyOf(r.members.keySet())){
            Player p=Bukkit.getPlayer(id);
            if(p!=null&&p.isOnline())equip(p,r,drafted);
            else if(r.queueAdmissionPending){cancelMatch(r);return;}
            if(!currentRound(r,generation))return;
        }
        finishLineup(r);
        if(currentRound(r,generation))plugin.flow.completeQueueAdmission(r);
    }
    private void arriveSpectators(Room r){
        for(UUID id:r.spectators){
            Player p=Bukkit.getPlayer(id);
            if(p==null)continue;
            p.removePotionEffect(PotionEffectType.DARKNESS);
            p.setGameMode(GameMode.SPECTATOR);
            if(p.getWorld()!=r.world)arrive(p,r,-1);
            plugin.settings.visibility(p);
        }
    }
    private void finishLineup(Room r){
        RoundBriefing.begin(plugin,r);
        arriveSpectators(r);

        for(UUID id:r.alive){
            Player player=Bukkit.getPlayer(id);
            if(player==null||player.getWorld()!=r.world)continue;
            r.preparation.add(id,player.getLocation());
            if(!KitItems.hasFood(player.getInventory().getContents(),r.build))
                r.foodless.add(id);
        }
        r.preparation.display(plugin,r);
        plugin.hud.update(r);
    }
    void tickPreparation(){
        for(Room r:new ArrayList<>(rooms.values())){
            if(r.state==Room.State.RESETTING&&r.rogue!=null&&r.rogue.choosing()){
                int generation=r.generation;
                try{
                    if(new HashSet<>(r.members.values()).size()<=1)finish(r,Rules.soleTeam(r.members.values()));
                    else if(r.rogue.advance(plugin,r)&&currentRound(r,generation))startLineup(r,generation,true);
                }catch(RuntimeException error){abortRound(r,generation,error);}
                continue;
            }
            if(r.state==Room.State.PLAYING&&r.monsterWave!=null&&!r.preparing()&&!r.settling){
                try{r.monsterWave.tick();}catch(RuntimeException error){abortRound(r,r.generation,error);}
                continue;
            }
            if(!r.preparing()||r.settling)continue;
            int generation=r.generation;
            try{
                RoundReady ready=r.preparation;
                int before=ready.seconds();
                if(ready.advance(r.alive)){
                    plugin.positions.finishPreparation(r);
                    r.preparation=null;
                    if(!currentRound(r,generation)||r.state!=Room.State.PLAYING)continue;
                    for(UUID id:r.alive){
                        Player player=Bukkit.getPlayer(id);
                        if(player==null||player.getWorld()!=r.world)continue;
                        plugin.flashRuntime.refillAtPreparationReady(r,player);
                        applyOpeningFood(player,r);
                        player.clearTitle();
                        if(r.openingSplash)OpeningSplash.apply(player);
                    }
                    for(UUID id:r.spectators){Player p=Bukkit.getPlayer(id);if(p!=null)p.clearTitle();}
                    r.startClock(System.nanoTime());
                    r.startResults();
                    plugin.hud.update(r);
                    plugin.audio.room(r,"start");
                    RoundBriefing.announce(plugin,r);
                    if(r.monsterWave!=null)offerMonsterSpectate(r);
                    scheduleSettle(r);
                }else{
                    ready.constrain(r.alive);
                    if(before!=ready.seconds()){
                        ready.display(plugin,r);
                        plugin.hud.update(r);
                    }
                }
            }catch(RuntimeException error){abortRound(r,generation,error);}
        }
    }
    boolean currentRound(Room r,int generation){
        return rooms.get(r.id)==r&&r.generation==generation;
    }
    private void abortRound(Room r,int generation,Throwable failure){
        if(!currentRound(r,generation))return;
        releaseRoom(r,failure,false);
    }
    void cancelMatch(Room r){
        if(r.matchMode>=0&&rooms.get(r.id)==r)releaseRoom(r,null,true);
    }
    private void releaseRoom(Room r,Throwable cause,boolean cancelled){
        Throwable failure=cause==null?new IllegalStateException("Arena room cleanup failed: "+r.id):cause;
        boolean returningToQueue=cause!=null&&r.queueAdmissionPending;
        String preparationError="地图副本准备失败，本场已取消。";
        r.state=Room.State.RESETTING;r.generation++;
        // Unregister before restoring players so that teleport listeners cannot re-enter leave().
        rooms.remove(r.id,r);
        if(r.rogue!=null){
            r.rogue.cancel();
            try{plugin.rogueAbilities.endRound(r);}catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}
        }
        r.members.keySet().forEach(plugin.text::clearChatTeam);
        Set<UUID> affected=participants(r);
        try{plugin.duels.cleanup(r);}catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}
        for(UUID id:affected){
            Player p=Bukkit.getPlayer(id);
            if(p==null||room(id)!=null)continue;
            try{
                if(cause!=null&&(!returningToQueue||onlyWatching(r,id)))plugin.text.send(p,"error",Map.of("reason",preparationError));
                else if(cancelled)plugin.text.send(p,"flow-cancelled");
                if(onlyWatching(r,id))closeSpectator(p);
                else{plugin.hud.remove(p);plugin.input.cancel(p,false);p.closeInventory();}
            }catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}
            try{
                p.removePotionEffect(PotionEffectType.DARKNESS);
                plugin.states.restore(p);
            }catch(RuntimeException recovery){
                failure.addSuppressed(recovery);
                // Do not leave an equipped player in an unregistered world. Keep the recovery journal.
                try{p.kick(plugin.text.parse(plugin.text.localize("竞技场状态恢复失败，请联系管理员。原状态文件已保留。")));}
                catch(RuntimeException kick){failure.addSuppressed(kick);}
            }finally{plugin.settings.visibility(p);}
        }
        plugin.flow.endQueueAdmission(r,returningToQueue?preparationError:null);
        World old=r.world;r.world=null;
        try{plugin.maps.dispose(old);}catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}
        if(cause!=null||failure.getSuppressed().length>0)
            plugin.getLogger().log(java.util.logging.Level.SEVERE,"Arena room recovery: "+r.id,failure);
    }
    Location spawn(Room r,UUID id){
        if(PitMap.active(r))return r.pit.spawn(r,id);
        int team=r.members.get(id);
        if(OverworldMap.parse(r.map)!=null){
            List<Double> data=r.overworldSpawns.get(id);
            if(data!=null)return new Location(r.world,data.get(0),data.get(1),data.get(2),data.get(3).floatValue(),data.get(4).floatValue());
        }
        Location original=plugin.maps.location(r,team);
        if(r.ffa())return original;
        if(r.monsters!=null){
            // Cooperative encounters share one published team anchor.
            List<UUID> roster=List.copyOf(r.members.keySet());
            int index=roster.indexOf(id);
            if(index<0||roster.size()<2)return original;
            double angle=Math.toRadians(original.getYaw())+2*Math.PI*index/roster.size();
            for(double radius:new double[]{1.5,2,2.5,3,1}){
                Location candidate=original.clone().add(radius*Math.cos(angle),0,radius*Math.sin(angle));
                if(!plugin.duels.inside(r,candidate))continue;
                try{Maps.validateLocation(r.world,Maps.coordinates(candidate),true);return candidate;}
                catch(IllegalArgumentException invalid){/* Probe another distance from the team anchor. */}
            }
            return original;
        }
        if(r.matchMode<0||r.partySplit==null&&r.teamSize!=2)return original;
        // A team's published point is its centre. Try the two flanks; fall back to the
        // validated centre when an owner-provided map has no safe adjacent foothold.
        boolean first=r.members.entrySet().stream().filter(entry->entry.getValue()==team)
                .findFirst().orElseThrow().getKey().equals(id);
        double yaw=Math.toRadians(original.getYaw()),offset=r.partySplit==null?(first?-1:1):r.partySplit.spawnOffset(id);
        if(offset==0)return original;
        Location flank=original.clone().add(offset*Math.cos(yaw),0,offset*Math.sin(yaw));
        if(plugin.duels.inside(r,flank)){
            try{Maps.validateLocation(r.world,Maps.coordinates(flank),true);return flank;}
            catch(IllegalArgumentException invalid){return original;}
        }
        return original;
    }
    private void arrive(Player p,Room r,int team){
        Location target=team<0?plugin.maps.location(r,team):spawn(r,p.getUniqueId());
        if(!p.teleport(target)||!p.isOnline()||p.getWorld()!=r.world||room(p)!=r
                ||(team>=0||plugin.duels.bounds(r).square())&&!plugin.duels.inside(r,p.getLocation()))
            throw new IllegalStateException("Cannot enter match world: "+r.id);
    }
    static void applyOpeningFood(Player player,Room room){
        int food=room.pvp.startFood();
        player.setFoodLevel(food);
        player.setSaturation(room.pvp.startSaturation());
        player.setExhaustion(0);
    }
    void equip(Player p,Room r){
        equip(p,r,false);
    }
    private void equip(Player p,Room r,boolean drafted){
        plugin.hotbar.release(p);
        p.closeInventory();
        if(!drafted||p.getWorld()!=r.world)arrive(p,r,r.members.get(p.getUniqueId()));
        p.setGameMode(GameMode.SURVIVAL);
        if(p.getGameMode()!=GameMode.SURVIVAL||!p.isOnline()||room(p)!=r||p.getWorld()!=r.world)
            throw new IllegalStateException("Cannot equip player in match: "+r.id);
        PlayerStates.clear(p);p.setAllowFlight(false);p.setInvulnerable(false);
        applyOpeningFood(p,r);
        if(!PitMap.active(r))p.setWaypointColor(Room.waypointColor(r.members.get(p.getUniqueId())));
        ItemStack[] items=r.rogue==null?cloneItems(Objects.requireNonNull(r.playerKits.getOrDefault(p.getUniqueId(),r.matchKit)))
                :r.rogue.cards.equipment(r.rogue.growth(p.getUniqueId()));
        if(BedWars.active(r))Loadouts.bedWarsColors(items,r.members.get(p.getUniqueId()));
        String layout=issuedLayoutKey(r);
        if(r.rogue==null)plugin.positions.start(p,r,layout,cloneItems(items));
        else items=plugin.positions.startRogue(p,r,items);
        if(r.rogue==null&&!layout.isEmpty())
            items=plugin.loadouts.layout(p,layout,items);
        StudioKits.personalize(p,items);
        LegacyCombat.prepare(r,items);
        p.getInventory().setContents(items);p.getInventory().setHeldItemSlot(0);
        plugin.settings.visibility(p);
        r.startLife(p.getUniqueId(),System.currentTimeMillis(),plugin.getConfig().getInt("defaults.protection-seconds",2));
        plugin.duels.equip(p,r);
        if(r.rogue!=null)plugin.rogueAbilities.startLife(r,p);
    }
    ItemStack[] swordKit(){return plugin.loadouts.base("sword");}
    ItemStack[] kit(String id){
        return StudioKits.apply(plugin,plugin.files.studio,id.equals("crystal")?"vanilla":id,rawKit(id));
    }
    ItemStack[] rawKit(String id){
        if(Loadouts.retired(id))throw new IllegalArgumentException("装备预设不存在。");
        String section=Loadouts.fixedMatch(id)?"mode-kits.":BedWars.modern(id)?"bedwars-kits.":LegacyKits.contains(id)?"legacy-kits.":"kits.";
        return KitItems.read(plugin.files.kits.getList(section+id+".items",List.of()),id);
    }
    static ItemStack[] cloneItems(ItemStack[] items){return Arrays.stream(items).map(i->i==null?null:i.clone()).toArray(ItemStack[]::new);}
    void death(Player victim,Player killer){
        death(room(victim),victim.getUniqueId(),killer==null?null:killer.getUniqueId(),RoundBriefing.captureDeath(victim));
    }
    void death(Room r,UUID victim,UUID killer){
        death(r,victim,killer,null);
    }
    void death(Room r,UUID victim,UUID killer,RoundBriefing.Stats snapshot){
        death(r,victim,killer,snapshot,bedRespawn(r,victim));
    }
    // Events commits a death one tick later to respect cancellations. Bed ownership
    // must be captured at the lethal event, before a later break can change it.
    static boolean bedRespawn(Room r,UUID victim){
        if(r==null||!BedWars.active(r)||!r.alive.contains(victim))return false;
        Integer team=r.members.get(victim);
        return team!=null&&BedWars.bedAlive(r,team);
    }
    static boolean commitDeath(Room r,UUID victim,boolean bedRespawn,int delay){
        if(r==null||r.state!=Room.State.PLAYING||!r.alive.remove(victim))return false;
        r.protection.remove(victim);
        if(r.mode==Room.Mode.SCORE||bedRespawn&&BedWars.active(r)&&r.members.containsKey(victim))
            r.respawns.put(victim,Math.max(1,delay));
        return true;
    }
    void death(Room r,UUID victim,UUID killer,RoundBriefing.Stats snapshot,boolean bedRespawn){
        if(r!=null&&r.rogue!=null&&r.state==Room.State.PLAYING&&r.alive.contains(victim))
            plugin.rogueAbilities.death(r,victim,killer);
        if(!commitDeath(r,victim,bedRespawn,plugin.getConfig().getInt("defaults.respawn-seconds",3)))return;
        RoundBriefing.recordDeath(r,victim,snapshot);
        if(snapshot!=null)RoundBriefing.announceDeath(plugin,r,victim,killer);
        Player victimPlayer=Bukkit.getPlayer(victim),killerPlayer=killer==null?null:Bukkit.getPlayer(killer);
        boolean enemyKill=killer!=null&&r.members.containsKey(killer)&&!killer.equals(victim)&&!Objects.equals(r.members.get(killer),r.members.get(victim));
        // Keep the in-match kill feed, HUD, score and sound independent from lifetime stats.
        if(victimPlayer!=null&&r.countsCareerCombat())
            plugin.hud.recordDeath(victimPlayer,enemyKill?killerPlayer:null);
        if(enemyKill)r.kills.merge(killer,1,Integer::sum);
        if(BedWars.active(r)){
            if(enemyKill)plugin.audio.bed(r,killerPlayer,Audio.bedDeathCue(r,victim,true));
            plugin.audio.bed(r,victimPlayer,Audio.bedDeathCue(r,victim,false));
        }else{
            if(enemyKill&&killerPlayer!=null)plugin.audio.play(killerPlayer,"kill");
            if(victimPlayer!=null)plugin.audio.play(victimPlayer,"eliminated");
        }
        if(r.mode==Room.Mode.SCORE&&enemyKill)r.points.merge(r.members.get(killer),1,Integer::sum);
        if(r.respawns.containsKey(victim)){
            if(victimPlayer!=null)plugin.text.send(victimPlayer,"respawn",Map.of("seconds",r.respawns.get(victim)));
        }else if(victimPlayer!=null)plugin.text.send(victimPlayer,BedWars.active(r)?"bedwars.eliminated":r.monsters!=null?"monster-watch.watching":"eliminated");
        if(victimPlayer!=null){
            int generation=r.generation;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(currentRound(r,generation)&&room(victim)==r&&!r.alive.contains(victim))plugin.duels.cleanup(victimPlayer,r);
            });
        }
        // Defer to the next tick so simultaneous lethal events are all accounted for.
        scheduleSettle(r);
    }
    private void offerMonsterSpectate(Room r){
        UUID scope=r.monsterWave.scopeId();
        for(UUID id:r.alive){
            Player p=Bukkit.getPlayer(id);
            if(p==null)continue;
            // Capture only IDs. An old message cannot affect a later round or a different player.
            ClickEvent leaveFight=ClickEvent.callback(audience->{
                if(audience instanceof Player viewer&&id.equals(viewer.getUniqueId()))
                    Bukkit.getScheduler().runTask(plugin,()->watchMonsters(viewer,scope));
            }, ClickCallback.Options.builder().uses(1).lifetime(java.time.Duration.ofMinutes(30)).build());
            p.sendMessage(plugin.text.formatted(p,"monster-watch.prompt",Map.of())
                    .append(plugin.text.parse(plugin.text.message("monster-watch.button")).clickEvent(leaveFight)));
        }
    }
    private void watchMonsters(Player p,UUID scope){
        if(!p.isOnline())return;
        Room r=room(p);
        UUID id=p.getUniqueId();
        if(r==null||r.state!=Room.State.PLAYING||r.monsterWave==null||r.preparing()
                ||!r.monsterWave.scopeId().equals(scope)||!r.monsterWave.validTarget(p)
                ||r.members.getOrDefault(id,-1)!=0||r.exited.contains(id)){
            plugin.text.send(p,"monster-watch.expired");return;
        }
        // Apply Arena elimination with no killer, drops, or totem consumption.
        var snapshot=RoundBriefing.captureDeath(p);
        p.closeInventory();
        if(p.hasActiveItem())p.clearActiveItem();
        p.leaveVehicle();
        death(r,id,null,snapshot);
        PlayerStates.clear(p);
        p.setGameMode(GameMode.SPECTATOR);
        plugin.settings.visibility(p);
        plugin.hud.update(r);
    }
    void scheduleSettle(Room r){
        // onDisable still leaves each room synchronously. A next-tick settlement
        // cannot run then and scheduling it would interrupt player restoration.
        if(r.settling||!plugin.isEnabled())return;
        r.settling=true;
        int generation=r.generation;
        Bukkit.getScheduler().runTask(plugin,()->{
            r.settling=false;
            if(currentRound(r,generation))settle(r);
        });
    }
    static Set<Integer> remainingTeams(Room r){
        var remaining=new HashSet<Integer>();
        for(UUID fighter:r.alive)if(r.members.containsKey(fighter))remaining.add(r.members.get(fighter));
        // Each queued life already passed the bed check. Breaking that bed now
        // only affects the next death, including when both players died together.
        if(BedWars.active(r))for(UUID fighter:r.respawns.keySet())
            if(r.members.containsKey(fighter))remaining.add(r.members.get(fighter));
        return remaining;
    }
    void settle(Room r){
        if(r.state!=Room.State.PLAYING)return;
        if(r.monsters!=null){
            if(r.preparing()||r.monsterWave==null)return;
            int result=r.monsterWave.battleResult();
            if(result!=-2)endRound(r,result<0?OptionalInt.empty():OptionalInt.of(result));
            return;
        }
        var activeTeams=new HashSet<>(r.members.values());
        if(activeTeams.size()<=1){finish(r,Rules.soleTeam(activeTeams));return;}
        if(r.mode==Room.Mode.ELIMINATION){
            var remaining=remainingTeams(r);
            if(remaining.size()<=1)endRound(r,Rules.soleTeam(remaining));
        }else{
            OptionalInt leader=Rules.uniqueLeader(r.points);
            if(leader.isPresent()&&r.points.get(leader.getAsInt())>=r.goal)finish(r,leader);
        }
    }
    private void beginSettlement(Room r){
        r.state=Room.State.RESETTING;
        if(r.rogue!=null)plugin.rogueAbilities.endRound(r);
        r.members.keySet().forEach(plugin.text::clearChatTeam);
        for(UUID id:participants(r)){
            Player p=Bukkit.getPlayer(id);
            if(p==null||p.isDead()||p.getWorld()!=r.world)continue;
            // Exhaustion accrued before the last hit could still cost saturation next tick.
            p.setExhaustion(0);
            if(p.hasActiveItem())p.clearActiveItem();
        }
    }
    static boolean matchComplete(Room r,OptionalInt winner){
        // A one-off monster encounter may end tied. In a series a draw awards no point.
        return r.monsters!=null&&r.roundsToWin==1
                ||winner.isPresent()&&r.wins.getOrDefault(winner.getAsInt(),0)>=r.roundsToWin;
    }
    void endRound(Room r,OptionalInt winner){
        if(r.state!=Room.State.PLAYING)return;
        if(winner.isPresent()){
            int team=winner.getAsInt();r.wins.merge(team,1,Integer::sum);broadcast(r,"round-win",Map.of("team",FreeForAll.winner(r,team)));
        }else broadcast(r,"draw",Map.of());
        if(matchComplete(r,winner)){finish(r,winner);return;}
        if(r.rogue!=null){
            // Only capture survivors here. Death snapshots already include their last inventory.
            for(UUID id:r.alive){
                Player player=Bukkit.getPlayer(id);
                if(player!=null&&!player.isDead()&&player.getWorld()==r.world)
                    plugin.positions.captureRogue(r,id,SlotMemory.snapshot(player));
            }
        }
        RoundBriefing.report(plugin,r);
        plugin.duels.cleanup(r);
        beginSettlement(r);plugin.audio.result(r,winner,false);
        int generation=r.generation;
        Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(!currentRound(r,generation)||r.state!=Room.State.RESETTING)return;
            // A player can leave during the result display. Settle a forfeit before copying a new map.
            if(r.monsters==null&&r.matchMode>=0&&new HashSet<>(r.members.values()).size()<=1){
                finish(r,Rules.soleTeam(r.members.values()));
                return;
            }
            beginRound(r);
        },r.rogue==null?60L:1L);
    }
    void finish(Room r,OptionalInt winner){
        if(r.rogue!=null)r.rogue.cancel();
        RoundBriefing.report(plugin,r);
        r.finishResults(winner,(id,result)->plugin.hud.recordResult(Bukkit.getPlayer(id),result));
        plugin.duels.cleanup(r);
        beginSettlement(r);r.generation++;plugin.audio.result(r,winner,true);
        if(winner.isPresent())broadcast(r,"match-win",Map.of("team",FreeForAll.winner(r,winner.getAsInt())));
        broadcast(r,r.matchMode>=0?"flow-end":"match-end",Map.of());
        int generation=r.generation;
        Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(!currentRound(r,generation)||r.state!=Room.State.RESETTING)return;
            if(r.matchMode>=0){releaseRoom(r,null,false);return;}
            try{
                for(UUID id:new HashSet<>(r.spectators)){Player p=Bukkit.getPlayer(id);if(p!=null)leave(p,true,false);}
                for(UUID id:r.members.keySet()){
                    Player p=Bukkit.getPlayer(id);if(p!=null&&!p.isDead()){PlayerStates.clear(p);p.setGameMode(GameMode.ADVENTURE);lobby(p);}
                }
                World old=r.world;r.world=null;plugin.maps.dispose(old);r.alive.clear();r.ready.clear();r.respawns.clear();r.protection.clear();r.exited.clear();r.state=Room.State.WAITING;
            }catch(RuntimeException error){abortRound(r,generation,error);}
        },60L);
    }
    Set<UUID> participants(Room r){Set<UUID> ids=new HashSet<>(r.members.keySet());ids.addAll(r.spectators);return ids;}
    void broadcast(Room r,String key,Map<String,?> values){for(UUID id:participants(r)){Player p=Bukkit.getPlayer(id);if(p!=null)plugin.text.send(p,key,values);}}
    boolean protectedNow(Room r,UUID id){return r.protection.getOrDefault(id,0L)>System.currentTimeMillis();}
    void close(){for(Player p:new ArrayList<>(Bukkit.getOnlinePlayers()))if(room(p)!=null){try{leave(p,true,false);}catch(RuntimeException e){plugin.getLogger().severe("Player recovery retained for "+p.getUniqueId()+": "+e.getMessage());}}}
}
