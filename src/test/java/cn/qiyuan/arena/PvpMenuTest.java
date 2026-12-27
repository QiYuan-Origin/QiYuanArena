package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PvpMenuTest {
    private static final PvpRules BASE=PvpRules.defaults();
    private static final PvpMenu.Draft FRESH=new PvpMenu.Draft(BASE);

    @Test void bedWarsExposesOnlyEffectiveRulesAndSingleIslandToggles()throws Exception{
        var menu=ConfigTest.resource("menus/main.yml").getConfigurationSection("pvp");
        for(String key:List.of("categories.maps","categories.rules","maps")){
            var lines=menu.getStringList(key+".bedwars-lore");
            assertFalse(lines.isEmpty());
            assertFalse(lines.stream().anyMatch(line->line.contains("双人")||line.contains("地图类型")||line.contains("{duo}")));
        }
        var pool=List.of("bd01","bd02");
        for(String kit:List.of(BedWars.KIT,BedWars.ITEMS,BedWars.LEGACY,BedWars.LEGACY_ITEMS)){
            assertTrue(PvpMenu.poolSelectors(kit).isEmpty());
            assertEquals(List.of("startFood","startSaturation"),PvpMenu.FIELDS.stream()
                    .filter(PvpMenu::matchRule).filter(key->PvpMenu.visible(key,kit)).toList());
            assertEquals(LegacyKits.contains(kit),PvpMenu.visible("legacyBlock",kit));
            var draft=new AdminKitDraft(new org.bukkit.inventory.ItemStack[AdminKitDraft.SIZE]);
            var kits=new YamlConfiguration();
            draft.loadMatchSettings(new YamlConfiguration(),kits,kit);
            String last=menu.getString("maps.last");
            PvpMenu.toggleMap(draft,"bd01",pool,List.of(),true,last);
            assertEquals(Set.of("bd01"),draft.disabledSoloMaps);
            assertEquals(last,assertThrows(IllegalArgumentException.class,
                    ()->PvpMenu.toggleMap(draft,"bd02",pool,List.of(),false,last)).getMessage());
            PvpMenu.toggleMap(draft,"r01",List.of("r01","r02"),List.of(),false,last);
            PvpMenu.toggleMap(draft,"bd03",pool,List.of("bd03","bd04"),true,last);
            assertTrue(draft.disabledDuoMaps.isEmpty());
            draft.saveMatchSettings(kits);
            assertEquals(List.of("bd01"),AdminKitDraft.blocked(kits,kit,false));
            assertEquals(List.of("bd02"),MatchFlow.filterQueueMaps(kits,kit,pool,false));
            PvpMenu.toggleMap(draft,"bd01",pool,List.of(),false,last);
            assertTrue(draft.disabledSoloMaps.isEmpty());
        }
    }

    @Test void normalKitKeepsBothMapSelectorsAndIndependentLeftAndRightClicks(){
        var draft=new AdminKitDraft(new org.bukkit.inventory.ItemStack[AdminKitDraft.SIZE]);
        draft.kitKey="sword";
        assertEquals(List.of(false,true),PvpMenu.poolSelectors(draft.kitKey));
        var maps=List.of("r01","r02");
        PvpMenu.toggleMap(draft,"r01",maps,maps,true,"last");
        PvpMenu.toggleMap(draft,"r02",maps,maps,false,"last");
        assertEquals(Set.of("r01"),draft.disabledDuoMaps);
        assertEquals(Set.of("r02"),draft.disabledSoloMaps);
        for(String key:List.of("placing","mining","playerDropChance","dropSpread"))
            assertTrue(PvpMenu.visible(key,LegacyKits.UHC));
    }

    @Test void windWallDefaultsClosedAndCyclesExplicitChoices()throws Exception{
        var p=ConfigTest.resource("menus/main.yml").getConfigurationSection("pvp");
        var initial=FRESH.change("dropSpread",false).change("wind",false);
        var enabled=initial.change("windWall",false);
        var disabled=enabled.change("windWall",true);
        assertEquals(enabled,initial.change("windWall",true));
        assertEquals(PvpRules.WindWall.ENABLED,enabled.rules().windWall());
        assertEquals(PvpRules.WindWall.DISABLED,disabled.rules().windWall());
        assertEquals(enabled,disabled.change("windWall",false));
        assertEquals(disabled,enabled.change("windWall",true));
        assertFalse(PvpMenu.matchRule("windWall"));
        assertTrue(PvpMenu.matchRule("crafting"));
        var defaults=ConfigTest.resource("config.yml");
        assertEquals("DISABLED",defaults.getString("pvp.wind-wall"));
        assertEquals(List.of("关闭","开启"),p.getStringList("fields.windWall.options"));
        var studio=ConfigTest.resource("menus/studio.yml");
        assertFalse(studio.contains("pages.arena-main.slots.40"));
        assertFalse(initial.rules().windWallEnabled());
        assertTrue(enabled.rules().windWallEnabled());
        assertFalse(disabled.rules().windWallEnabled());
        var options=List.of("关闭","开启");
        int index=0;
        for(var draft:List.of(initial,enabled)){
            var rules=draft.rules();
            assertEquals(index,StudioSync.pvpValues(rules).get("windWall"));
            assertTrue(rules.vanillaDropSpread());
            assertEquals(.05,rules.windRadius());
            var lore=PvpMenu.lore(p,"windWall",rules);
            for(int i=0;i<2;i++)assertTrue(lore.contains(p.getString(i==index?"selected":"unselected")+options.get(i)));
            for(String key:PvpMenu.FIELDS)if(!key.equals("windWall"))
                assertEquals(rules.windWall(),draft.change(key,true).rules().windWall(),key);
            index++;
        }
    }
    @Test void windWallPersistsKitOverridesAndInheritsUnchangedDefaults()throws Exception{
        var config=ConfigTest.resource("config.yml");
        assertEquals(PvpRules.WindWall.DISABLED,PvpRules.read(config).windWall());
        config.set("pvp.wind-wall","disabled");
        var base=PvpRules.read(config);
        var kits=new YamlConfiguration();
        var custom=base.withWindWall(PvpRules.WindWall.ENABLED).withVanillaDropSpread(true);
        custom.saveKit(kits,"mace",base);
        assertEquals("ENABLED",kits.getString("admin-pvp.mace.wind-wall"));
        assertEquals(custom,PvpRules.forKit(config,kits,"mace"));
        assertEquals(base,PvpRules.forKit(config,kits,"sword"));
        var next=base.withWindWall(PvpRules.WindWall.ENABLED);
        assertEquals(next,base.switchDefaults(base,next));
        assertEquals(custom,custom.switchDefaults(base,next));
        base.saveKit(kits,"mace",base);
        assertFalse(kits.contains("admin-pvp.mace.wind-wall"));
        config.set("pvp.wind-wall","unknown");
        assertThrows(IllegalArgumentException.class,()->PvpRules.read(config));
    }
    @Test void legacyAutoConfigurationIsSafelyReadAsClosed() throws Exception {
        var config=ConfigTest.resource("config.yml");
        config.set("pvp.wind-wall","AUTO");
        assertEquals(PvpRules.WindWall.DISABLED,PvpRules.read(config).windWall());
        assertFalse(PvpRules.read(config).windWallEnabled());
    }
    @Test void oldKitAutoOverrideMigratesToClosedState() throws Exception {
        var owner=new YamlConfiguration();
        owner.set("config_version",10);
        owner.set("admin-pvp.mace.wind-wall","AUTO");
        FilesConfig.mergeCatalog(owner,ConfigTest.resource("kits.yml"),"kits");
        assertEquals("DISABLED",owner.getString("admin-pvp.mace.wind-wall"));
        assertEquals(15,owner.getInt("config_version"));
    }
    @Test void windWallAndDeathSpreadMigrateWithoutTakingAnOwnersSlots()throws Exception{
        var menus=ConfigTest.resource("menus/main.yml");
        var old=ConfigTest.resource("menus/main.yml");
        old.set("config_version",28);
        old.set("pvp.fields.dropSpread",null);
        old.set("pvp.fields.windWall",null);
        old.set("pvp.fields.wind.slot",22);
        old.set("pvp.fields.placing.slot",40);
        FilesConfig.merge(old,menus);
        assertEquals(22,old.getInt("pvp.fields.wind.slot"));
        assertEquals(40,old.getInt("pvp.fields.placing.slot"));
        var used=new HashSet<Integer>();used.add(old.getInt("pvp.back"));
        for(String key:PvpMenu.FIELDS)assertTrue(used.add(old.getInt("pvp.fields."+key+".slot")),key);
        assertEquals(menus.getStringList("pvp.fields.windWall.options"),old.getStringList("pvp.fields.windWall.options"));
        String saved=old.saveToString();
        FilesConfig.merge(old,menus);
        assertEquals(saved,old.saveToString());
    }

    @Test void deathScatterSurvivesAllOtherControlsAndKitOverrides() throws Exception {
        var standard=FRESH.rules();
        assertFalse(standard.vanillaDropSpread());
        var draft=FRESH.change("dropSpread",false);
        assertTrue(draft.rules().vanillaDropSpread());
        assertEquals(FRESH,draft.change("dropSpread",true));
        for(String key:PvpMenu.FIELDS) if(!key.equals("dropSpread"))
            assertTrue(draft.change(key,true).rules().vanillaDropSpread(),key);
        var kits=new YamlConfiguration();
        var config=new YamlConfiguration();
        draft.rules().saveKit(kits,"uhc",standard);
        assertTrue(kits.getBoolean("admin-pvp.uhc.vanilla-drop-spread"));
        assertEquals(draft.rules(),PvpRules.forKit(config,kits,"uhc"));
        assertEquals(standard,PvpRules.forKit(config,kits,"sword"));
        assertTrue(draft.rules().switchDefaults(standard,standard.withMining(false)).vanillaDropSpread());
        assertEquals(1,StudioSync.pvpValues(draft.rules()).get("dropSpread"));
        assertEquals(0,StudioSync.pvpValues(standard).get("dropSpread"));
        var menus=ConfigTest.resource("menus/main.yml");
        var edited=ConfigTest.resource("menus/main.yml");
        edited.set("pvp.fields.dropSpread",null);
        edited.set("pvp.fields.placing.slot",40);
        FilesConfig.merge(edited,menus);
        assertEquals(40,edited.getInt("pvp.fields.placing.slot"));
        assertNotEquals(40,edited.getInt("pvp.fields.dropSpread.slot"));
        assertEquals(List.of("旧版小范围","原版散落"),edited.getStringList("pvp.fields.dropSpread.options"));
    }

    @Test void deathImpulseHasTheVanillaRadiusAndNeverDependsOnStackSize(){
        for(int turn=0;turn<360;turn++) for(float radial:new float[]{0,.1f,.5f,.99999f}){
            var v=PvpDrops.velocity(radial,turn/360f);
            assertEquals(.2,v.getY(),1e-7);
            assertEquals(radial*.5,Math.hypot(v.getX(),v.getZ()),1e-7);
        }
    }

    @Test void duelSplitAndMonsterMenusExposeRulesAndOnlySpearCanUseMomentum(){
        assertTrue(PvpMenu.supports("arena-settings-duel"));
        assertTrue(PvpMenu.supports("arena-team-split"));
        assertTrue(PvpMenu.supports("arena-settings-monsters"));
        for(String denied:List.of("arena-settings-queue","arena-settings-team",
                "arena-team-kits","arena-main","arena-invite"))
            assertFalse(PvpMenu.supports(denied));
        assertTrue(PvpMenu.visible("momentum",""));
        assertTrue(PvpMenu.visible("momentum","spearmace"));
        for(String kit:List.of("sword","mace","team","vanilla","axe","flash")){
            assertFalse(PvpMenu.visible("momentum",kit));
            assertTrue(PvpMenu.visible("wind",kit));
        }
    }

    @Test void resourcesAreUniqueAndMergeDoesNotReplaceOwnerTextOrStudioLayout() throws Exception {
        var menus=ConfigTest.resource("menus/main.yml");
        var studio=ConfigTest.resource("menus/studio.yml");
        var p=Objects.requireNonNull(menus.getConfigurationSection("pvp"));
        assertTrue(menus.isString("titles."+PvpMenu.PAGE));
        var slots=new HashSet<Integer>();
        assertTrue(slots.add(p.getInt("back")));
        assertEquals(new HashSet<>(PvpMenu.FIELDS),p.getConfigurationSection("fields").getKeys(false));
        for(String key:PvpMenu.FIELDS){
            var cfg=p.getConfigurationSection("fields."+key);
            assertNotNull(cfg,key);
            int n=cfg.getInt("slot",-1);
            assertTrue(n>=0&&n<54&&slots.add(n),key);
            assertFalse(cfg.getString("name","").isBlank(),key);
            assertFalse(cfg.getString("material","").isBlank(),key);
            var initial=PvpMenu.lore(p,key,BASE);
            var changed=PvpMenu.lore(p,key,FRESH.change(key,false).rules());
            assertNotEquals(initial,changed,key);
            assertEquals(initial.size(),changed.size(),key);
            assertTrue(initial.stream().noneMatch(s->s==null||s.contains("null")||s.contains("{")),key);
            assertTrue(initial.getLast().contains("左键")&&initial.getLast().contains("右键"),key);
        }
        int entry=p.getInt("entry.slot");
        assertFalse(Set.of(4,9,27,45,49,53).contains(entry)||entry>=10&&entry<=17||entry>=28&&entry<=35);
        var pages=studio.getConfigurationSection("pages");
        for(String id:List.of("arena-settings-duel","arena-settings-monsters")){
            assertTrue(Studio.validAction(id,pages,54),id);
            var page=Objects.requireNonNull(pages.getConfigurationSection(id));
            int physical=Studio.indexOfSlot(Studio.order(page,54),entry);
            assertTrue(physical>=0&&physical<page.getInt("rows",page.getInt("size")/9)*9,id);
            assertFalse(page.getBoolean("slots."+entry+".deleted")||page.getBoolean("slots."+entry+".decoration"),id);
        }
        var owner=new YamlConfiguration();
        owner.set("pvp.fields.kb.name","自定击退");
        owner.set("titles.arena-settings","对决");
        FilesConfig.merge(owner,menus);
        assertEquals("对决",owner.getString("titles.arena-settings"));
        assertEquals("自定击退",owner.getString("pvp.fields.kb.name"));
        assertTrue(owner.isInt("pvp.fields.wind.slot"));
        var snapshot=owner.saveToString();
        FilesConfig.merge(owner,menus);
        assertEquals(snapshot,owner.saveToString());
        var custom=new YamlConfiguration();
        custom.set("config_version",13);
        custom.set("pvp.entry.material","IRON_HOE");
        FilesConfig.merge(custom,menus);
        assertEquals("IRON_HOE",custom.getString("pvp.entry.material"));
    }

    @Test void version19GetsNewFieldsWithoutResettingOwnerChoices() throws Exception {
        var defaults=ConfigTest.resource("menus/main.yml");
        var owner=ConfigTest.resource("menus/main.yml");
        owner.set("config_version",19);
        owner.set("pvp.entry.slot",40);
        owner.set("pvp.fields.sync.slot",35);
        owner.set("pvp.fields.kb.name","服主自定义");
        owner.set("pvp.food",null);
        var keys=List.of("startFood","crafting","placing","mining");
        for(String key:keys)owner.set("pvp.fields."+key,null);
        FilesConfig.merge(owner,defaults);
        assertEquals(defaults.getInt("config_version"),owner.getInt("config_version"));
        assertEquals(40,owner.getInt("pvp.entry.slot"));
        assertEquals(35,owner.getInt("pvp.fields.sync.slot"));
        assertEquals("服主自定义",owner.getString("pvp.fields.kb.name"));
        var p=Objects.requireNonNull(owner.getConfigurationSection("pvp"));
        for(String key:keys){
            assertTrue(PvpMenu.visible(key,"sword"));
            assertEquals(PvpMenu.lore(defaults.getConfigurationSection("pvp"),key,BASE),PvpMenu.lore(p,key,BASE));
        }
        owner.set("pvp.fields.placing.options",List.of("不允许搭建","可以搭建"));
        var snapshot=owner.saveToString();
        FilesConfig.merge(owner,defaults);
        assertEquals(snapshot,owner.saveToString());
    }

    @Test void startingFoodCyclesOnePointInEitherDirectionAndDisplaysAllValues() throws Exception {
        var p=ConfigTest.resource("menus/main.yml").getConfigurationSection("pvp");
        var initial=FRESH.change("vertical",true).change("shieldLimit",false);
        assertEquals(20,initial.rules().startFood());
        var draft=initial;
        for(int n=0;n<=20;n++){
            var next=draft.change("startFood",false);
            assertEquals(initial.rules().withStartFood(n),next.rules());
            assertEquals(draft,next.change("startFood",true));
            assertTrue(PvpMenu.lore(p,"startFood",next.rules()).contains(p.getString("current")+n+" / 20"));
            draft=next;
        }
        assertEquals(initial,draft);
    }

    @Test void craftingPlacingAndMiningToggleSeparatelyAndKeepFoodAndCombatSettings() throws Exception {
        var p=ConfigTest.resource("menus/main.yml").getConfigurationSection("pvp");
        var draft=FRESH.change("air",false).change("startFood",true).change("shields",true);
        var r=draft.rules();
        var expected=Map.of("crafting",r.withCrafting(false),"placing",r.withPlacing(false),"mining",r.withMining(false));
        expected.forEach((key,disabled)->{
            assertTrue(PvpMenu.lore(p,key,r).contains(p.getString("selected")+"允许"));
            for(boolean right:List.of(false,true)){
                var changed=draft.change(key,right);
                assertEquals(disabled,changed.rules());
                assertTrue(PvpMenu.lore(p,key,changed.rules()).contains(p.getString("selected")+"禁止"));
                assertEquals(draft,changed.change(key,right));
            }
        });
        var all=draft.change("crafting",false).change("placing",true).change("mining",false);
        assertEquals(r.withCrafting(false).withPlacing(false).withMining(false),all.rules());
        for(String key:PvpMenu.FIELDS)if(!expected.containsKey(key)&&!key.equals("startFood")){
            var changed=all.change(key,false).rules();
            assertEquals(19,changed.startFood(),key);
            assertFalse(changed.crafting()||changed.placing()||changed.mining(),key);
        }
    }

    @Test void shieldCycleRemembersLimitAndSeparatesOnlySyncFromCompensation(){
        var draft=FRESH.change("shieldLimit",false);
        assertEquals(125,draft.rules().shieldMs());
        var off=draft.change("shields",false);
        assertFalse(off.rules().shields());
        assertEquals(0,off.rules().shieldMs());
        var sync=off.change("shields",false);
        assertTrue(sync.rules().shields());
        assertEquals(0,sync.rules().shieldMs());
        assertEquals(draft.rules(),sync.change("shields",false).rules());
        assertEquals(draft.rules(),off.change("shields",true).rules());
        var enabled=off.change("shieldLimit",true).rules();
        assertTrue(enabled.shields());
        assertEquals(150,enabled.shieldMs());
    }

    @Test void independentWindowsAndRadiiDoNotToggleEachOther(){
        var disabled=FRESH.change("positions",false).change("items",false);
        var r=disabled.change("rewind",true).change("totem",false).change("pearl",true).change("wind",false).rules();
        assertFalse(r.positions());
        assertFalse(r.items());
        assertEquals(150,r.rewindMs());
        assertEquals(25,r.totemMs());
        assertEquals(0.5,r.pearlRadius());
        assertEquals(0.05,r.windRadius());
        assertEquals(BASE.withPositions(false).withItems(false),disabled.rules());
        for(String key:List.of("rewind","totem","pearl","wind","crystals","items","positions","arrows","momentum"))
            assertEquals(BASE,FRESH.change(key,true).change(key,false).rules(),key);
    }

    @Test void kbPresetsCycleInBothDirectionsAndCustomValuesSurvivePresetTour(){
        var low=FRESH.change("kb",false);
        assertEquals(PvpRules.KbMode.LOW,low.rules().kb().mode());
        var edited=low.change("horizontal",false).change("vertical",true).change("air",false)
                .change("sprint",true).change("sync",false);
        assertEquals(new PvpRules.Kb(PvpRules.KbMode.CUSTOM,false,85,85,95,105),edited.rules().kb());
        var vanilla=edited.change("kb",false);
        assertEquals(PvpRules.KbMode.VANILLA,vanilla.rules().kb().mode());
        assertEquals(edited,vanilla.change("kb",true));
        var draft=edited;
        for(int n=0;n<5;n++)draft=draft.change("kb",false);
        assertEquals(edited,draft);
        for(int n=0;n<41;n++)draft=draft.change("air",false);
        assertEquals(edited,draft);
    }
}
