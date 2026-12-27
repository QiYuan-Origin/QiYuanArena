package cn.qiyuan.arena;

import java.util.*;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

final class Commands {
    static final List<String> ROOTS=List.of("arena","duel","settings","leave","spectate","party","partychat","quick","layout","requests","pack","ping","tabtps","ec","afk","nick");
    // Use the canonical registered name even when invoked through /spec, /queue or a namespace.
    // Direct /duel <player> and legacy /arena duel <kit> deliberately have different semantics.
    static String[] route(String name,String[] args){
        if(name.equalsIgnoreCase("arena")||name.equalsIgnoreCase("duel"))return args;
        String[] routed=new String[args.length+1];
        routed[0]=name.toLowerCase(Locale.ROOT);
        System.arraycopy(args,0,routed,1,args.length);
        return routed;
    }
    private static final List<String> DUELS=List.of("sword","flash","mace","crystal","spearmace","smp","cart","spear","legacy",BedWars.KIT,BedWars.ITEMS,Loadouts.ROGUE,Loadouts.PIT);
    private final ArenaPlugin plugin;
    Commands(ArenaPlugin plugin){this.plugin=plugin;}
    void register(){
        Map<String,Map<String,Object>> entries;
        // The existing descriptor remains the source for root command names and aliases.
        try(var input=Objects.requireNonNull(plugin.getResource("plugin.yml"))){
            entries=new PluginDescriptionFile(input).getCommands();
        }catch(java.io.IOException|InvalidDescriptionException error){
            throw new IllegalStateException("无法加载竞技场命令。",error);
        }
        for(String name:ROOTS){
            var command=Objects.requireNonNull(entries.get(name),"缺少命令："+name);
            var aliases=command.get("aliases") instanceof List<?> list?list.stream().map(String::valueOf).toList():List.<String>of();
            plugin.registerCommand(name,String.valueOf(command.get("description")),aliases,new BasicCommand(){
                @Override public String permission(){return (String)command.get("permission");}
                @Override public void execute(CommandSourceStack source,String[] args){dispatch(source.getSender(),name,args);}
                @Override public Collection<String> suggest(CommandSourceStack source,String[] args){return suggestions(source.getSender(),name,args);}
            });
        }
    }

