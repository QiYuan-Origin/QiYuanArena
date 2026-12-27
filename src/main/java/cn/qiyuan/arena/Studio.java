package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import java.util.function.Consumer;

/** Translates logical button slots into presentation slots. Never pass these icons to gameplay. */
final class Studio {
    private Studio(){}
    static final Set<String> SOUNDS=Set.of("open","back","click","tab","map","kit","move","undo","save",
            "invite","queue","ready","error","countdown","start","close","silent");
    static final List<String> TRIGGERS=List.of("left","right","shiftLeft","shiftRight");
    static final Set<String> TARGETS=Set.of("arena-preferences","arena-main","main","rooms","arena-atlas","arena-watch","arena-watch-queue","arena-watch-special","arena-special","rogue-loadouts","arena-watch-modes",
            "layout-edit","free-kit-editor","admin-kit-categories","admin-kits","admin-kits-special","arena-settings-queue","arena-settings-duel",
            "arena-settings-team","arena-settings-monsters",
            "arena-match-settings","arena-match-rules","arena-match-maps");
    static boolean validAction(String action,ConfigurationSection pages,int size){
        if(Set.of("none","native","close","back").contains(action))return true;
        if(action.matches("slot:(0|[1-9][0-9]?)"))return Integer.parseInt(action.substring(5))<size;
        return TARGETS.contains(action)||action.matches("custom-[a-z0-9-]{1,40}")&&pages.getBoolean(action+".custom");
    }
    static int capacity(ConfigurationSection page,int size){return page!=null&&page.contains("rows")?54:size;}
    // Only the old five-row team template put a deleted #0 over the Team Kit.
    // Leave custom orders, owner deletions and unrelated pages untouched.
    static void migrateTeamMenus(ConfigurationSection config){
        var split=config.getConfigurationSection("pages.arena-team-split");
        if(split!=null&&blankPane(item(split,52)))split.set("slots.52",null);
        var partyEntry=config.getConfigurationSection("pages.main.slots.22");
        if(partyEntry!=null&&partyEntry.isList("lore")){
            var lore=partyEntry.getStringList("lore");
            if(Collections.replaceAll(lore,"&8- &7两人组队，对战另一支队伍","&8- &7红蓝分队或 FFA 自由混战"))
                partyEntry.set("lore",lore);
        }
        migrateSpecialButton(config.getConfigurationSection("pages.arena-main.slots.42"));
        if(!config.contains("pages.arena-team-kits")){
            var picker=config.createSection("pages.arena-team-kits");
            picker.set("size",36);
            var order=new ArrayList<>(java.util.stream.IntStream.range(0,36).boxed().toList());
            Collections.rotate(order.subList(20,23),-1);
            picker.set("order",order);
        }
        var page=config.getConfigurationSection("pages.arena-settings-team");
        if(page==null||page.getInt("size")!=54||page.getInt("rows")!=5||!page.getIntegerList("order").equals(List.of(
                38,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,0,21,22,23,24,25,26,
                27,28,48,30,53,32,33,34,35,45,46,47,52,31,50,51,29,49,36,37,20,39,40,41,42,43,44)))return;
        var gaps=List.of(0,3,5,48,50,52,53);
        for(int slot:gaps){
            var entry=item(page,slot);
            if(entry==null||!entry.getValues(false).equals(Map.of("deleted",true)))return;
        }
        if(item(page,20)!=null||item(page,31)!=null||item(page,38)!=null)return;
        var start=item(page,49);
        if(start!=null&&start.getKeys(false).equals(Set.of("model"))&&
                start.getString("model","").replaceFirst("^minecraft:","").equals("lime_stained_glass_pane"))page.set("slots.49",null);
        for(int slot:gaps)page.set("slots."+slot,null);
        page.set("order",java.util.stream.IntStream.range(0,54).map(i->i<36?i:i<45?i+9:i-9).boxed().toList());
    }
    static void migratePartyMenu(ConfigurationSection config){
        // Slot 24 now opens monster battles. An older party template overrode the native label.
        var previous=config.getConfigurationSection("pages.main.slots.24");
        if(previous!=null&&previous.getKeys(false).equals(Set.of("name","lore"))
                &&previous.getString("name","").startsWith("&3队伍 VS &3")){
            var lore=previous.getStringList("lore");
            if(lore.size()==2&&lore.getFirst().startsWith("&8- &7和队友挑战")
                    &&lore.getLast().startsWith("&e点我进入 &2&l"))
                config.set("pages.main.slots.24",null);
        }
        var empty=config.getConfigurationSection("pages.party-empty");
        var party=config.getConfigurationSection("pages.main");
        if(empty==null||party!=null&&empty.getInt("size")==36&&empty.getInt("rows")==6
                &&empty.getIntegerList("order").equals(party.getIntegerList("order"))){
            config.set("pages.party-empty",null);
            var page=config.createSection("pages.party-empty");
            page.set("size",36);
            page.set("rows",3);
        }
    }
    // Old Studio placed the offhand at logical 5. Some owners moved it beside the
    // boots and put a blank pane in logical 4. Shift only that exact legacy shape.
    static void migrateOffhand(ConfigurationSection page){
        if(page==null||page.getInt("size")!=54||page.contains("slots.5"))return;
        var order=page.getIntegerList("order");
        var pane=item(page,4);
        if(order.size()!=54||order.get(3)!=3||order.get(4)!=5||order.get(5)!=4||!blankPane(pane))return;
        Collections.swap(order,4,5);
        page.set("order",order);
        page.createSection("slots.5",pane.getValues(false));
        page.set("slots.4",null);
    }
    static boolean blankPane(ConfigurationSection cfg){
        return cfg!=null&&cfg.getBoolean("decoration")&&cfg.getString("model","").replaceFirst("^minecraft:","").equals("gray_stained_glass_pane")
            &&cfg.getString("name","").isBlank()&&cfg.getStringList("lore").isEmpty()
            &&cfg.getInt("count",1)==1&&cfg.getString("sound","click").equals("click")
            &&Set.of("decoration","model","name","lore","count","sound").containsAll(cfg.getKeys(false));
    }
    static String pageKey(String id,int index){
        return index>0&&paged(id)?id+"-p"+(index+1):id;
    }
    static boolean retiredPage(String id){
        String key=id.toLowerCase(Locale.ROOT);
        return key.startsWith("arena-settings-")&&!TARGETS.contains(key)
                ||key.equals("hoplite-souls")||key.equals("artifacts")||key.startsWith("artifacts-p")&&key.matches("artifacts-p[0-9]+")
                ||key.startsWith("kit-")&&Loadouts.retired(key.substring(4));
    }
    private static final Set<String> PAGED=Set.of("catalog","free-kit-catalog","ammo",
        "arena-players","party-players","arena-watch","arena-watch-filtered","arena-map-biomes","arena-atlas","admin-maps","arena-match-maps","room","rooms","maps","kits","presets","admin-kits","admin-kits-special");
    private static boolean paged(String id){return PAGED.contains(id)||id.startsWith("arena-maps-");}
    private static final Set<String> VISUAL=Set.of("custom_name","item_name","lore","item_model","enchantment_glint_override",
            "potion_contents","ominous_bottle_amplifier","charged_projectiles","profile","dyed_color","trim","enchantments","stored_enchantments","banner_patterns",
            "base_color","firework_explosion","fireworks","custom_model_data","rarity","map_color","tooltip_display","painting_variant");
    static int[] order(ConfigurationSection section,int size){
        int[] result=new int[size];
        for(int i=0;i<size;i++)result[i]=i;
        if(section==null||!section.contains("order"))return result;
        var entries=section.getList("order");
        if(entries==null||entries.stream().anyMatch(v->!(v instanceof Integer)))
            throw new IllegalArgumentException("菜单排布必须为整数列表："+section.getCurrentPath());
        List<Integer> slots=section.getIntegerList("order");
        if(slots.size()!=size||new HashSet<>(slots).size()!=size||slots.stream().anyMatch(n->n<0||n>=size))
            throw new IllegalArgumentException("菜单排布无效："+section.getCurrentPath());
        // order[physical] is always the original logical slot.
        for(int i=0;i<size;i++)result[i]=slots.get(i);
        return result;
    }
    // Legacy drafts positioned party heads diagonally. Reserve the first eight
    // physical cells for the roster, swapping only the displaced cells in this view.
    static void alignPartyMembers(int[] order){
        for(int i=0;i<8;i++){
            int logical=9+i;
            for(int j=i;j<order.length;j++)if(order[j]==logical){
                order[j]=order[i];
                order[i]=logical;
                break;
            }
        }
    }
    // Keep a reserved native watch button in the actual lower-right cell when a saved layout has fewer rows.
    static int indexOfSlot(int[] order,int slot){
        for(int i=0;i<order.length;i++)if(order[i]==slot)return i;
        return -1;
    }
    static void alignSpecial(int[] order){
        int from=indexOfSlot(order,31);
        if(from<0||from==8)return;
        order[from]=order[8];
        order[8]=31;
    }
    // Compact only the affected selector strips in this player's view. Studio references
    // logical sources (including slot:N actions), so move the source, never just its icon.
    static void compactSelectorRows(PageStyle style,int[] order,int visible,Set<Integer> active,Set<Integer> panes){
        boolean layouts=style.id().equals("layout-choose");
        if(!layouts&&!style.id().equals("arena-special")&&!style.id().equals("arena-watch-modes"))return;
        int empty=-1;
        for(int i=0;i<visible;i++){
            int source=order[i];
            // 11 was a special category. In the layout picker 21 was removed and
            // 22 is the non-editable team preset. The stock last row also contains 29.
            boolean candidate=layouts?(source>=19&&source<=25||source==29):source>=10&&source<=13;
            if(!candidate||border(i,visible)||panes.contains(source)){
                empty=-1;
                continue;
            }
            var cell=style.slot(source);
            if(cell!=null&&(cell.getBoolean("deleted")||cell.getBoolean("decoration")||cell.contains("source")
                    ||!active.contains(source)&&TRIGGERS.stream().anyMatch(cell::contains))){
                empty=-1;
                continue;
            }
            if(!active.contains(source)){
                if(empty<0)empty=i;
            }else if(empty>=0){
                order[i]=order[empty];
                order[empty++]=source;
            }
        }
    }
    static void alignWatchCorner(int[] order,int watchSlot,int visible){
        int corner=visible-1;
        for(int i=0;i<order.length;i++)if(order[i]==watchSlot){
            order[i]=order[corner];
            order[corner]=watchSlot;
            return;
        }
    }
    static int[] editorOrder(ConfigurationSection section){
        if(section!=null&&section.contains("order")){
            int[] result=order(section,54);
            // Fix the old hotbar placement and preserve owner-authored permutations elsewhere.
            for(int i=5;i<=8;i++)if(result[i]!=i||result[36+i]!=36+i)return result;
            if(result[0]!=36||result[1]!=37||result[2]!=38||result[3]!=39||result[4]!=40)return result;
            for(int i=5;i<=8;i++){
                result[i]=36+i;
                result[36+i]=i;
            }
            return result;
        }
        int[] result=order(null,54);
        for(int i=0;i<9;i++){
            result[36+i]=i;
            result[i]=36+i;
        }
        result[45]=49;
        result[49]=45;
        return result;
    }

