package cn.qiyuan.arena;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** A per-invitation draft. Native actions and item models follow the Studio slot permutation. */
final class PvpMenu {
    static final String PAGE="arena-pvp";
    static final List<String> FIELDS=List.of("crystals","kb","positions","arrows","shields","items","momentum",
            "pearl","wind","rewind","shieldLimit","totem","horizontal","vertical","sprint","air","sync",
            "startFood","startSaturation","crafting","placing","mining","playerDropChance","dropSpread","windWall",
            "legacyBlock","legacyRod","legacyMute");
    private final ArenaPlugin plugin;
    PvpMenu(ArenaPlugin plugin){this.plugin=plugin;}

    static boolean supports(String id){
        return "arena-settings-duel".equals(id)||"arena-team-split".equals(id)
                ||"arena-settings-monsters".equals(id);
    }
    static boolean visible(String key,String kit){
        // Only expose fields that can take effect. Keep the invite's editable draft intact
        // so switching Kits does not carry forced mining or drop settings into other games.
        if(Loadouts.ROGUE.equals(kit)&&(matchRule(key)||key.equals("windWall")))return false;
        if(Loadouts.PIT.equals(kit)&&(key.equals("placing")||key.equals("mining")))return false;
        // Bed Wars requires bridging and mining, and always clears death drops.
        if(BedWars.kit(kit)&&switch(key){
            case "crafting","placing","mining","playerDropChance","dropSpread" -> true;
            default -> false;
        })return false;
        if(key.startsWith("legacy"))return LegacyKits.contains(kit);
        if(LegacyKits.contains(kit)&&switch(key){
            case "kb","horizontal","vertical","sprint","air","sync","shields","shieldLimit","crystals","pearl","wind","windWall","totem" -> true;
            default -> false;
        })return false;
        return !key.equals("momentum")||kit.isEmpty()||kit.equals("spearmace");
    }