    private boolean dispatch(CommandSender sender,String command,String[] args){
        try{
            args=route(command,args);
            String sub=args.length==0?"menu":args[0].toLowerCase(Locale.ROOT);
            if(sub.equals("nick")&&!command.equalsIgnoreCase("duel")){
                plugin.nicks.command(sender,Arrays.copyOfRange(args,1,args.length));return true;
            }
            boolean nickHelp=command.equalsIgnoreCase("arena")&&sub.equals("help")&&sender.hasPermission("arena.nick");
            boolean personalFlashCommand=command.equalsIgnoreCase("arena")
                    &&sub.equals("flash")&&sender.hasPermission("arena.flash");
            boolean personalFlashHelp=command.equalsIgnoreCase("arena")
                    &&sub.equals("help")&&sender.hasPermission("arena.flash");
            boolean ownPerformance=sub.equals("tabtps")&&sender.hasPermission("arena.tabtps");
            if(!sender.hasPermission("arena.use")&&!personalFlashCommand&&!personalFlashHelp&&!ownPerformance&&!nickHelp){plugin.text.send(sender,"no-permission");return true;}
            if(command.equalsIgnoreCase("duel")){
                if(sender instanceof Player player)plugin.lobby.duelCommand(player,args);
                else plugin.text.send(sender,"players-only");
                return true;
            }
            if(sub.equals("help")){
                if(nickHelp)helpLine(sender,"help-nick");
                if(!sender.hasPermission("arena.use")){
                    if(personalFlashHelp)helpLine(sender,"help-flash");
                    return true;
                }
                if(sender.hasPermission("arena.ping"))helpLine(sender,"help-ping");
                if(sender.hasPermission("arena.settings"))helpLine(sender,"help-settings");
                if(sender.hasPermission("arena.tabtps"))helpLine(sender,"help-tabtps");
                if(sender.hasPermission("arena.flash"))helpLine(sender,"help-flash");
                if(sender.hasPermission("arena.duel.flash"))helpLine(sender,"help-ender-chest");
                if(sender.hasPermission("arena.create")&&sender.hasPermission("arena.duel.legacy"))helpLine(sender,"help-legacy");
                if(sender.hasPermission("arena.create"))sender.sendMessage(plugin.text.parse(plugin.text.message("help-challenge")));
                sender.sendMessage(plugin.text.parse(plugin.text.message("help-challenge-answer")));
                sender.sendMessage(plugin.text.parse(plugin.text.message("help-requests-answer")));
                sender.sendMessage(plugin.text.parse(plugin.text.message("help-party")));
                for(String line:plugin.files.messages.getStringList("help-player")){
                    if(line.contains("/spectate")&&!sender.hasPermission("arena.spectate"))continue;
                    sender.sendMessage(plugin.text.parse(line));
                }
                for(String line:plugin.files.messages.getStringList("help-lobby"))sender.sendMessage(plugin.text.parse(line));
                if(sender.hasPermission("arena.create"))for(var mode:Games.LargeMode.values())if(sender.hasPermission(mode.permission()))
                    sender.sendMessage(plugin.text.parse(plugin.text.message("help-duels."+mode.kit)));
                if(sender.hasPermission("arena.create"))for(String type:List.of("spearmace","cart","spear",Loadouts.ROGUE,Loadouts.PIT))
                    if(sender.hasPermission(MatchFlow.permission(type)))sender.sendMessage(plugin.text.parse(plugin.text.message("help-duels."+type)));
                if(sender.hasPermission("arena.admin"))helpLine(sender,"help-afk");
                if(sender.hasPermission("arena.admin"))for(String line:plugin.files.messages.getStringList("help-admin"))sender.sendMessage(plugin.text.parse(line));return true;
            }
            if(sub.equals("afk")){
                if(command.equalsIgnoreCase("afk")){
                    if(args.length!=1){plugin.text.send(sender,"afk-self-usage");return true;}
                    if(!(sender instanceof Player player)){plugin.text.send(sender,"players-only");return true;}
                    if(!plugin.profiles.startAfk(player)){plugin.text.send(sender,"afk-unavailable");return true;}
                    int minutes=Math.max(1,(plugin.profiles.idleLimitSeconds()+59)/60);
                    plugin.text.send(sender,"afk-self-enabled",Map.of("minutes",Integer.toString(minutes)));
                    return true;
                }
                if(!sender.hasPermission("arena.admin")){plugin.text.send(sender,"no-permission");return true;}
                if(args.length!=2){plugin.text.send(sender,"afk-usage");return true;}
                Player target=Nicknames.find(args[1]);
                if(target==null||sender instanceof Player viewer&&!viewer.canSee(target)||!plugin.profiles.forceIdle(target)){
                    plugin.text.send(sender,"afk-unavailable");return true;
                }
                plugin.text.send(sender,"afk-enabled",Map.of("player",Nicknames.name(target)));
                return true;
            }
            if(sub.equals("reload")){
                if(!sender.hasPermission("arena.admin")){plugin.text.send(sender,"no-permission");return true;}
                if(args.length==2&&args[1].equalsIgnoreCase("studio")){
                    plugin.files.loadStudio();plugin.hotbar.reload();
                    plugin.getLogger().info("Arena Studio applied "+plugin.files.studio.getString("revision","local"));
                    plugin.text.send(sender,"reload");return true;
                }
                plugin.files.load();plugin.loadouts.reload();plugin.freeKit.reload();plugin.lobby.reset();plugin.hotbar.reload();plugin.packs.close();plugin.packs=new PackPublisher(plugin);plugin.packs.start();plugin.text.send(sender,"reload");return true;
            }
            if(!(sender instanceof Player p)){plugin.text.send(sender,"players-only");return true;}
            switch(sub){
                case "menu"->plugin.menus.main(p);
                case "ping"->{
                    Menus.require(p,"arena.ping");
                    if(args.length>2)throw new IllegalArgumentException(plugin.text.message("ping-usage"));
                    Player target=args.length==1?p:Nicknames.find(args[1]);
                    if(target==null||!p.canSee(target))throw new IllegalArgumentException(plugin.text.message("ping-unavailable"));
                    plugin.text.send(p,"ping-result",Map.of("player",Nicknames.name(target),"ping",target.getPing()));
                }
                case "tabtps"->{
                    Menus.require(p,"arena.tabtps");
                    if(args.length>2)throw new IllegalArgumentException(plugin.text.message("tabtps-usage"));
                    Boolean enabled=args.length==1?null:switch(args[1].toLowerCase(Locale.ROOT)){
                        case "on"->true;
                        case "off"->false;
                        default->throw new IllegalArgumentException(plugin.text.message("tabtps-usage"));
                    };
                    plugin.hud.tabTps(p,enabled);
                }
                case "ec"->{
                    Menus.require(p,"arena.duel.flash");
                    plugin.flashRuntime.openEnderChest(p);
                }
                case "flash"->{
                    Menus.require(p,"arena.flash");
                    if(args.length>2)throw new IllegalArgumentException(plugin.text.message("flash-mode-usage"));
                    Boolean enabled=args.length==1?null:switch(args[1].toLowerCase(Locale.ROOT)){
                        case "on"->true;
                        case "off"->false;
                        default->throw new IllegalArgumentException(plugin.text.message("flash-mode-usage"));
                    };
                    if(!plugin.flashRuntime.canTogglePersonalFlash(p))
                        throw new IllegalArgumentException(plugin.text.message("flash-mode-unavailable"));
                    boolean next=enabled==null?!plugin.flashRuntime.engine.isStandaloneFlashEnabled(p.getUniqueId()):enabled;
                    if(next&&!plugin.flashRuntime.engine.setStandaloneFlashEnabled(p,true))
                        throw new IllegalArgumentException(plugin.text.message("flash-mode-unavailable"));
                    if(!next)plugin.flashRuntime.clearPersonalFlash(p);
                    plugin.text.send(p,next?"flash-mode-enabled":"flash-mode-disabled");
                }
                case "wikiopen"->{
                    if(plugin.flashRuntime.engine.isFlashCombatAvailable(p))
                        plugin.flashRuntime.engine.openFlashGameGuideBook(p,args.length>1?args[1]:"main");
                }
                case "settings"->plugin.settings.show(p,false);
                case "layout"->plugin.lobby.layouts(p);
                case "challenge"->{
                    if(args.length==1)plugin.lobby.enter(p,1,null);
                    else plugin.lobby.duelCommand(p,Arrays.copyOfRange(args,1,args.length));
                }
                case "requests"->{
                    if(args.length==1)plugin.lobby.requests(p);
                    else if(args.length<=3)plugin.lobby.respond(p,args[1],args.length==3?args[2]:null,null);
                    else throw new IllegalArgumentException(plugin.text.message("request-usage"));
                }
                case "quick"->{
                    Menus.require(p,"arena.create");
                    if(args.length==1)plugin.lobby.enter(p,0,null);
                    else if(args.length!=2)throw new IllegalArgumentException(plugin.text.message("quick-usage"));
                    else if(args[1].equalsIgnoreCase("rogue"))rogueQueue(p);
                    else{
                        String kit=MatchFlow.key(args[1]);
                        if(LegacyKits.picker(args[1]))plugin.lobby.legacyQueue(p);
                        else if(kit.equals("flash"))plugin.lobby.flashQueue(p);
                        else plugin.flow.start(p,0,kit,"",null,false);
                    }
                }
                case "duel"->{
                    String type=args.length>1?args[1].toLowerCase(Locale.ROOT):"";
                    if(type.isEmpty()){plugin.lobby.enter(p,1,null);break;}
                    if(type.equals("rogue")&&args.length==2){rogueQueue(p);break;}
                    if(args.length!=2||!DUELS.contains(type)&&!LegacyKits.contains(LegacyKits.normalize(type))&&!plugin.loadouts.playableKits().contains(type))
                        throw new IllegalArgumentException(plugin.text.message("arena-duel-usage"));
                    if(LegacyKits.picker(type))plugin.lobby.legacyQueue(p);
                    else if(type.equals("flash"))plugin.lobby.flashQueue(p);
                    else plugin.flow.start(p,0,type,"",null,false);
                }
                case "loadout"->plugin.menus.selectFlashLoadout(p,own(p),arg(args,1));
                case "leave"->{
                    if(args.length!=1)throw new IllegalArgumentException(plugin.text.message("leave-usage"));
                    if(plugin.maps.editors.containsKey(p.getUniqueId()))plugin.maps.exit(p);
                    else plugin.games.leave(p,false);
                }
                case "spectate"->{
                    Menus.require(p,"arena.spectate");
                    if(args.length>=2&&args.length<=3&&args[1].equalsIgnoreCase("inv")&&plugin.games.room(p)!=null){
                        plugin.spectatorInventory.open(p,args.length==3?args[2]:null);break;
                    }
                    if(args.length>2)throw new IllegalArgumentException(plugin.text.message("spectate-usage"));
                    if(plugin.games.room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId()))
                        throw new IllegalArgumentException(plugin.text.message("spectate-busy"));
                    if(args.length==1){plugin.lobby.watch(p,0);break;}
                    String name=args[1];
                    Player other=Nicknames.find(name);
                    if(p.equals(other))throw new IllegalArgumentException(plugin.text.message("spectate-self"));
                    Room r=other==null?plugin.games.rooms.get(name):p.canSee(other)?plugin.games.room(other):null;
                    if(r==null||other!=null&&!r.members.containsKey(other.getUniqueId())||!plugin.settings.activeMatch(r))
                        throw new IllegalArgumentException(plugin.text.message("spectate-unavailable"));
                    plugin.games.spectate(p,r);
                }
                case "party"->party(p,args);
                case "partychat"->plugin.partyChat.command(p,Arrays.copyOfRange(args,1,args.length));
                case "setlobby"->{Menus.require(p,"arena.admin");if(plugin.maps.editors.containsKey(p.getUniqueId())||plugin.games.room(p)!=null||p.getWorld().getName().startsWith("arena_"))throw new IllegalArgumentException("大厅必须设置在独立的常驻世界。");plugin.getConfig().set("lobby.location",p.getLocation());plugin.saveConfig();plugin.text.ok(p,"大厅位置已保存。");}
                case "map"->map(p,args);
                case "kit"->{
                    Menus.require(p,"arena.admin");
                    if(args.length==1||args.length==2&&args[1].equalsIgnoreCase("edit")){plugin.menus.adminKitCategories(p);break;}
                    String action=arg(args,1).toLowerCase(Locale.ROOT),id=FilesConfig.id(arg(args,2));switch(action){
                    case "create"->plugin.menus.createKit(p,id,args.length>3?String.join(" ",Arrays.copyOfRange(args,3,args.length)):id,0);
                    case "edit"->plugin.menus.editKit(p,id);
                    case "delete"->{
                        if(Loadouts.fixedMatch(id)||"rogue".equals(id))throw new IllegalArgumentException(plugin.text.message("kit-admin-fixed"));
                        if(plugin.games.rooms.values().stream().anyMatch(r->r.kit.equals(id)))throw new IllegalArgumentException("装备预设正被房间使用。");
                        plugin.files.kits.set("kits."+id,null);plugin.files.kits.set("admin-icons."+id,null);plugin.files.kits.set("admin-pvp."+id,null);
                        for(String field:List.of("admin-rounds-to-win","admin-map-type","admin-disabled-maps"))plugin.files.kits.set(field+"."+id,null);
                        plugin.files.save("kits.yml",plugin.files.kits);plugin.text.ok(p,"装备预设已删除。");
                    }
                    default->throw new IllegalArgumentException("用法：/arena kit create|edit|delete <名称>");
                }}
                case "preset"->{Menus.require(p,"arena.admin");String action=arg(args,1),id=FilesConfig.id(arg(args,2));if(action.equals("save"))plugin.games.savePreset(own(p),id);else if(action.equals("delete")){plugin.files.presets.set("presets."+id,null);plugin.files.save("presets.yml",plugin.files.presets);}else throw new IllegalArgumentException("用法：/arena preset save|delete <名称>");plugin.text.ok(p,"规则预设已保存。");}
                case "pack"->plugin.hud.request(p);
                default->throw new IllegalArgumentException("未知子命令，请输入 /arena help。");
            }
        }catch(IllegalArgumentException|IllegalStateException e){plugin.text.error(sender,e.getMessage()==null?"操作未成功，请检查输入。":e.getMessage());}
        return true;
    }
    void playerHelp(Player player){
        helpLine(player,"help-common-title");
        if(player.hasPermission("arena.ping"))helpLine(player,"help-ping");
        helpLine(player,"help-party");
        if(player.hasPermission("arena.settings"))helpLine(player,"help-settings");
        if(player.hasPermission("arena.create"))helpLine(player,"help-challenge");
        else helpLine(player,"help-challenge-answer");
        if(player.hasPermission("arena.tabtps"))helpLine(player,"help-tabtps");
        if(player.hasPermission("arena.spectate"))helpLine(player,"help-spectate");
        helpLine(player,"help-common-more");
    }
    private void helpLine(CommandSender sender,String key){
        sender.sendMessage(plugin.text.parse(plugin.text.message(key)));
    }
    private void party(Player p,String[] args){
        if(args.length==1){plugin.lobby.party(p,false);return;}
        String action=args[1].toLowerCase(Locale.ROOT);
        if(action.equals("chat")){
            plugin.partyChat.command(p,Arrays.copyOfRange(args,2,args.length));
            return;
        }
        int expected=switch(action){
            case "help","create","list","leave" -> 2;
            case "invite","promote","demote","kick" -> 3;
            case "accept","deny","decline","cancel" -> args.length==2?2:3;
            default -> 0;
        };
        if(args.length!=expected)throw new IllegalArgumentException(plugin.text.message("party-usage"));
        switch(action){
            case "help"->{
                for(String line:plugin.files.messages.getStringList("help-party-commands"))
                    p.sendMessage(plugin.text.parse(line));
            }
            case "create"->plugin.lobby.party(p,true);
            case "invite"->plugin.lobby.inviteParty(p,online(args[2]));
            case "list"->plugin.lobby.listParty(p);
            case "promote","demote","kick"->plugin.lobby.manageParty(p,online(args[2]),action);
            case "accept","deny","decline","cancel"->plugin.lobby.respond(p,action,args.length==3?args[2]:null,ArenaLobby.Request.PARTY);
            case "leave"->plugin.lobby.leaveParty(p);
            default->throw new IllegalArgumentException(plugin.text.message("party-usage"));
        }
    }
    Room own(Player p){Room r=plugin.games.room(p);if(r==null)throw new IllegalArgumentException("请先进入对局。");return r;}
    String arg(String[] args,int i){if(args.length<=i)throw new IllegalArgumentException("参数不足，请输入 /arena help。");return args[i];}
    private void rogueQueue(Player player){
        Menus.require(player,"arena.create");
        Menus.require(player,MatchFlow.permission(Loadouts.ROGUE));
        plugin.lobby.rogueQueue(player);
    }
    Player online(String name){Player p=Nicknames.find(name);if(p==null)throw new IllegalArgumentException("玩家不在线。");return p;}
    void map(Player p,String[] args){
        Menus.require(p,"arena.admin");
        if(args.length==1||args.length==2&&args[1].equalsIgnoreCase("edit")){plugin.lobby.adminMaps(p,0);return;}
        String action=arg(args,1);
        switch(action){
            case "create"->plugin.maps.create(p,arg(args,2));
            case "import"->{
                if(args.length>5)throw new IllegalArgumentException("用法：/arena map import <地图名> <世界文件夹> [NORMAL|NETHER|THE_END]");
                World.Environment environment=null;
                if(args.length==5){try{environment=World.Environment.valueOf(args[4].toUpperCase(Locale.ROOT));}catch(IllegalArgumentException e){throw new IllegalArgumentException("地图维度仅支持 NORMAL、NETHER 或 THE_END。");}if(environment==World.Environment.CUSTOM)throw new IllegalArgumentException("地图维度仅支持 NORMAL、NETHER 或 THE_END。");}
                plugin.maps.importWorld(arg(args,2),arg(args,3),environment);plugin.text.ok(p,"世界已加入可编辑地图。");
            }
            case "edit"->plugin.maps.edit(p,FilesConfig.id(arg(args,2)));
            case "toolkit"->plugin.maps.toolkit(p,0);
            case "exit"->plugin.maps.exit(p);
            case "publish"->plugin.maps.publish(p,FilesConfig.id(arg(args,2)));
            case "unpublish"->{String id=FilesConfig.id(arg(args,2));plugin.files.maps.set(plugin.maps.key(id)+".published",false);plugin.files.save("maps.yml",plugin.files.maps);plugin.text.ok(p,"地图已停止接受新比赛。");}
            default->throw new IllegalArgumentException("用法：/arena map create|import|edit|toolkit|exit|publish|unpublish");
        }
    }
    private List<String> suggestions(CommandSender sender,String command,String[] args){
        if(command.equalsIgnoreCase("nick"))return plugin.nicks.suggest(sender,args);
        if(command.equalsIgnoreCase("arena")&&args.length>=2&&args[0].equalsIgnoreCase("nick"))
            return plugin.nicks.suggest(sender,Arrays.copyOfRange(args,1,args.length));
        if(command.equalsIgnoreCase("afk"))return List.of();
        if(command.equalsIgnoreCase("tabtps")){
            if(!(sender instanceof Player)||!sender.hasPermission("arena.tabtps")||args.length!=1)return List.of();
            String prefix=args[0].toLowerCase(Locale.ROOT);
            return List.of("on","off").stream().filter(v->v.startsWith(prefix)).toList();
        }
        if(command.equalsIgnoreCase("arena")&&!sender.hasPermission("arena.use")){
            if(args.length==1&&sender.hasPermission("arena.nick")){
                String prefix=args[0].toLowerCase(Locale.ROOT);
                return List.of("help","nick","flash").stream().filter(v->v.startsWith(prefix))
                        .filter(v->!v.equals("flash")||sender.hasPermission("arena.flash")).toList();
            }
            if(!sender.hasPermission("arena.flash"))return List.of();
            if(args.length==1&&"flash".startsWith(args[0].toLowerCase(Locale.ROOT)))return List.of("flash");
            if(args.length==1&&"help".startsWith(args[0].toLowerCase(Locale.ROOT)))return List.of("help");
            if(args.length==2&&args[0].equalsIgnoreCase("help"))return List.of();
            if(args.length==2&&args[0].equalsIgnoreCase("flash")){
                String prefix=args[1].toLowerCase(Locale.ROOT);
                return List.of("on","off").stream().filter(value->value.startsWith(prefix)).toList();
            }
            return List.of();
        }
        if(command.equalsIgnoreCase("settings")||command.equalsIgnoreCase("partychat")
                ||!sender.hasPermission("arena.use"))return List.of();List<String> candidates=new ArrayList<>();
        if(command.equalsIgnoreCase("duel")){
            return sender instanceof Player player?plugin.lobby.duelCompletions(player,args):List.of();
        }
        args=route(command,args);
        if(args.length==0)return List.of();
        if(args.length>=2&&args[0].equalsIgnoreCase("challenge"))
            return sender instanceof Player player?plugin.lobby.duelCompletions(player,Arrays.copyOfRange(args,1,args.length)):List.of();
        if(sender instanceof Player viewer&&args[0].equalsIgnoreCase("spectate")&&viewer.hasPermission("arena.spectate")
                &&plugin.games.room(viewer)!=null){
            if(args.length==2&&"inv".startsWith(args[1].toLowerCase(Locale.ROOT))&&!plugin.spectatorInventory.targets(viewer).isEmpty())
                return List.of("inv");
            if(args.length==3&&args[1].equalsIgnoreCase("inv")){
                String prefix=args[2].toLowerCase(Locale.ROOT);
                return plugin.spectatorInventory.targets(viewer).stream().map(Nicknames::name)
                        .filter(n->n.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
            }
            return List.of();
        }
        if(args.length==1&&sender.hasPermission("arena.nick"))candidates.add("nick");
        if(args.length==1&&sender.hasPermission("arena.ping"))candidates.add("ping");
        if(args.length==1&&sender.hasPermission("arena.duel.flash"))candidates.add("ec");
        if(args.length==1&&sender instanceof Player&&sender.hasPermission("arena.tabtps"))candidates.add("tabtps");
        if(args.length==1){candidates.addAll(List.of("menu","layout","requests","help","leave","party","pack"));if(sender.hasPermission("arena.flash"))candidates.add("flash");if(sender.hasPermission("arena.create")){candidates.add("quick");candidates.add("challenge");if(DUELS.stream().anyMatch(type->sender.hasPermission("arena.duel."+type)))candidates.add("duel");}if(sender.hasPermission("arena.settings"))candidates.add("settings");if(sender.hasPermission("arena.spectate"))candidates.add("spectate");if(sender.hasPermission("arena.admin"))candidates.addAll(List.of("reload","setlobby","map","kit","preset","afk"));}
        else if(args.length==2){switch(args[0]){
            case "ping"->{if(sender.hasPermission("arena.ping")&&sender instanceof Player viewer)
                Bukkit.getOnlinePlayers().stream().filter(viewer::canSee).map(Nicknames::name).forEach(candidates::add);}
            case "tabtps"->{if(sender instanceof Player&&sender.hasPermission("arena.tabtps"))candidates.addAll(List.of("on","off"));}
            case "flash"->{if(sender.hasPermission("arena.flash"))candidates.addAll(List.of("on","off"));}
            case "afk"->{if(sender.hasPermission("arena.admin"))for(Player target:Bukkit.getOnlinePlayers())
                if(plugin.profiles.inLobby(target)&&(!(sender instanceof Player viewer)||viewer.canSee(target)))candidates.add(Nicknames.name(target));}
            case "reload"->{if(sender.hasPermission("arena.admin"))candidates.add("studio");}
            case "quick"->{if(sender.hasPermission("arena.create")&&sender.hasPermission("arena.duel.legacy"))candidates.addAll(List.of("1.8","legacy-classic"));
                if(sender.hasPermission("arena.create")&&sender.hasPermission(MatchFlow.permission(Loadouts.ROGUE)))candidates.add("rogue");
                if(sender.hasPermission("arena.create"))for(String k:plugin.loadouts.choices())
                if(MatchFlow.supports(0,k)&&sender.hasPermission(MatchFlow.permission(k)))candidates.add(k);}
            case "spectate"->{if(sender.hasPermission("arena.spectate")&&sender instanceof Player viewer&&plugin.games.room(viewer)==null)
                for(Room r:plugin.games.rooms.values())if(plugin.settings.watchable(r))
                    for(UUID id:r.members.keySet()){Player t=Bukkit.getPlayer(id);if(t!=null&&viewer.canSee(t))candidates.add(Nicknames.name(t));}}
            case "duel"->{if(sender.hasPermission("arena.create")){
                for(String type:DUELS)if(sender.hasPermission("arena.duel."+type))candidates.add(type);
                if(sender.hasPermission(MatchFlow.permission(Loadouts.ROGUE)))candidates.add("rogue");
                if(sender.hasPermission("arena.duel.legacy"))candidates.addAll(List.of("1.8","legacy-classic",LegacyKits.UHC,LegacyKits.POT,BedWars.LEGACY,BedWars.LEGACY_ITEMS));
                if(sender.hasPermission("arena.duel.custom"))candidates.addAll(plugin.loadouts.playableKits());
            }}
            case "party"->{if(sender instanceof Player p)candidates.addAll(plugin.lobby.partyActions(p));}
            case "requests"->{if(sender instanceof Player p)candidates.addAll(plugin.lobby.replies(p,null,null));}
            case "map"->{if(sender.hasPermission("arena.admin"))candidates.addAll(List.of("create","import","edit","toolkit","exit","publish","unpublish"));}
            case "kit"->{if(sender.hasPermission("arena.admin"))candidates.addAll(List.of("create","edit","delete"));}
            case "preset"->{if(sender.hasPermission("arena.admin"))candidates.addAll(List.of("save","delete"));}
            default->{ }
        }}else if(args.length==3){
            if(sender instanceof Player p){
                if(args[0].equals("party"))candidates.addAll(plugin.lobby.partyTargets(p,args[1].toLowerCase(Locale.ROOT)));
                if(args[0].equals("requests"))candidates.addAll(plugin.lobby.replies(p,null,args[1]));
            }
            if(sender.hasPermission("arena.admin")){if(args[0].equals("map"))candidates.addAll(plugin.maps.names());if(args[0].equals("kit")){
                if(args[1].equalsIgnoreCase("edit"))candidates.addAll(plugin.menus.editableKits());
                else if(args[1].equalsIgnoreCase("delete"))candidates.addAll(plugin.menus.keys("kits"));
            }if(args[0].equals("preset"))candidates.addAll(plugin.menus.keys("presets"));}
        }else if(args.length==4&&args[0].equals("map")&&args[1].equals("import")&&sender.hasPermission("arena.admin")){
            Bukkit.getWorlds().stream().filter(w->!w.getName().startsWith("arena_match_")).forEach(w->candidates.add(w.getName()));
            try(var folders=java.nio.file.Files.list(Bukkit.getWorldContainer().toPath())){folders.forEach(folder->{String name=folder.getFileName().toString();if(name.startsWith("arena_match_"))return;try{Maps.existingWorld(Bukkit.getWorldContainer().toPath(),name);candidates.add(name);}catch(java.io.IOException|java.nio.file.InvalidPathException ignored){}});}catch(java.io.IOException ignored){}
        }else if(args.length==5&&args[0].equals("map")&&args[1].equals("import")&&sender.hasPermission("arena.admin"))candidates.addAll(List.of("NORMAL","NETHER","THE_END"));
        String prefix=args[args.length-1].toLowerCase(Locale.ROOT);return candidates.stream().distinct().filter(s->s.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
    }
}