    static void validate(ConfigurationSection config){
        Hud.validateStudio(config);
        var pages=config.getConfigurationSection("pages");
        if(pages==null)throw new IllegalArgumentException("缺少菜单配置 pages");
        for(String id:pages.getKeys(false)){
            if(retiredPage(id))continue;
            var page=pages.getConfigurationSection(id);
            if(page==null||!page.isInt("size")||page.contains("title")&&!page.isString("title")
                    ||page.contains("slots")&&!page.isConfigurationSection("slots"))
                throw new IllegalArgumentException("无效菜单："+id);
            int size=page.getInt("size");
            if(id.startsWith("kit-")){StudioKits.validate(id,page);continue;}
            if(id.startsWith("hotbar-")?size!=9&&size!=41:size<9||size>54||size%9!=0)throw new IllegalArgumentException("菜单尺寸错误："+id);
            boolean custom=id.startsWith("custom-");
            if(custom!=page.getBoolean("custom")||custom&&(!id.matches("custom-[a-z0-9-]{1,40}")||size!=54||!page.isString("title")))
                throw new IllegalArgumentException("自定义菜单无效："+id);
            if(page.contains("rows")&&(!page.isInt("rows")||page.getInt("rows")<1||page.getInt("rows")>6
                    ||id.startsWith("hotbar-")))
                throw new IllegalArgumentException("菜单行数错误："+id);
            int capacity=capacity(page,size);
            order(page,capacity);
            var overrides=page.getConfigurationSection("slots");
            if(overrides!=null)for(String key:overrides.getKeys(false)){
                int n=Integer.parseInt(key);
                if(n<0||n>=capacity||!key.equals(String.valueOf(n)))throw new IllegalArgumentException("菜单格子越界："+id);
                var item=overrides.getConfigurationSection(key);
                if(item==null||item.contains("name")&&!item.isString("name")
                        ||item.contains("glint")&&!item.isBoolean("glint")
                        ||item.contains("sound")&&!SOUNDS.contains(item.getString("sound",""))
                        ||item.contains("deleted")&&!item.isBoolean("deleted")
                        ||item.contains("count")&&(!item.isInt("count")||item.getInt("count")<1||item.getInt("count")>64)
                        ||item.contains("source")&&(!item.isInt("source")||item.getInt("source")<0||item.getInt("source")>=size||id.startsWith("hotbar-"))
                        ||item.contains("decoration")&&(!item.isBoolean("decoration")||!item.isString("model")||(id.startsWith("hotbar-")&&!item.getBoolean("button")))
                        ||item.contains("lore")&&(!item.isList("lore")||item.getList("lore",List.of()).stream().anyMatch(x->!(x instanceof String))))
                    throw new IllegalArgumentException("菜单物品配置无效："+id+" / "+key);
                if(item.contains("inheritLore")){
                    var indices=item.getList("inheritLore");
                    if(!item.isList("lore")||indices==null||indices.size()!=item.getStringList("lore").size()
                            ||indices.stream().anyMatch(v->!(v instanceof Integer i)||i< -1||i>=256))
                        throw new IllegalArgumentException("描述继承行无效："+id+" / "+key);
                }
                String model=item.getString("model","");
                if(item.contains("model")&&(!item.isString("model")||model.isBlank()||NamespacedKey.fromString(model)==null))
                    throw new IllegalArgumentException("物品模型无效："+model);
                if(hasComponents(item))componentSpec(item);
                for(String trigger:TRIGGERS)if(item.contains(trigger)&&(!item.isString(trigger)
                        ||!validAction(item.getString(trigger,""),pages,size)
                        ||id.startsWith("hotbar-")&&item.getString(trigger,"").startsWith("slot:")))
                    throw new IllegalArgumentException("无效点击动作："+id+" / "+key);
            }
        }
    }
    static ConfigurationSection page(ArenaPlugin plugin,String id,int size){
        return sizedPage(plugin.files.studio,id,size);
    }
    private static ConfigurationSection sizedPage(ConfigurationSection config,String id,int size){
        if(retiredPage(id))return null;
        var page=config.getConfigurationSection("pages."+id);
        return page!=null&&page.getInt("size")==size?page:null;
    }
    record PageStyle(String id,boolean later,ConfigurationSection base,ConfigurationSection override){
        ConfigurationSection field(String key){
            return override!=null&&override.contains(key)?override:base;
        }
        ConfigurationSection slot(int logical){
            var local=item(override,logical);
            if(local!=null)return local;
            // A new list page supplies its own real items. Share the frame and button styles.
            if(later&&(id.equals("free-kit-catalog")?logical>=9&&logical<36:logical<45))return null;
            return item(base,logical);
        }
    }
    static PageStyle pageStyle(ConfigurationSection config,String id,int index,int size){
        String key=pageKey(id,index);
        boolean later=!key.equals(id);
        return new PageStyle(id,later,sizedPage(config,id,size),later?sizedPage(config,key,size):null);
    }
    static ConfigurationSection item(ConfigurationSection page,int logical){
        return page==null?null:page.getConfigurationSection("slots."+logical);
    }
    static Component label(ArenaPlugin plugin,String name){
        return plugin.text.parse(name).decoration(TextDecoration.ITALIC,false);
    }
    private static final Set<String> COMPONENT_FIELDS=Set.of("potion","potion-color","leather-color","effects","flight","omen-level","charge",
        "max-durability","durability","unbreakable");

