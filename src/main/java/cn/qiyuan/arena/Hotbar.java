package cn.qiyuan.arena;

import java.io.File;
import java.util.*;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** Slot overlays preserve the owner's items before giving protected navigation items. */
final class Hotbar {
    private final ArenaPlugin plugin;
    private final NamespacedKey key;
    private final Map<UUID,String> active=new HashMap<>();
    private final Map<UUID,Map<String,Integer>> settled=new HashMap<>();
    private final Map<UUID,Set<Integer>> reserved=new HashMap<>();
    private final Set<UUID> scheduled=new HashSet<>();
    private final Set<UUID> grouped=new HashSet<>();
    private final Map<UUID,Integer> partySize=new HashMap<>();
    private final Map<UUID,Long> clicks=new HashMap<>();
    Hotbar(ArenaPlugin plugin){this.plugin=plugin;key=new NamespacedKey(plugin,"hotbar-action");}
    File file(Player p){return new File(plugin.getDataFolder(),"hotbar-recovery/"+p.getUniqueId()+".yml");}
    boolean owns(ItemStack item){return item!=null&&item.hasItemMeta()&&item.getItemMeta().getPersistentDataContainer().has(key,PersistentDataType.STRING);}
    boolean locked(Player p){return active.containsKey(p.getUniqueId());}
    static Material wornMaterial(int slot,Key model){
        if(slot<36||slot>39||model==null||!model.namespace().equals("minecraft"))return Material.PAPER;
        Material type=Material.matchMaterial(model.value());
        return type!=null&&FreeKit.fits(slot,type)?type:Material.PAPER;
    }
    private static ItemStack lobbyEquipment(int slot,ItemStack icon){
        // Resolve after Studio's permutation. Switching type preserves the owner's
        // display components and our recovery marker, and adds native armor data.
        Material type=wornMaterial(slot,icon.getData(DataComponentTypes.ITEM_MODEL));
        if(type==Material.PAPER)return icon;
        ItemStack armor=icon.withType(type);
        armor.setAmount(1);
        armor.editMeta(meta->meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES));
        return armor;
    }
    void markLoan(ItemStack item,String action){
        item.editMeta(meta->meta.getPersistentDataContainer().set(key,PersistentDataType.STRING,"loan:"+action));
    }
    boolean loan(ItemStack item){
        return owns(item)&&item.getItemMeta().getPersistentDataContainer().getOrDefault(key,PersistentDataType.STRING,"").startsWith("loan:");
    }
    boolean loan(ItemStack item,String action){
        return loan(item)&&action(item).equals("loan:"+action);
    }
    private String action(ItemStack stack){
        return owns(stack)?stack.getPersistentDataContainer().getOrDefault(key,PersistentDataType.STRING,""):"";
    }
    private NamespacedKey position(String name){
        return new NamespacedKey(plugin,"position."+name.replace(':','.'));
    }
    private static boolean empty(ItemStack stack){return stack==null||stack.isEmpty();}
    private boolean movable(ItemStack stack){return empty(stack)||owns(stack)&&!loan(stack);}
    boolean move(Player p,org.bukkit.event.inventory.InventoryClickEvent e){
        if(e.getClickedInventory()!=p.getInventory()||e.getSlot()<0||e.getSlot()>=36
                ||e.getView().getTopInventory().getType()!=org.bukkit.event.inventory.InventoryType.CRAFTING)return false;
        var current=e.getCurrentItem();var cursor=e.getCursor();
        if(e.getHotbarButton()>=0&&e.getHotbarButton()<9)cursor=p.getInventory().getItem(e.getHotbarButton());
        if(!movable(current)||!movable(cursor)||!owns(current)&&!owns(cursor))return false;
        return switch(e.getAction()){
            case PICKUP_ALL,PICKUP_HALF,PICKUP_ONE,PICKUP_SOME,PLACE_ALL,PLACE_ONE,PLACE_SOME,
                 SWAP_WITH_CURSOR,HOTBAR_SWAP->!e.isShiftClick()&&e.getClick()!=org.bukkit.event.inventory.ClickType.SWAP_OFFHAND
                     &&(empty(current)||current.getAmount()==1||e.isLeftClick()||e.getHotbarButton()>=0)
                     &&(empty(cursor)||cursor.getAmount()==1||e.isLeftClick()||e.getHotbarButton()>=0);
            default->false;
        };
    }
    boolean reserved(Player p,int slot){
        return reserved.getOrDefault(p.getUniqueId(),Set.of()).contains(slot);
    }
    boolean canDrag(Player p,org.bukkit.event.inventory.InventoryDragEvent e){
        if(e.getRawSlots().size()!=1||!owns(e.getOldCursor())||loan(e.getOldCursor())||e.getOldCursor().getAmount()!=1)return false;
        int raw=e.getRawSlots().iterator().next(),slot=e.getView().convertSlot(raw);
        return e.getView().getType()==org.bukkit.event.inventory.InventoryType.CRAFTING
            &&e.getView().getInventory(raw)==p.getInventory()&&slot>=0&&slot<36&&empty(p.getInventory().getItem(slot));
    }
    void observe(Player p){
        if(scheduled.add(p.getUniqueId()))Bukkit.getScheduler().runTask(plugin,()->{
            scheduled.remove(p.getUniqueId());
            if(p.isOnline()&&locked(p))remember(p);
        });
    }
    private void remember(Player p){
        var old=settled.get(p.getUniqueId());
        if(old==null||owns(p.getItemOnCursor()))return;
        var current=new LinkedHashMap<String,Integer>();
        for(int i=0;i<36;i++){
            String name=action(p.getInventory().getItem(i));
            if(!name.isEmpty()&&current.put(name,i)!=null)return;
        }
        if(!old.keySet().equals(current.keySet())||current.equals(old))return;
        current.forEach((name,slot)->{
            if(!slot.equals(old.get(name)))p.getPersistentDataContainer().set(position(name),PersistentDataType.INTEGER,slot);
        });
        settled.put(p.getUniqueId(),current);
    }
    void finishMove(Player p){
        var cursor=p.getItemOnCursor();
        if(owns(cursor)&&!loan(cursor)){
            int prior=settled.getOrDefault(p.getUniqueId(),Map.of()).getOrDefault(action(cursor),-1);
            if(prior<0||!empty(p.getInventory().getItem(prior))){
                prior=-1;
                for(int i=0;i<36;i++)if(empty(p.getInventory().getItem(i))){prior=i;break;}
            }
            if(prior>=0){p.setItemOnCursor(null);p.getInventory().setItem(prior,cursor);}
        }
        remember(p);
    }
    private void applyPositions(Player p,Map<Integer,ItemStack> shown,String context){
        var original=new LinkedHashMap<>(shown);
        var pending=new ArrayList<Integer>();
        for(var entry:original.entrySet()){
            int i=entry.getKey();
            if(i<36&&action(entry.getValue()).startsWith(context+":")){shown.remove(i);pending.add(i);}
        }
        var data=p.getPersistentDataContainer();
        for(var it=pending.iterator();it.hasNext();){
            int i=it.next();ItemStack item=original.get(i);
            int dest=data.getOrDefault(position(action(item)),PersistentDataType.INTEGER,-1);
            if(dest>=0&&dest<36&&!shown.containsKey(dest)){shown.put(dest,item);it.remove();}
        }
        for(int i:pending){
            int dest=i;
            if(shown.containsKey(dest)){dest=0;while(dest<36&&shown.containsKey(dest))dest++;}
            if(dest>=36)throw new IllegalStateException("快捷栏位置不足。");
            shown.put(dest,original.get(i));
        }
    }
    void release(Player p){
        if(plugin.profiles!=null)plugin.profiles.recall(p);
        finishMove(p);settled.remove(p.getUniqueId());reserved.remove(p.getUniqueId());
        active.remove(p.getUniqueId());partySize.remove(p.getUniqueId());grouped.remove(p.getUniqueId());clicks.remove(p.getUniqueId());File f=file(p);
        if(!f.isFile())return;
        var saved=YamlConfiguration.loadConfiguration(f);
        // The player may have moved an overlay to a slot absent from the recovery file.
        for(int index=0;index<41;index++)if(owns(p.getInventory().getItem(index)))p.getInventory().setItem(index,null);
        if(owns(p.getItemOnCursor()))p.setItemOnCursor(null);
        for(String slot:saved.getKeys(false)){
            int index=Integer.parseInt(slot);ItemStack current=p.getInventory().getItem(index);
            if(owns(current)||current==null||current.isEmpty())p.getInventory().setItem(index,saved.getItemStack(slot));
        }
        p.saveData();
        try{java.nio.file.Files.delete(f.toPath());}catch(java.io.IOException e){throw new IllegalStateException("快捷栏物品恢复记录无法移除",e);}
    }
    void refresh(Player p){refresh(p,"party".equals(active.get(p.getUniqueId())));}
    static boolean partyActionVisible(String action,boolean leader,int members,boolean create){
        return switch(action){
            case "invite","leave","back" -> true;
            case "pvp","monsters" -> leader&&create;
            default -> false;
        };
    }
    private void refresh(Player p,boolean partyPage){
        String context="";Room r=plugin.games.room(p);
        if(plugin.files.hotbar.getBoolean("enabled")&&!p.isDead()&&!plugin.maps.editors.containsKey(p.getUniqueId())){
            if(r==null){if(p.hasPermission("arena.use")&&p.getWorld()==plugin.games.lobbySpawn().getWorld())context="lobby";}
        }
        boolean team=plugin.parties.exists(p.getUniqueId());
        var id=p.getUniqueId();
        var members=plugin.parties.group(id);
        boolean party=partyPage&&team&&context.equals("lobby");
        String current=party?"party":context;
        if(Objects.equals(active.get(id),current)&&team==grouped.contains(id)&&(!party||partySize.getOrDefault(id,0)==members.size()))return;
        if(context.isEmpty()&&!locked(p)&&!file(p).isFile())return;
        release(p);if(context.isEmpty())return;
        var entries=plugin.files.hotbar.getConfigurationSection(context);if(entries==null)return;
        var style=Studio.page(plugin,"hotbar-"+context,9);
        var inventory=Studio.page(plugin,"hotbar-"+context,41);
        if(inventory!=null)style=inventory;
        int capacity=inventory==null?9:41;
        var order=Studio.order(style,capacity);
        int[] display=new int[capacity];for(int i=0;i<capacity;i++)display[order[i]]=i;
        var saved=new YamlConfiguration();
        var shown=new LinkedHashMap<Integer,ItemStack>();
        for(String name:entries.getKeys(false)){
            var c=entries.getConfigurationSection(name);if(c==null)continue;
            if(context.equals("waiting")&&r!=null&&r.matchMode>=0&&!name.equals("leave")&&!name.equals("settings"))continue;
            if(context.equals("lobby")&&name.equals("create")&&!p.hasPermission("arena.create"))continue;
            ItemStack item=plugin.menus.item(Objects.requireNonNull(Material.matchMaterial(c.getString("material","PAPER"))),c.getString(team&&name.equals("party")?"active-name":"name",name),c.getStringList("lore"),Map.of());
            int logical=c.getInt("slot");
            var settings=Studio.item(style,logical);
            if(settings!=null&&settings.getBoolean("decoration"))continue;
            item=Studio.icon(plugin,item,settings);
            if(item==null)continue;
            Studio.styleText(plugin,p,display[logical],item,settings);
            var meta=item.getItemMeta();meta.getPersistentDataContainer().set(key,PersistentDataType.STRING,context+":"+name);item.setItemMeta(meta);
            if(name.equals("browse")&&context.equals("lobby")){
                item=item.withType(Material.IRON_SPEAR);
                item.setAmount(1);
                item.setData(DataComponentTypes.ITEM_MODEL,Key.key(c.getString("item-model","minecraft:writable_book")));
                item.addUnsafeEnchantment(org.bukkit.enchantments.Enchantment.LUNGE,Math.clamp(c.getInt("lunge",3),1,3));
                item.editMeta(m->m.setEnchantmentGlintOverride(true));
            }
            shown.put(display[logical],item);
        }
        for(int logical=0;logical<capacity;logical++){
            var settings=Studio.item(style,logical);
            if(settings==null||!settings.getBoolean("decoration"))continue;
            var button=Studio.icon(plugin,null,settings);
            if(button==null)continue;
            Studio.styleText(plugin,p,display[logical],button,settings);
            var meta=button.getItemMeta();
            meta.getPersistentDataContainer().set(key,PersistentDataType.STRING,context+":custom-"+logical);
            button.setItemMeta(meta);shown.put(display[logical],button);
        }
        applyPositions(p,shown,"lobby");
        if(party){
            // Keep the lobby overlay for slots 9..40. Only the nine hand slots change pages.
            shown.keySet().removeIf(i->i<9);
            var section=Objects.requireNonNull(plugin.files.hotbar.getConfigurationSection("party"));
            var page=Studio.page(plugin,"hotbar-party",9);
            int[] layout=Studio.order(page,9);
            for(String name:section.getKeys(false)){
                if(!partyActionVisible(name,members.getFirst().equals(id),members.size(),
                        p.hasPermission("arena.create")))continue;
                var cfg=Objects.requireNonNull(section.getConfigurationSection(name));
                int logical=cfg.getInt("slot"),physical=0;
                while(layout[physical]!=logical)physical++;
                var settings=Studio.item(page,logical);
                boolean disband=name.equals("leave")&&plugin.parties.leader(id);
                var entry=plugin.menus.item(Material.valueOf(cfg.getString("material","PAPER").toUpperCase(Locale.ROOT)),
                        cfg.getString(disband?"leader-name":"name",name),cfg.getStringList(disband?"leader-lore":"lore"),Map.of());
                var button=Studio.icon(plugin,entry,settings);
                if(button==null)continue;
                Studio.styleText(plugin,p,physical,button,settings);
                button.editMeta(meta->meta.getPersistentDataContainer().set(key,PersistentDataType.STRING,"party:"+name));
                shown.put(physical,button);
            }
            applyPositions(p,shown,"party");
            for(int i=0;i<9;i++)shown.putIfAbsent(i,null);
        }
        shown.replaceAll((slot,item)->item==null?null:lobbyEquipment(slot,item));
        var initial=new LinkedHashMap<String,Integer>();
        var protectedSlots=new HashSet<Integer>();
        for(int slot:shown.keySet()){
            if(slot<36&&shown.get(slot)!=null)initial.put(action(shown.get(slot)),slot);
            ItemStack previous=p.getInventory().getItem(slot);
            if(!empty(previous))protectedSlots.add(slot);
            saved.set(String.valueOf(slot),previous==null?new ItemStack(Material.AIR):previous.clone());
        }
        FilesConfig.atomic(file(p),saved);
        shown.forEach((index,value)->p.getInventory().setItem(index,value));
        settled.put(id,initial);reserved.put(id,protectedSlots);
        active.put(id,current);if(party)partySize.put(id,members.size());if(team)grouped.add(p.getUniqueId());
    }
    boolean use(Player p,ItemStack item,boolean right){return use(p,item,right,p.isSneaking());}
    boolean isChallenge(Player p){
        var item=p.getInventory().getItemInMainHand();
        return "lobby".equals(active.get(p.getUniqueId()))&&owns(item)
                &&"lobby:create".equals(item.getItemMeta().getPersistentDataContainer().get(key,PersistentDataType.STRING));
    }
    void challenge(Player p,Player opponent){
        if(isChallenge(p))use(p,p.getInventory().getItemInMainHand(),true,p.isSneaking(),opponent);
    }
    boolean use(Player p,ItemStack item,boolean right,boolean shift){return use(p,item,right,shift,null);}
    private boolean use(Player p,ItemStack item,boolean right,boolean shift,Player opponent){
        if(!owns(item))return false;
        if(!p.hasPermission("arena.use")&&plugin.games.room(p)==null)return true;
        String action=item.getItemMeta().getPersistentDataContainer().get(key,PersistentDataType.STRING);
        Room r=plugin.games.room(p);String context=active.get(p.getUniqueId());
        if(action==null||context==null||!action.startsWith(context+":"))return true;
        int logical=action.matches("(lobby|waiting):custom-[0-9]{1,2}")?Integer.parseInt(action.substring(action.lastIndexOf('-')+1)):plugin.files.hotbar.getInt(action.replace(':','.')+".slot",-1);
        var inventory=Studio.page(plugin,"hotbar-"+context,41);
        var style=Studio.item(inventory==null?Studio.page(plugin,"hotbar-"+context,9):inventory,logical);
        String target=Studio.action(style,right,shift);
        if(!right&&target.equals("native")||target.equals("none"))return true;
        long now=System.currentTimeMillis();if(now-clicks.getOrDefault(p.getUniqueId(),0L)<200)return true;clicks.put(p.getUniqueId(),now);
        String sound=plugin.files.hotbar.getString(action.replace(':','.')+".sound","click");
        if(!target.equals("native"))Studio.route(plugin,p,null,target);
        else switch(action){
            case "lobby:party"->{
                if(!plugin.parties.exists(p.getUniqueId()))plugin.parties.create(p);
                refresh(p,true);
            }
            case "party:invite"->plugin.lobby.party(p,false);
            case "party:pvp"->plugin.lobby.enter(p,2,null);
            case "party:monsters"->plugin.lobby.enter(p,4,null);
            case "party:back"->refresh(p,false);
            case "party:leave"->plugin.lobby.leaveParty(p);
            case "lobby:browse"->plugin.menus.main(p);
            case "lobby:quick"->plugin.lobby.enter(p,0,null);
            case "lobby:create"->plugin.lobby.enter(p,1,opponent);
            case "waiting:ready"->{if(r!=null){if(r.matchMode>=0)plugin.menus.room(p,r);else plugin.games.ready(p);}}
            case "waiting:settings"->{if(r!=null)plugin.menus.settings(p,r);}
            case "waiting:leave"->plugin.games.leave(p,false);
            default->{ }
        }
        // Rebuilding the overlay must not clear this click's debounce.
        clicks.put(p.getUniqueId(),now);
        plugin.audio.override(p,style!=null&&style.isString("sound")?style.getString("sound"):sound);
        return true;
    }
    void reload(){for(Player p:Bukkit.getOnlinePlayers()){release(p);refresh(p);}}
    void close(){for(Player p:Bukkit.getOnlinePlayers())release(p);}
}
