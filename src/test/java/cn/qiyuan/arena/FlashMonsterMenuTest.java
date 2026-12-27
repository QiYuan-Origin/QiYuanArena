package cn.qiyuan.arena;

import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlashMonsterMenuTest {
    @Test void monsterStartRequiresAtLeastOneOpponent()throws Exception{
        var empty=new FlashMonsterPlan(Map.of(),0);
        var allies=ArenaLobby.adjustFlashMonsterCount(empty,true,EntityType.SKELETON,1,1);
        var flow=new MatchFlow(null);
        for(var plan:List.of(empty,allies)){
            var error=assertThrows(IllegalArgumentException.class,
                    ()->flow.monsters(null,"sword",plan,PvpRules.defaults(),null,false,"",1));
            assertTrue(error.getMessage().contains("敌方至少需要一只怪物"));
        }
        var menu=ConfigTest.resource("menus/main.yml");
        assertTrue(menu.getString("arena.monster.only-ready","").contains("点击"));
        assertFalse(menu.getString("arena.monster.only-no-enemy","").isBlank());
        assertFalse(menu.getString("arena.monster.only-no-enemy","").contains("点击"));
        for(String suffix:List.of("start","start-disabled"))
            assertTrue(menu.getStringList("arena.buttons.flash-monster-"+suffix+".lore").contains("{only}"));
    }
    @Test void oldMonsterOnlyDescriptionsAreReplacedWithoutTouchingCustomTitles()throws Exception{
        var defaults=ConfigTest.resource("menus/main.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",18);
        String path="arena.buttons.flash-monster-";
        owner.set(path+"start.lore",List.of("&c我方 &f{allies} 只 &8· &7{ally-mode}","&9敌方 &f{enemies} 只 &8· &7{enemy-mode}","&e点击 &7按当前阵容开始"));
        owner.set(path+"start.name","我的开战按钮");
        owner.set(path+"start-disabled.name","&7敌方尚无怪物");
        owner.set(path+"start-disabled.lore",List.of("&7请先给敌方添加至少一只怪物"));
        FilesConfig.merge(owner,defaults);
        for(String suffix:List.of("entry.lore","start.lore","start-disabled.name","start-disabled.lore"))
            assertEquals(defaults.get(path+suffix),owner.get(path+suffix),suffix);
        assertEquals("我的开战按钮",owner.getString(path+"start.name"));
    }
    @Test void allMonsterTypesAreDirectlySelectableWithTheSamePagedGearLayout()throws Exception{
        YamlConfiguration menus=ConfigTest.resource("menus/main.yml");
        YamlConfiguration studio=ConfigTest.resource("menus/studio.yml");
        assertEquals("ZOMBIE_SPAWN_EGG",menus.getString("arena.modes.monsters.material"));
        assertEquals("ZOMBIE_SPAWN_EGG",menus.getString("arena.buttons.flash-monster-entry.material"));
        assertEquals(24,menus.getInt("arena.modes.monsters.slot"));
        assertEquals(54,studio.getInt("pages.arena-settings-monsters.size"));
        assertEquals("&c怪物队伍对决",menus.getString("arena.buttons.flash-monster-entry.name"));
        assertTrue(menus.getString("arena.buttons.flash-monster-type.name","").contains("{type}"));
        var all=FlashMonsterPlan.types();
        assertTrue(all.size()>Menus.PAGE_SIZE);
        assertTrue(all.containsAll(List.of(EntityType.SKELETON,EntityType.SPIDER,EntityType.ENDERMAN,EntityType.WOLF)));
        var rendered=new java.util.ArrayList<EntityType>();
        for(int index=0;index<=Menus.validPage(Integer.MAX_VALUE,all.size());index++)
            rendered.addAll(Menus.pageItems(all,index));
        assertEquals(all,rendered);
        assertEquals(all.size(),rendered.stream().distinct().count());
        for(var type:all){
            assertFalse(FlashMonsterPlan.label(type).isBlank());
            assertNotEquals(Material.AIR,ArenaLobby.monsterIcon(type));
        }
        assertEquals(Material.SKELETON_SPAWN_EGG,ArenaLobby.monsterIcon(EntityType.SKELETON));
        for(String id:List.of("arena-flash-monsters","arena-monster-gear")){
            assertEquals(54,studio.getInt("pages."+id+".size"));
            assertTrue(menus.getString("titles."+id,"").contains("{page}/{pages}"));
            assertEquals("back",studio.getString("pages."+id+".slots.49.sound"));
            for(int i=0;i<Menus.PAGE_SIZE;i++)assertFalse(studio.isString("pages."+id+".slots."+i+".model"));
        }
        assertEquals("back",studio.getString("pages.arena-monster-items.slots.49.sound"));
        for(var slot:ArenaLobby.MONSTER_SLOTS)assertTrue(menus.isString("arena.monster.slots."+slot.name()));
        assertFalse(menus.getStringList("arena.buttons.flash-monster-start-disabled.lore").stream().anyMatch(line->line.contains("点击")));
    }

    @Test void oldStudioEggGridDoesNotOverrideNewSpeciesOrDiscardCustomIcons(){
        var owner=new YamlConfiguration();
        String path="pages.arena-flash-monsters.slots.";
        owner.set(path+"12.model","minecraft:zombie_spawn_egg");
        owner.set(path+"12.lore",List.of("自定义说明"));
        owner.set(path+"13.model","minecraft:emerald");
        owner.set(path+"45.sound","back");
        owner.set(path+"49.sound","click");
        FilesConfig.migrateMonsterStudio(owner);
        assertFalse(owner.contains(path+"12.model"));
        assertEquals(List.of("自定义说明"),owner.getStringList(path+"12.lore"));
        assertEquals("minecraft:emerald",owner.getString(path+"13.model"));
        assertEquals("tab",owner.getString(path+"45.sound"));
        assertEquals("back",owner.getString(path+"49.sound"));
    }

    @Test void countAdjustmentKeepsTheAggregateCapAndNeverGoesBelowZero(){
        var initial=new FlashMonsterPlan(Map.of(EntityType.ZOMBIE,2030,EntityType.HUSK,10),17);
        var filled=ArenaLobby.adjustFlashMonsterCount(initial,false,EntityType.DROWNED,1,64);
        assertEquals(8,filled.counts().get(EntityType.DROWNED));
        assertEquals(FlashMonsterPlan.MAX_TOTAL,filled.total());
        var stillFull=ArenaLobby.adjustFlashMonsterCount(filled,false,EntityType.ZOMBIE,1,64);
        assertEquals(FlashMonsterPlan.MAX_TOTAL,stillFull.total());
        assertEquals(2030,stillFull.counts().get(EntityType.ZOMBIE));
        var empty=ArenaLobby.adjustFlashMonsterCount(new FlashMonsterPlan(Map.of(),0),false,EntityType.ZOMBIE,-1,64);
        assertEquals(0,empty.total());
        assertEquals(0,empty.counts().getOrDefault(EntityType.ZOMBIE,0));
        assertEquals(17,filled.weight());
    }

    @Test void editingAnAllyDoesNotResetOpposingRulesOrExceedTheSharedLimit(){
        var initial=new FlashMonsterPlan(Map.of(EntityType.SKELETON,2040),17);
        var noBow=initial.withSide(false,initial.side(false).toggle(EntityType.SKELETON,EquipmentSlot.HAND,Material.BOW));
        var changed=noBow.withSide(true,noBow.side(true).withWeight(30).withFlash(false));
        var full=ArenaLobby.adjustFlashMonsterCount(changed,true,EntityType.SKELETON,1,64);
        assertEquals(8,full.side(true).total());
        assertEquals(2040,full.side(false).total());
        assertEquals(30,full.side(true).weight());
        assertFalse(full.side(true).flash());
        assertEquals(noBow.side(false),full.side(false));
        assertTrue(full.side(false).banned(EntityType.SKELETON,EquipmentSlot.HAND,Material.BOW));
        assertFalse(full.side(true).banned(EntityType.SKELETON,EquipmentSlot.HAND,Material.BOW));
    }

    @Test void exactLegacyTextMigratesWithoutOverwritingOwnerLabels()throws Exception{
        var defaults=ConfigTest.resource("menus/main.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",16);
        owner.set("titles.arena-flash-monsters","&8闪光怪物挑战 · 阵容配置");
        owner.set("arena.buttons.flash-monster-entry.name","&c闪光怪物阵容");
        owner.set("arena.buttons.flash-monster-skeleton.name","我的小白 &f{value}");
        owner.set("arena.buttons.flash-monster-husk.name","&6尸壳 &8· &f{value}");
        owner.set("arena.buttons.flash-monster-husk.material","EMERALD");
        FilesConfig.merge(owner,defaults);
        for(String key:List.of("titles.arena-flash-monsters","arena.buttons.flash-monster-entry.name",
                "arena.buttons.flash-monster-entry.lore","arena.buttons.flash-monster-slot.lore"))
            assertEquals(defaults.get(key),owner.get(key),key);
        assertEquals("我的小白 &f{value}",owner.getString("arena.buttons.flash-monster-skeleton.name"));
        assertFalse(owner.isSet("arena.buttons.flash-monster-husk.name"));
        assertEquals("EMERALD",owner.getString("arena.buttons.flash-monster-husk.material"));
        assertTrue(owner.getString("arena.buttons.flash-monster-type.name","").endsWith("{value} 只"));
        String first=owner.saveToString();
        FilesConfig.merge(owner,defaults);
        assertEquals(first,owner.saveToString());
    }
}
