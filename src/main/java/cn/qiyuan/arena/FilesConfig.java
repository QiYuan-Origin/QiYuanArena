package cn.qiyuan.arena;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;

final class FilesConfig {
    private static final List<String> ORIGINAL_ROUND_POOL=List.of("r02","r03","r04","r06");
    private static final List<String> ROUND_POOL_V4=List.of("r02","r03","r04","r06","r07","r08","r09","r10","r11","r12","r13","r14","r15","r16","r17","r19","r21","r22","r23","r25","r26","r28","r30","r31","r34","r35","r36","r37","r38","r39","r40","r41","r44","r47","r48","r52","r54");
    private static final List<String> MAIN_BUTTONS=List.of("list","quick","create","private","duel-sword","duel-flash","duel-mace","duel-crystal");
    private final ArenaPlugin plugin;
    YamlConfiguration messages, menus, studio, maps, kits, presets, hotbar, flash;
    BedWarsItems.FireballKb fireballKb;
    RogueCards rogueCards;
    FilesConfig(ArenaPlugin plugin) { this.plugin = plugin; }
    void loadStudio(){
        String name="menus/studio.yml";
        if(!new File(plugin.getDataFolder(),name).isFile())plugin.saveResource(name,false);
        var next=read(name);
        if(next.getInt("config_version")<3){
            try(var in=java.util.Objects.requireNonNull(plugin.getResource(name))){
                var defaults=new YamlConfiguration();
                defaults.load(new java.io.InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8));
                migrateMaceStudio(next,defaults);
            }catch(IOException|org.bukkit.configuration.InvalidConfigurationException e){
                throw new IllegalStateException("配置读取失败："+name,e);
            }
        }
        if("&8正在进行的对局 · 全部旁观".equals(next.getString("pages.arena-watch.title")))
            next.set("pages.arena-watch.title","&8旁观所有对局");
        // A pre-split Studio file could customize a single shared Bed Wars
        // template. The in-memory fallback yields to an explicit 1.8 page.
        for(String key:BedWars.MODERN)copyRecord(next,"pages.kit-"+key,"pages.kit-legacy-"+key);
        removeLobbyBootDecoration(next);
        migrateProfile(next);
        removeRetiredFlashTemplates(next);
        removeRetiredStudio(next);
        migrateMonsterStudio(next);
        Studio.validate(next);
        Studio.migrateTeamMenus(next);
        Studio.migratePartyMenu(next);
        for(String id:List.of("layout-edit","free-kit-editor"))Studio.migrateOffhand(next.getConfigurationSection("pages."+id));
        if(plugin.loadouts!=null)StudioKits.verify(plugin,next);
        studio=next;
        if(plugin.studioSync!=null)plugin.studioSync.refreshNextTick();
    }

    static void migrateMaceStudio(YamlConfiguration target,YamlConfiguration defaults){
        String path="pages.kit-mace";
        var current=target.getConfigurationSection(path);
        var stock=defaults.getConfigurationSection(path);
        if(current==null||stock==null)return;
        var previous=new java.util.HashMap<>(stock.getValues(true));
        previous.entrySet().removeIf(entry->entry.getValue() instanceof org.bukkit.configuration.ConfigurationSection);
        previous.put("slots.18.material","ender_pearl");
        previous.put("slots.18.count",16);
        previous.remove("slots.18.flight");
        var configured=new java.util.HashMap<>(current.getValues(true));
        configured.entrySet().removeIf(entry->entry.getValue() instanceof org.bukkit.configuration.ConfigurationSection);
        if(!configured.equals(previous))return;
        current.set("slots.18.material",stock.getString("slots.18.material"));
        current.set("slots.18.count",stock.getInt("slots.18.count"));
        current.set("slots.18.flight",stock.getInt("slots.18.flight"));
    }
    // Remove only the old built-in grid models. Other Studio overrides still belong to the owner.
    static void migrateMonsterStudio(YamlConfiguration config){
        String root="pages.arena-flash-monsters.slots.";
        var grid=List.of(12,13,14,21,22,23,30,31,32);
        var kinds=List.of("zombie","husk","drowned","skeleton","stray","bogged","wither_skeleton","pillager","vindicator");
        for(int i=0;i<grid.size();i++){
            var cell=config.getConfigurationSection(root+grid.get(i));
            if(cell!=null&&!cell.getBoolean("decoration")&&cell.getString("model","").replaceFirst("^minecraft:","").equals(kinds.get(i)+"_spawn_egg"))
                cell.set("model",null);
        }
        var weight=config.getConfigurationSection(root+"49");
        if(weight!=null&&!weight.getBoolean("decoration")&&weight.getString("model","").replaceFirst("^minecraft:","").equals("gold_ingot"))
            weight.set("model",null);
        for(String id:List.of("arena-flash-monsters","arena-monster-gear")){
            String slots="pages."+id+".slots.";
            if(!config.contains("pages."+id))continue;
            if("back".equals(config.getString(slots+"45.sound")))config.set(slots+"45.sound","tab");
            if(!config.contains(slots+"49")||"click".equals(config.getString(slots+"49.sound")))config.set(slots+"49.sound","back");
            if("click".equals(config.getString(slots+"53.sound")))config.set(slots+"53.sound","tab");
        }
    }
    // Retired Kit pages are excluded from the active configuration. Keep the Studio source file intact.
    static void removeRetiredFlashTemplates(YamlConfiguration config){
        for(String kit:FlashRules.RETIRED_KIT_KEYS)config.set("pages.kit-"+kit,null);
    }
    // Work on the loaded draft. The owner's Studio source and unrelated logical slot order stay intact.
    static void removeRetiredStudio(YamlConfiguration config){
        var pages=config.getConfigurationSection("pages");
        if(pages==null)return;
        for(String id:pages.getKeys(false)){
            if(Studio.retiredPage(id)){
                pages.set(id,null);
                continue;
            }
            if(id.startsWith("kit-"))continue;
            var slots=pages.getConfigurationSection(id+".slots");
            if(slots==null)continue;
            int retiredSlot=switch(id){
                case "arena-special","arena-watch-modes" -> 11;
                default -> -1;
            };
            for(String key:slots.getKeys(false)){
                var cell=slots.getConfigurationSection(key);
                if(cell==null)continue;
                boolean retiredModel=cell.getString("model","").startsWith("gamefun:hoplite/");
                boolean oldButton=retiredSlot>=0&&(cell.getInt("source",-1)==retiredSlot
                        ||!cell.contains("source")&&key.equals(String.valueOf(retiredSlot))
                        &&!cell.getBoolean("decoration")&&!cell.getBoolean("deleted"));
                boolean stockLayoutIcon=id.equals("layout-choose")&&key.equals("21")
                        &&cell.getValues(false).equals(java.util.Map.of("model","minecraft:pufferfish_bucket"));
                if(retiredModel||oldButton||stockLayoutIcon){
                    slots.set(key,null);
                    continue;
                }
                for(String trigger:Studio.TRIGGERS){
                    if(!cell.isString(trigger))continue;
                    String action=cell.getString(trigger,"");
                    if(Studio.retiredPage(action)||retiredSlot>=0&&action.equals("slot:"+retiredSlot))
                        cell.set(trigger,"none");
                }
                if(cell.isList("lore"))removeRetiredLore(config,cell.getCurrentPath()+".lore");
            }
        }
    }
    // The first Studio draft used 27 logical cells plus three decorative items on an extra row.
    // Upgrade only this legacy shape in memory. Existing owner order, style and click overrides survive.
    // Only the old Studio decoration named 鞋. Keep actual equipped boots and custom actions.
    static void removeLobbyBootDecoration(YamlConfiguration config){
        var slots=config.getConfigurationSection("pages.hotbar-lobby.slots");
        if(slots==null)return;
        for(String key:List.of("40","36")){
            var cell=slots.getConfigurationSection(key);
            if(cell==null||!cell.getBoolean("decoration")||cell.contains("left")||cell.contains("right"))continue;
            String model=cell.getString("model","");
            if(("minecraft:leather_boots".equals(model)||"leather_boots".equals(model))
                    &&"鞋".equals(cell.getString("name","").replaceAll("(?i)[&§][0-9a-fk-or]","").strip()))
                slots.set(key,null);
        }
    }

    static void migrateProfile(YamlConfiguration config){
        String path="pages.arena-profile.";
        int size=config.getInt(path+"size");
        if(size!=27&&config.contains("pages.arena-profile"))return;
        int capacity=config.contains(path+"rows")?54:45;
        if(config.contains(path+"order")){
            int[] legacy=Studio.order(config.getConfigurationSection("pages.arena-profile"),capacity==54?54:27);
            config.set(path+"order",java.util.stream.IntStream.range(0,capacity).map(i->i<legacy.length?legacy[i]:i).boxed().toList());
        }else{
            config.set(path+"order",java.util.stream.IntStream.range(0,capacity).map(i->i==8?22:i==22?8:i).boxed().toList());
        }
        config.set(path+"size",45);
        java.util.Map.of(28,"钻石剑",31,"钟",34,"蜘蛛网").forEach((index,oldName)->{
            var slot=config.getConfigurationSection(path+"slots."+index);
            if(slot==null||!slot.getBoolean("decoration")||slot.getBoolean("deleted"))return;
            slot.set("decoration",null);
            if(oldName.equals(slot.getString("name")))slot.set("name",null);
        });
    }
    void load() {
        loadStudio();
        var loaded = new java.util.HashMap<String,YamlConfiguration>();
        YamlConfiguration activeHotbar = null;
        for (String name : List.of("config.yml", "messages.yml", "menus/main.yml", "maps.yml", "kits.yml", "presets.yml", "hotbar.yml", "flash.yml", "rogue.yml")) {
            if (!new File(plugin.getDataFolder(), name).isFile()) plugin.saveResource(name, false);
            YamlConfiguration current=read(name);
            try(var in=java.util.Objects.requireNonNull(plugin.getResource(name))){
                var defaults=new YamlConfiguration();defaults.load(new java.io.InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8));
                if(name.equals("maps.yml")||name.equals("kits.yml")||name.equals("presets.yml"))
                    mergeCatalog(current,defaults,name.substring(0,name.length()-4));
                else merge(current,defaults);
                if(name.equals("hotbar.yml"))activeHotbar=hotbarView(current,defaults);
                loaded.put(name,current);
            }catch(IOException|org.bukkit.configuration.InvalidConfigurationException e){throw new IllegalStateException("配置读取失败："+name,e);}
        }
        validate(loaded.get("config.yml"),loaded.get("menus/main.yml"));
        validateHotbar(java.util.Objects.requireNonNull(activeHotbar));
        PitMap.defaults(loaded.get("config.yml"));
        var nextCards=new RogueCards(loaded.get("rogue.yml"));
        var nextFireballKb=BedWarsItems.FireballKb.read(loaded.get("config.yml"));
        loaded.forEach(this::save);
        plugin.reloadConfig();
        messages = loaded.get("messages.yml"); menus = loaded.get("menus/main.yml"); maps = loaded.get("maps.yml"); kits = loaded.get("kits.yml"); presets = loaded.get("presets.yml");
        hotbar=activeHotbar;
        flash=loaded.get("flash.yml");
        rogueCards=nextCards;
        fireballKb=nextFireballKb;
        if(plugin.text!=null)plugin.text.reloadChat();
        if(plugin.serverList!=null)plugin.serverList.reload();
    }
    YamlConfiguration read(String name) {
        var yaml=new YamlConfiguration();try{yaml.load(new File(plugin.getDataFolder(),name));return yaml;}catch(IOException|org.bukkit.configuration.InvalidConfigurationException e){throw new IllegalStateException("配置格式错误："+name,e);}
    }
    // Treat each owner-edited map, rule or kit as a complete record. Never merge coordinates or items across records.
    static void mergeCatalog(YamlConfiguration target,YamlConfiguration defaults,String id){
        if(id.equals("kits"))for(String key:List.of("kakeng","rogue-draft")){
            String path="mode-kits."+key;
            if(!target.contains(path)&&defaults.contains(path))target.set(path,defaults.get(path));
        }
        if(id.equals("kits")&&defaults.contains("admin-icons")&&!target.contains("admin-icons"))
            target.set("admin-icons",defaults.get("admin-icons"));
        if(id.equals("kits"))for(String kit:FlashRules.RETIRED_KIT_KEYS){
            target.set("kits."+kit,null);
            target.set("admin-overrides."+kit,null);
        }
        if(id.equals("presets")){
            var records=target.getConfigurationSection("presets");
            if(records!=null)for(String key:records.getKeys(false)){
                var preset=records.getConfigurationSection(key);
                if(preset!=null&&"FLASH".equals(preset.getString("duel"))
                        &&FlashRules.RETIRED_LOADOUTS.contains(preset.getString("flash-loadout","")))
                    preset.set("flash-loadout","standard");
            }
        }
        int current=target.getInt("config_version",0),next=defaults.getInt("config_version",1);
        if(id.equals("kits")&&defaults.isConfigurationSection("legacy-kits")){
            // Version 13 used one legacy Kit for both entrances. Preserve both the
            // original record and any existing independent edits during the split.
            for(String key:BedWars.MODERN){
                String old="legacy-kits."+key,modern="bedwars-kits."+key,legacy="legacy-kits.legacy-"+key;
                if(current<14&&next>=14){
                    copyRecord(target,old,modern);
                    copyRecord(target,old,legacy);
                    for(String root:List.of("admin-overrides.","admin-icons.","admin-rounds-to-win.",
                            "admin-disabled-maps.","admin-pvp."))
                        copyRecord(target,root+key,root+"legacy-"+key);
                }
                if(!target.contains(modern)&&defaults.contains(modern))
                    target.set(modern+".items",defaults.getList(modern+".items"));
            }
            // Never merge an administrator's item slots with a newer stock loadout.
            for(String key:LegacyKits.ALL){
                String path="legacy-kits."+key;
                if(!target.contains(path)&&defaults.contains(path))target.set(path,defaults.get(path));
            }
        }
        if(id.equals("kits")){
            // AUTO was the former large-map default. It is no longer a valid
            // implicit choice, so migrate every stored Kit override to the
            // safe closed state while preserving all other owner settings.
            var adminPvp=target.getConfigurationSection("admin-pvp");
            if(adminPvp!=null)for(String kit:adminPvp.getKeys(false)){
                String path="admin-pvp."+kit+".wind-wall";
                if("AUTO".equalsIgnoreCase(target.getString(path,"")))target.set(path,"DISABLED");
            }
        }
        if(current>=next)return;
        if(id.equals("kits")&&current<10&&next>=10){
            // Give both sides access to the same stun-slam tools only on an untouched stock loadout.
            String path="kits.mace.items";
            var stock=defaults.getMapList(path);
            var previous=stock.stream().filter(row->!List.of(9,11).contains(row.get("slot"))).toList();
            if(!previous.isEmpty()&&target.getList(path,List.of()).equals(previous)
                    &&!target.contains("admin-overrides.mace")){
                target.set(path,new java.util.ArrayList<>(stock));
            }
            if(current>=9){target.set("config_version",next);return;}
        }
        if(id.equals("kits")&&current<6&&next>=6){
            String path="kits.spearmace.items";
            var items=new java.util.ArrayList<Object>(target.getList(path,List.of()));
            for(int i=0;i<items.size();i++){
                if(!(items.get(i) instanceof java.util.Map<?,?> item))continue;
                String material=String.valueOf(item.get("material"));
                if(!material.equalsIgnoreCase("MACE")&&!material.equalsIgnoreCase("SHIELD"))continue;
                var copy=new java.util.LinkedHashMap<Object,Object>(item);
                var enchants=new java.util.LinkedHashMap<Object,Object>();
                if(copy.get("enchantments") instanceof java.util.Map<?,?> original)enchants.putAll(original);
                if(material.equalsIgnoreCase("MACE")&&current<5&&enchants.isEmpty()){
                    enchants.put("density",5);enchants.put("wind_burst",1);
                }
                String unbreaking=enchants.containsKey("minecraft:unbreaking")?"minecraft:unbreaking":"unbreaking";
                enchants.put(unbreaking,3);copy.put("enchantments",enchants);items.set(i,copy);
            }
            if(!items.isEmpty())target.set(path,items);
        }
        if(id.equals("kits")&&current<5&&next>=5){
            String path="kits.spearmace.items";
            var items=new java.util.ArrayList<Object>(target.getList(path,List.of()));
            var upgraded=defaults.getMapList(path).stream().filter(m->Integer.valueOf(6).equals(m.get("slot"))).findFirst();
            if(upgraded.isPresent()&&java.util.Collections.replaceAll(items,java.util.Map.of("slot",6,"material","MACE"),upgraded.get()))
                target.set(path,items);
            if(current>=4 && next<8){target.set("config_version",next);return;}
        }
        if(id.equals("presets")&&current<5&&next>=5){
            var shipped=defaults.getConfigurationSection(id);
            if(shipped!=null)for(String key:shipped.getKeys(false)){
                String path=id+"."+key+".";
                if(!defaults.getString(path+"map","").equals(target.getString(path+"map"))
                        ||!defaults.getString(path+"kit","").equals(target.getString(path+"kit")))continue;
                int original=key.startsWith("team_")?240:key.startsWith("mace_")?300:600;
                upgrade(target,defaults,path+"round-seconds",original);
            }
            // This revision changes time limits only. Never restore deleted maps/presets.
            if(current>=3){target.set("config_version",next);return;}
        }
        // This release only withdraws maps from the distributed archive.
        // Do not repopulate missing owner records or delete custom worlds.
        if(current==3 && next==4 && (id.equals("maps")||id.equals("presets"))){
            target.set("config_version",next);
            return;
        }
        var defs=defaults.getConfigurationSection(id);
        if(defs!=null)for(String key:defs.getKeys(false)){
            if(current>=3&&id.equals("maps")&&next>=5&&!Games.newCourt(key)&&!BedWars.island(key))continue;
            if(current>=3&&id.equals("kits")&&!List.of("spearmace","cart","spear").contains(key))continue;
            String path=id+"."+key;
            if(target.contains(path))continue;
            var record=defs.getConfigurationSection(key);
            // The second collection only adds new round maps. Respect deletions from the first collection.
            if(current==2&&next>=3&&record!=null&&(id.equals("maps")||id.equals("presets"))){
                String map=id.equals("maps")?key:record.getString("map","");
                if(ORIGINAL_ROUND_POOL.contains(map)||Games.LargeMode.fromMap(map)!=null)continue;
            }
            if(record!=null)for(String field:record.getKeys(true))
                if(!record.isConfigurationSection(field))target.set(path+"."+field,record.get(field));
        }
        target.set("config_version",next);
    }
    private static void copyRecord(YamlConfiguration file,String source,String destination){
        if(!file.contains(source)||file.contains(destination))return;
        var record=file.getConfigurationSection(source);
        if(record==null){file.set(destination,file.get(source));return;}
        // Copy leaves, never alias ConfigurationSections across version-specific paths.
        for(String key:record.getKeys(true))if(!record.isConfigurationSection(key))
            file.set(destination+"."+key,record.get(key));
    }
    private static void upgrade(YamlConfiguration target,YamlConfiguration defaults,String path,Object old){
        if(old.equals(target.get(path))&&defaults.isSet(path))target.set(path,defaults.get(path));
    }
    private static void removeRetiredLore(YamlConfiguration target,String key){
        var lines=target.getStringList(key);
        if(lines.isEmpty())return;
        var updated=lines.stream().map(line->line
                .replace("闪光、Hoplite、1.8 PvP、肉鸽","闪光、1.8 PvP、肉鸽")
                .replace("&7闪光、Hoplite","&7闪光、1.8 PvP、肉鸽")
                .replace("Hoplite 神器、Flash 闪光","Flash 闪光")).toList();
        if(!updated.equals(lines))target.set(key,updated);
    }
    // Runs before validation even on a current schema: Studio can republish an older draft after an upgrade.
    private static void removeRetiredMode(YamlConfiguration target,YamlConfiguration defaults){
        if(defaults.isConfigurationSection("duels.kit-rounds-to-win")){
            var rounds=target.getConfigurationSection("duels.kit-rounds-to-win");
            if(rounds!=null)for(String kit:rounds.getKeys(false))if(Loadouts.retired(kit))rounds.set(kit,null);
            String path="duels.health-display.disabled-kits";
            var disabled=target.getStringList(path);
            if(disabled.removeIf(Loadouts::retired))target.set(path,disabled);
        }
        if(defaults.contains("kits.sword.slot")){
            target.set("kits.hop",null);
            target.set("kits.hoplite",null);
        }
        if(defaults.contains("layout.main-size")){
            for(String key:List.of("titles.artifacts","buttons.duel-hoplite","buttons.artifact",
                    "layout.room-artifact","layout.settings.artifact","arena.queue.artifact","arena.kits.hop",
                    "party-ui.soul-title","party-ui.soul-name"))target.set(key,null);
            for(String key:List.of("buttons.admin-kit-special","arena.buttons.special","arena.buttons.watch-special"))
                removeRetiredLore(target,key+".lore");
        }
        if(!defaults.isList("help-player"))return;
        for(String key:List.of("hoplite","duel-artifact-selected","help-duels.hoplite","help-duels.hop"))target.set(key,null);
        for(String id:List.of("duel-usage","p98fb825807","pd4b6e05bc1","p3369b45634","pbb05f52a5d","p8785997fd5",
                "p849fe67f39","p688254f4fb","pbc41822a54","pbb97a9c43d"))target.set("phrases."+id,null);
        for(String field:List.of("source","text"))
            upgrade(target,defaults,"phrases.pd697e0569d."+field,"请选择剑斗、神器决斗或闪光决斗。");
        upgrade(target,defaults,"pack-prompt","&f加载 Arena 战斗信息栏与神器材质");
        if(target.isString("arena-duel-usage"))target.set("arena-duel-usage",stripRetiredKit(target.getString("arena-duel-usage","")));
        for(String key:List.of("help-player","help-lobby","help-admin")){
            if(!target.isList(key))continue;
            var lines=target.getStringList(key);
            lines.removeIf(line->line.replaceAll("(?i)[&§][0-9a-fk-or]","").stripLeading()
                    .matches("(?i)^/(?:arena\\s+)?(?:artifact|(?:quick|duel)\\s+hop(?:lite)?)(?:\\s.*)?$"));
            lines.replaceAll(FilesConfig::stripRetiredKit);
            target.set(key,lines);
        }
    }
    private static String stripRetiredKit(String line){
        return line.replaceAll("(?i)(?<![a-z0-9_-])hop(?:lite)?\\||\\|hop(?:lite)?(?![a-z0-9_-])","");
    }
    static void merge(YamlConfiguration target,YamlConfiguration defaults){
        removeRetiredMode(target,defaults);
        if(defaults.contains("gear.weapon-axe.tiers")&&defaults.contains("selection-seconds"))
            RogueCards.migrate(target);
        if(defaults.contains("rogue-draw.dialog-title")){
            String old=target.getString("titles.rogue-draw");
            if(old!=null&&!old.equals("&8第 {round} 回合结束 · 选择升级")&&!target.contains("rogue-draw.dialog-title"))
                target.set("rogue-draw.dialog-title",old);
            for(String key:List.of("rogue-draw.slots","rogue-draw.status-slot","titles.rogue-draw"))target.set(key,null);
            for(String key:defaults.getKeys(true)){
                if(key.endsWith(".rogue-draft.detail")&&"木斧开局，每轮结束三选一升级装备".equals(target.getString(key)))
                    target.set(key,defaults.getString(key));
            }
        }
        if(defaults.contains("texts.draft-locked")&&"抽卡肉鸽固定以木斧开局，装备在回合结束后选择升级。".equals(target.getString("texts.draft-locked")))
            target.set("texts.draft-locked",defaults.getString("texts.draft-locked"));
        for(String key:BedWars.MODERN){
            if(defaults.contains("duels.kit-rounds-to-win.legacy-"+key)&&target.getInt("config_version")<20)
                copyRecord(target,"duels.kit-rounds-to-win."+key,"duels.kit-rounds-to-win.legacy-"+key);
            if(defaults.contains("arena.legacy-options.legacy-"+key)&&target.getInt("config_version")<46){
                String old="arena.legacy-options."+key+".",modern="arena.kits."+key+".";
                String legacy="arena.legacy-options.legacy-"+key+".";
                copyRecord(target,old+"slot",legacy+"slot");
                for(String field:List.of("name","material","detail")){
                    String stock=switch(field){
                        case "name" -> BedWars.KIT.equals(key)?"普通起床战争":"道具起床战争";
                        case "material" -> BedWars.KIT.equals(key)?"RED_BED":"FIRE_CHARGE";
                        default -> BedWars.KIT.equals(key)?"搭桥拆床，摧毁敌方床后击败对手":"使用火球、TNT 和金苹果攻防，拆床后击败对手";
                    };
                    if(!stock.equals(target.getString(old+field))){
                        copyRecord(target,old+field,modern+field);
                        copyRecord(target,old+field,legacy+field);
                    }
                }
            }
        }
        upgrade(target,defaults,"help-legacy","&b/quick 1.8 &7选择经典剑斗、UHC 或 Pot，&b/duel <玩家> 1.8 &7发起决斗");
        upgrade(target,defaults,"kits.legacy.label","Classic · UHC · Pot");
        // Preserve owner-written MOTDs, including either independently edited line.
        upgrade(target,defaults,"server-list.title","&#FF80B2&l起源&#FFACCB&l竞技场 &#E879A6· &#FFE2EF1.21.11");
        upgrade(target,defaults,"pvp.maps.types.ROUND","圆形小图");
        upgrade(target,defaults,"pvp.categories.rules.bedwars-lore",List.of("&7调整合成、初始饱食度和饱和度"));
        if(target.getInt("config_version",0)<19&&defaults.isList("duels.bedwars-maps")){
            // Update the unmodified factory rotation only. An explicit owner list stays authoritative.
            var prior=defaults.getStringList("duels.map-pool").stream().filter(id->!Games.newCourt(id)).toList();
            if(prior.equals(target.getList("duels.map-pool")))target.set("duels.map-pool",defaults.getStringList("duels.map-pool"));
        }
        upgrade(target,defaults,"pvp.fields.arrows.name","&b箭矢同步");
        upgrade(target,defaults,"pvp.fields.arrows.lore",List.of("&7同步射出的箭矢"));
        if(defaults.contains("arena.buttons.custom-kit.queue-lore")&&target.getInt("config_version")<39){
            upgrade(target,defaults,"arena.buttons.custom-kit.name","自定义 Kit");
            upgrade(target,defaults,"arena.buttons.special.lore",List.of("&8- &f查看玩家们所有投稿的有趣决斗模式"));
        }
        if(defaults.contains("arena.buttons.map-floor")&&target.getInt("config_version")<38)
            upgrade(target,defaults,"arena.buttons.map-large.lore",List.of("&7已发布 &f{count} &7张","&e点击选择"));
        if(defaults.contains("pvp.categories")){
            upgrade(target,defaults,"pvp.categories.maps.lore",List.of("&7选择匹配时可用的地图","&7保存 Kit 后生效"));
            upgrade(target,defaults,"pvp.maps.enabled.lore",List.of("&7{type}","&a已启用 · 点击禁用"));
            upgrade(target,defaults,"pvp.maps.disabled.lore",List.of("&7{type}","&c已禁用 · 点击启用"));
            upgrade(target,defaults,"pvp.entry.name","&bPvP 优化");
            upgrade(target,defaults,"pvp.legacy-entry.name","&61.8 PvP 设置");
            upgrade(target,defaults,"buttons.admin-kit-pvp.name","&bKit 默认 PvP 优化");
            upgrade(target,defaults,"titles.arena-pvp","&8本场对决 · PvP 优化");
        }
        if(defaults.contains("pvp.wind-wall")
                &&"AUTO".equalsIgnoreCase(target.getString("pvp.wind-wall","")))
            target.set("pvp.wind-wall","DISABLED");
        // Upgrade only the previously shipped stock choices. A custom owner
        // list remains untouched, but no installation keeps the old map-based
        // default in the visible menu.
        if(defaults.contains("pvp.fields.windWall.options")
                &&target.getStringList("pvp.fields.windWall.options")
                    .equals(List.of("跟随地图（大图开、小图关）","开启","关闭")))
            target.set("pvp.fields.windWall.options",defaults.getStringList("pvp.fields.windWall.options"));
        // Older custom PvP menus can already occupy the newly assigned slot.
        for(String field:List.of("dropSpread","windWall","legacyBlock","legacyRod","legacyMute")){
            String added="pvp.fields."+field+".slot";
            if(!defaults.contains(added)||target.contains(added))continue;
            var used = new java.util.HashSet<Integer>();
            used.add(target.getInt("pvp.back", defaults.getInt("pvp.back")));
            for(String key:PvpMenu.FIELDS){
                if(key.equals(field))continue;
                String path="pvp.fields."+key+".slot";
                used.add(target.getInt(path,defaults.getInt(path)));
            }
            int preferred=defaults.getInt(added);
            for(int offset=0;offset<54;offset++){
                int slot=(preferred+offset)%54;
                if(!used.contains(slot)){
                    target.set(added,slot);
                    break;
                }
            }
        }
        // Replace only the previously shipped round banners; leave customized messages intact.
        upgrade(target,defaults,"round-intro.header","&7&m----------------&r &7第 &e{round} &7回合 &r&7&m----------------");
        upgrade(target,defaults,"round-report.header","&7&m----------------&r &7第 &e{round} &7回合结束 &r&7&m----------------");
        // Both paging controls use the white glass model. Retain owner text and other buttons.
        for(String key:List.of("previous","next")){
            String path="buttons."+key+".material";
            if("WHITE_STAINED_GLASS_PANE".equals(defaults.getString(path))&&target.contains(path))
                target.set(path,defaults.getString(path));
        }
        if(defaults.contains("arena.buttons.flash-monster-mode")){
            String stem="arena.buttons.flash-monster-";
            upgrade(target,defaults,"titles.arena-flash-monsters","&8闪光怪物挑战 · 阵容配置");
            upgrade(target,defaults,"titles.arena-flash-monsters","&8怪物队伍对决 · {side}阵容");
            upgrade(target,defaults,"titles.arena-monster-gear","&8{side}装备禁用 · 选择怪物");
            upgrade(target,defaults,stem+"entry.name","&c闪光怪物阵容");
            upgrade(target,defaults,stem+"start.lore",List.of("&c我方 &f{allies} 只 &8· &7{ally-mode}","&9敌方 &f{enemies} 只 &8· &7{enemy-mode}","&e点击 &7按当前阵容开始"));
            upgrade(target,defaults,stem+"start-disabled.name","&7敌方尚无怪物");
            upgrade(target,defaults,stem+"start-disabled.lore",List.of("&7请先给敌方添加至少一只怪物"));
            // Existing per-type edits win. Exact old defaults now inherit the shared type template.
            var oldNames=java.util.Map.of("zombie","&2僵尸","husk","&6尸壳","drowned","&3溺尸",
                    "skeleton","&f骷髅","stray","&b流浪者","bogged","&2沼骸",
                    "wither_skeleton","&8凋灵骷髅","pillager","&7掠夺者","vindicator","&7卫道士");
            oldNames.forEach((id,label)->{
                String path=stem+id+".name";
                if((label+" &8· &f{value}").equals(target.getString(path)))target.set(path,null);
            });
            for(var type:FlashMonsterPlan.types()){
                String root=stem+type.name().toLowerCase(java.util.Locale.ROOT)+".";
                var lore=target.getStringList(root+"lore");
                if(lore.equals(List.of("&7当前数量 &f{value}","&7队伍怪物总量 &f{total} &8/ &f2048","&e左键 &7增加 1 只  &b右键 &7减少 1 只","&dShift 点击 &7调整 64 只"))
                        ||lore.equals(defaults.getStringList(stem+"type.lore"))&&!lore.isEmpty())target.set(root+"lore",null);
            }
            upgrade(target,defaults,stem+"weight.lore",List.of("&7影响生成怪物装备的品质权重","&7范围 0%–50%","&e左键 &7增加 1%  &b右键 &7减少 1%","&dShift 点击 &7调整 10%"));
            upgrade(target,defaults,stem+"start.name","&a开始闪光怪物挑战");
            upgrade(target,defaults,stem+"start.lore",List.of("&7敌方怪物总数 &f{total}","&e点击 &7按当前阵容开始"));
            upgrade(target,defaults,stem+"start-disabled.name","&7尚未配置怪物");
            upgrade(target,defaults,stem+"start-disabled.lore",List.of("&7当前总量为 0，至少添加一只怪物后才能开始"));
        }
        upgrade(target,defaults,"arena.buttons.split-open.lore",List.of("&7与队友分成红蓝两队对战","&e点击选择 Kit"));
        upgrade(target,defaults,"buttons.choose.lore",List.of("&7每套 Kit 独立保存物品位置","&e点击查看全部 13 套 Kit"));
        upgrade(target,defaults,"buttons.enchant.lore",List.of("&7只显示这件物品支持的附魔","&e点击进入，左右键调整等级"));
        upgrade(target,defaults,"titles.arena-watch","&8正在进行的对局");
        upgrade(target,defaults,"arena.buttons.watch.name","&b旁观对局");
        upgrade(target,defaults,"arena.buttons.watch.lore",List.of("&7查看正在进行且允许旁观的对局","&e点击选择一场比赛"));
        upgrade(target,defaults,"texts.room-lore",List.of("&7玩法：&f{mode}","&7地图：&f{map}","&7人数：&f{players}/{capacity}","&7状态：&f{state}","&7左键加入 · 右键观战"));
        upgrade(target,defaults,"arena.buttons.watching.lore",List.of("&7参赛者 · &f{players}","&7正在旁观 · &f{count} 人","&e点击旁观 · /arena leave 返回"));
        if(defaults.contains("pvp-invitation")){
            upgrade(target,defaults,"help-challenge","&b/duel <玩家> [Kit] [先赢局数] &7发起对决");
            upgrade(target,defaults,"duel-usage","用法：/duel <玩家> [Kit] [先赢局数]，或 /duel accept|deny|cancel");
        }
        if(defaults.contains("spectate-joined")){
            upgrade(target,defaults,"spectate-joined","&7已进入旁观，&b/spec inv [玩家] &7查看实时背包，&e/leave &7返回。");
            // Only replace exact shipped entries. Keep server-specific help, ordering and translations.
            for(String key:List.of("party-invite","flow-queued","flow-invite","party-usage","request-usage","help-requests-answer",
                    "help-duels.spearmace","help-duels.cart","help-duels.mace","help-duels.crystal")){
                String value=defaults.getString(key,"");
                upgrade(target,defaults,key,value.replace("/quick ","/arena duel ").replaceFirst("/(party|leave|requests) ","/arena $1 "));
            }
            for(String key:List.of("help-player","help-lobby"))if(target.isList(key)){
                var lines=new java.util.ArrayList<>(target.getStringList(key));
                for(String line:defaults.getStringList(key)){
                    String old=line.replaceAll("/(party|pack|layout|requests|challenge) ","/arena $1 ");
                    if(line.startsWith("&b/leave "))old="&b/arena quick | leave &7匹配或离开对局";
                    if(line.startsWith("&b/spectate "))old="&b/arena spectate [玩家] &7旁观正在进行的对局";
                    if(line.startsWith("&b/quick "))old="&b/arena duel sword|flash|mace|crystal|spearmace|cart &7匹配或创建对应决斗";
                    java.util.Collections.replaceAll(lines,old,line);
                }
                target.set(key,lines);
            }
        }
        upgrade(target,defaults,"flow-expired","&7邀请已过期。");
        upgrade(target,defaults,"help-challenge","&b/duel <玩家> [Kit] &7选择装备后确认发送 Duel");
        upgrade(target,defaults,"help-challenge","&b/duel <玩家> [Kit] [先赢局数] &7发起对决，&b/duel <玩家> settings &7调整规则");
        upgrade(target,defaults,"arena.modes.duel.lore","选择在线玩家，发送 Duel 邀请");
        upgrade(target,defaults,"duel-usage","用法：/duel <玩家> [Kit]，或 /duel accept|deny|cancel");
        if(defaults.contains("duel-rounds")){
            for(String key:List.of("duel-sent","duel-received"))
                upgrade(target,defaults,key,defaults.getString(key,"").replace(" {rounds} &8·",""));
        }
        if(defaults.contains("help-party")){
            upgrade(target,defaults,"party-usage","用法：/party create|invite|accept|deny|cancel|leave [玩家]");
            upgrade(target,defaults,"party-usage","用法：/arena party invite|accept|leave [玩家]");
            if(target.isList("help-player")){
                var help=new java.util.ArrayList<>(target.getStringList("help-player"));
                if(help.removeIf(line->line.equals("&b/party invite|accept|leave [玩家] &7组队")
                        ||line.equals("&b/arena party invite|accept|leave [玩家] &7组队")))target.set("help-player",help);
            }
        }
        if("&8场地图鉴 · {count} 张".equals(target.getString("titles.arena-atlas")))
            target.set("titles.arena-atlas",defaults.getString("titles.arena-atlas"));
        if("&b竞技场图鉴".equals(target.getString("arena.buttons.atlas.name")))
            target.set("arena.buttons.atlas.name",defaults.getString("arena.buttons.atlas.name"));
        upgrade(target,defaults,"party-ui.profile.lore",List.of("&f{player} &7· {count} 张对战地图","&e点击查看队伍"));
        upgrade(target,defaults,"arena.buttons.atlas.lore",List.of("&7{count} 张已发布地图","&e点击浏览并选择玩法"));
        if(defaults.contains("positions.storage-empty")){
            if ("&e点击选择 · {position}".equals(target.getString("positions.select"))) target.set("positions.select",defaults.getString("positions.select"));
            if ("&e点击交换 · {position}".equals(target.getString("positions.exchange"))) target.set("positions.exchange",defaults.getString("positions.exchange"));
            for (String key:List.of("buttons.cancel.lore","buttons.info.lore","positions.empty.lore")){
                var lines=target.getStringList(key);
                if(lines.isEmpty())continue;
                lines.replaceAll(line->switch(line){
                    case "&7点击空格移动，点击物品交换" -> "&7拖到空格移动，拖到物品上交换";
                    case "&e先点物品，再点目标格" -> "&e拖到空格移动，拖到物品上交换";
                    case "&7先选择要移动的物品" -> "&7可放入对应装备";
                    default -> line;
                });
                target.set(key,lines);
            }
        }
        if(target.getStringList("buttons.choose.lore").equals(List.of("&7每套 Kit 独立保存物品位置","&e点击查看全部 11 套 Kit")))
            target.set("buttons.choose.lore",defaults.getStringList("buttons.choose.lore"));
        if(defaults.contains("party.back.slot")){
            upgrade(target,defaults,"lobby.quick.lore",List.of("","&7选择 Kit 和地图后加入匹配","","&e右键 &7选择套装"));
            upgrade(target,defaults,"lobby.party.lore",List.of("&7邀请好友，组队参加对战","&e右键打开队伍菜单"));
            if(target.getInt("config_version")<5){
                upgrade(target,defaults,"party.invite.material","WRITABLE_BOOK");
                upgrade(target,defaults,"party.invite.name","&a邀请队友");
                upgrade(target,defaults,"party.invite.lore",List.of("&7右键选择在线玩家"));
                upgrade(target,defaults,"party.invite.sound","invite");
            }
        }
        if(defaults.contains("buttons.clear-empty")&&target.getInt("config_version")<3){
            upgrade(target,defaults,"buttons.clear.material","RED_DYE");
            upgrade(target,defaults,"buttons.clear.name","&c清空此格");
            upgrade(target,defaults,"buttons.clear.lore",List.of("&7当前选择：&f{slot}","&e点击清空，可撤销"));
        }
        if(defaults.contains("room-choice.item")){
            upgrade(target,defaults,"titles.editor","&8双方共用装备 · 完成后保存");
            upgrade(target,defaults,"titles.item","&8调整这件物品 · 返回保留修改");
            upgrade(target,defaults,"texts.editor-lore",List.of("&7位置 · &f{slot}","&7左键换物品 · 右键改属性","&7Shift 点击清空 · 保存后双方使用"));
            upgrade(target,defaults,"room-choice.item",List.of("&7正在编辑 · &f{slot}","&7下方只显示这件物品可调整的属性","&7返回保留修改，回到装备页点击保存"));
        }
        if(defaults.contains("arena.buttons.atlas.lore")){
            upgrade(target,defaults,"arena.buttons.atlas.lore",List.of("&7{count} 张已发布地图","&e悬停看实景，点击选择地图"));
            upgrade(target,defaults,"arena.buttons.random.lore",List.of("&7从当前玩法的可用场地分配"));
        }
        // Migrate only the old shipped text. Preserve owner slots, materials and translations.
        if(target.getInt("config_version",0)<2&&defaults.contains("lobby.browse.name")){
            var originals=java.util.Map.of("browse","&f竞技场 &7· &e浏览房间","quick","&f竞技场 &7· &a快速加入","create","&f竞技场 &7· &e创建房间");
            originals.forEach((id,old)->{
                String path="lobby."+id+".";
                if(old.equals(target.getString(path+"name"))){
                    target.set(path+"name",defaults.getString(path+"name"));
                    if(target.getStringList(path+"lore").equals(switch(id){
                        case "browse"->List.of("","&7查看房间、人数与当前状态","","&e右键 &7浏览房间");
                        case "quick"->List.of("","&7为你和小队寻找合适的空位","","&e右键 &7快速加入");
                        default->List.of("","&7选择公共房间或私人房间","","&e右键 &7打开竞技场");
                    }))target.set(path+"lore",defaults.getStringList(path+"lore"));
                }
            });
        }
        if(defaults.contains("loadouts.standard.name")){
            for(String id:FlashRules.RETIRED_LOADOUTS)target.set("loadouts."+id,null);
            if("闪光剑斧".equals(target.getString("loadouts.standard.name")))
                target.set("loadouts.standard.name",defaults.getString("loadouts.standard.name"));
            if("风暴剑、强化斧、投剑与盾牌风弹".equals(target.getString("loadouts.standard.description")))
                target.set("loadouts.standard.description",defaults.getString("loadouts.standard.description"));
        }
        if(defaults.contains("party.pvp.lore"))
            upgrade(target,defaults,"party.pvp.lore",List.of("&7右键设置双人匹配"));
        if(defaults.contains("arena.split.party-tip")){
            upgrade(target,defaults,"arena.modes.team.lore","与队友一起匹配另一支双人队");
            upgrade(target,defaults,"arena.kits.team.detail","双人队伍对战专用，队友之间无伤害");
        }
        if(defaults.contains("lobby.browse.lunge"))upgrade(target,defaults,"lobby.browse.material","COMPASS");
        if(defaults.contains("preferences.time")){
            upgrade(target,defaults,"profile.info.lore",List.of("&7击杀  &f{kills}","&7死亡  &f{deaths}","&7K/D  &a{kd}"));
            upgrade(target,defaults,"profile.settings.name","&e我的设置");
            upgrade(target,defaults,"profile.settings.lore",List.of("&7只调整你自己的偏好","","&e点击打开个人设置"));
            upgrade(target,defaults,"party-ui.shared","&d本场双方使用的装备");
            if(target.getStringList("arena.buttons.profile.lore").equals(List.of("&f{player} &7· {count} 张对战地图","&e点击浏览自定义房间")))
                target.set("arena.buttons.profile.lore",defaults.getStringList("arena.buttons.profile.lore"));
        }
        if(defaults.contains("help-settings")){
            upgrade(target,defaults,"duel-free","自定义配装");
            upgrade(target,defaults,"match-end","&e比赛结束。房间与设置已保留，可以重新准备。");
            for(String section:List.of("help-player","help-lobby")){
                var lines=new java.util.ArrayList<>(target.getStringList(section));
                if(lines.removeIf(line->line.startsWith("&b/arena ")&&line.contains("房间"))){
                    for(String line:defaults.getStringList(section))
                        if(line.matches("&b/(quick|spectate|leave) .*")&&!lines.contains(line))lines.add(line);
                    target.set(section,lines);
                }
            }
        }
        if(defaults.isList("help-player")&&target.isList("help-player")){
            var help=new java.util.ArrayList<>(target.getStringList("help-player"));
            help.remove("&b/arena loadout standard|arsenal|mace &7房主选择双方闪光装备");
            if(defaults.contains("help-duels.spear")){
                for(String line:defaults.getStringList("help-player")){
                    if(line.startsWith("&b/quick "))java.util.Collections.replaceAll(help,line.replace("|spear &7"," &7"),line);
                }
            }
            defaults.getStringList("help-player").stream().filter(line->line.startsWith("&b/quick ")).findFirst()
                .ifPresent(line->java.util.Collections.replaceAll(help,"&b/arena duel sword|flash &7匹配或创建对应决斗",line));
            target.set("help-player",help);
        }
        if(defaults.contains("hud.top")&&target.getInt("config_version")<8){
            upgrade(target,defaults,"prefix","&8[&b竞技场&8] &r");
            var lines=new java.util.ArrayList<>(target.getStringList("hud.lobby"));
            if(lines.removeIf(l->l.contains("{online}")||l.contains("{rooms}")||l.contains("使用快捷栏选择玩法"))){
                for(String line:defaults.getStringList("hud.lobby"))
                    if(!line.contains("{player}")&&lines.stream().noneMatch(other->other.contains(line.substring(line.indexOf('{')))))lines.add(line);
                target.set("hud.lobby",lines);
            }
            upgrade(target,defaults,"defaults.round-seconds",180);
            upgrade(target,defaults,"defaults.score-seconds",600);
            upgrade(target,defaults,"duels.round-seconds",180);
            upgrade(target,defaults,"hud.top","{team} &f{alive}/{team_size} &7| &e{time} &7| &f第 {round} 回合 &7| &f击杀 {kills}");
            upgrade(target,defaults,"hud.scoreboard.round","&f第 {round} 回合 &e{time}");
        }
        if(defaults.contains("arena.kits.flash.detail")){
            upgrade(target,defaults,"arena.kits.flash.material","WIND_CHARGE");
            upgrade(target,defaults,"arena.kits.flash.material","GOLDEN_SPEAR");
            upgrade(target,defaults,"buttons.duel-flash.material","WIND_CHARGE");
            upgrade(target,defaults,"buttons.duel-flash.material","GOLDEN_SPEAR");
            for(String id:FlashRules.RETIRED_LOADOUTS){
                target.set("arena.flash-options."+id,null);
                target.set("party-ui.flash."+id,null);
            }
            upgrade(target,defaults,"buttons.duration.lore",List.of("&7回合淘汰按单回合计时，复活计分按全场计时"));
            upgrade(target,defaults,"arena.queue.preview",List.of("&e左键查看整套装备，再确认匹配","&7Shift + 左键选择地图","&7右键调整排布"));
            upgrade(target,defaults,"arena.queue.join",List.of("&e左键加入匹配，可同时排多个 Kit","&7Shift + 左键选择后再选地图","&7右键调整排布"));
            upgrade(target,defaults,"arena.queue.remove",List.of("&a正在匹配 · 左键取消此项","&7/arena leave 取消全部匹配","&7右键调整排布"));
            upgrade(target,defaults,"arena.kits.flash.detail","闪光风弹盾牌重锤 · 双方使用相同装备");
            upgrade(target,defaults,"arena.kits.flash.detail","风弹盾锤、弩战、核心重锤");
            upgrade(target,defaults,"titles.flash-loadouts","&8闪光决斗装备");
            if("双方使用相同的闪光装备".equals(target.getString("arena.kits.flash.detail")))
                target.set("arena.kits.flash.detail",defaults.getString("arena.kits.flash.detail"));
            if("双人组队，关闭友伤".equals(target.getString("arena.kits.team.detail")))
                target.set("arena.kits.team.detail",defaults.getString("arena.kits.team.detail"));
        }
        if(target.getInt("config_version")<6&&defaults.contains("hud.footer-logo"))
            upgrade(target,defaults,"hud.footer","&7/arena");
        if(target.getInt("config_version")<6&&defaults.contains("party-ui.map-icons")){
            upgrade(target,defaults,"titles.settings","&8房间设置");
            upgrade(target,defaults,"titles.kits","&8选择装备");
            upgrade(target,defaults,"titles.presets","&8选择规则预设");
            upgrade(target,defaults,"titles.editor","&8装备编辑");
            upgrade(target,defaults,"titles.item","&8物品设置");
            upgrade(target,defaults,"buttons.map.name","&e地图：{value}");
            upgrade(target,defaults,"buttons.kit.name","&e装备预设：{value}");
            upgrade(target,defaults,"buttons.preset.name","&e规则预设：{value}");
            upgrade(target,defaults,"texts.editor-lore",List.of("&7左键选择物品 · 右键设置","&7Shift 点击清空","&7首行对应快捷栏，末行依次为护甲和副手"));
            upgrade(target,defaults,"texts.item-lore",List.of("&7左键增加一级，右键减少一级","&7当前等级：{value}"));
            java.util.Map.ofEntries(
                    java.util.Map.entry("r06","light_blue_stained_glass"),
                    java.util.Map.entry("r09","sea_lantern"),
                    java.util.Map.entry("r11","orange_terracotta"),
                    java.util.Map.entry("r13","red_wool"),
                    java.util.Map.entry("r14","dark_oak_planks"),
                    java.util.Map.entry("r15","cut_sandstone"),
                    java.util.Map.entry("r16","white_wool"),
                    java.util.Map.entry("r17","mangrove_log"),
                    java.util.Map.entry("r19","polished_blackstone"),
                    java.util.Map.entry("r21","smooth_quartz"),
                    java.util.Map.entry("r25","amethyst_block"),
                    java.util.Map.entry("r26","crying_obsidian"),
                    java.util.Map.entry("r30","honeycomb_block"),
                    java.util.Map.entry("r31","crimson_hyphae"),
                    java.util.Map.entry("r34","prismarine_bricks"),
                    java.util.Map.entry("r40","polished_blackstone_bricks"),
                    java.util.Map.entry("r44","copper_bulb"),
                    java.util.Map.entry("r48","purpur_pillar"),
                    java.util.Map.entry("r54","packed_ice"),
                    java.util.Map.entry("m01","hay_block"),
                    java.util.Map.entry("m04","red_sandstone"),
                    java.util.Map.entry("c03","dark_prismarine"),
                    java.util.Map.entry("c04","spruce_log")).forEach((id,old)->{
                String path="party-ui.map-icons."+id;
                if(old.equals(target.getString(path))&&defaults.isString(path))target.set(path,defaults.getString(path));
            });
        }
        if(defaults.isList("help-admin")&&target.isList("help-admin")){
            var admin=new java.util.ArrayList<>(target.getStringList("help-admin"));
            if(admin.stream().noneMatch(line->line.contains("/arena kit edit ")))
                defaults.getStringList("help-admin").stream().filter(line->line.contains("/arena kit edit ")).findFirst().ifPresent(admin::add);
            if(admin.stream().noneMatch(line->line.contains("/arena map &")))
                defaults.getStringList("help-admin").stream().filter(line->line.contains("/arena map &")).findFirst().ifPresent(admin::add);
            target.set("help-admin",admin);
        }
        Audio.migrateDefaults(target,defaults);
        var missing=List.of("duel-mace","duel-crystal").stream()
                .filter(key->defaults.isInt("buttons."+key+".slot")&&!target.contains("buttons."+key+".slot")).toList();
        // An upgraded server may already have an owner-selected duel map. Do not silently replace it.
        String ownerMap=target.getString("duels.default-map","");
        boolean migrateMap=!ownerMap.isBlank()&&!target.contains("duels.map-pool")&&defaults.isList("duels.map-pool");
        // Match the complete previous release so owner-curated pools survive.
        if(target.getInt("config_version",0)<5 && defaults.getInt("config_version",1)>=5
                && defaults.isList("duels.map-pool")
                && (ROUND_POOL_V4.equals(target.getList("duels.map-pool"))
                || (target.getInt("config_version",0)<4 && ORIGINAL_ROUND_POOL.equals(target.getList("duels.map-pool"))))){
            target.set("duels.map-pool",defaults.getStringList("duels.map-pool"));
            if(ownerMap.equals("r02"))target.set("duels.default-map",defaults.getString("duels.default-map"));
        }
        // Older default configurations still support the first migration.
        if(target.getInt("config_version",0)<4&&defaults.getInt("config_version",1)>=4
                &&defaults.isList("duels.map-pool")&&ORIGINAL_ROUND_POOL.equals(target.getList("duels.map-pool")))
            target.set("duels.map-pool",defaults.getStringList("duels.map-pool"));
        for(String key:defaults.getKeys(true))if(!defaults.isConfigurationSection(key)&&!target.contains(key))target.set(key,defaults.get(key));
        if(migrateMap&&!defaults.getStringList("duels.map-pool").contains(ownerMap))target.set("duels.map-pool",List.of(ownerMap));
        if(!missing.isEmpty()){
            int size=target.getInt("layout.main-size",36);
            var occupied=new java.util.HashSet<Integer>();occupied.add(size-5);
            for(String key:MAIN_BUTTONS)if(!missing.contains(key))occupied.add(target.getInt("buttons."+key+".slot"));
            for(String key:missing){
                String path="buttons."+key+".slot";
                int slot=target.getInt(path);
                if(occupied.contains(slot)){
                    for(int i=0;i<size;i++)if(!occupied.contains(i)){slot=i;break;}
                    target.set(path,slot);
                }
                occupied.add(slot);
            }
        }
        // Existing owners may customize help text. Append new command entries while preserving their lines.
        if(target.getInt("config_version",0)<2&&defaults.getInt("config_version",1)>=2&&defaults.isList("help-player")){
            var help=new java.util.ArrayList<>(target.getStringList("help-player"));
            for(String line:defaults.getStringList("help-player"))if(line.matches("&b/quick .*")){
                String command=line.split(" ",2)[0];if(help.stream().noneMatch(old->old.startsWith(command+" ")))help.add(line);
            }
            target.set("help-player",help);
        }
        target.set("config_version",defaults.getInt("config_version",1));
    }
    static void validate(YamlConfiguration config,YamlConfiguration menus){
        PvpRules.read(config);
        HealthRules.validateDisabledKits(config);
        double bars=config.getDouble("defaults.minimum-food-bars",4);
        if(config.contains("defaults.minimum-food-bars")&&!(config.get("defaults.minimum-food-bars") instanceof Number)
                ||!Double.isFinite(bars)||bars<0||bars>10||bars*2!=Math.rint(bars*2))
            throw new IllegalArgumentException("defaults.minimum-food-bars 必须为 0～10 格，允许半格。");
        if(!List.of("PEACEFUL","EASY","NORMAL","HARD").contains(config.getString("defaults.difficulty","HARD").strip().toUpperCase(java.util.Locale.ROOT)))
            throw new IllegalArgumentException("defaults.difficulty 必须是 PEACEFUL、EASY、NORMAL 或 HARD。");
        if(config.getInt("limits.max-teams")<2||config.getInt("limits.max-teams")>8||config.getInt("limits.max-team-size")<1||config.getInt("limits.max-team-size")>8)throw new IllegalArgumentException("队伍上限必须为 2～8，每队人数上限必须为 1～8。");
        if(config.getInt("defaults.teams")<2||config.getInt("defaults.teams")>config.getInt("limits.max-teams")||config.getInt("defaults.team-size")<1||config.getInt("defaults.team-size")>config.getInt("limits.max-team-size"))throw new IllegalArgumentException("默认队伍设置超出上限。");
        for(String key:List.of("rounds-to-win","round-seconds","score-goal","score-seconds","countdown-seconds","respawn-seconds"))if(config.getInt("defaults."+key)<1)throw new IllegalArgumentException("比赛时限与目标必须为正数："+key);
        var targets=config.getConfigurationSection("duels.kit-rounds-to-win");
        if(targets!=null)for(String kit:targets.getKeys(false)){
            if(!targets.isInt(kit)||targets.getInt(kit)<1||targets.getInt(kit)>99)
                throw new IllegalArgumentException("先赢局数必须为 1～99："+kit);
        }
        int size=menus.getInt("layout.main-size");if(size<27||size>54||size%9!=0)throw new IllegalArgumentException("主菜单尺寸必须为 27～54 的 9 的倍数。");
        var slots=new java.util.HashSet<Integer>();slots.add(size-5);
        for(String key:MAIN_BUTTONS){int slot=menus.getInt("buttons."+key+".slot",-1);if(slot<0||slot>=size||!slots.add(slot))throw new IllegalArgumentException("主菜单槽位冲突："+key);}
        slots.clear();
        for(String key:List.of("info","stats","settings","results","mace")){
            int slot=menus.getInt("profile."+key+".slot",-1);
            if(slot<0||slot>=45||!slots.add(slot))throw new IllegalArgumentException("个人信息菜单槽位冲突："+key);
        }
        slots.clear();slots.add(49);
        for(String key:List.of("mode","teams","team-size","map","kit","preset","custom","rounds","duration","goal","build","friendly-fire","spectators","bounce")){int slot=menus.getInt("layout.settings."+key);if(slot<0||slot>=54||!slots.add(slot))throw new IllegalArgumentException("设置菜单槽位冲突："+key);}
        slots.clear();slots.add(46);slots.add(52);
        for(String key:List.of("room-ready","room-settings","room-leave")){int slot=menus.getInt("layout."+key);if(slot<45||slot>=54||!slots.add(slot))throw new IllegalArgumentException("房间菜单导航槽位冲突："+key);}
        int loadout=menus.getInt("layout.room-loadout",-1);
        if(loadout<45||loadout>=54||slots.contains(loadout))throw new IllegalArgumentException("决斗菜单导航槽位冲突。");
        slots.clear();slots.add(49);
        for(String key:List.of("mode","map","rounds","duration","goal","spectators","bounce"))slots.add(menus.getInt("layout.settings."+key));
        int flash=menus.getInt("layout.settings.flash-loadout",-1);
        if(flash<0||flash>=54||slots.contains(flash))throw new IllegalArgumentException("决斗设置槽位冲突：flash-loadout");
    }
    void save(String name, YamlConfiguration yaml) {
        atomic(new File(plugin.getDataFolder(), name), yaml);
        if(name.equals("kits.yml"))Loadouts.publish(yaml);
        if(plugin.studioSync!=null&&(name.equals("kits.yml")||name.equals("config.yml")||name.startsWith("menus/")))
            plugin.studioSync.refreshNextTick();
    }
    // Keep retired party actions in the owner's file, but never render them or reserve their slots.
    static YamlConfiguration hotbarView(YamlConfiguration source,YamlConfiguration defaults){
        var display=new YamlConfiguration();
        for(String key:source.getKeys(true)){
            if(source.isConfigurationSection(key))continue;
            if(key.startsWith("party.")){
                int end=key.indexOf('.',6);
                if(end<0||!defaults.isConfigurationSection(key.substring(0,end)))continue;
            }
            display.set(key,source.get(key));
        }
        return display;
    }
    static void validateHotbar(YamlConfiguration yaml){
        for(String context:List.of("lobby","waiting","party")){
            var section=yaml.getConfigurationSection(context);if(section==null)continue;var slots=new java.util.HashSet<Integer>();
            for(String name:section.getKeys(false)){int slot=section.getInt(name+".slot",-1);var material=org.bukkit.Material.matchMaterial(section.getString(name+".material",""));if(slot<0||slot>8||!slots.add(slot)||material==null||material.name().endsWith("AIR"))throw new IllegalArgumentException("快捷栏槽位或物品配置无效："+context+"."+name);}
        }
    }
    static void atomic(File file, YamlConfiguration yaml) {
        try {
            Files.createDirectories(file.toPath().getParent());
            var temp = Files.createTempFile(file.toPath().getParent(), file.getName(), ".tmp");
            byte[] bytes=yaml.saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            try(var channel=java.nio.channels.FileChannel.open(temp,java.nio.file.StandardOpenOption.WRITE)){
                var buffer=java.nio.ByteBuffer.wrap(bytes);while(buffer.hasRemaining())channel.write(buffer);channel.force(true);
            }
            try { Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (java.nio.file.AtomicMoveNotSupportedException e) { Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException e) { throw new IllegalStateException("Cannot save " + file, e); }
    }
    static String id(String value) {
        if (!value.matches("[A-Za-z0-9_-]{1,32}")) throw new IllegalArgumentException("名称仅允许 1～32 位英文、数字、下划线和连字符。");
        return value.toLowerCase(java.util.Locale.ROOT);
    }
}