    private static boolean hasComponents(ConfigurationSection cfg){
        return COMPONENT_FIELDS.stream().anyMatch(cfg::contains);
    }

    static KitItems.Spec componentSpec(ConfigurationSection cfg){
        String model=cfg.getString("model","").replaceFirst("^minecraft:","");
        var type=Material.matchMaterial(model);
        boolean runtimeRegistry=Bukkit.getServer()!=null;
        if(type==null||type==Material.AIR||type==Material.CAVE_AIR||type==Material.VOID_AIR
                ||runtimeRegistry&&!type.isItem())throw new IllegalArgumentException("物品特殊值需要原版物品模型。");
        if(cfg.contains("charge")&&type!=Material.CROSSBOW)throw new IllegalArgumentException("装填仅适用于弩。");
        if((cfg.contains("durability")||cfg.contains("max-durability")||cfg.contains("unbreakable"))
            &&(cfg.getInt("count",1)!=1||runtimeRegistry&&type.getMaxDurability()<=0))
            throw new IllegalArgumentException("耐久值仅适用于单件耐久物品。");
        StudioKits.validateExtras(cfg,false);
        var values=new HashMap<String,Object>();
        values.put("material",model);
        for(String field:COMPONENT_FIELDS)if(cfg.contains(field))values.put(field,cfg.get(field));
        return KitItems.parse(values,0);
    }

