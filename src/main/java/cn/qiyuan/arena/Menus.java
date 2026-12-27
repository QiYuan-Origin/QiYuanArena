package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.*;
import java.util.function.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;

final class Menus {
    static final int PAGE_SIZE=45;
    record QueueIcon(List<String> kits,ItemStack item){}
    static final class Page implements InventoryHolder {
        final UUID owner; final Map<Integer,Consumer<InventoryClickEvent>> actions=new HashMap<>();
        final String kind;
        String studioId;
        String titleTemplate;
        List<String> studioTrail=List.of();
        Runnable studioOrigin;
        Consumer<InventoryClickEvent> nativeBack;
        int[] order;
        final Map<Integer,String> sounds=new HashMap<>();
        final Map<Integer,Integer> layoutSlots=new HashMap<>();
        final Set<Integer> filledSlots=new HashSet<>();
        Set<Integer> conditionalFrameSlots=Set.of();
        final Map<Integer,String> mapIds=new HashMap<>();
        final Map<Integer,List<String>> queueKits=new HashMap<>();
        final Map<Integer,QueueIcon> queueIcons=new HashMap<>();
        final Set<Integer> adminKitIconSlots=new HashSet<>();
        /** Native panes can make way for a live footer arrow, never for unrelated content. */
        final Set<Integer> frameSlots=new HashSet<>();
        Set<Integer> plainKitSlots=Set.of();
        /** Logical menu slots whose item and click action are native Kit choices. */
        final Set<Integer> kitSourceSlots=new HashSet<>();
        final Set<UUID> playerHeadCandidates=new HashSet<>();
        final Map<Integer,UUID> playerHeadTargets=new HashMap<>();
        AdminKitDraft adminKit;
        Runnable redrawAdminKit;
        IntConsumer editAdminItem;
        Map<String,Object> profileValues=Map.of();
        Map<String,Object> titleValues=Map.of();
        String mapName="随机分配",mapSize="按所选地图确定";
        final Map<Integer,MapPreviews.Entry> previews=new HashMap<>();
        Inventory inventory;
        int pageIndex;
        int pageCount=1;
        int kitPageIndex;
        int kitPageCount=1;
        int previousSlot=-1,nextSlot=-1;
        int watchSlot=-1;
        int roundSelectorSlot=-1;
        Component title;
        boolean pending, flashQueue, duoEnabled;
        Runnable duoBack, partyBack, watchBack, reopen;
        Page(UUID owner,String kind){this.owner=owner;this.kind=kind;this.studioId=kind;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private final ArenaPlugin plugin;
    final NamespacedKey toolKey;
    private final NamespacedKey adminCursorKey;
    private final Map<UUID,Object> enchantmentEdits=new HashMap<>();
    Menus(ArenaPlugin plugin){this.plugin=plugin;toolKey=new NamespacedKey(plugin,"editor-tool");adminCursorKey=new NamespacedKey(plugin,"admin-kit-cursor");}
    Page page(Player p,int size,String key,Map<String,?> values){
        if(size<9||size>54||size%9!=0)throw new IllegalArgumentException("菜单行数配置无效。");
        Page page=new Page(p.getUniqueId(),key);page.titleTemplate=plugin.files.menus.getString("titles."+key,key);page.titleValues=new HashMap<>(values);page.title=plugin.text.render(page.titleTemplate,values);
        page.inventory=Bukkit.createInventory(page,size,page.title);return page;
    }
    // Only these Studio templates contain a native footer. Other pages use their own explicit slots.
    static boolean nativeFooter(String studioId,int slot){
        return switch(studioId){
            case "catalog" -> slot!=53; // The last page leaves Next empty.
            case "rooms","room","settings","maps","kits","presets","editor","item",
                    "flash-loadouts","legacy-loadouts","rogue-loadouts","legacy-kb","layout-edit","layout-choose","layout-reset","layout-unsaved",
                    "free-kit-editor","free-kit-catalog","free-kit-reset","free-kit-leave" -> true;
            default -> false;
        };
    }
    void show(Player p,Page page){
        if(plugin.files.menus.getBoolean("decoration.enabled",true)){
            var material=Material.matchMaterial(plugin.files.menus.getString("decoration.material","GRAY_STAINED_GLASS_PANE"));
            for(int slot=page.inventory.getSize()-9;slot<page.inventory.getSize();slot++)
                if(nativeFooter(page.studioId,slot)&&page.inventory.getItem(slot)==null)
                    page.inventory.setItem(slot,item(Objects.requireNonNull(material)," ",List.of(),Map.of()));
        }
        Studio.prepare(plugin,page);
        page.playerHeadTargets.clear();
        page.playerHeadTargets.putAll(playerHeadSlots(page.inventory.getContents(),page.playerHeadCandidates));
        refreshQueue(page);
        if(p.getOpenInventory().getTopInventory().getHolder() instanceof Page old&&old.kind.equals(page.kind)&&old.adminKit==page.adminKit
                &&old.inventory.getSize()==page.inventory.getSize()&&old.title.equals(page.title)&&!old.pending){
            for(int i=0;i<old.inventory.getSize();i++)if(!Objects.equals(old.inventory.getItem(i),page.inventory.getItem(i)))old.inventory.setItem(i,page.inventory.getItem(i));
            old.previews.clear();old.previews.putAll(page.previews);
            old.profileValues=page.profileValues;
            old.titleValues=page.titleValues;
            old.flashQueue=page.flashQueue;
            old.duoBack=page.duoBack;old.partyBack=page.partyBack;old.watchBack=page.watchBack;
            old.reopen=page.reopen;
            old.queueIcons.clear();old.queueIcons.putAll(page.queueIcons);
            old.adminKitIconSlots.clear();old.adminKitIconSlots.addAll(page.adminKitIconSlots);
            old.plainKitSlots=page.plainKitSlots;
            old.kitSourceSlots.clear();old.kitSourceSlots.addAll(page.kitSourceSlots);
            old.playerHeadTargets.clear();old.playerHeadTargets.putAll(page.playerHeadTargets);
            old.layoutSlots.clear();old.layoutSlots.putAll(page.layoutSlots);
            old.order=page.order;old.studioId=page.studioId;old.studioTrail=page.studioTrail;old.studioOrigin=page.studioOrigin;old.nativeBack=page.nativeBack;old.sounds.clear();old.sounds.putAll(page.sounds);old.actions.clear();old.actions.putAll(page.actions);old.pageIndex=page.pageIndex;
            old.pageCount=page.pageCount;old.previousSlot=page.previousSlot;old.nextSlot=page.nextSlot;old.watchSlot=page.watchSlot;
            old.roundSelectorSlot=page.roundSelectorSlot;
            old.kitPageIndex=page.kitPageIndex;old.kitPageCount=page.kitPageCount;
            return;
        }
        plugin.input.cancel(p,false);p.openInventory(page.inventory);
        if(p.getOpenInventory().getTopInventory().getHolder()==page)plugin.audio.play(p,"open");
    }
    void refreshQueue(Player player){
        if(player.getOpenInventory().getTopInventory().getHolder() instanceof Page page
                &&page.owner.equals(player.getUniqueId()))refreshQueue(page);
    }
    private void refreshQueue(Page page){
        page.queueIcons.forEach((slot,icon)->{
            var counts=plugin.flow.counts(icon.kits());
            var shown=icon.item().clone();
            int amount=Math.clamp(counts.playing(),1,99);
            boolean expandStack=amount>shown.getMaxStackSize()&&!shown.hasData(DataComponentTypes.MAX_DAMAGE);
            var values=counts.values();
            var name=shown.effectiveName();
            String suffix=plugin.files.menus.getString("arena.queue.count-name","");
            shown.editMeta(meta->{
                meta.customName(Objects.requireNonNullElse(meta.customName(),name).append(plugin.text.render(suffix,values)));
                var lore=new ArrayList<>(Objects.requireNonNullElse(meta.lore(),List.<Component>of()));
                var countLines=plugin.files.menus.getStringList("arena.queue.counts");
                if(!lore.isEmpty()&&!countLines.isEmpty())lore.add(Component.empty());
                for(String line:countLines)
                    lore.add(plugin.text.render(line,values).decoration(TextDecoration.ITALIC,false));
                meta.lore(lore);
                if(counts.queued()>0)meta.setEnchantmentGlintOverride(true);
                if(expandStack)meta.setMaxStackSize(amount);
            });
            shown.setAmount(Math.min(amount,shown.getMaxStackSize()));
            if(!shown.equals(page.inventory.getItem(slot)))page.inventory.setItem(slot,shown);
        });
    }
    ItemStack item(Material material,String name,List<String> lore,Map<String,?> values){
        ItemStack item=new ItemStack(material);var meta=item.getItemMeta();
        meta.displayName(plugin.text.render(name,values).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC,false));
        meta.lore(lore.stream().map(l->plugin.text.render(l,values).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC,false)).toList());item.setItemMeta(meta);return item;
    }
    ItemStack button(String key,Map<String,?> values){
        return button(key,values,"lore");
    }
    private ItemStack button(String key,Map<String,?> values,String lore){
        String path="buttons."+key;Material material=Material.matchMaterial(plugin.files.menus.getString(path+".material","PAPER"));
        if(material==null||!material.isItem())throw new IllegalArgumentException("菜单材质无效："+key);
        return item(material,plugin.files.menus.getString(path+".name",key),plugin.files.menus.getStringList(path+"."+lore),values);
    }
    void put(Page page,int slot,ItemStack item,Consumer<InventoryClickEvent> click){
        if(slot<0||slot>=page.inventory.getSize()||page.inventory.getItem(slot)!=null)throw new IllegalArgumentException("菜单槽位越界或重复："+slot);
        page.inventory.setItem(slot,item);if(click!=null)page.actions.put(slot,click);
    }
    void putPlayerHead(Page page,int slot,org.bukkit.OfflinePlayer owner,ItemStack item,Consumer<InventoryClickEvent> click){
        plugin.playerHeads.apply(owner,item);
        put(page,slot,item,click);
        page.playerHeadCandidates.add(owner.getUniqueId());
    }
    static Map<Integer,UUID> playerHeadSlots(ItemStack[] contents,Set<UUID> candidates){
        var profileTargets=new HashMap<Integer,UUID>();
        if(candidates.isEmpty())return Map.of();
        for(int slot=0;slot<contents.length;slot++){
            ItemStack item=contents[slot];
            if(item==null||item.isEmpty())continue;
            ResolvableProfile profile=item.getData(DataComponentTypes.PROFILE);
            if(profile!=null&&profile.uuid()!=null)
                profileTargets.put(slot,profile.uuid());
        }
        return PlayerHeadSlots.registeredPlayers(profileTargets,candidates);
    }
    void refreshPlayerHeadSkin(UUID owner,com.destroystokyo.paper.profile.PlayerProfile profile){
        renameOpenHeads(owner,null,null,profile);
    }
    void renameOpenHeads(UUID owner,String previous,String name,com.destroystokyo.paper.profile.PlayerProfile profile){
        ResolvableProfile resolved=ResolvableProfile.resolvableProfile(profile);
        boolean rename=previous!=null&&!previous.isBlank()&&name!=null&&!name.equals(previous);
        for(Player viewer:Bukkit.getOnlinePlayers()){
            if(!(viewer.getOpenInventory().getTopInventory().getHolder() instanceof Page page))continue;
            var inventory=viewer.getOpenInventory().getTopInventory();
            for(var entry:page.playerHeadTargets.entrySet()){
                if(!owner.equals(entry.getValue()))continue;
                int slot=entry.getKey();
                ItemStack item=inventory.getItem(slot);
                if(item==null||item.isEmpty())continue;
                ResolvableProfile current=item.getData(DataComponentTypes.PROFILE);
                if(current==null||!owner.equals(current.uuid()))continue;
                ItemStack updated=item.clone();
                updated.setData(DataComponentTypes.PROFILE,resolved);
                // Only edit registered owner slots. An unrelated Kit icon can use the same player texture.
                if(rename){
                    var label=updated.getData(DataComponentTypes.CUSTOM_NAME);
                    if(label!=null)updated.setData(DataComponentTypes.CUSTOM_NAME,Nicknames.substitute(label,previous,name));
                    var lore=updated.lore();
                    if(lore!=null)updated.lore(lore.stream().map(line->Nicknames.substitute(line,previous,name)).toList());
                }
                inventory.setItem(slot,updated);
            }
        }
    }
    void control(Page page,int slot,String key,Map<String,?> values,Consumer<InventoryClickEvent> click){
        if("return".equals(key))page.nativeBack=click;
        put(page,slot,button(key,values),click);
    }
    void back(Page page,Player p,Runnable action){control(page,page.inventory.getSize()-5,"return",Map.of(),e->action.run());}
    void main(Player p){
        require(p,"arena.use");
        if(plugin.games.participating(p)){plugin.settings.show(p,false);return;}
        plugin.lobby.home(p);
    }
    void classic(Player p){
        require(p,"arena.use");
        Room room=plugin.games.room(p);if(room!=null&&room.members.containsKey(p.getUniqueId())){room(p,room);return;}
        plugin.lobby.party(p,false);
    }
    void rooms(Player p,int index){
        require(p,"arena.use");
        List<Room> rooms=plugin.games.rooms.values().stream()
                .filter(r->r.matchMode<0&&(r.privateRoom?r.invited.contains(p.getUniqueId())||r.members.containsKey(p.getUniqueId())
                        :r.duel!=Room.Duel.CUSTOM||!r.preset.isEmpty())).toList();
        int current=validPage(index,rooms.size());
        Page page=page(p,54,"rooms",Map.of());int start=current*45;
        for(int i=start;i<Math.min(start+45,rooms.size());i++){
            Room r=rooms.get(i);String seenMode=r.modeName(),seenMap=r.map,seenPreset=r.preset;
            Map<String,?> vars=Map.of("room",r.id,"mode",seenMode,"map",display("maps",r.map),"players",r.members.size(),"capacity",r.capacity(),"state",r.stateName());
            Material icon=Games.largeMode(r)==Games.LargeMode.MACE?Material.MACE:Games.largeMode(r)==Games.LargeMode.CRYSTAL?Material.END_CRYSTAL:Material.IRON_SWORD;
            put(page,i-start,item(icon,plugin.files.menus.getString("texts.room-name"),plugin.files.menus.getStringList("texts.room-lore"),vars),e->{
                if(e.isRightClick()){plugin.lobby.watch(p,0,()->rooms(p,current));return;}
                if(plugin.games.rooms.get(r.id)!=r){rooms(p,current);throw new IllegalArgumentException("房间已解散，请重新选择。");}
                if(!r.modeName().equals(seenMode)||!r.map.equals(seenMap)||!r.preset.equals(seenPreset)){
                    rooms(p,current);throw new IllegalArgumentException("房间规则已更改，请确认后重新选择。");
                }
                plugin.games.join(p,r);room(p,r);
            });
        }
        paging(page,p,current,rooms.size(),i->rooms(p,i),()->classic(p));show(p,page);
    }
    static int validPage(int index,int count){return Math.clamp(index,0,Math.max(0,(count-1)/PAGE_SIZE));}
    static <T> List<T> pageItems(List<T> entries,int index){
        int start=validPage(index,entries.size())*PAGE_SIZE;
        return entries.subList(start,Math.min(start+PAGE_SIZE,entries.size()));
    }
    private void pagination(Page page,int index,int count,int previousSlot,int nextSlot){
        page.pageIndex=index;
        page.pageCount=validPage(Integer.MAX_VALUE,count)+1;
        page.previousSlot=previousSlot;page.nextSlot=nextSlot;
        if(page.titleTemplate.contains("{page}")||page.titleTemplate.contains("{pages}")){
            var values=new HashMap<>(page.titleValues);
            values.put("page",index+1);values.put("pages",page.pageCount);
            page.titleValues=values;
            var title=plugin.text.render(page.titleTemplate,values);
            if(!page.title.equals(title)){
                var inventory=Bukkit.createInventory(page,page.inventory.getSize(),title);
                inventory.setContents(page.inventory.getContents());
                page.inventory=inventory;page.title=title;
            }
        }
    }
    void paging(Page page,Player p,int index,int count,IntConsumer next,Runnable back){
        int current=validPage(index,count);
        pagination(page,current,count,45,53);
        if(count==0&&page.inventory.getItem(22)==null)control(page,22,"empty",Map.of(),null);
        if(current>0)control(page,page.previousSlot,"previous",Map.of(),e->next.accept(current-1));
        if(current+1<page.pageCount)control(page,page.nextSlot,"next",Map.of(),e->next.accept(current+1));
        back(page,p,back);
    }
    void room(Player p,Room r){room(p,r,0);}
    void refreshRoom(Room r){
        for(UUID id:r.members.keySet()){
            Player player=Bukkit.getPlayer(id);
            if(player!=null&&player.getOpenInventory().getTopInventory().getHolder() instanceof Page page
                    &&(page.kind.equals("room")||page.kind.equals("arena-wait"))&&page.owner.equals(id)&&!page.pending)room(player,r,page.pageIndex);
        }
    }
    void room(Player p,Room r,int index){
        if(plugin.games.room(p)!=r)throw new IllegalArgumentException("你已不在该房间。");
        if(r.matchMode>=0){plugin.settings.show(p,false);return;}
        Page page=page(p,54,"room",Map.of("room",r.id));int slot=0;
        var members=new ArrayList<>(r.members.entrySet());
        int current=validPage(index,members.size());
        pagination(page,current,members.size(),46,52);
        int readySlot=plugin.files.menus.getInt("layout.room-ready",45);
        for(var member:pageItems(members,current)){
            Player player=Bukkit.getPlayer(member.getKey());if(player==null)continue;
            Map<String,?> values=Map.of("color",Room.color(member.getValue()),"player",Nicknames.name(player),"team",Room.teamName(member.getValue()),"ready",r.ready.contains(member.getKey())?"已准备":"未准备");
            ItemStack head=item(Material.PLAYER_HEAD,plugin.files.menus.getString("texts.member-name"),plugin.files.menus.getStringList("texts.member-lore"),values);
            if(slot<45)putPlayerHead(page,slot++,player,head,null);
        }
        if(r.waiting())control(page,readySlot,"ready",Map.of(),e->plugin.games.ready(p));
        control(page,plugin.files.menus.getInt("layout.room-settings",49),"settings",Map.of("mode",r.modeName(),"map",display("maps",r.map)),e->settings(p,r));
        if(current>0)control(page,page.previousSlot,"previous",Map.of(),e->room(p,r,current-1));
        if(current+1<page.pageCount)control(page,page.nextSlot,"next",Map.of(),e->room(p,r,current+1));
        control(page,plugin.files.menus.getInt("layout.room-leave",53),"leave",Map.of(),e->plugin.games.leave(p,false));show(p,page);
    }
    void settings(Player p,Room r){
        if(plugin.games.room(p)!=r)throw new IllegalArgumentException("你已不在该房间。");
        if(r.matchMode>=0){plugin.lobby.waiting(p,r);return;}
        Page page=page(p,54,"settings",Map.of());
        boolean locked=r.duel==Room.Duel.CUSTOM&&!r.privateRoom&&(Games.largeMode(r)!=null||!p.hasPermission("arena.admin"));
        boolean host=r.waiting()&&r.host.equals(p.getUniqueId());
        boolean editable=host&&!locked;
        if(editable)setting(page,"mode",r.modeName(),e->{plugin.games.editable(p,r);r.mode=r.mode==Room.Mode.ELIMINATION?Room.Mode.SCORE:Room.Mode.ELIMINATION;change(p,r);});
        else control(page,plugin.files.menus.getInt("layout.settings.mode"),"mode-view",Map.of("value",r.modeName()),null);
        boolean switchMap=host&&(!locked||Games.largeMode(r)!=null||Games.publicTeam(r))&&p.hasPermission(Games.permission(r));
        setting(page,"map",display("maps",r.map),switchMap?e->select(p,r,"maps",()->plugin.games.selectableMaps(r),0,
                id->plugin.games.selectMap(p,r,id)):null);
        if(r.duel==Room.Duel.CUSTOM){
        setting(page,"teams",r.teams,e->number(p,r,"队伍数量",2,plugin.getConfig().getInt("limits.max-teams",8),v->{if(r.members.values().stream().anyMatch(t->t>=v))throw new IllegalArgumentException("现有成员所在队伍超出范围。");r.teams=v;}));
        setting(page,"team-size",r.teamSize,e->number(p,r,"每队人数",1,plugin.getConfig().getInt("limits.max-team-size",8),v->{for(int t:r.members.values())if(Collections.frequency(new ArrayList<>(r.members.values()),t)>v)throw new IllegalArgumentException("现有队伍人数超出范围。");r.teamSize=v;}));
        setting(page,"kit",r.customKit!=null?"自定义共用装备":display("kits",r.kit),editable?e->select(p,r,"kits",
                ()->keys("kits").stream().filter(id->Games.LargeMode.fromKit(id)==null||p.hasPermission(Games.LargeMode.fromKit(id).permission())).toList(),
                0,id->plugin.games.selectKit(p,r,id)):null);
        setting(page,"preset",display("presets",r.preset),host?e->select(p,r,"presets",()->availablePresets(p,r),0,
                id->plugin.games.applyPreset(r,id)):null);
        if(r.privateRoom)setting(page,"custom","",e->{
            Runnable check=()->plugin.games.editable(p,r);
            check.run();
            ItemStack[] draft=r.customKit!=null?Games.cloneItems(r.customKit):plugin.games.kit(r.kit);
            editor(p,draft,check,items->{check.run();r.customKit=Games.cloneItems(items);change(p,r);},()->settings(p,r));
        });
        }
        setting(page,"rounds",r.roundsToWin,e->number(p,r,"获胜回合数",1,99,v->r.roundsToWin=v));
        setting(page,"duration",r.mode==Room.Mode.ELIMINATION?r.roundSeconds:r.scoreSeconds,e->number(p,r,"时限（秒）",10,Room.MAX_SECONDS,v->{if(r.mode==Room.Mode.ELIMINATION)r.roundSeconds=v;else r.scoreSeconds=v;}));
        if(r.mode==Room.Mode.SCORE)setting(page,"goal",r.goal,e->number(p,r,"目标分数",1,1000,v->r.goal=v));
        if(r.duel==Room.Duel.CUSTOM){setting(page,"build",r.build?"开启":"关闭",e->{plugin.games.editable(p,r);r.build=!r.build;change(p,r);});
        setting(page,"friendly-fire",r.friendlyFire?"开启":"关闭",e->{plugin.games.editable(p,r);r.friendlyFire=!r.friendlyFire;change(p,r);});}
        setting(page,"bounce",r.pearlBounce?"开启":"关闭",host?e->{plugin.games.host(p,r);r.pearlBounce=!r.pearlBounce;change(p,r);}:null);
        setting(page,"spectators",r.allowSpectators?"开启":"关闭",host?e->{plugin.games.host(p,r);r.allowSpectators=!r.allowSpectators;change(p,r);}:null);
        if(!editable)for(String key:List.of("teams","team-size","rounds","duration","goal","build","friendly-fire"))
            page.actions.remove(plugin.files.menus.getInt("layout.settings."+key));
        if(Games.largeMode(r)!=null)page.actions.remove(plugin.files.menus.getInt("layout.settings.build"));
        if(!host&&r.duel==Room.Duel.CUSTOM)page.actions.remove(plugin.files.menus.getInt("layout.settings.custom"));
        back(page,p,()->room(p,r));show(p,page);
    }
    void selectFlashLoadout(Player p,Room r,String id){
        require(p,"arena.duel.flash");
        plugin.games.host(p,r);if(r.duel!=Room.Duel.FLASH||!plugin.flash.loadouts().contains(id))throw new IllegalArgumentException("请选择有效的闪光装备。");
        r.flashLoadout=id;plugin.games.changed(r);room(p,r);
    }
    void change(Player p,Room r){plugin.games.changed(r);settings(p,r);}
    void setting(Page page,String key,Object value,Consumer<InventoryClickEvent> action){control(page,plugin.files.menus.getInt("layout.settings."+key),key,Map.of("value",value),action);}
    void number(Player p,Room r,String label,int min,int max,IntConsumer setter){
        plugin.games.editable(p,r);plugin.input.ask(p,label,v->{plugin.games.editable(p,r);int n=Integer.parseInt(v);if(n<min||n>max)throw new IllegalArgumentException("范围为 "+min+"～"+max+"。");setter.accept(n);change(p,r);},()->settings(p,r));
    }
    List<String> keys(String kind){
        var section=(kind.equals("kits")?plugin.files.kits:plugin.files.presets).getConfigurationSection(kind);
        if(section==null)return List.of();
        var ids=new ArrayList<>(section.getKeys(false));
        if(kind.equals("kits"))ids.removeIf(id->Loadouts.retired(id)||Loadouts.fixedMatch(id)||"rogue".equals(id));
        return ids;
    }
    List<String> availablePresets(Player p,Room r){
        return keys("presets").stream().filter(id->{
            var c=plugin.files.presets.getConfigurationSection("presets."+id);if(c==null)return false;
            Room.Duel duel;
            try{
                duel=Room.Duel.valueOf(c.getString("duel","CUSTOM"));
                Room.Mode.valueOf(c.getString("mode","ELIMINATION"));
            }catch(IllegalArgumentException invalid){return false;}
            String kit=c.getString("kit",""),map=c.getString("map","");
            if(Loadouts.retired(kit)||Loadouts.fixedMatch(kit))return false;
            Games.LargeMode mode=duel==Room.Duel.CUSTOM?Games.LargeMode.fromKit(kit):null;
            if(!r.privateRoom&&r.members.size()>1&&Games.largeMode(r)!=mode)return false;
            if(!Games.compatibleMap(duel,kit,map,c.getBoolean("build")))return false;
            if(mode!=null&&(!p.hasPermission(mode.permission())||!r.privateRoom&&!mode.compatible(c,map)))return false;
            int teams=c.getInt("teams",2),size=c.getInt("team-size",1);
            if(teams<2||teams>plugin.getConfig().getInt("limits.max-teams",8)||size<1||size>plugin.getConfig().getInt("limits.max-team-size",8))return false;
            if(duel!=Room.Duel.CUSTOM)return teams==2&&size==1&&p.hasPermission("arena.duel."+duel.name().toLowerCase(Locale.ROOT))
                    &&plugin.games.duelMapAvailable(map);
            return plugin.files.kits.isList("kits."+kit+".items")&&plugin.maps.valid(map,teams);
        }).toList();
    }
    private org.bukkit.configuration.ConfigurationSection catalogEntry(String type,String id){
        var file=switch(type){case "maps"->plugin.files.maps;case "kits"->plugin.files.kits;default->plugin.files.presets;};
        return file.getConfigurationSection(type+"."+id);
    }
    String display(String type,String id){
        if(id.isEmpty())return "未选择";
        if(type.equals("kits")&&Loadouts.fixedMatch(id))return plugin.loadouts.name(id);
        if(type.equals("maps")){
            var generated=OverworldMap.parse(id);
            if(generated!=null)return generated.title();
        }
        var entry=catalogEntry(type,id);
        String name=entry==null?id:entry.getString("display-name",id);
        if(type.equals("maps") && name.equals("长夜极光") && id.equals("r28"))
            name=plugin.files.menus.getString("party-ui.map-names.r28",name);
        String map=type.equals("maps")?id:type.equals("presets")&&entry!=null?entry.getString("map",""):"";
        return numberedName(map,name);
    }
    static String numberedName(String map,String name){
        if(!map.matches("[rmc][0-9]{2}"))return name;
        String code=map.toUpperCase(Locale.ROOT);
        if(name.equalsIgnoreCase(map))return code;
        return name.toUpperCase(Locale.ROOT).contains(code)?name:code+" · "+name;
    }
    private String position(int i){
        return i<9?"快捷栏 "+(i+1):i<36?"背包 "+(i-8):new String[]{"靴子","护腿","胸甲","头盔","副手"}[i-36];
    }
    private ItemStack roomChoice(Page page,int slot,Room room,String type,String id,org.bukkit.configuration.ConfigurationSection entry){
        var menu=plugin.files.menus;
        String map=type.equals("maps")?id:entry.getString("map","");
        String kit=type.equals("kits")?id:entry.getString("kit","");
        String title=display(type,id),style=type.equals("presets")?"preset":type.equals("maps")?"map":"kit";
        var vars=new HashMap<String,Object>();
        boolean active;
        Material model;
        if(type.equals("kits")){
            active=room.customKit==null&&id.equals(room.kit);
            String key=adminIconKey(id);
            model=Material.matchMaterial(menu.getString("arena.kits."+key+".material","CHEST"));
            Map<String,Integer> totals=new LinkedHashMap<>();
            int used=0;
            for(ItemStack stack:plugin.games.kit(id))if(stack!=null&&!stack.isEmpty()){
                used++;
                String label=plugin.itemNames.getOrDefault(stack.getType().name(),stack.getType().name());
                totals.merge(label,stack.getAmount(),Integer::sum);
            }
            vars.put("slots",used);
            vars.put("items",totals.entrySet().stream().limit(5).map(e->e.getKey()+" ×"+e.getValue()).collect(java.util.stream.Collectors.joining("、")));
            if(Games.LargeMode.fromKit(id)!=null)style="big-kit";
        }else{
            active=type.equals("maps")?id.equals(room.map):id.equals(room.preset);
            model=Material.matchMaterial(menu.getString("party-ui.map-icons."+map,"MAP"));
            if(!map.isEmpty())page.mapIds.put(slot,map);
            if(type.equals("maps"))vars.put("size",ArenaLobby.dimensions(plugin.getConfig().getConfigurationSection("duels.boundaries."+map),"按地图边界确定"));
            else{
                boolean score="SCORE".equals(entry.getString("mode"));
                vars.put("map",display("maps",map));vars.put("kit",display("kits",kit));
                vars.put("teams",entry.getInt("teams",2));vars.put("size",entry.getInt("team-size",1));
                vars.put("rule",score?"先取得 "+entry.getInt("goal",20)+" 次击杀":"先赢 "+entry.getInt("rounds",3)+" 回合");
                vars.put("seconds",Room.limit(entry.getInt(score?"score-seconds":"round-seconds",Room.MAX_SECONDS)));
                vars.put("build",entry.getBoolean("build")?"开启":"关闭");vars.put("friendly",entry.getBoolean("friendly-fire")?"开启":"关闭");
            }
        }
        if(type.equals("kits"))
            return adminKitDisplay(page,slot,id,new ItemStack(model!=null&&model.isItem()?model:Material.CHEST),
                    (active?menu.getString("room-choice.current","&a✔ "):"&f")+title,
                    menu.getStringList("room-choice."+style),vars);
        return item(model!=null&&model.isItem()?model:Material.CHEST,(active?menu.getString("room-choice.current","&a✔ "):"&f")+title,menu.getStringList("room-choice."+style),vars);
    }
    void select(Player p,Room room,String type,Supplier<List<String>> source,int index,Consumer<String> selected){
        plugin.games.host(p,room);
        if(type.equals("maps"))require(p,Games.permission(room));
        if(type.equals("kits"))plugin.games.editable(p,room);
        List<String> values=source.get();
        int current=validPage(index,values.size());
        Page page=page(p,54,type,Map.of("page",current+1));
        int slot=0;
        for(String id:pageItems(values,current)){
            var entry=catalogEntry(type,id);
            if(entry==null)continue;
            var seen=entry.getValues(true);
            ItemStack icon=roomChoice(page,slot,room,type,id,entry);
            put(page,slot++,icon,e->{
                plugin.games.host(p,room);
                var live=catalogEntry(type,id);
                if(live!=entry||!seen.equals(live.getValues(true))){
                    select(p,room,type,source,current,selected);
                    throw new IllegalArgumentException("房间规则已更改，请确认后重新选择。");
                }
                selected.accept(id);
                settings(p,room);
            });
        }
        if(slot==0)put(page,22,item(Material.GRAY_DYE,plugin.files.menus.getString("room-choice.empty",""),List.of(),Map.of()),null);
        paging(page,p,current,values.size(),i->select(p,room,type,source,i,selected),()->settings(p,room));show(p,page);
    }
    List<String> editableKits(){
        return editableKits(keys("kits"));
    }
    static List<String> editableKits(Collection<String> configured){
        var choices=new LinkedHashSet<>(Loadouts.KITS);
        FlashRules.LOADOUTS.stream().map(Loadouts::flashKey).forEach(choices::add);
        choices.addAll(LegacyKits.ALL);
        choices.addAll(configured);
        choices.removeIf(id->!selectableAdminKit(id));
        return List.copyOf(choices);
    }
    static boolean selectableAdminKit(String id){
        String key=id.toLowerCase(Locale.ROOT);
        return !Loadouts.retired(key)&&!Set.of("team","crystal","vanilla-free","rogue").contains(key)
                &&!FlashRules.RETIRED_KIT_KEYS.contains(key);
    }
    static boolean specialAdminKit(String id){
        String key=id.toLowerCase(Locale.ROOT);
        return Loadouts.ROGUE.equals(key)||Loadouts.flash(key)||LegacyKits.contains(key);
    }
    static List<String> adminKitCategory(List<String> ids,boolean special){
        return ids.stream().filter(Menus::selectableAdminKit)
                .filter(id->specialAdminKit(id)==special).toList();
    }
    private String adminIconKey(String id){return "crystal".equals(id)?"vanilla":id;}
    private ItemStack storedAdminKitIcon(String id){
        ItemStack icon=plugin.files.kits.getItemStack("admin-icons."+adminIconKey(id));
        return AdminKitDraft.empty(icon)?null:icon.clone();
    }
    private ItemStack defaultAdminKitIcon(String id){
        String key=adminIconKey(id);
        String path="arena."+LegacyKits.path(key);
        Material material=Material.matchMaterial(plugin.files.menus.getString(path+".material","CHEST"));
        return new ItemStack(material!=null&&material.isItem()?material:Material.CHEST);
    }
    private ItemStack adminKitIcon(String id){
        ItemStack icon=storedAdminKitIcon(id);
        return icon==null?defaultAdminKitIcon(id):icon;
    }
    ItemStack adminKitDisplay(Page page,int slot,String id,ItemStack fallback,String name,List<String> lore,Map<String,?> values){
        ItemStack icon=storedAdminKitIcon(id);
        if(icon!=null)page.adminKitIconSlots.add(slot);
        ItemStack source=icon==null?fallback:icon;
        if(source==null||source.isEmpty()||!source.getType().isItem())source=defaultAdminKitIcon(id);
        return renderAdminKitIcon(source,name,lore,values);
    }
    ItemStack adminKitDisplay(Page page,int slot,String id,String name,List<String> lore,Map<String,?> values){
        ItemStack icon=storedAdminKitIcon(id);
        if(icon!=null)page.adminKitIconSlots.add(slot);
        return renderAdminKitIcon(icon==null?defaultAdminKitIcon(id):icon,name,lore,values);
    }
    private ItemStack renderAdminKitIcon(ItemStack source,String name,List<String> lore,Map<String,?> values){
        ItemStack shown=Studio.icon(plugin,source,null);
        if(shown==null)throw new IllegalArgumentException("Kit 图标必须是有效物品。");
        shown.setAmount(1);
        var meta=shown.getItemMeta();
        meta.displayName(plugin.text.render(name,values).decoration(TextDecoration.ITALIC,false));
        var lines=new ArrayList<>(Objects.requireNonNullElse(meta.lore(),List.<Component>of()));
        for(String line:lore)lines.add(plugin.text.render(line,values).decoration(TextDecoration.ITALIC,false));
        meta.lore(lines);shown.setItemMeta(meta);return shown;
    }
    private ItemStack adminIconControl(AdminKitDraft edit){
        String name=plugin.files.menus.getString("buttons.kit-icon.name","&eKit 图标");
        return renderAdminKitIcon(edit.icon==null?edit.defaultIcon:edit.icon,name,
                plugin.files.menus.getStringList("buttons.kit-icon.lore"),Map.of());
    }
    private void adminCheck(Player p){
        require(p,"arena.admin");
        if(plugin.games.room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId()))
            throw new IllegalArgumentException(plugin.text.message("kit-admin-lobby"));
    }
    void adminKitCategories(Player p){
        adminCheck(p);
        Page page=page(p,54,"admin-kit-categories",Map.of());
        control(page,21,"admin-kit-standard",Map.of(),e->adminKits(p,0));
        control(page,23,"admin-kit-special",Map.of(),e->adminKitsSpecial(p,0));
        back(page,p,()->main(p));
        show(p,page);
    }
    void adminKits(Player p,int index){adminKitList(p,index,false);}
    void adminKitsSpecial(Player p,int index){adminKitList(p,index,true);}
    private void adminKitList(Player p,int index,boolean special){
        adminCheck(p);
        var ids=adminKitCategory(editableKits(),special);
        int current=validPage(index,ids.size());
        String pageId=special?"admin-kits-special":"admin-kits";
        Page page=page(p,54,pageId,Map.of("page",current+1));
        int slot=0;
        for(String key:pageItems(ids,current)){
            String name=Loadouts.known(key)?plugin.loadouts.name(key):display("kits",key);
            int logical=slot++;
            put(page,logical,adminKitDisplay(page,logical,key,"&f"+name,
                    plugin.files.menus.getStringList("texts.admin-kit-lore"),Map.of("id",key)),e->editKit(p,key,current));
        }
        paging(page,p,current,ids.size(),n->adminKitList(p,n,special),()->adminKitCategories(p));
        if(!special)control(page,46,"kit-new",Map.of(),e->askKit(p,current));
        show(p,page);
    }
    void askKit(Player p,int index){
        adminCheck(p);
        plugin.input.ask(p,plugin.text.message("kit-admin-new"),line->{
            String[] fields=line.strip().split("\\s+",2);
            createKit(p,fields[0],fields.length==2?fields[1]:fields[0],index);
        },()->{if(p.hasPermission("arena.admin")&&plugin.games.room(p)==null)adminKits(p,index);});
    }
    static boolean reservedKit(String id){
        return Loadouts.retired(id)||Loadouts.known(id)||LegacyKits.picker(id)||"legacy-classic".equals(id)||Set.of("crystal","vanilla-free","rogue").contains(id)
                ||FlashRules.RETIRED_KIT_KEYS.contains(id);
    }
    void createKit(Player p,String identifier,String displayName,int index){
        adminCheck(p);
        String id=FilesConfig.id(identifier);
        String title=displayName.strip();
        if(title.isEmpty()||title.codePointCount(0,title.length())>32||title.matches(".*[{}§&%].*")||title.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException(plugin.text.message("kit-admin-name"));
        if(reservedKit(id)||plugin.files.kits.contains("kits."+id))
            throw new IllegalArgumentException(plugin.text.message("kit-admin-taken"));
        editKit(p,id,index,title);
    }
    void editKit(Player p,String id){editKit(p,id,0);}
    private void editKit(Player p,String id,int index){
        editKit(p,id,index,null);
    }
    private void editKit(Player p,String id,int index,String newName){
        adminCheck(p);
        String key=adminIconKey(id);
        if(Loadouts.retired(key)||"rogue".equals(key))throw new IllegalArgumentException(plugin.text.message("kit-admin-category"));
        boolean special=specialAdminKit(key);
        Runnable returnToList=()->adminKitList(p,index,special);
        boolean standard=Loadouts.known(key);
        if(newName==null&&!standard&&!plugin.files.kits.isList("kits."+id+".items"))throw new IllegalArgumentException("装备预设不存在。");
        ItemStack[] original=newName!=null?new ItemStack[41]:standard?plugin.loadouts.base(key):plugin.games.kit(id);
        ItemStack originalIcon=storedAdminKitIcon(key);
        ItemStack defaultIcon=defaultAdminKitIcon(key);
        AdminKitDraft edit=new AdminKitDraft(original,originalIcon==null?defaultIcon:originalIcon,originalIcon!=null,defaultIcon);
        edit.loadMatchSettings(plugin.getConfig(),plugin.files.kits,key);
        PvpRules originalRules=PvpRules.forKit(plugin,key);
        edit.pvp=originalRules;
        var source=plugin.files.kits;
        adminEditor(p,edit,draft->{
            adminCheck(p);
            if(source!=plugin.files.kits||newName==null&&(!Arrays.equals(original,standard?plugin.loadouts.base(key):plugin.games.kit(id))
                    ||!Objects.equals(originalIcon,storedAdminKitIcon(key))))
                throw new IllegalArgumentException(plugin.text.message("kit-admin-stale"));
            ItemStack[] items=draft.items;
            if(Arrays.stream(items).allMatch(i->i==null||i.isEmpty()))throw new IllegalArgumentException(plugin.text.message("kit-admin-empty"));
            for(int i=36;i<=39;i++)if(items[i]!=null){
                var eq=items[i].getData(io.papermc.paper.datacomponent.DataComponentTypes.EQUIPPABLE);
                if(eq==null||eq.slot()!=List.of(EquipmentSlot.FEET,EquipmentSlot.LEGS,EquipmentSlot.CHEST,EquipmentSlot.HEAD).get(i-36)||items[i].getAmount()!=1
                        ||key.equals("vanilla")&&!FreeKit.fits(i,items[i].getType()))
                    throw new IllegalArgumentException(plugin.text.message("kit-admin-armor"));
            }
            LegacyHands.validate(key,items);
            // Persist only changed logical slots. Never flatten Flash components or unrelated Studio overrides.
            var next=plugin.files.read("kits.yml");
            if(newName!=null){
                if(next.contains("kits."+id)||reservedKit(id))throw new IllegalArgumentException(plugin.text.message("kit-admin-taken"));
                next.set("kits."+id+".display-name",newName);
                next.set("kits."+id+".arena-playable",true);
            }
            if(standard&&!Loadouts.ROGUE.equals(key)){
                for(int i=0;i<41;i++)if(!Objects.equals(original[i],items[i]))
                    next.set("admin-overrides."+key+"."+i,items[i]==null?"empty":items[i].clone());
            }else if(!standard)next.set("kits."+id+".items",Arrays.asList(Games.cloneItems(items)));
            next.set("admin-icons."+key,draft.customIcon?draft.icon.clone():null);
            plugin.pvpMenu.validateMapSettings(draft);
            draft.saveMatchSettings(next);
            if(!originalRules.equals(draft.pvp))draft.pvp.saveKit(next,key,PvpRules.read(plugin.getConfig()));
            plugin.files.save("kits.yml",next);plugin.files.kits=next;
            plugin.flash.invalidateKitCache();
            for(Room r:plugin.games.rooms.values())if(r.matchMode<0&&r.waiting()&&r.kit.equals(id))plugin.games.changed(r);
            plugin.text.send(p,"kit-admin-saved",Map.of("kit",standard?plugin.loadouts.name(key):id));
            returnToList.run();
        },returnToList);
    }
    private void adminEditor(Player p,AdminKitDraft edit,Consumer<AdminKitDraft> save,Runnable previous){
        Page page=page(p,54,"admin-editor",Map.of());
        page.studioId="editor";
        page.adminKit=edit;
        page.redrawAdminKit=()->adminEditor(p,edit,save,previous);
        page.reopen=page.redrawAdminKit;
        boolean draft=Loadouts.ROGUE.equals(edit.kitKey);
        page.editAdminItem=slot->{
            if(draft)return;
            if(AdminKitDraft.empty(edit.items[slot]))
                catalog(p,"",0,chosen->{edit.items[slot]=chosen;page.redrawAdminKit.run();},page.redrawAdminKit);
            else itemSettings(p,edit.items,slot,()->adminCheck(p),page.redrawAdminKit);
        };
        for(int logical=0;logical<edit.items.length;logical++)if(!AdminKitDraft.empty(edit.items[logical])){
            ItemStack display=edit.items[logical].clone();
            var lore=new ArrayList<>(Objects.requireNonNullElse(display.lore(),List.<Component>of()));
            for(String line:plugin.files.menus.getStringList(draft?"buttons.admin-kit-rogue-locked.lore":"texts.admin-editor-lore"))
                lore.add(plugin.text.render(line,Map.of("slot",position(logical))).decoration(TextDecoration.ITALIC,false));
            display.lore(lore);
            put(page,logical,display,null);
        }
        put(page,47,adminIconControl(edit),null);
        String ruleLore=Loadouts.fixedMatch(edit.kitKey)?"fixed-lore":BedWars.kit(edit.kitKey)?"bedwars-lore":"lore";
        put(page,51,button("admin-kit-pvp",Map.of(),ruleLore),e->{
            adminCheck(p);
            edit.settle();
            showAdminCursor(p,edit);
            if(e.isRightClick()){
                edit.pvp=PvpRules.read(plugin.getConfig());
                edit.resetMatchSettings();
                page.redrawAdminKit.run();
                return;
            }
            plugin.pvpMenu.admin(p,edit.kitKey,edit.pvp,edit,rules->{
                adminCheck(p);
                edit.pvp=rules;
                page.redrawAdminKit.run();
            });
        });
        if(Loadouts.PIT.equals(edit.kitKey))control(page,AdminKitDraft.WINS_SLOT,"admin-kit-pit-size",Map.of(),e->{
            adminCheck(p);
            edit.settle();
            showAdminCursor(p,edit);
            plugin.lobby.adminPit(p,page.redrawAdminKit);
        });
        else if(draft)control(page,AdminKitDraft.WINS_SLOT,"admin-kit-rogue-locked",Map.of(),null);
        else put(page,AdminKitDraft.WINS_SLOT,button("admin-kit-wins",Map.of("wins",edit.wins),ruleLore),e->{
            adminCheck(p);
            if(!e.isLeftClick()&&!e.isRightClick())return;
            edit.adjustWins(e.isRightClick(),e.isShiftClick());
            page.redrawAdminKit.run();
        });
        control(page,53,"save",Map.of(),e->{
            edit.settle();
            showAdminCursor(p,edit);
            page.redrawAdminKit.run();
            validateKitMaterials(edit.items);
            save.accept(edit);
        });
        back(page,p,previous);
        show(p,page);
    }

    private boolean adminCursor(ItemStack item){
        return !AdminKitDraft.empty(item)&&item.getPersistentDataContainer().has(adminCursorKey,PersistentDataType.BYTE);
    }

    void clearAdminCursor(Player p){
        if(adminCursor(p.getItemOnCursor()))p.setItemOnCursor(null);
    }

    private void showAdminCursor(Player p,AdminKitDraft edit){
        if(edit.carried==null){clearAdminCursor(p);return;}
        var shown=edit.carried.clone();
        shown.editPersistentDataContainer(meta->meta.set(adminCursorKey,PersistentDataType.BYTE,(byte)1));
        p.setItemOnCursor(shown);
    }

    private boolean copyable(ItemStack item){
        return !AdminKitDraft.empty(item)&&!adminCursor(item)&&!plugin.hotbar.owns(item)
                &&!item.getPersistentDataContainer().has(toolKey,PersistentDataType.STRING)&&allowed(item.getType());
    }

    boolean adminKitClick(Player p,Page page,InventoryClickEvent event){
        Integer slot=page.layoutSlots.get(event.getRawSlot());
        if(slot==null&&event.getClickedInventory()==page.inventory)return false;
        if(page.pending)return true;
        if(slot!=null&&slot==47){adminKitIconClick(p,page,event);return true;}
        if(Loadouts.ROGUE.equals(page.adminKit.kitKey))return true;
        ClickType click=event.getClick();
        int source=event.getSlot();
        boolean fromBackpack=event.getClickedInventory() instanceof PlayerInventory&&source>=0&&source<36;
        boolean outside=event.getClickedInventory()==null;
        runAdminKitEdit(p,page,()->{
            AdminKitDraft edit=page.adminKit;
            ItemStack actual=p.getItemOnCursor();
            boolean usingDraftCursor=edit.carried!=null&&adminCursor(actual);
            if(edit.carried!=null&&!usingDraftCursor)edit.settle();
            if(slot!=null){
                if(click==ClickType.SHIFT_LEFT||click==ClickType.SHIFT_RIGHT||click==ClickType.DROP||click==ClickType.CONTROL_DROP){
                    edit.items[slot]=null;
                }else if(click==ClickType.NUMBER_KEY||click==ClickType.SWAP_OFFHAND){
                    ItemStack item=click==ClickType.SWAP_OFFHAND?p.getInventory().getItemInOffHand():p.getInventory().getItem(event.getHotbarButton());
                    if(edit.carried==null&&copyable(item))edit.items[slot]=item.clone();
                }else if(click==ClickType.LEFT){
                    if(usingDraftCursor)edit.place(slot);
                    else if(copyable(actual))edit.items[slot]=actual.clone();
                    else if(!AdminKitDraft.empty(actual))return;
                    else if(AdminKitDraft.empty(edit.items[slot])){page.editAdminItem.accept(slot);return;}
                    else edit.take(slot);
                }else if(click==ClickType.RIGHT){
                    if(usingDraftCursor||copyable(actual))edit.placeOne(slot,usingDraftCursor?edit.carried:actual,usingDraftCursor);
                    else if(AdminKitDraft.empty(actual)){page.editAdminItem.accept(slot);return;}
                }else return;
            }else if((outside||fromBackpack)&&usingDraftCursor&&switch(click){
                case LEFT,RIGHT,WINDOW_BORDER_LEFT,WINDOW_BORDER_RIGHT->true;
                default->false;
            }){
                edit.discard();
            }else if(fromBackpack&&AdminKitDraft.empty(actual)){
                ItemStack item=p.getInventory().getItem(source);
                if(!copyable(item))return;
                if(event.isShiftClick())edit.copyToStorage(item);
                else if(click==ClickType.LEFT||click==ClickType.RIGHT)edit.copy(item);
                else return;
            }else return;
            showAdminCursor(p,edit);
            page.redrawAdminKit.run();
            plugin.audio.play(p,slot==null?"move":page.sounds.getOrDefault(event.getRawSlot(),"move"));
        });
        return true;
    }

    private void adminKitIconClick(Player p,Page page,InventoryClickEvent event){
        runAdminKitEdit(p,page,()->{
            AdminKitDraft edit=page.adminKit;
            ItemStack actual=p.getItemOnCursor();
            boolean usingDraftCursor=edit.carried!=null&&adminCursor(actual);
            if(edit.carried!=null&&!usingDraftCursor)edit.settle();
            ClickType click=event.getClick();
            if(click==ClickType.RIGHT)edit.resetIcon();
            else if(click==ClickType.NUMBER_KEY){
                int hotbar=event.getHotbarButton();
                if(hotbar<0||hotbar>=9)return;
                ItemStack source=p.getInventory().getItem(hotbar);
                if(!copyable(source))return;
                edit.setIcon(source);
            }else if(click==ClickType.SWAP_OFFHAND){
                ItemStack source=p.getInventory().getItemInOffHand();
                if(!copyable(source))return;
                edit.setIcon(source);
            }else if(click==ClickType.LEFT&&usingDraftCursor){
                ItemStack source=edit.carried.clone();
                edit.settle();
                edit.setIcon(source);
            }else if(click==ClickType.LEFT&&copyable(actual))edit.setIcon(actual);
            else if(click==ClickType.LEFT&&AdminKitDraft.empty(actual)){
                catalog(p,"",0,chosen->{edit.setIcon(chosen);showAdminCursor(p,edit);page.redrawAdminKit.run();},page.redrawAdminKit);
                return;
            }else return;
            showAdminCursor(p,edit);
            page.redrawAdminKit.run();
            plugin.audio.play(p,"move");
        });
    }

    void adminKitDrag(Player p,Page page,InventoryDragEvent event){
        if(page.pending||Loadouts.ROGUE.equals(page.adminKit.kitKey))return;
        var targets=new HashMap<Integer,Integer>();
        event.getNewItems().forEach((raw,stack)->{
            Integer slot=page.layoutSlots.get(raw);
            if(AdminKitDraft.isItemSlot(slot))targets.put(slot,stack.getAmount());
        });
        if(targets.isEmpty())return;
        runAdminKitEdit(p,page,()->{
            AdminKitDraft edit=page.adminKit;
            ItemStack actual=p.getItemOnCursor();
            boolean usingDraftCursor=edit.carried!=null&&adminCursor(actual);
            if(!usingDraftCursor&&!copyable(actual))return;
            edit.distribute(usingDraftCursor?edit.carried:actual,targets,usingDraftCursor);
            showAdminCursor(p,edit);
            page.redrawAdminKit.run();
            plugin.audio.play(p,"move");
        });
    }

    private void runAdminKitEdit(Player p,Page page,Runnable action){
        page.pending=true;
        Bukkit.getScheduler().runTask(plugin,()->{
            page.pending=false;
            if(!p.isOnline()||p.isDead()||p.getOpenInventory().getTopInventory().getHolder()!=page)return;
            try {adminCheck(p);action.run();}
            catch(IllegalArgumentException|IllegalStateException ex){plugin.text.error(p,Objects.requireNonNullElse(ex.getMessage(),"操作未成功。"));}
        });
    }

    void editor(Player p,ItemStack[] draft,Runnable check,Consumer<ItemStack[]> save,Runnable previous){
        Page page=page(p,54,"editor",Map.of());
        for(int i=0;i<41;i++){
            final int slot=i;String slotName=position(i);
            ItemStack display=draft[i]==null?item(i<36?Material.GLASS_PANE:Material.GRAY_STAINED_GLASS_PANE,plugin.files.menus.getString("texts.editor-empty"),List.of(),Map.of("slot",slotName)):draft[i].clone();
            var meta=display.getItemMeta();List<Component> lore=new ArrayList<>(meta.lore()==null?List.of():Objects.requireNonNull(meta.lore()));
            plugin.files.menus.getStringList("texts.editor-lore").forEach(s->lore.add(plugin.text.render(s,Map.of("slot",slotName))));meta.lore(lore);display.setItemMeta(meta);
            put(page,i,display,e->{
                Runnable reopen=()->editor(p,draft,check,save,previous);
                if(e.isShiftClick()){draft[slot]=null;reopen.run();}
                else if(e.isRightClick()&&draft[slot]!=null)itemSettings(p,draft,slot,check,reopen);
                else catalog(p,"",0,chosen->{draft[slot]=chosen;reopen.run();},reopen);
            });
        }
        control(page,53,"save",Map.of(),e->{validateKitMaterials(draft);save.accept(draft);});
        back(page,p,previous);show(p,page);
    }
    private void validateKitMaterials(ItemStack[] items){
        for(ItemStack item:items)if(item!=null&&!allowed(item.getType()))throw new IllegalArgumentException("装备包含禁止使用的物品。");
    }
    boolean allowed(Material material){return material.isItem()&&!material.isAir()&&!plugin.getConfig().getStringList("limits.blocked-materials").contains(material.name());}
    void catalog(Player p,String query,int index,Consumer<ItemStack> choose,Runnable previous){
        var items=new ArrayList<FreeKit.Choice>();
        var seen=EnumSet.noneOf(Material.class);
        for(String id:plugin.files.menus.getStringList("party-ui.catalog")){
            Material mat=Material.matchMaterial(id);
            if(mat==null||!seen.add(mat)||!allowed(mat))continue;
            if(KitItems.POTION_FORMS.contains(mat)||mat==Material.OMINOUS_BOTTLE){
                plugin.freeKit.brews().stream().filter(c->c.item().getType()==mat).findFirst().ifPresent(items::add);
            }else items.add(new FreeKit.Choice(id,0,plugin.itemNames.getOrDefault(mat.name(),id),new ItemStack(mat)));
        }
        for(var c:plugin.freeKit.brews()){
            // Owner-facing survival catalogue excludes creative-only Luck and blank brewing arrows.
            if(c.id().endsWith("/LUCK")||c.id().matches("TIPPED_ARROW/(AWKWARD|THICK|MUNDANE)"))continue;
            if(KitItems.POTION_FORMS.contains(c.item().getType())||c.item().getType()==Material.OMINOUS_BOTTLE){
                if(!items.contains(c))items.add(c);
            }else if(seen.add(c.item().getType()))items.add(c);
        }
        var all=items.stream().filter(c->query.isEmpty()||c.matches(query)).toList();
        int current=validPage(index,all.size());
        Page page=page(p,54,"catalog",Map.of("page",current+1));int slot=0;
        for(var c:pageItems(all,current)){
            var icon=c.item().clone();
            if(KitItems.POTION_FORMS.contains(icon.getType())||icon.getType()==Material.OMINOUS_BOTTLE)
                icon.editMeta(meta->meta.displayName(plugin.text.parse("&f"+c.name())));
            put(page,slot++,icon,e->choose.accept(c.item().clone()));
        }
        paging(page,p,current,all.size(),i->catalog(p,query,i,choose,previous),previous);
        control(page,48,"search",Map.of(),e->plugin.input.ask(p,"物品关键字",value->catalog(p,value,0,choose,previous),()->catalog(p,query,current,choose,previous)));show(p,page);
    }
    void itemSettings(Player p,ItemStack[] draft,int slot,Runnable check,Runnable previous){
        ItemStack item=draft[slot];Page page=page(p,27,"item",Map.of());ItemStack shown=item.clone();
        Runnable reopen=()->itemSettings(p,draft,slot,check,previous);
        var hint=new ArrayList<>(Objects.requireNonNullElse(shown.lore(),List.<Component>of()));
        plugin.files.menus.getStringList("room-choice.item").forEach(line->hint.add(plugin.text.render(line,Map.of("slot",draft.length==27?"盒内 "+(slot+1):position(slot)))));
        shown.lore(hint);put(page,4,shown,null);
        if(item.getMaxStackSize()>1)control(page,10,"amount",Map.of("value",item.getAmount()),e->plugin.input.ask(p,"数量",v->{int n=Integer.parseInt(v);if(n<1||n>item.getMaxStackSize())throw new IllegalArgumentException("数量必须为 1～"+item.getMaxStackSize());item.setAmount(n);reopen.run();},reopen));
        if (StudioKits.isBox(item.getType())) control(page,11,"box",Map.of(),e->{
            var inside=new ItemStack[27];
            var stored=item.getData(io.papermc.paper.datacomponent.DataComponentTypes.CONTAINER);
            if(stored!=null){
                var current=stored.contents();
                for(int i=0;i<Math.min(current.size(),27);i++)if(!current.get(i).isEmpty())inside[i]=current.get(i).clone();
            }
            boxEditor(p,inside,check,()->{StudioKits.setContents(item,inside);reopen.run();});
        });
        if(item.getType()==Material.CROSSBOW){
            var loaded=((org.bukkit.inventory.meta.CrossbowMeta)item.getItemMeta()).getChargedProjectiles();
            var ammo=List.of(Material.ARROW,Material.SPECTRAL_ARROW,Material.TIPPED_ARROW,Material.FIREWORK_ROCKET);
            int current=loaded.isEmpty()?0:ammo.indexOf(loaded.getFirst().getType())+1;
            var names=plugin.files.menus.getStringList("texts.ammo");
            control(page,11,"charge",Map.of("value",names.get(current)),e->{
                int next=Math.floorMod(current+(e.isRightClick()?-1:1),5);
                if(next==3){ammoPage(p,item,0,reopen);return;}
                StudioKits.loadBow(item,next==0?null:new ItemStack(ammo.get(next-1)));
                reopen.run();
            });
        }
        var wear = KitItems.Durability.read(item);
        if (wear != null) {
            control(page,15,"max-durability",Map.of("value",wear.max()),e->plugin.input.ask(p,"最大耐久",v->{
                int max=Integer.parseInt(v);
                new KitItems.Durability(max,wear.current()==wear.max()?max:Math.min(max,wear.current())).apply(item);
                reopen.run();
            },reopen));
            control(page,16,"durability",Map.of("value",wear.current()),e->plugin.input.ask(p,"当前耐久",v->{
                new KitItems.Durability(wear.max(),Integer.parseInt(v)).apply(item);
                reopen.run();
            },reopen));
        }
        if(FreeKitDialog.hasEnchantmentsToEdit(plugin,item))
            control(page,12,"enchant",Map.of(),e->editEnchantments(p,draft,slot,check,reopen));
        control(page,14,"remove",Map.of(),e->{draft[slot]=null;previous.run();});back(page,p,previous);show(p,page);
    }
    private void ammoPage(Player p, ItemStack bow,int index,Runnable back){
        var variants=plugin.freeKit.brews().stream().filter(c->c.item().getType()==Material.TIPPED_ARROW).toList();
        Page view=page(p,54,"ammo",Map.of());int n=0;
        for(var choice:pageItems(variants,index)){
            ItemStack icon=choice.item().clone();
            icon.editMeta(m->m.displayName(plugin.text.parse("&f"+choice.name())));
            put(view,n++,icon,e->{StudioKits.loadBow(bow,choice.item().clone());back.run();});
        }
        paging(view,p,index,variants.size(),i->ammoPage(p,bow,i,back),back);
        show(p,view);
    }
    private void boxEditor(Player p,ItemStack[] inside,Runnable check,Runnable back){
        Page view=page(p,36,"box",Map.of());
        Runnable reopen=()->boxEditor(p,inside,check,back);
        for(int i=0;i<27;i++){
            final int slot=i;
            if(inside[i]!=null)view.filledSlots.add(i);
            ItemStack icon=inside[i]==null?button("box-empty",Map.of()):inside[i].clone();
            put(view,i,icon,e->{
                if(e.isShiftClick()){inside[slot]=null;reopen.run();}
                else if(e.isRightClick()&&inside[slot]!=null)itemSettings(p,inside,slot,check,reopen);
                else catalog(p,"",0,chosen->{
                    if(StudioKits.isBox(chosen.getType()))throw new IllegalArgumentException(plugin.files.menus.getString("texts.nested"));
                    inside[slot]=chosen;reopen.run();
                },reopen);
            });
        }
        back(view,p,back);show(p,view);
    }
    boolean editingEnchantments(Player p){
        return enchantmentEdits.containsKey(p.getUniqueId());
    }

    void cancelEnchantmentEdit(Player p){
        enchantmentEdits.remove(p.getUniqueId());
    }

    private void editEnchantments(Player p,ItemStack[] draft,int slot,Runnable check,Runnable reopen){
        check.run();
        UUID owner=p.getUniqueId();
        ItemStack original=draft[slot];
        ItemStack snapshot=original.clone();
        var settings=plugin.files.menus;
        Object token=new Object();
        p.closeInventory();
        enchantmentEdits.put(owner,token);
        BooleanSupplier active=()->{
            if(enchantmentEdits.get(owner)!=token)return false;
            try{
                if(p.isOnline()&&!p.isDead()&&settings==plugin.files.menus
                        &&draft[slot]==original&&snapshot.equals(original)){
                    check.run();
                    return true;
                }
            }catch(IllegalArgumentException ignored){
                // The player lost permission or the editor no longer belongs to their room.
            }
            enchantmentEdits.remove(owner,token);
            return false;
        };
        Runnable back=()->{
            if(enchantmentEdits.remove(owner,token))reopen.run();
        };
        String slotName=draft.length==27?"盒内 "+(slot+1):position(slot);
        try{
            FreeKitDialog.showEnchantments(plugin,p,snapshot,slotName,active,edited->{
                draft[slot]=edited;
                back.run();
            },back);
        }catch(RuntimeException ex){
            back.run();
            throw ex;
        }
    }
    ItemStack tool(String name,String action,Material model){ItemStack stack=item(Material.PAPER,"&e"+name,List.of(),Map.of());var meta=stack.getItemMeta();meta.setItemModel(NamespacedKey.minecraft(model.name().toLowerCase(Locale.ROOT)));meta.getPersistentDataContainer().set(toolKey,PersistentDataType.STRING,action);stack.setItemMeta(meta);return stack;}
    static void require(Player p,String permission){if(!p.hasPermission(permission))throw new IllegalArgumentException("你没有使用此功能的权限。");}
}