    void entry(Menus.Page page,Player p,String kit,PvpRules rules,Consumer<PvpRules> back){
        if(!supports(page.studioId))return;
        var cfg=plugin.files.menus.getConfigurationSection(LegacyKits.contains(kit)?"pvp.legacy-entry":"pvp.entry");
        if(cfg==null)throw new IllegalArgumentException("缺少对决优化菜单配置。");
        var item=icon(cfg,cfg.getStringList("lore"));
        int slot=cfg.getInt("slot");
        if(LegacyKits.contains(kit))slot=plugin.files.menus.getInt("pvp.entry.slot",42);
        plugin.menus.put(page,slot,item,e->categories(p,kit,new Draft(rules),back,null));
    }
    void admin(Player p,String kit,PvpRules rules,AdminKitDraft editor,Consumer<PvpRules> back){
        Menus.require(p,"arena.admin");
        categories(p,kit,new Draft(rules),back,editor);
    }
    private ItemStack icon(ConfigurationSection cfg,List<String> lore){
        return plugin.menus.item(Objects.requireNonNullElse(Material.matchMaterial(cfg.getString("material","PAPER")),Material.PAPER),
                cfg.getString("name",""),lore,Map.of());
    }
    static boolean matchRule(String key){
        return switch(key){
            case "startFood","startSaturation","crafting","placing","mining","playerDropChance","dropSpread" -> true;
            default -> false;
        };
    }
    static boolean categoryVisible(String key,String kit,boolean admin){
        return switch(key){
            case "maps" -> admin&&!Loadouts.fixedMatch(kit);
            case "rules" -> !Loadouts.ROGUE.equals(kit);
            default -> true;
        };
    }
    private void categories(Player p,String kit,Draft draft,Consumer<PvpRules> back,
                            AdminKitDraft editor){
        Menus.require(p,"arena.use");
        if(editor!=null)Menus.require(p,"arena.admin");
        if(plugin.games.room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId())||p.isDead())return;
        var page=plugin.menus.page(p,27,"arena-match-settings",Map.of());
        if(Loadouts.fixedMatch(kit))page.plainKitSlots=new HashSet<>();
        var section=Objects.requireNonNull(plugin.files.menus.getConfigurationSection("pvp.categories"));
        Consumer<Draft> here=next->categories(p,kit,next,back,editor);
        page.reopen=()->here.accept(draft);
        for(String key:List.of("combat","maps","rules")){
            var cfg=Objects.requireNonNull(section.getConfigurationSection(key));
            if(!categoryVisible(key,kit,editor!=null)){
                if(Loadouts.fixedMatch(kit))page.plainKitSlots.add(cfg.getInt("slot"));
                continue;
            }
            String loreKey=BedWars.kit(kit)&&!key.equals("combat")?"bedwars-lore":
                    Loadouts.PIT.equals(kit)&&key.equals("rules")?"kakeng-lore":"lore";
            var lore=cfg.getStringList(loreKey);
            plugin.menus.put(page,cfg.getInt("slot"),icon(cfg,lore),e->{
                if(key.equals("maps"))mapSettings(p,editor,0,()->here.accept(draft));
                else open(p,kit,draft,here,key.equals("rules"));
            });
        }
        plugin.menus.control(page,section.getInt("back"),"return",Map.of(),e->back.accept(draft.rules()));
        plugin.menus.show(p,page);
    }
    static List<Boolean> poolSelectors(String kit){
        return BedWars.kit(kit)||Loadouts.fixedMatch(kit)?List.of():List.of(false,true);
    }
    private void mapSettings(Player p,AdminKitDraft editor,int requested,Runnable back){
        Menus.require(p,"arena.admin");
        if(Loadouts.fixedMatch(editor.kitKey)){back.run();return;}
        boolean islands=BedWars.kit(editor.kitKey);
        var solo=plugin.flow.poolMaps(editor.kitKey,false,islands?AdminKitDraft.Pool.DEFAULT:editor.soloPool);
        List<String> duo=islands?List.of():plugin.flow.poolMaps(editor.kitKey,true,editor.duoPool);
        var ids=new LinkedHashSet<>(solo);
        ids.addAll(duo);
        var maps=List.copyOf(ids);
        int index=Math.clamp(requested,0,Math.max(0,maps.size()-1)/45);
        var page=plugin.menus.page(p,54,"arena-match-maps",Map.of());
        page.reopen=()->mapSettings(p,editor,index,back);
        var section=Objects.requireNonNull(plugin.files.menus.getConfigurationSection("pvp.maps"));
        for(boolean team:poolSelectors(editor.kitKey)){
            var type=team?editor.duoPool:editor.soloPool;
            var options=AdminKitDraft.Pool.choices(team);
            var lore=new ArrayList<String>();
            for(var option:options)lore.add((option==type?"&a▶ ":"&7  ")+section.getString("types."+option.name()));
            lore.addAll(section.getStringList("cycle"));
            var spec=Objects.requireNonNull(section.getConfigurationSection(team?"duo-type":"solo-type"));
            plugin.menus.put(page,spec.getInt("slot"),icon(spec,lore),e->{
                Menus.require(p,"arena.admin");
                var next=type.cycle(team,e.isRightClick());
                for(int attempt=0;attempt<options.size();attempt++){
                    var pool=plugin.flow.poolMaps(editor.kitKey,team,next);
                    if(next==AdminKitDraft.Pool.DEFAULT||!pool.isEmpty())break;
                    next=next.cycle(team,e.isRightClick());
                }
                if(team)editor.duoPool=next;else editor.soloPool=next;
                mapSettings(p,editor,0,back);
            });
        }
        var floorSlots=section.getIntegerList("floor-slots");
        boolean floorsOnly=maps.equals(OverworldMap.floorIds())&&floorSlots.size()==maps.size()
                &&floorSlots.stream().distinct().count()==maps.size()&&floorSlots.stream().allMatch(n->n>=0&&n<45);
        for(int i=index*45;i<Math.min(maps.size(),index*45+45);i++){
            int slot=floorsOnly?floorSlots.get(i):i%45;
            String id=maps.get(i);
            boolean soloEnabled=solo.contains(id)&&!editor.disabledSoloMaps.contains(id);
            boolean duoEnabled=duo.contains(id)&&!editor.disabledDuoMaps.contains(id);
            boolean enabled=soloEnabled||duoEnabled;
            var cfg=Objects.requireNonNull(section.getConfigurationSection(enabled?"enabled":"disabled"));
            String type=solo.contains(id)?duo.contains(id)?"both":"solo":"duo";
            var generated=OverworldMap.parse(id);
            if(generated==null)page.mapIds.put(slot,id);
            var material=generated==null?Material.valueOf(cfg.getString("material","PAPER")):ArenaLandGenerator.surface(generated.biomeKey());
            var lore=islands?section.getStringList("bedwars-lore"):cfg.getStringList("lore");
            var item=plugin.menus.item(material,cfg.getString("name",""),
                    lore,Map.of("map",plugin.menus.display("maps",id),"type",section.getString(type,""),
                            "action",section.getString(type.equals("both")?"toggle-both":"toggle-one",""),
                            "solo",section.getString(!solo.contains(id)?"unavailable":soloEnabled?"state-enabled":"state-disabled",""),
                            "duo",section.getString(!duo.contains(id)?"unavailable":duoEnabled?"state-enabled":"state-disabled","")));
            plugin.menus.put(page,slot,item,e->{
                Menus.require(p,"arena.admin");
                toggleMap(editor,id,solo,duo,e.isRightClick(),section.getString("last"));
                mapSettings(p,editor,index,back);
            });
        }
        plugin.menus.paging(page,p,index,maps.size(),next->mapSettings(p,editor,next,back),back);
        plugin.menus.show(p,page);
    }
    static void toggleMap(AdminKitDraft draft,String id,List<String> solo,List<String> duo,boolean right,String last){
        if(Loadouts.fixedMatch(draft.kitKey))return;
        boolean islands=BedWars.kit(draft.kitKey);
        if(islands&&!BedWars.island(id))return;
        boolean team=!islands&&(!solo.contains(id)||duo.contains(id)&&right);
        var pool=team?duo:solo;
        var disabled=team?draft.disabledDuoMaps:draft.disabledSoloMaps;
        if(!pool.contains(id)||disabled.remove(id))return;
        if(!draft.canDisable(id,pool,disabled))throw new IllegalArgumentException(last);
        disabled.add(id);
    }
    void validateMapSettings(AdminKitDraft draft){
        if(Loadouts.fixedMatch(draft.kitKey))return;
        boolean islands=BedWars.kit(draft.kitKey);
        for(boolean team:List.of(false,true)){
            if(islands&&team)continue;
            var type=islands?AdminKitDraft.Pool.DEFAULT:team?draft.duoPool:draft.soloPool;
            var maps=plugin.flow.poolMaps(draft.kitKey,team,type);
            var blocked=team?draft.disabledDuoMaps:draft.disabledSoloMaps;
            if((type!=AdminKitDraft.Pool.DEFAULT||!maps.isEmpty())&&blocked.containsAll(maps))
                throw new IllegalArgumentException(plugin.files.menus.getString("pvp.maps.last"));
        }
    }
    private void open(Player p,String kit,Draft draft,Consumer<Draft> back,boolean rules){
        Menus.require(p,"arena.use");
        if(plugin.games.room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId())||p.isDead())return;
        var section=Objects.requireNonNull(plugin.files.menus.getConfigurationSection("pvp"));
        var page=plugin.menus.page(p,rules?36:54,rules?"arena-match-rules":LegacyKits.contains(kit)?"legacy-pvp":PAGE,Map.of());
        if(Loadouts.fixedMatch(kit))page.plainKitSlots=new HashSet<>();
        page.reopen=()->open(p,kit,draft,back,rules);
        var effective=PvpRules.forMode(kit,draft.rules());
        for(String key:FIELDS){
            if(matchRule(key)!=rules)continue;
            if(!visible(key,kit)){
                if(Loadouts.fixedMatch(kit))page.plainKitSlots.add(section.getInt(rules?"rule-layout."+key:"fields."+key+".slot",-1));
                continue;
            }
            var cfg=Objects.requireNonNull(section.getConfigurationSection("fields."+key));
            int slot=rules?section.getInt("rule-layout."+key):cfg.getInt("slot");
            if(key.equals("arrows")){
                plugin.menus.put(page,cfg.getInt("slot"),icon(cfg,cfg.getStringList("lore")),
                        e->arrowSettings(p,kit,draft,back));
                continue;
            }
            var item=icon(cfg,lore(section,key,effective));
            plugin.menus.put(page,slot,item,e->{
                var next=draft.change(key,e.isRightClick(),e.isShiftClick());
                open(p,kit,next,back,rules);
            });
        }
        if(!rules&&LegacyKits.contains(kit)){
            var entry=Objects.requireNonNull(section.getConfigurationSection("legacy-kb.entry"));
            plugin.menus.put(page,section.getInt("fields.kb.slot",11),icon(entry,entry.getStringList("lore")),
                    e->legacyKb(p,kit,draft,back));
        }
        plugin.menus.control(page,section.getInt(rules?"rule-layout.back":"back"),"return",Map.of(),e->back.accept(draft));
        // Menus.show replaces actions and changed cells in the existing matching inventory.
        plugin.menus.show(p,page);
    }

    private void arrowSettings(Player p,String kit,Draft draft,Consumer<Draft> back){
        Menus.require(p,"arena.use");
        if(plugin.games.room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId())||p.isDead())return;
        var section=Objects.requireNonNull(plugin.files.menus.getConfigurationSection("pvp"));
        var cfg=Objects.requireNonNull(section.getConfigurationSection("arrow-settings"));
        var page=plugin.menus.page(p,45,"arena-arrows",Map.of());
        page.reopen=()->arrowSettings(p,kit,draft,back);
        var r=draft.rules();
        var a=r.arrowRules();
        for(String key:List.of("visuals","mode","moving","bow","crossbow","shield","knockback","initial","maximum","growth","delay")){
            int number=switch(key){
                case "initial"->a.initial(); case "maximum"->a.maximum();
                case "growth"->a.growth(); case "delay"->a.delay(); default->-1;
            };
            if(number>=0&&a.mode()!=ArrowRules.Mode.CUSTOM)continue;
            var option=Objects.requireNonNull(cfg.getConfigurationSection("fields."+key));
            var lines=new ArrayList<>(option.getStringList("lore"));
            if(number>=0){
                boolean ticks=key.equals("delay");
                lines.add(cfg.getString(ticks?"ticks":"amount").replace("{value}",ticks?String.valueOf(number):
                        BigDecimal.valueOf(number,2).stripTrailingZeros().toPlainString()));
                lines.add(cfg.getString(ticks?"tick-step":"step"));
            }else{
                int selected=switch(key){
                    case "mode"->a.mode().ordinal(); case "moving"->r.arrows()?1:0;
                    case "visuals"->a.visuals()?1:0; case "bow"->a.bow()?1:0;
                    case "crossbow"->a.crossbow()?1:0; case "shield"->a.shield()?1:0;
                    case "knockback"->a.knockback()?1:0; default->throw new IllegalArgumentException(key);
                };
                var choices=key.equals("mode")?option.getStringList("options"):section.getStringList("toggle");
                for(int i=0;i<choices.size();i++)lines.add(section.getString(i==selected?"selected":"unselected")+choices.get(i));
                lines.add(section.getString("cycle"));
            }
            plugin.menus.put(page,option.getInt("slot"),icon(option,lines),e->{
                var next=key.equals("moving")?r.withArrows(!r.arrows()):r.withArrowRules(a.change(key,e.isRightClick(),e.isShiftClick()));
                arrowSettings(p,kit,new Draft(next,draft.custom(),draft.limit()),back);
            });
        }
        plugin.menus.control(page,cfg.getInt("back"),"return",Map.of(),e->open(p,kit,draft,back,false));
        plugin.menus.show(p,page);
    }

    private void legacyKb(Player p,String kit,Draft draft,Consumer<Draft> back){
        Menus.require(p,"arena.use");
        if(!LegacyKits.contains(kit)||plugin.games.room(p)!=null||plugin.maps.editors.containsKey(p.getUniqueId())||p.isDead())return;
        var cfg=Objects.requireNonNull(plugin.files.menus.getConfigurationSection("pvp.legacy-kb"));
        var page=plugin.menus.page(p,36,"legacy-kb",Map.of());
        var kb=draft.rules().legacy().kb();
        for(var field:LegacyKnockback.Field.values()){
            var option=Objects.requireNonNull(cfg.getConfigurationSection("fields."+field.key));
            var lore=new ArrayList<>(option.getStringList("lore"));
            lore.add(cfg.getString("current")+kb.label(field));
            lore.add(cfg.getString(field.percent()?"percent":"amount"));
            plugin.menus.put(page,option.getInt("slot"),icon(option,lore),e->{
                var next=kb.change(field,e.isRightClick(),e.isShiftClick());
                var rules=draft.rules().withLegacy(draft.rules().legacy().withKb(next));
                legacyKb(p,kit,new Draft(rules,draft.custom(),draft.limit()),back);
            });
        }
        plugin.menus.control(page,cfg.getInt("back"),"return",Map.of(),e->open(p,kit,draft,back,false));
        plugin.menus.show(p,page);
    }

    private static int shieldMode(PvpRules r){return !r.shields()?0:r.shieldMs()==0?1:2;}
    private static int step(int n,int delta,int max){
        int next=n+delta;
        return next>max?0:next<0?max:next;
    }
    private static double radius(double value,int dir){
        return step((int)Math.round(100*value),dir*5,50)/100.0;
    }
    /** Keep the last custom profile and positive shield limit while cycling through presets. */
    record Draft(PvpRules rules,PvpRules.Kb custom,int limit){
        Draft(PvpRules r){this(r,r.kb().mode()==PvpRules.KbMode.CUSTOM?r.kb():PvpRules.Kb.preset(PvpRules.KbMode.CUSTOM),
                r.shieldMs()>0?r.shieldMs():100);}
        Draft change(String key,boolean right){return change(key,right,false);}
        Draft change(String key,boolean right,boolean fine){
            int dir=right?-1:1;
            var r=rules;
            var k=r.kb();
            var legacy=r.legacy();
            var next=switch(key){
                case "legacyBlock"->r.withLegacy(new PvpRules.Legacy(!legacy.block(),legacy.rodDamage(),legacy.mute(),legacy.kb()));
                case "legacyMute"->r.withLegacy(new PvpRules.Legacy(legacy.block(),legacy.rodDamage(),!legacy.mute(),legacy.kb()));
                case "legacyRod"->r.withLegacy(new PvpRules.Legacy(legacy.block(),
                        step((int)Math.round(legacy.rodDamage()*10),dir*(fine?1:5),100)/10D,legacy.mute(),legacy.kb()));
                case "crystals"->r.withCrystals(!r.crystals());
                case "positions"->r.withPositions(!r.positions());
                case "arrows"->r.withArrows(!r.arrows());
                case "items"->r.withItems(!r.items());
                case "momentum"->r.withMomentum(!r.momentum());
                case "windWall"->{
                    var modes=PvpRules.WindWall.values();
                    yield r.withWindWall(modes[step(r.windWall().ordinal(),dir,modes.length-1)]);
                }
                case "dropSpread"->r.withVanillaDropSpread(!r.vanillaDropSpread());
                case "playerDropChance"->r.withPlayerDropChance(step(r.playerDropChance(),dir*(fine?1:5),100));
                case "startFood"->r.withStartFood(step(r.startFood(),dir,20));
                case "startSaturation"->r.withStartSaturation(step(r.startSaturation(),dir,20));
                case "crafting"->r.withCrafting(!r.crafting());
                case "placing"->r.withPlacing(!r.placing());
                case "mining"->r.withMining(!r.mining());
                case "rewind"->r.withRewindMs(step(r.rewindMs(),dir*25,150));
                case "totem"->r.withTotemMs(step(r.totemMs(),dir*25,150));
                case "pearl"->r.withPearlRadius(radius(r.pearlRadius(),dir));
                case "wind"->r.withWindRadius(radius(r.windRadius(),dir));
                case "shields"->switch(step(shieldMode(r),dir,2)){
                    case 0->r.withShields(false);
                    case 1->r.withShields(true).withShieldMs(0);
                    default->r.withShields(true).withShieldMs(limit);
                };
                case "shieldLimit"->r.withShields(true).withShieldMs(step(r.shieldMs(),dir*25,150));
                case "kb"->{
                    var modes=PvpRules.KbMode.values();
                    var mode=modes[step(k.mode().ordinal(),dir,modes.length-1)];
                    yield r.withKb(mode==PvpRules.KbMode.CUSTOM?custom:PvpRules.Kb.preset(mode));
                }
                case "sync","horizontal","vertical","sprint","air"->r.withKb(new PvpRules.Kb(PvpRules.KbMode.CUSTOM,
                        key.equals("sync")?!k.sync():k.sync(),
                        key.equals("horizontal")?step(k.horizontal(),dir*5,200):k.horizontal(),
                        key.equals("vertical")?step(k.vertical(),dir*5,200):k.vertical(),
                        key.equals("sprint")?step(k.sprint(),dir*5,200):k.sprint(),
                        key.equals("air")?step(k.air(),dir*5,200):k.air()));
                default->throw new IllegalArgumentException("无效的对决优化选项。");
            };
            return new Draft(next,next.kb().mode()==PvpRules.KbMode.CUSTOM?next.kb():custom,next.shieldMs()>0?next.shieldMs():limit);
        }
    }

    static List<String> lore(ConfigurationSection section,String key,PvpRules r){
        var cfg=Objects.requireNonNull(section.getConfigurationSection("fields."+key));
        var lines=new ArrayList<>(cfg.getStringList("lore"));
        var k=r.kb();
        String action="cycle";
        switch(key){
            case "legacyRod"->{
                lines.add(section.getString("current")+r.legacy().damageText()+" 点");
                action="rod";
            }
            case "playerDropChance"->{
                lines.add(section.getString("current")+r.playerDropChance()+"%");
                action="chance";
            }
            case "startFood"->{
                lines.add(section.getString("current")+r.startFood()+" / 20");
                action="food";
            }
            case "startSaturation"->{
                lines.add(section.getString("current")+r.startSaturation()+" / 20");
                action="saturation";
            }
            case "pearl","wind"->{
                double v=key.equals("pearl")?r.pearlRadius():r.windRadius();
                String value=v==0?section.getString("vanilla"):"+"+BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()+" 格";
                lines.add(section.getString("current")+value);
                action="radius";
            }
            case "rewind","shieldLimit","totem"->{
                int v=key.equals("rewind")?r.rewindMs():key.equals("totem")?r.totemMs():r.shieldMs();
                lines.add(section.getString("current")+(v==0?section.getString("off"):v+" ms"));
                action="time";
            }
            case "horizontal","vertical","air","sprint"->{
                int v=switch(key){case "horizontal"->k.horizontal();case "vertical"->k.vertical();case "air"->k.air();default->k.sprint();};
                lines.add(section.getString("current")+v+"%");
                action="percent";
            }
            default->{
                int selected=switch(key){
                    case "kb"->k.mode().ordinal();
                    case "shields"->shieldMode(r);
                    case "crystals"->r.crystals()?1:0;
                    case "legacyBlock"->r.legacy().block()?1:0;
                    case "legacyMute"->r.legacy().mute()?1:0;
                    case "positions"->r.positions()?1:0;
                    case "arrows"->r.arrows()?1:0;
                    case "items"->r.items()?1:0;
                    case "momentum"->r.momentum()?1:0;
                    case "crafting"->r.crafting()?1:0;
                    case "placing"->r.placing()?1:0;
                    case "mining"->r.mining()?1:0;
                    case "dropSpread"->r.vanillaDropSpread()?1:0;
                    case "windWall"->r.windWall().ordinal();
                    case "sync"->k.sync()?1:0;
                    default->throw new IllegalArgumentException("无效的对决优化选项。");
                };
                var choices=cfg.isList("options")?cfg.getStringList("options"):section.getStringList("toggle");
                for(int i=0;i<choices.size();i++)lines.add(section.getString(i==selected?"selected":"unselected")+choices.get(i));
            }
        }
        if(action.equals("percent")||key.equals("sync"))lines.add(section.getString("custom"));
        lines.add("");
        lines.add(section.getString(action));
        return lines;
    }
}