    private static void applyComponents(ItemStack paper,ConfigurationSection cfg){
        var spec=componentSpec(cfg);
        var model=spec.create();
        if(cfg.contains("potion"))paper.copyDataFrom(model,t->t==DataComponentTypes.POTION_CONTENTS);
        if(spec.leatherColor()!=null)KitItems.applyLeatherColor(paper,spec.leatherColor());
        if(cfg.contains("flight"))paper.copyDataFrom(model,t->t==DataComponentTypes.FIREWORKS);
        if(cfg.contains("omen-level"))paper.copyDataFrom(model,t->t==DataComponentTypes.OMINOUS_BOTTLE_AMPLIFIER);
        var charge=cfg.getConfigurationSection("charge");
        if(charge!=null){
            StudioKits.loadBow(model,"none".equals(charge.getString("material"))?null:StudioKits.spec(charge,0).create());
            paper.copyDataFrom(model,t->t==DataComponentTypes.CHARGED_PROJECTILES);
        }
        if(cfg.contains("max-durability")){
            paper.setData(DataComponentTypes.MAX_STACK_SIZE,1);
            paper.copyDataFrom(model,t->t==DataComponentTypes.MAX_DAMAGE||t==DataComponentTypes.DAMAGE);
        }
        if(cfg.isBoolean("unbreakable"))paper.editMeta(m->m.setUnbreakable(cfg.getBoolean("unbreakable")));
    }

