package cn.qiyuan.arena;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;
import java.util.TreeMap;
import org.bukkit.inventory.ItemStack;

/** The editable kit and its temporary cursor are isolated from the administrator's inventory. */
final class AdminKitDraft {
    static final int SIZE=41;
    final ItemStack[] items;
    final ItemStack defaultIcon;
    ItemStack icon;
    boolean customIcon;
    String kitKey;
    PvpRules pvp;
    static final int WINS_SLOT=45;
    int wins;
    private int inheritedWins;
    Pool soloPool=Pool.DEFAULT,duoPool=Pool.DEFAULT;
    final Set<String> disabledSoloMaps=new java.util.LinkedHashSet<>();
    final Set<String> disabledDuoMaps=new java.util.LinkedHashSet<>();

    enum Pool {
        DEFAULT,ROUND,MACE,CRYSTAL,FLOOR;
        static Pool read(ConfigurationSection kits,String kit,boolean duo){
            if(Loadouts.fixedMatch(kit))return DEFAULT;
            String key=kits.getString("admin-map-type."+kit+(duo?".duo":".solo"),"DEFAULT");
            try{
                Pool pool=valueOf(key.toUpperCase(Locale.ROOT));
                return duo&&pool==ROUND?DEFAULT:pool;
            }catch(IllegalArgumentException ex){return DEFAULT;}
        }
        Games.LargeMode resolve(Games.LargeMode stock){
            return switch(this){
                case DEFAULT -> stock;
                case ROUND -> null;
                case MACE -> Games.LargeMode.MACE;
                case CRYSTAL -> Games.LargeMode.CRYSTAL;
                case FLOOR -> null; // Generated terrain has no template preset.
            };
        }
        static List<Pool> choices(boolean duo){
            return duo?List.of(DEFAULT,MACE,CRYSTAL,FLOOR):List.of(DEFAULT,ROUND,MACE,CRYSTAL,FLOOR);
        }
        Pool cycle(boolean duo,boolean reverse){
            var choices=choices(duo);
            return choices.get(Math.floorMod(choices.indexOf(this)+(reverse?-1:1),choices.size()));
        }
    }

    static List<String> blocked(ConfigurationSection kits,String kit,boolean duo){
        if(Loadouts.fixedMatch(kit))return List.of();
        String root="admin-disabled-maps."+kit;
        return kits.getStringList(kits.isList(root)?root:root+(duo?".duo":".solo"));
    }
    void loadMatchSettings(ConfigurationSection config,ConfigurationSection kits,String kit){
        kitKey=kit;
        inheritedWins=MatchFlow.defaultWins(config,kit);
        wins=MatchFlow.kitWins(config,kits,kit);
        soloPool=Pool.read(kits,kit,false);
        duoPool=Pool.read(kits,kit,true);
        disabledSoloMaps.clear();
        disabledDuoMaps.clear();
        disabledSoloMaps.addAll(blocked(kits,kit,false));
        disabledDuoMaps.addAll(blocked(kits,kit,true));
    }
    void saveMatchSettings(ConfigurationSection kits){
        // Preserve historical settings without allowing them to change fixed-mode arenas or scores.
        if(Loadouts.fixedMatch(kitKey))return;
        kits.set("admin-rounds-to-win."+kitKey,wins==inheritedWins?null:wins);
        String root="admin-disabled-maps."+kitKey;
        if(kits.isList(root))kits.set(root,null);
        for(boolean duo:List.of(false,true)){
            String suffix=duo?".duo":".solo";
            Pool pool=duo?duoPool:soloPool;
            var disabled=duo?disabledDuoMaps:disabledSoloMaps;
            kits.set(root+suffix,disabled.isEmpty()?null:List.copyOf(disabled));
            kits.set("admin-map-type."+kitKey+suffix,pool==Pool.DEFAULT?null:pool.name());
        }
    }
    void resetMatchSettings(){
        wins=inheritedWins;
        soloPool=duoPool=Pool.DEFAULT;
        disabledSoloMaps.clear();
        disabledDuoMaps.clear();
    }
    void adjustWins(boolean right,boolean shift){
        if(Loadouts.fixedMatch(kitKey))return;
        wins=Math.clamp(wins+(right?-1:1)*(shift?5:1),1,99);
    }
    boolean canDisable(String id,List<String> pool,Set<String> disabled){
        return pool.contains(id)&&pool.stream().anyMatch(k->!id.equals(k)&&!disabled.contains(k));
    }
    ItemStack carried;
    private int origin=-1;

    AdminKitDraft(ItemStack[] items) {
        this(items,null,false,null);
    }

    AdminKitDraft(ItemStack[] items,ItemStack icon,boolean customIcon,ItemStack defaultIcon) {
        if(items.length!=SIZE)throw new IllegalArgumentException("装备槽位数量无效。");
        this.items=Games.cloneItems(items);
        this.defaultIcon=clone(defaultIcon);
        this.icon=clone(customIcon?icon:defaultIcon);
        this.customIcon=customIcon&&!empty(this.icon);
    }

    static boolean empty(ItemStack item){return item==null||item.isEmpty();}
    static boolean isItemSlot(Integer slot){return slot!=null&&slot>=0&&slot<SIZE;}

    void take(int slot){
        carried=items[slot];
        items[slot]=null;
        origin=slot;
    }

    void copy(ItemStack item){
        carried=item.clone();
        origin=-1;
    }

    boolean copyToStorage(ItemStack item){
        for(int slot=0;slot<36;slot++)if(empty(items[slot])){
            items[slot]=item.clone();
            return true;
        }
        return false;
    }

    void place(int slot){
        ItemStack previous=items[slot];
        if(slot==origin){settle();return;}
        // A partially filled origin can no longer hold the item displaced by a swap.
        if(origin>=0&&!empty(items[origin])&&!empty(previous))return;
        items[slot]=carried;
        if(origin>=0&&!empty(previous))items[origin]=previous;
        discard();
    }

    void placeOne(int slot,ItemStack source,boolean usingDraftCursor){
        ItemStack item=items[slot];
        if(!empty(item)&&(!item.isSimilar(source)||item.getAmount()>=item.getMaxStackSize()))return;
        items[slot]=source.asQuantity(empty(item)?1:item.getAmount()+1);
        if(usingDraftCursor)consume(1);
    }

    void distribute(ItemStack source,Map<Integer,Integer> amounts,boolean usingDraftCursor){
        int placed=0;
        for(var entry:new TreeMap<>(amounts).entrySet()){
            int slot=entry.getKey();
            if(!empty(items[slot]))continue;
            int amount=Math.min(Math.min(entry.getValue(),source.getMaxStackSize()),source.getAmount()-placed);
            if(amount<=0)break;
            items[slot]=source.asQuantity(amount);
            placed+=amount;
        }
        if(usingDraftCursor)consume(placed);
    }

    private void consume(int amount){
        if(amount>=carried.getAmount())discard();
        else carried=carried.asQuantity(carried.getAmount()-amount);
    }

    void settle(){
        if(carried!=null&&origin>=0){
            ItemStack previous=items[origin];
            if(empty(previous))items[origin]=carried;
            else previous.setAmount(previous.getAmount()+carried.getAmount());
        }
        discard();
    }

    void discard(){carried=null;origin=-1;}

    void setIcon(ItemStack item){
        if(empty(item))throw new IllegalArgumentException("Kit 图标不能为空。");
        icon=item.clone();
        customIcon=true;
    }

    void resetIcon(){
        icon=clone(defaultIcon);
        customIcon=false;
    }

    private static ItemStack clone(ItemStack item){return empty(item)?null:item.clone();}
}
