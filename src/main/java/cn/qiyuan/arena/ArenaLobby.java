package cn.qiyuan.arena;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Public match navigation. A selection belongs to one player and is copied into a
 * timed invitation. No real inventory is used for any of the previews. */
final class ArenaLobby {
    // Studio binds the published send control to logical 49, independently of the visible destination.
    static final int DUEL_SEND_SOURCE=49;
    private static final Map<Integer,String> MODES=Map.of(0,"queue",1,"duel",2,"team",4,"monsters");
    private static final String PIT="kakeng", DRAFT="rogue-draft", ROGUE="rogue";
    private static final List<String> SOLO=List.of("vanilla","sword","axe","uhc","pot","neth","smp","mace","flash","spearmace","cart","spear","legacy",BedWars.KIT,BedWars.ITEMS,PIT,DRAFT);
    private static final List<String> SPECIAL_GROUPS=List.of("flash",LegacyKits.CLASSIC,ROGUE);
    record Choice(int mode,String kit,String map,UUID target,boolean free,
                  boolean splash,Boolean bounce,boolean direct,int wins,PvpRules pvp,Boolean healthDisplayOverride,Runnable returnTo,
                  RogueCards.Pool pool,PitMap pit){
        Choice returningTo(Runnable back){
            return new Choice(mode,kit,map,target,free,splash,bounce,direct,wins,pvp,healthDisplayOverride,back,pool,pit);
        }
        void leave(Runnable fallback){(returnTo==null?fallback:returnTo).run();}
        Choice {
            if(!MODES.containsKey(mode))throw new IllegalArgumentException("请选择有效的对战方式。");
            if(mode!=4)free="vanilla".equals(kit);
            Objects.requireNonNull(pvp);
            if(Loadouts.fixedMatch(kit)){
                wins=MatchFlow.fixedWins(kit);
                if(PIT.equals(kit))map=PIT;
            }
            if(!PIT.equals(kit))pit=null;
            if(!DRAFT.equals(kit)||mode==0)pool=RogueCards.Pool.FULL;
            Objects.requireNonNull(pool);
        }
        Choice(int mode,String kit,String map,UUID target,boolean free,boolean splash,Boolean bounce,
               boolean direct,int wins,PvpRules pvp,Boolean healthDisplayOverride){
            this(mode,kit,map,target,free,splash,bounce,direct,wins,pvp,healthDisplayOverride,null,RogueCards.Pool.FULL,null);
        }
        Choice(int mode,String kit,String map,UUID target,boolean free,boolean splash,Boolean bounce,
               boolean direct,int wins,PvpRules pvp){
            this(mode,kit,map,target,free,splash,bounce,direct,wins,pvp,null);
        }
        Choice(int mode,String kit,String map,UUID target,boolean free,boolean splash,Boolean bounce,boolean direct,int wins){
            this(mode,kit,map,target,free,splash,bounce,direct,wins,PvpRules.defaults(),null);
        }
        Choice pvp(PvpRules rules){
            return new Choice(mode,kit,map,target,free,splash,bounce,direct,wins,rules,healthDisplayOverride,returnTo,pool,pit);
        }
        Choice(int mode,String kit,String map,UUID target,boolean free,boolean splash,Boolean bounce,boolean direct){
            this(mode,kit,map,target,free,splash,bounce,direct,0);
        }
        Choice(int mode,String kit,String map,UUID target,boolean free){
            this(mode,kit,map,target,free,true,null,false);
        }
        Choice kit(String k){
            if(k.equals(kit))return this;
            // Both BedWars variants share the island pool. Never carry a flat or round arena into it.
            boolean changePool=BedWars.kit(k)!=BedWars.kit(kit)||Loadouts.fixedMatch(kit)||Loadouts.fixedMatch(k);
            String nextMap=changePool?"":map;
            int nextWins=Loadouts.fixedMatch(kit)?0:wins;
            return new Choice(mode,k,nextMap,target,"vanilla".equals(k),splash,bounce,direct,nextWins,pvp,healthDisplayOverride,returnTo,pool,pit);
        }
        Choice map(String m){return new Choice(mode,kit,m,target,free,splash,bounce,direct,wins,pvp,healthDisplayOverride,returnTo,pool,pit);}
        Choice target(UUID id){return new Choice(mode,kit,map,id,free,splash,bounce,direct,wins,pvp,healthDisplayOverride,returnTo,pool,pit);}
        Choice free(boolean b){return new Choice(mode,kit,map,target,b,splash,bounce,direct,wins,pvp,healthDisplayOverride,returnTo,pool,pit);}
        Choice splash(boolean b){return new Choice(mode,kit,map,target,free,b,bounce,direct,wins,pvp,healthDisplayOverride,returnTo,pool,pit);}
        Choice bounce(boolean b){return new Choice(mode,kit,map,target,free,splash,b,direct,wins,pvp,healthDisplayOverride,returnTo,pool,pit);}
        Choice healthDisplay(Boolean enabled){return new Choice(mode,kit,map,target,free,splash,bounce,direct,wins,pvp,enabled,returnTo,pool,pit);}
        Choice pool(RogueCards.Pool value){
            return new Choice(mode,kit,map,target,free,splash,bounce,direct,wins,pvp,healthDisplayOverride,returnTo,value,pit);
        }
        Choice pit(PitMap value){
            return new Choice(mode,kit,map,target,free,splash,bounce,direct,wins,pvp,healthDisplayOverride,returnTo,pool,value);
        }
        Choice wins(int n){
            if(n<0||n>99)throw new IllegalArgumentException("先赢局数超出范围。");
            return new Choice(mode,kit,map,target,free,splash,bounce,direct,n,pvp,healthDisplayOverride,returnTo,pool,pit);
        }
        Choice stepWins(int current,boolean reverse){
            return wins(Math.floorMod(Math.max(1,current)-1+(reverse?-1:1),99)+1);
        }
        int effectiveWins(org.bukkit.configuration.ConfigurationSection config){
            return wins>0?wins:mode==4?1:kit.isEmpty()?0:MatchFlow.defaultWins(config,kit);
        }
        int effectiveWins(ArenaPlugin plugin){
            if(wins>0||mode==4||kit.isEmpty())return effectiveWins(plugin.getConfig());
            return MatchFlow.kitWins(plugin.getConfig(),plugin.files.kits,kit);
        }
        boolean monsters(){return mode==4;}
        boolean vanilla(){return kit.equals("vanilla")&&free;}
    }
    enum Request { DUEL, PARTY, READY, ROOM }
    record Invitation(UUID from,List<UUID> recipients,Choice choice,Request type,long expires,
                      UUID id,Room room){
        Invitation { recipients=List.copyOf(recipients); }
        UUID to(){return recipients.getFirst();}
        boolean partyInvite(){return type==Request.PARTY&&choice==null;}
        UUID counterpart(UUID viewer){return from.equals(viewer)?to():from;}
        boolean expired(long now){return expires<=now;}
        boolean accepts(UUID actor,String action,String token,String otherName){
            if(!response(action)||!(action.equals("cancel")?from.equals(actor):recipients.contains(actor)))return false;
            return token==null||id.toString().equals(token)||otherName!=null&&otherName.equalsIgnoreCase(token);
        }
        String command(String action){
            return switch(type){
                case DUEL -> "/duel ";
                case PARTY -> "/party ";
                case READY,ROOM -> "/requests ";
            }+action+" "+id;
        }
    }
    // Every participant references the same request until it resolves exactly once on the main thread.
    // A room host may invite different teams in parallel. Only the named recipients may vote to join.
    static final class Requests {
        private final Map<UUID,LinkedHashMap<UUID,Invitation>> users=new HashMap<>();
        private final Map<UUID,Set<UUID>> approvals=new HashMap<>();
        boolean containsKey(UUID player){return users.containsKey(player);}
        List<Invitation> list(UUID player){
            var entries=users.get(player);
            return entries==null?List.of():List.copyOf(entries.values());
        }
        Invitation get(UUID player){
            var entries=users.get(player);
            return entries==null?null:entries.firstEntry().getValue();
        }
        boolean active(Invitation req){
            var entries=users.get(req.from);
            return entries!=null&&entries.get(req.id)==req;
        }
        void add(Invitation req){
            users.computeIfAbsent(req.from,k->new LinkedHashMap<>()).put(req.id,req);
            for(UUID id:req.recipients)users.computeIfAbsent(id,k->new LinkedHashMap<>()).put(req.id,req);
        }
        boolean approved(Invitation req,UUID id){
            return approvals.getOrDefault(req.id,Set.of()).contains(id);
        }
        boolean approve(Invitation req,UUID id){
            if(!active(req)||!req.recipients.contains(id))return false;
            var votes=approvals.computeIfAbsent(req.id,k->new HashSet<>());
            return votes.add(id)&&votes.containsAll(req.recipients);
        }
        boolean remove(Invitation req){
            if(!active(req))return false;
            unindex(req.from,req.id);
            for(UUID id:req.recipients)unindex(id,req.id);
            approvals.remove(req.id);
            return true;
        }
        List<Invitation> invalidatedByParty(UUID member,boolean changedTeam){
            // A continuing inviter's independent requests survive members joining or leaving.
            return list(member).stream().filter(req->req.type==Request.READY||req.type==Request.ROOM
                    ||req.type==Request.PARTY&&(changedTeam||!req.partyInvite())).toList();
        }
        private void unindex(UUID player,UUID request){
            var entries=users.get(player);
            entries.remove(request);
            if(entries.isEmpty())users.remove(player);
        }
    }
    private final Requests pending=new Requests();
    private final ArenaPlugin plugin;
    private final Menus ui;
    private final Map<UUID,FlashMonsterPlan> flashMonsterPlans=new HashMap<>();
    private final Set<UUID> duoView=new HashSet<>();
    private boolean duo(Player p){return duoView.contains(p.getUniqueId());}
    private boolean ticket(Player p,String kit){
        return duo(p)?plugin.flow.duoQueued(p,kit):plugin.flow.queued(p,kit);
    }
    private String queueKey(Player p,String kit){return duo(p)?"duo:"+kit:kit;}
    private void inviteDuo(Player p,Runnable back){
        check(p);
        UUID id=p.getUniqueId();
        if(plugin.parties.group(id).size()>1||!plugin.parties.canInvite(id))
            throw new IllegalArgumentException(plugin.text.message("duo-invalid"));
        if(!plugin.parties.exists(id))plugin.parties.create(p);
        partyPlayers(p,0,back);
    }
    private void queueControls(Player p,Menus.Page page,Runnable redraw){
        boolean enabled=duo(p);
        var group=plugin.parties.group(p.getUniqueId());
        String mate=group.size()==2?group.stream().filter(id->!id.equals(p.getUniqueId()))
                .map(Bukkit::getPlayer).filter(Objects::nonNull).map(Nicknames::name).findFirst().orElse("离线"):"未组队";
        var values=Map.of("mode",enabled?"双人匹配":"单人匹配","mate",mate);
        var path="buttons.duo";
        var duoButton=ui.item(material(path),get(path+".name"),plugin.files.menus.getStringList("arena."+path+".lore"),values);
        page.duoEnabled=enabled;
        int logical=page.studioId.equals("arena-settings-queue")?29:8;
        ui.put(page,logical,duoButton,e->{
            check(p);
            var id=p.getUniqueId();
            if(enabled&&!e.isRightClick()){
                plugin.flow.clearDuo(p);duoView.remove(id);redraw.run();return;
            }
            var roster=plugin.parties.group(id);
            if(roster.size()>2||roster.size()==2&&!plugin.parties.leader(id))
                throw new IllegalArgumentException(plugin.text.message("duo-invalid"));
            if(!enabled){plugin.flow.clear(p);duoView.add(id);}
            if(e.isRightClick()&&roster.size()==1)inviteDuo(p,redraw);
            else redraw.run();
        });
    }
    private int categorySlot(Menus.Page page,int preferred){
        // A server can already have 1.8 at the new default slot.
        for(int i=0;i<page.inventory.getSize();i++){
            int n=Math.floorMod(preferred+i,page.inventory.getSize());
            if(n>=10&&n<=43&&n%9!=0&&n%9!=8&&page.inventory.getItem(n)==null)return n;
        }
        throw new IllegalArgumentException("特殊模式菜单中没有可用的内容格。");
    }
    void special(Player p){
        special(p,new Choice(0,"","",null,false).pvp(PvpRules.read(plugin.getConfig())),()->home(p));
    }
    private void special(Player p,Choice c,Runnable backTo){
        check(p);
        boolean queue=c.mode==0;
        var page=ui.page(p,54,"arena-special",Map.of());
        button(page,4,"special-header",Map.of(),null);
        Runnable previous=()->special(p,c,backTo);
        page.reopen=previous;
        int count=0;
        for(String k:SPECIAL_GROUPS){
            boolean rogue=k.equals(ROGUE);
            if(!allowed(p,c.mode,rogue?DRAFT:k))continue;
            boolean legacy=k.equals(LegacyKits.CLASSIC);
            int index=categorySlot(page,groupSlot(k));
            var ids=legacy?legacyOptions(bedWarsAvailable(c.mode,duo(p))):groupKeys(k);
            boolean marked=queue?ids.stream().anyMatch(key->ticket(p,key)):ids.contains(c.kit);
            String path=rogue?"rogue-preview":legacy?"legacy-preview":"preview";
            var lines=new ArrayList<>(plugin.files.menus.getStringList("arena.queue."+path));
            if(legacy&&bedWarsAvailable(c.mode,duo(p)))lines.addFirst(get("queue.legacy-bedwars"));
            if(!queue&&marked)lines.addFirst("&f"+label(c.kit));
            String name=(marked?"&a✔ ":"&f")+get("kits."+k+".name");
            var stack=ui.item(material("kits."+k),name,lines,Map.of());
            if(queue||rogue)page.queueKits.put(index,ids.stream().map(key->queue?queueKey(p,key):key).toList());
            ui.put(page,index,stack,e->groupOptions(p,c,!rogue&&e.isRightClick(),previous,k));
            count++;
        }
        if(count==0)button(page,22,"special-empty",Map.of(),null);
        back(page,p,45,backTo);
        if(queue){
            watchEntry(page,p,previous);
            queueControls(p,page,previous);
        }
        teamFrame(page,"team-frame");
        ui.show(p,page);
    }
    ArenaLobby(ArenaPlugin plugin){this.plugin=plugin;ui=plugin.menus;}
    private String get(String key){return plugin.files.menus.getString("arena."+key,key);}
    private int slot(String key){return plugin.files.menus.getInt("arena.slots."+key);}
    private String title(int mode){return get("modes."+MODES.get(mode)+".name");}
    private String label(String kit){
        if(kit.isEmpty())return get("unselected");
        if(Loadouts.flash(kit)||LegacyKits.contains(kit))return plugin.loadouts.name(kit);
        String menuName=plugin.files.menus.getString("arena.kits."+kit+".name");
        if(menuName!=null&&!menuName.isBlank())return menuName;
        String kitName=plugin.files.kits.getString("kits."+kit+".display-name");
        return kitName==null||kitName.isBlank()?kit:kitName;
    }
    private String mapName(String map){
        if(map.isEmpty())return "随机分配";
        if(PIT.equals(map))return get("pit-map-name");
        var world=OverworldMap.parse(map);
        return world==null?ui.display("maps",map):world.title();
    }
    private Material material(String path){return Objects.requireNonNullElse(Material.matchMaterial(get(path+".material")),Material.PAPER);}
    private ItemStack icon(Material m,String name,String... lore){return ui.item(m,name,List.of(lore),Map.of());}
    private void button(Menus.Page page,int slot,String key,Map<String,?> vars,Consumer<InventoryClickEvent> action){
        if(key.equals("profile")||key.equals("edit")||key.equals("create")){
            String base="party-ui."+key;
            ui.put(page,slot,ui.item(Material.valueOf(plugin.files.menus.getString(base+".material","PAPER")),
                plugin.files.menus.getString(base+".name",""),plugin.files.menus.getStringList(base+".lore"),vars),action);
            return;
        }
        String path="buttons."+key;
        var lore=buttonLore(key,vars);
        ui.put(page,slot,ui.item(material(path),get(path+".name"),lore,vars),action);
    }
    private List<String> buttonLore(String key,Map<String,?> vars){
        String path="buttons."+key;
        var lore=plugin.files.menus.getStringList("arena."+path+".lore");
        if(key.equals("watching")&&vars.get("players") instanceof String roster){
            var wrapped=new ArrayList<String>();
            for(String line:lore){
                if(!line.contains("{players}")){wrapped.add(line);continue;}
                String[] parts=roster.split("\n");
                wrapped.add(line.replace("{players}",parts[0]));
                for(int n=1;n<parts.length;n++)wrapped.add("&f"+parts[n]);
            }
            return wrapped;
        }
        return lore;
    }
    private void watchingButton(Menus.Page page,int slot,Room room,Map<String,?> vars,
                                Consumer<InventoryClickEvent> action){
        String kit=room.matchKey;
        String key="watching";
        ItemStack item=ui.adminKitDisplay(page,slot,kit,null,get("buttons."+key+".name"),buttonLore(key,vars),vars);
        ui.put(page,slot,item,action);
    }
    private void targetButton(Menus.Page page,int slot,Player target,Map<String,?> vars,Consumer<InventoryClickEvent> action){
        String path="buttons.target";
        ItemStack item=ui.item(material(path),get(path+".name"),plugin.files.menus.getStringList("arena."+path+".lore"),vars);
        if(target!=null&&item.getType()==Material.PLAYER_HEAD)ui.putPlayerHead(page,slot,target,item,action);
        else ui.put(page,slot,item,action);
    }
    private void glass(Menus.Page page,Material type,int... slots){
        for(int i:slots)if(page.inventory.getItem(i)==null){
            ui.put(page,i,icon(type," "),null);
            page.frameSlots.add(i);
        }
    }
    private void back(Menus.Page page,Player p,int slot,Runnable action){
        ui.control(page,slot,"return",Map.of(),e->{plugin.audio.play(p,"back");action.run();});
    }
    private void check(Player p){
        Menus.require(p,"arena.use");
        if(!p.isOnline()||p.isDead()||plugin.games.participating(p)||plugin.maps.editors.containsKey(p.getUniqueId()))
            throw new IllegalStateException("请先返回大厅。");
    }
    static List<String> choices(int mode){
        if(!MODES.containsKey(mode))return List.of();
        if(mode==4)return SOLO.stream().filter(k->MatchFlow.supports(mode,k)).toList();
        if(mode==0)return SOLO.stream().filter(k->!Menus.specialAdminKit(k)).toList();
        if(mode==2)return SOLO.stream().filter(k->!BedWars.kit(k)).toList();
        return SOLO;
    }
    private List<String> matchKits(int mode){
        var result=new LinkedHashSet<>(choices(mode));
        for(String kit:plugin.loadouts.playableKits())
            if(plugin.loadouts.playable(kit)&&!Loadouts.known(kit))result.add(kit);
        return List.copyOf(result);
    }
    static Map<Integer,String> kitIdentities(int mode){
        var ids=new LinkedHashMap<Integer,String>();
        for(String kit:choices(mode)){
            int source=mode==2?partyKitSlot(kit):soloKitSlot(kit);
            ids.put(source,kit);
        }
        return ids;
    }
    private Map<Integer,String> kitPage(Menus.Page page,Player player,Choice c,int requested,Consumer<Integer> select){
        int size=page.inventory.getSize();
        var controls=new HashSet<>(page.conditionalFrameSlots);
        for(int n=0;n<size;n++)if(page.inventory.getItem(n)!=null&&!page.frameSlots.contains(n))controls.add(n);
        var available=matchKits(c.mode).stream().filter(k->!Menus.specialAdminKit(k)).filter(k->allowed(player,c.mode,k)).toList();
        var layout=KitMenuLayout.project(Studio.pageStyle(plugin.files.studio,page.studioId,0,size),
                size,page.watchSlot,c.mode==1?DUEL_SEND_SOURCE:-1,c.mode==1?slot("duel-send"):-1,
                controls,page.frameSlots,kitIdentities(c.mode),available,
                LegacyKits.parent(c.kit),requested);
        page.order=layout.order();
        page.kitSourceSlots.addAll(layout.entries().keySet());
        var plain=new HashSet<>(layout.plain());
        plain.addAll(page.plainKitSlots);
        if(Loadouts.fixedMatch(c.kit)){
            plain.add(slot("rounds"));
            if(DRAFT.equals(c.kit))plain.add(slot("edit"));
        }
        page.plainKitSlots=Set.copyOf(plain);
        page.pageIndex=layout.index();
        page.pageCount=layout.count();
        page.previousSlot=layout.previous();
        page.nextSlot=layout.next();
        for(int direction:new int[]{-1,1}){
            int slot=direction<0?page.previousSlot:page.nextSlot;
            if(slot<0)continue;
            if(page.frameSlots.contains(slot))page.inventory.clear(slot);
            ui.control(page,slot,direction<0?"previous":"next",Map.of(),e->select.accept(layout.index()+direction));
        }
        return layout.entries();
    }
    static int soloKitSlot(String kit){
        // Preserve the logical source of each surviving Kit in published Studio layouts.
        if(BedWars.KIT.equals(kit))return 28;
        if(BedWars.ITEMS.equals(kit))return 30;
        if(PIT.equals(kit))return 32;
        if(DRAFT.equals(kit))return 34;
        int index=SOLO.indexOf(kit);
        if(index<0)throw new IllegalArgumentException("请选择有效的装备套装。");
        return index<5?11+index:index<8?15+index:index==8?24:index==9?19:index==10?10:index==11?16:25;
    }
    static boolean bedWarsAvailable(int mode,boolean duo){
        return mode==1||mode==0&&!duo;
    }
    private boolean allowed(Player p,int mode,String kit){
        return MatchFlow.supports(mode,kit)&&(!BedWars.kit(kit)||bedWarsAvailable(mode,duo(p)))
                &&p.hasPermission("arena.create")&&p.hasPermission(MatchFlow.permission(kit));
    }
    private int groupSlot(String group){
        return switch(group){
            case "flash"->10;
            case LegacyKits.CLASSIC->plugin.files.menus.getInt("arena.legacy-slot",12);
            case ROGUE->plugin.files.menus.getInt("arena.rogue-slot",13);
            default->throw new IllegalArgumentException("请选择有效的特殊模式。");
        };
    }
    private ItemStack head(String title,String... lore){
        return icon(Material.PLAYER_HEAD,title,lore);
    }
    private static boolean healthToggle(InventoryClickEvent event){return event.isShiftClick()&&event.isLeftClick();}
    private String healthHint(Choice choice){
        return plugin.files.menus.getString("arena.health-display."+(HealthRules.locked(plugin,choice.kit)?"locked-hint":"hint"),
                HealthRules.locked(plugin,choice.kit)?"&7此 Kit 禁用血量显示":"&eShift + 左键切换血量显示");
    }
    private void toggleHealth(Player player,Choice choice){
        if(HealthRules.locked(plugin,choice.kit))return;
        settings(player,choice.healthDisplay(!HealthRules.enabled(plugin,choice.kit,choice.healthDisplayOverride)));
    }
    private Map<String,Object> healthValues(Choice choice){
        return Map.of("health",HealthRules.status(plugin,choice.kit,choice.healthDisplayOverride),"health-hint",healthHint(choice));
    }
    void home(Player p){
        check(p);
        var page=ui.page(p,54,"arena-main",Map.of());
        int count=atlas().size();
        button(page,slot("profile"),"profile",Map.of("player",Nicknames.name(p),"count",count),p.hasPermission("arena.settings")?e->plugin.settings.show(p,true):null);
        for(int mode:List.of(0,1,2,4)){
            String path="modes."+MODES.get(mode);
            int index=plugin.files.menus.getInt("arena."+path+".slot");
            if(matchKits(mode).stream().noneMatch(k->allowed(p,mode,k)))continue;
            String color=switch(mode){case 0->"b";case 1->"e";case 2->"a";default->"6";};
            ui.put(page,index,icon(material(path),"&"+color+title(mode),"&7"+get(path+".lore"),"&e点击选择"),e->enter(p,mode,null));
        }
        button(page,slot("layouts"),"layouts",Map.of(),e->{if(e.isRightClick())plugin.freeKit.open(p,()->home(p));else layouts(p);});
        button(page,slot("atlas"),"atlas",Map.of("count",count),e->maps(p,null,0));

        button(page,plugin.files.menus.getInt("arena.special-slot",42),"special",Map.of(),e->special(p));
        if(p.hasPermission("arena.spectate"))button(page,plugin.files.menus.getInt("arena.watch-slot",44),"watch",Map.of(),e->watch(p,0));
        boolean external=plugin.getConfig().getBoolean("menu.root-return.enabled");
        ui.control(page,slot("close"),external?"return":"close",Map.of(),e->{
            p.closeInventory();plugin.audio.play(p,"close");
            if(external)p.performCommand(plugin.getConfig().getString("menu.root-return.command","menu").replaceFirst("^/",""));
        });
        glass(page,Material.GRAY_STAINED_GLASS_PANE,0,1,7,8,9,17,36,44,45,46,52,53);
        glass(page,Material.CYAN_STAINED_GLASS_PANE,2,6,47,51);
        ui.show(p,page);
    }
    private void watchEntry(Menus.Page page,Player p,Runnable back){
        if(!p.hasPermission("arena.spectate"))return;
        // Reserve the logical cell before adding frame panes. Studio maps this to the visible corner.
        int slot=page.inventory.getSize()-1;
        while(slot>=0&&page.inventory.getItem(slot)!=null)slot--;
        if(slot<0)return;
        page.watchSlot=slot;
        button(page,slot,"watch",Map.of(),e->watch(p,0,back));
    }
    static String watchRoster(Map<UUID,Integer> members,java.util.function.Function<UUID,String> nameOf){
        Map<Integer,List<String>> sides=new TreeMap<>();
        members.forEach((id,side)->{
            var names=sides.computeIfAbsent(side,k->new ArrayList<>());
            String name=nameOf.apply(id);
            if(name!=null&&!name.isBlank())names.add(name);
        });
        var lines=new ArrayList<String>();
        for(var entry:sides.entrySet()){
            var labels=entry.getValue();
            if(labels.size()>3){
                int others=labels.size()-2;
                labels.subList(2,labels.size()).clear();
                labels.add("另 "+others+" 人");
            }
            if(labels.isEmpty())continue;
            String line=lines.isEmpty()?"":"vs ";
            for(String label:labels){
                String join=line.isEmpty()||line.endsWith("vs ")?"":"、";
                if(line.length()+join.length()+label.length()>34){
                    lines.add(line);line="  "+label;
                }else line+=join+label;
            }
            lines.add(line);
        }
        if(lines.size()==2&&lines.getFirst().length()+lines.getLast().length()<34)
            return String.join(" ",lines);
        return String.join("\n",lines);
    }
    void watch(Player p,int index){watch(p,index,()->home(p));}
    void watch(Player p,int index,Runnable back){
        watch(p,index,back,"");
    }
    private void watchSpecial(Player p,Runnable back){
        check(p);Menus.require(p,"arena.spectate");
        var page=ui.page(p,54,"arena-watch-modes",Map.of());
        Runnable submenu=()->watchSpecial(p,back);
        for(String group:SPECIAL_GROUPS){
            int index=categorySlot(page,groupSlot(group));
            String path="kits."+group;
            var lines=plugin.files.menus.getStringList("arena.buttons.watch-choose.lore");
            ui.put(page,index,ui.item(material(path),"&f"+get(path+".name"),lines,Map.of()),e->watchGroup(p,group,submenu));
        }
        back(page,p,45,back);
        teamFrame(page,"team-frame");
        ui.show(p,page);
    }
    private void watchGroup(Player p,String group,Runnable back){
        check(p);Menus.require(p,"arena.spectate");
        var page=ui.page(p,27,ROGUE.equals(group)?"arena-watch-rogue":"arena-watch-group",
                Map.of("group",get("kits."+group+".name")));
        var keys=groupKeys(group);
        var legacy=LegacyKits.CLASSIC.equals(group)?legacySlots(plugin.files.menus,keys):Map.<String,Integer>of();
        for(String key:keys){
            String path=LegacyKits.path(key);
            int index=legacy.getOrDefault(key,plugin.files.menus.getInt("arena."+path+".slot"));
            var lore=new ArrayList<>(List.of("&7"+get(path+".detail")));
            lore.addAll(plugin.files.menus.getStringList("arena.buttons.watch-choose.lore"));
            page.queueKits.put(index,List.of(key,"duo:"+key));
            var stack=ui.adminKitDisplay(page,index,key,new ItemStack(material(path)),"&f"+label(key),lore,Map.of());
            ui.put(page,index,stack,e->watch(p,0,()->watchGroup(p,group,back),key));
        }
        back(page,p,22,back);
        ui.show(p,page);
    }
    private void watch(Player p,int index,Runnable back,String filter){
        check(p);Menus.require(p,"arena.spectate");
        if(plugin.games.watching(p))throw new IllegalArgumentException(plugin.text.message("spectate-busy"));
        var live=watchableRooms(plugin.games.rooms.values(),r->(filter.isEmpty()||filter.equals(r.matchKey))&&plugin.settings.watchable(r));
        int current=Menus.validPage(index,live.size()),i=0;
        var page=ui.page(p,54,filter.isEmpty()?"arena-watch":"arena-watch-filtered",Map.of("kit",label(filter)));
        page.watchBack=back;
        page.reopen=()->watch(p,current,back,filter);
        if(filter.isEmpty()){
            button(page,47,"watch-modes",Map.of(),e->watchSpecial(p,page.reopen));
            button(page,51,"watch-kakeng",Map.of(),e->watch(p,0,page.reopen,PIT));
        }
        for(Room r:Menus.pageItems(live,current)){
            var names=watchRoster(r.members,Nicknames::name);
            if(r.pit==null&&OverworldMap.parse(r.map)==null)page.mapIds.put(i,r.map);
            String mode=r.matchTitle.isBlank()?r.modeName():r.matchTitle;
            if(DRAFT.equals(r.matchKey))mode+=" · "+r.draftPool.label();
            var values=Map.<String,Object>of("mode",mode,"map",r.pit==null?mapName(r.map):mapName(r.map)+" · "+r.pit.label(),
                    "players",names,"count",r.spectators.size());
            int slot=i++;
            watchingButton(page,slot,r,values,e->{
                Menus.require(p,"arena.spectate");
                if(plugin.games.rooms.get(r.id)!=r||!plugin.settings.watchable(r)){page.reopen.run();return;}
                plugin.games.spectate(p,r);p.closeInventory();
            });
        }
        if(i==0)button(page,22,"no-games",Map.of(),null);
        ui.paging(page,p,current,live.size(),n->watch(p,n,back,filter),back);ui.show(p,page);
    }
    static boolean isWatchPage(String kind){return kind.equals("arena-watch")||kind.equals("arena-watch-filtered");}
    static List<Room> watchableRooms(Collection<Room> rooms,java.util.function.Predicate<Room> allowed){
        return rooms.stream().filter(allowed).sorted(Comparator.comparing(r->r.id)).toList();
    }
    static String canonicalWatchTarget(String target){
        return switch(target){
            case "arena-watch", "arena-watch-queue", "arena-watch-special" -> "arena-watch";
            default -> null;
        };
    }
    static boolean isLiveListPage(String kind){
        return isWatchPage(kind)||kind.equals("arena-party")||kind.equals("party-players");
    }
    void tickDynamicMenus(){
        for(Player p:Bukkit.getOnlinePlayers()){
            if(!p.isOnline()||p.isDead()||!p.hasPermission("arena.use")||plugin.games.participating(p)
                    ||plugin.maps.editors.containsKey(p.getUniqueId()))continue;
            if(!(p.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page page)
                    ||!page.owner.equals(p.getUniqueId())||page.pending)continue;
            if(isWatchPage(page.kind)){
                if(p.hasPermission("arena.spectate")&&!plugin.games.watching(p)&&page.reopen!=null)page.reopen.run();
            }else if(page.kind.equals("arena-party")&&page.reopen!=null)page.reopen.run();
            else if(page.kind.equals("party-players"))partyPlayers(p,page.pageIndex,page.duoBack,page.partyBack);
        }
    }
    enum FlashUse { QUEUE, SELECT, TEAM, LAYOUT }
    void flashPicker(Player p,BiConsumer<String,Runnable> select,Runnable previous,FlashUse use,String current){
        groupPicker(p,select,previous,use,current,"flash");
    }
    void legacyPicker(Player p,BiConsumer<String,Runnable> select,Runnable previous,FlashUse use,String current){
        groupPicker(p,select,previous,use,current,LegacyKits.CLASSIC);
    }
    private List<String> groupKeys(String group){
        if(group.equals(ROGUE))return List.of(DRAFT);
        if(group.equals(LegacyKits.CLASSIC))return LegacyKits.ALL;
        if(group.equals("flash"))return plugin.flash.loadouts().stream().map(Loadouts::flashKey).toList();
        return List.of(group);
    }
    static List<String> legacyOptions(boolean withBedWars){
        return withBedWars?LegacyKits.ALL:LegacyKits.ALL.stream().filter(k->!BedWars.kit(k)).toList();
    }
    static Map<String,Integer> legacySlots(ConfigurationSection menus,List<String> keys){
        // An older server may already use either of the new default slots for a Classic Kit.
        var slots=new LinkedHashMap<String,Integer>();
        for(String key:keys){
            int slot=menus.getInt("arena."+LegacyKits.path(key)+".slot",-1);
            if(slot>=0&&slot<27&&slot!=22&&!slots.containsValue(slot))slots.put(key,slot);
        }
        for(String key:keys)if(!slots.containsKey(key)){
            for(int i=0;i<27;i++){
                int slot=(10+i)%27;
                if(slot!=22&&!slots.containsValue(slot)){slots.put(key,slot);break;}
            }
        }
        return slots;
    }
    private void groupPicker(Player p,BiConsumer<String,Runnable> select,Runnable previous,FlashUse use,String current,String group){
        groupPicker(p,select,previous,use,current,group,use!=FlashUse.TEAM&&(use!=FlashUse.QUEUE||!duo(p)));
    }
    private void groupPicker(Player p,BiConsumer<String,Runnable> select,Runnable previous,FlashUse use,String current,String group,boolean withBedWars){
        check(p);
        boolean layout=use==FlashUse.LAYOUT;
        boolean rogue=group.equals(ROGUE);
        if(!layout)Menus.require(p,MatchFlow.permission(rogue?DRAFT:group));
        var page=ui.page(p,27,group+"-loadouts",Map.of());
        page.flashQueue=use==FlashUse.QUEUE;
        boolean legacy=group.equals(LegacyKits.CLASSIC);
        var keys=legacy?legacyOptions(withBedWars):groupKeys(group);
        var slots=legacy?legacySlots(plugin.files.menus,keys):Map.<String,Integer>of();
        for(String key:keys){
            String path=LegacyKits.path(key);
            boolean queued=page.flashQueue&&ticket(p,key);
            boolean marked=page.flashQueue?queued:key.equals(current);
            var lines=new ArrayList<>(List.of("&7"+shape(key,use==FlashUse.TEAM||page.flashQueue&&duo(p)),""));
            if(LegacyKits.contains(key)||rogue)lines.addFirst("&7"+get(path+".detail"));
            if(rogue)lines.add(1,page.flashQueue?plugin.text.fill(get("queue.rogue-rule"),Map.of("pool",RogueCards.Pool.FULL.label())):get("queue.rogue-private"));
            lines.add(get(layout?"flash-actions.layout":queued?"flash-actions.queued":page.flashQueue?"flash-actions.join":"flash-actions.choose"));
            if(!layout&&!rogue)lines.add(get("flash-actions.edit"));
            int index=legacy?slots.get(key):plugin.files.menus.getInt("arena."+path+".slot");
            var stack=ui.adminKitDisplay(page,index,key,new ItemStack(material(path)),(marked?"&a✔ ":"&f")+label(key),lines,Map.of());
            if(marked&&!page.flashQueue)stack.editMeta(meta->meta.setEnchantmentGlintOverride(true));
            if(page.flashQueue||rogue)page.queueKits.put(index,page.flashQueue?List.of(queueKey(p,key)):List.of(key,"duo:"+key));
            ui.put(page,index,stack,e->{
                // Rebuild from the logical source. Reusing a rendered page applies Studio.order twice.
                Runnable again=()->groupPicker(p,select,previous,use,layout?key:current,group,withBedWars);
                if(!layout&&!rogue&&e.isRightClick()){plugin.loadouts.open(p,key,again);return;}
                if(rogue&&!e.isLeftClick())return;
                select.accept(key,again);
                if(use==FlashUse.QUEUE&&!plugin.games.participating(p)&&MatchFlow.flashQueueOpen(p))again.run();
            });
        }
        if(rogue&&page.flashQueue){
            Runnable again=()->groupPicker(p,select,previous,use,current,group,withBedWars);
            page.reopen=again;
            watchEntry(page,p,again);
            queueControls(p,page,again);
        }
        back(page,p,22,previous);ui.show(p,page);
    }
    private void groupOptions(Player p,Choice c,boolean layout,Runnable previous,String group){
        FlashUse use=layout?FlashUse.LAYOUT:c.mode==0?FlashUse.QUEUE:c.mode==2||c.monsters()?FlashUse.TEAM:FlashUse.SELECT;
        groupPicker(p,(key,again)->{
            if(layout)plugin.loadouts.open(p,key,again);
            else chooseKit(p,selectKit(c,key),previous);
        },previous,use,c.kit,group,bedWarsAvailable(c.mode,duo(p)));
    }
    private void chooseKit(Player p,Choice c,Runnable previous){
        if(c.mode==2){
            var ids=plugin.parties.group(p.getUniqueId());
            if(ids.size()<2){partyPlayers(p,0);return;}
            // The original picker callback captured the old target. Carry edits back to its Kit page.
            split(p,c,PartySplit.initial(ids),edited->{
                if(edited.equals(c))previous.run();
                else settings(p,edited);
            });
        }else if(c.mode==0){
            var source=p.getOpenInventory().getTopInventory();
            if(duo(p)){
                if(plugin.parties.group(p.getUniqueId()).size()==1){inviteDuo(p,previous);return;}
                plugin.flow.toggleDuo(p,c.kit);
            }else go(p,c);
            // Group pickers refresh their own subpage. MatchFlow closes the menu on admission.
            if(!plugin.games.participating(p)&&source==p.getOpenInventory().getTopInventory()
                    &&source.getHolder() instanceof Menus.Page page&&!page.flashQueue&&Set.of("arena-settings-queue","arena-special").contains(page.studioId))
                previous.run();
        }else settings(p,c);
    }
    void flashQueue(Player p){
        groupOptions(p,new Choice(0,"","",null,false),false,()->enter(p,0,null),"flash");
    }
    void rogueQueue(Player p){
        rogueQueue(p,()->special(p));
    }
    private void rogueQueue(Player p,Runnable back){
        Menus.require(p,"arena.create");
        groupOptions(p,new Choice(0,"","",null,false).pvp(PvpRules.read(plugin.getConfig())),false,back,ROGUE);
    }
    void legacyQueue(Player p){
        groupOptions(p,new Choice(0,"","",null,false),false,()->special(p),LegacyKits.CLASSIC);
    }
    void layouts(Player p){check(p);plugin.loadouts.choose(p,()->home(p));}
    void studioTarget(Player p,String target,Runnable back){
        check(p);
        if(canonicalWatchTarget(target)!=null){watch(p,0,back);return;}
        switch(target){
            case "arena-main" -> home(p);
            case "rogue-loadouts" -> rogueQueue(p,back);
            case "arena-watch-modes" -> watchSpecial(p,back);
            case "arena-special" -> special(p,new Choice(0,"","",null,false).pvp(PvpRules.read(plugin.getConfig())),back);
            case "main","rooms" -> party(p,false,back);
            case "arena-preferences" -> plugin.settings.showProfile(p,p,back);
            case "arena-atlas" -> maps(p,null,0,back);
            case "layout-edit" -> plugin.loadouts.choose(p,back);
            case "free-kit-editor" -> plugin.freeKit.open(p,back);
            default -> {
                String name=target.replaceFirst("^arena-settings-","");
                int mode=MODES.entrySet().stream().filter(entry->entry.getValue().equals(name))
                        .mapToInt(Map.Entry::getKey).findFirst().orElse(-1);
                if(mode<0)throw new IllegalArgumentException("此菜单没有可用的入口。");
                enter(p,mode,null,back);
            }
        }
    }
    void enter(Player p,int mode,Player target){enter(p,mode,target,null);}
    private void enter(Player p,int mode,Player target,Runnable returnTo){
        check(p);
        if(!MODES.containsKey(mode))throw new IllegalArgumentException("请选择有效的对战方式。");
        if((mode==2||mode==4)&&!plugin.parties.exists(p.getUniqueId())){party(p,false,returnTo==null?()->home(p):returnTo);return;}
        if(mode==2||mode==4)requirePartyLeader(p);
        if(mode==2){
            var members=plugin.parties.group(p.getUniqueId());
            if(members.size()<2){partyPlayers(p,0,null,returnTo);return;}
        }
        String kit=mode==4&&allowed(p,mode,"sword")?"sword":
                matchKits(mode).stream().filter(k->allowed(p,mode,k)).findFirst()
                        .orElseThrow(()->new IllegalArgumentException("你没有可用的对战套装。"));
        if(mode==1&&target!=null)requireDuel(target);
        if(target!=null&&!eligible(p,target))throw new IllegalArgumentException("这名玩家现在无法接受邀请。");
        String selected=mode==4?kit:"";
        settings(p,new Choice(mode,selected,"",target==null?null:target.getUniqueId(),"vanilla".equals(selected),
                true,plugin.getConfig().getBoolean("duels.barrier.pearl-bounce",true),false)
                .pvp(mode==4?PvpRules.forKit(plugin,kit):PvpRules.read(plugin.getConfig())).returningTo(returnTo));
    }
    private Choice withPitDefaults(Choice choice){
        return PIT.equals(choice.kit)&&choice.pit==null?choice.pit(PitMap.defaults(plugin.getConfig())):choice;
    }
    private Choice selectKit(Choice choice,String key){
        if(key.equals(choice.kit))return withPitDefaults(choice);
        var next=withPitDefaults(choice.kit(key));
        // Carry explicit match edits, but let untouched settings follow the selected Kit.
        return next.pvp(choice.pvp.switchDefaults(PvpRules.forKit(plugin,choice.kit),PvpRules.forKit(plugin,key)));
    }
    private void edit(Player p,Choice c){
        if(c.vanilla())plugin.freeKit.open(p,()->settings(p,c));
        else plugin.loadouts.open(p,c.kit,()->settings(p,c));
    }
    static boolean duelSendClick(org.bukkit.event.inventory.ClickType click,int raw,int[] order){
        return raw>=0&&raw<order.length&&order[raw]==DUEL_SEND_SOURCE
                &&(click==org.bukkit.event.inventory.ClickType.LEFT||click==org.bukkit.event.inventory.ClickType.RIGHT);
    }
    static String duelCommandKit(String[] args){
        return args.length>=2&&!args[1].equalsIgnoreCase("settings")?MatchFlow.key(args[1]):"";
    }
    static int parseWins(String text){
        return text!=null&&text.matches("[1-9][0-9]?")?Integer.parseInt(text):0;
    }
    private void editRounds(Player p,Choice c){
        editRounds(p,c,choice->settings(p,choice));
    }
    private void editRounds(Player p,Choice c,Consumer<Choice> reopen){
        check(p);
        plugin.input.ask(p,plugin.text.message("duel-rounds-input"),value->{
            check(p);
            int wins=parseWins(value);
            if(wins==0)throw new IllegalArgumentException(plugin.text.message("duel-rounds-invalid"));
            reopen.accept(c.wins(wins));
        },()->{if(p.isOnline()&&!plugin.games.participating(p))reopen.accept(c);});
    }
    private void poolButton(Menus.Page page,int slot,Player p,Choice c,Consumer<Choice> reopen){
        var vars=new HashMap<String,Object>();
        vars.put("pool",c.pool.label());
        for(var pool:RogueCards.Pool.values())vars.put(pool.name().toLowerCase(Locale.ROOT),selected(pool.label(),pool==c.pool));
        button(page,slot,"rogue-pool",vars,e->{
            if(!e.isLeftClick()&&!e.isRightClick())return;
            if(c.mode==2||c.monsters())requirePartyLeader(p);
            reopen.accept(c.pool(c.pool.step(e.isRightClick())));
        });
    }
    private String modeSummary(Choice c){
        if(PIT.equals(c.kit))return label(c.kit)+" · "+c.pit.label()+" · "+plugin.text.fill(plugin.text.message("duel-rounds"),Map.of("wins",1));
        if(DRAFT.equals(c.kit))return label(c.kit)+" · "+c.pool.label()+" · "+plugin.text.fill(plugin.text.message("duel-rounds"),Map.of("wins",9));
        return label(c.kit);
    }
    private void roundSelector(Menus.Page page,Player p,Choice c,Consumer<Choice> reopen){
        int current=c.effectiveWins(plugin);
        String value=c.wins==0&&c.mode==2?plugin.text.message("duel-rounds-auto"):
                plugin.text.fill(plugin.text.message("duel-rounds"),Map.of("wins",current));
        page.roundSelectorSlot=slot("match-rounds");
        if(Loadouts.fixedMatch(c.kit)){
            button(page,page.roundSelectorSlot,"fixed-rounds",Map.of("value",value),null);
            return;
        }
        button(page,page.roundSelectorSlot,"match-rounds",Map.of("value",value),e->{
            if(!e.isLeftClick()&&!e.isRightClick())return;
            if(c.mode==2||c.monsters())requirePartyLeader(p);
            if(!e.isShiftClick())reopen.accept(c.stepWins(current,e.isRightClick()));
            else if(e.isRightClick())reopen.accept(c.wins(0));
            else editRounds(p,c,reopen);
        });
    }
    private void settings(Player p,Choice c){
        settings(p,c,-1);
    }
    private void settings(Player p,Choice c,int kitPage){
        check(p);
        if(c.mode==2||c.monsters())requirePartyLeader(p);
        var page=ui.page(p,54,"arena-settings",Map.of("mode",title(c.mode),"kit",label(c.kit)));
        page.studioId="arena-settings-"+MODES.get(c.mode);
        page.reopen=()->settings(p,c,page.pageIndex);
        page.mapName=mapName(c.map);
        page.mapSize=c.pit==null?mapSize(c.kit,c.map,MatchFlow.teamFight(c.mode,duo(p))):c.pit.label();
        if(c.mode==1){
            page.conditionalFrameSlots=Set.copyOf(List.of(slot("option"),slot("edit"),slot("map"),DUEL_SEND_SOURCE));
            boolean bounce=c.bounce!=null?c.bounce:plugin.getConfig().getBoolean("duels.barrier.pearl-bounce",true);
            int wins=c.effectiveWins(plugin);
            String value=wins==0?plugin.text.message("duel-rounds-auto"):plugin.text.fill(plugin.text.message("duel-rounds"),Map.of("wins",wins));
            if(Loadouts.fixedMatch(c.kit))
                button(page,slot("rounds"),"fixed-rounds",Map.of("value",value),null);
            else button(page,slot("rounds"),"rounds",Map.of("value",value),e->{
                if(e.isRightClick())settings(p,c.wins(0));else editRounds(p,c);
            });
            var lore=plugin.files.menus.getStringList("arena.duel-header");
            var headerVars=new HashMap<String,Object>();
            headerVars.put("kit",modeSummary(c));headerVars.put("map",mapName(c.map));
            headerVars.put("splash",c.splash?"&a开启":"&7关闭");headerVars.put("bounce",bounce?"&a开启":"&7关闭");
            headerVars.putAll(healthValues(c));
            ui.put(page,4,ui.item(material("modes.duel"),"&6"+title(c.mode),lore,headerVars),e->{
                if(healthToggle(e))toggleHealth(p,c);
                else settings(p,e.isRightClick()?c.bounce(!bounce):c.splash(!c.splash));
            });
            plugin.pvpMenu.entry(page,p,c.kit,c.pvp(),rules->settings(p,c.pvp(rules)));
        }else if(c.monsters()){
            var vars=new HashMap<String,Object>(healthValues(c));
            vars.put("kit",label(c.kit));
            vars.put("players",plugin.parties.group(p.getUniqueId()).size());
            button(page,4,"monster-info",vars,e->{if(healthToggle(e))toggleHealth(p,c);});
            page.partyBack=page.reopen;
            if(plugin.parties.full(p.getUniqueId()))button(page,slot("player"),"monster-full",vars,null);
            else button(page,slot("player"),"monster-invite",vars,e->partyPlayers(p,0,null,page.reopen));
            plugin.pvpMenu.entry(page,p,c.kit,c.pvp(),rules->settings(p,c.pvp(rules)));
            roundSelector(page,p,c,next->settings(p,next,page.pageIndex));
            button(page,slot("start"),"flash-monster-entry",monsterSummary(flashMonsterPlan(p)),e->flashMonsterSettings(p,c,false,0));
        }else{
            var lore=List.of("&f"+label(c.kit),"&7"+mapName(c.map));
            ui.put(page,4,ui.item(material("modes."+MODES.get(c.mode)),"&6"+title(c.mode),lore,Map.of()),null);
        }
        if(c.mode==2){
            button(page,8,"special",Map.of(),e->special(p,c,page.reopen));
            roundSelector(page,p,c,next->settings(p,next,page.pageIndex));
            back(page,p,slot("back"),()->c.leave(()->party(p,false)));
            teamFrame(page,"team-frame");
        }else{
            if(!c.kit.isEmpty()){
                if(c.mode==1||c.monsters())mapButton(page,p,slot("map"),c,c.monsters(),next->settings(p,next));
                if(c.mode==1&&DRAFT.equals(c.kit))poolButton(page,slot("edit"),p,c,next->settings(p,next,page.pageIndex));
                else if(c.mode!=0)button(page,slot("edit"),"edit",Map.of("kit",label(c.kit)),e->edit(p,c));
            }
            Runnable currentPage=page.reopen;
            if(c.monsters()){
                if(allowed(p,c.mode,"flash")){
                    String flashPath="kits.flash";
                    var entry=ui.item(material(flashPath),"&f"+get(flashPath+".name"),
                            plugin.files.menus.getStringList("arena.queue.preview"),Map.of());
                    ui.put(page,slot("option"),entry,e->groupOptions(p,c,e.isRightClick(),currentPage,"flash"));
                }
            }else button(page,c.mode==0?31:slot("option"),"special",Map.of(),e->special(p,c,currentPage));
            Player target=c.target==null?null:Bukkit.getPlayer(c.target);
            if(c.mode==1){
                targetButton(page,slot("player"),target,Map.of("target",target==null?"选择对手":Nicknames.name(target),"action","选择对手"),e->players(p,c,0));
            }
            if(c.mode==1&&!c.kit.isEmpty()&&target!=null){
                button(page,DUEL_SEND_SOURCE,"duel-send",Map.of("player",Nicknames.name(target),"kit",modeSummary(c),"map",mapName(c.map)),e->{
                    if(duelSendClick(e.getClick(),e.getRawSlot(),page.order))go(p,c);
                });
            }
            back(page,p,slot("back"),()->c.leave(c.monsters()?()->party(p,false):()->home(p)));
            if(c.mode==0)watchEntry(page,p,currentPage);
            glass(page,Material.GRAY_STAINED_GLASS_PANE,0,8,9,17,36,44,46,52,53);
            if(c.mode==0)queueControls(p,page,()->settings(p,c,page.pageIndex));
        }
        var displayed=kitPage(page,p,c,kitPage,next->settings(p,c,next));
        for(var entry:displayed.entrySet()){
            int index=entry.getKey();
            String k=entry.getValue();
            Choice selected=selectKit(c,k);
            boolean legacy=k.equals(LegacyKits.CLASSIC),picker=legacy||k.equals("flash"),current=k.equals(LegacyKits.parent(c.kit));
            boolean queued=c.mode==0&&groupKeys(k).stream().anyMatch(key->ticket(p,key));
            String action=legacy?"legacy-preview":picker?"preview":c.mode==0?(queued?"remove":"join"):current?"chosen":"select";
            // Win targets belong to the duel control and invitation, not to each Kit icon.
            var lore=new ArrayList<String>();
            if(PIT.equals(k))lore.addAll(List.of("&7"+get("kits.kakeng.detail"),"&7"+selected.pit.label(),""));
            if(BedWars.kit(k))lore.addAll(List.of("&7"+get(LegacyKits.path(k)+".detail"),"&7"+shape(k),""));
            if(picker&&current){lore.add("&f"+label(c.kit));lore.add("");}
            lore.addAll(plugin.files.menus.getStringList("arena.queue."+action));
            boolean monsterLoadout=c.monsters()&&"vanilla".equals(k);
            if(monsterLoadout){
                String loadout=selected.free?"自由配装 · "+plugin.freeKit.name(p):"服务器标准装备";
                lore.clear();
                for(String line:plugin.files.menus.getStringList("arena.buttons.custom-kit.monster-lore"))
                    lore.add(plugin.text.fill(line,Map.of("loadout",loadout)));
            }else if(selected.vanilla()){
                if(c.mode==0)lore.addAll(plugin.files.menus.getStringList("arena.buttons.custom-kit.queue-lore"));
                else lore=new ArrayList<>(plugin.files.menus.getStringList("arena.buttons.custom-kit.lore"));
            }
            List<String> displayLore=List.copyOf(lore);
            boolean marked=c.mode==0?queued:current;
            var stack=picker?ui.item(material("kits."+k),(marked?"&a✔ ":"&f")+get("kits."+k+".name"),displayLore,Map.of())
                    :ui.adminKitDisplay(page,index,k,new ItemStack(material(LegacyKits.path(k))),(marked?"&a✔ ":"&f")+(selected.vanilla()?get("buttons.custom-kit.name"):label(k)),displayLore,Map.of());
            if(marked&&c.mode!=0)stack.editMeta(meta->meta.setEnchantmentGlintOverride(true));
            if(c.mode==0)page.queueKits.put(index,groupKeys(k).stream().map(key->queueKey(p,key)).toList());
            ui.put(page,index,stack,e->{
                Runnable previous=()->settings(p,c,page.pageIndex);
                if(picker)groupOptions(p,c,e.isRightClick(),previous,k);
                else if(monsterLoadout&&e.isRightClick()&&e.isShiftClick())settings(p,selected.free(!selected.free),page.pageIndex);
                else if(e.isRightClick()&&selected.vanilla())plugin.freeKit.open(p,previous);
                else if(e.isRightClick())plugin.loadouts.open(p,k,previous);
                else chooseKit(p,selected,previous);
            });
        }
        ui.show(p,page);
    }
    private FlashMonsterPlan flashMonsterPlan(Player p){
        return flashMonsterPlans.computeIfAbsent(p.getUniqueId(),ignored->new FlashMonsterPlan(Map.of(),0));
    }
    private void saveFlashMonsterPlan(Player p,FlashMonsterPlan plan){
        flashMonsterPlans.put(p.getUniqueId(),plan);
    }
    static Material monsterIcon(EntityType type){
        Material egg=Material.getMaterial(type.name()+"_SPAWN_EGG");
        if(egg!=null)return egg;
        return switch(type){
            case WITHER -> Material.WITHER_SKELETON_SKULL;
            case GIANT -> Material.ZOMBIE_HEAD;
            case ILLUSIONER -> Material.BOW;
            default -> Material.SPAWNER;
        };
    }
    // Old installations may have owner-specific names, descriptions and icons for the first nine mobs.
    private ItemStack monsterEntry(EntityType type,boolean gear,Map<String,?> values){
        String legacy="buttons.flash-monster-"+type.name().toLowerCase(Locale.ROOT);
        String template=gear?"buttons.flash-monster-gear-type":"buttons.flash-monster-type";
        String title=!gear&&plugin.files.menus.isString("arena."+legacy+".name")?legacy:template;
        String lore=!gear&&plugin.files.menus.isList("arena."+legacy+".lore")?legacy:template;
        Material model=plugin.files.menus.isString("arena."+legacy+".material")?material(legacy):monsterIcon(type);
        return ui.item(model,get(title+".name"),plugin.files.menus.getStringList("arena."+lore+".lore"),values);
    }
    static final List<EquipmentSlot> MONSTER_SLOTS=List.of(EquipmentSlot.HAND,EquipmentSlot.OFF_HAND,
            EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET);
    private FlashMonsterPlan editableMonsters(Player p){
        check(p);
        requirePartyLeader(p);
        Menus.require(p,"arena.create");
        return flashMonsterPlan(p);
    }
    private String monsterSide(boolean ally){return get(ally?"monster.allies":"monster.opponents");}
    private String monsterMode(FlashMonsterPlan.Side side){return get("monster."+(side.flash()?"flash":"normal"));}
    private Map<String,Object> monsterSummary(FlashMonsterPlan plan){
        return Map.of("total",plan.total(),"allies",plan.side(true).total(),"enemies",plan.side(false).total(),
                "ally-mode",monsterMode(plan.side(true)),"enemy-mode",monsterMode(plan.side(false)),
                "only",get("monster."+(plan.enemy().total()>0?"only-ready":"only-no-enemy")));
    }
    static FlashMonsterPlan adjustFlashMonsterCount(FlashMonsterPlan current,boolean ally,EntityType type,int direction,int amount){
        var side=current.side(ally);
        int old=side.counts().getOrDefault(type,0);
        int maximum=FlashMonsterPlan.MAX_TOTAL-current.total()+old;
        return current.withSide(ally,side.withCount(type,Math.clamp(old+(long)direction*amount,0,maximum)));
    }
    private void flashMonsterSettings(Player p,Choice c,boolean ally,int requested){
        FlashMonsterPlan plan=editableMonsters(p);
        var side=plan.side(ally);
        int index=Menus.validPage(requested,FlashMonsterPlan.types().size());
        var page=ui.page(p,54,"arena-flash-monsters",Map.of("side",monsterSide(ally)));
        for(boolean target:List.of(true,false)){
            var roster=plan.side(target);
            var values=Map.of("count",roster.total(),"mode",monsterMode(roster),
                    "state",get(ally==target?"monster.current":"monster.switch"));
            button(page,target?46:47,target?"flash-monster-allies":"flash-monster-enemies",values,
                    ally==target?null:e->flashMonsterSettings(p,c,target,index));
        }
        int pos=0;
        for(EntityType type:Menus.pageItems(FlashMonsterPlan.types(),index)){
            int count=side.counts().getOrDefault(type,0);
            var icon=monsterEntry(type,false,Map.of("type",FlashMonsterPlan.label(type),"value",count,
                    "total",plan.total(),"side",monsterSide(ally)));
            if(count>0)icon.editMeta(meta->meta.setEnchantmentGlintOverride(true));
            ui.put(page,pos++,icon,e->{
                if(!e.isLeftClick()&&!e.isRightClick())return;
                saveFlashMonsterPlan(p,adjustFlashMonsterCount(editableMonsters(p),ally,type,e.isRightClick()?-1:1,e.isShiftClick()?64:1));
                flashMonsterSettings(p,c,ally,index);
            });
        }
        button(page,48,"flash-monster-mode",Map.of("side",monsterSide(ally),"mode",monsterMode(side),
                "flash",selected(get("monster.flash"),side.flash()),"normal",selected(get("monster.normal"),!side.flash())),e->{
            if(!e.isLeftClick()&&!e.isRightClick())return;
            var current=editableMonsters(p);
            saveFlashMonsterPlan(p,current.withSide(ally,current.side(ally).withFlash(!current.side(ally).flash())));
            flashMonsterSettings(p,c,ally,index);
        });
        if(side.flash())button(page,50,"flash-monster-weight",Map.of("value",side.weight(),"side",monsterSide(ally)),e->{
            if(!e.isLeftClick()&&!e.isRightClick())return;
            var current=editableMonsters(p);
            var roster=current.side(ally);
            int change=(e.isRightClick()?-1:1)*(e.isShiftClick()?10:1);
            saveFlashMonsterPlan(p,current.withSide(ally,roster.withWeight(Math.clamp(roster.weight()+change,0,50))));
            flashMonsterSettings(p,c,ally,index);
        });
        else button(page,50,"flash-monster-weight-disabled",Map.of(),null);
        button(page,51,"flash-monster-gear",Map.of("side",monsterSide(ally)),e->monsterGear(p,c,ally,index));
        ui.paging(page,p,index,FlashMonsterPlan.types().size(),next->flashMonsterSettings(p,c,ally,next),()->settings(p,c));
        var summary=monsterSummary(plan);
        if(plan.enemy().total()>0){
            button(page,52,"flash-monster-start",summary,e->{
                if(!e.isLeftClick()&&!e.isRightClick())return;
                FlashMonsterPlan choice=editableMonsters(p);
                if(choice.enemy().total()>0)plugin.flow.monsters(p,c.kit,choice,c.pvp(),c.healthDisplayOverride,c.free,c.map,c.wins);
                else flashMonsterSettings(p,c,ally,index);
            });
        }else button(page,52,"flash-monster-start-disabled",summary,null);
        ui.show(p,page);
    }
    private void monsterGear(Player p,Choice c,boolean ally,int requested){
        var side=editableMonsters(p).side(ally);
        int index=Menus.validPage(requested,FlashMonsterPlan.types().size());
        var page=ui.page(p,54,"arena-monster-gear",Map.of("side",monsterSide(ally)));
        int pos=0;
        for(EntityType type:Menus.pageItems(FlashMonsterPlan.types(),index)){
            int blocked=0;
            for(var slot:MONSTER_SLOTS)for(Material item:FlashMonsterPlan.options(type,slot))
                if(side.banned(type,slot,item))blocked++;
            var icon=monsterEntry(type,true,Map.of("type",FlashMonsterPlan.label(type),"blocked",blocked));
            if(blocked>0)icon.editMeta(meta->meta.setEnchantmentGlintOverride(true));
            ui.put(page,pos++,icon,e->monsterItems(p,c,ally,type,EquipmentSlot.HAND,0));
        }
        ui.paging(page,p,index,FlashMonsterPlan.types().size(),next->monsterGear(p,c,ally,next),()->flashMonsterSettings(p,c,ally,index));
        ui.show(p,page);
    }
    private String monsterSlotName(EquipmentSlot slot){return get("monster.slots."+slot.name());}
    private void monsterItems(Player p,Choice c,boolean ally,EntityType type,EquipmentSlot slot,int requested){
        var side=editableMonsters(p).side(ally);
        var options=FlashMonsterPlan.options(type,slot);
        int current=Menus.validPage(requested,options.size());
        var page=ui.page(p,54,"arena-monster-items",Map.of("side",monsterSide(ally),"type",FlashMonsterPlan.label(type),
                "slot",monsterSlotName(slot)));
        int pos=0;
        for(Material item:Menus.pageItems(options,current)){
            boolean blocked=side.banned(type,slot,item);
            String path="buttons.flash-monster-item";
            var values=Map.of("item",plugin.itemNames.getOrDefault(item.name(),item.name()),
                    "state",get("monster."+(blocked?"banned":"allowed")),
                    "action",get("monster."+(blocked?"allow":"ban")));
            var icon=ui.item(item,get(path+".name"),plugin.files.menus.getStringList("arena."+path+".lore"),values);
            icon.editMeta(meta->meta.setEnchantmentGlintOverride(blocked));
            ui.put(page,pos++,icon,e->{
                if(!e.isLeftClick()&&!e.isRightClick())return;
                var latest=editableMonsters(p);
                saveFlashMonsterPlan(p,latest.withSide(ally,latest.side(ally).toggle(type,slot,item)));
                monsterItems(p,c,ally,type,slot,current);
            });
        }
        var slots=new HashMap<String,Object>();
        slots.put("slot",monsterSlotName(slot));
        for(var choice:MONSTER_SLOTS)slots.put(choice.name(),selected(monsterSlotName(choice),choice==slot));
        button(page,47,"flash-monster-slot",slots,e->{
            if(!e.isLeftClick()&&!e.isRightClick())return;
            int next=Math.floorMod(MONSTER_SLOTS.indexOf(slot)+(e.isRightClick()?-1:1),MONSTER_SLOTS.size());
            monsterItems(p,c,ally,type,MONSTER_SLOTS.get(next),0);
        });
        if(options.isEmpty())button(page,22,"flash-monster-empty",Map.of(),null);
        ui.paging(page,p,current,options.size(),next->monsterItems(p,c,ally,type,slot,next),()->monsterGear(p,c,ally,FlashMonsterPlan.types().indexOf(type)/Menus.PAGE_SIZE));
        ui.show(p,page);
    }
    private static String selected(String label,boolean active){return (active?"&a● ":"&7○ ")+label;}
    private void teamFrame(Menus.Page page,String key){
        int size=page.inventory.getSize();
        int[] slots=plugin.files.menus.getIntegerList("arena."+key).stream()
                .filter(n->n>=0&&n<size).mapToInt(Integer::intValue).toArray();
        glass(page,Material.GRAY_STAINED_GLASS_PANE,slots);
    }
    // Retain the old logical numbers for saved layouts. Team selection now has a single level.
    static int partyKitSlot(String kit){
        return switch(kit){
            case "vanilla"->10; case "sword"->11; case "axe"->12; case "uhc"->13;
            case "pot"->14; case "neth"->15; case "smp"->16;
            case "mace"->19; case "team"->20; case "flash"->23;
            case "spearmace"->24; case "cart"->25; case "spear"->20; case LegacyKits.CLASSIC->31;
            case PIT->30; case DRAFT->32;
            default->throw new IllegalArgumentException("请选择有效的装备套装。");
        };
    }
    private boolean currentSplit(Player p,PartySplit draft){
        check(p);
        var ids=plugin.parties.group(p.getUniqueId());
        if(draft.roster().equals(ids)&&ids.getFirst().equals(p.getUniqueId()))return true;
        party(p,false);
        plugin.text.send(p,"request-team-changed");
        return false;
    }
    private void split(Player p,Choice choice,PartySplit draft,Consumer<Choice> previous){
        if(!currentSplit(p,draft))return;
        Menus.require(p,"arena.create");
        Menus.require(p,MatchFlow.permission(choice.kit));
        var vars=new HashMap<String,Object>();
        vars.put("kit",modeSummary(choice));vars.put("red",draft.size(0));vars.put("blue",draft.size(1));
        vars.putAll(healthValues(choice));
        vars.put("players",draft.roster().size());
        var page=ui.page(p,54,draft.ffa()?"arena-team-ffa":"arena-team-split",vars);
        page.studioId="arena-team-split";
        page.mapName=mapName(choice.map);
        page.mapSize=choice.pit==null?mapSize(choice.kit,choice.map,true):choice.pit.label();
        button(page,4,draft.ffa()?"ffa-info":"split-info",vars,e->{
            if(healthToggle(e)&&!HealthRules.locked(plugin,choice.kit))
                split(p,choice.healthDisplay(!HealthRules.enabled(plugin,choice.kit,choice.healthDisplayOverride)),draft,previous);
        });
        if(!PIT.equals(choice.kit))
            button(page,40,draft.ffa()?"split-teams":"split-ffa",vars,e->split(p,choice,draft.toggleFfa(),previous));
        if(DRAFT.equals(choice.kit))
            poolButton(page,48,p,choice,next->split(p,next,draft,previous));
        if(!draft.ffa()){
            button(page,9,"split-red",vars,null);
            button(page,27,"split-blue",vars,null);
        }
        int red=10,blue=28;
        for(UUID id:draft.roster()){
            Player member=Bukkit.getPlayer(id);
            if(member==null||!member.isOnline())throw new IllegalArgumentException(plugin.text.message("request-team-changed"));
            if(draft.ffa()){
                int side=draft.side(id);
                ui.putPlayerHead(page,9+side,member,head(Room.color(side)+Nicknames.name(member)),null);
                continue;
            }
            boolean left=draft.side(id)==0;
            int slot=left?red++:blue++;
            ui.putPlayerHead(page,slot,member,head((left?"&c":"&9")+Nicknames.name(member),
                    get(left?"split.to-blue":"split.to-red")),e->split(p,choice,draft.move(id),previous));
        }
        plugin.pvpMenu.entry(page,p,choice.kit,choice.pvp(),rules->split(p,choice.pvp(rules),draft,previous));
        roundSelector(page,p,choice,next->split(p,next,draft,previous));
        back(page,p,45,()->previous.accept(choice));
        if(!draft.ffa())button(page,49,"split-random",vars,e->split(p,choice,draft.randomize(),previous));
        mapButton(page,p,52,choice,true,next->split(p,next,draft,previous));
        button(page,53,draft.ffa()?"ffa-start":draft.ready()?"split-start":"split-empty",vars,draft.ready()?e->{
            if(currentSplit(p,draft))plugin.flow.teamBattle(p,choice.kit,draft,choice.pvp(),choice.healthDisplayOverride,choice.map,choice.wins,choice.pool,choice.pit);
        }:null);
        ui.show(p,page);
    }
    static String dimensions(org.bukkit.configuration.ConfigurationSection bounds,String fallback){
        if(bounds==null)return fallback;
        if("rectangle".equals(bounds.getString("shape"))){
            double width=2*bounds.getDouble("radius-x"),depth=2*bounds.getDouble("radius-z");
            if(!Double.isFinite(width)||width<=0||!Double.isFinite(depth)||depth<=0)return fallback;
            return span(width)+" × "+span(depth);
        }
        if(!bounds.isSet("radius"))return fallback;
        double size=2*bounds.getDouble("radius")+(bounds.getBoolean("block-edge")&&!"square".equals(bounds.getString("shape"))?1:0);
        if(!Double.isFinite(size)||size<=0)return fallback;
        String span=span(size);
        return "square".equals(bounds.getString("shape"))?span+" × "+span:"直径 "+span+" 格";
    }
    private static String span(double size){return java.math.BigDecimal.valueOf(size).stripTrailingZeros().toPlainString();}
    private String mapSize(String kit,String selected,boolean teamFight){
        if(kit.isEmpty())return get("unselected");
        String fallback=shape(kit,teamFight);
        if(!selected.isEmpty()){
            var world=OverworldMap.parse(selected);
            if(world!=null)return world.size()+" × "+world.size();
            return dimensions(plugin.getConfig().getConfigurationSection("duels.boundaries."+selected),fallback);
        }
        var pool=plugin.flow.maps(kit,teamFight);
        var sizes=pool.stream().map(id->dimensions(plugin.getConfig().getConfigurationSection("duels.boundaries."+id),fallback))
                .distinct().limit(2).toList();
        if(sizes.size()==1)return sizes.getFirst();
        return !pool.isEmpty()&&pool.stream().allMatch(Games::newCourt)?get("mixed-map-shape"):fallback;
    }
    private String shape(String kit,boolean teamFight){
        return teamFight&&MatchFlow.large(kit)!=Games.LargeMode.CRYSTAL?get("team-map-shape"):shape(kit);
    }
    private String shape(String kit){return switch(plugin.flow.group(kit)){case "vanilla"->"128 × 128 · 可挖 90 层";case "mace"->"128 × 128 · 重锤大图";case BedWars.KIT->get("bedwars-map-shape");default->get("mixed-map-shape");};}
    int mapCount(){return atlas().size();}
    private List<String> atlas(){
        var all=new LinkedHashSet<String>();
        for(String kit:List.of("sword","mace","vanilla",BedWars.KIT))all.addAll(plugin.flow.maps(kit));
        return List.copyOf(all);
    }
    private void mapButton(Menus.Page page,Player p,int slot,Choice c,boolean team,Consumer<Choice> result){
        if(PIT.equals(c.kit)){
            // The published Studio draft binds a generic map model and preview text to #29.
            // This control opens dimensions instead of an atlas.
            page.plainKitSlots=Set.of(slot);
            button(page,slot,"pit-map",Map.of("size",c.pit.label(),"outer",c.pit.outerLabel()),
                    e->pitEditor(p,c.pit,false,next->result.accept(c.pit(next))));
            return;
        }
        if(!c.map.isEmpty()&&OverworldMap.parse(c.map)==null)page.mapIds.put(slot,c.map);
        button(page,slot,"map-select",Map.of("map",mapName(c.map),"size",mapSize(c.kit,c.map,team)),
                e->mapCategories(p,c,result));
    }
    void adminPit(Player p,Runnable back){
        Menus.require(p,"arena.admin");
        PitMap before=PitMap.defaults(plugin.getConfig());
        pitEditor(p,before,true,next->{
            Menus.require(p,"arena.admin");
            if(!before.equals(next)){
                // Read a fresh document so unrelated configuration edits are preserved.
                var disk=plugin.files.read("config.yml");
                if(!before.equals(PitMap.defaults(disk))||!before.equals(PitMap.defaults(plugin.getConfig())))
                    throw new IllegalArgumentException(get("pit-size-changed"));
                PitMap.read(disk,next.x(),next.y(),next.z());
                PitMap.read(plugin.getConfig(),next.x(),next.y(),next.z());
                writePit(disk,next);
                plugin.files.save("config.yml",disk);
                writePit(plugin.getConfig(),next);
            }
            back.run();
        });
    }
    static void writePit(ConfigurationSection config,PitMap value){
        config.set("kakeng.x",value.x());
        config.set("kakeng.y",value.y());
        config.set("kakeng.z",value.z());
    }
    static PitMap adjustPit(ConfigurationSection config,PitMap value,String axis,boolean right,boolean shift){
        int step=(right?-1:1)*(shift?10:1);
        return switch(axis){
            case "x"->PitMap.read(config,value.x()+step,value.y(),value.z());
            case "y"->PitMap.read(config,value.x(),value.y()+step,value.z());
            case "z"->PitMap.read(config,value.x(),value.y(),value.z()+step);
            default->throw new IllegalArgumentException("未知的卡坑地图方向。");
        };
    }
    private void pitEditor(Player player,PitMap value,boolean admin,Consumer<PitMap> done){
        if(admin)Menus.require(player,"arena.admin");
        else {check(player);Menus.require(player,MatchFlow.permission(PIT));}
        var cfg=plugin.getConfig();
        var page=ui.page(player,27,admin?"arena-pit-defaults":"arena-pit-size",Map.of());
        var layout=Objects.requireNonNull(plugin.files.menus.getConfigurationSection("arena.pit-size-slots"));
        button(page,layout.getInt("info"),"pit-info",Map.of("size",value.label(),"outer",value.outerLabel(),
                "scope",get(admin?"pit-size-global":"pit-size-private")),null);
        for(String axis:List.of("x","y","z")){
            int current=switch(axis){case "x"->value.x();case "y"->value.y();default->value.z();};
            int min=cfg.getInt("kakeng.limits.min-"+axis,axis.equals("y")?8:16);
            int max=cfg.getInt("kakeng.limits.max-"+axis,axis.equals("y")?192:160);
            button(page,layout.getInt(axis),"pit-"+axis,Map.of("value",current,"min",min,"max",max),e->{
                if(!e.isLeftClick()&&!e.isRightClick())return;
                PitMap adjusted=adjustPit(plugin.getConfig(),value,axis,e.isRightClick(),e.isShiftClick());
                pitEditor(player,adjusted,admin,done);
            });
        }
        var reset=admin?PitMap.defaults(null):PitMap.defaults(cfg);
        button(page,layout.getInt("reset"),"pit-reset",Map.of("size",reset.label()),
                e->pitEditor(player,PitMap.read(plugin.getConfig(),reset.x(),reset.y(),reset.z()),admin,done));
        back(page,player,layout.getInt("back"),()->done.accept(PitMap.read(plugin.getConfig(),value.x(),value.y(),value.z())));
        ui.show(player,page);
    }
    private void mapCategories(Player p,Choice c,Consumer<Choice> result){
        check(p);
        Menus.require(p,MatchFlow.permission(c.kit));
        if(BedWars.kit(c.kit)){mapTemplates(p,c,"large",0,result);return;}
        var page=ui.page(p,27,"arena-map-categories",Map.of());
        for(String category:List.of("small","medium","large")){
            int slot=switch(category){case "small"->10;case "medium"->11;default->12;};
            int count=plugin.flow.selectableMaps(c.kit,category,c.mode==2||c.monsters()).size();
            button(page,slot,"map-"+category,Map.of("count",count),e->mapTemplates(p,c,category,0,result));
        }
        if(!DRAFT.equals(c.kit))button(page,14,"map-overworld",Map.of(),e->mapOverworld(p,c,result));
        button(page,26,"random",Map.of(),e->result.accept(c.map("")));
        back(page,p,22,()->result.accept(c));
        ui.show(p,page);
    }
    private void mapTemplates(Player p,Choice c,String category,int index,Consumer<Choice> result){
        var selected=OverworldMap.parse(c.map);
        mapTemplates(p,c,category,index,result,selected!=null&&selected.flat()?selected:OverworldMap.floor("plains"));
    }
    private void mapTemplates(Player p,Choice c,String category,int index,Consumer<Choice> result,OverworldMap floor){
        check(p);
        List<String> ids=new ArrayList<>(plugin.flow.selectableMaps(c.kit,category,c.mode==2||c.monsters()));
        // Count both finishes as one selectable map. Never attach a saved-world preview to it.
        boolean bedWars=BedWars.kit(c.kit);
        if(category.equals("large")&&!bedWars&&!DRAFT.equals(c.kit))ids.add(floor.id());
        var page=ui.page(p,54,"arena-maps",Map.of("count",ids.size()));
        page.studioId="arena-maps-"+(category.equals("small")?"round":category);
        int n=Menus.validPage(index,ids.size()),slot=0;
        for(String id:Menus.pageItems(ids,n)){
            boolean selected=id.equals(c.map);
            if(id.equals(floor.id())){
                String path="arena.buttons.map-floor";
                var model=Material.matchMaterial(plugin.files.menus.getString(path+".icons."+floor.biomeKey(),""));
                if(model==null||!model.isItem()||model.isAir())model=ArenaLandGenerator.surface(floor.biomeKey());
                var item=ui.item(model,get("buttons.map-floor.name"),plugin.files.menus.getStringList(path+".lore"),
                        Map.of("surface",floor.surfaceTitle(),"size",floor.size(),"depth",OverworldMap.DIG_DEPTH));
                if(selected)item.editMeta(meta->meta.setEnchantmentGlintOverride(true));
                ui.put(page,slot++,item,e->{
                    check(p);
                    Menus.require(p,MatchFlow.permission(c.kit));
                    if(!e.isLeftClick()&&!e.isRightClick())return;
                    if(e.isShiftClick())result.accept(c.map(id));
                    else mapTemplates(p,c,category,n,result,floor.cycleFloor(e.isRightClick()));
                });
                continue;
            }
            Material theme=Material.matchMaterial(plugin.files.menus.getString("party-ui.map-icons."+id,"MAP"));
            ItemStack map=icon(theme==null||!theme.isItem()?Material.MAP:theme,
                    (selected?"&a✔ ":"&b")+mapName(id),"&7"+mapSize(c.kit,id,false),"&e点击选用此地图");
            if(selected)map.editMeta(meta->meta.setEnchantmentGlintOverride(true));
            page.mapIds.put(slot,id);
            ui.put(page,slot++,map,e->{
                if(!plugin.flow.selectableMaps(c.kit,category,c.mode==2||c.monsters()).contains(id))
                    throw new IllegalArgumentException("这张地图已下架。");
                Menus.require(p,MatchFlow.permission(c.kit));
                result.accept(c.map(id));
            });
        }
        if(bedWars)button(page,51,"random",Map.of(),e->result.accept(c.map("")));
        ui.paging(page,p,n,ids.size(),v->mapTemplates(p,c,category,v,result,floor),
                ()->{if(bedWars)result.accept(c);else mapCategories(p,c,result);});
        ui.show(p,page);
    }
    private void mapOverworld(Player p,Choice c,Consumer<Choice> result){
        check(p);
        var page=ui.page(p,27,"arena-map-overworld",Map.of());
        var sizes=OverworldMap.sizes(p);
        int slot=13-(sizes.size()-1);
        var selected=OverworldMap.parse(c.map);
        for(int size:sizes){
            button(page,slot,"map-world-size",Map.of("size",size),e->mapBiomes(p,c,size,result));
            if(selected!=null&&!selected.flat()&&selected.size()==size)page.inventory.getItem(slot).editMeta(meta->meta.setEnchantmentGlintOverride(true));
            slot+=2;
        }
        back(page,p,22,()->mapCategories(p,c,result));
        ui.show(p,page);
    }
    private void mapBiomes(Player p,Choice c,int size,Consumer<Choice> result){
        check(p);
        if(!OverworldMap.sizes(p).contains(size))throw new IllegalArgumentException("你没有权限使用这个地图尺寸。");
        List<String> biomes=OverworldMap.biomes();
        var page=ui.page(p,27,"arena-map-biomes",Map.of("size",size,"count",biomes.size()));
        int slot=10;
        for(String biome:biomes){
            var world=new OverworldMap(size,biome);
            var model=Material.matchMaterial(plugin.files.menus.getString("arena.buttons.map-biome.icons."+biome,""));
            if(model==null||!model.isItem()||model.isAir())model=ArenaLandGenerator.icon(biome);
            ItemStack item=ui.item(model,get("buttons.map-biome.name"),plugin.files.menus.getStringList("arena.buttons.map-biome.lore"),
                    Map.of("biome",OverworldMap.biomeTitle(biome),"size",size));
            if(world.id().equals(c.map))item.editMeta(meta->meta.setEnchantmentGlintOverride(true));
            ui.put(page,slot,item,e->{
                check(p);
                if(!world.allowed(p))throw new IllegalArgumentException("当前无法使用此主世界地图。");
                result.accept(c.map(world.id()));
            });
            slot+=2;
        }
        back(page,p,22,()->mapOverworld(p,c,result));
        ui.show(p,page);
    }
    private void maps(Player p,Choice c,int index){maps(p,c,index,()->home(p));}
    private void maps(Player p,Choice c,int index,Runnable back){
        if(c!=null){mapCategories(p,c,next->settings(p,next));return;}
        List<String> ids=atlas();
        var page=ui.page(p,54,"arena-atlas",Map.of("count",ids.size()));
        int n=Menus.validPage(index,ids.size()),slot=0;
        for(String id:Menus.pageItems(ids,n)){
            String kit=BedWars.island(id)?BedWars.KIT:id.startsWith("c")?"vanilla":id.startsWith("m")?"mace":"sword";
            Material theme=Material.matchMaterial(plugin.files.menus.getString("party-ui.map-icons."+id,"MAP"));
            ItemStack map=icon(theme==null||!theme.isItem()?Material.MAP:theme,
                    "&b"+mapName(id),"&7"+mapSize(kit,id,false),"&7地图预览");
            page.mapIds.put(slot,id);
            ui.put(page,slot++,map,null);
        }
        page.reopen=()->maps(p,null,n,back);
        ui.paging(page,p,n,ids.size(),v->maps(p,null,v,back),back);
        ui.show(p,page);
    }
    void adminMaps(Player p,int index){
        Menus.require(p,"arena.admin");
        if(plugin.games.room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId())||p.isDead())
            throw new IllegalArgumentException(plugin.text.message("map-admin-lobby"));
        var ids=List.copyOf(plugin.maps.names());
        var page=ui.page(p,54,"admin-maps",Map.of("count",ids.size()));
        var cfg=Objects.requireNonNull(plugin.files.menus.getConfigurationSection("admin-maps"));
        int current=Menus.validPage(index,ids.size()),slot=0;
        for(String id:Menus.pageItems(ids,current)){
            var theme=Material.matchMaterial(plugin.files.menus.getString("party-ui.map-icons."+id,"MAP"));
            var bounds=plugin.getConfig().getConfigurationSection("duels.boundaries."+id);
            String size=dimensions(bounds,cfg.getString("unknown-size",""));
            var values=Map.of("map",mapName(id),"id",id,"size",size,
                    "state",cfg.getString(plugin.maps.published(id)?"published":"draft",""));
            var icon=ui.item(theme==null||!theme.isItem()?Material.MAP:theme,cfg.getString("name",""),cfg.getStringList("lore"),values);
            page.mapIds.put(slot,id);
            ui.put(page,slot++,icon,e->{
                Menus.require(p,"arena.admin");
                if(p.isDead())throw new IllegalArgumentException(plugin.text.message("map-admin-lobby"));
                if(!plugin.maps.names().contains(id))throw new IllegalArgumentException(plugin.text.message("map-admin-missing"));
                p.closeInventory();
                plugin.maps.edit(p,id);
            });
        }
        ui.paging(page,p,current,ids.size(),next->adminMaps(p,next),()->home(p));
        ui.show(p,page);
    }
    void rejectIncoming(Player p){
        for(Invitation req:pending.list(p.getUniqueId()))if(req.type==Request.DUEL&&req.recipients.contains(p.getUniqueId()))
            finish(req,"flow-declined",p.getUniqueId());
    }
    private void requireDuel(Player target){
        if(!plugin.settings.accepts(target))throw new IllegalArgumentException(plugin.text.message("duel-private"));
    }
    private boolean eligible(Player p,Player t){
        return availablePlayer(p,t)&&!pending.containsKey(t.getUniqueId());
    }
    private boolean availablePlayer(Player p,Player t){
        return t!=null&&t.isOnline()&&!t.isDead()&&!t.equals(p)&&p.canSee(t)&&t.canSee(p)&&t.hasPermission("arena.use")
            &&!plugin.games.participating(t)&&!plugin.maps.editors.containsKey(t.getUniqueId());
    }
    private void players(Player p,Choice c,int index){
        var list=Bukkit.getOnlinePlayers().stream().filter(t->eligible(p,t)&&plugin.settings.accepts(t)&&plugin.parties.group(t.getUniqueId()).size()==1)
            .sorted(Comparator.comparing((Player player)->Nicknames.name(player),String.CASE_INSENSITIVE_ORDER)).toList();
        var page=ui.page(p,54,"arena-players",Map.of("title","选择对手"));
        int n=Menus.validPage(index,list.size()),i=0;
        for(Player t:Menus.pageItems(list,n))ui.putPlayerHead(page,i++,t,head("&b"+Nicknames.name(t),"&e点击选为对手"),e->pick(p,t,c));
        button(page,47,"lookup",Map.of(),e->plugin.input.ask(p,"玩家名",name->pick(p,Nicknames.find(name),c),()->players(p,c,n)));
        ui.paging(page,p,n,list.size(),v->players(p,c,v),()->settings(p,c));ui.show(p,page);
    }
    private void pick(Player p,Player t,Choice c){
        if(!eligible(p,t))throw new IllegalArgumentException("没有找到可邀请的在线玩家。");
        requireDuel(t);
        settings(p,c.target(t.getUniqueId()));
    }
    private void go(Player p,Choice c){
        check(p);Menus.require(p,"arena.create");Menus.require(p,MatchFlow.permission(c.kit));
        if(c.mode==2||c.monsters())requirePartyLeader(p);
        if(c.mode==1){
            if(c.target==null){players(p,c,0);return;}
            Player t=Bukkit.getPlayer(c.target);
            if(!eligible(p,t))throw new IllegalArgumentException("对手不在线或已进入其他对局。");
            send(p,t,c,Request.DUEL);
        }else plugin.flow.start(p,c.mode,c.kit,c.map,null,false,c.pvp(),c.healthDisplayOverride);
    }
    private void send(Player p,Player t,Choice c,Request type){
        check(p);
        if(!eligible(p,t)||!canSend(p,type,c))throw new IllegalArgumentException(plugin.text.message("request-busy"));
        if(inEditor(p)||inEditor(t))throw new IllegalArgumentException(plugin.text.message(type==Request.DUEL?"duel-editing":"request-editing"));
        if(type==Request.PARTY)plugin.parties.validateInvite(p,t,c!=null);
        if(type==Request.READY&&!plugin.parties.online(p).equals(List.of(p,t)))
            throw new IllegalArgumentException(plugin.text.message("request-team-changed"));
        if(type==Request.DUEL){
            requireDuel(t);
            if(plugin.parties.group(p.getUniqueId()).size()!=1||plugin.parties.group(t.getUniqueId()).size()!=1)
                throw new IllegalArgumentException("请先离开当前小队。");
            if(!t.hasPermission(MatchFlow.permission(c.kit)))throw new IllegalArgumentException(plugin.text.message("duel-unavailable"));
            plugin.flow.validateMapChoice(p,c.kit,c.map,false);
            plugin.loadouts.base(c.kit);
        }
        plugin.flow.clear(p);
        if(type==Request.PARTY&&!plugin.parties.exists(p.getUniqueId()))plugin.parties.create(p);
        // Freeze the exact rule both participants will see, even if the config reloads while they decide.
        publish(p,List.of(t),type==Request.DUEL?c.wins(c.effectiveWins(plugin)):c,type,null);
    }
    private boolean canSend(Player p,Request type,Choice choice){
        // Independent party/room invites can fan out. A challenge or team ready check is exclusive.
        for(var other:pending.list(p.getUniqueId())){
            if(!p.getUniqueId().equals(other.from)||other.type!=type)return false;
            if(type!=Request.ROOM&&(type!=Request.PARTY||choice!=null||other.choice!=null))return false;
        }
        return true;
    }
    void inviteParty(Player sender,Player target){send(sender,target,null,Request.PARTY);}
    private boolean canInviteParty(Player player){
        UUID id=player.getUniqueId();
        return !plugin.games.participating(player)&&!plugin.maps.editors.containsKey(id)&&!inEditor(player)
                &&plugin.parties.canInvite(id)&&!plugin.parties.full(id)&&canSend(player,Request.PARTY,null);
    }
    List<String> partyActions(Player p){
        UUID id=p.getUniqueId();
        var actions=new ArrayList<>(List.of("help"));
        if(plugin.parties.exists(id))actions.addAll(List.of("list","chat"));
        if(!plugin.games.participating(p)){
            if(plugin.parties.exists(id))actions.add("leave");
            else actions.add("create");
            if(canInviteParty(p))actions.add("invite");
            for(String operation:List.of("promote","demote","kick"))
                if(!partyTargets(p,operation).isEmpty())actions.add(operation);
        }
        actions.addAll(replies(p,Request.PARTY,null));
        return actions;
    }
    List<String> partyTargets(Player p,String action){
        UUID id=p.getUniqueId();
        if(action.equals("invite")){
            if(!canInviteParty(p))return List.of();
            return Bukkit.getOnlinePlayers().stream().filter(t->eligible(p,t)&&!inEditor(t)&&plugin.parties.group(t.getUniqueId()).size()==1)
                    .map(Nicknames::name).toList();
        }
        if(!Set.of("promote","demote","kick").contains(action))return replies(p,Request.PARTY,action);
        if(plugin.games.participating(p)||plugin.maps.editors.containsKey(id))return List.of();
        var groups=plugin.parties;
        return groups.group(id).stream().filter(target->switch(action){
            case "promote" -> groups.canAssign(id,target)&&groups.role(target)==Parties.Role.MEMBER;
            case "demote" -> groups.canAssign(id,target)&&groups.role(target)==Parties.Role.ADMIN;
            case "kick" -> groups.canKick(id,target);
            default -> false;
        }).map(Bukkit::getPlayer).filter(t->t!=null&&p.canSee(t)).map(Nicknames::name).toList();
    }
    void inviteRoom(Player sender,Player target,Room room){
        plugin.games.host(sender,room);
        if(!eligible(sender,target)||!canSend(sender,Request.ROOM,null))throw new IllegalArgumentException(plugin.text.message("request-busy"));
        var players=new ArrayList<Player>();
        for(UUID id:plugin.parties.group(target.getUniqueId())){
            Player member=Bukkit.getPlayer(id);
            if(!eligible(sender,member))throw new IllegalArgumentException(plugin.text.message("request-busy"));
            if(inEditor(member)||inEditor(sender))throw new IllegalArgumentException(plugin.text.message("request-editing"));
            players.add(member);
        }
        publish(sender,players,null,Request.ROOM,room);
    }
    private void publish(Player sender,List<Player> recipients,Choice c,Request type,Room room){
        var ids=recipients.stream().map(Player::getUniqueId).toList();
        Invitation req=new Invitation(sender.getUniqueId(),ids,c,type,System.currentTimeMillis()+30000,UUID.randomUUID(),room);
        pending.add(req);
        Bukkit.getScheduler().runTaskLater(plugin,()->finish(req,"flow-expired"),600L);
        if(sender.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page page){
            if((req.partyInvite()||page.duoBack!=null&&type==Request.PARTY)&&page.kind.equals("party-players"))partyPlayers(sender,page.pageIndex,page.duoBack,page.partyBack);
            else sender.closeInventory();
        }
        chatInvitation(sender,req);
        for(var recipient:recipients){
            chatInvitation(recipient,req);
            plugin.audio.play(recipient,"invite");
        }
    }
    void requests(Player p){
        var entries=pending.list(p.getUniqueId());
        if(entries.isEmpty())throw new IllegalArgumentException(plugin.text.message("request-empty"));
        for(var req:entries){
            if(req.expired(System.currentTimeMillis()))finish(req,"flow-expired");
            else chatInvitation(p,req);
        }
    }
    private Component reply(String key,String action,Invitation req){
        return plugin.text.parse(plugin.text.message(key)).clickEvent(ClickEvent.runCommand(req.command(action)));
    }
    private void chatInvitation(Player viewer,Invitation req){
        boolean receiving=!req.from.equals(viewer.getUniqueId());
        Player other=Bukkit.getPlayer(receiving?req.from:req.to());
        if(other==null){finish(req,"flow-withdraw");return;}
        Choice c=req.choice;
        String key=switch(req.type){
            case DUEL->"duel";case PARTY->"party";case READY->"ready";case ROOM->"room";
        }+(receiving?"-received":"-sent");
        var values=new HashMap<String,Object>();
        values.put("player",Nicknames.name(other));
        values.put("seconds",Math.max(1,(req.expires-System.currentTimeMillis()+999)/1000));
        if(req.type==Request.ROOM){
            values.put("room",req.room.id);
            values.put("count",req.recipients.size());
        }else if(c!=null){
            values.put("mode",title(c.mode));
            values.put("kit",label(c.kit));
            values.put("map",mapName(c.map));
            if(req.type==Request.DUEL)values.put("rounds",plugin.text.fill(plugin.text.message("duel-rounds"),Map.of("wins",c.wins)));
            values.put("gear",plugin.text.message(c.free?"duel-free":"duel-standard"));
            values.put("splash",plugin.text.message(c.splash()?"duel-splash-on":"duel-splash-off"));
            boolean bounce=c.bounce()!=null?c.bounce():plugin.getConfig().getBoolean("duels.barrier.pearl-bounce",true);
            values.put("bounce",plugin.text.message(bounce?"duel-bounce-on":"duel-bounce-off"));
        }
        Component line=plugin.text.formatted(viewer,key,values);
        if(req.type==Request.DUEL)for(String option:List.of("rounds","splash","bounce"))
            if(!plugin.text.message(key).contains("{"+option+"}"))
                line=line.append(plugin.text.parse(values.get(option)+" "));
        if(req.type==Request.DUEL){
            if(DRAFT.equals(c.kit))line=line.append(plugin.text.render(plugin.text.message("duel-rogue-pool"),Map.of("pool",c.pool.label())));
            if(PIT.equals(c.kit))line=line.append(plugin.text.render(plugin.text.message("duel-pit-size"),Map.of("size",c.pit.label())));
            line=line.append(PvpInvitation.details(plugin,c.kit(),c.pvp())).append(Component.space());
        }
        if(receiving){
            if(!pending.approved(req,viewer.getUniqueId()))line=line.append(reply("duel-accept","accept",req)).append(Component.space());
            else line=line.append(plugin.text.parse(plugin.text.message("room-voted")));
            line=line.append(reply("duel-deny","deny",req));
        }else line=line.append(reply("duel-cancel","cancel",req));
        viewer.sendMessage(line);
    }
    private static boolean response(String action){
        return Set.of("accept","deny","decline","cancel").contains(action);
    }
    void respond(Player p,String action,String token,Request expected){
        String verb=action.toLowerCase(Locale.ROOT);
        Invitation selected=null;
        for(var req:pending.list(p.getUniqueId())){
            if(expected!=null&&expected!=req.type)continue;
            Player other=Bukkit.getPlayer(p.getUniqueId().equals(req.from)?req.to():req.from);
            if(!req.accepts(p.getUniqueId(),verb,token,other==null?null:Nicknames.name(other)))continue;
            if(selected!=null)throw new IllegalArgumentException(plugin.text.message("request-ambiguous"));
            selected=req;
        }
        if(selected==null)throw new IllegalArgumentException(plugin.text.message(expected==Request.DUEL?"duel-invalid":"request-invalid"));
        if(selected.expired(System.currentTimeMillis())){finish(selected,"flow-expired");return;}
        if(verb.equals("accept"))accept(p,selected);
        else finish(selected,verb.equals("cancel")?"flow-withdraw":"flow-declined",p.getUniqueId());
    }
    List<String> replies(Player p,Request kind,String action){
        var options=new LinkedHashSet<String>();
        long now=System.currentTimeMillis();
        for(var req:pending.list(p.getUniqueId())){
            if(req.expired(now)||kind!=null&&req.type!=kind)continue;
            boolean sending=req.from.equals(p.getUniqueId());
            if(action==null)options.addAll(sending?List.of("cancel"):List.of("accept","deny"));
            else if(req.accepts(p.getUniqueId(),action,null,null)){
                Player other=Bukkit.getPlayer(sending?req.to():req.from);
                if(other!=null&&p.canSee(other))options.add(Nicknames.name(other));
            }
        }
        return List.copyOf(options);
    }
    List<String> duelCompletions(Player p,String[] args){
        if(args.length==3&&p.hasPermission("arena.create")&&!invited(p)){
            String kit=args[1].toLowerCase(Locale.ROOT);
            if(ROGUE.equals(kit)||Loadouts.fixedMatch(kit))return List.of();
            if((Loadouts.playableKey(kit)||kit.equals("crystal"))&&allowed(p,1,kit))
                return List.of("1","2","3","5").stream().filter(n->n.startsWith(args[2])).toList();
        }
        if(args.length==0||args.length>2)return List.of();
        var entries=new ArrayList<String>();
        Invitation req=pending.get(p.getUniqueId());
        if(req!=null&&req.type==Request.DUEL){
            entries.addAll(replies(p,Request.DUEL,args.length==1?null:args[0].toLowerCase(Locale.ROOT)));
        }else if(req==null&&p.hasPermission("arena.create")){
            if(args.length==1)for(Player t:Bukkit.getOnlinePlayers()){if(eligible(p,t)&&plugin.settings.accepts(t))entries.add(Nicknames.name(t));}
            else {
                entries.add("settings");
                var kits=new LinkedHashSet<>(SOLO);
                kits.addAll(plugin.loadouts.playableKits());
                for(String k:kits)if(Loadouts.playableKey(k)&&allowed(p,1,k)){
                    if(DRAFT.equals(k)){entries.add(ROGUE);entries.add(k);}
                    else if(k.equals("flash"))for(String id:plugin.flash.loadouts())entries.add(Loadouts.flashKey(id));
                    else if(k.equals(LegacyKits.CLASSIC))entries.addAll(List.of("1.8","legacy","legacy-classic",LegacyKits.UHC,LegacyKits.POT,BedWars.LEGACY,BedWars.LEGACY_ITEMS));
                    else entries.add(k);
                }
            }
        }
        String prefix=args[args.length-1].toLowerCase(Locale.ROOT);
        return entries.stream().filter(a->a.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
    }
    static boolean responseCommand(String action,String token,boolean pending,boolean namedPlayer){
        if(!response(action))return false;
        if(pending||!namedPlayer)return true;
        if(token==null)return false;
        // Never feed an old chat UUID to MatchFlow.key, even if a player is called "accept".
        String kit=token.toLowerCase(Locale.ROOT);
        return !ROGUE.equals(kit)&&!SOLO.contains(kit)&&!LegacyKits.contains(LegacyKits.normalize(kit))&&!Loadouts.flash(kit)&&!kit.equals("crystal")&&!kit.equals("settings");
    }
    void duelCommand(Player p,String[] args){
        if(args.length>3)throw new IllegalArgumentException(plugin.text.message("duel-usage"));
        if(args.length==0){if(invited(p))requests(p);else enter(p,1,null);return;}
        String action=args[0].toLowerCase(Locale.ROOT);
        String token=args.length>=2?args[1]:null;
        Player target=Nicknames.find(args[0]);
        if(responseCommand(action,token,invited(p),target!=null)){
            if(args.length>2)throw new IllegalArgumentException(plugin.text.message("duel-usage"));
            respond(p,action,token,Request.DUEL);
            return;
        }
        check(p);
        Menus.require(p,"arena.create");
        if(!eligible(p,target))throw new IllegalArgumentException(plugin.text.message("duel-unavailable"));
        requireDuel(target);
        if(args.length==3&&args[1].equalsIgnoreCase("settings"))
            throw new IllegalArgumentException(plugin.text.message("duel-usage"));
        int wins=args.length==3?parseWins(args[2]):0;
        if(args.length==3&&wins==0)throw new IllegalArgumentException(plugin.text.message("duel-rounds-invalid"));
        boolean rogue=args.length>=2&&ROGUE.equalsIgnoreCase(args[1]);
        String kit=rogue?DRAFT:duelCommandKit(args);
        if(!kit.isEmpty()&&!Loadouts.playableKey(kit))throw new IllegalArgumentException(plugin.text.message("duel-usage"));
        if(!kit.isEmpty())Menus.require(p,MatchFlow.permission(kit));
        // Group names open their sub-Kit picker. No command path publishes an invitation.
        boolean group=rogue||kit.equals("flash")||args.length>=2&&LegacyKits.picker(args[1]);
        var draft=duelDraft(target.getUniqueId(),group?"":kit,wins,
                plugin.getConfig().getBoolean("duels.barrier.pearl-bounce",true),PvpRules.forKit(plugin,group?"":kit));
        if(group)groupOptions(p,draft,false,()->settings(p,draft),rogue?ROGUE:kit);
        else settings(p,withPitDefaults(draft));
    }
    static Choice duelDraft(UUID target,String kit,int wins,boolean bounce,PvpRules rules){
        return new Choice(1,kit,"",target,false,true,bounce,false).wins(wins).pvp(rules);
    }
    void withdrawMatchInvitations(Set<UUID> participants){
        long now=System.currentTimeMillis();
        for(UUID id:participants)
            for(var req:pending.list(id))finish(req,req.expired(now)?"flow-expired":"flow-withdraw");
    }
    private void finish(Invitation req,String key){finish(req,key,null);}
    private void finish(Invitation req,String key,UUID actor){
        if(!pending.remove(req))return;
        var participants=new ArrayList<>(req.recipients);
        participants.add(req.from);
        for(UUID id:participants){
            Player p=Bukkit.getPlayer(id);
            if(p==null)continue;
            String message=id.equals(actor)&&key.equals("flow-declined")?
                    (req.type==Request.DUEL?"duel-denied":"request-denied"):key;
            if(key.equals("flow-expired")){
                String name=Nicknames.name(req.counterpart(id));
                plugin.text.send(p,id.equals(req.from)?"flow-expired-sent":message,Map.of("player",Objects.requireNonNullElse(name,"对方")));
            }else plugin.text.send(p,message);
        }
        refreshPartyView(req);
    }
    private void refreshPartyView(Invitation req){
        if(req.partyInvite())refreshPartyViews(List.of(req.from),null,false,null);
    }
    void refreshPartyViews(List<UUID> ids,UUID disconnecting,boolean rosterChanged,UUID keepSetup){
        if(!plugin.isEnabled())return;
        // Refresh only a page still open after the click or command.
        Bukkit.getScheduler().runTask(plugin,()->{
            for(UUID id:ids){
                if(id.equals(disconnecting))continue;
                Player p=Bukkit.getPlayer(id);
                if(p==null||!p.isOnline()||p.isDead()||!p.hasPermission("arena.use")||plugin.games.participating(p)
                        ||plugin.maps.editors.containsKey(id))continue;
                if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page page
                        &&page.owner.equals(id)&&!page.pending){
                    if(page.kind.equals("party-players"))partyPlayers(p,page.pageIndex,page.duoBack,page.partyBack);
                    else if(rosterChanged&&page.partyBack!=null&&plugin.parties.leader(id))page.partyBack.run();
                    else if(page.kind.equals("arena-party")&&page.reopen!=null)page.reopen.run();
                    else if(page.kind.equals("arena-party")||rosterChanged&&!id.equals(keepSetup)&&partySetup(page))
                        party(p,false);
                }
            }
        });
    }
    private boolean partySetup(Menus.Page page){
        return Set.of("arena-settings-team","arena-settings-monsters","arena-team-split","arena-team-kits",
                "arena-flash-monsters","arena-monster-gear","arena-monster-items").contains(page.studioId);
    }
    boolean inEditor(Player player){
        if(plugin.input.active(player)||plugin.loadouts.editing(player)||plugin.freeKit.editing(player)
                ||plugin.menus.editingEnchantments(player))return true;
        var top=player.getOpenInventory().getTopInventory();
        if(!(top.getHolder() instanceof Menus.Page page))
            return top.getType()!=org.bukkit.event.inventory.InventoryType.CRAFTING&&top.getType()!=org.bukkit.event.inventory.InventoryType.CREATIVE;
        return page.kind.startsWith("layout-")||page.kind.startsWith("free-kit-")
                ||Set.of("editor","admin-editor","catalog","item","box","ammo").contains(page.kind);
    }
    boolean invitedTo(Player player,Room room){
        var req=pending.get(player.getUniqueId());
        return req!=null&&req.room==room&&req.recipients.contains(player.getUniqueId())&&!req.expired(System.currentTimeMillis());
    }
    void join(Player p,Room room){
        var req=pending.get(p.getUniqueId());
        if(req!=null&&req.room==room&&req.recipients.contains(p.getUniqueId())){
            accept(p,req);
            return;
        }
        plugin.games.join(p,room);
        plugin.menus.room(p,room);
    }
    private void accept(Player actor,Invitation req){
        UUID actorId=actor.getUniqueId();
        if(!req.recipients.contains(actorId)||!pending.active(req))throw new IllegalArgumentException(plugin.text.message("request-invalid"));
        if(req.expired(System.currentTimeMillis())){finish(req,"flow-expired");return;}
        Player sender=Bukkit.getPlayer(req.from);
        if(sender==null||!sender.isOnline()){finish(req,"flow-withdraw");return;}
        if(inEditor(sender))throw new IllegalArgumentException(plugin.text.message(req.type==Request.DUEL?"duel-editing":"request-editing"));
        for(UUID id:req.recipients){
            Player member=Bukkit.getPlayer(id);
            if(member==null||!member.isOnline()||!member.canSee(sender)||!sender.canSee(member)){finish(req,"flow-withdraw");return;}
            if(req.type==Request.DUEL&&!plugin.settings.accepts(member)){finish(req,"flow-declined",id);return;}
            if(inEditor(member))throw new IllegalArgumentException(plugin.text.message(req.type==Request.DUEL?"duel-editing":"request-editing"));
        }
        if(!pending.approve(req,actorId)){
            plugin.text.send(actor,"room-voted");
            return;
        }
        if(!pending.remove(req))return;
        refreshPartyView(req);
        Choice c=req.choice;
        try{
            if(req.type==Request.ROOM){
                plugin.games.host(sender,req.room);
                if(!req.recipients.equals(plugin.parties.group(req.to())))throw new IllegalArgumentException(plugin.text.message("request-team-changed"));
                Player leader=Bukkit.getPlayer(req.to());
                if(leader==null)throw new IllegalArgumentException(plugin.text.message("request-invalid"));
                // Private access exists only during this validated join. Failed joins never leak permission.
                req.room.invited.addAll(req.recipients);
                try{plugin.games.join(leader,req.room);}
                finally{req.room.invited.removeAll(req.recipients);}
                return;
            }
            check(sender);
            check(actor);
            switch(req.type){
                case PARTY->{
                    plugin.parties.join(sender,actor,c!=null);
                    plugin.text.send(actor,"flow-party",Map.of("player",Nicknames.name(sender)));
                    plugin.text.send(sender,"flow-party",Map.of("player",Nicknames.name(actor)));
                    if(c!=null&&c.mode==0){
                        if(sender.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page open&&open.duoBack!=null)
                            open.duoBack.run();
                    }else if(c!=null)settings(sender,c);
                }
                case READY->{
                    if(!plugin.parties.online(sender).equals(List.of(sender,actor)))throw new IllegalArgumentException(plugin.text.message("request-team-changed"));
                    plugin.flow.start(sender,c.mode,c.kit,c.map,null,false);
                }
                case DUEL->plugin.flow.duel(sender,actor,c.kit,c.map,c.free(),c.splash(),c.bounce(),c.wins(),c.pvp(),c.healthDisplayOverride,c.pool,c.pit);
                case ROOM->throw new IllegalStateException(plugin.text.message("request-invalid"));
            }
        }catch(IllegalArgumentException|IllegalStateException ex){
            plugin.text.error(sender,ex.getMessage());
            for(UUID id:req.recipients)if(!id.equals(actorId)){
                Player member=Bukkit.getPlayer(id);
                if(member!=null)plugin.text.error(member,ex.getMessage());
            }
            throw ex;
        }
    }
    boolean invited(Player p){return pending.containsKey(p.getUniqueId());}
    void partyChanged(List<UUID> affected,Set<UUID> changedTeam){
        for(UUID id:affected)
            for(var req:pending.invalidatedByParty(id,changedTeam.contains(id)))finish(req,"flow-withdraw");
    }
    void withdrawPartyInvites(UUID id){
        for(var req:pending.list(id))
            if(req.type==Request.PARTY&&req.from.equals(id))finish(req,"flow-withdraw");
    }
    void quit(Player p){
        flashMonsterPlans.remove(p.getUniqueId());
        duoView.remove(p.getUniqueId());
        plugin.flow.clear(p);
        for(var req:pending.list(p.getUniqueId()))finish(req,"flow-withdraw");
    }
    void reset(){
        flashMonsterPlans.clear();
        duoView.clear();
        plugin.flow.reset();
        for(UUID id:List.copyOf(pending.users.keySet()))for(var req:pending.list(id))finish(req,"flow-withdraw");
    }
    // Reserve the centre map (22) and the bottom controls even with eight players on each side.
    static int waitingMemberSlot(boolean ffa,int team,int index){
        if(ffa)return 9+team;
        return (team==0?19:23)+(index/3)*9+index%3;
    }
    void waiting(Player p,Room r){
        if(!r.waiting())throw new IllegalArgumentException("对局已开始。");
        if(r.matchMode==0){
            p.closeInventory();
            p.sendActionBar(plugin.text.render(plugin.text.message("queue-found"),Map.of("kit",r.matchTitle)));
            return;
        }
        var page=ui.page(p,54,"arena-wait",Map.of("state",r.state==Room.State.WAITING?"正在匹配":r.stateName(),"kit",r.matchTitle));
        int red=0,blue=0;
        for(var member:r.members.entrySet()){
            UUID id=member.getKey();Player player=Bukkit.getPlayer(id);
            if(player==null)continue;
            String name=Nicknames.name(player);
            int index=member.getValue()==0?red++:blue++;
            int memberSlot=waitingMemberSlot(r.ffa(),member.getValue(),index);
            ItemStack memberIcon=r.ffa()?head(Room.color(member.getValue())+name):
                    icon(Material.PLAYER_HEAD,Room.color(member.getValue())+name,"&7"+Room.teamName(member.getValue()));
            ui.putPlayerHead(page,memberSlot,player,memberIcon,null);
        }
        if(OverworldMap.parse(r.map)==null)page.mapIds.put(22,r.map);
        var waitingLore=new ArrayList<>(List.of("&7"+r.matchTitle,"&f"+r.members.size()+" / "+r.capacity(),"&7"+mapSize(r.matchKey,r.map,r.teamFight())));
        waitingLore.add(r.state==Room.State.COUNTDOWN?"&e倒计时 "+r.countdown+" 秒":"&7等待对方加入");
        ui.put(page,22,ui.item(Material.FILLED_MAP,"&b"+mapName(r.map),waitingLore,Map.of()),null);
        button(page,49,r.state==Room.State.WAITING?"cancel":"leave",Map.of(),e->{if(plugin.games.room(p)==r){p.closeInventory();plugin.games.leave(p,false);}});
        ui.show(p,page);
    }
    void party(Player p,boolean create){party(p,create,()->home(p));}
    private void party(Player p,boolean create,Runnable previous){
        check(p);
        var groups=plugin.parties;
        UUID id=p.getUniqueId();
        if(create&&!groups.exists(id))groups.create(p);
        var members=groups.group(id);
        boolean leader=groups.leader(id);
        boolean active=groups.exists(id);
        // The active and empty party use independent layouts and valid native actions.
        var page=ui.page(p,36,"arena-party",Map.of());
        page.studioId=active?"main":"party-empty";
        page.reopen=()->party(p,false,previous);
        page.title=plugin.text.parse(plugin.files.menus.getString(active?"party-ui.title":"party-ui.empty-title","我的队伍"));
        page.inventory=Bukkit.createInventory(page,36,page.title);
        if(!active){
            button(page,13,"create",Map.of(),e->party(p,true,previous));
            back(page,p,18,previous);
            ui.show(p,page);
            return;
        }
        int memberSlot=9;
        for(UUID memberId:members.stream().limit(8).toList()){
            Player member=Bukkit.getPlayer(memberId);
            if(member==null)continue;
            boolean assign=groups.canAssign(id,memberId),kick=groups.canKick(id,memberId);
            String assignment=groups.role(memberId)==Parties.Role.ADMIN?"demote":"promote";
            var lore=new ArrayList<>(List.of(groups.roleLabel(memberId)));
            if(assign)lore.add(partyText("actions."+assignment));
            if(kick)lore.add(partyText("actions.kick"));
            ui.putPlayerHead(page,memberSlot++,member,head("&f"+Nicknames.name(member),lore.toArray(String[]::new)),!assign&&!kick?null:e->{
                if(e.getClick()==org.bukkit.event.inventory.ClickType.LEFT&&assign)
                    manageParty(p,member,assignment);
                if(e.getClick()==org.bukkit.event.inventory.ClickType.RIGHT&&kick)manageParty(p,member,"kick");
            });
        }
        if(active&&groups.canInvite(id)&&!groups.full(id))ui.put(page,20,icon(Material.WRITABLE_BOOK,"&a邀请队友","&7选择一名在线玩家","&e点击打开列表"),e->partyPlayers(p,0,null,page.reopen));
        if(active&&leader){
            if(matchKits(2).stream().anyMatch(k->allowed(p,2,k)))button(page,22,"split-open",Map.of(),e->enter(p,2,null,page.reopen));
            if(matchKits(4).stream().anyMatch(k->allowed(p,4,k)))button(page,24,"monster-open",Map.of(),e->enter(p,4,null,page.reopen));
        }
        String exit=leader?"disband":"leave";
        if(active)ui.put(page,35,icon(Material.OAK_DOOR,partyText(exit+".name"),partyText(exit+".lore")),e->leaveParty(p));
        back(page,p,27,previous);ui.show(p,page);
    }
    private String partyText(String key){return plugin.files.menus.getString("party-ui."+key,"");}
    private void requirePartyLeader(Player p){
        if(!plugin.parties.leader(p.getUniqueId()))throw new IllegalArgumentException(plugin.text.message("party-captain-only"));
    }
    void manageParty(Player p,Player target,String action){
        check(p);
        switch(action){
            case "promote" -> plugin.parties.assign(p,target,true);
            case "demote" -> plugin.parties.assign(p,target,false);
            case "kick" -> plugin.parties.kick(p,target);
            default -> throw new IllegalArgumentException(plugin.text.message("party-usage"));
        }
    }
    void leaveParty(Player p){
        check(p);
        plugin.parties.leave(p);
    }
    void listParty(Player p){
        UUID id=p.getUniqueId();
        if(!plugin.parties.exists(id))throw new IllegalArgumentException(plugin.text.message("party-not-joined"));
        var members=plugin.parties.group(id);
        plugin.text.send(p,"party-list",Map.of("count",members.size()));
        for(UUID member:members){
            Player player=Bukkit.getPlayer(member);
            if(player!=null)plugin.text.send(p,"party-list-entry",Map.of("player",Nicknames.name(player),"role",plugin.parties.roleLabel(member)));
        }
    }
    void partyPlayers(Player p,int index){partyPlayers(p,index,null);}
    private void partyPlayers(Player p,int index,Runnable duoBack){partyPlayers(p,index,duoBack,null);}
    private void partyPlayers(Player p,int index,Runnable duoBack,Runnable partyBack){
        check(p);
        var id=p.getUniqueId();
        if(!plugin.parties.exists(id)||!plugin.parties.canInvite(id)){party(p,false);return;}
        boolean full=plugin.parties.full(id);
        var invited=new HashSet<UUID>();
        for(var req:pending.list(id))if(req.type==Request.PARTY&&req.from.equals(id))invited.add(req.to());
        var list=Bukkit.getOnlinePlayers().stream().filter(t->availablePlayer(p,t)&&!inEditor(t)
                &&(!pending.containsKey(t.getUniqueId())||invited.contains(t.getUniqueId()))
                &&plugin.parties.group(t.getUniqueId()).size()==1)
                .sorted(Comparator.comparing((Player player)->Nicknames.name(player),String.CASE_INSENSITIVE_ORDER)).toList();
        var page=ui.page(p,54,"party-players",Map.of());
        page.duoBack=duoBack;page.partyBack=partyBack;
        int n=Menus.validPage(index,list.size()),slot=0;
        for(Player t:Menus.pageItems(list,n)){
            boolean waiting=invited.contains(t.getUniqueId())||duoBack!=null&&!invited.isEmpty();
            String line=plugin.files.menus.getString("party-ui.invite-"+(waiting?"pending":full?"full":"action"),"");
            ui.putPlayerHead(page,slot++,t,head("&b"+Nicknames.name(t),line),waiting||full?null:e->{
                check(p);
                if(!eligible(p,t))throw new IllegalArgumentException("当前无法邀请该玩家。");
                if(duoBack==null)inviteParty(p,t);
                else{
                    if(plugin.parties.group(id).size()!=1)throw new IllegalArgumentException(plugin.text.message("duo-invalid"));
                    send(p,t,new Choice(0,"","",null,false),Request.PARTY);
                }
            });
        }
        Runnable previous=duoBack!=null?duoBack:partyBack!=null?partyBack:()->party(p,false);
        ui.paging(page,p,n,list.size(),v->partyPlayers(p,v,duoBack,partyBack),previous);ui.show(p,page);
    }
}