    static ItemStack icon(ArenaPlugin plugin,ItemStack original,ConfigurationSection cfg){
        return icon(plugin,original,cfg,true);
    }
    private static ItemStack icon(ArenaPlugin plugin,ItemStack original,ConfigurationSection cfg,boolean inheritWear){
        if(cfg!=null&&cfg.getBoolean("deleted"))return null;
        if(cfg!=null&&cfg.getBoolean("decoration"))original=null;
        boolean blank=original==null||original.isEmpty();
        if(blank&&(cfg==null||!cfg.getBoolean("decoration")||!cfg.isString("model")))return null;
        ItemStack paper=new ItemStack(Material.PAPER,blank?1:original.getAmount());
        if(!blank){
            paper.copyDataFrom(original,type->VISUAL.contains(type.key().value()));
            if(inheritWear&&original.hasData(DataComponentTypes.MAX_DAMAGE)&&original.getAmount()==1){
                paper.setData(DataComponentTypes.MAX_STACK_SIZE,1);
                paper.copyDataFrom(original,type->type==DataComponentTypes.MAX_DAMAGE||type==DataComponentTypes.DAMAGE);
            }
            if(!original.hasData(DataComponentTypes.CUSTOM_NAME))
                paper.setData(DataComponentTypes.CUSTOM_NAME,original.effectiveName().decoration(TextDecoration.ITALIC,false));
        }
        String model=cfg==null?"":cfg.getString("model","");
        NamespacedKey key=model.isEmpty()?null:NamespacedKey.fromString(model);
        if(key!=null)paper.setData(DataComponentTypes.ITEM_MODEL,key);
        else if(!blank)paper.setData(DataComponentTypes.ITEM_MODEL,Objects.requireNonNullElse(original.getData(DataComponentTypes.ITEM_MODEL),original.getType().getKey()));
        if(cfg!=null){
            if(cfg.isInt("count"))paper.setAmount(cfg.getInt("count"));
            if(hasComponents(cfg))applyComponents(paper,cfg);
            if(cfg.isString("name"))paper.setData(DataComponentTypes.CUSTOM_NAME,label(plugin,cfg.getString("name")));
            if(cfg.isList("lore"))paper.lore(cfg.getStringList("lore").stream().map(s->label(plugin,s)).toList());
            if(cfg.isBoolean("glint"))paper.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE,cfg.getBoolean("glint"));
        }
        return paper;
    }
    static String cue(Menus.Page page,int raw){
        int slot=page.order==null?raw:page.order[raw];
        if(slot==page.previousSlot||slot==page.nextSlot)return "tab";
        if(page.kitSourceSlots.contains(slot))return "kit";
        String kind=page.kind;
        if(kind.equals("arena-main")&&slot==49)return "close";
        if("arena-settings-monsters".equals(page.studioId)){
            if(slot==45)return "back";
            if(slot==29)return "map";
            if(slot==33||slot==42||slot==49)return "open";
        }
        if(kind.equals("arena-settings")){
            if(slot==29&&page.studioId.endsWith("-duel"))return "map";
            if(slot==31||slot>=11&&slot<=24)return "kit";
            if(slot==49)return page.studioId.endsWith("-duel")?"invite":"queue";
        }
        if(kind.equals("arena-invite")&&slot==45)return "ready";
        if(kind.equals("layout-choose")||kind.equals("kits"))return "kit";
        if(kind.equals("arena-maps")||kind.equals("maps")||kind.equals("arena-atlas")||kind.equals("admin-maps"))return slot==49?"back":"map";
        if(kind.equals("admin-editor"))return slot==53?"save":slot==49?"back":"move";
        if(kind.equals("layout-edit")||kind.equals("free-kit-editor")||kind.equals("editor")){
            if(slot==47)return "undo";
            if(slot==53)return "save";
            if(slot==45)return "back";
            if(slot==7||slot==8)return "tab";
            if(slot<45)return "move";
        }
        if(kind.equals("free-kit-catalog")||kind.equals("catalog"))return "tab";
        return "click";
    }
    // Old drafts used glass decorations as storage placeholders, including a whole
    // row on the invitation page. Preserve actual stacks, native actions and explicit styling.
    static ConfigurationSection slotSettings(String kind,int src,ConfigurationSection entry,boolean occupied){
        if(entry==null||entry.getBoolean("deleted")||!Set.of("glass_pane","minecraft:glass_pane").contains(entry.getString("model","")))return entry;
        boolean storage=switch(kind){
            case "editor"->src>=0&&src<36;
            case "free-kit-editor","layout-edit","arena-invite","arena-flash-preview"->src>=9&&src<45;
            default->false;
        };
        if(!storage)return entry;
        // Team invitations have no Kit at all.
        if(!occupied)return null;
        var safe=new org.bukkit.configuration.MemoryConfiguration();
        for(var field:entry.getValues(false).entrySet()){
            String k=field.getKey();
            if(k.equals("model")||k.equals("decoration")||k.equals("count"))continue;
            if(entry.getBoolean("decoration")&&((k.equals("name")&&entry.getString(k,"").isBlank())
                    ||(k.equals("lore")&&entry.getStringList(k).isEmpty())))continue;
            safe.set(k,field.getValue());
        }
        return safe;
    }

    static ConfigurationSection pageSlotSettings(Menus.Page page,int slot,ConfigurationSection entry,boolean navigationPresent){
        if(page.plainKitSlots.contains(slot))return null;
        if(navigationPresent&&slot==page.roundSelectorSlot&&blankPane(entry))return null;
        if(navigationPresent&&(slot==page.watchSlot
                ||page.studioId.equals("arena-settings-queue")&&(slot==0||slot==29||slot==31)
                ||page.studioId.equals("arena-watch")&&(slot==47||slot==51)
                ||(page.studioId.equals("arena-special")||page.studioId.equals("arena-settings-team")||page.studioId.equals("rogue-loadouts"))&&slot==8
                ||page.kind.equals("layout-edit")&&slot==8)){
            if(entry==null||entry.getBoolean("decoration")||entry.getBoolean("deleted"))return null;
            var style=new MemoryConfiguration();
            entry.getValues(false).forEach((key,value)->{
                if(!key.equals("source")&&!TRIGGERS.contains(key))style.set(key,value);
            });
            return style;
        }
        // The new-Kit button must keep its native create -> edit flow even in an older Studio export.
        if((page.kind.equals("admin-kits")&&slot==46||page.adminKit!=null&&(slot==51||slot==AdminKitDraft.WINS_SLOT))&&navigationPresent){
            if(entry==null||entry.getBoolean("decoration")||entry.getBoolean("deleted"))return null;
            var style=new MemoryConfiguration();
            entry.getValues(false).forEach((key,value)->{
                if(!key.equals("source")&&!TRIGGERS.contains(key))style.set(key,value);
            });
            return style;
        }
        if(slot==page.previousSlot||slot==page.nextSlot){
            if(navigationPresent){
                var style=new MemoryConfiguration();
                if(entry!=null&&!entry.getBoolean("decoration")&&!entry.getBoolean("deleted"))
                    entry.getValues(false).forEach((key,value)->{
                        if(!key.equals("source")&&!TRIGGERS.contains(key))style.set(key,value);
                    });
                style.set("model",Material.WHITE_STAINED_GLASS_PANE.getKey().toString());
                return style;
            }
            // A stale page button must never appear as an active control at a page boundary.
            if(entry==null||!entry.getBoolean("decoration")&&!entry.getBoolean("deleted"))return null;
            if(entry.getBoolean("decoration")&&(!entry.getString("name","").isBlank()||!entry.getStringList("lore").isEmpty()))return null;
            var filler=new MemoryConfiguration();
            entry.getValues(false).forEach((key,value)->{
                if(!key.equals("source")&&!TRIGGERS.contains(key))filler.set(key,value);
            });
            return filler;
        }
        if(entry==null)return null;
        // The old layout used a plain pane under the conditional Vanilla editor.
        // Keep it for all other kits. Explicit removals and styled items still win.

        if(page.kind.equals("box")&&slot>=0&&slot<27&&(slot==0||entry.getInt("source",-1)==0)){
            boolean copied=slot>0;
            boolean occupied=page.filledSlots.contains(slot)&&Set.of("glass_pane","minecraft:glass_pane").contains(entry.getString("model",""));
            if(!copied&&!occupied)return entry;
            // The empty-slot style in old exports must never mask a real stack.
            var style=new MemoryConfiguration();
            entry.getValues(false).forEach((key,value)->{
                if(key.equals("source")||key.equals("decoration"))return;
                if(occupied&&Set.of("model","name","lore","inheritLore","count").contains(key))return;
                style.set(key,value);
            });
            return style;
        }
        return entry;
    }

    static void migrateSpecialButton(ConfigurationSection item){
        if(item==null||item.getBoolean("deleted"))return;
        String title=item.getString("name","").replaceAll("(?i)[&§][0-9a-fk-or]","").strip();
        if(!title.equals("特殊模式"))return;
        item.set("decoration",null);
        if(item.isList("lore")){
            var lines=new ArrayList<>(item.getStringList("lore"));
            if(lines.removeIf(line->line.replaceAll("(?i)[&§][0-9a-fk-or]","").replaceFirst("^[- ·]*","").strip().equals("不包括官方制作的特殊模式")))
                item.set("lore",lines);
        }
    }
    static boolean border(int physical,int size){
        return physical>=0&&physical<size&&(physical<9||physical>=size-9||physical%9==0||physical%9==8);
    }
    static ConfigurationSection watchSettings(int slot,int watchSlot,ConfigurationSection entry,boolean hasAction){
        // The legacy border occupied logical 44. Never uncover a different action,
        // a disabled button, an explicit deletion, or a styled cell.
        return slot==44&&slot==watchSlot&&hasAction&&blankPane(entry)?null:entry;
    }

    static ConfigurationSection profileSettingsStyle(ConfigurationSection entry){
        if(entry==null||entry.getBoolean("decoration"))return entry;
        // Keep the viewed player's current settings above old Studio tooltip text.
        var style=new MemoryConfiguration();
        entry.getValues(false).forEach((key,value)->{
            if(!Set.of("name","lore","inheritLore").contains(key))style.set(key,value);
        });
        return style;
    }

    static boolean copiedEditorControls(PageStyle style){
        for(int slot=41;slot<=44;slot++){
            var entry=style.slot(slot);
            if(entry==null||entry.getInt("source",-1)!=4)return false;
        }
        return true;
    }

    static void prepare(ArenaPlugin plugin,Menus.Page page){
        int size=page.inventory.getSize();
        var style=pageStyle(plugin.files.studio,page.studioId,page.pageIndex,size);
        var rows=style.field("rows");
        var order=style.field("order");
        var title=style.field("title");
        var logical=page.inventory.getContents();
        var actions=new HashMap<>(page.actions);
        page.actions.clear();
        page.sounds.clear();
        page.queueIcons.clear();
        // A Kit selector has already projected the draft and bound callbacks to its logical slots.
        if(page.order==null)page.order=page.adminKit!=null?editorOrder(order):order(order,capacity(rows,size));
        if(page.studioId.equals("main"))alignPartyMembers(page.order);
        if(page.studioId.equals("arena-settings-queue")&&actions.containsKey(31))alignSpecial(page.order);
        int visible=rows==null||page.adminKit!=null?size:rows.getInt("rows",size/9)*9;
        if(page.watchSlot>=0&&indexOfSlot(page.order,page.watchSlot)>=visible)alignWatchCorner(page.order,page.watchSlot,visible);
        compactSelectorRows(style,page.order,visible,actions.keySet(),page.frameSlots);
        Player owner=Bukkit.getPlayer(page.owner);
        boolean profileSettings=page.kind.equals(PlayerSettings.PROFILE_VIEW);
        boolean customTitle=!profileSettings&&title!=null&&title.isString("title");
        if(customTitle||size!=visible){
            if(customTitle){
                String template=plugin.text.fill(title.getString("title",""),page.titleValues);
                page.title=plugin.text.parse(expand(plugin,template,owner,0,page));
            }
            page.inventory=Bukkit.createInventory(page,visible,page.title);
        }
        var result=new ItemStack[visible];
        ItemStack filler=null;
        int watchSlot=page.kind.equals("arena-main")?plugin.files.menus.getInt("arena.watch-slot",44):-1;
        int profileBellSlot=page.kind.equals("arena-profile")?plugin.files.menus.getInt("profile.settings.slot",31):-1;
        boolean copiedEditorControls=page.adminKit!=null&&copiedEditorControls(style);
        for(int physical=0;physical<visible;physical++){
            int slot=page.order[physical];
            boolean hasAction=actions.containsKey(slot);
            var configured=pageSlotSettings(page,slot,style.slot(slot),hasAction);
            if(page.adminKit!=null&&(slot<AdminKitDraft.SIZE||slot==47)){
                page.layoutSlots.put(physical,slot);
                // Keep kit slots native for quick-craft and preserve the editable icon control mapping.
                result[physical]=logical[slot];
                if(configured!=null&&configured.isString("sound"))page.sounds.put(physical,configured.getString("sound"));
                continue;
            }
            if(copiedEditorControls&&slot>=41&&slot<=44)continue;
            configured=watchSettings(slot,watchSlot,configured,hasAction);
            int src=configured==null?slot:configured.getInt("source",slot);
            // ArenaLobby only supplies the native map action for duels. Other
            // modes can use this logical cell for an owner's item or shortcut.
            ItemStack original=src<size?logical[src]:null;
            boolean profileBell=src==profileBellSlot;
            if(original!=null&&(profileSettings||profileBell))configured=profileSettingsStyle(configured);
            var settings=slotSettings(page.kind,src,configured,original!=null&&!original.isEmpty());
            boolean fresh=settings!=null&&settings.getBoolean("decoration");
            var queueKits=fresh?null:page.queueKits.get(src);
            // The queue icon is an emblem. Keep explicit Studio wear, but use the count on stock weapon icons.
            result[physical]=icon(plugin,original,settings,queueKits==null);
            if(!fresh&&result[physical]!=null&&original!=null&&page.adminKitIconSlots.contains(src)){
                var model=original.getData(DataComponentTypes.ITEM_MODEL);
                if(model!=null)result[physical].setData(DataComponentTypes.ITEM_MODEL,model);
            }
            if(result[physical]==null){
                if(!hasAction&&fallbackControl(page,slot,physical,visible,configured)){
                    if(filler==null)filler=fallbackIcon(plugin);
                    result[physical]=filler;
                    page.sounds.put(physical,"silent");
                }
                continue;
            }
            // Kit selectors use potions as emblems. Keep effects on actual item previews.
            if((page.kind.equals("arena-settings")||page.kind.equals("arena-team-kits")
                    ||page.kind.equals("layout-choose")||page.kind.equals("kits"))
                    &&!fresh&&result[physical]!=null&&result[physical].hasData(DataComponentTypes.POTION_CONTENTS)){
                var previous=result[physical].getData(DataComponentTypes.TOOLTIP_DISPLAY);
                var tooltip=io.papermc.paper.datacomponent.item.TooltipDisplay.tooltipDisplay();
                if(previous!=null)tooltip.hideTooltip(previous.hideTooltip()).hiddenComponents(previous.hiddenComponents());
                result[physical].setData(DataComponentTypes.TOOLTIP_DISPLAY,tooltip.addHiddenComponents(DataComponentTypes.POTION_CONTENTS).build());
            }
            styleText(plugin,owner,physical,result[physical],settings,page);
            // Reuse untouched lines from the live item, including Adventure names and current state.
            if(settings!=null&&settings.isList("inheritLore")&&original!=null&&!fresh){
                List<Component> nativeLines=Objects.requireNonNullElse(original.lore(),List.of());
                var edited=new ArrayList<>(Objects.requireNonNullElse(result[physical].lore(),List.<Component>of()));
                var mapping=settings.getIntegerList("inheritLore");
                for(int line=Math.min(mapping.size(),edited.size())-1;line>=0;line--){
                    int sourceLine=mapping.get(line);
                    if(sourceLine<0)continue;
                    if(sourceLine<nativeLines.size())edited.set(line,nativeLines.get(sourceLine));else edited.remove(line);
                }
                result[physical].lore(edited);
            }
            // Append after applying the owner's text overrides. Follow copies and moved buttons.
            if(!fresh&&page.mapIds.containsKey(src))
                MapPreviews.decorate(page,physical,page.mapIds.get(src),result[physical],plugin.hud.loaded.contains(page.owner));
            if(queueKits!=null)page.queueIcons.put(physical,new Menus.QueueIcon(queueKits,result[physical].clone()));
            Consumer<InventoryClickEvent> nativeAction=fresh?null:actions.get(src);
            if(page.kind.equals("layout-edit")&&nativeAction!=null&&action(settings,false,false).equals("native"))
                plugin.loadouts.markSlot(page,physical,src,result[physical],page.filledSlots.contains(src));
            if(!profileSettings&&!profileBell&&settings!=null&&TRIGGERS.stream().anyMatch(settings::contains)){
                page.actions.put(physical,e->{
                    String selected=action(settings,e.isRightClick(),e.isShiftClick());
                    if(selected.equals("native")){if(nativeAction!=null)nativeAction.accept(e);}
                    else if(selected.equals("back")&&page.nativeBack!=null)page.nativeBack.accept(e);
                    else if(selected.startsWith("slot:")){
                        var callback=actions.get(Integer.parseInt(selected.substring(5)));
                        if(callback!=null)callback.accept(e);
                    }else route(plugin,(Player)e.getWhoClicked(),page,selected);
                });
            }else if(nativeAction!=null)page.actions.put(physical,nativeAction);
            if(!page.actions.containsKey(physical)&&isBlankFrame(result[physical])){
                hideFrameTooltip(result[physical]);
                page.sounds.put(physical,"silent");
                continue;
            }
            if(!hasAction&&(slot==page.previousSlot||slot==page.nextSlot))page.sounds.put(physical,"silent");
            else if(settings!=null&&settings.isString("sound"))page.sounds.put(physical,settings.getString("sound"));
        }
        // A saved Studio order may map logical #8 to the middle of the chest.
        // Apply the mode switch after reordering so it always occupies the upper right corner.
        if(page.watchSlot>=0||page.duoEnabled||page.studioId.equals("arena-settings-queue")){
            for(int i=0;i<visible;i++){
                if(!border(i,visible)||page.actions.containsKey(i)||result[i]==null||!isBlankFrame(result[i]))continue;
                if(page.duoEnabled)result[i].setData(DataComponentTypes.ITEM_MODEL,Material.RED_STAINED_GLASS_PANE.getKey());
                hideFrameTooltip(result[i]);
                page.sounds.put(i,"silent");
            }
        }
        page.inventory.setContents(result);
    }
    static boolean fallbackControl(Menus.Page page,int slot,int physical,int visible,ConfigurationSection entry){
        if(entry!=null&&(entry.getBoolean("deleted")||entry.getBoolean("decoration")))return false;
        // Only replace inactive controls in the visible party footer. A moved
        // invitation or PvP button in the body must not leave a glass pane.
        if(page.kind.equals("arena-party")&&!page.studioId.equals("party-empty"))
            return physical>=visible-9&&(slot==20||slot==22||slot==24||slot>=27&&slot<=35);
        // Duel controls can be moved in Studio. Only reserve their own border
        // positions, never the body, an unrelated copy or an empty corner.
        if(page.studioId.equals("arena-settings-duel"))
            return page.conditionalFrameSlots.contains(slot)&&(entry==null||entry.getInt("source",slot)==slot)
                &&(physical<9||physical>=visible-9||physical%9==0||physical%9==8);
        // Never synthesize a pane by proximity to a frame, a corner or a disabled page arrow.
        return false;
    }
    private static boolean isBlankFrame(ItemStack shown){
        if(!Material.GRAY_STAINED_GLASS_PANE.getKey().equals(shown.getData(DataComponentTypes.ITEM_MODEL)))return false;
        var name=shown.getData(DataComponentTypes.CUSTOM_NAME);
        var lore=shown.lore();
        return (lore==null||lore.isEmpty())&&(name==null||net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(name).isBlank());
    }
    private static void hideFrameTooltip(ItemStack icon){
        icon.setData(DataComponentTypes.TOOLTIP_DISPLAY,io.papermc.paper.datacomponent.item.TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
    }
    private static ItemStack fallbackIcon(ArenaPlugin plugin){
        var material=Material.matchMaterial(plugin.files.menus.getString("decoration.material","GRAY_STAINED_GLASS_PANE"));
        if(material==null||!material.isItem()||material.isAir())material=Material.GRAY_STAINED_GLASS_PANE;
        var icon=new ItemStack(Material.PAPER);
        icon.setData(DataComponentTypes.ITEM_MODEL,material.getKey());
        icon.setData(DataComponentTypes.CUSTOM_NAME,Component.space());
        hideFrameTooltip(icon);
        return icon;
    }
    static String action(ConfigurationSection cfg,boolean right,boolean shift){
        String normal=right?"right":"left";
        String trigger=shift?(right?"shiftRight":"shiftLeft"):normal;
        return cfg==null?"native":cfg.getString(trigger,cfg.getString(normal,"native"));
    }
    static String expand(ArenaPlugin plugin,String text,Player owner,int index,Menus.Page page){
        // In a player's profile {player} and all stat fields refer to the inspected player.
        if(page!=null&&!page.profileValues.isEmpty())for(var entry:page.profileValues.entrySet())
            text=text.replace("{"+entry.getKey()+"}",entry.getValue().toString());
        text=pageText(mapText(text,page),page);
        return expand(plugin,text,owner,index);
    }
    static String pageText(String text,Menus.Page page){
        if(page==null||page.previousSlot<0&&page.nextSlot<0&&page.kitSourceSlots.isEmpty())return text;
        if(page.kind.equals("free-kit-catalog")){
            Object slot=page.titleValues.get("slot");
            if(slot!=null)text=text.replace("{slot}",slot.toString());
        }
        return text.replace("{page}",Integer.toString(page.pageIndex+1)).replace("{pages}",Integer.toString(page.pageCount));
    }
    // The first draft used question marks as placeholders. Keep old exports usable.
    static String mapText(String text,Menus.Page page){
        String name=page==null?"随机分配":page.mapName;
        String size=page==null?"按所选地图确定":page.mapSize;
        return text.replace("{map}",name).replace("{map_size}",size).replace("{???}",name).replace("{??}",size);
    }
    static String expand(ArenaPlugin plugin,String text,Player owner,int index){
        if(text.indexOf('{')<0)return text;
        if(text.contains("{maps}")){
            text=text.replace("{maps}",Integer.toString(plugin.lobby.mapCount()));
        }
        return text.replace("{player}",owner==null?"":Nicknames.name(owner)).replace("{slot}",Integer.toString(index))
                .replace("{online}",Integer.toString(Bukkit.getOnlinePlayers().size()));
    }
    static void styleText(ArenaPlugin plugin,Player player,int index,ItemStack shown,ConfigurationSection cfg){
        styleText(plugin,player,index,shown,cfg,null);
    }
    private static void styleText(ArenaPlugin plugin,Player player,int index,ItemStack shown,ConfigurationSection cfg,Menus.Page page){
        if(cfg==null)return;
        if(cfg.getString("name","").contains("{"))
            shown.setData(DataComponentTypes.CUSTOM_NAME,label(plugin,expand(plugin,cfg.getString("name",""),player,index,page)));
        if(cfg.isList("lore")&&cfg.getStringList("lore").stream().anyMatch(line->line.contains("{")))
            shown.lore(cfg.getStringList("lore").stream().map(s->label(plugin,expand(plugin,s,player,index,page))).toList());
    }
    static void route(ArenaPlugin plugin,Player player,Menus.Page from,String target){
        if(target.equals("none"))return;
        if(target.equals("close")){player.closeInventory();plugin.audio.play(player,"close");return;}
        Menus.require(player,"arena.use");
        // Snapshot the entry before show() can refresh a same-size inventory in place.
        Runnable previous=from==null?null:from.reopen;
        Runnable home=()->plugin.menus.main(player);
        Runnable origin=from==null?null:from.kind.startsWith("custom-")?from.studioOrigin:previous;
        var trail=new ArrayList<String>(from==null?List.of():from.studioTrail);
        if(target.equals("back")){
            target=trail.isEmpty()?"arena-main":trail.removeLast();
            plugin.audio.play(player,"back");
            if(trail.isEmpty()&&from!=null&&from.studioOrigin!=null){from.studioOrigin.run();return;}
            previous=home;
        }else if(from!=null&&!target.equals(from.studioId)){
            trail.add(from.kind.startsWith("custom-")||TARGETS.contains(from.studioId)?from.studioId:"arena-main");
            if(trail.size()>32)trail.removeFirst();
        }
        if(target.equals("arena-main")){plugin.menus.main(player);return;}
        if(TARGETS.contains(target)){plugin.lobby.studioTarget(player,target,previous==null?home:previous);return;}
        openCustom(plugin,player,target,List.copyOf(trail),origin);
    }
    private static void openCustom(ArenaPlugin plugin,Player player,String target,List<String> trail,Runnable origin){
        Menus.require(player,"arena.use");
        var cfg=page(plugin,target,54);
        if(cfg==null||!cfg.getBoolean("custom")||!player.isOnline()||player.isDead()||plugin.maps.editors.containsKey(player.getUniqueId()))
            throw new IllegalArgumentException("此菜单已不可用。");
        var next=new Menus.Page(player.getUniqueId(),target);
        next.studioTrail=trail;
        next.studioOrigin=origin;
        next.reopen=()->openCustom(plugin,player,target,trail,origin);
        next.title=plugin.text.parse(cfg.getString("title",""));
        next.inventory=Bukkit.createInventory(next,54,next.title);
        plugin.menus.show(player,next);
    }
}
